package com.example.vitiligo.data.sync

import com.example.vitiligo.domain.model.*
import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/** 创建正文采用字段白名单；本地路径、同步状态及服务端版本不得回传。 */
object P0Mapping {
    // 默认 Gson 会丢失嵌套 null，导致未知分析值和显式清空语义失真。
    private val gson = GsonBuilder().serializeNulls().create()

    private val patientWritableFields = listOf("name", "birthDate", "phoneNumber", "gender", "birthYearMonth", "attendingDoctorId")

    /** 创建、PATCH 和未同步修改判断共用字段白名单，展示字段不参与比较或提交。 */
    fun patientFields(patient: Patient): JsonObject = JsonObject().apply {
        addProperty("name", patient.name)
        addProperty("birthDate", patient.birthDate)
        addProperty("phoneNumber", PatientDetails.normalizePhoneNumber(patient.phoneNumber))
        addProperty("gender", patient.gender)
        addProperty("birthYearMonth", patient.birthYearMonth ?: patient.birthDate?.take(7))
        addProperty("attendingDoctorId", patient.attendingDoctorId)
    }

    /** 1.1 之前的同步基线缺少可空字段时按 null 比较，避免误判为本地修改。 */
    fun patientPatch(patient: Patient, baseline: JsonObject): JsonObject {
        val desired = patientFields(patient)
        return JsonObject().apply {
            for (field in patientWritableFields) {
                val previous = when (field) {
                    "birthYearMonth" -> baseline.value(field) ?: baseline.value("birthDate")?.asString?.take(7)?.let { com.google.gson.JsonPrimitive(it) }
                    "phoneNumber" -> PatientDetails.normalizePhoneNumber(baseline.value(field)?.asString)?.let { com.google.gson.JsonPrimitive(it) }
                    else -> baseline.value(field)
                } ?: JsonNull.INSTANCE
                if (desired[field] != previous) add(field, desired[field])
            }
        }
    }

    /** 为新患者组合可写字段、稳定标识和客户端创建时间。 */
    fun patientCreate(patient: Patient): JsonObject = patientFields(patient).apply {
        addProperty("id", patient.id)
        addProperty("clientCreatedAt", patient.createdAt)
    }

    /** 仅提取创建病灶允许提交的归属、位置和备注字段。 */
    fun lesionCreate(lesion: Lesion): JsonObject = JsonObject().apply {
        addProperty("id", lesion.id)
        addProperty("patientId", lesion.patientId)
        addProperty("bodySite", lesion.bodySite)
        addProperty("note", lesion.note)
        addProperty("clientCreatedAt", lesion.createdAt)
    }

    /** 校验质控和元数据，生成引用远端图片的采集创建正文。 */
    fun captureCreate(capture: CaptureRecord, imageFileId: String): JsonObject {
        // 拒绝越界值而非截成合格分数；不能替旧数据捏造质控结果。
        capture.calibration?.let { validateQuality(it) }
        val metadata = JsonParser.parseString(capture.metadataJson)
        require(metadata.isJsonObject) { "采集 metadata 必须是 JSON 对象" }
        return JsonObject().apply {
            addProperty("id", capture.id)
            addProperty("lesionId", capture.lesionId)
            addProperty("imageFileId", imageFileId)
            addProperty("capturedAt", capture.capturedAt)
            addProperty("deviceModel", capture.deviceModel)
            addProperty("source", if (capture.source == "UNKNOWN" && capture.deviceModel.startsWith("相册导入")) "GALLERY" else capture.source)
            addProperty("assetKind", capture.assetKind)
            addProperty("referenceOnly", capture.referenceOnly)
            addProperty("qualityNote", capture.qualityNote)
            add("calibration", gson.toJsonTree(capture.calibration))
            add("analysis", gson.toJsonTree(capture.analysis))
            add("annotation", gson.toJsonTree(capture.annotation))
            add("metadata", metadata)
        }
    }

    /** 将服务器患者及医生摘要映射为本地领域对象。 */
    fun patient(json: JsonObject): Patient = Patient(
        id = json["id"].asString,
        name = json["name"].asString,
        birthDate = json.value("birthDate")?.asString,
        createdAt = json["createdAt"].asLong,
        updatedAt = json["updatedAt"].asLong,
        version = localVersion(json),
        phoneNumber = json.value("phoneNumber")?.asString,
        gender = json.value("gender")?.asString,
        birthYearMonth = json.value("birthYearMonth")?.asString ?: json.value("birthDate")?.asString?.take(7),
        attendingDoctorId = json.value("attendingDoctorId")?.asString,
        attendingDoctorName = json.value("attendingDoctor")?.asJsonObject?.value("displayName")?.asString,
        attendingDoctorUnavailable = json.value("attendingDoctor")?.asJsonObject?.value("unavailable")?.asBoolean,
    )

    /** 将服务器病灶映射为保留患者归属的领域对象。 */
    fun lesion(json: JsonObject): Lesion = Lesion(
        id = json["id"].asString,
        patientId = json["patientId"].asString,
        bodySite = json["bodySite"].asString,
        note = json["note"].asString,
        createdAt = json["createdAt"].asLong,
        updatedAt = json["updatedAt"].asLong,
    )

    /** 结合已下载原图路径恢复已同步采集及分析快照。 */
    fun capture(json: JsonObject, imagePath: String): CaptureRecord {
        val calibration = json.value("calibration")?.let { calibration(it.asJsonObject) }
        calibration?.let { validateQuality(it) }
        return CaptureRecord(
            id = json["id"].asString,
            lesionId = json["lesionId"].asString,
            imagePath = imagePath,
            capturedAt = json["capturedAt"].asLong,
            calibration = calibration,
            analysis = json.value("analysis")?.let { gson.fromJson(it, AnalysisResult::class.java) },
            deviceModel = json.value("deviceModel")?.asString ?: "",
            syncStatus = SyncStatus.SYNCED,
            version = localVersion(json),
            annotation = json.value("annotation")?.let { gson.fromJson(it, LesionAnnotation::class.java) },
            source = json["source"].asString,
            assetKind = json["assetKind"].asString,
            referenceOnly = json.value("referenceOnly")?.asBoolean,
            qualityNote = json.value("qualityNote")?.asString,
            metadataJson = (json.value("metadata") ?: JsonObject()).toString(),
        )
    }

    /** Gson 绕过 Kotlin 构造器时会把省略的非空列表置 null；显式采用领域默认值，避免 Room 往返产生假补丁。 */
    private fun calibration(json: JsonObject): CalibrationInfo = CalibrationInfo(
        markerId = json["markerId"].asString,
        markerWidthMm = json["markerWidthMm"].asDouble,
        pixelsPerMm = json["pixelsPerMm"].asDouble,
        qualityScore = json["qualityScore"].asDouble,
        colorReference = json.value("colorReference")?.asJsonArray?.map {
            gson.fromJson(it, LabColor::class.java)
        } ?: emptyList(),
        swatchRgb = json.value("swatchRgb")?.asJsonArray?.map {
            gson.fromJson(it, RgbColor::class.java)
        } ?: emptyList(),
        colorCorrection = json.value("colorCorrection")?.let {
            gson.fromJson(it, ColorCorrection::class.java)
        },
    )

    /** 拒绝非有限数或超出零到一范围的标定质量分。 */
    private fun validateQuality(calibration: CalibrationInfo) {
        require(calibration.qualityScore.isFinite() && calibration.qualityScore in 0.0..1.0) {
            "标定 qualityScore 必须在 0 到 1 之间"
        }
    }

    // 仅兼容本地 Int 字段；同步层另存原始 Long revision，用于 If-Match。
    /** 将远端长整型版本限制到本地版本字段可表示的范围。 */
    private fun localVersion(json: JsonObject): Int =
        json["revision"].asLong.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()

    /** 将缺失字段和 JSON 空值统一作为可空值读取。 */
    private fun JsonObject.value(name: String): JsonElement? = get(name)?.takeUnless { it is JsonNull }
}

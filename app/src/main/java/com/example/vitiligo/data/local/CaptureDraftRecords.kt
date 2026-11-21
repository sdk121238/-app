package com.example.vitiligo.data.local

import com.example.vitiligo.camera.EditorDraftSnapshot
import com.example.vitiligo.domain.model.*
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser

internal const val V1_STICKER_MARKER_ID = CLINIC_STICKER_ID

internal fun CalibrationInfo.isVerifiedV1Sticker(): Boolean =
    markerId == V1_STICKER_MARKER_ID && markerWidthMm == 20.0 &&
        pixelsPerMm.isFinite() && pixelsPerMm > 0.0 && swatchRgb.size == 3 &&
        swatchRgb.all { it.r in 0..255 && it.g in 0..255 && it.b in 0..255 } &&
        colorCorrection?.let {
            listOf(it.redScale, it.greenScale, it.blueScale).all { scale -> scale.isFinite() && scale > 0.0 } &&
                listOf(it.redOffset, it.greenOffset, it.blueOffset).all(Double::isFinite)
        } == true

/** 完成时沿用草稿身份和拍摄时间，不把复核时间误写成拍摄时间。 */
internal fun CaptureDraftEntity.completedRecord(
    calibration: CalibrationInfo,
    analysis: AnalysisResult,
    annotation: LesionAnnotation,
): CaptureEntity {
    require(!referenceOnly) { "此照片仅供参考，不能完成定量分析" }
    require(calibration.isVerifiedV1Sticker()) { "未通过标定贴检查，只能保存为参考照片" }
    require(analysis.isValid && analysis.failureReason == null) { "分析结果无效，不能完成采集" }
    require(analysis.areaMm2?.let { it.isFinite() && it > 0.0 } == true) { "分析面积无效" }
    require(analysis.colorDifference?.let { it.isFinite() && it >= 0.0 } != false) { "色差无效" }
    require(analysis.lesionColor?.let { it.l.isFinite() && it.a.isFinite() && it.b.isFinite() } != false) { "颜色结果无效" }
    val entity = record(calibration, analysis, annotation)
    // 映射层遇到损坏标注会返回 null；完成操作必须保留调用者提交的完整标注。
    require(entity.annotation != null) { "病灶标注无效" }
    return entity
}

/** 仅照片记录明确标记分析无效，并把质量限制理由随历史持久保存。 */
internal fun CaptureDraftEntity.photoOnlyRecord(): CaptureEntity {
    val reason = buildList {
        add("仅照片记录，未完成定量分析")
        if (referenceOnly) add("仅供参考")
        qualityNote?.takeIf { it.isNotBlank() }?.let { add(it) }
    }.joinToString("；")
    return copy(referenceOnly = true).record(null, AnalysisResult(isValid = false, failureReason = reason), null)
}

/** 消费版归档只接受通过实时小贴门控的相机照片，供本机显示与复拍。 */
internal fun CaptureDraftEntity.banlanRecord(
    calibration: CalibrationInfo?, analysis: AnalysisResult?, annotation: LesionAnnotation?, tag: String?,
    resumed: Boolean = false, patchBatch: String? = null, appearanceReason: String? = null,
): CaptureEntity {
    require(banlanOrigin != "DEBUG_INJECTED" && deviceModel != "合成测试") { "测试图片不能存入个人记录" }
    val origin = banlanOrigin ?: if (deviceModel.startsWith("相册导入")) "ALBUM_IMPORT" else "UNKNOWN"
    val measured = calibration != null && analysis != null && annotation != null
    require(measured || calibration == null && analysis == null && annotation == null)
    val archived = if (measured) {
        require(origin == "CAMERA_LIVE" && !deviceModel.startsWith("相册导入") &&
            EditorDraftSnapshot.decode(editorState)?.doctorLiveMarkerGatePassed == true) { "这张照片只能记下样子" }
        completedRecord(checkNotNull(calibration), checkNotNull(analysis), checkNotNull(annotation))
    } else photoOnlyRecord()
    val metadata = JsonParser.parseString(archived.metadataJson).asJsonObject.apply {
        addProperty("banlanOriginalSource", origin)
        if (resumed) addProperty("banlanWorkflow", "RESUMED_DRAFT")
        patchBatch?.takeIf(String::isNotBlank)?.let { addProperty("banlanPatchBatch", it) }
        addProperty("banlanCaptureType", if (measured) "MEASURED" else "APPEARANCE_ONLY")
        if (!measured && appearanceReason != null) addProperty("banlanAppearanceReason", appearanceReason)
        if (measured) {
            addProperty("calibrationVersion", "banlan-patch-v1")
            getAsJsonObject("liveQc").apply {
                addProperty("captureParametersLocked", true)
                addProperty("allChecksPassed", true)
                val scale = checkNotNull(calibration).pixelsPerMm
                val points = EditorDraftSnapshot.decode(editorState)?.points.orEmpty()
                if (points.size == 4) {
                    val width = points.maxOf { it.x } - points.minOf { it.x }
                    val height = points.maxOf { it.y } - points.minOf { it.y }
                    if (width > 0 && height > 0) addProperty("boxAreaMm2", width.toDouble() * height / (scale * scale))
                }
                archived.calibrationQuality?.takeIf(Double::isFinite)?.let { addProperty("stillPhotoQuality", it) }
            }
        }
        if (!tag.isNullOrBlank()) {
            val labels = tag.trim().take(160)
            addProperty("banlanTag", labels)
            add("banlanTags", JsonArray().apply { labels.split('、').forEach(::add) })
        }
    }
    return archived.copy(source = origin, syncStatus = SyncStatus.LOCAL_ONLY.name, metadataJson = metadata.toString())
}

/** 沿用草稿的原图与采集身份生成历史行，并补充来源元数据。 */
private fun CaptureDraftEntity.record(
    calibration: CalibrationInfo?, analysis: AnalysisResult, annotation: LesionAnnotation?,
): CaptureEntity {
    val gallery = deviceModel.startsWith("相册导入")
    val editor = EditorDraftSnapshot.decode(editorState)
    val doctorMarkerGate = !gallery && !referenceOnly && editor?.doctorLiveMarkerGatePassed == true
    val standard = doctorMarkerGate && analysis.isValid && calibration?.isVerifiedV1Sticker() == true
    val metadata = JsonObject().apply {
        addProperty("clinicCaptureKind", if (standard) "STANDARD" else "NON_STANDARD")
        if (gallery) addProperty("importedAt", capturedAt)
        if (gallery || referenceOnly || doctorMarkerGate) add("liveQc", JsonObject().apply {
            addProperty("liveGateExecuted", doctorMarkerGate)
            if (doctorMarkerGate) addProperty("markerGatePassed", true)
        })
        val candidate = editor?.originalCandidatePoints.orEmpty()
        if (candidate.isNotEmpty() && (annotation == null || candidate.all {
            it.x.toDouble() <= annotation.imageWidth && it.y.toDouble() <= annotation.imageHeight
        })) {
            add("originalAutoCandidate", JsonObject().apply {
                addProperty("segmentationVersion", editor?.originalCandidateVersion)
                add("points", JsonArray().apply {
                    candidate.forEach { point -> add(JsonObject().apply {
                        addProperty("x", point.x)
                        addProperty("y", point.y)
                    }) }
                })
            })
        }
    }
    return CaptureRecord(
        id = captureId, lesionId = lesionId, imagePath = imagePath, capturedAt = capturedAt,
        calibration = calibration, analysis = analysis, deviceModel = deviceModel,
        syncStatus = SyncStatus.PENDING, annotation = annotation,
        source = if (gallery) "GALLERY" else "CAMERA",
        assetKind = if (gallery) "ANALYSIS_COPY" else "CAPTURE_IMAGE",
        referenceOnly = referenceOnly, qualityNote = qualityNote, metadataJson = metadata.toString(),
    ).toEntity()
}

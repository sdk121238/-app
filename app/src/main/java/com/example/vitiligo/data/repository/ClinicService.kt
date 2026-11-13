package com.example.vitiligo.data.repository

import androidx.room.withTransaction
import com.example.vitiligo.data.local.ClinicAudit
import com.example.vitiligo.data.local.ClinicConclusion
import com.example.vitiligo.data.local.ClinicConsent
import com.example.vitiligo.data.local.ClinicPlan
import com.example.vitiligo.data.local.VitiligoDatabase
import com.example.vitiligo.data.local.toDomain
import com.example.vitiligo.domain.model.CaptureRecord
import com.example.vitiligo.domain.model.clinicAreaChangePercent
import com.example.vitiligo.domain.model.isClinicAreaChangeAttention
import com.example.vitiligo.domain.model.isStandardClinicCapture
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.flow.Flow
import java.util.UUID
import java.time.Instant
import java.time.ZoneId

/** 本机门诊业务只读写当前工作区，并在业务事务内记录操作者。 */
class ClinicService(private val database: VitiligoDatabase, private val actorId: String = "offline") {
    private val dao = database.clinic()

    /** 订阅已预约的复诊计划。 */
    fun observePlans(): Flow<List<ClinicPlan>> = dao.observePlans()

    /** 订阅患者的同意记录。 */
    fun observeConsents(patientId: String): Flow<List<ClinicConsent>> = dao.observeConsents(patientId)

    /** 订阅该次采集的结论。 */
    fun observeConclusion(captureId: String): Flow<ClinicConclusion?> = dao.observeConclusion(captureId)

    /** 订阅工作区审计记录。 */
    fun observeAudit(): Flow<List<ClinicAudit>> = dao.observeAudit()

    /** 归档只改变当前设备的随访列表，审计与状态在同一事务提交。 */
    suspend fun setPatientArchived(patientId: String, archived: Boolean) = database.withTransaction {
        requireLocalPatient(patientId)
        val patients = database.patients()
        if (patients.isArchived(patientId) != archived) {
            if (archived) patients.archive(patientId) else patients.restore(patientId)
            log(if (archived) "PATIENT_ARCHIVED" else "PATIENT_RESTORED", patientId)
        }
    }

    /** 校验患者归属，开启新的预约周期并记录排期时间。 */
    suspend fun schedule(patientId: String, dueAt: Long) = database.withTransaction {
        requireLocalPatient(patientId)
        dao.savePlan(ClinicPlan(patientId, dueAt))
        log(PLAN_SCHEDULED, patientId)
    }

    /** 保存签署版本和签署人，审计仅关联签署记录标识。 */
    suspend fun confirmConsent(patientId: String, documentVersion: String, signer: String) = database.withTransaction {
        requireLocalPatient(patientId)
        require(documentVersion.isNotBlank() && signer.isNotBlank()) { "同意书版本和签署人不能为空" }
        val now = System.currentTimeMillis()
        val consent = ClinicConsent(UUID.randomUUID().toString(), patientId, documentVersion, signer, now)
        dao.insertConsent(consent)
        writeAudit("CONSENT_CONFIRMED", consent.id, now)
    }

    /** 撤回现有同意；重复撤回不会增加审计记录。 */
    suspend fun revokeConsent(patientId: String, consentId: String) {
        database.withTransaction {
            requireLocalPatient(patientId)
            if (dao.revokeConsent(patientId, consentId) > 0) log("CONSENT_REVOKED", consentId)
        }
    }

    /** 从已归档采集的病灶确定患者，保存结论并按拍摄时间判断是否完成预约。 */
    internal suspend fun submitConclusion(
        captureId: String,
        assessment: String,
        note: String,
        discrepancyReason: String,
        reviewedBasis: ClinicReviewBasis,
    ) = database.withTransaction {
        val capture = requireNotNull(database.captures().get(captureId)) { "当前工作区无此已归档采集" }
        val lesion = requireNotNull(database.lesions().get(capture.lesionId)) { "当前工作区无此病灶" }
        requireLocalPatient(lesion.patientId)
        val earlier = dao.earlierCaptures(capture.lesionId, capture.capturedAt).map { it.toDomain() }
        val basis = clinicReviewBasis(capture.toDomain(), earlier)
        check(basis == reviewedBasis) { "标准采集基线已变更，请重新确认" }
        val savedNote = basis.noteFor(assessment, note, discrepancyReason)

        val now = System.currentTimeMillis()
        dao.saveConclusion(ClinicConclusion(captureId, lesion.patientId, assessment, savedNote, now))
        val captureDate = Instant.ofEpochMilli(capture.capturedAt).atZone(clinicZone).toLocalDate()
        val plan = dao.plan(lesion.patientId)
        val completedAt = plan?.completedAt
        if (plan == null || completedAt != null) {
            val today = Instant.ofEpochMilli(now).atZone(clinicZone).toLocalDate()
            val alreadyCompletedToday = completedAt != null &&
                Instant.ofEpochMilli(completedAt).atZone(clinicZone).toLocalDate() == today
            if (captureDate == today && !alreadyCompletedToday) {
                dao.savePlan(ClinicPlan(lesion.patientId, capture.capturedAt, now))
            }
        } else {
            val dayStart = captureDate.atStartOfDay(clinicZone).toInstant().toEpochMilli()
            val nextDay = captureDate.plusDays(1).atStartOfDay(clinicZone).toInstant().toEpochMilli()
            dao.completeCurrentPlan(lesion.patientId, capture.capturedAt, dayStart, nextDay, now, PLAN_SCHEDULED)
        }
        writeAudit("CONCLUSION_SUBMITTED", captureId, now)
        if (basis.isOverride(assessment)) writeAudit("CONCLUSION_OVERRIDE", captureId, now)
    }

    /** 追加审计，仅接收操作代码和资源标识。 */
    suspend fun log(action: String, targetId: String) = writeAudit(action, targetId, System.currentTimeMillis())

    /** 确认患者存在于当前工作区。 */
    private suspend fun requireLocalPatient(patientId: String) {
        require(database.patients().get(patientId) != null) { "当前工作区无此患者" }
    }

    /** 业务记录与对应审计可共用同一时间戳。 */
    private suspend fun writeAudit(action: String, targetId: String, recordedAt: Long) {
        dao.insertAudit(ClinicAudit(UUID.randomUUID().toString(), actorId, action, targetId, recordedAt))
    }

    private companion object {
        const val PLAN_SCHEDULED = "FOLLOW_UP_SCHEDULED"
        val clinicZone = ZoneId.of("Asia/Shanghai")
    }
}

internal const val FIRST_RECORD_ASSESSMENT = "FIRST_RECORD"
internal const val RECORD_ONLY_ASSESSMENT = "RECORD_ONLY"
private const val REVIEW_OVERRIDE_PREFIX = "[clinic-review-override:v1] "

internal data class ClinicReviewAreaChange(val baselineId: String, val baselineCapturedAt: Long, val percent: Double) {
    val suggestedAssessment: String get() = when {
        !isClinicAreaChangeAttention(percent) -> "STABLE"
        percent > 0 -> "ENLARGED"
        else -> "SHRUNK"
    }
}

internal data class ClinicReviewBasis(val firstRecord: Boolean, val areaChange: ClinicReviewAreaChange? = null) {
    val prefillAssessment: String get() = when {
        areaChange != null -> areaChange.suggestedAssessment
        firstRecord -> FIRST_RECORD_ASSESSMENT
        else -> RECORD_ONLY_ASSESSMENT
    }
    val applicableAssessments: List<String> get() =
        if (areaChange != null) listOf("STABLE", "SHRUNK", "ENLARGED") else listOf(prefillAssessment)

    fun isOverride(assessment: String): Boolean =
        areaChange != null && assessment != areaChange.suggestedAssessment

    fun noteFor(assessment: String, note: String, discrepancyReason: String): String {
        require(assessment in applicableAssessments) { "无效的门诊结论" }
        val change = areaChange
        if (change == null || !isOverride(assessment)) return note
        require(discrepancyReason.isNotBlank()) { "请填写与系统建议不一致的原因" }
        val details = JsonObject().apply {
            addProperty("suggestedAssessment", change.suggestedAssessment)
            addProperty("baselineId", change.baselineId)
            addProperty("reason", discrepancyReason.trim())
        }
        return "$REVIEW_OVERRIDE_PREFIX$details\n$note"
    }
}

/** 系统建议只比较同病灶按拍摄时间相邻的两次有效标准面积。 */
internal fun clinicReviewBasis(current: CaptureRecord, records: List<CaptureRecord>): ClinicReviewBasis {
    val earlier = records.asSequence()
        .filter { it.id != current.id && it.lesionId == current.lesionId && it.capturedAt < current.capturedAt }
    if (!current.isStandardClinicCapture()) return ClinicReviewBasis(firstRecord = earlier.none())
    val baseline = earlier
        .filter(CaptureRecord::isStandardClinicCapture)
        .maxWithOrNull(compareBy<CaptureRecord> { it.capturedAt }.thenBy { it.id })
        ?: return ClinicReviewBasis(firstRecord = true)
    val percent = clinicAreaChangePercent(baseline.analysis?.areaMm2, current.analysis?.areaMm2)
        ?: return ClinicReviewBasis(firstRecord = false)
    return ClinicReviewBasis(firstRecord = false, areaChange = ClinicReviewAreaChange(baseline.id, baseline.capturedAt, percent))
}

internal data class ClinicReviewNote(
    val note: String,
    val discrepancyReason: String? = null,
    val suggestedAssessment: String? = null,
    val baselineId: String? = null,
)

/** 旧版纯文本说明原样保留。 */
internal fun decodeClinicReviewNote(value: String): ClinicReviewNote {
    if (!value.startsWith(REVIEW_OVERRIDE_PREFIX) || '\n' !in value) return ClinicReviewNote(value)
    return runCatching {
        val details = JsonParser.parseString(value.substringBefore('\n').removePrefix(REVIEW_OVERRIDE_PREFIX)).asJsonObject
        val reason = details["reason"].asString
        val suggested = details["suggestedAssessment"].asString
        val baselineId = details["baselineId"].asString
        require(reason.isNotBlank() && baselineId.isNotBlank() && suggested in setOf("STABLE", "SHRUNK", "ENLARGED"))
        ClinicReviewNote(value.substringAfter('\n'), reason, suggested, baselineId)
    }.getOrDefault(ClinicReviewNote(value))
}

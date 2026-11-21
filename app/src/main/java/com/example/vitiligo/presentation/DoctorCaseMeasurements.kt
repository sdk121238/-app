package com.example.vitiligo.presentation

import com.example.vitiligo.data.local.WorkbenchLesionCapture
import com.example.vitiligo.domain.model.AnalysisResult
import com.example.vitiligo.domain.model.CalibrationInfo
import com.example.vitiligo.domain.model.CaptureRecord
import com.example.vitiligo.domain.model.isStandardClinicCapture

internal data class DoctorCaseArea(
    val latest: Double,
    val capturedAt: Long,
    val change: Double?,
    val trend: List<Double>,
)

/** 标准测量由近到远读取，趋势图按时间从左到右显示最近六次。 */
internal fun doctorCaseAreas(rows: List<WorkbenchLesionCapture>, patientId: String): Map<String, DoctorCaseArea> =
    rows.asSequence().filter { it.patientId == patientId }.groupBy { it.lesionId }.mapNotNull { (lesionId, captures) ->
        val measurements = captures.asSequence().mapNotNull { row ->
            row.standardArea()?.let { requireNotNull(row.capturedAt) to it }
        }.distinctBy { (capturedAt, _) -> capturedAt }.take(6).toList()
        val (capturedAt, latest) = measurements.firstOrNull() ?: return@mapNotNull null
        lesionId to DoctorCaseArea(latest, capturedAt, measurements.getOrNull(1)?.let { latest - it.second },
            measurements.asReversed().map { it.second })
    }.toMap()

/** 从轻量投影还原判定所需字段，复用报告使用的领域规则。 */
internal fun WorkbenchLesionCapture.standardArea(): Double? {
    val capture = CaptureRecord(
        id = captureId ?: return null,
        lesionId = lesionId,
        imagePath = "",
        capturedAt = capturedAt ?: return null,
        deviceModel = "",
        calibration = markerId?.let { CalibrationInfo(it, 0.0, pixelsPerMm ?: 0.0, qualityScore = 0.0) },
        analysis = AnalysisResult(areaMm2 = areaMm2, isValid = analysisValid == true),
        source = source.orEmpty(),
        referenceOnly = referenceOnly,
        metadataJson = metadataJson.orEmpty(),
    )
    return capture.standardClinicArea()
}

/** 统一排除历史照片、参考照片和缺少有效测量的记录。 */
internal fun CaptureRecord.standardClinicArea(): Double? =
    if (isStandardClinicCapture()) analysis?.areaMm2 else null

/** 同一小斑点的曲线和手账采用最近一次测量的算法、标定版本，避免混合计量口径。 */
internal fun compatibleMeasurementRecords(records: List<CaptureRecord>): List<CaptureRecord> {
    fun version(record: CaptureRecord): String? = runCatching {
        com.google.gson.JsonParser.parseString(record.metadataJson).asJsonObject["calibrationVersion"]
            ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
    }.getOrNull()?.takeIf(String::isNotBlank)
    val measured = records.filter { it.standardClinicArea() != null }.sortedBy { it.capturedAt }
    val latest = measured.lastOrNull() ?: return emptyList()
    val calibration = version(latest) ?: return emptyList()
    return measured.filter { it.lesionId == latest.lesionId && version(it) == calibration &&
        it.analysis?.algorithmVersion == latest.analysis?.algorithmVersion }
}

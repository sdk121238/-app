package com.example.vitiligo.presentation

import com.example.vitiligo.data.local.ClinicRecordRow
import com.example.vitiligo.domain.model.AnalysisResult
import com.example.vitiligo.domain.model.CalibrationInfo
import com.example.vitiligo.domain.model.CaptureRecord
import com.example.vitiligo.domain.model.ImagePoint
import com.example.vitiligo.domain.model.LesionAnnotation
import com.example.vitiligo.domain.model.MANUAL_CALIBRATION_ID
import com.example.vitiligo.domain.model.clinicAreaChangePercent
import com.example.vitiligo.domain.model.isClinicAreaChangeAttention
import com.google.gson.JsonParser

internal data class ClinicRecordMeasurement(val areaMm2: Double, val changePercent: Double?) {
    val needsAttention: Boolean get() = changePercent?.let(::isClinicAreaChangeAttention) == true
}

internal enum class ClinicRecordQuality(val label: String) {
    GALLERY("相册导入 · 不纳入趋势"),
    REFERENCE("仅供参考"),
    GATE_FAILED("实时质控未通过"),
    PHOTO_FAILED("照片质控未通过 · 仅供参考"),
    MANUAL("旧记录 · 手动标定"),
    NONSTANDARD("非标准采集"),
    NO_MEASUREMENT("无可用标准测量"),
    UNKNOWN("旧版记录 · 无质控数据"),
}

/** Only report an actual QC failure if the record says the check ran and failed. */
internal fun ClinicRecordRow.qualityWithoutStandardMeasurement(): ClinicRecordQuality {
    // 该前缀由照片复核流程写入，不能把普通参考照或未执行检查的记录视为失败。
    if (qualityNote?.contains("照片质控未通过：") == true) return ClinicRecordQuality.PHOTO_FAILED
    if (referenceOnly == true) return ClinicRecordQuality.REFERENCE
    if (markerId == MANUAL_CALIBRATION_ID) return ClinicRecordQuality.MANUAL
    if (source == "GALLERY") return ClinicRecordQuality.GALLERY
    val metadata = runCatching { JsonParser.parseString(metadataJson).asJsonObject }.getOrNull()
    val liveQc = metadata?.get("liveQc")?.takeIf { it.isJsonObject }?.asJsonObject
    val gateExecuted = liveQc?.get("liveGateExecuted")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean
    val gatePassed = liveQc?.get("markerGatePassed")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean
    if (gateExecuted == true && gatePassed == false) return ClinicRecordQuality.GATE_FAILED
    val kind = metadata?.get("clinicCaptureKind")?.takeIf { it.isJsonPrimitive }?.asString
    return when {
        kind == "NON_STANDARD" -> ClinicRecordQuality.NONSTANDARD
        kind == "STANDARD" || analysisValid == false -> ClinicRecordQuality.NO_MEASUREMENT
        else -> ClinicRecordQuality.UNKNOWN
    }
}

/** The DAO returns newest first, then descending ID. Use the same strictly earlier baseline as the review workflow. */
internal fun clinicRecordMeasurements(rows: List<ClinicRecordRow>): Map<String, ClinicRecordMeasurement> {
    val previousByLesion = mutableMapOf<String, ClinicRecordBaseline>()
    return buildMap {
        for (row in rows.asReversed()) {
            val area = row.standardArea() ?: continue
            val last = previousByLesion[row.lesionId]
            val previous = if (last?.capturedAt == row.capturedAt) last.earlierArea else last?.area
            previousByLesion[row.lesionId] = ClinicRecordBaseline(row.capturedAt, area, previous)
            put(row.captureId, ClinicRecordMeasurement(area, clinicAreaChangePercent(previous, area)))
        }
    }
}

private data class ClinicRecordBaseline(val capturedAt: Long, val area: Double, val earlierArea: Double?)

internal fun clinicRecordConfirmationLabel(assessment: String?): String? {
    if (assessment.isNullOrBlank()) return null
    return clinicAssessmentLabel(assessment)?.let { "医生确认 · $it" } ?: "医生确认"
}

/** The square viewport and outline are both expressed in decoded bitmap pixels. */
internal data class RecordThumbnailViewport(
    val left: Float,
    val top: Float,
    val side: Float,
    val outline: List<ImagePoint>,
)

internal fun recordThumbnailViewport(width: Int, height: Int, annotation: LesionAnnotation?): RecordThumbnailViewport {
    val imageWidth = width.toFloat()
    val imageHeight = height.toFloat()
    val fullSide = maxOf(imageWidth, imageHeight)
    val fullPhoto = RecordThumbnailViewport((imageWidth - fullSide) / 2, (imageHeight - fullSide) / 2, fullSide, emptyList())
    if (annotation == null || annotation.imageWidth <= 0 || annotation.imageHeight <= 0 || annotation.points.size < 3) {
        return fullPhoto
    }
    val scaleX = imageWidth / annotation.imageWidth
    val scaleY = imageHeight / annotation.imageHeight
    val outline = annotation.points.map { point ->
        if (point.x !in 0f..annotation.imageWidth.toFloat() || point.y !in 0f..annotation.imageHeight.toFloat()) {
            return fullPhoto
        }
        ImagePoint(point.x * scaleX, point.y * scaleY)
    }
    val left = outline.minOf { it.x }
    val right = outline.maxOf { it.x }
    val top = outline.minOf { it.y }
    val bottom = outline.maxOf { it.y }
    if (left == right || top == bottom) return fullPhoto
    val side = (maxOf(right - left, bottom - top) * 1.4f)
        .coerceIn(minOf(imageWidth, imageHeight) / 4f, fullSide)
    return RecordThumbnailViewport(
        cropStart((left + right) / 2, side, imageWidth),
        cropStart((top + bottom) / 2, side, imageHeight),
        side,
        outline,
    )
}

private fun cropStart(center: Float, side: Float, length: Float): Float =
    if (side >= length) (length - side) / 2 else (center - side / 2).coerceIn(0f, length - side)

private fun ClinicRecordRow.standardArea(): Double? {
    if (areaMm2 == null || analysisValid != true || markerId == null || pixelsPerMm == null) return null
    return CaptureRecord(
        id = captureId, lesionId = lesionId, imagePath = imagePath, capturedAt = capturedAt, deviceModel = "",
        calibration = CalibrationInfo(markerId, 0.0, pixelsPerMm, qualityScore = 0.0),
        analysis = AnalysisResult(areaMm2 = areaMm2, isValid = true),
        source = source, referenceOnly = referenceOnly, metadataJson = metadataJson,
    ).standardClinicArea()
}

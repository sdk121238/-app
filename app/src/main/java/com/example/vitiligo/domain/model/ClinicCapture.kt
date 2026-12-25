package com.example.vitiligo.domain.model

import com.google.gson.JsonParser
import java.util.Locale
import kotlin.math.abs

internal const val CLINIC_STICKER_ID = "aruco-4x4-50-id-0"
internal const val MANUAL_CALIBRATION_ID = "manual-marker"
internal const val COLOR_REFERENCE_NOTE = "ΔE 为病灶与同一张照片中所选正常皮肤的色差。本应用仅展示测量值，不用于判断病情或疗效。"

/** 确认有门诊标准采集来源且有可用测量，未知旧记录只用于查看原图。 */
fun CaptureRecord.isStandardClinicCapture(): Boolean {
    if (source !in setOf("CAMERA", "CAMERA_LIVE") || calibration?.markerId != CLINIC_STICKER_ID || !hasFollowUpMeasurement()) return false
    return runCatching {
        val details = JsonParser.parseString(metadataJson).asJsonObject
        details["clinicCaptureKind"].asString == "STANDARD" &&
            (source == "CAMERA" || details["banlanOriginalSource"]?.asString == "CAMERA_LIVE" &&
                details.getAsJsonObject("liveQc")?.get("allChecksPassed")?.asBoolean == true)
    }.getOrDefault(false)
}

/** 仅转换展示单位，存储、接口及原始测量仍使用平方毫米。 */
internal fun formatClinicArea(areaMm2: Double?, signed: Boolean = false): String {
    val cm2 = areaMm2?.takeIf(Double::isFinite)?.div(100.0) ?: return "—"
    if (cm2 != 0.0 && abs(cm2) < 0.05) return if (!signed) "<0.1 cm²" else "<0.1 cm²（${if (cm2 > 0) "增加" else "减少"}）"
    return String.format(Locale.SIMPLIFIED_CHINESE, if (signed && cm2 != 0.0) "%+.1f cm²" else "%.1f cm²", cm2)
}

/** 调用者先筛出同一病灶的标准记录，计算时使用原始面积。 */
internal fun clinicAreaChangePercent(baselineMm2: Double?, currentMm2: Double?): Double? {
    if (baselineMm2 == null || !baselineMm2.isFinite() || baselineMm2 <= 0.0) return null
    if (currentMm2 == null || !currentMm2.isFinite() || currentMm2 <= 0.0) return null
    return ((currentMm2 - baselineMm2) / baselineMm2 * 100.0).takeIf(Double::isFinite)
}

/** 本机复核提醒的默认阈值，仅用于工作排序和医生确认前的建议。 */
internal const val AREA_CHANGE_ATTENTION_PERCENT = 30.0

internal fun isClinicAreaChangeAttention(percent: Double): Boolean =
    percent.isFinite() && abs(percent) >= AREA_CHANGE_ATTENTION_PERCENT

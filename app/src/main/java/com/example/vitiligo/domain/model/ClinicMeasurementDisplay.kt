package com.example.vitiligo.domain.model

import java.util.Locale
import kotlin.math.abs

internal const val CLINIC_STICKER_ID = "aruco-4x4-50-id-0"
internal const val MANUAL_CALIBRATION_ID = "manual-marker"
internal const val COLOR_REFERENCE_NOTE = "ΔE 为病灶与同一张照片中所选正常皮肤的色差。本应用仅展示测量值，不用于判断病情或疗效。"

/** 仅转换展示单位；存储、接口及原始测量仍使用平方毫米。 */
internal fun formatClinicArea(areaMm2: Double?, signed: Boolean = false): String {
    val cm2 = areaMm2?.takeIf(Double::isFinite)?.div(100.0) ?: return "—"
    if (cm2 != 0.0 && abs(cm2) < 0.05) return if (!signed) "<0.1 cm²" else "<0.1 cm²（${if (cm2 > 0) "增加" else "减少"}）"
    return String.format(Locale.SIMPLIFIED_CHINESE, if (signed && cm2 != 0.0) "%+.1f cm²" else "%.1f cm²", cm2)
}

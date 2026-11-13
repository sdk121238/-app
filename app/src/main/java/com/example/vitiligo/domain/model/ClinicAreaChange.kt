package com.example.vitiligo.domain.model

import kotlin.math.abs

/** 本机复核提醒的默认阈值。仅用于工作排序和医生确认前的建议。 */
internal const val AREA_CHANGE_ATTENTION_PERCENT = 30.0

/** 调用者先筛出同一病灶的标准记录，计算时使用原始面积。 */
internal fun clinicAreaChangePercent(baselineMm2: Double?, currentMm2: Double?): Double? {
    if (baselineMm2 == null || !baselineMm2.isFinite() || baselineMm2 <= 0.0) return null
    if (currentMm2 == null || !currentMm2.isFinite() || currentMm2 <= 0.0) return null
    return ((currentMm2 - baselineMm2) / baselineMm2 * 100.0).takeIf(Double::isFinite)
}

internal fun isClinicAreaChangeAttention(percent: Double): Boolean =
    percent.isFinite() && abs(percent) >= AREA_CHANGE_ATTENTION_PERCENT

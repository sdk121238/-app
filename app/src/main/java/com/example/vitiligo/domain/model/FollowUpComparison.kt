package com.example.vitiligo.domain.model

/** 复诊差值至少需要有效面积和标定尺度，参考照片仅参与原图对比。 */
internal fun CaptureRecord.hasFollowUpMeasurement(): Boolean =
    referenceOnly != true && analysis?.isValid == true &&
        analysis.areaMm2?.let { it.isFinite() && it > 0.0 } == true &&
        calibration?.pixelsPerMm?.let { it.isFinite() && it > 0.0 } == true

/** 从同病灶的时间顺序快照中选择较早记录，优先有有效测量的照片。 */
internal fun earlierFollowUp(
    chronological: List<CaptureRecord>,
    current: CaptureRecord,
    firstBaseline: Boolean,
    standardOnly: Boolean = false,
): CaptureRecord? {
    val currentIndex = chronological.indexOfFirst { it.id == current.id }
    if (currentIndex < 0) return null
    val previous = chronological.take(currentIndex)
    val candidates = if (firstBaseline) previous else previous.asReversed()
    val eligible = if (standardOnly) CaptureRecord::isStandardClinicCapture else CaptureRecord::hasFollowUpMeasurement
    return if (eligible(current)) {
        candidates.firstOrNull(eligible) ?: candidates.firstOrNull()
    } else candidates.firstOrNull()
}

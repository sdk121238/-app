package com.example.vitiligo.presentation

import com.example.vitiligo.domain.model.AnalysisResult
import com.example.vitiligo.domain.model.CalibrationInfo
import com.example.vitiligo.domain.model.CaptureRecord
import com.example.vitiligo.domain.model.earlierFollowUp
import com.example.vitiligo.domain.model.hasFollowUpMeasurement
import org.junit.Assert.*
import org.junit.Test

/** 复诊默认对比只能使用本次记录之前的同病灶照片。 */
class FollowUpComparisonTest {
    /** 上次可比记录跳过仅照片记录，首次基线采用最早的有效测量。 */
    @Test fun selectsPreviousMeasuredCaptureOrFirstBaseline() {
        val first = capture("first", 1)
        val previous = capture("previous", 2)
        val current = capture("saved", 4)
        val records = listOf(first, previous, capture("photo", 3, measured = false), current, capture("later", 5))
        assertEquals(previous, earlierFollowUp(records, current, firstBaseline = false))
        assertEquals(first, earlierFollowUp(records, current, firstBaseline = true))
    }

    /** 只有参考照片时仍允许并排查看，并保持测量状态为不可用。 */
    @Test fun retainsPhotoComparisonWhenNoMeasuredBaselineExists() {
        val reference = capture("reference", 1).copy(referenceOnly = true)
        val current = capture("saved", 2)
        assertFalse(reference.hasFollowUpMeasurement())
        assertEquals(reference, earlierFollowUp(listOf(reference, current), current, firstBaseline = false))
        assertNull(earlierFollowUp(listOf(current, capture("later", 3)), current, firstBaseline = false))
    }

    /** 量化差值需要有效面积和实际标定尺度，旧记录缺尺度时只保留原图。 */
    @Test fun rejectsUncalibratedOrNonFiniteMeasurements() {
        assertFalse(capture("a", 1).copy(calibration = null).hasFollowUpMeasurement())
        assertFalse(capture("b", 2).copy(analysis = AnalysisResult(areaMm2 = Double.NaN)).hasFollowUpMeasurement())
    }

    /** 构造用于选择和测量校验的最小历史记录。 */
    private fun capture(id: String, time: Long, measured: Boolean = true) = CaptureRecord(
        id, "lesion", "image-$id", time,
        calibration = if (measured) CalibrationInfo("marker", 20.0, 2.0, qualityScore = 1.0) else null,
        analysis = if (measured) AnalysisResult(areaMm2 = 10.0) else null,
        deviceModel = "test",
    )
}

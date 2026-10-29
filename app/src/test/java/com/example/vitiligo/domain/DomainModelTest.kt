/** 领域算法规则测试：覆盖尺度换算、无标记拒绝、质量门槛和历史配准前置条件。 */
package com.example.vitiligo.domain

import com.example.vitiligo.domain.analysis.*
import com.example.vitiligo.domain.model.LabColor
import org.junit.Assert.*
import org.junit.Test

class DomainModelTest {
    @Test fun knownScaleProducesAreaInSquareMillimeters() {
        val calibration = BasicCalibrationAnalyzer().analyze("marker", 10.0, 100.0).getOrThrow()
        val result = BasicLesionAnalyzer().analyze(1000, LabColor(80.0, 0.0, 0.0), LabColor(90.0, 0.0, 0.0), calibration)
        assertEquals(10.0, result.areaMm2!!, 0.0001)
    }

    @Test fun missingMarkerIsRejected() {
        assertTrue(BasicCalibrationAnalyzer().analyze(null, 10.0, 100.0).isFailure)
    }

    @Test fun badQualityDoesNotPass() {
        val report = BasicQualityChecker().check(0.2, 0.5, true)
        assertFalse(report.passed)
        assertTrue(report.issues.any { it.contains("清晰度") })
    }

    @Test fun unreliableHistoryAlignmentIsRejected() {
        val result = BasicHistoryAligner().align(false, 1.0)
        assertFalse(result.usable)
        assertNotNull(result.reason)
    }
}

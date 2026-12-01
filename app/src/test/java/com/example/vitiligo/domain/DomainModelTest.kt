/** 当前基础测量规则测试：覆盖尺度换算和缺少标记时的拒绝。 */
package com.example.vitiligo.domain

import com.example.vitiligo.domain.analysis.*
import com.example.vitiligo.domain.model.LabColor
import org.junit.Assert.*
import org.junit.Test

class DomainModelTest {
    /** 验证已知标尺下的像素面积正确换算为平方毫米。 */
    @Test fun knownScaleProducesAreaInSquareMillimeters() {
        val calibration = BasicCalibrationAnalyzer().analyze("marker", 10.0, 100.0).getOrThrow()
        val result = BasicLesionAnalyzer().analyze(1000, LabColor(80.0, 0.0, 0.0), LabColor(90.0, 0.0, 0.0), calibration)
        assertEquals(10.0, result.areaMm2!!, 0.0001)
    }

    /** 验证缺少标记时拒绝输出定量面积。 */
    @Test fun missingMarkerIsRejected() {
        assertTrue(BasicCalibrationAnalyzer().analyze(null, 10.0, 100.0).isFailure)
    }

}

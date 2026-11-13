package com.example.vitiligo.presentation

import com.example.vitiligo.domain.model.AnalysisResult
import com.example.vitiligo.domain.model.CalibrationInfo
import com.example.vitiligo.domain.model.CaptureRecord
import com.example.vitiligo.domain.model.CLINIC_STICKER_ID
import com.example.vitiligo.domain.model.MANUAL_CALIBRATION_ID
import com.example.vitiligo.domain.model.formatClinicArea
import com.example.vitiligo.domain.model.earlierFollowUp
import com.example.vitiligo.domain.model.isStandardClinicCapture
import org.junit.Assert.*
import org.junit.Test

class ClinicCapturePolicyTest {
    /** 即使相册记录或参考照带有面积，也不进入门诊标准统计。 */
    @Test fun excludesGalleryReferenceAndUnmarkedHistory() {
        val standard = capture("standard", 1)
        assertTrue(standard.isStandardClinicCapture())
        assertFalse(standard.copy(source = "GALLERY").isStandardClinicCapture())
        assertFalse(standard.copy(referenceOnly = true).isStandardClinicCapture())
        assertFalse(standard.copy(metadataJson = "{}").isStandardClinicCapture())
        assertFalse(standard.copy(calibration = standard.calibration?.copy(markerId = MANUAL_CALIBRATION_ID)).isStandardClinicCapture())
    }

    @Test fun areaDisplayConvertsSquareMillimetersBeforeRounding() {
        assertEquals("0.8 cm²", formatClinicArea(81.0))
        assertEquals("<0.1 cm²", formatClinicArea(3.0))
        assertEquals("-0.8 cm²", formatClinicArea(-81.0, signed = true))
        assertEquals("—", formatClinicArea(null))
    }

    /** 默认参照跳过最近一条非标准照片，取之前的合格记录。 */
    @Test fun clinicComparisonSelectsEarlierStandardCapture() {
        val standard = capture("standard", 1)
        val gallery = capture("gallery", 2).copy(source = "GALLERY")
        val current = capture("current", 3)
        assertEquals(standard, earlierFollowUp(listOf(standard, gallery, current), current, false, standardOnly = true))
    }

    /** 患者扫码只接受病例 UUID，链接或畸形短码不会进入导航。 */
    @Test fun acceptsPatientCodesButRejectsArbitraryUris() {
        val id = "12345678-abcd-4020-a987-0123456789ab"
        assertEquals(id, patientCodeId(id))
        assertEquals(id, patientCodeId("vitiligo:patient:$id"))
        assertNull(patientCodeId("https://example.invalid/$id"))
        assertNull(patientCodeId("1-2-3-4-5"))
    }

    /** 生成带标准来源和有效尺度的测量记录。 */
    private fun capture(id: String, time: Long) = CaptureRecord(id, "lesion", "image", time,
        calibration = CalibrationInfo(CLINIC_STICKER_ID, 20.0, 2.0, qualityScore = 1.0),
        analysis = AnalysisResult(areaMm2 = 5.0), deviceModel = "test", source = "CAMERA",
        metadataJson = """{"clinicCaptureKind":"STANDARD"}""")
}

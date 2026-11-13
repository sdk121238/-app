package com.example.vitiligo.presentation

import com.example.vitiligo.data.repository.clinicReviewBasis
import com.example.vitiligo.data.repository.decodeClinicReviewNote
import com.example.vitiligo.domain.model.AnalysisResult
import com.example.vitiligo.domain.model.CLINIC_STICKER_ID
import com.example.vitiligo.domain.model.CalibrationInfo
import com.example.vitiligo.domain.model.CaptureRecord
import org.junit.Assert.*
import org.junit.Test

class ClinicReviewPolicyTest {
    @Test fun firstStandardMeasurementHasOnlyFirstRecordConclusion() {
        val current = capture("current", 4, 100.0)
        val records = listOf(
            capture("gallery", 1, 20.0).copy(source = "GALLERY"),
            capture("other-lesion", 2, 20.0).copy(lesionId = "other"),
            capture("invalid", 3, 50.0).copy(analysis = AnalysisResult(areaMm2 = 50.0, isValid = false)),
            capture("same-time", 4, 20.0),
            capture("future", 5, 20.0),
        )
        val basis = clinicReviewBasis(current, records)
        assertTrue(basis.firstRecord)
        assertNull(basis.areaChange)
        assertEquals(listOf("FIRST_RECORD"), basis.applicableAssessments)
    }

    @Test fun thresholdsUseLatestValidStandardFromSameLesionInCaptureTime() {
        val current = capture("current", 6, 130.0)
        val baseline = capture("last-standard", 3, 100.0)
        val records = listOf(
            capture("reference", 5, 20.0).copy(referenceOnly = true),
            capture("other-lesion", 4, 20.0).copy(lesionId = "other"),
            current,
            capture("first-standard", 1, 300.0),
            baseline,
        )
        val basis = clinicReviewBasis(current, records)
        assertEquals(baseline.id, basis.areaChange?.baselineId)
        assertEquals(30.0, requireNotNull(basis.areaChange).percent, 0.0)
        assertEquals("ENLARGED", basis.prefillAssessment)
        assertEquals("SHRUNK", clinicReviewBasis(capture("current", 6, 70.0), records).prefillAssessment)
        assertEquals("STABLE", clinicReviewBasis(capture("current", 6, 129.99), records).prefillAssessment)
        assertEquals("STABLE", clinicReviewBasis(capture("current", 6, 70.01), records).prefillAssessment)
    }

    @Test fun laterReferenceHasOnlyRecordConclusionAndNoNumericSuggestion() {
        val current = capture("reference", 2, 130.0).copy(referenceOnly = true)
        val prior = capture("earlier-standard", 1, 100.0)
        val basis = clinicReviewBasis(current, listOf(prior))
        assertNull(basis.areaChange)
        assertEquals(listOf("RECORD_ONLY"), basis.applicableAssessments)
        assertEquals(listOf("RECORD_ONLY"),
            clinicReviewBasis(current, listOf(prior.copy(referenceOnly = true))).applicableAssessments)
        assertEquals(listOf("FIRST_RECORD"),
            clinicReviewBasis(current, listOf(prior.copy(lesionId = "other"))).applicableAssessments)
    }

    @Test fun differingDoctorConclusionRequiresReasonAndPreservesBothFields() {
        val basis = clinicReviewBasis(capture("current", 2, 130.0), listOf(capture("prior", 1, 100.0)))
        assertThrows(IllegalArgumentException::class.java) { basis.noteFor("STABLE", "补充说明", " ") }
        val savedNote = decodeClinicReviewNote(basis.noteFor("STABLE", "补充说明", "复核轮廓\n存在边缘偏差"))
        assertEquals("补充说明", savedNote.note)
        assertEquals("复核轮廓\n存在边缘偏差", savedNote.discrepancyReason)
        assertEquals("ENLARGED", savedNote.suggestedAssessment)
        assertEquals("prior", savedNote.baselineId)
        assertEquals("旧说明", decodeClinicReviewNote("旧说明").note)
        assertEquals("相同结论", basis.noteFor("ENLARGED", "相同结论", ""))
    }

    private fun capture(id: String, time: Long, areaMm2: Double) = CaptureRecord(
        id, "lesion", "image", time,
        calibration = CalibrationInfo(CLINIC_STICKER_ID, 20.0, 2.0, qualityScore = 1.0),
        analysis = AnalysisResult(areaMm2 = areaMm2), deviceModel = "test", source = "CAMERA",
        metadataJson = """{"clinicCaptureKind":"STANDARD"}""",
    )
}

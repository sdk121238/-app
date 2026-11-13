package com.example.vitiligo.presentation

import com.example.vitiligo.data.local.ClinicRecordRow
import com.example.vitiligo.domain.model.CLINIC_STICKER_ID
import com.example.vitiligo.domain.model.ImagePoint
import com.example.vitiligo.domain.model.LesionAnnotation
import com.example.vitiligo.domain.model.MANUAL_CALIBRATION_ID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClinicRecordsStateTest {
    @Test fun comparisonSkipsNonstandardAndOtherLesions() {
        val records = listOf(
            record("current", 4, 150.0),
            record("other", 3, 20.0, lesion = "other"),
            record("manual", 2, 50.0).copy(markerId = MANUAL_CALIBRATION_ID),
            record("reference", 2, 50.0, reference = true),
            record("prior", 1, 100.0),
        )
        val measurements = clinicRecordMeasurements(records)
        assertEquals(150.0, measurements.getValue("current").areaMm2, 0.0)
        assertEquals(50.0, requireNotNull(measurements.getValue("current").changePercent), 0.0)
        assertNull(measurements.getValue("other").changePercent)
        assertNull(measurements["reference"])
        assertNull(measurements["manual"])
        assertNull(measurements.getValue("prior").changePercent)
    }

    @Test fun attentionUsesBothInclusiveThresholdsAcrossConsecutiveValidStandardMeasurements() {
        val measurements = clinicRecordMeasurements(listOf(
            record("down", 7, 91.0),
            record("other", 6, 1.0, lesion = "other"),
            record("invalid", 5, 500.0).copy(analysisValid = false),
            record("up", 4, 130.0),
            record("reference", 3, 1.0, reference = true),
            record("baseline", 2, 100.0),
            record("first", 1, 80.0),
        ))

        assertTrue(measurements.getValue("down").needsAttention)
        assertTrue(measurements.getValue("up").needsAttention)
        assertFalse(measurements.getValue("baseline").needsAttention)
        assertFalse(measurements.getValue("first").needsAttention)
        assertFalse(measurements.getValue("other").needsAttention)
        assertNull(measurements["invalid"])
        assertNull(measurements["reference"])
    }

    @Test fun persistedFirstRecordShowsDoctorConfirmation() {
        assertEquals("医生确认 · 首次记录", clinicRecordConfirmationLabel("FIRST_RECORD"))
        assertEquals("医生确认 · 仅记录", clinicRecordConfirmationLabel("RECORD_ONLY"))
        assertEquals("医生确认 · 稳定", clinicRecordConfirmationLabel("STABLE"))
        assertNull(clinicRecordConfirmationLabel(null))
    }

    @Test fun aCaptureAtTheSameTimeDoesNotBecomeTheEarlierBaseline() {
        val measurements = clinicRecordMeasurements(listOf(
            record("next", 3, 260.0),
            record("second-b", 2, 200.0),
            record("second-a", 2, 125.0),
            record("first", 1, 100.0),
        ))

        assertEquals(100.0, requireNotNull(measurements.getValue("second-b").changePercent), 0.0)
        assertEquals(25.0, requireNotNull(measurements.getValue("second-a").changePercent), 0.0)
        assertEquals(30.0, requireNotNull(measurements.getValue("next").changePercent), 0.0)
    }

    @Test fun thumbnailKeepsSampledOutlineInTheCropNearThePhotoEdge() {
        val annotation = LesionAnnotation(
            points = listOf(ImagePoint(3600f, 1600f), ImagePoint(4000f, 1600f), ImagePoint(4000f, 2000f)),
            imageWidth = 4000,
            imageHeight = 2000,
        )

        val viewport = recordThumbnailViewport(400, 200, annotation)

        assertEquals(56f, viewport.side, 0.01f)
        assertEquals(344f, viewport.left, 0.01f)
        assertEquals(144f, viewport.top, 0.01f)
        assertEquals(listOf(ImagePoint(360f, 160f), ImagePoint(400f, 160f), ImagePoint(400f, 200f)), viewport.outline)
    }

    @Test fun corruptAnnotationFallsBackToTheFullPhotoWithoutAnOutline() {
        val annotation = LesionAnnotation(
            points = listOf(ImagePoint(10f, 10f), ImagePoint(Float.NaN, 100f), ImagePoint(60f, 80f)),
            imageWidth = 200,
            imageHeight = 400,
        )

        val viewport = recordThumbnailViewport(200, 400, annotation)

        assertEquals(400f, viewport.side, 0f)
        assertEquals(-100f, viewport.left, 0f)
        assertEquals(0f, viewport.top, 0f)
        assertTrue(viewport.outline.isEmpty())
    }

    @Test fun unknownOrUnrunQualityCheckIsNeverAReportedFailure() {
        val row = record("camera", 1, 100.0)
        assertEquals(ClinicRecordQuality.UNKNOWN, row.copy(metadataJson = "{}").qualityWithoutStandardMeasurement())
        val unrun = """{"clinicCaptureKind":"NON_STANDARD","liveQc":{"liveGateExecuted":false,"markerGatePassed":false}}"""
        assertEquals(ClinicRecordQuality.NONSTANDARD, row.copy(metadataJson = unrun).qualityWithoutStandardMeasurement())
        val failed = """{"clinicCaptureKind":"NON_STANDARD","liveQc":{"liveGateExecuted":true,"markerGatePassed":false}}"""
        assertEquals(ClinicRecordQuality.GATE_FAILED, row.copy(metadataJson = failed).qualityWithoutStandardMeasurement())
    }

    @Test fun confirmedFailedPhotoIsFlaggedEvenWhenSavedAsReference() {
        val row = record("failed-photo", 1, 100.0, reference = true)
        assertEquals(ClinicRecordQuality.PHOTO_FAILED,
            row.copy(qualityNote = "照片质控未通过：画面偏暗").qualityWithoutStandardMeasurement())
        assertEquals(ClinicRecordQuality.REFERENCE, row.qualityWithoutStandardMeasurement())
    }

    private fun record(id: String, time: Long, area: Double, lesion: String = "hand", reference: Boolean = false) =
        ClinicRecordRow(
            captureId = id, patientId = "patient", patientName = "患者",
            lesionId = lesion, bodySite = "手", lesionOrdinal = 1, capturedAt = time,
            referenceOnly = reference, assessment = null, imagePath = "",
            source = "CAMERA", metadataJson = """{"clinicCaptureKind":"STANDARD"}""",
            markerId = CLINIC_STICKER_ID, pixelsPerMm = 1.0, areaMm2 = area,
            analysisValid = true, qualityNote = null,
        )
}

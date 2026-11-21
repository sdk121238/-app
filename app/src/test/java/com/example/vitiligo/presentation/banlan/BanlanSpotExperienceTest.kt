package com.example.vitiligo.presentation.banlan

import com.example.vitiligo.domain.model.AnalysisResult
import com.example.vitiligo.domain.model.CLINIC_STICKER_ID
import com.example.vitiligo.domain.model.CalibrationInfo
import com.example.vitiligo.domain.model.CaptureRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BanlanSpotExperienceTest {
    @Test fun reusedTrendAndReportKeepOneSpotAndOneMeasurementVersion() {
        val first = measured("first").copy(capturedAt = 1)
        val changed = measured("changed").copy(capturedAt = 2,
            analysis = first.analysis?.copy(algorithmVersion = "banlan-segment-v1/v2"))
        val latest = changed.copy(id = "latest", capturedAt = 3)
        val appearance = latest.copy(id = "appearance", capturedAt = 4, referenceOnly = true)
        val output = com.example.vitiligo.presentation.compatibleMeasurementRecords(listOf(first, changed, latest, appearance))
        assertEquals(listOf(changed, latest), output)
    }
    @Test
    fun comparableMeasurementsUseRightMinusLeft() {
        val left = measured("left", area = 240.0, color = 8.0)
        val right = measured("right", area = 140.0, color = 10.0)

        assertEquals(BanlanMeasurementChange(areaCm2 = -1.0, colorDifference = 2.0), banlanMeasurementChange(left, right))
    }

    @Test
    fun changeRequiresMatchingSpotAndRecordedProvenance() {
        val left = measured("left")
        val right = measured("right")

        assertNull(banlanMeasurementChange(left, right.copy(lesionId = "another-spot")))
        assertNull(banlanMeasurementChange(left, right.copy(analysis = right.analysis!!.copy(algorithmVersion = "banlan-segment-v1/v2"))))
        assertNull(banlanMeasurementChange(left, measured("right", patchVersion = "patch-v2")))
        assertNull(banlanMeasurementChange(left, measured("right", patchVersion = "")))
        assertNull(banlanMeasurementChange(left, right.copy(referenceOnly = true)))
        assertNull(banlanMeasurementChange(left, right.copy(metadataJson = "{")))
        assertNull(banlanMeasurementChange(left, left))
        assertNull(banlanMeasurementChange(left, right.copy(capturedAt = 100)))
        assertNull(banlanMeasurementChange(left, right.copy(metadataJson = right.metadataJson.replace("200", "400"))))
    }

    @Test
    fun unavailableColorDoesNotHideComparableArea() {
        val left = measured("left", color = null)
        val right = measured("right", area = 300.0)

        assertEquals(BanlanMeasurementChange(areaCm2 = 1.0, colorDifference = null), banlanMeasurementChange(left, right))
    }

    @Test
    fun replacingADeletedSelectionKeepsTheOtherSide() {
        val newest = measured("newest").copy(capturedAt = 3)
        val middle = measured("middle").copy(capturedAt = 2)
        val oldest = measured("oldest").copy(capturedAt = 1)
        val records = listOf(newest, middle, oldest)

        assertEquals(middle to newest, banlanCompareSelection(records, null, null))
        assertEquals(middle to newest, banlanCompareSelection(records, middle.id, "deleted"))
        assertEquals(newest to oldest, banlanCompareSelection(records, "deleted", oldest.id))
        assertEquals(newest to middle, banlanCompareSelection(records, newest.id, middle.id))
        assertNull(banlanCompareSelection(listOf(newest), null, null))
    }

    private fun measured(
        id: String,
        area: Double = 200.0,
        color: Double? = 6.0,
        patchVersion: String = "patch-v1",
    ) = CaptureRecord(
        id = id,
        lesionId = "spot",
        imagePath = "",
        capturedAt = if (id == "right") 86_400_001L else 1L,
        deviceModel = "phone",
        source = "CAMERA_LIVE",
        referenceOnly = false,
        calibration = CalibrationInfo(CLINIC_STICKER_ID, 20.0, 5.0, qualityScore = 1.0),
        analysis = AnalysisResult(areaMm2 = area, colorDifference = color, algorithmVersion = "banlan-segment-v1/v1"),
        metadataJson = """{"clinicCaptureKind":"STANDARD","banlanOriginalSource":"CAMERA_LIVE","liveQc":{"allChecksPassed":true},"boxAreaMm2":200,"banlanCaptureType":"MEASURED","calibrationVersion":"$patchVersion"}""",
    )
}

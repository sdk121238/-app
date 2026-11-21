package com.example.vitiligo.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BanlanCaptureQualityTest {
    private val readyReport = LiveFrameReport(
        capturedAtElapsedMs = 100,
        markerStatus = LiveMarkerStatus.VALID,
        markerPixelsPerMm = 4.0,
        targetSizeRatio = 0.25,
        perspectiveRatio = 0.9,
        referenceBlocksVisible = true,
        meanExposure = 0.5,
        clippedPixelRatio = 0.0,
        sharpness = 4.0,
        stableFrames = 5,
        passesMarkerQualityChecks = true,
        canCapture = true,
        guidance = "internal detector feedback",
    )

    @Test
    fun stillPhotoAdviceDistinguishesSoftFocusFromExposure() {
        val clear = ImageQualityReport(0.5, 4.0, 1.0, emptyList())
        assertEquals(null, banlanPhotoQualityIssue(clear))
        assertEquals(BanlanAppearanceReason.BLURRED, banlanPhotoQualityIssue(clear.copy(edgeEnergy = 1.0)))
        assertEquals(BanlanAppearanceReason.DARK, banlanPhotoQualityIssue(clear.copy(meanExposure = 0.1)))
        assertEquals(BanlanAppearanceReason.BRIGHT, banlanPhotoQualityIssue(clear.copy(meanExposure = 0.95)))
    }

    @Test
    fun standardCaptureRequiresAlignmentAndAllLiveChecks() {
        assertTrue(quality(readyReport, aligned = false).canAlign)
        assertEquals("我已对准", quality(readyReport, aligned = false).banlanShutterLabel)
        assertTrue(quality(readyReport).canShoot)
        assertEquals("拍下来", quality(readyReport).banlanShutterLabel)
        assertEquals("等待识别小贴", quality(null).banlanShutterLabel)
        assertFalse(quality(readyReport.copy(canCapture = false)).canShoot)
        assertFalse(quality(readyReport.copy(markerPixelsPerMm = null)).canShoot)
        assertFalse(quality(readyReport.copy(meanExposure = Double.NaN)).canShoot)
    }

    @Test
    fun missingLockCapabilityPreservesAppearanceCaptureAndUsesConsumerCopy() {
        val decision = quality(readyReport, lockSupported = false)
        assertFalse(decision.canShoot)
        assertTrue(decision.canCaptureReference)
        assertEquals(BANLAN_LOCK_UNAVAILABLE, decision.guidance)
        assertEquals(listOf("小贴", "距离", "角度", "光线", "稳定", "对齐"), decision.checks.map { it.name })
    }

    @Test
    fun recognizedStickerCanStillBeOutsideTheRequiredFraming() {
        val offCenter = readyReport.copy(
            passesMarkerQualityChecks = false, canCapture = false,
            guidance = "请将病灶旁的标定贴移到取景框中央",
        )
        val decision = quality(offCenter)
        assertFalse(decision.canShoot)
        assertEquals("暂不能标准拍摄", decision.banlanShutterLabel)
        assertEquals("请将小斑点旁的小贴移到取景框中央", decision.guidance)
    }

    @Test
    fun aFailedLockRemainsVisibleEvenAfterLiveQualityRecovers() {
        val decision = quality(readyReport, feedback = BANLAN_LOCK_RETRY)
        assertTrue(decision.canShoot)
        assertEquals(BANLAN_LOCK_RETRY, decision.guidance)
        assertEquals(LiveStatusTone.Adjust, decision.tone)
    }

    private fun quality(
        report: LiveFrameReport?,
        aligned: Boolean = true,
        lockSupported: Boolean = true,
        feedback: String? = null,
    ) = banlanCaptureQuality(
        report, cameraReady = true, busy = false, openCvReady = true, lockSupported = lockSupported,
        aligned = aligned, referenceLoading = false, hasReference = false, lastCaptureFeedback = feedback,
    )
}

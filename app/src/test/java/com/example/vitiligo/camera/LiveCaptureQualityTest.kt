package com.example.vitiligo.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveCaptureQualityTest {
    @Test
    fun cameraReadinessAndBusyStateDisableBothShutters() {
        val starting = decide(report(), cameraReady = false)
        assertEquals(LiveCaptureStage.CameraNotReady, starting.stage)
        assertFalse(starting.canCapture)
        assertFalse(starting.canCaptureReference)

        val busy = decide(report(), busy = true)
        assertEquals(LiveCaptureStage.Busy, busy.stage)
        assertFalse(busy.canCapture)
        assertFalse(busy.canCaptureReference)
    }

    @Test
    fun missingFrameWrongMarkerAndInvalidScaleBlockStandardShutter() {
        val ready = report()
        val invalid = listOf(
            null,
            ready.copy(markerId = 1, markerStatus = LiveMarkerStatus.WRONG_ID),
            ready.copy(markerStatus = LiveMarkerStatus.UNDECODED),
            ready.copy(markerStatus = LiveMarkerStatus.INVALID_GEOMETRY),
            ready.copy(markerPixelsPerMm = null),
            ready.copy(markerPixelsPerMm = Double.NaN),
            ready.copy(markerPixelsPerMm = 0.0),
        )
        for (frame in invalid) {
            val decision = decide(frame, hasHistory = true)
            assertEquals(LiveCaptureStage.Recognition, decision.stage)
            assertFalse(decision.canCapture)
            assertTrue(decision.canCaptureReference)
        }
    }

    @Test
    fun failedQualityTakesPriorityOverPendingAlignment() {
        val decision = decide(
            report().copy(
                meanExposure = 0.10,
                stableFrames = 0,
                canCapture = false,
                passesMarkerQualityChecks = false,
                guidance = "病灶区域偏暗，请增加环境光",
            ),
            hasHistory = true,
        )
        assertEquals(LiveCaptureStage.Quality, decision.stage)
        assertEquals(LiveStatusTone.Fail, decision.checks.single { it.name == "曝光" }.status.tone)
        assertFalse(decision.canCapture)
    }

    @Test
    fun analyzerQualityGateBlocksAnOtherwiseStableReport() {
        val decision = decide(
            report().copy(passesMarkerQualityChecks = false, guidance = "请将标定贴移到画面中央"),
        )
        assertEquals(LiveCaptureStage.Quality, decision.stage)
        assertEquals("请将标定贴移到画面中央", decision.guidance)
        assertEquals(LiveStatusTone.Fail, decision.checks.single { it.name == "标定贴" }.status.tone)
        assertFalse(decision.canCapture)
        assertTrue(decision.canCaptureReference)
    }

    @Test
    fun historyConfirmationPrecedesStabilityAndManualShutter() {
        val settling = report().copy(stableFrames = 3, canCapture = false)
        val needsConfirmation = decide(settling, hasHistory = true)
        assertEquals(LiveCaptureStage.Alignment, needsConfirmation.stage)
        assertTrue(needsConfirmation.canAlign)
        assertFalse(needsConfirmation.canCapture)

        val needsStability = decide(settling, hasHistory = true, alignment = confirmedAlignment)
        assertEquals(LiveCaptureStage.Stabilizing, needsStability.stage)
        assertEquals("保持稳定 · 3/5", needsStability.guidance)
        assertFalse(needsStability.canCapture)

        val ready = decide(report(), hasHistory = true, alignment = confirmedAlignment)
        assertEquals(LiveCaptureStage.ManualReady, ready.stage)
        assertTrue(ready.canShoot)
    }

    @Test
    fun candidateIsPendingUntilRecognitionProvidesAValidScale() {
        val candidate = decide(report().copy(markerStatus = LiveMarkerStatus.UNDECODED))
        assertEquals("检测到方形候选，尚未解码", candidate.guidance)
        assertEquals(LiveStatusTone.Adjust, candidate.tone)
        assertFalse(candidate.canShoot)

        val recognized = decide(report()).checks.single { it.name == "标定贴" }
        assertEquals("已识别，比例已确定", recognized.status.label)
        assertEquals("比例 3.0 像素/mm", recognized.measurement)
    }

    @Test
    fun stabilityProgressStaysWithinTheFrameTarget() {
        val low = decide(report().copy(stableFrames = -1, canCapture = false))
        val high = decide(report().copy(stableFrames = 9, canCapture = false))
        assertEquals("保持稳定 · 0/5", low.guidance)
        assertEquals("保持稳定 · 5/5", high.guidance)
    }

    @Test
    fun historyLoadingBlocksAlignmentConfirmationButNotReferenceCapture() {
        val decision = liveCaptureDecision(
            report(), cameraReady = true, busy = false, openCvReady = true, cameraError = null,
            needsAlignment = true, manuallyAligned = false, referenceLoading = true,
        )
        assertEquals(LiveCaptureStage.Alignment, decision.stage)
        assertFalse(decision.canAlign)
        assertFalse(decision.canShoot)
        assertTrue(decision.canCaptureReference)
    }

    @Test
    fun referenceCaptureRemainsAvailableWhenFrameAnalysisIsUnavailable() {
        val decision = liveCaptureDecision(
            report(), cameraReady = true, busy = false, openCvReady = false, cameraError = null,
            needsAlignment = false, manuallyAligned = false, referenceLoading = false,
        )
        assertEquals(LiveCaptureStage.Recognition, decision.stage)
        assertFalse(decision.canShoot)
        assertTrue(decision.canCaptureReference)
    }

    @Test
    fun noHistorySkipsAlignmentAndOnlyMeasuredClarityAddsASeventhCheck() {
        val measured = decide(report())
        assertEquals(LiveCaptureStage.ManualReady, measured.stage)
        assertEquals(listOf("标定贴", "距离", "角度", "曝光", "对齐", "稳定", "清晰度"), measured.checks.map { it.name })
        assertEquals(LiveStatus("无需历史对齐", LiveStatusTone.Good), measured.checks.single { it.name == "对齐" }.status)
        assertEquals(6, decide(report().copy(sharpness = null)).checks.size)
        assertEquals(6, decide(null).checks.size)
    }

    private fun decide(
        report: LiveFrameReport?,
        hasHistory: Boolean = false,
        alignment: LiveStatus = LiveStatus("待目视确认", LiveStatusTone.Adjust),
        cameraReady: Boolean = true,
        busy: Boolean = false,
    ) = liveCaptureQuality(report, hasHistory, alignment, cameraReady, busy)

    private fun report() = LiveFrameReport(
        capturedAtElapsedMs = 0,
        markerId = 0,
        markerCount = 1,
        markerStatus = LiveMarkerStatus.VALID,
        markerPixelsPerMm = 3.0,
        targetSizeRatio = 0.25,
        perspectiveRatio = 0.90,
        referenceBlocksVisible = true,
        meanExposure = 0.50,
        clippedPixelRatio = 0.02,
        sharpness = 5.0,
        stableFrames = 5,
        guidance = "采集条件合格",
        canCapture = true,
        passesMarkerQualityChecks = true,
    )

    private val confirmedAlignment = LiveStatus("已目视确认", LiveStatusTone.Good)
}

package com.example.vitiligo.camera

import android.graphics.ImageFormat
import android.graphics.Rect
import android.media.Image
import androidx.camera.core.ImageInfo
import androidx.camera.core.ImageProxy
import androidx.camera.view.TransformExperimental
import androidx.camera.view.transform.CoordinateTransform
import androidx.camera.view.transform.ImageProxyTransformFactory
import androidx.camera.view.transform.OutputTransform
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.opencv.android.OpenCVLoader
import org.opencv.core.Mat
import org.opencv.objdetect.Objdetect
import java.lang.reflect.Proxy
import java.nio.ByteBuffer

@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(markerClass = [TransformExperimental::class])
class LiveCaptureAnalyzerDeviceTest {
    @Before
    fun loadOpenCv() {
        assertTrue(OpenCVLoader.initLocal())
    }

    @Test
    fun offsetPaddedCropMapsUnrotatedMarkerToPortraitCoordinates() {
        val frame = SyntheticFrame(sticker())
        val analysis = Analysis()
        val report = analysis.submit(frame)

        assertEquals(LiveMarkerStatus.VALID, report.markerStatus)
        assertEquals(4.0, requireNotNull(report.markerPixelsPerMm), 0.1)
        assertEquals(4, report.markerCorners.size)
        val first = report.markerCorners.first()
        assertEquals(108f, first.x, 1f)
        assertEquals(136f, first.y, 1f)

        val portraitOutput = ImageProxyTransformFactory().apply {
            setUsingCropRect(true)
            setUsingRotationDegrees(true)
        }.getOutputTransform(frame)
        val mapped = floatArrayOf(first.x, first.y)
        CoordinateTransform(requireNotNull(analysis.source), portraitOutput).mapPoints(mapped)
        assertEquals(CROP_HEIGHT - first.y, mapped[0], 0.01f)
        assertEquals(first.x, mapped[1], 0.01f)
    }

    @Test
    fun absentRejectedWrongMultipleClippedAndForeshortenedFramesPublishNoGeometry() {
        val analysis = Analysis()
        val rejected = scene().also { it.fillRect(130, 130, 80, 80, 0) }
        val multiple = sticker().also { it.drawMarker(id = 0, x = 360, y = 136) }
        val cases = listOf(
            scene() to LiveMarkerStatus.ABSENT,
            rejected to LiveMarkerStatus.UNDECODED,
            sticker(id = 1) to LiveMarkerStatus.WRONG_ID,
            multiple to LiveMarkerStatus.MULTIPLE,
            sticker(left = 312) to LiveMarkerStatus.INVALID_GEOMETRY,
            sticker(markerHeight = 40) to LiveMarkerStatus.INVALID_GEOMETRY,
        )

        cases.forEach { (pixels, status) ->
            val report = analysis.submit(SyntheticFrame(pixels))
            assertEquals(status, report.markerStatus)
            assertEquals(status != LiveMarkerStatus.ABSENT, report.markerCandidateDetected)
            assertEquals(when (status) {
                LiveMarkerStatus.WRONG_ID, LiveMarkerStatus.INVALID_GEOMETRY -> 1
                LiveMarkerStatus.MULTIPLE -> 2
                else -> 0
            }, report.markerCount)
            if (status == LiveMarkerStatus.UNDECODED) assertTrue(report.rejectedCandidateCount > 0)
            assertTrue(report.markerCorners.isEmpty())
            assertNull(report.markerPixelsPerMm)
            assertNull(analysis.source)
            assertFalse(report.canCapture)
        }
    }

    @Test
    fun fiveConsecutiveQualityFramesAreRequiredAfterExposureFailureAndMotion() {
        val analysis = Analysis()
        val good = sticker().also { it.fillRect(360, 130, 80, 80, 0) }
        repeat(4) { index ->
            val report = analysis.submit(SyntheticFrame(good))
            assertEquals(LiveMarkerStatus.VALID, report.markerStatus)
            assertTrue(report.rejectedCandidateCount > 0)
            assertTrue(report.passesMarkerQualityChecks)
            assertEquals(index + 1, report.stableFrames)
            assertFalse(report.canCapture)
        }

        val dark = analysis.submit(SyntheticFrame(sticker(background = 25)))
        assertEquals(LiveMarkerStatus.VALID, dark.markerStatus)
        assertFalse(dark.passesMarkerQualityChecks)
        assertEquals(0, dark.stableFrames)
        assertFalse(dark.canCapture)

        assertEquals(1, analysis.submit(SyntheticFrame(good)).stableFrames)
        assertEquals(2, analysis.submit(SyntheticFrame(good)).stableFrames)
        val shifted = sticker(left = 116)
        repeat(5) { index ->
            val report = analysis.submit(SyntheticFrame(shifted))
            assertTrue(report.passesMarkerQualityChecks)
            assertEquals(index + 1, report.stableFrames)
            assertEquals(index == 4, report.canCapture)
        }
        val missing = analysis.submit(SyntheticFrame(scene()))
        assertFalse(missing.canCapture)
        assertEquals(1, analysis.submit(SyntheticFrame(shifted)).stableFrames)
    }

    @Test
    fun consumerGateUsesAnalyzedFramesAndRequiresExplicitAlignment() {
        val analyzer = Analysis()
        fun decision(report: LiveFrameReport, aligned: Boolean) = banlanCaptureQuality(
            report, cameraReady = true, busy = false, openCvReady = true,
            lockSupported = true, aligned = aligned, referenceLoading = false, hasReference = false,
        )
        val absent = analyzer.submit(SyntheticFrame(scene()))
        assertEquals(LiveStatusTone.Fail, decision(absent, false).checks.first().status.tone)
        assertFalse(decision(absent, false).canShoot)

        val goodScene = sticker()
        repeat(4) {
            val report = analyzer.submit(SyntheticFrame(goodScene))
            assertFalse(decision(report, true).canShoot)
        }
        val stable = analyzer.submit(SyntheticFrame(goodScene))
        assertFalse(decision(stable, false).canShoot)
        assertTrue(decision(stable, false).canAlign)
        val ready = decision(stable, true)
        assertTrue(ready.checks.all { it.status.tone == LiveStatusTone.Good })
        assertTrue(ready.canShoot)

        val dark = analyzer.submit(SyntheticFrame(sticker(background = 25)))
        assertFalse(decision(dark, true).canShoot)
    }

    @Test
    fun invalidSceneFramesCannotAccumulateReferencePhotoStability() {
        val analysis = Analysis()
        repeat(5) {
            val dark = analysis.submit(SyntheticFrame(scene(background = 25)))
            assertEquals(LiveMarkerStatus.ABSENT, dark.markerStatus)
            assertEquals(0, dark.stableFrames)
            assertFalse(dark.canCapture)
        }
        repeat(5) { index ->
            val report = analysis.submit(SyntheticFrame(scene()))
            assertEquals(LiveMarkerStatus.ABSENT, report.markerStatus)
            assertEquals(index + 1, report.stableFrames)
            assertEquals(index == 4, report.canCapture)
            assertFalse(report.passesMarkerQualityChecks)
        }
    }

    private class Analysis {
        private lateinit var report: LiveFrameReport
        var source: OutputTransform? = null
            private set

        private val analyzer = LiveCaptureAnalyzer(LiveCaptureThresholds(minimumAnalysisIntervalMs = 0)) {
            result, transform ->
            report = result
            source = transform
        }

        fun submit(frame: SyntheticFrame): LiveFrameReport {
            analyzer.analyze(frame)
            assertTrue(frame.closed)
            return report
        }
    }

    private class SyntheticFrame(pixels: ByteArray) : ImageProxy {
        private var crop = Rect(37, 29, 37 + CROP_WIDTH, 29 + CROP_HEIGHT)
        private val luma = ByteBuffer.allocate(ROW_STRIDE * IMAGE_HEIGHT).apply {
            repeat(CROP_HEIGHT) { row ->
                position((crop.top + row) * ROW_STRIDE + crop.left)
                put(pixels, row * CROP_WIDTH, CROP_WIDTH)
            }
            rewind()
        }
        private val plane = object : ImageProxy.PlaneProxy {
            override fun getBuffer(): ByteBuffer = luma
            override fun getPixelStride() = 1
            override fun getRowStride() = ROW_STRIDE
        }
        private val info = ImageInfo::class.java.let { type ->
            type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, _ ->
                check(method.name == "getRotationDegrees")
                90
            })!!
        }
        var closed = false
            private set

        override fun close() { closed = true }
        override fun getCropRect() = Rect(crop)
        override fun setCropRect(rect: Rect?) { crop = rect ?: Rect(0, 0, width, height) }
        override fun getFormat() = ImageFormat.YUV_420_888
        override fun getHeight() = IMAGE_HEIGHT
        override fun getWidth() = IMAGE_WIDTH
        override fun getPlanes(): Array<ImageProxy.PlaneProxy> = arrayOf(plane)
        override fun getImageInfo(): ImageInfo = info
        @androidx.camera.core.ExperimentalGetImage
        override fun getImage(): Image? = null
    }

    private fun scene(background: Int = 140): ByteArray = ByteArray(CROP_WIDTH * CROP_HEIGHT) { index ->
        (background + (index / CROP_WIDTH / 4 % 2) * 16).toByte()
    }

    private fun sticker(id: Int = 0, left: Int = 100, background: Int = 140, markerHeight: Int = 80): ByteArray = scene(background).apply {
        val top = 120
        fillRect(left, top, 216, 112, 255)
        drawMarker(id, left + 8, top + 16, markerHeight)
        listOf(16, 128, 240).forEachIndexed { index, gray ->
            fillRect(left + 96 + index * 40, top + 16, 32, 80, gray)
        }
    }

    private fun ByteArray.drawMarker(id: Int, x: Int, y: Int, height: Int = 80) {
        val dictionary = Objdetect.getPredefinedDictionary(Objdetect.DICT_4X4_50)
        val marker = Mat()
        try {
            Objdetect.generateImageMarker(dictionary, id, 80, marker, 1)
            val pixels = ByteArray(80 * 80)
            marker.get(0, 0, pixels)
            repeat(height) { row ->
                val markerRow = row * 80 / height
                pixels.copyInto(this, (y + row) * CROP_WIDTH + x, markerRow * 80, (markerRow + 1) * 80)
            }
        } finally {
            marker.release()
        }
    }

    private fun ByteArray.fillRect(x: Int, y: Int, width: Int, height: Int, gray: Int) {
        val left = x.coerceIn(0, CROP_WIDTH)
        val right = (x + width).coerceIn(0, CROP_WIDTH)
        for (row in y.coerceAtLeast(0) until (y + height).coerceAtMost(CROP_HEIGHT)) {
            fill(gray.toByte(), row * CROP_WIDTH + left, row * CROP_WIDTH + right)
        }
    }

    private companion object {
        const val CROP_WIDTH = 480
        const val CROP_HEIGHT = 360
        const val IMAGE_WIDTH = 560
        const val IMAGE_HEIGHT = 420
        const val ROW_STRIDE = 576
    }
}

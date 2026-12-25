package com.example.vitiligo.presentation.banlan

import com.example.vitiligo.algorithms.*
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 用可手算的亮度、乱序曝光档和双波段参考检查自动调参与复验。 */
class SpectralAutomationTest {
    @get:Rule val temp = TemporaryFolder()
    private val controls = MateSpecControls(listOf("20","5","10"), 2, true, true, 10, 0, 20, 2, true, true, false)
    private fun frame(v: Int) = LiveHistogram.measure(IntArray(100) { v * 0x010101 }, 100)
    private val dark = SpectralReference(20,20,controls.optics(),listOf(480.0,660.0),
        List(2) { ReferenceBand(2.0, .1) }, 1000)
    private val white = dark.copy(bands = List(2) { ReferenceBand(102.0, 1.0) }, time = 2000)
    private val profile = SpectralMetrics.calibrate(dark, white)

    @Test fun actualClippedFractionAndHighlightOverride() {
        val h = LiveHistogram.measure(IntArray(100) { if (it == 0) -1 else 0xffaaaaaa.toInt() }, 100)
        assertEquals(.01, h.clipped, 0.0)
        assertEquals(170,h.p95)
        assertEquals(100,h.bins.sum())
        assertEquals(8, controls.recommend(h).gain)
        assertFalse(controls.recommend(frame(180)).adjustable)
    }

    @Test fun brighterUsesExposureBeforeGainAndRespectsBounds() {
        assertEquals(0, controls.recommend(frame(20)).exposure)
        val max = controls.copy(selectedExposure = 0)
        assertEquals(12, max.recommend(frame(25)).gain)
        assertFalse(max.copy(gain = 20).recommend(frame(15)).adjustable)
        assertFalse(controls.copy(exposureSupported = false, gainSupported = false).recommend(frame(20)).adjustable)
        assertEquals(1, controls.copy(gain = 0).recommend(frame(255)).exposure)
    }

    @Test fun waitsForStableAdviceAndStopsOnOscillation() {
        val run = ExposureRun()
        val darkAdvice = controls.recommend(frame(50))
        assertNull(run.next(controls, darkAdvice))
        assertEquals(darkAdvice, run.next(controls, darkAdvice))
        val next = controls.copy(selectedExposure = 0)
        val back = ExposureAdvice("bright", exposure = 2)
        assertNull(run.next(next,back))
        assertNull(run.next(next,back))
        assertTrue(run.finished)
    }

    @Test fun storageSurvivesReopenButRejectsOtherDevicesExpiredAndCorruptProfiles() {
        CalibrationStore(temp.root).save("unit",profile)
        val store = CalibrationStore(temp.root)
        assertEquals(profile,store.load("unit",2100))
        assertNull(store.load("other",2100))
        assertNull(store.load("unit",1000 + CalibrationPolicy.MAX_AGE))
        assertNull(store.load("unit",1999))
        File(temp.root,"unit.json").writeText("{")
        assertNull(store.load("unit",2100))
    }

    @Test fun activeProfileExpiresAndRequiresSameSettingsAndIdentity() {
        val verified = VerifiedCalibration("camera",profile,2000)
        assertTrue(verified.matches("camera",controls.optics(),3000))
        assertFalse(verified.matches("other",controls.optics(),3000))
        assertFalse(verified.matches("camera",controls.optics().copy(led=true),3000))
        assertFalse(verified.matches("camera",controls.optics(),2000 + CalibrationPolicy.CHECK_INTERVAL))
    }

    @Test fun whiteCheckRequiresEveryBandAndCompatibleSettings() {
        fun changed(value: Double) = white.copy(bands = listOf(white.bands[0], ReferenceBand(value, 1.0)))
        assertEquals(.1, CalibrationPolicy.verify(profile, changed(112.0),3000),1e-7)
        for (bad in listOf(changed(112.1),changed(91.9),white.copy(width=19),
            white.copy(wavelengths = listOf(480.0,670.0)),white.copy(settings=controls.optics().copy(gain=8)),
            white.copy(bands=List(2) { ReferenceBand(102.0,26.0) }))) {
            assertThrows(IllegalArgumentException::class.java) { CalibrationPolicy.verify(profile,bad,3000) }
        }
    }

    @Test fun rawFullScaleOnlyOnRecognizedLayout() {
        val file = File(temp.root,"frame.raw")
        file.writeBytes(ByteArray(17))
        assertNull(RawClipping.read(temp.root))
        file.writeBytes(ByteArray(864*648) { if (it % 4 == 0) -1 else 0 })
        assertEquals(RawClipping(8,.25),RawClipping.read(temp.root))
        file.writeBytes(ByteArray(864*648*2) { if (it % 4 < 3) -1 else 0 })
        assertEquals(RawClipping(16,.5),RawClipping.read(temp.root))
    }
}

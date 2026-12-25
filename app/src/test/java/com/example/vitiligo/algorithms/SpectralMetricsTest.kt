package com.example.vitiligo.algorithms

import java.nio.FloatBuffer
import org.junit.Assert.*
import org.junit.Test

/** 波段故意乱序，左右区域和黑白参考均有可手算的真值。 */
class SpectralMetricsTest {
    private val settings = OpticalSettings("20", 1, true)
    private fun cube(nm: List<Double?> = listOf(660.0, 560.0, 810.0), sample: (Int) -> Float) =
        object : SkinSpectrum {
            override val width = 18
            override val height = 10
            override val wavelengthsNm = nm
            override fun rawBand(index: Int) = FloatBuffer.wrap(FloatArray(180, sample))
        }
    private fun reference(value: Float) = SpectralMetrics.reference(cube { value }, settings, 100L)
    private val calibration = SpectralMetrics.calibrate(reference(2f), reference(102f))

    @Test fun calibratedMeansAndPairedCurvesUseSameScale() {
        val skin = cube { if (it % 18 < 9) 32f else 62f }
        val quality = SpectralMetrics.assess(skin, calibration)
        assertTrue(quality.calibrated)
        assertTrue(quality.warnings.isEmpty())
        assertEquals(.45, quality.bands.first().relative!!, 1e-8)
        val pair = RelativeSkinIndices.analyze(skin, SkinPoint(3,4), SkinPoint(13,4), 2)
        val points = SpectralMetrics.regions(skin, pair, calibration)
        assertEquals(listOf(560.0,660.0,810.0), points.map { it.x })
        assertEquals(.30, points.first().first, 1e-8)
        assertEquals(.60, points.first().second!!, 1e-8)
        assertEquals(32.0, SpectralMetrics.regions(skin, pair, null).first().first, 0.0)
    }

    @Test fun rejectsChangedSettingsUnknownExposureOrMismatchedWavelengths() {
        val white = calibration.white
        for (invalid in listOf(settings.copy(exposureMs="10"), settings.copy(gain=3), settings.copy(led=false))) {
            assertFalse(SpectralMetrics.matches(white, cube { 1f }, invalid))
            assertThrows(IllegalArgumentException::class.java) {
                SpectralMetrics.calibrate(calibration.dark, white.copy(settings=invalid))
            }
        }
        assertFalse(SpectralMetrics.matches(white, cube(listOf(560.0,660.0,810.0)) { 1f }, settings))
        assertThrows(IllegalArgumentException::class.java) {
            SpectralMetrics.reference(cube { 0f }, settings.copy(exposureMs=""), 0)
        }
    }

    @Test fun rejectsWeakUnevenAndMissingReferencesButAllowsDarkZero() {
        assertEquals(0.0, reference(0f).bands.first().mean, 0.0)
        assertThrows(IllegalArgumentException::class.java) { SpectralMetrics.calibrate(reference(99f), reference(100f)) }
        val uneven = SpectralMetrics.reference(cube { if (it % 2 == 0) 10f else 110f }, settings, 0)
        assertThrows(IllegalArgumentException::class.java) { SpectralMetrics.calibrate(reference(0f), uneven) }
        assertThrows(IllegalArgumentException::class.java) { reference(Float.NaN) }
    }

    @Test fun unknownOrInvalidDataDoesNotInventMeasurements() {
        val quality = SpectralMetrics.assess(cube(listOf(null)) { if (it % 2 == 0) Float.NaN else 0f })
        val row = quality.bands.single()
        assertNull(row.mean)
        assertNull(row.relative)
        assertNull(row.outsideFraction)
        assertEquals(0.0, row.validFraction, 0.0)
        assertTrue(quality.warnings.any { "波长" in it })
        assertTrue(quality.warnings.any { "不足" in it })
    }

    @Test fun outOfRangeSignalsAreFlaggedAndNotClipped() {
        val quality = SpectralMetrics.assess(cube { 122f }, calibration)
        assertTrue(quality.bands.all { it.flat && it.outsideFraction == 1.0 })
        assertEquals(1.20, quality.bands.first().relative!!, 1e-8)
        assertTrue(quality.warnings.any { "超出" in it })
    }
}

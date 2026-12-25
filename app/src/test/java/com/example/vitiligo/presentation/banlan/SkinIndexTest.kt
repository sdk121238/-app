package com.example.vitiligo.presentation.banlan

import com.example.vitiligo.algorithms.RelativeSkinIndices
import com.example.vitiligo.algorithms.SkinPoint
import com.example.vitiligo.algorithms.OpticalSettings
import com.example.vitiligo.algorithms.SpectralMetrics
import com.example.vitiligo.algorithms.ReferenceBand
import com.google.gson.JsonParser
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 全链路使用可手算的 BSQ，左右两半区域分别为 A 和 B。 */
class SkinIndexTest {
    @get:Rule val temp = TemporaryFolder()
    private val algorithm = RelativeSkinIndices
    private val a = SkinPoint(3, 4)
    private val b = SkinPoint(13, 4)
    private val normal = "wavelength units = nm\nwavelength = {560, 810, 660}"

    private fun fixture(
        fields: String = normal, sdk: String? = null, greenScale: Float = 1f,
        redScale: Float = 1f, invalid: List<Float> = emptyList(),
    ): File {
        val root = temp.newFolder()
        File(root, "sample.hdr").writeText("""ENVI
samples = 18
lines = 10
bands = 3
interleave = bsq
data type = 4
byte order = 1
header offset = 4
data ignore value = 9999
$fields""")
        val bytes = ByteBuffer.allocate(4 + 18 * 10 * 3 * 4).order(ByteOrder.BIG_ENDIAN).putInt(123)
        repeat(3) { band ->
            repeat(180) { i ->
                val left = i % 18 < 9
                val value = when (band) {
                    0 -> invalid.getOrNull(i - 74) ?: greenScale * if (left) 1f else 4f
                    1 -> 999f
                    else -> redScale * if (left) 4f else 8f
                }
                bytes.putFloat(value)
            }
        }
        File(root, "sample.bsq").writeBytes(bytes.array())
        if (sdk != null) File(root, "capture-metadata.json").writeText(sdk)
        return root
    }

    @Test fun savedReportUsesCaptureSettingsAndFallsBackToRawIfMissingOrDamaged() {
        val folder = fixture()
        val cube = SpectralCube.open(folder)
        val settings = OpticalSettings("15", 1, false)
        val base = SpectralMetrics.reference(cube, settings, 123)
        val profile = SpectralMetrics.calibrate(
            base.copy(bands = List(3) { ReferenceBand(0.0, 0.0) }),
            base.copy(bands = List(3) { ReferenceBand(10.0, 0.0) }))
        assertNull(SpectralReport.read(folder, cube).calibration)
        val report = SpectralReport.create(folder, settings, profile)
        assertEquals(.25, report.quality.bands[0].relative!!, 1e-8)
        assertEquals(report, SpectralReport.read(folder, cube))
        val changed = SpectralReport.create(folder, settings.copy(led = true), profile)
        assertNotNull(changed.note)
        assertFalse(changed.quality.calibrated)
        File(folder, "spectral-report.json").writeText("{")
        val recovered = SpectralReport.read(folder, cube)
        assertNull(recovered.calibration)
        assertEquals(2.5, recovered.quality.bands[0].mean!!, 1e-8)
    }

    @Test fun usesRawValuesNotStretchedPreviewAndInvertsWithReference() {
        val cube = SpectralCube.open(fixture())
        cube.pixels(2)
        val delta = algorithm.analyze(cube, a, b, 2)
        assertEquals(2, delta.channels.red.index)
        assertEquals(0, delta.channels.green?.index)
        assertEquals(13, delta.target.valid)
        assertEquals(30.102999566, delta.deltaMI, 1e-8)
        assertEquals(30.102999566, delta.deltaEI!!, 1e-8)
        val inverse = algorithm.analyze(cube, b, a, 2)
        assertEquals(-delta.deltaMI, inverse.deltaMI, 1e-8)
        assertEquals(-delta.deltaEI, inverse.deltaEI!!, 1e-8)
    }

    @Test fun sameSkinIsZeroAndPerBandGainCancels() {
        val cube = SpectralCube.open(fixture(greenScale = 5f, redScale = 2f))
        val delta = algorithm.analyze(cube, a, b, 2)
        assertEquals(30.103, delta.deltaMI, .001)
        assertEquals(30.103, delta.deltaEI!!, .001)
        val uniform = algorithm.analyze(cube, SkinPoint(2, 2), SkinPoint(6, 7), 2)
        assertEquals(0.0, uniform.deltaMI, 0.0)
        assertEquals(0.0, uniform.deltaEI!!, 0.0)
    }

    @Test fun rejectsOverlapAndClippedRegions() {
        val cube = SpectralCube.open(fixture())
        for (bad in listOf(a, SkinPoint(7, 4), SkinPoint(17, 5))) {
            assertThrows(IllegalArgumentException::class.java) { algorithm.analyze(cube, a, bad, 2) }
        }
    }

    @Test fun usesSameMaskAndRejectsExcessiveInvalidSamples() {
        for (value in listOf(0f, -2f, Float.NaN, Float.POSITIVE_INFINITY, 9999f)) {
            val cube = SpectralCube.open(fixture(invalid = listOf(value)))
            val delta = algorithm.analyze(cube, a, b, 2)
            assertEquals(12, delta.target.valid)
            assertEquals(4.0, delta.target.red, 0.0)
            val broken = SpectralCube.open(fixture(invalid = listOf(value, value)))
            assertThrows(IllegalArgumentException::class.java) { algorithm.analyze(broken, a, b, 2) }
        }
    }

    @Test fun validatesUnitsQualityFlagsAndMissingChannels() {
        val microns = SpectralCube.open(fixture("wavelength units = um\nwavelength = {0.56,0.81,0.66}"))
        assertEquals(660.0, algorithm.select(microns).red.nm, .001)
        val noGreen = SpectralCube.open(fixture("$normal\nbbl = {0,1,1}"))
        assertNull(algorithm.analyze(noGreen, a, b, 2).deltaEI)
        for (bad in listOf("", "wavelength = {560,810,660}", "$normal\nbbl = {1,1,0}", normal.replace("660", "700"))) {
            assertThrows(IllegalArgumentException::class.java) { algorithm.select(SpectralCube.open(fixture(bad))) }
        }
    }

    @Test fun sdkUsesExplicitIndicesAndRejectsConflicts() {
        val sdk = """{"spectralBandsNm":[{"index":2,"nm":660},{"index":0,"nm":560},{"index":1,"nm":810}]}"""
        assertEquals(2, algorithm.select(SpectralCube.open(fixture("", sdk))).red.index)
        val legacy = """{"bandMetadata":"[SpectralBand(index=0, wavelengthNm=560.0), SpectralBand(index=1, wavelengthNm=810.0), SpectralBand(index=2, wavelengthNm=660.0)]"}"""
        assertEquals(2, algorithm.select(SpectralCube.open(fixture("", legacy))).red.index)
        assertThrows(IllegalArgumentException::class.java) {
            algorithm.select(SpectralCube.open(fixture(normal, sdk.replace("660", "650"))))
        }
        assertThrows(IllegalArgumentException::class.java) {
            algorithm.select(SpectralCube.open(fixture("", sdk.replace("index\":2", "index\":1"))))
        }
    }

    @Test fun savedCoordinatesAndValuesFollowThisAcquisitionOnly() {
        val folder = fixture()
        val cube = SpectralCube.open(folder)
        val result = algorithm.analyze(cube, a, b, 2)
        SkinIndexStore.save(folder, cube, result)
        val json = JsonParser.parseString(File(folder, "skin-indices.json").readText()).asJsonObject
        assertEquals(result.deltaMI, json["deltaMI"].asDouble, 0.0)
        assertEquals(a, SkinIndexStore.read(folder, cube, algorithm.version)?.target)
        assertNull(SkinIndexStore.read(folder, cube, "other"))
        assertNull(SkinIndexStore.read(fixture(), cube, algorithm.version))
        SkinIndexStore.save(folder, cube, algorithm.analyze(cube, b, a, 2))
        assertEquals(b, SkinIndexStore.read(folder, cube, algorithm.version)?.target)
    }
}

package com.example.vitiligo.presentation.banlan

import com.example.vitiligo.algorithms.*
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 人工输入只验证公式、坐标和数据质量控制，不代表仪器测量精度。 */
class SkinMapsTest {
    @get:Rule val temp = TemporaryFolder()
    private val algorithm = RelativeSkinMaps
    private val b = MapReference(SkinPoint(13,4),2)
    private fun cube(wave: List<Double?>, data: (Int,Int) -> Float) = object : SkinSpectrum {
        override val width = 18
        override val height = 10
        override val wavelengthsNm = wave
        override fun rawBand(index: Int) = FloatBuffer.wrap(FloatArray(width * height) { data(index,it) })
    }

    @Test fun thumbMatchesExistingABButCannotMeasureWater() {
        val nm = listOf(415.5,431.5,441.25,453.75,461.0,476.0,484.75,511.0,547.25,575.75,589.25,608.5,627.25,654.75,664.5)
        val sample = cube(nm) { i, p ->
            if (p % 18 >= 9) 8f else when(i) { 14 -> 4f; 8 -> 2f; else -> 12f }
        }
        val indices = RelativeSkinIndices.analyze(sample,SkinPoint(3,4),b.center,2)
        val pigment = algorithm.compute(sample,SkinMetric.PIGMENT,b)
        val blood = algorithm.compute(sample,SkinMetric.HEMOGLOBIN,b)
        assertEquals(listOf(664.5,547.25),blood.bands.map { it.nm })
        assertEquals(indices.deltaMI,pigment.values[75].toDouble(),1e-4)
        assertEquals(indices.deltaEI!!,blood.values[75].toDouble(),1e-4)
        assertEquals(0f,blood.values[85],1e-6f)
        assertTrue(algorithm.bands(sample,SkinMetric.WATER).isEmpty())
        assertThrows(IllegalArgumentException::class.java) { algorithm.compute(sample,SkinMetric.WATER) }
    }

    @Test fun independentWaterSignalAndBandGainCancelAgainstReference() {
        val sample = cube(listOf(970.0,850.0)) { i,p ->
            if (i == 1) 90f else if (p % 18 >= 9) 4f else 2f
        }
        val water = algorithm.compute(sample,SkinMetric.WATER,b)
        assertEquals(.30103f, water.values[75],1e-5f)
        assertEquals(0f,water.values[85],1e-6f)
        assertTrue(algorithm.bands(sample,SkinMetric.PIGMENT).isEmpty())
    }

    @Test fun invalidPixelsAreMaskedNotZeroAndMedianExcludesThem() {
        val sample = cube(listOf(660.0)) { _,i ->
            when (i) { 0 -> 0f; 1 -> Float.NaN; 2 -> -1f; 3 -> Float.POSITIVE_INFINITY; 4 -> 2f; else -> 4f }
        }
        val result = algorithm.compute(sample,SkinMetric.PIGMENT)
        assertEquals(176,result.validCount)
        assertTrue(result.values.take(4).all { it.isNaN() })
        assertEquals(30.103f,result.values[4],1e-4f)
        assertEquals(0f,result.values[5],1e-6f)
        assertEquals(MapColors.INVALID,MapColors.color(result.values[0],result.limit))
        assertEquals(MapColors.stops[2],MapColors.color(0f,result.limit))
        assertEquals(MapColors.stops.last(),MapColors.color(30f,result.limit))
        assertEquals(MapColors.stops.first(),MapColors.color(-30f,result.limit))
    }

    @Test fun insufficientOrInvalidSignalsCannotGenerateWater() {
        for (w in listOf(listOf(850.0,null),listOf(850.0,959.9),listOf(860.1,970.0),listOf(850.0,970.0))) {
            val bad = cube(w) { _,_ -> 0f }
            assertThrows(IllegalArgumentException::class.java) { algorithm.compute(bad,SkinMetric.WATER) }
        }
    }

    @Test fun invalidReferenceDoesNotSilentlyFallBackToMedian() {
        val sample = cube(listOf(660.0)) { _,p -> if (p % 18 < 9) 1f else 0f }
        for (ref in listOf(b, MapReference(SkinPoint(1,1),2))) {
            assertThrows(IllegalArgumentException::class.java) { algorithm.compute(sample,SkinMetric.PIGMENT,ref) }
        }
    }

    @Test fun externalNearInfraredOnlyDataSurvivesTemporaryFolderRemoval() {
        val dir = temp.newFolder()
        File(dir,"water.hdr").writeText("""ENVI
samples = 18
lines = 10
bands = 2
interleave = bsq
data type = 4
byte order = 0
wavelength units = nm
wavelength = {970, 850}
""")
        val data = ByteBuffer.allocate(180 * 2 * 4).order(ByteOrder.LITTLE_ENDIAN)
        repeat(360) { data.putFloat(if (it == 33) 0.25f else 0.5f) }
        File(dir,"water.bsq").writeBytes(data.array())
        val imported = ImportedSpectrum.read(dir,algorithm)
        assertTrue(dir.deleteRecursively())
        val result = algorithm.compute(imported,SkinMetric.WATER)
        assertEquals(.30103f,result.values[33],1e-6f)
        assertEquals(0f,result.values[34],1e-6f)
    }
}

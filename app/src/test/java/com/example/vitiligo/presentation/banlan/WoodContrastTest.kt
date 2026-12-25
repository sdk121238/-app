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

/** 合成信号验证像素分类、异常拒绝和原始结果保留。不能用于估计人体准确率。 */
class WoodContrastTest {
    @get:Rule val temp = TemporaryFolder()
    private val wavelengths = listOf(547.25,441.25,476.0)
    private fun cube(waves: List<Double?> = wavelengths, value: (Int,Int,Int) -> Float) = object : SkinSpectrum {
        override val width = 40
        override val height = 30
        override val wavelengthsNm = waves
        override fun rawBand(index: Int) = FloatBuffer.wrap(FloatArray(1200) { value(index,it%40,it/40) })
    }

    @Test fun twoPatchesIgnoreIsolatedPointsAndNeutralGlare() {
        val sample = cube { i,x,y -> when {
            x == 0 -> Float.NaN
            x in 30..34 && y in 22..25 -> 35f
            i == 0 -> 10f
            x == 3 && y == 3 -> 20f
            x in 5..14 && y in 8..15 || x in 21..25 && y in 5..10 -> 18f
            else -> 10f
        } }
        val result = WoodContrast.segment(sample)
        assertEquals(listOf(1,2,0),result.bands.map { it.index })
        assertEquals(110,result.mask.count { it == WoodLabel.CANDIDATE.code })
        assertEquals(WoodLabel.UNKNOWN.code,result.mask[0])
        assertEquals(WoodLabel.UNKNOWN.code,result.mask[123])
        assertEquals(WoodLabel.UNKNOWN.code,result.mask[22*40+32])
        assertEquals(WoodLabel.SURROUND.code,result.mask[18])
    }

    @Test fun flatFieldDoesNotForceTwoClasses() {
        val result = WoodContrast.segment(cube { _,_,_ -> 5f })
        assertTrue(result.mask.none { it == WoodLabel.CANDIDATE.code })
        assertNotNull(result.notice)
    }

    @Test fun rejectsMissingBandsAndPoorCoverage() {
        assertThrows(IllegalArgumentException::class.java) {
            WoodContrast.segment(cube(listOf(550.0,440.0,660.0)) { _,_,_ -> 1f })
        }
        assertThrows(IllegalArgumentException::class.java) {
            WoodContrast.segment(cube { _,x,_ -> if (x<17) 0f else 10f })
        }
    }

    @Test fun edgeToEdgeBrushUpdatesOneCopyWithoutWrapping() {
        val original = ByteArray(100)
        val mask = WoodBrush.stroke(original,10,SkinPoint(0,0),SkinPoint(0,9),1,WoodLabel.CANDIDATE)
        assertTrue(original.all { it == 0.toByte() })
        assertEquals(20,mask.count { it == WoodLabel.CANDIDATE.code })
        assertTrue((0..9).all { mask[it*10+9] == 0.toByte() })
    }

    private fun fixture(wood: Boolean): File {
        val folder = temp.newFolder()
        File(folder,"sample.hdr").writeText("""ENVI
samples = 40
lines = 30
bands = 3
interleave = bsq
data type = 4
byte order = 0
wavelength units = nm
wavelength = {547.25,441.25,476}
""")
        val bytes = ByteBuffer.allocate(4*1200*3).order(ByteOrder.LITTLE_ENDIAN)
        repeat(3) { i -> repeat(1200) { p ->
            bytes.putFloat(if (i > 0 && p%40 in 9..15 && p/40 in 8..12) 18f else 10f)
        } }
        File(folder,"sample.bsq").writeBytes(bytes.array())
        if (wood) File(folder,"capture-metadata.json").writeText("""{"illumination":"WOOD_LAMP"}""")
        return folder
    }

    @Test fun roundTripKeepsBothMasksAndOriginalBSQ() {
        val folder = fixture(true)
        val source = File(folder,"sample.bsq").readBytes()
        val data = SpectralCube.open(folder)
        assertTrue(data.woodLamp)
        WoodStore.generate(folder,data,WoodContrast,true)
        val auto = WoodStore.read(folder,data)
        val pixels = auto.decode(auto.automatic)
        assertEquals(35,pixels.count { it == WoodLabel.CANDIDATE.code })
        pixels[0] = WoodLabel.UNKNOWN.code
        WoodStore.confirm(folder,auto,pixels)
        val saved = WoodStore.read(folder,SpectralCube.open(folder))
        assertNotNull(saved.reviewedAt)
        assertArrayEquals(pixels,saved.decode(saved.reviewed!!))
        assertEquals(auto.automatic,saved.automatic)
        assertNotEquals(saved.automatic,saved.reviewed)
        assertArrayEquals(source,File(folder,"sample.bsq").readBytes())
    }

    @Test fun rejectsOrdinaryCapturesAndUnstableExposure() {
        val plain = fixture(false)
        assertThrows(IllegalArgumentException::class.java) {
            WoodStore.generate(plain,SpectralCube.open(plain),WoodContrast,true)
        }
        val wood = fixture(true)
        val data = SpectralCube.open(wood)
        WoodStore.generate(wood,data,WoodContrast,false)
        val error = assertThrows(IllegalArgumentException::class.java) { WoodStore.read(wood,data) }
        assertTrue(error.message!!.contains("参数"))
    }
}

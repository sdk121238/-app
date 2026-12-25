package com.example.vitiligo.presentation.banlan

import androidx.test.platform.app.InstrumentationRegistry
import com.example.vitiligo.algorithms.RelativeSkinIndices
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Test

/** 真机 HDR 排版配合零填充 BSQ，覆盖 Android 和桌面正则行为不一致的历史问题。 */
class SpectralCubeDeviceTest {
    @Test fun opensNblHeaderAndRenders15BandsOnAndroid() {
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val folder = Files.createTempDirectory(cache.toPath(), "nbl-test").toFile()
        try {
            File(folder, "sample_raw.hdr").writeText("""ENVI
description = { NBL Multispectral Camera export }
samples = 216
lines = 162
bands = 15
header offset = 0
file type = ENVI Standard
data type = 4
interleave = bsq
byte order = 0
wavelength = {415.5, 431.5, 441.25, 453.75, 461, 476, 484.75, 511, 547.25, 575.75, 589.25, 608.5, 627.25, 654.75, 664.5}
wavelength units = Nanometers
fwhm = {18.5, 16, 14, 14, 22.5, 19, 38.5, 29.5, 49.5, 44.5, 39, 62, 60.5, 53.5, 48.5}
""")
            RandomAccessFile(File(folder, "sample_raw.bsq"), "rw").use { it.setLength(2099520L) }
            val cube = SpectralCube.open(folder)
            assertEquals(15, cube.bands)
            repeat(cube.bands) { assertEquals(216 * 162, cube.pixels(it).size) }
            val channels = RelativeSkinIndices.select(cube)
            assertEquals(664.5, channels.red.nm, 0.0)
            assertEquals(547.25, requireNotNull(channels.green).nm, 0.0)
        } finally {
            folder.deleteRecursively()
        }
    }
}

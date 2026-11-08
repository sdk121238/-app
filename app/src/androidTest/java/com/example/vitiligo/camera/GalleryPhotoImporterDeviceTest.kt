package com.example.vitiligo.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.exifinterface.media.ExifInterface
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** 真机回归：真实 PNG EXIF 解码及像素方向，尤其覆盖 Android 8–10 的平台兼容缺口。 */
class GalleryPhotoImporterDeviceTest {
    /** 验证 PNG 的八种 EXIF 方向生成正确像素，输出副本不残留方向标签。 */
    @Test fun pngExifAllEightOrientationsProduceCorrectPixelsWithoutExif() {
        val directory = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val colors = intArrayOf(Color.RED, Color.GREEN, Color.BLUE, Color.CYAN, Color.MAGENTA, Color.YELLOW)
        // 索引顺序直接描述期望像素，独立于生产代码中的 Matrix 和方向映射。
        val expected = listOf(
            listOf(0,1,2,3,4,5), listOf(1,0,3,2,5,4), listOf(5,4,3,2,1,0), listOf(4,5,2,3,0,1),
            listOf(0,2,4,1,3,5), listOf(4,2,0,5,3,1), listOf(5,3,1,4,2,0), listOf(1,3,5,0,2,4),
        )
        for (orientation in 1..8) {
            val raw = File.createTempFile("gallery-exif", ".png", directory)
            val output = File.createTempFile("gallery-result", ".png", directory)
            val original = Bitmap.createBitmap(colors, 2, 3, Bitmap.Config.ARGB_8888)
            var result: Bitmap? = null
            try {
                raw.outputStream().use { assertTrue(original.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                ExifInterface(raw).apply {
                    setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString()); saveAttributes()
                }
                GalleryPhotoImporter.normalize(raw, output)
                val normalized = requireNotNull(BitmapFactory.decodeFile(output.absolutePath)).also { result = it }
                assertEquals(if (orientation >= 5) 3 else 2, normalized.width)
                assertEquals(if (orientation >= 5) 2 else 3, normalized.height)
                val pixels = IntArray(6)
                normalized.getPixels(pixels, 0, normalized.width, 0, 0, normalized.width, normalized.height)
                assertArrayEquals("EXIF $orientation", expected[orientation-1].map { colors[it] }.toIntArray(), pixels)
                // AndroidX 可为没有方向标签的文件补充 UNDEFINED(0)，与 NORMAL(1) 一样不应再次旋转。
                val savedOrientation = ExifInterface(output).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_UNDEFINED)
                assertTrue(savedOrientation == ExifInterface.ORIENTATION_NORMAL || savedOrientation == ExifInterface.ORIENTATION_UNDEFINED)
            } finally {
                result?.recycle(); original.recycle(); raw.delete(); output.delete()
            }
        }
    }
}

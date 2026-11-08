package com.example.vitiligo.camera

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

/** 防止高像素相册图撑爆内存，并验证失败导入不留下半张照片或改写源文件。 */
class GalleryImportPolicyTest {
    /** 验证普通照片在限制以内时保持原始尺寸。 */
    @Test fun ordinaryImageKeepsDimensions() {
        assertEquals(1, gallerySampleSize(1920, 1080))
    }
    /** 验证超大照片和全景照片同时满足像素总量与边长限制。 */
    @Test fun hugeAndPanoramicImagesStayWithinBothLimits() {
        for ((w, h) in listOf(12000 to 9000, 100000 to 200, Int.MAX_VALUE to Int.MAX_VALUE, 3072 to 3072)) {
            val sample = gallerySampleSize(w, h)
            val width = (w.toLong() + sample - 1) / sample
            val height = (h.toLong() + sample - 1) / sample
            assertTrue(width <= 3072 && height <= 3072)
            assertTrue(width * height <= 6_000_000)
        }
    }
    /** 验证零值或负数尺寸无法进入缩放计算。 */
    @Test fun malformedDimensionsAreRejected() {
        for ((w, h) in listOf(0 to 1, 1 to 0, -1 to 100)) {
            assertThrows(IllegalArgumentException::class.java) { gallerySampleSize(w, h) }
        }
    }
    /** 验证过大的源文件导入失败后不留下缓存文件。 */
    @Test fun oversizedSourceFailsAndLeavesNoFiles() {
        val dir = Files.createTempDirectory("gallery-limit").toFile()
        try {
            assertThrows(IOException::class.java) {
                createGalleryPhoto(dir, byteArrayOf(1, 2, 3).inputStream(), maxBytes = 2) { _, _ -> fail("不应解码超限文件") }
            }
            assertTrue(dir.listFiles()!!.isEmpty())
        } finally { dir.delete() }
    }
    /** 验证解码失败会清理输入副本和未完成的输出。 */
    @Test fun failedDecoderCleansInputAndPartialOutput() {
        val dir = Files.createTempDirectory("gallery-fail").toFile()
        try {
            assertThrows(IOException::class.java) {
                createGalleryPhoto(dir, byteArrayOf(1).inputStream()) { _, output ->
                    output.writeText("partial"); throw IOException("坏图片")
                }
            }
            assertTrue(dir.listFiles()!!.isEmpty())
        } finally { dir.delete() }
    }
    /** 验证导入成功只保留独立的分析副本，不修改原图。 */
    @Test fun successKeepsOnlyIndependentAnalysisCopy() {
        val dir = Files.createTempDirectory("gallery-ok").toFile()
        val source = File.createTempFile("source", ".bin")
        try {
            source.writeText("original")
            val result = createGalleryPhoto(dir, source.inputStream()) { input, output ->
                assertEquals("original", input.readText()); output.writeText("normalized")
            }
            assertEquals("original", source.readText())
            assertEquals("normalized", result.readText())
            assertEquals(listOf(result), dir.listFiles()!!.toList())
            result.delete()
        } finally { source.delete(); dir.delete() }
    }
    /** 验证 EXIF 方向映射覆盖旋转与镜像的全部组合。 */
    @Test fun allExifOrientationsIncludeMirroredCases() {
        val expected = listOf(0 to false, 0 to true, 180 to false, 180 to true,
            90 to true, 90 to false, 270 to true, 270 to false)
        (1..8).forEach { assertEquals(expected[it-1], galleryOrientation(it)) }
        assertEquals(0 to false, galleryOrientation(0))
    }
}

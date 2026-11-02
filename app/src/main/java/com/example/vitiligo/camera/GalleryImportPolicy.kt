package com.example.vitiligo.camera

import java.io.File
import java.io.InputStream
import java.io.IOException
import java.nio.file.Files
import java.util.UUID

/** 相册导入的内存、文件与方向约束，独立于 Android，便于 JVM 验证。 */
internal fun gallerySampleSize(width: Int, height: Int): Int {
    require(width > 0 && height > 0) { "无法读取图片尺寸，请重新选择有效图片" }
    var sample = 1
    // BitmapFactory 的采样使用 2 的幂；Long 运算防止恶意尺寸溢出。
    while (true) {
        val w = (width.toLong() + sample - 1) / sample
        val h = (height.toLong() + sample - 1) / sample
        if (w <= 3072 && h <= 3072 && w * h <= 6_000_000) return sample
        sample *= 2
    }
}

/** 返回顺时针角度，以及旋转之后是否水平镜像；覆盖 EXIF 的八种方向。 */
internal fun galleryOrientation(exif: Int): Pair<Int, Boolean> = when (exif) {
    2 -> 0 to true
    3 -> 180 to false
    4 -> 180 to true
    5 -> 90 to true
    6 -> 90 to false
    7 -> 270 to true
    8 -> 270 to false
    else -> 0 to false
}

/**
 * 输入只读；在本机受限复制后调用解码器，完成前不暴露正式照片路径。
 * 解码异常、文件过大、写盘失败都会清理本次临时文件；输出名唯一，绝不覆盖旧照片。
 */
internal fun createGalleryPhoto(directory: File, source: InputStream, maxBytes: Long = 100L * 1024 * 1024,
    normalize: (File, File) -> Unit): File = source.use { input ->
    require(maxBytes > 0)
    check(directory.isDirectory || directory.mkdirs()) { "无法创建照片保存目录" }
    var staging: File? = null
    var output: File? = null
    try {
        val raw = File.createTempFile(".gallery-", ".input", directory).also { staging = it }
        raw.outputStream().use { target ->
            val buffer = ByteArray(16 * 1024)
            var total = 0L
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                if (total > maxBytes) throw IOException("图片文件过大，请选择不超过 ${maxBytes / 1024 / 1024} MiB 的图片")
                target.write(buffer, 0, count)
            }
            if (total == 0L) throw IOException("图片为空，请重新选择")
        }
        val partial = File.createTempFile(".gallery-", ".part", directory).also { output = it }
        normalize(raw, partial)
        check(partial.length() > 0) { "图片转换未生成有效文件" }
        val destination = File(directory, "gallery_${UUID.randomUUID()}.png")
        Files.move(partial.toPath(), destination.toPath())
        destination
    } finally {
        staging?.delete()
        output?.delete()
    }
}

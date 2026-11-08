package com.example.vitiligo.camera

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import android.net.Uri
import java.io.File
import java.io.IOException

/**
 * 把系统图片选择器的临时 URI 转为应用拥有的分析副本，调用者须在 IO 线程执行。
 * 不改写相册源文件，也不把外部 URI 当成永久照片路径。统一 sRGB 和朝向后，
 * 复核、标注、历史对齐都使用同一张无 EXIF 旋转的 PNG，避免坐标错位。
 */
internal object GalleryPhotoImporter {
    /** 校验图片 URI 并读取内容，在应用目录创建可长期使用的分析副本。 */
    fun import(resolver: ContentResolver, uri: Uri, directory: File): File {
        require(uri.scheme == "content") { "请选择系统相册或文件选择器中的图片" }
        val type = resolver.getType(uri)
        require(type == null || type.startsWith("image/")) { "只能导入图片，不能导入视频或其他文件" }
        val input = resolver.openInputStream(uri) ?: throw IOException("无法读取图片，请重新选择或先下载到本机")
        return createGalleryPhoto(directory, input) { raw, output -> normalize(raw, output) }
    }

    /** 受限解码后统一为 sRGB 和正确朝向，写入 PNG 并释放临时位图。 */
    internal fun normalize(raw: File, output: File) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(raw.absolutePath, bounds)
        val sample = gallerySampleSize(bounds.outWidth, bounds.outHeight)
        val orientation = try {
            ExifInterface(raw.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } catch (_: IOException) { ExifInterface.ORIENTATION_NORMAL }
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inScaled = false
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
        }
        val decoded = BitmapFactory.decodeFile(raw.absolutePath, options)
            ?: throw IOException("无法解码图片，请选择手机可打开的 JPEG、PNG 或其他受支持的图片")
        var oriented: Bitmap? = null
        try {
            check(decoded.width <= 3072 && decoded.height <= 3072 && decoded.width.toLong() * decoded.height <= 6_000_000) {
                "图片尺寸超过安全分析范围，请先缩小图片"
            }
            val (rotation, mirror) = galleryOrientation(orientation)
            val matrix = Matrix().apply { postRotate(rotation.toFloat()); if (mirror) postScale(-1f, 1f) }
            val image = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true).also { oriented = it }
            // PNG 不新增 JPEG 压缩色差；未做白平衡或病灶颜色修改。
            output.outputStream().use { stream ->
                check(image.compress(Bitmap.CompressFormat.PNG, 100, stream)) { "图片副本保存失败，请检查可用空间" }
            }
        } finally {
            oriented?.takeIf { it !== decoded }?.recycle()
            decoded.recycle()
        }
    }
}

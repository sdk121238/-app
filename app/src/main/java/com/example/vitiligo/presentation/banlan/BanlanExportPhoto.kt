package com.example.vitiligo.presentation.banlan

import android.graphics.Bitmap
import com.example.vitiligo.camera.loadReferencePreview
import com.example.vitiligo.domain.model.LesionAnnotation
import kotlin.math.ceil
import kotlin.math.floor

/** 导出使用重编码像素，不复制原照片的 EXIF。面部仅导出框选附近。 */
internal fun banlanExportPhoto(path: String, annotation: LesionAnnotation?, face: Boolean): Bitmap? {
    if (face && annotation == null) return null
    val preview = loadReferencePreview(path, annotation.takeIf { face }) ?: return null
    val bitmap = preview.bitmap
    if (!face) return bitmap
    return try {
        val outline = preview.outline
        if (outline.size < 3) return null
        val xMin = outline.minOf { it.x }
        val xMax = outline.maxOf { it.x }
        val yMin = outline.minOf { it.y }
        val yMax = outline.maxOf { it.y }
        val pad = maxOf(xMax - xMin, yMax - yMin) * FACE_EXPORT_MARGIN
        val left = floor(xMin - pad).toInt().coerceIn(0, bitmap.width - 1)
        val top = floor(yMin - pad).toInt().coerceIn(0, bitmap.height - 1)
        val right = ceil(xMax + pad).toInt().coerceIn(left + 1, bitmap.width)
        val bottom = ceil(yMax + pad).toInt().coerceIn(top + 1, bitmap.height)
        // 太大的区域无法提供实际裁切保护。
        if (right - left >= bitmap.width && bottom - top >= bitmap.height) return null
        Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top).let { cropped ->
            if (cropped === bitmap) cropped.copy(Bitmap.Config.ARGB_8888, false) else cropped
        }
    } finally {
        bitmap.recycle()
    }
}

private const val FACE_EXPORT_MARGIN = 0.10f

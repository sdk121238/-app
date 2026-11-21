package com.example.vitiligo.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.RectF
import android.media.ExifInterface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.vitiligo.domain.model.ImagePoint
import com.example.vitiligo.domain.model.LesionAnnotation
import kotlin.math.roundToInt

internal const val REFERENCE_PHOTO_MAX_ALPHA = 0.60f
internal const val MANUAL_REFERENCE_ALIGNMENT_HINT = "请目视比对历史照片或轮廓，调整当前构图。系统不会自动对齐。"

internal data class ReferencePreview(val bitmap: Bitmap, val outline: List<ImagePoint>) {
    fun centerCrop(viewport: IntSize, withFramingGuide: Boolean = false): ReferenceCrop? =
        referenceCrop(IntSize(bitmap.width, bitmap.height), viewport, guidePoints(withFramingGuide))

    /** 无标注的外观照只参考原画面中央构图，避免把参考框当成真实轮廓。 */
    fun guidePoints(withFramingGuide: Boolean): List<ImagePoint> {
        if (outline.isNotEmpty() || !withFramingGuide) return outline
        val left = bitmap.width * 0.22f
        val right = bitmap.width * 0.78f
        val top = bitmap.height * 0.22f
        val bottom = bitmap.height * 0.78f
        return listOf(ImagePoint(left, top), ImagePoint(right, top), ImagePoint(right, bottom), ImagePoint(left, bottom))
    }
}

internal data class ReferenceCrop(val origin: IntOffset, val destination: IntSize) {
    fun map(point: ImagePoint, bitmap: Bitmap): Offset = map(point, IntSize(bitmap.width, bitmap.height))

    fun map(point: ImagePoint, imageSize: IntSize): Offset = Offset(
        origin.x + point.x * destination.width / imageSize.width,
        origin.y + point.y * destination.height / imageSize.height,
    )
}

/** 照片与轮廓共用像素变换。居中裁剪会截断轮廓时，改为居中显示整张照片。 */
internal fun referenceCrop(imageSize: IntSize, viewport: IntSize, outline: List<ImagePoint>): ReferenceCrop? {
    if (imageSize.width <= 0 || imageSize.height <= 0 || viewport.width <= 0 || viewport.height <= 0) return null
    val widthScale = viewport.width.toDouble() / imageSize.width
    val heightScale = viewport.height.toDouble() / imageSize.height
    fun centered(scale: Double): ReferenceCrop {
        val destination = IntSize(
            (imageSize.width * scale).roundToInt().coerceAtLeast(1),
            (imageSize.height * scale).roundToInt().coerceAtLeast(1),
        )
        val origin = IntOffset(
            ((viewport.width - destination.width) / 2.0).roundToInt(),
            ((viewport.height - destination.height) / 2.0).roundToInt(),
        )
        return ReferenceCrop(origin, destination)
    }

    val crop = centered(maxOf(widthScale, heightScale))
    return if (outline.all { point ->
            val mapped = crop.map(point, imageSize)
            mapped.x in 0f..viewport.width.toFloat() && mapped.y in 0f..viewport.height.toFloat()
        }) crop else centered(minOf(widthScale, heightScale))
}

@Composable
internal fun ReferenceGhost(
    ghost: ReferencePreview,
    crop: ReferenceCrop,
    alpha: Float,
    manuallyAligned: Boolean,
    modifier: Modifier = Modifier,
    dashedGuide: Boolean = false,
) {
    val photoAlpha = alpha.coerceIn(0f, REFERENCE_PHOTO_MAX_ALPHA)
    val showPhoto = photoAlpha > 0f
    val outline = remember(ghost, crop, dashedGuide) {
        ghost.guidePoints(dashedGuide).takeIf { it.isNotEmpty() }?.let { points ->
            Path().apply {
                points.forEachIndexed { index, point ->
                    val mapped = crop.map(point, ghost.bitmap)
                    if (index == 0) moveTo(mapped.x, mapped.y) else lineTo(mapped.x, mapped.y)
                }
                close()
            }
        }
    }
    if (!showPhoto && outline == null) return

    val image = remember(ghost.bitmap) { ghost.bitmap.asImageBitmap() }
    Canvas(modifier.fillMaxSize().clipToBounds().semantics {
        contentDescription = when {
            dashedGuide && ghost.outline.isNotEmpty() -> "上次的虚线轮廓"
            dashedGuide -> "上次照片的虚线参考框"
            showPhoto && outline != null -> "历史照片与轮廓，供目视对齐"
            showPhoto -> "历史照片，供目视对齐"
            else -> "历史轮廓，供目视对齐"
        }
        if (manuallyAligned) stateDescription = "已目视确认"
    }) {
        if (showPhoto) drawImage(image, dstOffset = crop.origin, dstSize = crop.destination, alpha = photoAlpha)
        if (outline != null) {
            val dash = if (dashedGuide) PathEffect.dashPathEffect(floatArrayOf(10.dp.toPx(), 6.dp.toPx())) else null
            drawPath(outline, Color.Black, style = Stroke(5.dp.toPx(), join = StrokeJoin.Round, pathEffect = dash))
            drawPath(outline, Color.White, style = Stroke(2.dp.toPx(), join = StrokeJoin.Round, pathEffect = dash))
        }
    }
}

/** 在 IO 线程限长边解码，照片和原图坐标轮廓使用同一 EXIF 变换。 */
internal fun loadReferencePreview(path: String, annotation: LesionAnnotation?): ReferencePreview? {
    return try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        while (maxOf(bounds.outWidth, bounds.outHeight).toLong() > 1600L * sampleSize) sampleSize *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val bitmap = BitmapFactory.decodeFile(path, options) ?: return null
        var oriented: Bitmap? = null
        try {
            val matrix = referenceOrientationMatrix(path)
            val outline = referenceOutline(annotation, IntSize(bounds.outWidth, bounds.outHeight), bitmap, matrix)
            val orientedBitmap = if (matrix.isIdentity) bitmap
                else Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            oriented = orientedBitmap
            ReferencePreview(orientedBitmap, outline)
        } finally {
            if (oriented !== bitmap) bitmap.recycle()
        }
    } catch (_: Exception) {
        null
    }
}

internal fun referenceOrientationMatrix(path: String): Matrix {
    val orientation = runCatching {
        ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    return Matrix().apply {
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                setRotate(90f)
                postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                setRotate(-90f)
                postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(270f)
        }
    }
}

private fun referenceOutline(
    annotation: LesionAnnotation?,
    original: IntSize,
    bitmap: Bitmap,
    matrix: Matrix,
): List<ImagePoint> {
    if (annotation == null || annotation.imageWidth != original.width || annotation.imageHeight != original.height ||
        annotation.points.size !in 3..EditorDraftSnapshot.MAX_CONTOUR_POINTS ||
        annotation.points.any { it.x !in 0f..original.width.toFloat() || it.y !in 0f..original.height.toFloat() }
    ) return emptyList()

    val coordinates = FloatArray(annotation.points.size * 2)
    annotation.points.forEachIndexed { index, point ->
        coordinates[index * 2] = point.x * bitmap.width / original.width
        coordinates[index * 2 + 1] = point.y * bitmap.height / original.height
    }
    // Bitmap.createBitmap 将变换后的边界平移到原点。轮廓需做相同的平移。
    val bounds = RectF(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat())
    matrix.mapRect(bounds)
    matrix.mapPoints(coordinates)
    return List(annotation.points.size) { index ->
        ImagePoint(coordinates[index * 2] - bounds.left, coordinates[index * 2 + 1] - bounds.top)
    }
}

private const val GENERIC_FRAMING_GUIDANCE =
    "让病灶完整入镜并留出周围皮肤。复拍时尽量保持与上次相近的姿势和取景范围。"

/** 部位可自由录入。先匹配具体词（如手背），再匹配较广的部位。 */
private val framingGuidanceBySite = listOf(
    listOf("手背", "手掌", "手指", "指尖", "手腕", "手部") to
        "让手自然放松并保持同一面朝向镜头，尽量保留指关节或腕部作为取景参照。",
    listOf("踝", "足", "脚", "趾") to
        "让脚保持稳定，拍同一侧和同一面，尽量保留脚踝、脚趾或足跟作为取景参照。",
    listOf("颈", "脖") to
        "保持头部朝向和肩部姿势与上次相近，让病灶和附近的下颌或肩线一起入镜。",
    listOf("头", "脸", "面", "额", "颊", "眼", "眉", "鼻", "口周", "唇", "耳", "下颌") to
        "保持脸部朝向和表情与上次相近，移开遮挡病灶的头发，保留邻近的五官或发际作为取景参照。",
    listOf("上臂", "前臂", "手臂", "肘", "大腿", "小腿", "膝", "腿部") to
        "让肢体自然放松，尽量保持与上次相近的弯曲和转动，保留邻近的关节作为取景参照。",
    listOf("胸", "腹", "背", "腰", "肩", "腋", "脐", "臀", "躯干") to
        "保持与上次相近的身体朝向和姿势，让病灶及附近可辨认的体表标志一起入镜。",
)

internal fun bodyFramingGuidance(bodySite: String?): String {
    val site = bodySite.orEmpty().trim()
    return framingGuidanceBySite.firstOrNull { (terms, _) -> terms.any { site.contains(it) } }?.second
        ?: GENERIC_FRAMING_GUIDANCE
}

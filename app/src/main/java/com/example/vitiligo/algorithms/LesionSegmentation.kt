/**
 * 可替换的离线分割契约及默认区域算法。默认算法使用亮度/颜色连通性提出建议，不是训练模型。
 * 返回原图像素坐标，背景、反光与贴片可能混淆，必须由用户检查并确认。
 */
package com.example.vitiligo.algorithms

import android.graphics.Bitmap
import com.example.vitiligo.domain.model.ImagePoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import org.opencv.geometry.Geometry
import kotlin.math.*

data class SegmentationRequest(val image: Bitmap, val seed: ImagePoint? = null, val excluded: List<ImagePoint> = emptyList(), val tolerance: Int = 26, val smoothTexture: Boolean = false)
data class SegmentationResult(val points: List<ImagePoint> = emptyList(), val message: String, val version: String) { val success /** 至少三个轮廓点才可作为有效分割候选。 */ get() = points.size >= 3 }
interface LesionSegmentationAlgorithm { val version: String; /** 约定依据种子、排除区域和容差返回原图坐标下的病灶建议轮廓。 */ suspend fun segment(request: SegmentationRequest): SegmentationResult }

class RegionLesionSegmentation : LesionSegmentationAlgorithm {
    override val version = "region-color-v1"
    /** 缩图选取连通候选并提取简化边界，拒绝无法用单轮廓表达的孔洞。 */
    override suspend fun segment(request: SegmentationRequest): SegmentationResult = withContext(Dispatchers.Default) {
        val original = request.image
        val factor = minOf(1.0, 640.0 / max(original.width, original.height))
        val width = maxOf(2, (original.width * factor).roundToInt())
        val height = maxOf(2, (original.height * factor).roundToInt())
        val small = Bitmap.createScaledBitmap(original, width, height, true)
        val mask = Mat(height, width, CvType.CV_8UC1)
        val hierarchy = Mat()
        val contours = mutableListOf<MatOfPoint>()
        try {
            ensureActive()
            val pixels = IntArray(width * height)
            if (request.smoothTexture) {
                val rgba = Mat()
                val filtered = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                try {
                    org.opencv.android.Utils.bitmapToMat(small, rgba)
                    Imgproc.medianBlur(rgba, rgba, 5)
                    org.opencv.android.Utils.matToBitmap(rgba, filtered)
                    filtered.getPixels(pixels, 0, width, 0, 0, width, height)
                } finally {
                    rgba.release()
                    filtered.recycle()
                }
            } else small.getPixels(pixels, 0, width, 0, 0, width, height)
            val blocked = BooleanArray(pixels.size)
            if (request.excluded.size >= 3) for (y in 0 until height) for (x in 0 until width) {
                blocked[y * width + x] = inside(x / factor, y / factor, request.excluded)
            }
            val seed = request.seed?.let { (it.y * height / original.height).toInt().coerceIn(0, height - 1) * width + (it.x * width / original.width).toInt().coerceIn(0, width - 1) }
            val region = RegionMask.select(pixels, width, height, seed, request.tolerance, blocked)
                ?: return@withContext SegmentationResult(message = "没有可靠候选。请选择病灶内部种子点后重试，或手动勾画。", version = version)
            ensureActive()
            mask.put(0, 0, ByteArray(pixels.size) { if (region[it]) 255.toByte() else 0 })
            if (request.smoothTexture) {
                val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(11.0, 11.0))
                try { Imgproc.morphologyEx(mask, mask, Imgproc.MORPH_CLOSE, kernel) }
                finally { kernel.release() }
            }
            Imgproc.findContours(mask, contours, hierarchy, Imgproc.RETR_CCOMP, Imgproc.CHAIN_APPROX_SIMPLE)
            val index = contours.indices.maxByOrNull { Geometry.contourArea(contours[it]) }
                ?: return@withContext SegmentationResult(message = "无法提取有效边界，请手动勾画。", version = version)
            // 仅可忽略细小纹理造成的孔洞。明显孔洞仍需要多轮廓表达，不将其计入面积。
            var child = (hierarchy.get(0, index)?.getOrNull(2) ?: -1.0).toInt()
            if (child >= 0) {
                val parentArea = Geometry.contourArea(contours[index])
                var holeArea = 0.0
                var largestHole = 0.0
                while (child >= 0) {
                    val area = Geometry.contourArea(contours[child])
                    holeArea += area
                    largestHole = maxOf(largestHole, area)
                    child = (hierarchy.get(0, child)?.getOrNull(0) ?: -1.0).toInt()
                }
                if (!request.smoothTexture || largestHole > parentArea * 0.01 || holeArea > parentArea * 0.02) {
                    return@withContext SegmentationResult(
                        message = if (request.smoothTexture) "轮廓孔洞超限（$largestHole/$holeArea/$parentArea）。"
                            else "候选区域含内部孔洞，单一轮廓无法准确表达。请调整种子/容差，或人工选择单个连续病灶。",
                        version = version,
                    )
                }
            }
            val contour = contours[index]
            val curve = MatOfPoint2f(*contour.toArray())
            val approx = MatOfPoint2f()
            try {
                Geometry.approxPolyDP(curve, approx, maxOf(1.2, Geometry.arcLength(curve, true) * .004), true)
                val points = approx.toArray().map { ImagePoint((it.x * original.width / width).toFloat(), (it.y * original.height / height).toFloat()) }
                SegmentationResult(points, "已生成 ${points.size} 个轮廓点。请检查边缘，修正后确认；反光和浅色背景可能被误选。", if (request.smoothTexture) "$version-texture-v1" else version)
            } finally { curve.release(); approx.release() }
        } finally {
            mask.release(); hierarchy.release(); contours.forEach { it.release() }
            if (small !== original) small.recycle()
        }
    }
    /** 用射线交点判断像素是否位于需排除的贴片多边形内。 */
    private fun inside(x: Double, y: Double, polygon: List<ImagePoint>): Boolean {
        var hit = false
        for (i in polygon.indices) {
            val a = polygon[i]; val b = polygon[(i + 1) % polygon.size]
            if ((a.y > y) != (b.y > y) && x < (b.x - a.x) * (y - a.y) / (b.y - a.y) + a.x) hit = !hit
        }
        return hit
    }
}

/** 纯 Kotlin 核心，可用合成像素测试；只保留一个连通区域，不把多个散点当成单一病灶。 */
internal object RegionMask {
    /** 依据亮度或种子色差选择单个连通区域，排除贴边和面积异常的候选。 */
    fun select(pixels: IntArray, width: Int, height: Int, seed: Int?, tolerance: Int, blocked: BooleanArray = BooleanArray(pixels.size)): BooleanArray? {
        require(width > 0 && height > 0 && pixels.size == width * height && blocked.size == pixels.size)
        /** 提取红通道值，供像素色差与亮度计算。 */
        fun r(c: Int) = c shr 16 and 255
        /** 提取绿通道值，供像素色差与亮度计算。 */
        fun g(c: Int) = c shr 8 and 255
        /** 提取蓝通道值，供像素色差与亮度计算。 */
        fun b(c: Int) = c and 255
        /** 按通道权重估算亮度，供无种子候选阈值筛选。 */
        fun light(c: Int) = (r(c) * 21 + g(c) * 72 + b(c) * 7) / 100
        if (seed != null && (seed !in pixels.indices || blocked[seed])) return null
        val histogram = IntArray(256)
        pixels.indices.filter { !blocked[it] }.forEach { histogram[light(pixels[it])]++ }
        val total = histogram.sum()
        if (total == 0) return null
        var accumulated = 0
        val percentile = (0..255).first { accumulated += histogram[it]; accumulated >= total * .8 }
        val mean = pixels.indices.filter { !blocked[it] }.sumOf { light(pixels[it]).toLong() }.toDouble() / total
        val threshold = max(percentile.toDouble(), mean + 10).toInt()
        val candidate = BooleanArray(pixels.size) { i ->
            val c = pixels[i]
            !blocked[i] && if (seed == null) light(c) >= threshold && maxOf(r(c), g(c), b(c)) - minOf(r(c), g(c), b(c)) < 80
            else { val s = pixels[seed]; (r(c)-r(s)).toDouble().pow(2) + (g(c)-g(s)).toDouble().pow(2) + (b(c)-b(s)).toDouble().pow(2) <= tolerance.coerceIn(8, 65).toDouble().pow(2) * 3 }
        }
        val seen = BooleanArray(pixels.size)
        val queue = IntArray(pixels.size)
        var best = IntArray(0)
        for (start in pixels.indices) {
            if (!candidate[start] || seen[start] || (seed != null && start != seed)) continue
            var head = 0; var tail = 1; queue[0] = start; seen[start] = true
            var edge = false
            while (head < tail) {
                val i = queue[head++]; val x = i % width; val y = i / width
                if (x == 0 || y == 0 || x == width - 1 || y == height - 1) edge = true
                /** 将尚未访问的候选邻点入队，避免连通搜索重复处理。 */
                fun visit(j: Int) { if (!seen[j] && candidate[j]) { seen[j] = true; queue[tail++] = j } }
                if (x > 0) visit(i-1); if (x+1 < width) visit(i+1); if (y > 0) visit(i-width); if (y+1 < height) visit(i+width)
            }
            if (!edge && tail >= maxOf(9, pixels.size / 1000) && tail < pixels.size * .65 && tail > best.size) best = queue.copyOf(tail)
        }
        if (best.isEmpty()) return null
        return BooleanArray(pixels.size).also { result -> best.forEach { result[it] = true } }
    }
}

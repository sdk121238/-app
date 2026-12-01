package com.example.vitiligo.algorithms

import android.graphics.Bitmap
import com.example.vitiligo.domain.model.ImagePoint
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** 根据照片给出带分割余量的搜索框，坐标使用原图像素。无法区分候选时返回空。 */
fun interface LesionBoxAlgorithm {
    fun suggest(image: Bitmap, excluded: List<ImagePoint>): List<ImagePoint>?
}

/** 在固定尺寸缩图上搜索，再分别用横纵缩放比换回原图坐标。 */
internal object LocalContrastLesionBox : LesionBoxAlgorithm {
    override fun suggest(image: Bitmap, excluded: List<ImagePoint>): List<ImagePoint>? {
        val scale = minOf(1f, 320f / maxOf(image.width, image.height))
        val width = maxOf(1, (image.width * scale).roundToInt())
        val height = maxOf(1, (image.height * scale).roundToInt())
        val scaleX = width.toFloat() / image.width
        val scaleY = height.toFloat() / image.height
        val small = Bitmap.createScaledBitmap(image, width, height, true)
        return try {
            val pixels = IntArray(width * height)
            small.getPixels(pixels, 0, width, 0, 0, width, height)
            val mask = excluded.map { ImagePoint(it.x * scaleX, it.y * scaleY) }
            val box = LesionBoxSearch.find(pixels, width, height, mask) ?: return null
            listOf(
                ImagePoint(box.left / scaleX, box.top / scaleY), ImagePoint(box.right / scaleX, box.top / scaleY),
                ImagePoint(box.right / scaleX, box.bottom / scaleY), ImagePoint(box.left / scaleX, box.bottom / scaleY),
            )
        } finally {
            if (small !== image) small.recycle()
        }
    }
}

/** 分别搜索比局部背景深、浅或偏色的连通区域；阈值使用 8 位像素通道差。 */
internal object LesionBoxSearch {
    data class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width get() = right - left
        val height get() = bottom - top
        val area get() = width * height

        fun padded(padding: Int) = Bounds(left - padding, top - padding, right + padding, bottom + padding)

        fun overlap(other: Bounds): Double {
            val commonWidth = (minOf(right, other.right) - maxOf(left, other.left)).coerceAtLeast(0)
            val commonHeight = (minOf(bottom, other.bottom) - maxOf(top, other.top)).coerceAtLeast(0)
            val common = commonWidth * commonHeight
            return common.toDouble() / minOf(area, other.area)
        }
    }

    private data class Candidate(val bounds: Bounds, val score: Double)

    /** 局部对比度减弱光照渐变的影响，排除小贴后的像素也不参与背景估计。 */
    fun find(pixels: IntArray, width: Int, height: Int, excluded: List<ImagePoint>): Bounds? {
        if (minOf(width, height) < 16) return null
        val image = Bounds(0, 0, width, height)
        val backgroundRadius = (minOf(width, height) * 0.29).roundToInt()
        val valid = BooleanArray(pixels.size) { index ->
            !insidePolygon(index % width + .5f, index / width + .5f, excluded)
        }
        val sums = LocalSums(pixels, width, valid)
        val contrast = Array(3) { FloatArray(pixels.size) }
        for (y in 0 until height) for (x in 0 until width) {
            val i = y * width + x
            if (!valid[i]) continue
            val local = window(x, y, 1, image)
            val background = window(x, y, backgroundRadius, image)
            val localCount = sums.total(0, local)
            val backgroundCount = sums.total(0, background)
            if (backgroundCount < background.area * .6 || localCount != local.area) continue
            for (channel in contrast.indices) {
                val smallMean = sums.total(channel + 1, local).toFloat() / localCount
                val backgroundMean = sums.total(channel + 1, background).toFloat() / backgroundCount
                contrast[channel][i] = (smallMean - backgroundMean) / if (channel == 0) 8f else 7f
            }
        }

        val candidates = contrast.flatMap { channel ->
            components(channel, 1, image, sums) + components(channel, -1, image, sums)
        }
        val best = candidates.maxByOrNull(Candidate::score) ?: return null
        // 不在两个相近强度且互不重叠的目标之间替用户作决定。
        val ambiguous = candidates.any { it.score >= best.score * .82 && it.bounds.overlap(best.bounds) < .25 }
        return best.bounds.takeUnless { ambiguous }
    }

    private fun window(x: Int, y: Int, radius: Int, image: Bounds) = Bounds(
        maxOf(0, x - radius), maxOf(0, y - radius),
        minOf(image.right, x + radius + 1), minOf(image.bottom, y + radius + 1),
    )

    /** 四邻域连通候选，去掉细长条、贴边区域以及中心没有目标的空心区域。 */
    private fun components(contrast: FloatArray, sign: Int, image: Bounds, sums: LocalSums): List<Candidate> {
        val width = image.width
        val labels = IntArray(contrast.size) { -1 }
        val queue = IntArray(contrast.size)
        val candidates = mutableListOf<Candidate>()
        for (start in contrast.indices) {
            if (labels[start] >= 0 || contrast[start] * sign < 1f) continue
            var head = 0
            var tail = 1
            queue[0] = start
            labels[start] = start
            var left = width
            var top = image.height
            var right = 0
            var bottom = 0
            var strength = 0.0

            fun visit(index: Int) {
                if (labels[index] < 0 && contrast[index] * sign >= 1f) {
                    labels[index] = start
                    queue[tail++] = index
                }
            }

            while (head < tail) {
                val index = queue[head++]
                val x = index % width
                val y = index / width
                left = minOf(left, x)
                top = minOf(top, y)
                right = maxOf(right, x + 1)
                bottom = maxOf(bottom, y + 1)
                strength += contrast[index] * sign
                if (x > 0) visit(index - 1)
                if (x < width - 1) visit(index + 1)
                if (y > 0) visit(index - width)
                if (y < image.height - 1) visit(index + width)
            }

            val bounds = Bounds(left, top, right, bottom)
            val shortSide = minOf(bounds.width, bounds.height)
            if (shortSide < 6 || maxOf(bounds.width, bounds.height) > shortSide * 3.5) continue
            if (tail < maxOf(24.0, image.area * .0015) || tail > image.area * .32) continue
            val fill = tail.toDouble() / bounds.area
            val center = ((top + bottom) / 2) * width + (left + right) / 2
            val meanStrength = strength / tail
            if (fill < .42 || labels[center] != start || meanStrength < 1.25) continue
            val padded = bounds.padded(maxOf(3, (shortSide * .11).roundToInt()))
            if (padded.left < 0 || padded.top < 0 || padded.right > width || padded.bottom > image.height) continue
            if (sums.total(0, padded) != padded.area) continue

            val score = minOf(meanStrength, 5.0) * fill * minOf(1.0, sqrt(tail / (image.area * .006)))
            candidates.add(Candidate(padded, score))
        }
        return candidates
    }

    private fun insidePolygon(x: Float, y: Float, polygon: List<ImagePoint>): Boolean {
        var inside = false
        for (i in polygon.indices) {
            val a = polygon[i]
            val b = polygon[(i + 1) % polygon.size]
            if ((a.y > y) != (b.y > y) && x < (b.x - a.x) * (y - a.y) / (b.y - a.y) + a.x) inside = !inside
        }
        return inside
    }

    /** 积分图保存有效像素计数、亮度和两个色彩通道，使不同大小的局部均值共用一次扫描。 */
    private class LocalSums(pixels: IntArray, width: Int, valid: BooleanArray) {
        private val stride = width + 1
        private val sums = Array(4) { IntArray(stride * (pixels.size / width + 1)) }

        init {
            for (i in pixels.indices) {
                val offset = (i / width + 1) * stride + i % width + 1
                val rgb = pixels[i]
                val red = (rgb shr 16) and 255
                val green = (rgb shr 8) and 255
                val blue = rgb and 255
                val include = if (valid[i]) 1 else 0
                add(0, offset, include)
                add(1, offset, (red * 21 + green * 72 + blue * 7) / 100 * include)
                add(2, offset, (red - green) * include)
                add(3, offset, (blue - green) * include)
            }
        }

        private fun add(channel: Int, offset: Int, value: Int) {
            val data = sums[channel]
            data[offset] = value + data[offset - 1] + data[offset - stride] - data[offset - stride - 1]
        }

        fun total(channel: Int, box: Bounds): Int {
            val data = sums[channel]
            val top = box.top * stride
            val bottom = box.bottom * stride
            return data[bottom + box.right] - data[bottom + box.left] - data[top + box.right] + data[top + box.left]
        }
    }
}

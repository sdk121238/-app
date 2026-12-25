package com.example.vitiligo.algorithms

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.roundToInt

/** 三个指标均表示同图相对信号，不做绝对浓度反演。 */
enum class SkinMetric { PIGMENT, HEMOGLOBIN, WATER }
data class MapReference(val center: SkinPoint, val radius: Int)
data class SkinMap(
    val metric: SkinMetric, val bands: List<SkinBand>, val width: Int, val height: Int,
    val values: FloatArray, val limit: Float, val validCount: Int, val reference: MapReference?,
)

interface SkinMapAlgorithm {
    fun bands(cube: SkinSpectrum, metric: SkinMetric): List<SkinBand>
    fun compute(cube: SkinSpectrum, metric: SkinMetric, reference: MapReference? = null): SkinMap
}

/** 直接使用 BSQ，红绿指数沿用选区分析定义。近红外水吸收差只在对应波段存在时开放。 */
object RelativeSkinMaps : SkinMapAlgorithm {
    override fun bands(cube: SkinSpectrum, metric: SkinMetric): List<SkinBand> {
        if (metric == SkinMetric.WATER) {
            fun near(target: Int) = cube.wavelengthsNm.mapIndexedNotNull { i, nm ->
                if (nm != null && abs(nm - target) <= 10) SkinBand(i, nm) else null
            }.minByOrNull { abs(it.nm - target) }
            return listOfNotNull(near(850), near(970)).takeIf { it.size == 2 }.orEmpty()
        }
        val channels = runCatching { RelativeSkinIndices.select(cube) }.getOrNull() ?: return emptyList()
        return if (metric == SkinMetric.PIGMENT) listOf(channels.red)
            else listOf(channels.red, channels.green ?: return emptyList())
    }

    override fun compute(cube: SkinSpectrum, metric: SkinMetric, reference: MapReference?): SkinMap {
        val bands = bands(cube, metric)
        require(bands.isNotEmpty()) { "缺少该指标需要的有效波段。" }
        val w = cube.width
        val h = cube.height
        require(w.toLong() * h in 1L..1048576L) { "热力图最多支持 1048576 个像素，请先裁剪原始光谱。" }
        val first = cube.rawBand(bands[0].index)
        val second = bands.getOrNull(1)?.let { cube.rawBand(it.index) }
        fun index(a: Double, b: Double) = when (metric) {
            SkinMetric.PIGMENT -> -100 * log10(a)
            SkinMetric.HEMOGLOBIN -> 100 * log10(a / b)
            SkinMetric.WATER -> log10(a / b)
        }
        fun valid(a: Double, b: Double) = a.isFinite() && b.isFinite() && a > 0 && b > 0
        val values = FloatArray(w * h) { Float.NaN }
        val scratch = FloatArray(values.size)
        var count = 0
        for (i in values.indices) {
            val a = first[i].toDouble()
            val b = second?.get(i)?.toDouble() ?: 1.0
            if (valid(a, b)) {
                values[i] = index(a, b).toFloat()
                scratch[count++] = values[i]
            }
        }
        require(count > 0) { "选用波段没有有效信号，请检查光照与原始文件。" }
        // 默认中位数能降低高光影响。选择参照圈后先求各波段均值，再计算参照指数。
        val baseline = if (reference == null) {
            scratch.sort(0, count)
            (scratch[(count - 1) / 2] + scratch[count / 2]) / 2
        } else {
            val (x, y) = reference.center
            val r = reference.radius
            require(r in 1..64 && x in r until w-r && y in r until h-r) { "参照圈越界，请靠近画面中间。" }
            var sumA = 0.0
            var sumB = 0.0
            var total = 0
            var used = 0
            for (dy in -r..r) for (dx in -r..r) {
                if (dx*dx + dy*dy > r*r) continue
                total++
                val i = (y+dy)*w + x+dx
                if (!values[i].isFinite()) continue
                sumA += first[i].toDouble()
                sumB += second?.get(i)?.toDouble() ?: 1.0
                used++
            }
            require(used * 10 >= total * 9) { "参照区有效信号不足 90%，请更换参照或恢复全图中位数。" }
            index(sumA / used, sumB / used).toFloat()
        }
        var j = 0
        for (i in values.indices) if (values[i].isFinite()) {
            values[i] -= baseline
            scratch[j++] = abs(values[i])
        }
        // 仅限制色阶，保留点读原值。下限避免把接近均匀的微小噪声放大成强色差。
        scratch.sort(0, count)
        val floor = if (metric == SkinMetric.WATER) .02f else 2f
        val limit = scratch[((count - 1) * .98).roundToInt()].coerceAtLeast(floor)
        return SkinMap(metric, bands, w, h, values, limit, count, reference)
    }
}

/** 冷蓝到象牙白再到暖橙。深灰保留给无效像素。 */
object MapColors {
    const val INVALID = 0xFF38363D.toInt()
    val stops = listOf(0xFF164578, 0xFF54B5BF, 0xFFFFF4DD, 0xFFF19A53, 0xFF9D253F).map { it.toInt() }
    fun color(v: Float, limit: Float): Int {
        if (!v.isFinite()) return INVALID
        val pos = ((v / limit).coerceIn(-1f, 1f) + 1f) * 2f
        val i = pos.toInt().coerceAtMost(3)
        val fraction = pos - i
        fun channel(shift: Int): Int {
            val a = (stops[i] ushr shift) and 255
            val b = (stops[i+1] ushr shift) and 255
            return (a + fraction * (b - a)).roundToInt() shl shift
        }
        return (255 shl 24) or channel(16) or channel(8) or channel(0)
    }
}

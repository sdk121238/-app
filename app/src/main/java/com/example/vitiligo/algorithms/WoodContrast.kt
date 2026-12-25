package com.example.vitiligo.algorithms

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/** 仅标记伍德灯下的相对增强，不把周围区域解释为确诊正常皮肤。 */
enum class WoodLabel(val code: Byte) { UNKNOWN(0), SURROUND(1), CANDIDATE(2) }
data class WoodResult(val version: String, val bands: List<SkinBand>, val mask: ByteArray, val notice: String?)
fun interface WoodAlgorithm {
    fun segment(cube: SkinSpectrum): WoodResult
}

/** 假定取景内大部分为邻近可比皮肤。蓝光亮度和蓝绿比同时增强时取交集。 */
object WoodContrast : WoodAlgorithm {
    private const val VERSION = "wood-contrast-1"

    override fun segment(cube: SkinSpectrum): WoodResult {
        val w = cube.width
        val h = cube.height
        require(w in 8..4096 && h in 8..4096 && w.toLong()*h <= 1048576L) { "伍德灯图像尺寸不支持。" }
        val n = w*h
        fun near(target: Int, tolerance: Int) = requireNotNull(cube.wavelengthsNm.mapIndexedNotNull { i, nm ->
            if (nm != null && abs(nm-target) <= tolerance) SkinBand(i,nm) else null
        }.minByOrNull { abs(it.nm-target) }) { "缺少接近 $target nm 的有效波段。" }
        val bands = listOf(near(445,15),near(480,15),near(545,20))
        val (b1,b2,g) = bands.map { cube.rawBand(it.index) }
        val mask = ByteArray(n)
        val intensity = DoubleArray(n)
        val ratio = DoubleArray(n)
        val work = DoubleArray(n)
        var valid = 0
        for (i in 0 until n) {
            if (b1[i] <= 0 || b2[i] <= 0 || g[i] <= 0 ||
                !b1[i].isFinite() || !b2[i].isFinite() || !g[i].isFinite()) continue
            intensity[i] = sqrt(b1[i].toDouble() * b2[i])
            ratio[i] = intensity[i] / g[i]
            valid++
        }
        require(valid >= n * .7) { "有效信号不足 70%，请检查光照和遮挡后重拍。" }

        // 用中位数与中位绝对偏差估计基线及波动，不使用预览的灰度拉伸。
        fun stats(values: DoubleArray): Pair<Double,Double> {
            var j = 0
            for (v in values) if (v > 0) work[j++] = v
            work.sort(0,j)
            val med = work[j/2]
            for (i in 0 until j) work[i] = abs(work[i] - med)
            work.sort(0,j)
            return med to (work[j/2] * 1.4826)
        }
        val (base, noise) = stats(intensity)
        val (color, variation) = stats(ratio)
        val bright = max(base * .25, noise * 3)
        val blue = max(color * .08, variation * 2.5)
        val pending = BooleanArray(n)
        for (i in 0 until n) {
            val value = intensity[i]
            if (value < base * .25 || value > base * 6 || ratio[i] > color * 5) continue
            when {
                value >= base + bright && ratio[i] >= color + blue -> pending[i] = true
                value < base + bright * .65 && ratio[i] < color + blue * .75 -> mask[i] = WoodLabel.SURROUND.code
            }
        }

        // 八邻域去除孤立亮点。小斑块保留为不确定区域，不强行归入周围皮肤。
        val queue = IntArray(n)
        var components = 0
        for (start in pending.indices) {
            if (!pending[start]) continue
            var head = 0
            var tail = 1
            pending[start] = false
            queue[0] = start
            while (head < tail) {
                val p = queue[head++]
                val x = p % w
                val y = p / w
                for (ny in max(0,y-1)..minOf(h-1,y+1)) for (nx in max(0,x-1)..minOf(w-1,x+1)) {
                    val i = ny*w+nx
                    if (pending[i]) { pending[i] = false; queue[tail++] = i }
                }
            }
            if (tail < max(6,n/4000)) continue
            for (i in 0 until tail) mask[queue[i]] = WoodLabel.CANDIDATE.code
            components++
        }
        val comparable = mask.count { it == WoodLabel.SURROUND.code }
        require(comparable >= .45*n) { "周围可比区域不足，请多拍入邻近皮肤。" }
        val notice = when {
            components == 0 -> "未找到足够清晰的蓝光增强区。不能据此排除脱色，请检查原图。"
            mask.count { it == WoodLabel.UNKNOWN.code } > n*.2 -> "不确定区域较多，请检查反光、阴影与取景。"
            else -> null
        }
        return WoodResult(VERSION,bands,mask,notice)
    }
}

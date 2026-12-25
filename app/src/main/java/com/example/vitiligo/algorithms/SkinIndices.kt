package com.example.vitiligo.algorithms

import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.log10

/** BSQ 按零起始索引读取。波长必须有物理单位，缺失或标记为坏波段时传 null。 */
interface SkinSpectrum {
    val width: Int
    val height: Int
    val wavelengthsNm: List<Double?>
    fun rawBand(index: Int): FloatBuffer
}

data class SkinPoint(val x: Int, val y: Int)
data class SkinBand(val index: Int, val nm: Double)
data class SkinChannels(val red: SkinBand, val green: SkinBand?)
data class SkinRegion(val center: SkinPoint, val valid: Int, val total: Int, val red: Double, val green: Double?)
data class SkinDifference(
    val version: String, val channels: SkinChannels, val radiusPx: Int,
    val target: SkinRegion, val reference: SkinRegion, val deltaMI: Double, val deltaEI: Double?,
)

/** 预先选波段，界面可用同一红光平面定位像素。 */
interface SkinIndexAlgorithm {
    val version: String
    fun select(spectrum: SkinSpectrum): SkinChannels
    fun analyze(spectrum: SkinSpectrum, target: SkinPoint, reference: SkinPoint, radius: Int): SkinDifference
}

/** 同图两区的光密度差。范围和有效率为工程质控参数，不是皮肤分类阈值。 */
object RelativeSkinIndices : SkinIndexAlgorithm {
    override val version = "relative-rg-1"

    override fun select(spectrum: SkinSpectrum): SkinChannels {
        val bands = spectrum.wavelengthsNm.mapIndexedNotNull { i, nm ->
            nm?.takeIf { it.isFinite() && it > 0 }?.let { SkinBand(i, it) }
        }
        require(bands.isNotEmpty()) { "没有可靠的波长信息。请用新版重新采集，或核对 HDR 的波长和单位。" }
        fun closest(nm: Int) = bands.filter { abs(it.nm - nm) <= 25 }.minByOrNull { abs(it.nm - nm) }
        val red = requireNotNull(closest(660)) { "缺少可用的 635–685 nm 红光波段，无法分析。" }
        return SkinChannels(red, closest(560))
    }

    override fun analyze(spectrum: SkinSpectrum, target: SkinPoint, reference: SkinPoint, radius: Int): SkinDifference {
        val channels = select(spectrum)
        val w = spectrum.width
        val h = spectrum.height
        require(radius in 2..64 && listOf(target, reference).all {
            it.x in radius until w - radius && it.y in radius until h - radius
        }) { "取样圈超出画面，请往内点或缩小范围。" }
        val dx = target.x.toLong() - reference.x
        val dy = target.y.toLong() - reference.y
        require(dx * dx + dy * dy > 4L * radius * radius) { "两个取样圈重叠，请拉开距离。" }
        val red = spectrum.rawBand(channels.red.index)
        val green = channels.green?.let { spectrum.rawBand(it.index) }

        // 红绿共用同一有效像素掩膜。先算区域均值再取对数，拒绝以极小常数替代无效值。
        fun sample(p: SkinPoint, label: String): SkinRegion {
            var count = 0
            var total = 0
            var r = 0.0
            var g = 0.0
            for (y in -radius..radius) for (x in -radius..radius) {
                if (x*x + y*y > radius*radius) continue
                total++
                val i = (p.y + y) * w + p.x + x
                val rv = red[i]
                val gv = green?.get(i)
                if (!rv.isFinite() || rv <= 0 || (gv != null && (!gv.isFinite() || gv <= 0))) continue
                count++
                r += rv
                if (gv != null) g += gv
            }
            require(count * 10 >= total * 9) { "${label}有效像素不足 90%，请换位置或重新采集。" }
            return SkinRegion(p, count, total, r / count, if (green == null) null else g / count)
        }
        val a = sample(target, "关注区")
        val b = sample(reference, "参照区")
        val mi = 100 * log10(b.red / a.red)
        val ei = if (a.green != null && b.green != null)
            100 * log10((a.red / a.green) / (b.red / b.green)) else null
        return SkinDifference(version, channels, radius, a, b, mi, ei)
    }
}

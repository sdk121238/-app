package com.example.vitiligo.presentation.banlan

import com.example.vitiligo.algorithms.OpticalSettings
import kotlin.math.ceil
import kotlin.math.max
import java.util.concurrent.atomic.AtomicBoolean
import java.io.File
import kotlinx.coroutines.delay

internal fun MateSpecControls.optics() = OpticalSettings(
    exposureLabels.getOrNull(selectedExposure).takeIf { exposureKnown }.orEmpty(),
    gain.takeIf { gainSupported }, ledEnabled.takeIf { ledSupported })

/** 只检查已知分辨率的紧排 RAW 是否达到存储上限。未知位深、带头或压缩文件不猜测。 */
internal data class RawClipping(val storageBits: Int, val fraction: Double) {
    companion object {
        fun read(folder: File): RawClipping? = runCatching {
            val raw = folder.listFiles()?.singleOrNull { it.isFile && it.extension.equals("raw", true) } ?: return null
            val count = 864 * 648
            val bytes = when (raw.length()) {
                count.toLong() -> 1
                2L * count -> 2
                else -> return null
            }
            val data = raw.readBytes()
            var full = 0
            for (p in data.indices step bytes) {
                if (data[p].toInt() == -1 && (bytes == 1 || data[p+1].toInt() == -1)) full++
            }
            RawClipping(bytes * 8, full.toDouble() / count)
        }.getOrNull()
    }
}

/** MSI 预览采用 8 位显示亮度，单波段和全部波段拼图都按当前预览统计。 */
internal data class LiveHistogram(val bins: IntArray, val clipped: Double, val p95: Int) {
    companion object {
        fun measure(pixels: IntArray, count: Int): LiveHistogram {
            require(count in 1..pixels.size)
            val bins = IntArray(256)
            for (i in 0 until count) {
                val c = pixels[i]
                val y = (77 * (c shr 16 and 255) + 150 * (c shr 8 and 255) + 29 * (c and 255)) shr 8
                bins[y]++
            }
            var total = 0
            val p95 = bins.indices.first { total += bins[it]; total >= ceil(count * .95).toInt() }
            return LiveHistogram(bins, bins[255].toDouble() / count, p95)
        }
    }
}

/** 单次只改变一个参数。过亮先降低增益，偏暗先增加曝光。 */
internal data class ExposureAdvice(val text: String, val exposure: Int? = null, val gain: Int? = null) {
    val adjustable get() = exposure != null || gain != null
}

internal fun MateSpecControls.recommend(hist: LiveHistogram): ExposureAdvice {
    val high = hist.clipped >= .01 || hist.p95 >= 248
    if (!high && hist.p95 >= 155) return ExposureAdvice("预览亮度合适")
    val direction = if (high) -1 else 1
    val label = if (high) "偏亮" else "偏暗"
    val levels = exposureLabels.mapIndexedNotNull { i, value ->
        value.trim().removeSuffix("ms").trim().toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }?.let { i to it }
    }.sortedBy { it.second }
    val current = levels.indexOfFirst { it.first == selectedExposure }
    val exposure = if (exposureKnown && exposureSupported && current >= 0)
        levels.getOrNull(current + direction)?.first else null
    val step = gainStep.coerceAtLeast(1)
    val last = (gainMax - gainMin) / step
    val target = ((gain - gainMin) / step + direction * max(1, last / 10)).coerceIn(0, last.coerceAtLeast(0))
    val nextGain = (gainMin + target * step).takeIf { gainSupported && it != gain && it in gainMin..gainMax }
    return when {
        nextGain != null && (high || exposure == null) -> ExposureAdvice("$label · 建议增益 $nextGain", gain = nextGain)
        exposure != null -> ExposureAdvice("$label · 建议曝光 ${exposureLabels[exposure]} ms", exposure = exposure)
        else -> ExposureAdvice(if (high) "请减弱光照或避开反光" else "请补光或检查遮挡")
    }
}

/** 等待新帧连续给出相同建议。到达合适区间、来回跳档或多次调节无效时停止。 */
internal class ExposureRun {
    private var previous: ExposureAdvice? = null
    private val seen = mutableSetOf<Pair<Int,Int>>()
    var finished = false
        private set

    fun next(controls: MateSpecControls, advice: ExposureAdvice): ExposureAdvice? {
        if (finished) return null
        if (previous != advice) {
            previous = advice
            return null
        }
        previous = null
        seen += controls.selectedExposure to controls.gain
        val target = (advice.exposure ?: controls.selectedExposure) to (advice.gain ?: controls.gain)
        if (!advice.adjustable || seen.size > 12 || target in seen) {
            finished = true
            return null
        }
        return advice
    }
}

/** SDK 每档回读实际状态。等待新帧，避免连续按同一幅旧图调参。 */
internal suspend fun MateSpecRuntime.autoExposure(
    band: MateSpecBand?, running: AtomicBoolean, beforeChange: suspend () -> Unit,
): Pair<MateSpecControls, String> {
    val run = ExposureRun()
    var lastCount: Long? = null
    var changed = false
    var before: LiveHistogram? = null
    var unresponsive = 0
    repeat(32) {
        if (!running.get()) return controls() to "已停止，保留当前参数"
        val frame = readPreview(band)
        val hist = frame?.histogram
        if (hist == null || (lastCount != null && lastCount == frame.counter)) {
            delay(200)
            return@repeat
        }
        lastCount = frame.counter
        val state = controls()
        val advice = state.recommend(hist)
        val next = run.next(state, advice)
        if (run.finished) {
            val status = if (advice.adjustable) "已停止调节，请调整光照或手动微调" else advice.text
            return state to status
        }
        if (next == null) {
            delay(180)
        } else {
            // 某些预览会自动拉伸亮度。连续调档而画面没有响应时避免追到硬件极值。
            before?.let {
                unresponsive = if (kotlin.math.abs(hist.p95 - it.p95) < 3 &&
                    kotlin.math.abs(hist.clipped - it.clipped) < .002) unresponsive + 1 else 0
            }
            if (unresponsive >= 2) return state to "亮度变化很小，请检查光照或手动调参"
            before = hist
            if (!changed) beforeChange()
            if (!running.get()) return state to "已停止调参"
            changed = true
            next.exposure?.let { setExposure(it) }
            next.gain?.let { setGain(it) }
            delay(480)
            val actual = controls()
            if ((next.exposure != null && actual.selectedExposure != next.exposure) ||
                (next.gain != null && actual.gain != next.gain)) return actual to "相机未确认参数，请手动检查"
        }
    }
    return controls() to "未稳定，请保持画面静止后再试"
}

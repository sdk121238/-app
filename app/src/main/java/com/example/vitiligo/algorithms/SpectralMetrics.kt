package com.example.vitiligo.algorithms

import kotlin.math.abs
import kotlin.math.sqrt

/** 光谱校准所用的曝光档、增益及灯光。设备与连接的隔离由单次相机会话负责。 */
data class OpticalSettings(val exposureMs: String, val gain: Int?, val led: Boolean?)
data class ReferenceBand(val mean: Double, val deviation: Double)
data class SpectralReference(
    val width: Int, val height: Int, val settings: OpticalSettings, val wavelengths: List<Double?>,
    val bands: List<ReferenceBand>, val time: Long,
)
data class WhiteCalibration(val dark: SpectralReference, val white: SpectralReference) {
    /** 参考板相对信号，不裁剪超出 0–1 的值，以便发现曝光或光照问题。 */
    fun correct(index: Int, signal: Double): Double {
        val zero = dark.bands[index].mean
        return (signal - zero) / (white.bands[index].mean - zero)
    }
}

data class BandReading(
    val index: Int, val wavelengthNm: Double?, val mean: Double?, val relative: Double?,
    val validFraction: Double, val outsideFraction: Double?, val flat: Boolean,
)
data class CaptureQuality(
    val version: String, val bands: List<BandReading>, val warnings: List<String>,
    val calibrated: Boolean, val focusContrast: Double?,
)
data class SpectralSample(val x: Double, val first: Double, val second: Double? = null)

/** 逐波段计算，只保留当前浮点平面。门限为试验性质的采集提示，不是临床判定。 */
object SpectralMetrics {
    private const val COVERAGE = .95

    /** 中心区域均匀取样，避免板边缘和镜头暗角。暗场允许真实零值。 */
    fun reference(cube: SkinSpectrum, settings: OpticalSettings, time: Long): SpectralReference {
        require(settings.exposureMs.isNotBlank()) { "相机没有返回曝光档位，不能校准。" }
        val bands = cube.wavelengthsNm.indices.map { i ->
            val values = cube.rawBand(i)
            var count = 0
            var total = 0
            var sum = 0.0
            var squared = 0.0
            for (y in cube.height/5 until cube.height - cube.height/5) {
                for (x in cube.width/5 until cube.width - cube.width/5) {
                    total++
                    val value = values[y * cube.width + x].toDouble()
                    if (!value.isFinite()) continue
                    sum += value
                    squared += value * value
                    count++
                }
            }
            require(count >= total * COVERAGE && count > 0) { "第 ${i+1} 波段有效像素不足，请重拍参考。" }
            val mean = sum / count
            ReferenceBand(mean, sqrt((squared / count - mean * mean).coerceAtLeast(0.0)))
        }
        return SpectralReference(cube.width, cube.height, settings, cube.wavelengthsNm, bands, time)
    }

    /** 对两份参考逐波段验证动态范围和白板均匀性。 */
    fun calibrate(dark: SpectralReference, white: SpectralReference): WhiteCalibration {
        require(dark.settings == white.settings && dark.width == white.width && dark.height == white.height &&
            dark.wavelengths == white.wavelengths && dark.bands.size == white.bands.size &&
            dark.bands.size == dark.wavelengths.size && dark.bands.isNotEmpty()) { "参考的参数或波段已经改变，请重新校准。" }
        for (i in dark.bands.indices) {
            val d = dark.bands[i]
            val w = white.bands[i]
            val span = w.mean - d.mean
            require(span.isFinite() && w.mean > 0 && span > maxOf(5 * d.deviation, .10 * w.mean)) {
                "第 ${i+1} 波段黑白信号差太小，请遮严镜头重拍暗场，并检查白板光照。"
            }
            require(w.deviation / span <= .25) { "第 ${i+1} 波段白板不均匀，请避开阴影和反光后重拍。" }
        }
        return WhiteCalibration(dark, white)
    }

    fun matches(ref: SpectralReference, cube: SkinSpectrum, settings: OpticalSettings) =
        ref.settings == settings && ref.width == cube.width && ref.height == cube.height &&
            ref.wavelengths == cube.wavelengthsNm && ref.bands.size == cube.wavelengthsNm.size

    /** 全画面质量检查。没有白参考时不推断饱和上限；纹理对比只作辅助提示。 */
    fun assess(cube: SkinSpectrum, calibration: WhiteCalibration? = null): CaptureQuality {
        val pixels = cube.width * cube.height
        val focusBand = cube.wavelengthsNm.indices.minByOrNull { abs((cube.wavelengthsNm[it] ?: 0.0) - 560) }
        var contrast: Double? = null
        val readings = cube.wavelengthsNm.mapIndexed { i, nm ->
            val v = cube.rawBand(i)
            var valid = 0
            var outside = 0
            var sum = 0.0
            var low = Double.POSITIVE_INFINITY
            var high = Double.NEGATIVE_INFINITY
            var gradient = 0.0
            var edges = 0
            for (p in 0 until pixels) {
                val value = v[p].toDouble()
                if (!value.isFinite() || value <= 0) continue
                sum += value
                low = minOf(low, value)
                high = maxOf(high, value)
                valid++
                if (calibration != null && calibration.correct(i, value) !in 0.0..1.05) outside++
                if (i == focusBand) {
                    val x = p % cube.width
                    if (x > 0 && v[p-1].isFinite() && v[p-1] > 0) {
                        gradient += abs(value - v[p-1])
                        edges++
                    }
                    if (p >= cube.width && v[p-cube.width].isFinite() && v[p-cube.width] > 0) {
                        gradient += abs(value - v[p-cube.width])
                        edges++
                    }
                }
            }
            val mean = if (valid == 0) null else sum / valid
            if (edges > 0 && mean != null) contrast = gradient / edges / mean
            BandReading(i, nm, mean, if (mean != null) calibration?.correct(i, mean) else null,
                valid.toDouble() / pixels, if (calibration != null && valid > 0) outside.toDouble()/valid else null,
                mean != null && high - low < mean * .001)
        }
        val warnings = buildList {
            val weak = readings.count { it.validFraction < COVERAGE }
            if (weak > 0) add("$weak 个波段有效信号不足 95%，请检查遮挡或光照。")
            if (readings.any { it.flat }) add("部分波段接近单一亮度，请检查曝光和镜头遮挡。")
            if (readings.any { (it.outsideFraction ?: 0.0) > .05 }) add("部分信号超出黑白参考范围，请检查反光、光照或重新校准。")
            if (contrast != null && contrast!! < .003) add("画面纹理较弱，请检查对焦和拍摄距离。")
            if (readings.any { it.wavelengthNm == null }) add("部分波长未知，曲线仅显示有波长的波段。")
        }
        return CaptureQuality("spectral-qc-1", readings, warnings, calibration != null, contrast)
    }

    /** A/B 共用与指数相同的圆心及半径，每个波段至少 90% 有效才参与曲线。 */
    fun regions(cube: SkinSpectrum, selection: SkinDifference, calibration: WhiteCalibration?): List<SpectralSample> =
        cube.wavelengthsNm.mapIndexedNotNull { i, nm ->
            if (nm == null) return@mapIndexedNotNull null
            val plane = cube.rawBand(i)
            fun mean(point: SkinPoint): Double? {
                val r = selection.radiusPx
                var total = 0
                var count = 0
                var sum = 0.0
                for (y in -r..r) for (x in -r..r) {
                    if (x*x + y*y > r*r) continue
                    total++
                    val v = plane[(point.y+y)*cube.width + point.x+x]
                    if (v.isFinite() && v > 0) { sum += v; count++ }
                }
                if (count < total * .90) return null
                val raw = sum / count
                return calibration?.correct(i, raw) ?: raw
            }
            val a = mean(selection.target.center) ?: return@mapIndexedNotNull null
            val b = mean(selection.reference.center) ?: return@mapIndexedNotNull null
            SpectralSample(nm, a, b)
        }.sortedBy { it.x }
}

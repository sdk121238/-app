/** 原图多边形测量模块：统一像素面积、颜色校正及正常皮肤色差计算，UI 不持有计算实现。 */
package com.example.vitiligo.algorithms
import android.graphics.Bitmap
import com.example.vitiligo.domain.model.*
import com.example.vitiligo.camera.apply
import com.example.vitiligo.domain.repository.LesionAnalyzer
import kotlin.math.abs

fun interface PolygonMeasurementAlgorithm {
    /** 约定结合轮廓、正常皮肤参考与标定信息生成面积和色差结果。 */
    fun analyze(image: Bitmap, points: List<ImagePoint>, reference: ImagePoint, calibration: CalibrationInfo): AnalysisResult
}
class BasicPolygonMeasurement(private val lesion: LesionAnalyzer) : PolygonMeasurementAlgorithm {
    /** 校验轮廓并校正病灶及参考肤色，再委托分析器计算测量结果。 */
    override fun analyze(image: Bitmap, points: List<ImagePoint>, reference: ImagePoint, calibration: CalibrationInfo): AnalysisResult {
        require(ContourGeometry.isValid(points)) { "轮廓退化或存在交叉，请调整顶点顺序后重试" }
        val average = averageColor(image, points, calibration.colorCorrection) ?: error("轮廓内没有有效像素")
        val pixel = image.getPixel(reference.x.toInt().coerceIn(0,image.width-1), reference.y.toInt().coerceIn(0,image.height-1))
        val rgb = RgbColor(android.graphics.Color.red(pixel), android.graphics.Color.green(pixel), android.graphics.Color.blue(pixel))
        val normal = rgbToLab(calibration.colorCorrection?.apply(rgb) ?: rgb)
        return lesion.analyze(polygonArea(points).toInt(), average, normal, calibration).let {
            it.copy(algorithmVersion = "polygon-color-v2/" + it.algorithmVersion)
        }
    }
}
/** 多边形鞋带公式，得到用户勾画轮廓的像素面积。 */
private fun polygonArea(points: List<ImagePoint>): Double = abs(points.indices.sumOf { index ->
    val next = points[(index + 1) % points.size]
    (points[index].x.toDouble() * next.y) - (next.x.toDouble() * points[index].y)
}) / 2.0

/** 在轮廓内采样并先应用标定贴生成的 RGB 线性校正，再转换为 Lab。 */
private fun averageColor(bitmap: Bitmap, points: List<ImagePoint>, correction: com.example.vitiligo.domain.model.ColorCorrection?): LabColor? {
    val minX = points.minOf { it.x }.toInt().coerceIn(0, bitmap.width - 1); val maxX = points.maxOf { it.x }.toInt().coerceIn(0, bitmap.width - 1)
    val minY = points.minOf { it.y }.toInt().coerceIn(0, bitmap.height - 1); val maxY = points.maxOf { it.y }.toInt().coerceIn(0, bitmap.height - 1)
    var total = 0L; var r = 0L; var g = 0L; var b = 0L
    val stride = ((maxX - minX + maxY - minY) / 800).coerceAtLeast(1)
    for (y in minY..maxY step stride) for (x in minX..maxX step stride) if (insidePolygon(x.toFloat(), y.toFloat(), points)) {
        val color = bitmap.getPixel(x, y); r += android.graphics.Color.red(color); g += android.graphics.Color.green(color); b += android.graphics.Color.blue(color); total++
    }
    if (total == 0L) return null
    val rgb = RgbColor((r / total).toInt(), (g / total).toInt(), (b / total).toInt())
    val adjusted = correction?.apply(rgb) ?: rgb
    return rgbToLab(android.graphics.Color.rgb(adjusted.r, adjusted.g, adjusted.b))
}

/** 以 D65 为参考白点，将 sRGB 颜色转换为 CIE Lab。 */
internal fun rgbToLab(color: Int): LabColor {
    /** 将 sRGB 通道值线性化，为 XYZ 颜色转换提供输入。 */
    fun linear(value: Int): Double { val v = value / 255.0; return if (v <= 0.04045) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4) }
    val r = linear(android.graphics.Color.red(color)); val g = linear(android.graphics.Color.green(color)); val b = linear(android.graphics.Color.blue(color))
    val x = (0.4124564 * r + 0.3575761 * g + 0.1804375 * b) / 0.95047
    val y = 0.2126729 * r + 0.7151522 * g + 0.0721750 * b
    val z = (0.0193339 * r + 0.1191920 * g + 0.9503041 * b) / 1.08883
    /** 应用 Lab 的分段变换，在低亮度区保持连续。 */
    fun f(v: Double) = if (v > 0.008856) Math.cbrt(v) else 7.787 * v + 16.0 / 116.0
    val fx = f(x); val fy = f(y); val fz = f(z)
    return LabColor(116 * fy - 16, 500 * (fx - fy), 200 * (fy - fz))
}

/** 将 RGB 通道样本打包为整数颜色，复用统一的 Lab 转换。 */
internal fun rgbToLab(color: RgbColor): LabColor = rgbToLab(android.graphics.Color.rgb(color.r, color.g, color.b))

/** 用射线法判定采样点是否位于病灶轮廓内。 */
private fun insidePolygon(x: Float, y: Float, points: List<ImagePoint>): Boolean {
    var inside = false
    for (i in points.indices) { val j = (i + points.size - 1) % points.size; val pi = points[i]; val pj = points[j]; if ((pi.y > y) != (pj.y > y) && x < (pj.x - pi.x) * (y - pi.y) / (pj.y - pi.y) + pi.x) inside = !inside }
    return inside
}

/**
 * 静态原图的 V1 标定贴分析：检测唯一 ID 0 标记，按 20 mm 实际边长估算像素尺度，
 * 将完整贴片透视展开后采样黑/灰/白参考块，并拟合逐 RGB 通道的一阶线性校正。
 * 该打印色块未经仪器认证，颜色校正仅作为工程近似，不应解释为医疗级色彩测量。
 */
package com.example.vitiligo.camera

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import com.example.vitiligo.domain.model.ColorCorrection
import com.example.vitiligo.domain.model.RgbColor
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import org.opencv.objdetect.ArucoDetector
import org.opencv.objdetect.DetectorParameters
import org.opencv.objdetect.Objdetect
import kotlin.math.abs
import kotlin.math.sqrt

data class MarkerDetectionResult(
    val markerId: Int? = null,
    val corners: List<Offset> = emptyList(),
    val pixelsPerMm: Double? = null,
    val swatchRgb: List<RgbColor> = emptyList(),
    val colorCorrection: ColorCorrection? = null,
    val failureReason: String? = null,
) {
    val detected: Boolean get() = markerId == TARGET_ID && pixelsPerMm != null

    companion object {
        const val TARGET_ID = 0
        const val MARKER_EDGE_MM = 20.0
    }
}

/** Detect exactly one expected fiducial and sample the target's three rectified neutral patches. */
fun detectCalibrationTarget(bitmap: Bitmap): MarkerDetectionResult = runCatching {
    val rgba = Mat()
    val gray = Mat()
    val ids = Mat()
    val markerCorners = mutableListOf<Mat>()
    val warped = Mat()
    val transform = Mat()
    try {
        Utils.bitmapToMat(bitmap, rgba)
        Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
        val dictionary = Objdetect.getPredefinedDictionary(Objdetect.DICT_4X4_50)
        val detector = ArucoDetector(dictionary, DetectorParameters())
        detector.detectMarkers(gray, markerCorners, ids)
        val count = ids.total().toInt()
        if (count == 0) return@runCatching MarkerDetectionResult(failureReason = "未识别到标定码")
        if (count != 1) return@runCatching MarkerDetectionResult(failureReason = "画面中检测到多个标记，请只保留一张标定贴")
        val detectedId = IntArray(1)
        ids.get(0, 0, detectedId)
        if (detectedId[0] != MarkerDetectionResult.TARGET_ID) {
            return@runCatching MarkerDetectionResult(markerId = detectedId[0], failureReason = "标定码编号不匹配，请使用 V1 ID 0 标定贴")
        }
        if (markerCorners.size != 1) return@runCatching MarkerDetectionResult(failureReason = "标定码角点读取失败")
        val rawCorners = FloatArray(8)
        markerCorners.single().get(0, 0, rawCorners)
        val points = (0 until 4).map { index ->
            Point(rawCorners[index * 2].toDouble(), rawCorners[index * 2 + 1].toDouble())
        }
        val shortestSide = (0 until 4).minOf { i ->
            val a = points[i]; val b = points[(i + 1) % 4]
            kotlin.math.hypot(a.x - b.x, a.y - b.y)
        }
        if (shortestSide < MIN_MARKER_SIDE_PX) {
            return@runCatching MarkerDetectionResult(markerId = detectedId[0], failureReason = "标定码像素尺寸过小，请靠近并重新拍摄")
        }
        val areaPx = polygonArea(points)
        if (areaPx <= 0.0) return@runCatching MarkerDetectionResult(markerId = detectedId[0], failureReason = "标定码形状无效，请检查遮挡或透视角度")
        // 用四边形面积平方根减轻轻度透视对单边测量的影响；极端倾斜由实时门控另行提示。
        val pixelsPerMm = sqrt(areaPx) / MarkerDetectionResult.MARKER_EDGE_MM

        // Map the tag corners to their known location inside the full target, then rectify all patches.
        val destination = listOf(
            Point(2.0 * RECTIFY_PX_PER_MM, 4.0 * RECTIFY_PX_PER_MM),
            Point(22.0 * RECTIFY_PX_PER_MM, 4.0 * RECTIFY_PX_PER_MM),
            Point(22.0 * RECTIFY_PX_PER_MM, 24.0 * RECTIFY_PX_PER_MM),
            Point(2.0 * RECTIFY_PX_PER_MM, 24.0 * RECTIFY_PX_PER_MM),
        )
        setPerspectiveTransform(points, destination, transform)
        Imgproc.warpPerspective(rgba, warped, transform, Size(TARGET_WIDTH_MM * RECTIFY_PX_PER_MM, TARGET_HEIGHT_MM * RECTIFY_PX_PER_MM))
        val samples = listOf(24, 34, 44).map { xMm -> sampleSwatch(warped, xMm) }
        val correction = fitNeutralCorrection(samples)
        MarkerDetectionResult(
            markerId = detectedId[0],
            corners = points.map { Offset(it.x.toFloat(), it.y.toFloat()) },
            pixelsPerMm = pixelsPerMm,
            swatchRgb = samples,
            colorCorrection = correction,
            failureReason = if (correction == null) "标定码已识别；参考色块采样不合格，颜色结果未校正" else null,
        )
    } finally {
        markerCorners.forEach { it.release() }
        ids.release()
        warped.release()
        transform.release()
        gray.release()
        rgba.release()
    }
}.getOrElse { error -> MarkerDetectionResult(failureReason = "标定贴分析失败：${error.message ?: "未知原因"}") }

/** Apply the fitted per-channel sRGB engineering correction and clamp to byte range. */
fun ColorCorrection.apply(color: RgbColor): RgbColor = RgbColor(
    (redScale * color.r + redOffset).toInt().coerceIn(0, 255),
    (greenScale * color.g + greenOffset).toInt().coerceIn(0, 255),
    (blueScale * color.b + blueOffset).toInt().coerceIn(0, 255),
)

private fun sampleSwatch(rectified: Mat, leftMm: Int): RgbColor {
    val pxPerMm = RECTIFY_PX_PER_MM.toInt()
    val marginMm = 1
    val left = (leftMm + marginMm) * pxPerMm
    val top = 5 * pxPerMm
    val width = 6 * pxPerMm
    val height = 18 * pxPerMm
    if (left < 0 || top < 0 || left + width > rectified.cols() || top + height > rectified.rows()) {
        return RgbColor(-1, -1, -1)
    }
    val roi = rectified.submat(top, top + height, left, left + width)
    return try {
        val mean = Core.mean(roi)
        RgbColor(mean.`val`[0].toInt(), mean.`val`[1].toInt(), mean.`val`[2].toInt())
    } finally {
        roi.release()
    }
}

private fun fitNeutralCorrection(samples: List<RgbColor>): ColorCorrection? {
    // 三个灰阶样本必须递增且有足够间隔；退化拟合直接判为不可校正，避免生成放大噪声的系数。
    if (samples.size != 3 || samples.any { it.r !in 0..255 || it.g !in 0..255 || it.b !in 0..255 }) return null
    val targets = intArrayOf(16, 128, 240)
    fun fit(observed: List<Int>): Pair<Double, Double>? {
        if (observed[1] - observed[0] < MIN_SWATCH_SEPARATION || observed[2] - observed[1] < MIN_SWATCH_SEPARATION) return null
        val meanX = observed.average()
        val meanY = targets.average().toDouble()
        val variance = observed.sumOf { (it - meanX) * (it - meanX) }
        if (variance <= 1.0) return null
        val covariance = observed.indices.sumOf { index -> (observed[index] - meanX) * (targets[index] - meanY) }
        val scale = covariance / variance
        if (!scale.isFinite() || scale <= 0.0 || scale > MAX_CHANNEL_SCALE) return null
        val offset = meanY - scale * meanX
        if (!offset.isFinite()) return null
        return scale to offset
    }
    val red = fit(samples.map { it.r }) ?: return null
    val green = fit(samples.map { it.g }) ?: return null
    val blue = fit(samples.map { it.b }) ?: return null
    return ColorCorrection(red.first, red.second, green.first, green.second, blue.first, blue.second)
}

private fun polygonArea(points: List<Point>): Double = abs(points.indices.sumOf { index ->
    val current = points[index]
    val next = points[(index + 1) % points.size]
    current.x * next.y - next.x * current.y
}) / 2.0

/** Solve the four-point projective mapping because OpenCV 5's Java API omits the legacy helper. */
internal fun setPerspectiveTransform(source: List<Point>, destination: List<Point>, output: Mat) {
    // 四组对应点可建立 8 个线性方程，固定矩阵末项为 1；部分 OpenCV Java 版本不暴露原生求解 helper。
    val equations = Array(8) { DoubleArray(9) }
    for (i in 0 until 4) {
        val x = source[i].x; val y = source[i].y
        val u = destination[i].x; val v = destination[i].y
        equations[2 * i] = doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -u * x, -u * y, u)
        equations[2 * i + 1] = doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -v * x, -v * y, v)
    }
    for (column in 0 until 8) {
        val pivot = (column until 8).maxByOrNull { abs(equations[it][column]) }!!
        val row = equations[column]; equations[column] = equations[pivot]; equations[pivot] = row
        val divisor = equations[column][column]
        require(abs(divisor) > 1e-10) { "标定码透视变换无效" }
        for (j in column..8) equations[column][j] /= divisor
        for (other in 0 until 8) if (other != column) {
            val factor = equations[other][column]
            for (j in column..8) equations[other][j] -= factor * equations[column][j]
        }
    }
    val values = DoubleArray(9) { index -> if (index == 8) 1.0 else equations[index][8] }
    output.create(3, 3, CvType.CV_64F)
    output.put(0, 0, *values)
}

private const val RECTIFY_PX_PER_MM = 20.0
private const val TARGET_WIDTH_MM = 54.0
private const val TARGET_HEIGHT_MM = 28.0
private const val MIN_MARKER_SIDE_PX = 32.0
private const val MIN_SWATCH_SEPARATION = 12
private const val MAX_CHANNEL_SCALE = 8.0

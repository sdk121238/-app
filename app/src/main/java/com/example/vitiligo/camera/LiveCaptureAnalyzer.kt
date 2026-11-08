// CameraX 实时分析 ArUco、拍摄几何、曝光和清晰度，并生成快门门控反馈。
package com.example.vitiligo.camera

import android.graphics.Rect
import android.os.SystemClock
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.view.transform.ImageProxyTransformFactory
import androidx.camera.view.transform.OutputTransform
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfDouble
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import org.opencv.objdetect.ArucoDetector
import org.opencv.objdetect.DetectorParameters
import org.opencv.objdetect.Objdetect
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.roundToInt

/** 经 CameraX 坐标变换后，以 PreviewView 像素坐标表示的点。 */
data class LivePoint(val x: Float, val y: Float)

/** 单个已分析相机帧的实时取景提示与质量指标。 */
data class LiveFrameReport(
    val capturedAtElapsedMs: Long,
    val markerId: Int? = null,
    val markerCount: Int = 0,
    val markerCorners: List<LivePoint> = emptyList(),
    val targetCorners: List<LivePoint> = emptyList(),
    val targetSizeRatio: Double? = null,
    val perspectiveRatio: Double? = null,
    val referenceBlocksVisible: Boolean? = null,
    val referenceBlockContrast: Double? = null,
    val meanExposure: Double? = null,
    val clippedPixelRatio: Double? = null,
    val sharpness: Double? = null,
    val stableFrames: Int = 0,
    val guidance: String,
    val canCapture: Boolean = false,
)

/** 用于相对构图和预览图像质量判断的可调工程阈值。 */
data class LiveCaptureThresholds(
    val minimumTargetSizeRatio: Double = 0.10,
    val maximumTargetSizeRatio: Double = 0.52,
    val minimumPerspectiveRatio: Double = 0.70,
    val minimumExposure: Double = 0.18,
    val maximumExposure: Double = 0.88,
    val maximumClippedPixelRatio: Double = 0.12,
    val minimumSharpness: Double = 2.5,
    val minimumStableFrames: Int = 5,
    val maximumCornerMotionRatio: Double = 0.012,
    val centerMarginRatio: Double = 0.10,
    val minimumAnalysisIntervalMs: Long = 180,
)

/**
 * CameraX 实时帧门控分析器，在专用单线程执行 ArUco 检测、几何/色块/场景质量评估。
 * 输入仅读取 Y 平面，按行步长、像素步长与 cropRect 还原有效灰度图；所有 OpenCV Mat 在 finally 释放，
 * ImageProxy 也在最外层 finally 归还，避免相机帧缓冲被占满。报告仅为采集工程提示，不是临床判读。
 */
// 显式接受 CameraX 的实验坐标变换 API；算法与原有预览坐标转换行为保持一致。
@androidx.annotation.OptIn(markerClass = [androidx.camera.view.TransformExperimental::class])
class LiveCaptureAnalyzer(
    private val thresholds: LiveCaptureThresholds = LiveCaptureThresholds(),
    private val onReport: (LiveFrameReport, OutputTransform?) -> Unit,
) : ImageAnalysis.Analyzer {
    private val dictionary = Objdetect.getPredefinedDictionary(Objdetect.DICT_4X4_50)
    private val detector = ArucoDetector(dictionary, DetectorParameters())
    private val transformFactory = ImageProxyTransformFactory().apply {
        setUsingCropRect(true)
        setUsingRotationDegrees(true)
    }
    private var lastAnalysisAt = 0L
    private var previousCorners: List<Point>? = null
    private var previousSceneSignature: DoubleArray? = null
    private var stableFrames = 0

    /** 节流处理相机帧并交付报告，异常时重置稳定状态且始终归还帧缓冲。 */
    override fun analyze(image: ImageProxy) {
        try {
            // 限制分析频率以降低低端设备负载；超过间隔过久则清空稳定计数，不能把中断前的稳定状态沿用。
            val now = SystemClock.elapsedRealtime()
            if (now - lastAnalysisAt < thresholds.minimumAnalysisIntervalMs) return
            if (lastAnalysisAt != 0L && now - lastAnalysisAt > MAX_STABILITY_GAP_MS) {
                previousCorners = null
                previousSceneSignature = null
                stableFrames = 0
            }
            lastAnalysisAt = now
            val report = analyzeFrame(image, now).copy(capturedAtElapsedMs = SystemClock.elapsedRealtime())
            val sourceTransform = if (report.markerCorners.isNotEmpty()) transformFactory.getOutputTransform(image) else null
            onReport(report, sourceTransform)
        } catch (error: Exception) {
            previousCorners = null
            previousSceneSignature = null
            stableFrames = 0
            onReport(
                LiveFrameReport(
                    capturedAtElapsedMs = SystemClock.elapsedRealtime(),
                    guidance = "实时图像分析异常，请重新对准标定贴",
                ),
                null,
            )
        } finally {
            image.close()
        }
    }

    /** 检查标记、贴片完整性和场景质量，连续稳定通过后允许拍摄。 */
    private fun analyzeFrame(image: ImageProxy, now: Long): LiveFrameReport {
        val crop = image.cropRect
        val gray = copyLumaCrop(image, crop)
        val ids = Mat()
        val corners = mutableListOf<Mat>()
        val laplacian = Mat()
        try {
            Imgproc.Laplacian(gray, laplacian, CvType.CV_16S, 3)

            detector.detectMarkers(gray, corners, ids)
            val markerCount = ids.total().toInt()
            if (markerCount == 0) return analyzeWithoutMarker(gray, laplacian, now)
            if (markerCount != 1) return resetReport(now, "画面中有多个标记，请只保留一张标定贴")

            val id = IntArray(1)
            ids.get(0, 0, id)
            if (id[0] != MARKER_ID || corners.size != 1) {
                return resetReport(now, "标定码编号不匹配，请使用 V1 ID 0 标定贴", id[0], markerCount)
            }

            val raw = FloatArray(8)
            corners.single().get(0, 0, raw)
            val markerPoints = (0 until 4).map { i -> Point(raw[i * 2].toDouble(), raw[i * 2 + 1].toDouble()) }
            // ArUco 角点对应已知标定贴局部坐标，用单应变换推算贴片外框，检查整张贴是否完整入镜。
            val targetPoints = projectTargetCorners(markerPoints)
            val sceneMetrics = measureScene(gray, laplacian, targetPoints)
            val minSide = (0 until 4).minOf { i -> distance(markerPoints[i], markerPoints[(i + 1) % 4]) }
            val markerArea = polygonArea(markerPoints)
            val sizeRatio = sqrt(markerArea.coerceAtLeast(0.0)) / min(gray.rows(), gray.cols()).toDouble()
            val perspectiveRatio = opposingEdgeRatio(markerPoints)
            val centerX = targetPoints.map { it.x }.average()
            val centerY = targetPoints.map { it.y }.average()
            val targetInFrame = targetPoints.all { it.x >= 0 && it.y >= 0 && it.x < gray.cols() && it.y < gray.rows() }
            val swatchReadiness = inspectReferenceBlocks(gray, markerPoints)
            val centered = centerX / gray.cols() in thresholds.centerMarginRatio..(1 - thresholds.centerMarginRatio) &&
                centerY / gray.rows() in thresholds.centerMarginRatio..(1 - thresholds.centerMarginRatio)

            // 各门槛按顺序返回第一条可操作提示；任一失败都会清零稳定帧，快门需重新连续通过。
            val invalidGeometry = when {
                minSide < MIN_MARKER_SIDE_PX -> "标定贴像素尺寸太小，请靠近一些"
                sizeRatio < thresholds.minimumTargetSizeRatio -> "标定贴太小，请靠近一些"
                sizeRatio > thresholds.maximumTargetSizeRatio -> "标定贴太大，请稍微后退"
                !targetInFrame -> "标定贴或参考色块超出画面，请完整放入取景框"
                !centered -> "请将病灶旁的标定贴移到取景框中央"
                perspectiveRatio < thresholds.minimumPerspectiveRatio -> "角度倾斜较大，请让镜头正对皮肤平面"
                sceneMetrics.exposure < thresholds.minimumExposure -> "病灶区域偏暗，请增加环境光或调整曝光"
                sceneMetrics.exposure > thresholds.maximumExposure || sceneMetrics.clippedRatio > thresholds.maximumClippedPixelRatio -> "病灶区域过亮或高光溢出，请避开反光并调整曝光"
                sceneMetrics.sharpness < thresholds.minimumSharpness -> "病灶区域不够清晰，请稳定手机并等待对焦"
                !swatchReadiness.visible -> "参考色块对比不足或被遮挡，请检查贴片并避开阴影/反光"
                else -> null
            }
            if (invalidGeometry != null) {
                previousCorners = null
                stableFrames = 0
                return report(now, id[0], markerCount, markerPoints, targetPoints, sizeRatio, perspectiveRatio, swatchReadiness, sceneMetrics.exposure, sceneMetrics.clippedRatio, sceneMetrics.sharpness, invalidGeometry, false)
            }

            // 连续帧角点位移小于画幅比例阈值才累积稳定计数，轻微移动会从 1 帧重新计数。
            stableFrames = if (isStable(markerPoints, gray.cols(), gray.rows())) stableFrames + 1 else 1
            previousCorners = markerPoints
            val isStable = stableFrames >= thresholds.minimumStableFrames
            val guidance = if (isStable) "采集条件合格，请保持姿势并拍照" else "保持手机稳定，正在确认取景（$stableFrames/${thresholds.minimumStableFrames}）"
            return report(now, id[0], markerCount, markerPoints, targetPoints, sizeRatio, perspectiveRatio, swatchReadiness, sceneMetrics.exposure, sceneMetrics.clippedRatio, sceneMetrics.sharpness, guidance, isStable)
        } finally {
            corners.forEach { it.release() }
            ids.release()
            laplacian.release()
            gray.release()
        }
    }

    /** 无贴模式不计算距离/角度/尺度，只用整幅预览的曝光、亮部裁切、清晰度和画面变化作拍摄提示。 */
    private fun analyzeWithoutMarker(gray: Mat, laplacian: Mat, now: Long): LiveFrameReport {
        val scene = measureScene(gray, laplacian, emptyList())
        val signature = sceneSignature(gray)
        val previous = previousSceneSignature
        val motion = previous?.let { prior -> signature.indices.map { kotlin.math.abs(signature[it] - prior[it]) }.average() }
        val stable = motion != null && motion <= MAX_SCENE_MOTION
        stableFrames = if (stable) stableFrames + 1 else 1
        previousSceneSignature = signature
        previousCorners = null

        val issue = when {
            scene.exposure < thresholds.minimumExposure -> "画面偏暗，请增加环境光"
            scene.exposure > thresholds.maximumExposure || scene.clippedRatio > thresholds.maximumClippedPixelRatio -> "画面过亮或高光溢出，请避开反光"
            scene.sharpness < thresholds.minimumSharpness -> "画面不够清晰，请等待对焦并擦净镜头"
            !stable -> "未使用标定贴：请保持手机稳定，正在确认画面"
            stableFrames < thresholds.minimumStableFrames -> "未使用标定贴：保持手机稳定（$stableFrames/${thresholds.minimumStableFrames}）"
            else -> null
        }
        val canCapture = issue == null
        return LiveFrameReport(
            capturedAtElapsedMs = now,
            meanExposure = scene.exposure,
            clippedPixelRatio = scene.clippedRatio,
            sharpness = scene.sharpness,
            stableFrames = stableFrames,
            guidance = issue ?: "未使用标定贴：画面条件合格，可以拍照（面积需手动标定）",
            canCapture = canCapture,
        )
    }

    /** 对画面缩成 8×8 灰度签名，比较相邻帧亮度变化以估算手机是否已基本静止。 */
    private fun sceneSignature(gray: Mat): DoubleArray {
        val thumbnail = Mat()
        try {
            Imgproc.resize(gray, thumbnail, Size(SIGNATURE_SIZE.toDouble(), SIGNATURE_SIZE.toDouble()))
            val bytes = ByteArray(SIGNATURE_SIZE * SIGNATURE_SIZE)
            thumbnail.get(0, 0, bytes)
            return DoubleArray(bytes.size) { index -> bytes[index].toUByte().toDouble() / 255.0 }
        } finally {
            thumbnail.release()
        }
    }

    /** 按行步长和像素步长复制有效亮度区域，避免裁切或填充导致错位。 */
    private fun copyLumaCrop(image: ImageProxy, crop: Rect): Mat {
        // YUV_420_888 的 Y plane 可能有行填充或 pixelStride，不能假定数据按 width 连续排列。
        val plane = image.planes.first()
        val buffer = plane.buffer.duplicate()
        val base = buffer.position()
        val width = crop.width()
        val height = crop.height()
        val bytes = ByteArray(width * height)
        var outputIndex = 0
        for (y in crop.top until crop.bottom) {
            val row = base + y * plane.rowStride + crop.left * plane.pixelStride
            for (x in 0 until width) bytes[outputIndex++] = buffer.get(row + x * plane.pixelStride)
        }
        return Mat(height, width, CvType.CV_8UC1).also { it.put(0, 0, bytes) }
    }

    /** 根据标记四角投影整张贴片外框，用于完整入镜检查。 */
    private fun projectTargetCorners(marker: List<Point>): List<Point> {
        val markerPlane = listOf(Point(2.0, 4.0), Point(22.0, 4.0), Point(22.0, 24.0), Point(2.0, 24.0))
        val targetPlane = listOf(Point(0.0, 0.0), Point(TARGET_WIDTH_MM, 0.0), Point(TARGET_WIDTH_MM, TARGET_HEIGHT_MM), Point(0.0, TARGET_HEIGHT_MM))
        val transform = Mat()
        val source = MatOfPoint2f(*targetPlane.toTypedArray())
        val mapped = MatOfPoint2f()
        try {
            setPerspectiveTransform(markerPlane, marker, transform)
            Core.perspectiveTransform(source, mapped, transform)
            return mapped.toArray().toList()
        } finally {
            mapped.release()
            source.release()
            transform.release()
        }
    }

    /** 透视展开参考色块，检查灰阶对比及均匀性以发现遮挡和反光。 */
    private fun inspectReferenceBlocks(gray: Mat, marker: List<Point>): SwatchReadiness {
        // 先把贴片透视校正为固定像素/mm 网格，再在三个灰阶色块内缩采样以避开边缘混色。
        val markerPlane = listOf(Point(2.0, 4.0), Point(22.0, 4.0), Point(22.0, 24.0), Point(2.0, 24.0))
        val imageFromTarget = Mat()
        val targetFromImage = Mat()
        val imageToRectifiedPixels = Mat(3, 3, CvType.CV_64F)
        val rectified = Mat()
        try {
            setPerspectiveTransform(markerPlane, marker, imageFromTarget)
            if (Core.invert(imageFromTarget, targetFromImage) == 0.0) return SwatchReadiness(false, null)
            // 逆单应矩阵输出毫米坐标；缩放横纵坐标所在行，使变换结果落入像素网格。
            for (row in 0..2) for (col in 0..2) {
                val scale = if (row < 2) PIXELS_PER_MM.toDouble() else 1.0
                imageToRectifiedPixels.put(row, col, targetFromImage.get(row, col)[0] * scale)
            }
            Imgproc.warpPerspective(gray, rectified, imageToRectifiedPixels, Size(RECTIFIED_WIDTH_PX.toDouble(), RECTIFIED_HEIGHT_PX.toDouble()))
            val means = mutableListOf<Double>()
            var maxStdDev = 0.0
            for (leftMm in SWATCH_LEFT_MM) {
                val roi = rectified.submat(
                    SWATCH_TOP_MM * PIXELS_PER_MM,
                    SWATCH_BOTTOM_MM * PIXELS_PER_MM,
                    (leftMm + SWATCH_INSET_MM) * PIXELS_PER_MM,
                    (leftMm + SWATCH_WIDTH_MM - SWATCH_INSET_MM) * PIXELS_PER_MM,
                )
                val mean = MatOfDouble()
                val stdDev = MatOfDouble()
                try {
                    Core.meanStdDev(roi, mean, stdDev)
                    means += mean.toArray()[0]
                    maxStdDev = max(maxStdDev, stdDev.toArray()[0])
                } finally {
                    stdDev.release()
                    mean.release()
                    roi.release()
                }
            }
            val contrast = min(means[1] - means[0], means[2] - means[1])
            return SwatchReadiness(contrast >= MIN_SWATCH_CONTRAST && maxStdDev <= MAX_SWATCH_STD_DEV, contrast)
        } finally {
            rectified.release()
            imageToRectifiedPixels.release()
            targetFromImage.release()
            imageFromTarget.release()
        }
    }

    /** 比较相邻帧对应角点的归一化位移，判断取景是否稳定。 */
    private fun isStable(current: List<Point>, width: Int, height: Int): Boolean {
        val previous = previousCorners ?: return false
        if (previous.size != current.size) return false
        val scale = min(width, height).toDouble()
        val maxMotion = current.indices.maxOf { i -> distance(current[i], previous[i]) / scale }
        return maxMotion <= thresholds.maximumCornerMotionRatio
    }

    /** 取两组对边比例中的较小值，估算贴片透视倾斜程度。 */
    private fun opposingEdgeRatio(points: List<Point>): Double {
        val topBottom = ratio(distance(points[0], points[1]), distance(points[2], points[3]))
        val leftRight = ratio(distance(points[1], points[2]), distance(points[3], points[0]))
        return min(topBottom, leftRight)
    }

    /** 清空稳定历史并返回当前失败提示，避免沿用旧的通过状态。 */
    private fun resetReport(now: Long, message: String, id: Int? = null, count: Int = 0): LiveFrameReport {
        previousCorners = null
        previousSceneSignature = null
        stableFrames = 0
        return LiveFrameReport(now, id, count, guidance = message)
    }

    /** 排除标定贴后统计皮肤区域曝光、亮部裁切比例和清晰度。 */
    private fun measureScene(gray: Mat, laplacian: Mat, target: List<Point>): SceneMetrics {
        // 屏蔽整张标定贴区域，避免黑白打印图案扭曲病灶区域曝光、反光与清晰度统计。
        val skinMask = Mat(gray.rows(), gray.cols(), CvType.CV_8UC1, Scalar(255.0))
        val targetPolygon = MatOfPoint(*target.map { Point(it.x.roundToInt().toDouble(), it.y.roundToInt().toDouble()) }.toTypedArray())
        val highlightMask = Mat()
        val absoluteLaplacian = Mat()
        try {
            if (target.size >= 3) Imgproc.fillConvexPoly(skinMask, targetPolygon, Scalar(0.0))
            val skinPixelCount = Core.countNonZero(skinMask).coerceAtLeast(1)
            val exposure = Core.mean(gray, skinMask).`val`[0] / 255.0
            Core.inRange(gray, Scalar(BRIGHT_CLIP_MIN), Scalar(255.0), highlightMask)
            Core.bitwise_and(highlightMask, skinMask, highlightMask)
            val clippedRatio = Core.countNonZero(highlightMask).toDouble() / skinPixelCount
            Core.convertScaleAbs(laplacian, absoluteLaplacian)
            val sharpness = Core.mean(absoluteLaplacian, skinMask).`val`[0]
            return SceneMetrics(exposure, clippedRatio, sharpness)
        } finally {
            absoluteLaplacian.release()
            highlightMask.release()
            targetPolygon.release()
            skinMask.release()
        }
    }

    /** 将几何、色块及场景指标组装为带当前稳定计数的预览报告。 */
    private fun report(
        now: Long,
        id: Int,
        count: Int,
        marker: List<Point>,
        target: List<Point>,
        sizeRatio: Double,
        perspective: Double,
        swatches: SwatchReadiness,
        exposure: Double,
        clipped: Double,
        sharpness: Double,
        guidance: String,
        canCapture: Boolean,
    ) = LiveFrameReport(
        capturedAtElapsedMs = now,
        markerId = id,
        markerCount = count,
        markerCorners = marker.map { LivePoint(it.x.toFloat(), it.y.toFloat()) },
        targetCorners = target.map { LivePoint(it.x.toFloat(), it.y.toFloat()) },
        targetSizeRatio = sizeRatio,
        perspectiveRatio = perspective,
        referenceBlocksVisible = swatches.visible,
        referenceBlockContrast = swatches.contrast,
        meanExposure = exposure,
        clippedPixelRatio = clipped,
        sharpness = sharpness,
        stableFrames = stableFrames,
        guidance = guidance,
        canCapture = canCapture,
    )

    /** 计算角点间欧氏距离，供边长和帧间位移评估。 */
    private fun distance(a: Point, b: Point) = hypot(a.x - b.x, a.y - b.y)
    /** 计算短边与长边之比，并限制分母以避免除零。 */
    private fun ratio(a: Double, b: Double) = min(a, b) / max(a, b).coerceAtLeast(1e-6)

    /** 计算标记四边形面积，供画面占比估计使用。 */
    private fun polygonArea(points: List<Point>): Double = abs(points.indices.sumOf { i ->
        val a = points[i]
        val b = points[(i + 1) % points.size]
        a.x * b.y - b.x * a.y
    }) / 2.0

    private data class SwatchReadiness(val visible: Boolean, val contrast: Double?)
    private data class SceneMetrics(val exposure: Double, val clippedRatio: Double, val sharpness: Double)

    companion object {
        private const val MARKER_ID = 0
        private const val TARGET_WIDTH_MM = 54.0
        private const val TARGET_HEIGHT_MM = 28.0
        private const val MIN_MARKER_SIDE_PX = 32.0
        private const val BRIGHT_CLIP_MIN = 247.0
        private const val PIXELS_PER_MM = 5
        private const val RECTIFIED_WIDTH_PX = 54 * PIXELS_PER_MM
        private const val RECTIFIED_HEIGHT_PX = 28 * PIXELS_PER_MM
        private const val SWATCH_INSET_MM = 1
        private const val SWATCH_WIDTH_MM = 8
        private const val SWATCH_TOP_MM = 5
        private const val SWATCH_BOTTOM_MM = 23
        private const val MIN_SWATCH_CONTRAST = 10.0
        private const val MAX_SWATCH_STD_DEV = 40.0
        private const val MAX_STABILITY_GAP_MS = 650L
        private const val SIGNATURE_SIZE = 8
        private const val MAX_SCENE_MOTION = 0.025
        private val SWATCH_LEFT_MM = intArrayOf(24, 34, 44)
    }
}

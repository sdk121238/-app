package com.example.vitiligo.algorithms

import android.graphics.Bitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.MatOfDMatch
import org.opencv.core.MatOfKeyPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.features.BFMatcher
import org.opencv.features.ORB
import org.opencv.geometry.Geometry
import org.opencv.imgproc.Imgproc
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

interface ImageRegistrationAlgorithm {
    val version: String
    /** 约定将待配准照片映射到参考照片，并返回变换及失败原因。 */
    suspend fun align(reference: Bitmap, moving: Bitmap): RegistrationResult
}

data class RegistrationResult(
    val aligned: Bitmap? = null,
    val message: String,
    val inliers: Int = 0,
    val matches: Int = 0,
    val transform: List<Double> = emptyList(),
) {
    val success /** 已生成对齐图时视为配准成功。 */ get() = aligned != null
}

/**
 * 较早照片映射到较新照片；仅用于平面视觉辅助，不能用于临床测量。
 * aligned 为最长边不超过 1000 的参考画布，画布外透明。
 * transform 为行优先 3×3 单应矩阵，坐标从调用方 moving 原始像素映射到 reference 原始像素。
 * 输入由调用方持有，输出 Bitmap 由调用方持有；本类不会回收输入。
 */
class OpenCvImageRegistration : ImageRegistrationAlgorithm {
    override val version = "orb-ransac-homography-v1"

    /** 用 ORB 匹配和 RANSAC 估计单应变换，通过覆盖与误差检查后生成对齐图。 */
    override suspend fun align(reference: Bitmap, moving: Bitmap): RegistrationResult {
        var output: Bitmap? = null
        try {
            return withContext(Dispatchers.Default) {
                val mats = mutableListOf<Mat>()
                /** 登记临时原生矩阵，便于结束时统一释放。 */
                fun <T : Mat> own(mat: T): T = mat.also { mats.add(it) }
                val samples = mutableListOf<Bitmap>()
                val neighbours = mutableListOf<MatOfDMatch>()
                var orb: ORB? = null
                var matcher: BFMatcher? = null
                var matches = 0
                var inliers = 0
                /** 携带当前匹配和内点数量返回可解释的失败结果。 */
                fun reject(reason: String) = RegistrationResult(message = reason, inliers = inliers, matches = matches)
                try {
                    coroutineContext.ensureActive()
                    if (reference.isRecycled || moving.isRecycled) return@withContext reject("照片已释放，请重新加载。")
                    /** 限制工作图尺寸并统一像素格式，登记新建位图供清理。 */
                    fun sample(input: Bitmap): Bitmap {
                        val scale = minOf(1.0, 1000.0 / maxOf(input.width, input.height))
                        val resized = Bitmap.createScaledBitmap(input,
                            (input.width * scale).roundToInt().coerceAtLeast(1),
                            (input.height * scale).roundToInt().coerceAtLeast(1), true)
                        if (resized !== input) samples.add(resized)
                        if (resized.config == Bitmap.Config.ARGB_8888) return resized
                        return checkNotNull(resized.copy(Bitmap.Config.ARGB_8888, false)).also { samples.add(it) }
                    }
                    val ref = sample(reference)
                    val src = sample(moving)
                    if (minOf(ref.width, ref.height, src.width, src.height) < 64) {
                        return@withContext reject("照片尺寸过小，无法可靠配准。")
                    }
                    val refRgba = own(Mat()); val srcRgba = own(Mat())
                    val refGray = own(Mat()); val srcGray = own(Mat())
                    Utils.bitmapToMat(ref, refRgba); Utils.bitmapToMat(src, srcRgba)
                    Imgproc.cvtColor(refRgba, refGray, Imgproc.COLOR_RGBA2GRAY)
                    Imgproc.cvtColor(srcRgba, srcGray, Imgproc.COLOR_RGBA2GRAY)
                    val refKeys = own(MatOfKeyPoint()); val srcKeys = own(MatOfKeyPoint())
                    val refDesc = own(Mat()); val srcDesc = own(Mat()); val emptyMask = own(Mat())
                    val detector = ORB.create(2500).also { orb = it }
                    detector.detectAndCompute(refGray, emptyMask, refKeys, refDesc)
                    coroutineContext.ensureActive()
                    detector.detectAndCompute(srcGray, emptyMask, srcKeys, srcDesc)
                    coroutineContext.ensureActive()
                    if (refDesc.rows() < 12 || srcDesc.rows() < 12) {
                        return@withContext reject("可用纹理特征不足；请使用清晰且含周围皮肤纹理的照片。")
                    }
                    val bf = BFMatcher.create(Core.NORM_HAMMING, false).also { matcher = it }
                    bf.knnMatch(srcDesc, refDesc, neighbours, 2)
                    coroutineContext.ensureActive()
                    // 比率检验排除歧义匹配，并保证参考点不被多个源点重复计数。
                    val good = neighbours.mapNotNull { row ->
                        val pair = row.toArray()
                        pair.firstOrNull()?.takeIf { pair.size >= 2 && it.distance < 0.75f * pair[1].distance }
                    }.sortedBy { it.distance }.distinctBy { it.trainIdx }
                    matches = good.size
                    if (matches < 12) return@withContext reject("比率检验后仅有 $matches 对匹配，需要至少 12 对。")
                    val sourceKeys = srcKeys.toArray(); val referenceKeys = refKeys.toArray()
                    val source = good.map { sourceKeys[it.queryIdx].pt }
                    val target = good.map { referenceKeys[it.trainIdx].pt }
                    val from = own(MatOfPoint2f()).apply { fromList(source) }
                    val to = own(MatOfPoint2f()).apply { fromList(target) }
                    val mask = own(Mat())
                    val homography = own(Geometry.findHomography(from, to, Geometry.RANSAC, 3.0, mask, 2000, 0.995))
                    coroutineContext.ensureActive()
                    if (homography.empty() || mask.empty()) return@withContext reject("无法估计稳定的平面变换。")
                    val accepted = good.indices.filter { mask.get(it, 0)?.firstOrNull() == 1.0 }
                    inliers = accepted.size
                    if (inliers < 12 || inliers.toDouble() / matches < 0.4) {
                        return@withContext reject("RANSAC 内点不足或比例过低：$inliers / $matches（至少 12 个且占 40%）。")
                    }
                    // 使用凸包面积与三乘三网格，拒绝集中在标记、直线或局部斑点的内点。
                    if (!hasCoverage(accepted.map { source[it] }, src.width, src.height) ||
                        !hasCoverage(accepted.map { target[it] }, ref.width, ref.height)) {
                        return@withContext reject("内点空间覆盖不足，无法代表整幅照片的配准。")
                    }
                    val h = DoubleArray(9)
                    homography.get(0, 0, h)
                    if (h.any { !it.isFinite() } || abs(h[8]) < 1e-10) return@withContext reject("变换矩阵无效。")
                    for (i in h.indices) h[i] /= h[8]
                    val errors = accepted.map { index ->
                        val p = project(h, source[index]) ?: return@withContext reject("重投影出现无效坐标。")
                        hypot(p.x - target[index].x, p.y - target[index].y)
                    }
                    val rmse = kotlin.math.sqrt(errors.sumOf { it * it } / errors.size)
                    if (!rmse.isFinite() || rmse > 2.5 || errors.maxOrNull()!! > 5.0) {
                        return@withContext reject("内点重投影误差过大，拒绝不稳定结果。")
                    }
                    if (!saneFootprint(h, src.width, src.height, ref.width, ref.height)) {
                        return@withContext reject("变换后面积、透视或重叠范围异常，请选择角度更接近的照片。")
                    }
                    coroutineContext.ensureActive()
                    val warped = own(Mat())
                    Imgproc.warpPerspective(srcRgba, warped, homography, Size(ref.width.toDouble(), ref.height.toDouble()),
                        Imgproc.INTER_LINEAR, Core.BORDER_CONSTANT, Scalar(0.0, 0.0, 0.0, 0.0))
                    val bitmap = Bitmap.createBitmap(ref.width, ref.height, Bitmap.Config.ARGB_8888)
                    output = bitmap
                    Utils.matToBitmap(warped, bitmap)
                    coroutineContext.ensureActive()
                    // 将工作分辨率的矩阵换算回调用方输入坐标，包含整数尺寸取整带来的横纵比例差异。
                    val sx = src.width.toDouble() / moving.width; val sy = src.height.toDouble() / moving.height
                    val rx = ref.width.toDouble() / reference.width; val ry = ref.height.toDouble() / reference.height
                    val original = listOf(h[0]*sx/rx, h[1]*sy/rx, h[2]/rx,
                        h[3]*sx/ry, h[4]*sy/ry, h[5]/ry, h[6]*sx, h[7]*sy, h[8])
                    RegistrationResult(bitmap, "平面配准通过检查；内点重投影 RMSE %.2f px（缩略图）".format(rmse),
                        inliers, matches, original)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    output?.recycle(); output = null
                    reject("配准失败：${failure.localizedMessage ?: failure.javaClass.simpleName}")
                } catch (_: LinkageError) {
                    output?.recycle(); output = null
                    reject("OpenCV 原生库不可用，请检查安装包并重启应用。")
                } finally {
                    // 原生调用无法中途打断，在各阶段检查取消；所有分配的 Mat 包括 KNN 行均在此释放。
                    neighbours.forEach { it.release() }
                    mats.asReversed().forEach { it.release() }
                    matcher?.clear(); orb?.clear()
                    samples.forEach { it.recycle() }
                }
            }
        } catch (failure: Throwable) {
            // 包括返回调度期间的取消：尚未交付给 UI 的 Bitmap 必须释放。
            output?.recycle()
            throw failure
        }
    }

    /** 应用单应变换投影点，遇到无穷远或非有限坐标时拒绝结果。 */
    private fun project(h: DoubleArray, p: Point): Point? {
        val w = h[6] * p.x + h[7] * p.y + h[8]
        if (!w.isFinite() || abs(w) < 1e-8) return null
        val x = (h[0] * p.x + h[1] * p.y + h[2]) / w
        val y = (h[3] * p.x + h[4] * p.y + h[5]) / w
        return if (x.isFinite() && y.isFinite()) Point(x, y) else null
    }

    /** 计算有向叉积，判断凸包拐向和投影角点顺序。 */
    private fun cross(a: Point, b: Point, c: Point) = (b.x-a.x)*(c.y-a.y) - (b.y-a.y)*(c.x-a.x)
    /** 用鞋带公式计算多边形面积，供覆盖率和重叠检查使用。 */
    private fun area(points: List<Point>): Double = abs(points.indices.sumOf { i ->
        val a = points[i]; val b = points[(i+1) % points.size]
        a.x*b.y - b.x*a.y
    }) / 2.0

    /** 结合网格占用和凸包面积，排除仅集中在局部的特征内点。 */
    private fun hasCoverage(points: List<Point>, width: Int, height: Int): Boolean {
        val sorted = points.distinctBy { it.x to it.y }.sortedWith(compareBy<Point> { it.x }.thenBy { it.y })
        if (sorted.size < 3) return false
        /** 按排序方向构造半个凸包，移除不能形成凸边界的中间点。 */
        fun half(input: List<Point>): List<Point> {
            val hull = mutableListOf<Point>()
            for (p in input) {
                while (hull.size >= 2 && cross(hull[hull.lastIndex-1], hull.last(), p) <= 0) hull.removeAt(hull.lastIndex)
                hull.add(p)
            }
            return hull.dropLast(1)
        }
        val cells = points.map { (it.x * 3 / width).toInt().coerceIn(0, 2) to
            (it.y * 3 / height).toInt().coerceIn(0, 2) }.distinct().size
        return cells >= 4 && area(half(sorted) + half(sorted.reversed())) / (width.toDouble()*height) >= 0.08
    }

    /** 检查投影边界的透视、面积和实际重叠，拒绝失真的配准。 */
    private fun saneFootprint(h: DoubleArray, sw: Int, sh: Int, rw: Int, rh: Int): Boolean {
        val corners = listOf(Point(0.0, 0.0), Point(sw.toDouble(), 0.0), Point(sw.toDouble(), sh.toDouble()), Point(0.0, sh.toDouble()))
        val denominators = corners.map { h[6]*it.x + h[7]*it.y + h[8] }
        // 分母跨零意味着无穷远线穿过照片；极端透视也不能可信地叠加。
        if (denominators.any { !it.isFinite() || it <= 1e-6 } || denominators.maxOrNull()!! / denominators.minOrNull()!! > 4.0) return false
        val footprint = corners.map { project(h, it) ?: return false }
        if (footprint.indices.any { cross(footprint[it], footprint[(it+1)%4], footprint[(it+2)%4]) <= 0 }) return false
        val ratio = area(footprint) / (rw.toDouble()*rh)
        if (ratio !in 0.25..4.0 || footprint.any { it.x !in -2.0*rw..3.0*rw || it.y !in -2.0*rh..3.0*rh }) return false
        // 多边形裁切计算真实重叠面积，避免只用包围盒误判。
        var clipped = footprint
        for (edge in 0..3) {
            /** 计算点到当前裁切边的有符号距离，区分内外并定位交点。 */
            fun distance(p: Point): Double = when (edge) { 0 -> p.x; 1 -> rw-p.x; 2 -> p.y; else -> rh-p.y }
            val next = mutableListOf<Point>()
            for (i in clipped.indices) {
                val a = clipped[i]; val b = clipped[(i+1)%clipped.size]
                val da = distance(a); val db = distance(b)
                if (da >= 0) next.add(a)
                if ((da >= 0) != (db >= 0)) {
                    val t = da / (da-db)
                    next.add(Point(a.x+t*(b.x-a.x), a.y+t*(b.y-a.y)))
                }
            }
            clipped = next
        }
        return clipped.size >= 3 && area(clipped) / (rw.toDouble()*rh) >= 0.25
    }
}

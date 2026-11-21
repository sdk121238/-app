/** V1 本地可解释算法集合：实现领域接口并返回明确失败信息，后续可替换为经验证的专业算法。 */
package com.example.vitiligo.domain.analysis

import com.example.vitiligo.domain.model.*
import com.example.vitiligo.domain.repository.*
import kotlin.math.sqrt

class BasicCalibrationAnalyzer : CalibrationAnalyzer {
    /** 像素长度除以真实毫米长度，得到 px/mm；非法输入通过 Result.failure 返回。 */
    override fun analyze(markerId: String?, markerWidthMm: Double, markerWidthPx: Double): Result<CalibrationInfo> {
        if (markerId.isNullOrBlank()) return Result.failure(IllegalArgumentException("标定贴视觉码不可识别"))
        if (markerWidthMm <= 0 || markerWidthPx <= 0) return Result.failure(IllegalArgumentException("标定贴尺寸无效"))
        return Result.success(CalibrationInfo(markerId, markerWidthMm, markerWidthPx / markerWidthMm, qualityScore = 1.0))
    }
}

class BasicLesionAnalyzer : LesionAnalyzer {
    /** 将像素面积按比例平方换算为 mm²，并用 CIE Lab 欧氏距离给出基础 ΔE。 */
    override fun analyze(pixelCount: Int, averageColor: LabColor, referenceColor: LabColor, calibration: CalibrationInfo): AnalysisResult {
        if (pixelCount <= 0 || calibration.pixelsPerMm <= 0) {
            return AnalysisResult(isValid = false, failureReason = "病灶区域或标定尺度无效")
        }
        val area = pixelCount / (calibration.pixelsPerMm * calibration.pixelsPerMm)
        return AnalysisResult(areaMm2 = area, lesionColor = averageColor, colorDifference = deltaE(averageColor, referenceColor))
    }

    /** 计算两个 Lab 颜色的欧氏距离，作为基础色差值。 */
    private fun deltaE(first: LabColor, second: LabColor): Double = sqrt(
        (first.l - second.l) * (first.l - second.l) +
            (first.a - second.a) * (first.a - second.a) +
            (first.b - second.b) * (first.b - second.b),
    )
}

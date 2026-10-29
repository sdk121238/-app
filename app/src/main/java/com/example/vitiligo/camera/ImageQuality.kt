/** 单张已保存照片的轻量质量估计；分辨率先限采样，报告用于提示用户而非诊断或临床验收。 */
package com.example.vitiligo.camera

import android.graphics.Bitmap
import kotlin.math.abs

data class ImageQualityReport(
    val meanExposure: Double,
    val edgeEnergy: Double,
    val score: Double,
    val warnings: List<String>,
)

/** 对缩采样灰度图估计曝光均值和 Laplacian 边缘能量，避免全分辨率扫描。 */
fun inspectImageQuality(bitmap: Bitmap): ImageQualityReport {
    // 将计算网格限制在最多约 512×512，避免对高分辨率原图逐像素扫描造成明显卡顿。
    val sampleWidth = minOf(bitmap.width, 512).coerceAtLeast(3)
    val sampleHeight = minOf(bitmap.height, 512).coerceAtLeast(3)
    val stepX = (bitmap.width / sampleWidth).coerceAtLeast(1)
    val stepY = (bitmap.height / sampleHeight).coerceAtLeast(1)
    val gray = Array(sampleHeight) { y ->
        DoubleArray(sampleWidth) { x ->
            val pixel = bitmap.getPixel((x * stepX).coerceAtMost(bitmap.width - 1), (y * stepY).coerceAtMost(bitmap.height - 1))
            (0.2126 * android.graphics.Color.red(pixel) + 0.7152 * android.graphics.Color.green(pixel) + 0.0722 * android.graphics.Color.blue(pixel)) / 255.0
        }
    }
    val exposure = gray.sumOf { it.sum() } / (sampleWidth * sampleHeight)
    var edgeTotal = 0.0
    var count = 0
    for (y in 1 until sampleHeight - 1) for (x in 1 until sampleWidth - 1) {
        val laplacian = 4 * gray[y][x] - gray[y - 1][x] - gray[y + 1][x] - gray[y][x - 1] - gray[y][x + 1]
        edgeTotal += abs(laplacian)
        count++
    }
    val edgeEnergy = if (count == 0) 0.0 else edgeTotal / count * 255.0
    // 采用固定工程阈值产生可读提示；这些值尚未按手机型号或受控光源做临床验证。
    val warnings = buildList {
        if (exposure < 0.18) add("画面偏暗，可增加环境光后重拍")
        if (exposure > 0.88) add("画面偏亮或过曝，可避开强反光后重拍")
        if (edgeEnergy < 2.5) add("图像边缘细节较少，请保持手机稳定并确认对焦")
    }
    val score = (1.0 - warnings.size / 3.0).coerceIn(0.0, 1.0)
    return ImageQualityReport(exposure, edgeEnergy, score, warnings)
}

/**
 * 应用级算法装配入口：将具体实现集中在这里，UI 只依赖契约。
 * 接入模型时替换 segmentation/registration，保留原图坐标、版本与失败语义即可。
 * CameraX 实时门控仍由专用逐帧分析器执行，不把静态照片算法塞进实时回调。
 */
package com.example.vitiligo.algorithms

import android.graphics.Bitmap
import androidx.camera.core.ImageAnalysis
import androidx.camera.view.transform.OutputTransform
import com.example.vitiligo.camera.*
import com.example.vitiligo.domain.analysis.*
import com.example.vitiligo.domain.repository.*

fun interface StickerAlgorithm { /** 检测照片中的标定贴，返回角点、尺度和参考色块信息。 */ fun inspect(image: Bitmap): MarkerDetectionResult }
fun interface PhotoQualityAlgorithm { /** 评估静态照片的曝光和清晰度，给出复核提示。 */ fun inspect(image: Bitmap): ImageQualityReport }
/** 实时分析的可替换工厂；返回的 Analyzer 由 CameraX 界面统一绑定、清理与释放。 */
@androidx.annotation.OptIn(markerClass = [androidx.camera.view.TransformExperimental::class])
fun interface LiveAnalysisFactory {
    /** 创建逐帧分析器，通过回调交付质量报告及坐标变换。 */
    fun create(onReport: (LiveFrameReport, OutputTransform?) -> Unit): ImageAnalysis.Analyzer
}

@androidx.annotation.OptIn(markerClass = [androidx.camera.view.TransformExperimental::class])
data class AlgorithmModules(
    val segmentation: LesionSegmentationAlgorithm = RegionLesionSegmentation(),
    val registration: ImageRegistrationAlgorithm = OpenCvImageRegistration(),
    val sticker: StickerAlgorithm = StickerAlgorithm(::detectCalibrationTarget),
    val quality: PhotoQualityAlgorithm = PhotoQualityAlgorithm(::inspectImageQuality),
    val calibration: CalibrationAnalyzer = BasicCalibrationAnalyzer(),
    val lesion: LesionAnalyzer = BasicLesionAnalyzer(),
    val measurement: PolygonMeasurementAlgorithm = BasicPolygonMeasurement(lesion),
    val live: LiveAnalysisFactory = LiveAnalysisFactory { callback -> LiveCaptureAnalyzer(onReport = callback) },
    val lesionBox: LesionBoxAlgorithm = LocalContrastLesionBox,
    val skinIndices: SkinIndexAlgorithm = RelativeSkinIndices,
    val skinMaps: SkinMapAlgorithm = RelativeSkinMaps,
    val woodLamp: WoodAlgorithm = WoodContrast,
)

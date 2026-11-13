/**
 * 领域层共享的数据契约，不依赖 Android、Compose 或 Room。
 * 患者、病灶、采集记录及算法结果在界面、数据库和未来同步实现之间以这些类型传递；
 * 新增字段时需同时检查 [com.example.vitiligo.data.local.Entities] 的持久化映射与数据库迁移。
 */
package com.example.vitiligo.domain.model

/** 本地记录的同步生命周期；V1 无后端时新采集保持 PENDING。 */
enum class SyncStatus { LOCAL_ONLY, PENDING, UPLOADING, SYNCED, FAILED }

/** 患者主档。时间戳使用 Unix 毫秒，version 为后续并发同步预留的记录版本。 */
data class Patient(
    val id: String,
    val name: String,
    val birthDate: String? = null,
    val createdAt: Long,
    val updatedAt: Long = createdAt,
    val version: Int = 1,
    val phoneNumber: String? = null,
    val gender: String? = null,
    val birthYearMonth: String? = null,
    val attendingDoctorId: String? = null,
    // 仅读取时展示医生摘要；离线记录可保留医生 ID 而没有显示名。
    val attendingDoctorName: String? = null,
    val attendingDoctorUnavailable: Boolean? = null,
    /** Optional hospital chart number entered in this local workspace. */
    val hospitalChartNumber: String? = null,
) {
    val systemNumber: String get() = patientSystemNumber(id)
    val clinicRecordNumber: String get() = systemNumber
}

/** 附属于患者的病灶位置与备注；patientId 用于关联患者而不在对象内重复嵌套患者信息。 */
data class Lesion(
    val id: String,
    val patientId: String,
    val bodySite: String,
    val note: String = "",
    val createdAt: Long,
    val updatedAt: Long = createdAt,
    val ordinal: Int? = null,
)

/** 单次拍摄的标定快照，保留尺度与颜色参考，确保历史结果可解释。 */
data class CalibrationInfo(
    val markerId: String,
    val markerWidthMm: Double,
    val pixelsPerMm: Double,
    val colorReference: List<LabColor> = emptyList(),
    val qualityScore: Double,
    val swatchRgb: List<RgbColor> = emptyList(),
    val colorCorrection: ColorCorrection? = null,
)

data class LabColor(val l: Double, val a: Double, val b: Double)

data class RgbColor(val r: Int, val g: Int, val b: Int)

data class ColorCorrection(
    val redScale: Double,
    val redOffset: Double,
    val greenScale: Double,
    val greenOffset: Double,
    val blueScale: Double,
    val blueOffset: Double,
)

/** 单次图像分析输出。可空数值表示算法未能计算；失败原因用于界面解释无效结果。 */
data class AnalysisResult(
    val areaMm2: Double? = null,
    val lesionColor: LabColor? = null,
    val colorDifference: Double? = null,
    val algorithmVersion: String = "v1-basic",
    val isValid: Boolean = true,
    val failureReason: String? = null,
)

/** 原图像素坐标；轮廓允许落在图像边界（包含宽、高端点）。 */
data class ImagePoint(val x: Float, val y: Float)

/** 原图上的病灶轮廓及生成来源；空点集表示已清除的轮廓。 */
data class LesionAnnotation(
    val points: List<ImagePoint>,
    val imageWidth: Int,
    val imageHeight: Int,
    val segmentationVersion: String? = null,
    val edited: Boolean = false,
)

/** 采集主记录：引用病灶和原图路径，并保存当时标定、分析及同步状态。 */
data class CaptureRecord(
    val id: String,
    val lesionId: String,
    val imagePath: String,
    val capturedAt: Long,
    val calibration: CalibrationInfo? = null,
    val analysis: AnalysisResult? = null,
    val deviceModel: String,
    val syncStatus: SyncStatus = SyncStatus.PENDING,
    val version: Int = 1,
    val annotation: LesionAnnotation? = null,
    /** 后端归档属性。旧记录未知值保持 null/UNKNOWN，不能假造实时质控通过。 */
    val source: String = "UNKNOWN",
    val assetKind: String = "UNKNOWN",
    val referenceOnly: Boolean? = null,
    val qualityNote: String? = null,
    val metadataJson: String = "{}",
)

/** 本地上传队列项；attempts 和 lastError 为未来重试与错误展示预留。 */
data class UploadTask(
    val id: String,
    val captureId: String,
    val status: SyncStatus = SyncStatus.PENDING,
    val attempts: Int = 0,
    val lastError: String? = null,
)

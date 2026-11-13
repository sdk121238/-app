/**
 * Room 表结构及其与领域模型的转换。
 * 为保持 SQLite 表简单，标定色块和通道系数以分隔文本保存，并在读取时做容错解析；
 * 修改实体列需同步提升 VitiligoDatabase 版本并编写迁移，不能只改 Kotlin 属性。
 */
package com.example.vitiligo.data.local

import androidx.room.Entity
import androidx.room.ColumnInfo
import androidx.room.PrimaryKey
import com.example.vitiligo.domain.model.*

@Entity(tableName = "patients")
/** 患者表：以稳定字符串 ID 为主键，保存姓名、出生日期、时间戳与版本。 */
data class PatientEntity(
    @PrimaryKey val id: String, val name: String, val birthDate: String?,
    val createdAt: Long, val updatedAt: Long, val version: Int,
    val phoneNumber: String? = null, val gender: String? = null,
    val birthYearMonth: String? = null, val attendingDoctorId: String? = null,
)

@Entity(tableName = "lesions")
/** 病灶表：patientId 建立逻辑归属关系，V1 通过 DAO 查询条件维持患者隔离。 */
data class LesionEntity(
    @PrimaryKey val id: String, val patientId: String, val bodySite: String, val note: String,
    val createdAt: Long, val updatedAt: Long, val ordinal: Int? = null,
)

@Entity(tableName = "captures")
/** 采集宽表：分析字段可空以支持失败/未分析记录，标定及结果随原图路径一并留档。 */
data class CaptureEntity(
    @PrimaryKey val id: String,
    val lesionId: String,
    val imagePath: String,
    val capturedAt: Long,
    val markerId: String?,
    val markerWidthMm: Double?,
    val pixelsPerMm: Double?,
    val calibrationQuality: Double?,
    val areaMm2: Double?,
    val labL: Double?,
    val labA: Double?,
    val labB: Double?,
    val colorDifference: Double?,
    val algorithmVersion: String?,
    val analysisValid: Boolean?,
    val analysisFailureReason: String?,
    val deviceModel: String,
    val syncStatus: String,
    val version: Int,
    val calibrationColorReferences: String? = null,
    val calibrationSwatchRgb: String? = null,
    val calibrationColorCorrection: String? = null,
    val annotation: String? = null,
    @ColumnInfo(defaultValue = "'UNKNOWN'") val source: String = "UNKNOWN",
    @ColumnInfo(defaultValue = "'UNKNOWN'") val assetKind: String = "UNKNOWN",
    val referenceOnly: Boolean? = null,
    val qualityNote: String? = null,
    @ColumnInfo(defaultValue = "'{}'") val metadataJson: String = "{}",
)

@Entity(tableName = "upload_tasks")
/** 本地待同步任务表，captureId 指向对应采集记录。 */
data class UploadTaskEntity(@PrimaryKey val id: String, val captureId: String, val status: String, val attempts: Int, val lastError: String?)

/** 领域患者转为 Room 行；字段逐一对应，避免 UI 依赖数据库类型。 */
fun Patient.toEntity() = PatientEntity(id, name, birthDate, createdAt, updatedAt, version,
    phoneNumber, gender, birthYearMonth, attendingDoctorId)
/** Room 患者行转为领域对象。 */
fun PatientEntity.toDomain() = Patient(id, name, birthDate, createdAt, updatedAt, version,
    phoneNumber, gender, birthYearMonth, attendingDoctorId)
/** 病灶领域对象转为 Room 行。 */
fun Lesion.toEntity() = LesionEntity(id, patientId, bodySite, note, createdAt, updatedAt, ordinal)
/** Room 病灶行转为领域对象。 */
fun LesionEntity.toDomain() = Lesion(id, patientId, bodySite, note, createdAt, updatedAt, ordinal)
/** 枚举以名称字符串形式存储，便于 SQLite 查询状态。 */
fun UploadTask.toEntity() = UploadTaskEntity(id, captureId, status.name, attempts, lastError)
/** 状态字符串转枚举；未知状态会报错，提示需要兼容迁移而不是静默猜测。 */
fun UploadTaskEntity.toDomain() = UploadTask(id, captureId, SyncStatus.valueOf(status), attempts, lastError)

/** 将嵌套的标定与分析快照扁平化写入采集表；列表字段使用分号分隔每项、逗号分隔分量。 */
fun CaptureRecord.toEntity() = CaptureEntity(
    id, lesionId, imagePath, capturedAt, calibration?.markerId, calibration?.markerWidthMm,
    calibration?.pixelsPerMm, calibration?.qualityScore, analysis?.areaMm2, analysis?.lesionColor?.l,
    analysis?.lesionColor?.a, analysis?.lesionColor?.b, analysis?.colorDifference, analysis?.algorithmVersion,
    analysis?.isValid, analysis?.failureReason, deviceModel, syncStatus.name, version,
    calibration?.colorReference?.joinToString(";") { "${it.l},${it.a},${it.b}" },
    calibration?.swatchRgb?.joinToString(";") { "${it.r},${it.g},${it.b}" },
    calibration?.colorCorrection?.let { "${it.redScale},${it.redOffset},${it.greenScale},${it.greenOffset},${it.blueScale},${it.blueOffset}" },
    annotation?.toStoredAnnotation(),
    source, assetKind, referenceOnly, qualityNote, metadataJson,
)

/** 重建领域采集对象；根据 nullable 字段判断旧记录是否包含分析，并容错解析可选颜色元数据。 */
fun CaptureEntity.toDomain() = CaptureRecord(
    id, lesionId, imagePath, capturedAt,
    markerId?.let { marker ->
        val references = calibrationColorReferences.toLabColors()
        val swatches = calibrationSwatchRgb.toRgbColors()
        val correction = calibrationColorCorrection?.split(",")?.mapNotNull { it.toDoubleOrNull() }?.takeIf { it.size == 6 }?.let {
            ColorCorrection(it[0], it[1], it[2], it[3], it[4], it[5])
        }
        CalibrationInfo(marker, markerWidthMm ?: 0.0, pixelsPerMm ?: 0.0, references, calibrationQuality ?: 0.0, swatches, correction)
    },
    if (analysisValid == null && areaMm2 == null && analysisFailureReason == null) null else AnalysisResult(
        areaMm2, if (labL != null && labA != null && labB != null) LabColor(labL, labA, labB) else null,
        colorDifference, algorithmVersion ?: "v1-basic", analysisValid ?: false, analysisFailureReason,
    ), deviceModel, SyncStatus.valueOf(syncStatus), version, annotation.toAnnotation(),
    source, assetKind, referenceOnly, qualityNote, metadataJson,
)

/**
 * v1|宽|高|编辑标记(0/1)|算法版本|x,y;x,y。
 * 算法版本按 UTF-16 码元编码为四位十六进制，避免分隔符、换行及任意 Unicode 字符冲突；
 * 单独的 - 表示 null，空字段表示空串。浮点数字符串与区域设置无关，可无损往返。
 */
private fun LesionAnnotation.toStoredAnnotation(): String? {
    if (!isValidAnnotation()) return null
    val algorithm = segmentationVersion?.map { it.code.toString(16).padStart(4, '0') }?.joinToString("") ?: "-"
    val coordinates = points.joinToString(";") { "${it.x},${it.y}" }
    return "v1|$imageWidth|$imageHeight|${if (edited) 1 else 0}|$algorithm|$coordinates"
}

/** 整体校验而非跳过坏点，避免损坏的轮廓被当成另一条有效轮廓用于面积分析。 */
private fun String?.toAnnotation(): LesionAnnotation? {
    if (this == null) return null
    val fields = split('|')
    if (fields.size != 6 || fields[0] != "v1") return null
    val width = fields[1].toIntOrNull()?.takeIf { it > 0 } ?: return null
    val height = fields[2].toIntOrNull()?.takeIf { it > 0 } ?: return null
    val edited = when (fields[3]) {
        "0" -> false
        "1" -> true
        else -> return null
    }
    val algorithm = if (fields[4] == "-") null else {
        val encoded = fields[4]
        if (encoded.length % 4 != 0 || encoded.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) return null
        encoded.chunked(4).map { it.toInt(16).toChar() }.joinToString("")
    }
    val points = if (fields[5].isEmpty()) emptyList() else fields[5].split(';').map { point ->
        val coordinates = point.split(',')
        if (coordinates.size != 2) return null
        val x = coordinates[0].toFloatOrNull() ?: return null
        val y = coordinates[1].toFloatOrNull() ?: return null
        ImagePoint(x, y)
    }
    return LesionAnnotation(points, width, height, algorithm, edited).takeIf { it.isValidAnnotation() }
}

/** 转为 Double 比较以避免较大整数尺寸转 Float 后舍入，误接收越界点。 */
private fun LesionAnnotation.isValidAnnotation(): Boolean = imageWidth > 0 && imageHeight > 0 && points.all {
    it.x.isFinite() && it.y.isFinite() &&
        it.x.toDouble() >= 0.0 && it.x.toDouble() <= imageWidth.toDouble() &&
        it.y.toDouble() >= 0.0 && it.y.toDouble() <= imageHeight.toDouble()
}

/** 解析 L,a,b 三元组；格式错误的单项忽略，避免一条损坏色块导致整条历史无法读取。 */
private fun String?.toLabColors(): List<LabColor> = this.orEmpty().split(';').mapNotNull { value ->
    val parts = value.split(',').mapNotNull { it.toDoubleOrNull() }
    parts.takeIf { it.size == 3 }?.let { LabColor(it[0], it[1], it[2]) }
}

/** 解析 RGB 整数三元组；非法通道值不进入返回列表。 */
private fun String?.toRgbColors(): List<RgbColor> = this.orEmpty().split(';').mapNotNull { value ->
    val parts = value.split(',').mapNotNull { it.toIntOrNull() }
    parts.takeIf { it.size == 3 }?.let { RgbColor(it[0], it[1], it[2]) }
}

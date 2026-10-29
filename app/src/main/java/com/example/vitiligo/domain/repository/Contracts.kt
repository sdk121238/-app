/**
 * 领域边界接口：界面只依赖这些抽象，不直接访问 Room DAO；算法也不依赖相机 UI。
 * 当前 Repository 由本地 Room 实现，未来可增加远端实现而保持领域模型和界面契约稳定。
 */
package com.example.vitiligo.domain.repository

import com.example.vitiligo.domain.model.*

/** 患者读写及响应式列表查询。 */
interface PatientRepository {
    suspend fun save(patient: Patient)
    suspend fun get(id: String): Patient?
    fun observeAll(): kotlinx.coroutines.flow.Flow<List<Patient>>
}

/** 病灶读写及按患者筛选的响应式查询。 */
interface LesionRepository {
    suspend fun save(lesion: Lesion)
    suspend fun get(id: String): Lesion?
    fun observeForPatient(patientId: String): kotlinx.coroutines.flow.Flow<List<Lesion>>
}

/** 采集记录读写及按病灶查询历史。 */
interface CaptureRepository {
    suspend fun save(record: CaptureRecord)
    suspend fun get(id: String): CaptureRecord?
    fun observeForLesion(lesionId: String): kotlinx.coroutines.flow.Flow<List<CaptureRecord>>
}

/** 本地同步队列操作；观察流只返回待处理或失败任务。 */
interface UploadQueueRepository {
    suspend fun enqueue(task: UploadTask)
    fun observePending(): kotlinx.coroutines.flow.Flow<List<UploadTask>>
    suspend fun markFailed(id: String, error: String)
    suspend fun markUploaded(id: String)
}

/** 从识别出的标记尺寸推导图像尺度信息。 */
interface CalibrationAnalyzer {
    fun analyze(markerId: String?, markerWidthMm: Double, markerWidthPx: Double): Result<CalibrationInfo>
}

/** 把清晰度、曝光和标记状态合并为可解释的质量报告。 */
interface QualityChecker {
    fun check(sharpness: Double, exposure: Double, markerVisible: Boolean): QualityReport
}

/** 根据病灶像素统计和标定结果计算面积与综合色差。 */
interface LesionAnalyzer {
    fun analyze(pixelCount: Int, averageColor: LabColor, referenceColor: LabColor, calibration: CalibrationInfo): AnalysisResult
}

/** 判断两次采集是否具备比较所需的标记与尺度条件。 */
interface HistoryAligner {
    fun align(hasReliableMarker: Boolean, scaleDelta: Double): AlignmentResult
}

/** 远端上传边界；离线版本以占位实现明确返回未配置状态。 */
interface UploadDataSource {
    suspend fun upload(task: UploadTask, record: CaptureRecord): Result<Unit>
}

data class QualityReport(val passed: Boolean, val issues: List<String>, val score: Double)
data class AlignmentResult(val usable: Boolean, val scale: Double?, val reason: String? = null)

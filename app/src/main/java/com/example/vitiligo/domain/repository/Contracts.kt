/**
 * 领域边界接口：界面只依赖这些抽象，不直接访问 Room DAO；算法也不依赖相机 UI。
 * 当前 Repository 由本地 Room 实现，未来可增加远端实现而保持领域模型和界面契约稳定。
 */
package com.example.vitiligo.domain.repository

import com.example.vitiligo.domain.model.*

/** 患者读写及响应式列表查询。 */
interface PatientRepository {
    /** 持久化患者领域对象，供后续读取与同步使用。 */
    suspend fun save(patient: Patient)
    /** 按标识读取单条患者，不存在时返回空值。 */
    suspend fun get(id: String): Patient?
    /** 订阅患者列表，数据变化后推送最新排序结果。 */
    fun observeAll(): kotlinx.coroutines.flow.Flow<List<Patient>>
}

/** 病灶读写及按患者筛选的响应式查询。 */
interface LesionRepository {
    /** 持久化病灶领域对象，供后续读取与同步使用。 */
    suspend fun save(lesion: Lesion)
    /** 按标识读取单条病灶，不存在时返回空值。 */
    suspend fun get(id: String): Lesion?
    /** 订阅指定患者的病灶，按最近更新时间展示。 */
    fun observeForPatient(patientId: String): kotlinx.coroutines.flow.Flow<List<Lesion>>
}

/** 采集记录读写及按病灶查询历史。 */
interface CaptureRepository {
    /** 持久化采集领域对象，供后续读取与同步使用。 */
    suspend fun save(record: CaptureRecord)
    /** 按标识读取单条采集，不存在时返回空值。 */
    suspend fun get(id: String): CaptureRecord?
    /** 订阅指定病灶的采集历史，按拍摄时间倒序展示。 */
    fun observeForLesion(lesionId: String): kotlinx.coroutines.flow.Flow<List<CaptureRecord>>
}

/** 本地同步队列操作；观察流只返回待处理或失败任务。 */
interface UploadQueueRepository {
    /** 保存待上传任务，使采集稍后可以继续同步。 */
    suspend fun enqueue(task: UploadTask)
    /** 订阅待处理及失败任务，供队列展示与重试使用。 */
    fun observePending(): kotlinx.coroutines.flow.Flow<List<UploadTask>>
    /** 记录上传错误并增加尝试次数，供后续重试和提示使用。 */
    suspend fun markFailed(id: String, error: String)
    /** 标记上传完成并清除上次错误。 */
    suspend fun markUploaded(id: String)
}

/** 从识别出的标记尺寸推导图像尺度信息。 */
interface CalibrationAnalyzer {
    /** 校验标记尺寸并计算像素与毫米比例，失败时返回原因。 */
    fun analyze(markerId: String?, markerWidthMm: Double, markerWidthPx: Double): Result<CalibrationInfo>
}

/** 把清晰度、曝光和标记状态合并为可解释的质量报告。 */
interface QualityChecker {
    /** 综合清晰度、曝光和标记状态给出质量评分及问题。 */
    fun check(sharpness: Double, exposure: Double, markerVisible: Boolean): QualityReport
}

/** 根据病灶像素统计和标定结果计算面积与综合色差。 */
interface LesionAnalyzer {
    /** 按标定尺度换算病灶面积，并计算与参考颜色的色差。 */
    fun analyze(pixelCount: Int, averageColor: LabColor, referenceColor: LabColor, calibration: CalibrationInfo): AnalysisResult
}

/** 判断两次采集是否具备比较所需的标记与尺度条件。 */
interface HistoryAligner {
    /** 校验标记与尺度条件，给出两次采集能否比较的结果。 */
    fun align(hasReliableMarker: Boolean, scaleDelta: Double): AlignmentResult
}

/** 远端上传边界；离线版本以占位实现明确返回未配置状态。 */
interface UploadDataSource {
    /** 将采集记录交给远端上传实现，并返回成功或失败结果。 */
    suspend fun upload(task: UploadTask, record: CaptureRecord): Result<Unit>
}

data class QualityReport(val passed: Boolean, val issues: List<String>, val score: Double)
data class AlignmentResult(val usable: Boolean, val scale: Double?, val reason: String? = null)

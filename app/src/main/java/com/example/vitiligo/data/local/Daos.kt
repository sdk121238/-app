/**
 * Room DAO 查询边界。写操作使用挂起函数避免阻塞主线程；列表使用 Flow，Room 表变化后会自动通知订阅者。
 * 界面列表通常按更新时间或采集时间倒序排列；同步查询和具体排序以各条 SQL 为准。
 */
package com.example.vitiligo.data.local

import androidx.room.*
import kotlinx.coroutines.flow.Flow

/** 患者数据的新增/替换、单条读取和最近更新列表。 */
@Dao interface PatientDao {
    /** 读取全部患者记录，供同步对账使用。 */
    @Query("SELECT * FROM patients") suspend fun all(): List<PatientEntity>
    /** 写入患者记录，相同主键时替换已有行。 */
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(entity: PatientEntity)
    /** 按标识读取单条患者，不存在时返回空值。 */
    @Query("SELECT * FROM patients WHERE id = :id") suspend fun get(id: String): PatientEntity?
    /** 订阅患者列表，数据变化后推送最新排序结果。 */
    @Query("SELECT * FROM patients ORDER BY updatedAt DESC") fun observeAll(): Flow<List<PatientEntity>>
    /** 收集患者全部采集照片路径，供删除事务在清除记录后检查并清理文件。 */
    @Query("SELECT imagePath FROM captures WHERE lesionId IN (SELECT id FROM lesions WHERE patientId = :patientId)")
    suspend fun imagePathsForPatient(patientId: String): List<String>
    /** 收集患者草稿照片路径，避免删除病例后遗留文件。 */
    @Query("SELECT imagePath FROM capture_drafts WHERE lesionId IN (SELECT id FROM lesions WHERE patientId = :patientId)")
    suspend fun draftImagePathsForPatient(patientId: String): List<String>
    /** 移除患者所有病灶的草稿，供患者删除事务调用。 */
    @Query("DELETE FROM capture_drafts WHERE lesionId IN (SELECT id FROM lesions WHERE patientId = :patientId)")
    suspend fun deletePatientDrafts(patientId: String)
    /** 清除患者关联采集的上传任务，避免删除后继续排队。 */
    @Query("DELETE FROM upload_tasks WHERE captureId IN (SELECT id FROM captures WHERE lesionId IN (SELECT id FROM lesions WHERE patientId = :patientId))")
    suspend fun deletePatientTasks(patientId: String)
    /** 清除患者全部病灶的采集记录，供删除事务调用。 */
    @Query("DELETE FROM captures WHERE lesionId IN (SELECT id FROM lesions WHERE patientId = :patientId)")
    suspend fun deletePatientCaptures(patientId: String)
    /** 清除患者名下全部病灶，供删除事务调用。 */
    @Query("DELETE FROM lesions WHERE patientId = :patientId") suspend fun deletePatientLesions(patientId: String)
    /** 移除患者主档，关联数据由同一删除流程先行清理。 */
    @Query("DELETE FROM patients WHERE id = :patientId") suspend fun deletePatient(patientId: String)
}

/** 病灶数据按所属患者隔离查询。 */
@Dao interface LesionDao {
    /** 读取全部病灶记录，供同步对账使用。 */
    @Query("SELECT * FROM lesions") suspend fun all(): List<LesionEntity>
    /** 按标识移除病灶记录，由调用方协调关联数据清理。 */
    @Query("DELETE FROM lesions WHERE id = :id") suspend fun delete(id: String)
    /** 写入病灶记录，相同主键时替换已有行。 */
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(entity: LesionEntity)
    /** 按标识读取单条病灶，不存在时返回空值。 */
    @Query("SELECT * FROM lesions WHERE id = :id") suspend fun get(id: String): LesionEntity?
    /** 订阅指定患者的病灶，按最近更新时间展示。 */
    @Query("SELECT * FROM lesions WHERE patientId = :patientId ORDER BY updatedAt DESC") fun observeForPatient(patientId: String): Flow<List<LesionEntity>>
}

/** 采集历史按病灶查询，最新拍摄排在首位。 */
@Dao interface CaptureDao {
    /** 读取全部采集记录，供同步对账使用。 */
    @Query("SELECT * FROM captures") suspend fun all(): List<CaptureEntity>
    /** 按标识移除采集记录，由调用方协调关联数据清理。 */
    @Query("DELETE FROM captures WHERE id = :id") suspend fun delete(id: String)
    /** 写入采集记录，相同主键时替换已有行。 */
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(entity: CaptureEntity)
    /** 按标识读取单条采集，不存在时返回空值。 */
    @Query("SELECT * FROM captures WHERE id = :id") suspend fun get(id: String): CaptureEntity?
    /** 订阅采集列表，数据变化后推送最新排序结果。 */
    @Query("SELECT * FROM captures ORDER BY capturedAt DESC, id DESC") fun observeAll(): Flow<List<CaptureEntity>>
    /** 列出全部采集照片引用，供清理文件前检查是否仍被使用。 */
    @Query("SELECT imagePath FROM captures") suspend fun imagePaths(): List<String>
    /** 订阅指定病灶的采集历史，按拍摄时间倒序展示。 */
    @Query("SELECT * FROM captures WHERE lesionId = :lesionId ORDER BY capturedAt DESC") fun observeForLesion(lesionId: String): Flow<List<CaptureEntity>>
}

/** 草稿独立于历史记录保存，重启后仍能恢复编辑；相同时间使用主键稳定排序。 */
@Dao interface DraftDao {
    /** 写入草稿记录，相同主键时替换已有行。 */
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(entity: CaptureDraftEntity)
    /** 按标识读取单条草稿，不存在时返回空值。 */
    @Query("SELECT * FROM capture_drafts WHERE captureId = :id") suspend fun get(id: String): CaptureDraftEntity?
    /** 订阅草稿列表，数据变化后推送最新排序结果。 */
    @Query("SELECT * FROM capture_drafts ORDER BY capturedAt DESC, captureId DESC") fun observeAll(): Flow<List<CaptureDraftEntity>>
    /** 读取病灶最近一份草稿，相同拍摄时间按标识稳定排序。 */
    @Query("SELECT * FROM capture_drafts WHERE lesionId = :lesionId ORDER BY capturedAt DESC, captureId DESC LIMIT 1")
    suspend fun getForLesion(lesionId: String): CaptureDraftEntity?
    /** 按标识移除草稿记录，由调用方协调关联数据清理。 */
    @Query("DELETE FROM capture_drafts WHERE captureId = :id") suspend fun delete(id: String)
    /** 保存草稿编辑状态，使退出页面后仍可恢复复核。 */
    @Query("UPDATE capture_drafts SET editorState = :state WHERE captureId = :id") suspend fun updateEditor(id: String, state: String)
    /** 列出全部草稿照片引用，供清理文件前检查是否仍被使用。 */
    @Query("SELECT imagePath FROM capture_drafts") suspend fun imagePaths(): List<String>
}

/** 上传任务队列；标记失败会递增重试次数，标记成功则清除错误文本。 */
@Dao interface UploadTaskDao {
    /** 写入上传任务记录，相同主键时替换已有行。 */
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(entity: UploadTaskEntity)
    /** 订阅待处理及失败任务，供队列展示与重试使用。 */
    @Query("SELECT * FROM upload_tasks WHERE status IN ('PENDING', 'FAILED') ORDER BY id") fun observePending(): Flow<List<UploadTaskEntity>>
    /** 记录上传错误并增加尝试次数，供后续重试和提示使用。 */
    @Query("UPDATE upload_tasks SET status = 'FAILED', attempts = attempts + 1, lastError = :error WHERE id = :id") suspend fun markFailed(id: String, error: String)
    /** 标记上传完成并清除上次错误。 */
    @Query("UPDATE upload_tasks SET status = 'SYNCED', lastError = NULL WHERE id = :id") suspend fun markUploaded(id: String)
}

/**
 * Room DAO 查询边界。写操作使用挂起函数避免阻塞主线程；列表使用 Flow，Room 表变化后会自动通知订阅者。
 * 所有列表按更新时间或采集时间倒序排列，界面可以直接展示最新记录。
 */
package com.example.vitiligo.data.local

import androidx.room.*
import kotlinx.coroutines.flow.Flow

/** 患者数据的新增/替换、单条读取和最近更新列表。 */
@Dao interface PatientDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(entity: PatientEntity)
    @Query("SELECT * FROM patients WHERE id = :id") suspend fun get(id: String): PatientEntity?
    @Query("SELECT * FROM patients ORDER BY updatedAt DESC") fun observeAll(): Flow<List<PatientEntity>>
    /** 删除流程在同一个 Room 事务中调用以下查询，先清除子表再删除患者。 */
    @Query("SELECT imagePath FROM captures WHERE lesionId IN (SELECT id FROM lesions WHERE patientId = :patientId)")
    suspend fun imagePathsForPatient(patientId: String): List<String>
    @Query("SELECT imagePath FROM capture_drafts WHERE lesionId IN (SELECT id FROM lesions WHERE patientId = :patientId)")
    suspend fun draftImagePathsForPatient(patientId: String): List<String>
    @Query("DELETE FROM capture_drafts WHERE lesionId IN (SELECT id FROM lesions WHERE patientId = :patientId)")
    suspend fun deletePatientDrafts(patientId: String)
    @Query("DELETE FROM upload_tasks WHERE captureId IN (SELECT id FROM captures WHERE lesionId IN (SELECT id FROM lesions WHERE patientId = :patientId))")
    suspend fun deletePatientTasks(patientId: String)
    @Query("DELETE FROM captures WHERE lesionId IN (SELECT id FROM lesions WHERE patientId = :patientId)")
    suspend fun deletePatientCaptures(patientId: String)
    @Query("DELETE FROM lesions WHERE patientId = :patientId") suspend fun deletePatientLesions(patientId: String)
    @Query("DELETE FROM patients WHERE id = :patientId") suspend fun deletePatient(patientId: String)
}

/** 病灶数据按所属患者隔离查询。 */
@Dao interface LesionDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(entity: LesionEntity)
    @Query("SELECT * FROM lesions WHERE id = :id") suspend fun get(id: String): LesionEntity?
    @Query("SELECT * FROM lesions WHERE patientId = :patientId ORDER BY updatedAt DESC") fun observeForPatient(patientId: String): Flow<List<LesionEntity>>
}

/** 采集历史按病灶查询，最新拍摄排在首位。 */
@Dao interface CaptureDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(entity: CaptureEntity)
    @Query("SELECT * FROM captures WHERE id = :id") suspend fun get(id: String): CaptureEntity?
    @Query("SELECT * FROM captures ORDER BY capturedAt DESC, id DESC") fun observeAll(): Flow<List<CaptureEntity>>
    @Query("SELECT imagePath FROM captures") suspend fun imagePaths(): List<String>
    @Query("SELECT * FROM captures WHERE lesionId = :lesionId ORDER BY capturedAt DESC") fun observeForLesion(lesionId: String): Flow<List<CaptureEntity>>
}

/** 草稿独立于历史记录保存，重启后仍能恢复编辑；相同时间使用主键稳定排序。 */
@Dao interface DraftDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(entity: CaptureDraftEntity)
    @Query("SELECT * FROM capture_drafts WHERE captureId = :id") suspend fun get(id: String): CaptureDraftEntity?
    @Query("SELECT * FROM capture_drafts ORDER BY capturedAt DESC, captureId DESC") fun observeAll(): Flow<List<CaptureDraftEntity>>
    @Query("SELECT * FROM capture_drafts WHERE lesionId = :lesionId ORDER BY capturedAt DESC, captureId DESC LIMIT 1")
    suspend fun getForLesion(lesionId: String): CaptureDraftEntity?
    @Query("DELETE FROM capture_drafts WHERE captureId = :id") suspend fun delete(id: String)
    @Query("UPDATE capture_drafts SET editorState = :state WHERE captureId = :id") suspend fun updateEditor(id: String, state: String)
    @Query("SELECT imagePath FROM capture_drafts") suspend fun imagePaths(): List<String>
}

/** 上传任务队列；标记失败会递增重试次数，标记成功则清除错误文本。 */
@Dao interface UploadTaskDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(entity: UploadTaskEntity)
    @Query("SELECT * FROM upload_tasks WHERE status IN ('PENDING', 'FAILED') ORDER BY id") fun observePending(): Flow<List<UploadTaskEntity>>
    @Query("UPDATE upload_tasks SET status = 'FAILED', attempts = attempts + 1, lastError = :error WHERE id = :id") suspend fun markFailed(id: String, error: String)
    @Query("UPDATE upload_tasks SET status = 'SYNCED', lastError = NULL WHERE id = :id") suspend fun markUploaded(id: String)
}

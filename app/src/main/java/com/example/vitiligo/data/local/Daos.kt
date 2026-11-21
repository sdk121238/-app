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
    @Query("SELECT * FROM patients WHERE id = :id") fun observe(id: String): Flow<PatientEntity?>
    /** 订阅患者列表，数据变化后推送最新排序结果。 */
    @Query("SELECT * FROM patients ORDER BY updatedAt DESC") fun observeAll(): Flow<List<PatientEntity>>
    @Query("SELECT p.*, pc.hospitalChartNumber FROM patients p LEFT JOIN patient_chart_numbers pc ON pc.patientId = p.id WHERE p.id = :id")
    suspend fun getWithChartNumber(id: String): PatientWithChartNumber?
    @Query("SELECT p.*, pc.hospitalChartNumber FROM patients p LEFT JOIN patient_chart_numbers pc ON pc.patientId = p.id WHERE p.id = :id")
    fun observeWithChartNumber(id: String): Flow<PatientWithChartNumber?>
    @Query("SELECT p.*, pc.hospitalChartNumber FROM patients p LEFT JOIN patient_chart_numbers pc ON pc.patientId = p.id ORDER BY p.updatedAt DESC")
    fun observeAllWithChartNumbers(): Flow<List<PatientWithChartNumber>>
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveChartNumber(chartNumber: PatientChartNumber)
    @Query("DELETE FROM patient_chart_numbers WHERE patientId = :patientId")
    suspend fun deleteChartNumber(patientId: String)
    @Query("""
        WITH lesion_visits AS (
            SELECT lesionId, MAX(capturedAt) AS lastVisitAt FROM captures GROUP BY lesionId
        ), patient_visits AS (
            SELECT l.patientId, MAX(v.lastVisitAt) AS lastVisitAt, MAX(v.lesionId IS NULL) AS hasNewLesions
            FROM lesions l LEFT JOIN lesion_visits v ON v.lesionId = l.id GROUP BY l.patientId
        )
        SELECT p.id AS patientId, v.lastVisitAt, appointment.dueAt, a.patientId IS NOT NULL AS archived,
            COALESCE(v.hasNewLesions, 0) AS hasNewLesions
        FROM patients p
        LEFT JOIN patient_visits v ON v.patientId = p.id
        LEFT JOIN clinic_plans appointment ON appointment.patientId = p.id AND appointment.completedAt IS NULL
        LEFT JOIN patient_archives a ON a.patientId = p.id
    """)
    fun observeListStatus(): Flow<List<PatientListStatus>>
    @Query("SELECT a.patientId FROM patient_archives a JOIN patients p ON p.id = a.patientId")
    fun observeArchivedPatientIds(): Flow<List<String>>
    @Query("SELECT EXISTS (SELECT 1 FROM patient_archives WHERE patientId = :patientId)")
    suspend fun isArchived(patientId: String): Boolean
    @Query("INSERT OR IGNORE INTO patient_archives (patientId) SELECT id FROM patients WHERE id = :patientId")
    suspend fun archive(patientId: String)
    @Query("DELETE FROM patient_archives WHERE patientId = :patientId")
    suspend fun restore(patientId: String)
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
    @Transaction suspend fun deletePatient(patientId: String) {
        deleteChartNumber(patientId)
        deletePatientRow(patientId)
    }
    @Query("DELETE FROM patients WHERE id = :patientId") suspend fun deletePatientRow(patientId: String)
}

/** 病灶数据按所属患者隔离查询。 */
@Dao interface LesionDao {
    /** 读取全部病灶记录，供同步对账使用。 */
    @Query("SELECT * FROM lesions") suspend fun all(): List<LesionEntity>
    /** 按标识移除病灶记录，由调用方协调关联数据清理。 */
    @Query("DELETE FROM lesions WHERE id = :id") suspend fun delete(id: String)
    @Query("DELETE FROM lesion_ordinals WHERE lesionId = :id") suspend fun deleteOrdinal(id: String)
    /** 写入病灶记录，相同主键时替换已有行。 */
    @Transaction suspend fun upsert(entity: LesionEntity) {
        reserveOrdinal(entity.id, entity.patientId)
        write(entity.copy(ordinal = requireNotNull(reservedOrdinal(entity.id, entity.patientId))))
    }
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun write(entity: LesionEntity)
    @Query("""
        INSERT OR IGNORE INTO lesion_ordinals (lesionId, patientId, ordinal)
        SELECT :lesionId, :patientId, COALESCE(MAX(ordinal), 0) + 1
        FROM lesion_ordinals WHERE patientId = :patientId
    """)
    suspend fun reserveOrdinal(lesionId: String, patientId: String)
    @Query("SELECT ordinal FROM lesion_ordinals WHERE lesionId = :lesionId AND patientId = :patientId")
    suspend fun reservedOrdinal(lesionId: String, patientId: String): Int?
    /** 按标识读取单条病灶，不存在时返回空值。 */
    @Query("SELECT * FROM lesions WHERE id = :id") suspend fun get(id: String): LesionEntity?
    /** 订阅指定患者的病灶，按最近更新时间展示。 */
    @Query("SELECT * FROM lesions WHERE patientId = :patientId ORDER BY updatedAt DESC") fun observeForPatient(patientId: String): Flow<List<LesionEntity>>
}

/** 病灶卡片只读取最新照片的展示字段。 */
data class LesionLastCapture(val lesionId: String, val imagePath: String, val capturedAt: Long)

/** 工作台上的最近采集时间。 */
data class PatientLastCapture(val patientId: String, val capturedAt: Long)

/** 工作台批量读取部位及标准采集判定所需的字段。 */
data class WorkbenchLesionCapture(
    val patientId: String,
    val lesionId: String,
    val bodySite: String,
    val captureId: String?,
    val capturedAt: Long?,
    val source: String?,
    val referenceOnly: Boolean?,
    val metadataJson: String?,
    val markerId: String?,
    val pixelsPerMm: Double?,
    val analysisValid: Boolean?,
    val areaMm2: Double?,
)

/** 采集历史按病灶查询，最新拍摄排在首位。 */
@Dao interface CaptureDao {
    /** 读取全部采集记录，供同步对账使用。 */
    @Query("SELECT * FROM captures") suspend fun all(): List<CaptureEntity>
    /** 按标识移除采集记录，由调用方协调关联数据清理。 */
    @Query("DELETE FROM captures WHERE id = :id") suspend fun delete(id: String)
    @Query("SELECT imagePath FROM captures WHERE lesionId = :id") suspend fun imagePathsForSpot(id: String): List<String>
    @Query("DELETE FROM captures WHERE lesionId = :id") suspend fun deleteForSpot(id: String)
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
    /** 按患者订阅各病灶的最新照片，时间相同时由 ID 稳定排序。 */
    @Query("""
        SELECT l.id AS lesionId, c.imagePath, c.capturedAt FROM lesions l
        JOIN captures c ON c.id = (SELECT id FROM captures WHERE lesionId = l.id ORDER BY capturedAt DESC, id DESC LIMIT 1)
        WHERE l.patientId = :patientId
    """)
    fun observeLatestForPatient(patientId: String): Flow<List<LesionLastCapture>>
    /** 查询工作区内每个患者最近一次采集时间。 */
    @Query("SELECT l.patientId, MAX(c.capturedAt) AS capturedAt FROM captures c JOIN lesions l ON l.id = c.lesionId GROUP BY l.patientId")
    fun observePatientLastCapture(): Flow<List<PatientLastCapture>>

    /** 保留没有合格采集的部位。候选按新到旧排列，标准采集资格仍由领域规则判断。 */
    @Query("""
        SELECT l.patientId, l.id AS lesionId, l.bodySite, c.id AS captureId, c.capturedAt,
            c.source, c.referenceOnly, c.metadataJson, c.markerId, c.pixelsPerMm, c.analysisValid, c.areaMm2
        FROM lesions l LEFT JOIN captures c ON c.lesionId = l.id
            AND c.source = 'CAMERA' AND c.referenceOnly IS NOT 1
            AND c.markerId IS NOT NULL AND c.pixelsPerMm > 0 AND c.analysisValid = 1 AND c.areaMm2 > 0
        ORDER BY l.id, c.capturedAt DESC, c.id DESC
    """)
    fun observeWorkbenchLesionCaptures(): Flow<List<WorkbenchLesionCapture>>
}

/** 草稿独立于历史记录保存，重启后仍能恢复编辑；相同时间使用主键稳定排序。 */
@Dao interface DraftDao {
    /** 写入草稿记录，相同主键时替换已有行。 */
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(entity: CaptureDraftEntity)
    /** 按标识读取单条草稿，不存在时返回空值。 */
    @Query("SELECT * FROM capture_drafts WHERE captureId = :id") suspend fun get(id: String): CaptureDraftEntity?
    @Query("SELECT * FROM capture_drafts WHERE replacesCaptureId = :id LIMIT 1")
    suspend fun getReplacement(id: String): CaptureDraftEntity?
    /** 订阅草稿列表，数据变化后推送最新排序结果。 */
    @Query("SELECT * FROM capture_drafts ORDER BY capturedAt DESC, captureId DESC") fun observeAll(): Flow<List<CaptureDraftEntity>>
    /** 从当前病例查找可恢复草稿，最近一次排在首位。 */
    @Query("SELECT d.* FROM capture_drafts d JOIN lesions l ON l.id = d.lesionId WHERE l.patientId = :patientId ORDER BY d.capturedAt DESC, d.captureId DESC")
    fun observeForPatient(patientId: String): Flow<List<CaptureDraftEntity>>
    /** 读取病灶最近一份草稿，相同拍摄时间按标识稳定排序。 */
    @Query("SELECT * FROM capture_drafts WHERE lesionId = :lesionId ORDER BY capturedAt DESC, captureId DESC LIMIT 1")
    suspend fun getForLesion(lesionId: String): CaptureDraftEntity?
    /** 按标识移除草稿记录，由调用方协调关联数据清理。 */
    @Query("DELETE FROM capture_drafts WHERE captureId = :id") suspend fun delete(id: String)
    @Query("SELECT imagePath FROM capture_drafts WHERE lesionId = :id") suspend fun imagePathsForSpot(id: String): List<String>
    @Query("DELETE FROM capture_drafts WHERE lesionId = :id") suspend fun deleteForSpot(id: String)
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

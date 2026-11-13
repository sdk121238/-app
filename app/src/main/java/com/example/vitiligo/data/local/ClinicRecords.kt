package com.example.vitiligo.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** 每位患者当前的复诊预约。 */
@Entity(tableName = "clinic_plans")
data class ClinicPlan(@PrimaryKey val patientId: String, val dueAt: Long, val completedAt: Long? = null)

/** 保留每次知情同意的签署和撤回状态。 */
@Entity(tableName = "clinic_consents", indices = [Index(value = ["patientId"])])
data class ClinicConsent(
    @PrimaryKey val id: String,
    val patientId: String,
    val documentVersion: String,
    val signer: String,
    val recordedAt: Long,
    val revoked: Boolean = false,
)

/** 每份已归档采集对应一条门诊结论。 */
@Entity(tableName = "clinic_conclusions")
data class ClinicConclusion(
    @PrimaryKey val captureId: String,
    val patientId: String,
    val assessment: String,
    val note: String,
    val recordedAt: Long,
)

/** 已完成拍摄列表只读取识别、排序和状态所需字段。 */
data class ClinicRecordRow(
    val captureId: String,
    val patientId: String,
    val patientName: String,
    val lesionId: String,
    val bodySite: String,
    val lesionOrdinal: Int?,
    val capturedAt: Long,
    val referenceOnly: Boolean?,
    val assessment: String?,
    val imagePath: String,
    val source: String,
    val metadataJson: String,
    val markerId: String?,
    val pixelsPerMm: Double?,
    val areaMm2: Double?,
    val analysisValid: Boolean?,
    val qualityNote: String?,
)

/** 仅保存操作代码和标识，审计独立于病例删除流程。 */
@Entity(tableName = "clinic_audit", indices = [Index(value = ["targetId", "action", "recordedAt"])])
data class ClinicAudit(
    @PrimaryKey val id: String,
    val actorId: String,
    val action: String,
    val targetId: String,
    val recordedAt: Long,
)

@Dao
interface ClinicDao {
    /** 已保存的拍摄可按时间或病灶浏览，不从草稿或上传队列取数。 */
    @Query("""
        SELECT c.id AS captureId, p.id AS patientId, p.name AS patientName, l.id AS lesionId, l.bodySite,
            l.ordinal AS lesionOrdinal, c.capturedAt, c.referenceOnly, review.assessment, c.imagePath,
            c.source, c.metadataJson, c.markerId, c.pixelsPerMm, c.areaMm2, c.analysisValid, c.qualityNote
        FROM captures c JOIN lesions l ON c.lesionId = l.id JOIN patients p ON p.id = l.patientId
        LEFT JOIN clinic_conclusions review ON review.captureId = c.id AND review.patientId = p.id
        WHERE (:patientId IS NULL OR p.id = :patientId)
        ORDER BY c.capturedAt DESC, c.id DESC
    """)
    fun observeCaptureRecords(patientId: String?): Flow<List<ClinicRecordRow>>

    /** 按预约时间订阅仍在工作区内的患者。 */
    @Query("""
        SELECT p.* FROM clinic_plans p JOIN patients ON patients.id = p.patientId
        ORDER BY p.dueAt, p.patientId
    """)
    fun observePlans(): Flow<List<ClinicPlan>>

    /** 查询患者当前预约或本次完成状态。 */
    @Query("SELECT * FROM clinic_plans WHERE patientId = :patientId")
    suspend fun plan(patientId: String): ClinicPlan?

    /** 订阅该患者的签署历史，包含已撤回记录。 */
    @Query("""
        SELECT c.* FROM clinic_consents c JOIN patients ON patients.id = c.patientId
        WHERE c.patientId = :patientId ORDER BY c.recordedAt DESC, c.id DESC
    """)
    fun observeConsents(patientId: String): Flow<List<ClinicConsent>>

    /** 仅订阅采集及所属病例均存在的结论。 */
    @Query("""
        SELECT c.* FROM clinic_conclusions c
        JOIN captures ON captures.id = c.captureId
        JOIN lesions ON lesions.id = captures.lesionId AND lesions.patientId = c.patientId
        JOIN patients ON patients.id = lesions.patientId
        WHERE c.captureId = :captureId
    """)
    fun observeConclusion(captureId: String): Flow<ClinicConclusion?>

    @Query("SELECT * FROM captures WHERE lesionId = :lesionId AND capturedAt < :capturedAt")
    suspend fun earlierCaptures(lesionId: String, capturedAt: Long): List<CaptureEntity>

    /** 按记录时间倒序订阅工作区审计。 */
    @Query("SELECT * FROM clinic_audit ORDER BY recordedAt DESC, id DESC")
    fun observeAudit(): Flow<List<ClinicAudit>>

    /** 追加一条审计记录。 */
    @Insert
    suspend fun insertAudit(row: ClinicAudit)

    /** 写入当前预约，重新预约时重置完成状态。 */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun savePlan(plan: ClinicPlan)

    /** 首次排期可补记当天已拍的照片；改期后只接受本次排期后的照片。 */
    @Query("""
        UPDATE clinic_plans SET completedAt = :completedAt
        WHERE patientId = :patientId AND completedAt IS NULL AND dueAt < :nextDay
        AND (:capturedAt >= (SELECT MAX(recordedAt) FROM clinic_audit
            WHERE targetId = :patientId AND action = :scheduleAction)
            OR (dueAt >= :dayStart AND 1 = (SELECT COUNT(*) FROM clinic_audit
                WHERE targetId = :patientId AND action = :scheduleAction)))
    """)
    suspend fun completeCurrentPlan(patientId: String, capturedAt: Long, dayStart: Long, nextDay: Long, completedAt: Long, scheduleAction: String)

    /** 保留一条新的签署记录。 */
    @Insert
    suspend fun insertConsent(consent: ClinicConsent)

    /** 撤回当前病例选择的签署版本。 */
    @Query("UPDATE clinic_consents SET revoked = 1 WHERE patientId = :patientId AND id = :consentId AND revoked = 0")
    suspend fun revokeConsent(patientId: String, consentId: String): Int

    /** 保存该次采集的最新结论。 */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveConclusion(conclusion: ClinicConclusion)

    /** 删除病例时清理预约。 */
    @Query("DELETE FROM clinic_plans WHERE patientId = :patientId")
    suspend fun deletePlan(patientId: String)

    /** 删除病例时清理含签署人的业务记录。 */
    @Query("DELETE FROM clinic_consents WHERE patientId = :patientId")
    suspend fun deleteConsents(patientId: String)

    /** 删除病例时清理随访结论。 */
    @Query("DELETE FROM clinic_conclusions WHERE patientId = :patientId")
    suspend fun deleteConclusions(patientId: String)
}

/** 清除病例关联的门诊业务资料，审计记录单独保留。 */
internal suspend fun ClinicDao.deletePatientData(patientId: String) {
    deletePlan(patientId)
    deleteConsents(patientId)
    deleteConclusions(patientId)
}

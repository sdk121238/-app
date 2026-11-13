package com.example.vitiligo.data.repository

import androidx.room.withTransaction
import com.example.vitiligo.camera.EditorDraftSnapshot
import com.example.vitiligo.data.local.*
import com.example.vitiligo.domain.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** 草稿、历史和上传队列的唯一事务边界；界面直接观察持久化草稿。 */
class CaptureDraftService(
    private val database: VitiligoDatabase,
    private val capturesDirectory: File,
    private val actorId: String = "offline",
) {
    /** 订阅持久化草稿列表，让界面随数据库变化更新。 */
    fun observeAll(): Flow<List<CaptureDraftEntity>> = database.drafts().observeAll()

    /** 按采集标识读取草稿，已完成或删除时返回空值。 */
    suspend fun get(id: String): CaptureDraftEntity? = database.drafts().get(id)

    /** 读取指定病灶最近拍摄的未完成草稿。 */
    suspend fun latestForLesion(lesionId: String): CaptureDraftEntity? = database.drafts().getForLesion(lesionId)

    /** 校验原图位置和病灶归属，在事务内创建可恢复草稿。 */
    suspend fun create(
        lesionId: String,
        path: String,
        deviceModel: String,
        referenceOnly: Boolean = false,
        qualityNote: String? = null,
    ): CaptureDraftEntity = create(lesionId, path, deviceModel, referenceOnly, qualityNote, false)

    internal suspend fun create(
        lesionId: String,
        path: String,
        deviceModel: String,
        referenceOnly: Boolean,
        qualityNote: String?,
        doctorLiveMarkerGatePassed: Boolean,
    ): CaptureDraftEntity = withContext(Dispatchers.IO) {
        database.withTransaction {
            val file = capturePhotoFile(capturesDirectory, path)
            require(file.isFile) { "原图不存在或不是普通文件" }
            require(database.lesions().get(lesionId) != null) { "病灶不存在" }
            CaptureDraftEntity(
                UUID.randomUUID().toString(), lesionId, file.path, deviceModel,
                System.currentTimeMillis(),
                editorState = if (doctorLiveMarkerGatePassed && !referenceOnly && !deviceModel.startsWith("相册导入"))
                    EditorDraftSnapshot(doctorLiveMarkerGatePassed = true).encode() else null,
                referenceOnly = referenceOnly, qualityNote = qualityNote,
            ).also { database.drafts().upsert(it) }
        }
    }

    /** 确认草稿仍存在后保存编辑状态，支持继续复核。 */
    suspend fun saveEditor(id: String, state: String) {
        require(state.length <= EditorDraftSnapshot.MAX_PAYLOAD_LENGTH) { "草稿编辑数据超出大小限制" }
        database.withTransaction {
            val draft = requireNotNull(database.drafts().get(id)) { "草稿不存在或已完成" }
            val previous = EditorDraftSnapshot.decode(draft.editorState)
            val updated = EditorDraftSnapshot.decode(state)
            val markerGatePassed = previous?.doctorLiveMarkerGatePassed == true
            val existingCandidate = previous?.takeIf { it.originalCandidatePoints.isNotEmpty() }
            val persisted = if (updated == null) {
                require(!markerGatePassed && existingCandidate == null) { "草稿编辑数据无效" }
                state
            } else {
                // A contour edit cannot grant camera provenance or replace the first automated proposal.
                val merged = updated.copy(
                    doctorLiveMarkerGatePassed = markerGatePassed,
                    originalCandidatePoints = existingCandidate?.originalCandidatePoints ?: updated.originalCandidatePoints,
                    originalCandidateVersion = existingCandidate?.originalCandidateVersion ?: updated.originalCandidateVersion,
                )
                if (merged == updated) state else merged.encode()
            }
            require(persisted.length <= EditorDraftSnapshot.MAX_PAYLOAD_LENGTH) { "草稿编辑数据超出大小限制" }
            database.drafts().updateEditor(id, persisted)
        }
    }

    /** 将有效的标定、分析和标注结果随草稿归档。 */
    suspend fun complete(id: String, calibration: CalibrationInfo, analysis: AnalysisResult, annotation: LesionAnnotation) {
        finish(id) { it.completedRecord(calibration, analysis, annotation) }
    }

    /** 以未完成定量分析的照片记录归档草稿。 */
    suspend fun savePhotoOnly(id: String) {
        finish(id) { it.photoOnlyRecord() }
    }

    /** 在同一事务中写入历史、加入上传队列并移除草稿。 */
    private suspend fun finish(id: String, record: (CaptureDraftEntity) -> CaptureEntity) = withContext(Dispatchers.IO) {
        database.withTransaction {
            val draft = requireNotNull(database.drafts().get(id)) { "草稿不存在或已完成" }
            require(database.lesions().get(draft.lesionId) != null) { "病灶不存在" }
            require(capturePhotoFile(capturesDirectory, draft.imagePath).isFile) { "原图不存在" }
            database.captures().upsert(record(draft))
            database.uploads().upsert(UploadTaskEntity("upload-${draft.captureId}", draft.captureId, SyncStatus.PENDING.name, 0, null))
            database.clinic().insertAudit(ClinicAudit(
                UUID.randomUUID().toString(), actorId, "CAPTURE_FINALIZED", draft.captureId, System.currentTimeMillis(),
            ))
            database.drafts().delete(id)
        }
    }

    /** 删除草稿后重新核对全部引用，仅清理不再使用的原图。 */
    suspend fun discard(id: String): Unit = withContext(Dispatchers.IO) {
        val path = database.withTransaction {
            database.drafts().get(id)?.also { database.drafts().delete(id) }?.imagePath
        } ?: return@withContext
        // 删除已提交后再清理文件；清理时重新检查引用并锁定写事务，避免并发保存使用同一照片。
        database.withTransaction {
            val references = database.captures().imagePaths() + database.drafts().imagePaths() +
                com.example.vitiligo.data.sync.ConflictBackups(database).imagePaths()
            check(deleteUnreferencedCapturePhoto(capturesDirectory, path, references)) { "草稿已删除，但照片清理失败" }
        }
    }
}

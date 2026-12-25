package com.example.vitiligo.data.repository

import androidx.room.withTransaction
import com.example.vitiligo.camera.BanlanReviewTag
import com.example.vitiligo.camera.EditorDraftSnapshot
import com.example.vitiligo.camera.banlanReviewMode
import com.example.vitiligo.camera.banlanReviewTags
import com.example.vitiligo.data.local.*
import com.example.vitiligo.domain.model.*
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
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
        banlanOrigin: String? = null,
        replacesCaptureId: String? = null,
        supersedesDraftId: String? = null,
    ): CaptureDraftEntity = withContext(Dispatchers.IO) {
        val draft = database.withTransaction {
            val file = capturePhotoFile(capturesDirectory, path)
            require(file.isFile) { "原图不存在或不是普通文件" }
            require(database.lesions().get(lesionId) != null) { "病灶不存在" }
            val replaced = replacesCaptureId?.let {
                require(banlanOrigin != null)
                replacementTarget(it, lesionId)
            }
            val previous = replacesCaptureId?.let { database.drafts().getReplacement(it) }
            require(previous?.captureId == supersedesDraftId) { "已有可以继续的重拍草稿" }
            val savedLabels = replaced?.let { prior ->
                runCatching { JsonParser.parseString(prior.metadataJson).asJsonObject.get("banlanTag")?.asString }
                    .getOrNull()?.split('、')
            }.orEmpty()
            val previousMode = EditorDraftSnapshot.decode(previous?.editorState)?.mode?.takeIf { it.startsWith("banlan-review:") }
            val tags = previousMode?.let(::banlanReviewTags) ?: BanlanReviewTag.entries.filterTo(linkedSetOf()) { it.label in savedLabels }
            val markerGate = doctorLiveMarkerGatePassed && !referenceOnly && !deviceModel.startsWith("相册导入")
            val editor = if (previousMode != null || tags.isNotEmpty()) {
                EditorDraftSnapshot(mode = banlanReviewMode(photoOnly = false, tags = tags), doctorLiveMarkerGatePassed = markerGate)
            } else EditorDraftSnapshot(doctorLiveMarkerGatePassed = true).takeIf { markerGate }
            CaptureDraftEntity(
                previous?.captureId ?: UUID.randomUUID().toString(), lesionId, file.path, deviceModel,
                System.currentTimeMillis(),
                editorState = editor?.encode(),
                referenceOnly = referenceOnly, qualityNote = qualityNote, banlanOrigin = banlanOrigin,
                replacesCaptureId = replacesCaptureId,
            ).also {
                database.drafts().upsert(it)
                if (previous != null) queuePhotoCleanup(previous.imagePath)
            }
        }
        if (supersedesDraftId != null) withContext(NonCancellable) { cleanRetakePhotos() }
        draft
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

    /** 消费版保存标签和结果，不创建上传任务。 */
    internal suspend fun saveBanlan(
        id: String, calibration: CalibrationInfo? = null, analysis: AnalysisResult? = null,
        annotation: LesionAnnotation? = null, tag: String? = null,
        resumed: Boolean = false, patchBatch: String? = null, appearanceReason: String? = null,
    ): CaptureRecord = finish(id, enqueueUpload = false) {
        it.banlanRecord(calibration, analysis, annotation, tag, resumed, patchBatch, appearanceReason)
    }.toDomain()

    private suspend fun replacementTarget(id: String, lesionId: String): CaptureEntity {
        val prior = requireNotNull(database.captures().get(id)) { "原记录已删除" }
        require(prior.lesionId == lesionId && prior.assetKind !in setOf("MSI", "PHONE_MSI") && !prior.toDomain().isStandardClinicCapture()) { "原记录已变更，不能替换" }
        return prior
    }

    /** 新照片沿用被替换记录的 ID，事务提交后才清理旧照片。 */
    private suspend fun finish(id: String, enqueueUpload: Boolean = true, record: (CaptureDraftEntity) -> CaptureEntity): CaptureEntity = withContext(Dispatchers.IO) {
        val (saved, replaced) = database.withTransaction {
            val draft = requireNotNull(database.drafts().get(id)) { "草稿不存在或已完成" }
            require(database.lesions().get(draft.lesionId) != null) { "病灶不存在" }
            require(capturePhotoFile(capturesDirectory, draft.imagePath).isFile) { "原图不存在" }
            val replaced = draft.replacesCaptureId?.let {
                require(!enqueueUpload)
                replacementTarget(it, draft.lesionId)
            }
            val archived = record(draft).let { if (replaced == null) it else it.copy(id = replaced.id) }
            database.captures().upsert(archived)
            if (enqueueUpload) database.uploads().upsert(
                UploadTaskEntity("upload-${draft.captureId}", draft.captureId, SyncStatus.PENDING.name, 0, null))
            database.clinic().insertAudit(ClinicAudit(
                UUID.randomUUID().toString(), actorId,
                if (replaced == null) "CAPTURE_FINALIZED" else "CAPTURE_REPLACED", archived.id, System.currentTimeMillis(),
            ))
            database.drafts().delete(id)
            if (replaced != null) queuePhotoCleanup(replaced.imagePath)
            archived to (replaced != null)
        }
        if (replaced) withContext(NonCancellable) { cleanRetakePhotos() }
        saved
    }

    /** 和替换记录一起提交待清理路径，进程重启后仍可再次清理。 */
    private suspend fun queuePhotoCleanup(path: String) {
        database.sync().saveValue(SyncValueEntity(PHOTO_CLEANUP_PREFIX + UUID.randomUUID(), path))
    }

    internal suspend fun cleanRetakePhotos() = withContext(Dispatchers.IO) {
        try {
            database.sync().values(PHOTO_CLEANUP_PREFIX).forEach { pending ->
                database.withTransaction {
                    if (cleanUnreferencedPhoto(pending.value)) database.sync().deleteValue(pending.key)
                }
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // 保留待清理路径，下次启动或重拍完成时继续。
        }
    }

    /** 删除草稿后重新核对全部引用，仅清理不再使用的原图。 */
    suspend fun discard(id: String): Unit = withContext(Dispatchers.IO) {
        val path = database.withTransaction {
            database.drafts().get(id)?.also { database.drafts().delete(id) }?.imagePath
        } ?: return@withContext
        // 删除已提交后再清理文件；清理时重新检查引用并锁定写事务，避免并发保存使用同一照片。
        check(cleanUnreferencedPhoto(path)) { "草稿已删除，但照片清理失败" }
    }

    private suspend fun cleanUnreferencedPhoto(path: String): Boolean =
        database.withTransaction {
            val references = database.captures().imagePaths() + database.drafts().imagePaths() +
                com.example.vitiligo.data.sync.ConflictBackups(database).imagePaths()
            deleteUnreferencedCapturePhoto(capturesDirectory, path, references)
        }

    private companion object {
        const val PHOTO_CLEANUP_PREFIX = "local:obsolete-capture-photo:"
    }
}

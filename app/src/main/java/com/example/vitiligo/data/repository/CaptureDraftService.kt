package com.example.vitiligo.data.repository

import androidx.room.withTransaction
import com.example.vitiligo.data.local.*
import com.example.vitiligo.domain.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** 草稿、历史和上传队列的唯一事务边界；界面直接观察持久化草稿。 */
class CaptureDraftService(private val database: VitiligoDatabase, private val capturesDirectory: File) {
    fun observeAll(): Flow<List<CaptureDraftEntity>> = database.drafts().observeAll()

    suspend fun get(id: String): CaptureDraftEntity? = database.drafts().get(id)

    suspend fun latestForLesion(lesionId: String): CaptureDraftEntity? = database.drafts().getForLesion(lesionId)

    suspend fun create(
        lesionId: String,
        path: String,
        deviceModel: String,
        referenceOnly: Boolean = false,
        qualityNote: String? = null,
    ): CaptureDraftEntity = withContext(Dispatchers.IO) {
        database.withTransaction {
            val file = capturePhotoFile(capturesDirectory, path)
            require(file.isFile) { "原图不存在或不是普通文件" }
            require(database.lesions().get(lesionId) != null) { "病灶不存在" }
            CaptureDraftEntity(
                UUID.randomUUID().toString(), lesionId, file.path, deviceModel,
                System.currentTimeMillis(), referenceOnly = referenceOnly, qualityNote = qualityNote,
            ).also { database.drafts().upsert(it) }
        }
    }

    suspend fun saveEditor(id: String, state: String) {
        database.withTransaction {
            requireNotNull(database.drafts().get(id)) { "草稿不存在或已完成" }
            database.drafts().updateEditor(id, state)
        }
    }

    suspend fun complete(id: String, calibration: CalibrationInfo, analysis: AnalysisResult, annotation: LesionAnnotation) {
        finish(id) { it.completedRecord(calibration, analysis, annotation) }
    }

    suspend fun savePhotoOnly(id: String) {
        finish(id) { it.photoOnlyRecord() }
    }

    private suspend fun finish(id: String, record: (CaptureDraftEntity) -> CaptureEntity) = withContext(Dispatchers.IO) {
        database.withTransaction {
            val draft = requireNotNull(database.drafts().get(id)) { "草稿不存在或已完成" }
            require(database.lesions().get(draft.lesionId) != null) { "病灶不存在" }
            require(capturePhotoFile(capturesDirectory, draft.imagePath).isFile) { "原图不存在" }
            database.captures().upsert(record(draft))
            database.uploads().upsert(UploadTaskEntity("upload-${draft.captureId}", draft.captureId, SyncStatus.PENDING.name, 0, null))
            database.drafts().delete(id)
        }
    }

    suspend fun discard(id: String): Unit = withContext(Dispatchers.IO) {
        val path = database.withTransaction {
            database.drafts().get(id)?.also { database.drafts().delete(id) }?.imagePath
        } ?: return@withContext
        // 删除已提交后再清理文件；清理时重新检查引用并锁定写事务，避免并发保存使用同一照片。
        database.withTransaction {
            val references = database.captures().imagePaths() + database.drafts().imagePaths()
            check(deleteUnreferencedCapturePhoto(capturesDirectory, path, references)) { "草稿已删除，但照片清理失败" }
        }
    }
}

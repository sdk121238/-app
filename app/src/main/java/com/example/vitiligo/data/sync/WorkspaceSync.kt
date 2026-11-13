package com.example.vitiligo.data.sync

import android.graphics.BitmapFactory
import androidx.room.withTransaction
import com.example.vitiligo.data.local.*
import com.example.vitiligo.data.remote.*
import com.example.vitiligo.domain.model.*
import com.google.gson.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.UUID

data class SyncProgress(val busy: Boolean = false, val message: String = "尚未同步", val failed: Boolean = false)

/** 工作区同步用例：先按父子顺序上传，再读完整快照/增量；所有本地确认与游标均事务提交。 */
class WorkspaceSync(private val db: VitiligoDatabase, private val directory: File,
    private val api: ApiExecutor, private val checkSession: () -> Unit) {
    private val mutex = Mutex()
    private val mutable = MutableStateFlow(SyncProgress())
    val progress = mutable.asStateFlow()
    private val activeCapture = MutableStateFlow<String?>(null)
    internal val uploadingCaptureId = activeCapture.asStateFlow()
    private val service = P0Service(api)
    private val dao get() = db.sync()
    private val backups = ConflictBackups(db)
    private val pendingIssues = mutableListOf<String>()
    private var backgroundRun = false
    private var retryInBackground = false
    private var workspaceFailure: UploadFailure? = null
    private var captureFailure: Exception? = null
    /** 列出本工作区保留的可恢复冲突备份。 */
    suspend fun conflicts(): List<ConflictSummary> = backups.list()
    internal val conflictBackups = db.sync().observeConflictBackups().distinctUntilChanged().map { backups.list() }
    /** 串行核对会话并将备份恢复为独立病例。 */
    suspend fun restoreConflict(key: String): String = mutex.withLock { checkSession(); backups.restore(key) }

    /** 串行执行上传与拉取，发布进度并在游标失效时重新获取快照。 */
    suspend fun synchronize() { runSync() }

    internal suspend fun retryUpload(captureId: String) { runSync(retryCaptureId = captureId) }

    /** The OS retries transient failures using the same persisted requests and upload sessions. */
    internal suspend fun synchronizeInBackground(): Boolean = runSync(automatic = true)

    private suspend fun runSync(automatic: Boolean = false, retryCaptureId: String? = null): Boolean = mutex.withLock {
        mutable.value = SyncProgress(true, "正在连接服务器…")
        pendingIssues.clear()
        backgroundRun = automatic
        retryInBackground = false
        workspaceFailure = null
        captureFailure = null
        try {
            checkSession()
            val capabilities = service.capabilities()
            if (capabilities["acceptedMimeTypes"].asJsonArray.none { it.asString == "image/png" })
                throw UploadProblem(UploadFailure.UNAVAILABLE, "服务器尚未开放图片上传")
            push(retryCaptureId)
            if (retryCaptureId == null) {
                mutable.value = SyncProgress(true, "正在拉取病例与历史图片…")
                try { pull() } catch (error: BackendException) {
                    if (error.status != 410 || error.code != "SYNC_RESET_REQUIRED") throw error
                    dao.deleteValue("cursor"); dao.clearValues("snapshot:"); pull()
                }
            }
            val success = if (retryCaptureId == null) "同步完成，病例、照片和分析结果已与服务器对齐" else "已完成本次上传"
            mutable.value = if(pendingIssues.isEmpty()) SyncProgress(message = success)
                else SyncProgress(message = "其余数据已同步；${pendingIssues.size}项需处理：${pendingIssues.first()}", failed = true)
        } catch (error: CancellationException) {
            mutable.value = SyncProgress(message = "同步已中断，已保存的任务下次继续"); throw error
        } catch (error: Exception) {
            val reason = UploadFailure.from(error)
            if (error !== captureFailure) workspaceFailure = reason
            retryInBackground = retryInBackground || reason.automaticRetry
            val diagnostic = if (error is BackendException) "（${error.status}/${error.code}${error.requestId?.let { "，请求ID：$it" }.orEmpty()}）" else ""
            mutable.value = SyncProgress(message = (error.message ?: "同步失败，请重试") + diagnostic, failed = true)
        } finally {
            backgroundRun = false
            captureFailure = null
        }
        try { checkSession() } catch (_: IllegalStateException) { return@withLock false }
        val reason = workspaceFailure
        if (reason != null) dao.saveValue(SyncValueEntity("sync-attention", reason.name))
        else if (retryCaptureId == null) db.withTransaction {
            dao.deleteValue("sync-attention")
            if (!mutable.value.failed) {
                val summary = dao.syncSummary()
                if (summary.pending == 0 && summary.attention == 0) {
                    dao.saveValue(SyncValueEntity("sync-last-success", System.currentTimeMillis().toString()))
                }
            }
        }
        retryInBackground
    }

    /** 修改请求在发出之前持久化；未知结果只重放相同正文，确定的4xx由用户下次手动重试换键。 */
    private suspend fun write(key: String, method: String, path: String, body: JsonObject? = null, etag: String? = null): ApiResponse {
        checkSession()
        val old = dao.operation(key)
        // A definite rejection may be retried by the user, or after the data is edited.
        if (backgroundRun && old?.errorCode != null && old.errorCode !in listOf("UPLOAD_EXPIRED", "FILE_NOT_READY") &&
            old.method == method && old.path == path && old.etag == etag && SyncRules.sameBody(old.body, body?.toString())) {
            throw UploadProblem(UploadFailure.INVALID_RECORD, "服务器未接受此记录，请检查资料后重试")
        }
        val changed = old != null && old.errorCode == null &&
            (old.method != method || old.path != path || !SyncRules.sameBody(old.body, body?.toString()) || old.etag != etag)
        val op = old?.takeIf { it.errorCode == null } ?: SyncOperationEntity(key, method, path, body?.toString(),
            if (method == "POST") UUID.randomUUID().toString() else null, etag).also { dao.saveOperation(it) }
        try {
            val response = api.request(op.method, op.path, op.body?.let(JsonParser::parseString), op.idempotencyKey, op.etag)
            checkSession()
            if (changed) {
                // 原请求结果未知时先完成原请求；当前新编辑保持本地，下一轮依据已确认版本再提交。
                val kind = key.substringBefore(':')
                if (kind in listOf("PATIENT", "LESION", "CAPTURE") && response.body?.isJsonObject == true) db.withTransaction {
                    saveRemote(kind, response.body.asJsonObject); dao.deleteOperation(key)
                }
                throw UploadProblem(UploadFailure.TEMPORARY, "上次请求已确认，更新后的本地编辑将在下次同步提交")
            }
            return response
        } catch (error: BackendException) {
            if (error.status == 412 && op.method == "PATCH") {
                val current = service.get(op.path)
                if (patchSatisfied(current, requireNotNull(JsonParser.parseString(op.body)).asJsonObject)) {
                    return ApiResponse(current, quoted(current["revision"].asLong))
                }
            }
            if (error.status in 400..499 && error.status !in listOf(401, 408, 429)) dao.saveOperation(op.copy(errorCode = error.code))
            throw error
        }
    }

    /** 递归检查当前资源是否已满足补丁，识别请求成功但响应丢失的情况。 */
    private fun patchSatisfied(current: JsonObject, patch: JsonObject): Boolean = patch.entrySet().all { (key, value) ->
        val existing = current[key]
        when {
            value.isJsonNull -> existing == null || existing.isJsonNull
            value.isJsonObject -> existing?.isJsonObject == true && patchSatisfied(existing.asJsonObject, value.asJsonObject)
            else -> existing == value
        }
    }

    /** 单条业务拒绝不阻塞其余病例拉取；真正冲突先备份本地，再接收当前服务器版本。 */
    private suspend fun handleWriteFailure(kind: String, id: String, error: Exception) {
        checkSession()
        if (error is BackendException && (error.status in listOf(0, 401, 408, 429) || error.status >= 500)) throw error
        val baseline = dao.resource("$kind:$id")
        if (baseline != null && error is BackendException && error.status in listOf(404, 412)) {
            val path = when(kind) { "PATIENT" -> "/patients/$id"; "LESION" -> "/lesions/$id"; else -> "/captures/$id" }
            val latest = try { service.get(path) } catch (missing: BackendException) { if(missing.status != 404) throw missing; null }
            db.withTransaction {
                backups.save(kind, id, "服务器版本已变更，本机版本已单独备份")
                if (latest == null) removeRemote(kind, id, preserve = false)
                else {
                    saveRemote(kind, latest)
                    when(kind) {
                        "PATIENT" -> db.patients().upsert(P0Mapping.patient(latest).toEntity())
                        "LESION" -> db.lesions().upsert(P0Mapping.lesion(latest).toEntity())
                        "CAPTURE" -> db.captures().get(id)?.let {
                            db.captures().upsert(P0Mapping.capture(latest, it.imagePath).toEntity())
                            db.uploads().markUploaded("upload-$id")
                        }
                    }
                }
                dao.deleteOperation("$kind:$id")
            }
            pendingIssues.add("版本冲突已保留本地备份，请在下方恢复为独立病例")
        } else {
            val reason = UploadFailure.from(error)
            retryInBackground = retryInBackground || reason.automaticRetry
            if (kind != "CAPTURE" || error !== captureFailure) workspaceFailure = reason
            pendingIssues.add((error.message ?: "部分记录未上传") + if(error is BackendException) "（${error.code}${error.requestId?.let { "，请求ID：$it" }.orEmpty()}）" else "")
        }
    }

    /** 按患者、病灶和采集的依赖顺序提交本地修改并确认上传队列。 */
    private suspend fun push(retryCaptureId: String?) {
        for (patient in db.patients().all()) {
          try {
            checkSession()
            val key = "PATIENT:${patient.id}"
            val remote = dao.resource(key)?.json?.let { JsonParser.parseString(it).asJsonObject }
            val desired = P0Mapping.patientCreate(patient.toDomain())
            val patch = remote?.let { P0Mapping.patientPatch(patient.toDomain(), it) }
            if (remote == null || requireNotNull(patch).size() > 0) {
                mutable.value = SyncProgress(true, "正在同步患者档案…")
                val response = if (remote == null) write(key, "POST", "/patients", desired)
                else write(key, "PATCH", "/patients/${patient.id}", requireNotNull(patch), quoted(remote["revision"].asLong))
                val json = requireNotNull(response.body).asJsonObject
                db.withTransaction {
                    saveRemote("PATIENT", json)
                    if (db.patients().get(patient.id) == patient) db.patients().upsert(P0Mapping.patient(json).toEntity())
                    dao.deleteOperation(key)
                }
            }
          } catch (error: CancellationException) { throw error
          } catch (error: Exception) { handleWriteFailure("PATIENT", patient.id, error) }
        }
        for (lesion in db.lesions().all()) {
          try {
            checkSession()
            if (dao.resource("PATIENT:${lesion.patientId}") == null) { pendingIssues.add("父患者尚未上传，病灶保留在本机"); continue }
            val key = "LESION:${lesion.id}"
            val remote = dao.resource(key)?.json?.let { JsonParser.parseString(it).asJsonObject }
            if (remote == null || remote["bodySite"].asString != lesion.bodySite || remote["note"].asString != lesion.note) {
                val response = if (remote == null) write(key, "POST", "/lesions", P0Mapping.lesionCreate(lesion.toDomain()))
                else write(key, "PATCH", "/lesions/${lesion.id}", JsonObject().apply {
                    addProperty("bodySite", lesion.bodySite); addProperty("note", lesion.note)
                }, quoted(remote["revision"].asLong))
                val json = requireNotNull(response.body).asJsonObject
                db.withTransaction {
                    saveRemote("LESION", json)
                    if (db.lesions().get(lesion.id) == lesion) db.lesions().upsert(P0Mapping.lesion(json).toEntity())
                    dao.deleteOperation(key)
                }
            }
          } catch (error: CancellationException) { throw error
          } catch (error: Exception) { handleWriteFailure("LESION", lesion.id, error) }
        }
        for (entity in db.captures().all()) {
            checkSession()
            if (retryCaptureId != null && entity.id != retryCaptureId) continue
            val record = entity.toDomain()
            val key = "CAPTURE:${record.id}"
            val remote = dao.resource(key)?.json?.let { JsonParser.parseString(it).asJsonObject }
            val task = dao.uploadTask(record.id)
            val parentUploaded = dao.resource("LESION:${record.lesionId}") != null
            if (backgroundRun && task?.status == "FAILED") {
                val previousFailure = UploadFailure.fromStored(task.lastError)
                if (!previousFailure.automaticRetry && !(previousFailure == UploadFailure.PARENT && parentUploaded)) continue
            }
            val pending = remote == null || record.syncStatus != SyncStatus.SYNCED || task?.status in listOf("PENDING", "UPLOADING", "FAILED")
            if (backgroundRun && !pending && File(record.imagePath).isFile) continue
            try {
                if (!parentUploaded)
                    throw UploadProblem(UploadFailure.PARENT, "父病灶尚未上传，采集保留在本机")
                if (remote != null && record.syncStatus == SyncStatus.SYNCED && !File(record.imagePath).isFile) {
                    val event = JsonObject().apply {
                        addProperty("entityType", "CAPTURE"); addProperty("entityId", record.id)
                        addProperty("revision", remote["revision"].asLong); addProperty("operation", "UPSERT"); add("payload", remote)
                    }
                    val restored = prepareImages(mutableListOf(event))[record.id]
                    db.withTransaction {
                        if (restored == null) removeRemote("CAPTURE", record.id)
                        else if(db.captures().get(record.id) == entity) db.captures().upsert(entity.copy(imagePath = restored))
                    }
                    continue
                }
                if (pending) activeCapture.value = record.id
                val fileId = uploadImage(record, remote)
                val desired = P0Mapping.captureCreate(record, fileId)
                val previous = remote?.let { P0Mapping.captureCreate(P0Mapping.capture(it, record.imagePath), it["imageFileId"].asString) }
                if (previous == null || previous != desired) {
                    mutable.value = SyncProgress(true, "正在保存采集和分析结果…")
                    val response = if (remote == null) write(key, "POST", "/captures", desired)
                    else {
                        require(fileId == remote["imageFileId"].asString) { "当前后端不允许替换已归档图片，请保存为新的采集记录" }
                        val patch = JsonObject().apply {
                            listOf("qualityNote", "calibration", "analysis", "annotation", "metadata").forEach { add(it, desired[it]) }
                        }
                        write(key, "PATCH", "/captures/${record.id}", patch, quoted(remote["revision"].asLong))
                    }
                    val json = requireNotNull(response.body).asJsonObject
                    db.withTransaction {
                        saveRemote("CAPTURE", json)
                        if (db.captures().get(record.id) == entity) {
                            db.captures().upsert(P0Mapping.capture(json, record.imagePath).toEntity())
                            db.uploads().markUploaded("upload-${record.id}")
                        }
                        dao.deleteOperation(key)
                    }
                } else db.withTransaction {
                    if (db.captures().get(record.id) == entity) {
                        db.captures().upsert(entity.copy(syncStatus = SyncStatus.SYNCED.name))
                        db.uploads().markUploaded("upload-${record.id}")
                    }
                }
            } catch (error: CancellationException) { throw error
            } catch (error: Exception) {
                checkSession()
                val reason = UploadFailure.from(error)
                retryInBackground = retryInBackground || reason.automaticRetry
                if (pending) db.withTransaction {
                    captureFailure = error
                    val id = "upload-${record.id}"
                    dao.ensureUploadTask(UploadTaskEntity(id, record.id, "PENDING", 0, null))
                    db.uploads().markFailed(id, reason.name)
                }
                handleWriteFailure("CAPTURE", record.id, error)
            } finally {
                activeCapture.value = null
            }
        }
    }

    /** 不改变图像编码或EXIF；声明参数及SHA均对应实际PUT字节。 */
    private suspend fun uploadImage(record: CaptureRecord, remote: JsonObject?): String = withContext(Dispatchers.IO) {
        val image = File(record.imagePath)
        if (!image.isFile && remote != null && record.syncStatus == SyncStatus.SYNCED) return@withContext remote["imageFileId"].asString
        if (!image.isFile) throw UploadProblem(UploadFailure.MISSING_IMAGE, "本机原图缺失，无法上传")
        val hash = SyncRules.sha256(image)
        val hashKey = "image-hash:${record.id}"
        val fileKey = "image-file:${record.id}"
        if (dao.value(hashKey)?.value == hash) dao.value(fileKey)?.value?.let { return@withContext it }
        // 首次拉取后的文件哈希已经被验证，可以安全沿用服务器文件引用。
        if (record.syncStatus == SyncStatus.SYNCED && remote != null && dao.value(hashKey)?.value == hash)
            return@withContext remote["imageFileId"].asString
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(image.path, bounds)
        if (bounds.outWidth !in 1..20000 || bounds.outHeight !in 1..20000 || bounds.outWidth.toLong() * bounds.outHeight > 40_000_000L)
            throw UploadProblem(UploadFailure.INVALID_IMAGE, "图片尺寸超出服务器范围")
        val mime = bounds.outMimeType
        if (mime !in listOf("image/jpeg", "image/png") || image.length() !in 1..104857600)
            throw UploadProblem(UploadFailure.INVALID_IMAGE, "服务器仅支持100MiB以内JPEG/PNG图片")
        val patientId = requireNotNull(db.lesions().get(record.lesionId)).patientId
        val sessionKey = "upload:${record.id}:$hash"
        var upload = dao.value(sessionKey)?.value?.let { JsonParser.parseString(it).asJsonObject }
        if (upload == null) {
            val body = JsonObject().apply {
                addProperty("patientId", patientId); addProperty("sizeBytes", image.length()); addProperty("sha256", hash)
                addProperty("mimeType", mime); addProperty("width", bounds.outWidth); addProperty("height", bounds.outHeight); addProperty("strategy", "SINGLE")
            }
            upload = requireNotNull(write(sessionKey, "POST", "/file-uploads", body).body).asJsonObject
            db.withTransaction { dao.saveValue(SyncValueEntity(sessionKey, upload.toString())); dao.deleteOperation(sessionKey) }
        } else {
            try { upload = service.upload(upload["id"].asString) } catch (error: BackendException) {
                if (error.status == 410) { dao.deleteValue(sessionKey); dao.deleteOperation("complete:$sessionKey") }
                throw error
            }
        }
        val active = requireNotNull(upload)
        val id = active["id"].asString
        if (active["state"].asString != "READY") {
            if (active["state"].asString == "ABORTED") {
                dao.deleteValue(sessionKey)
                dao.deleteOperation("complete:$sessionKey")
                throw UploadProblem(UploadFailure.TEMPORARY, "上传会话已中止，请重新同步")
            }
            mutable.value = SyncProgress(true, "正在上传原始图片…")
            val signature = service.renewUpload(id, UUID.randomUUID().toString())
            checkSession()
            api.putSigned(signature["url"].asString, signature["requiredHeaders"].asJsonObject.entrySet().associate { it.key to it.value.asString }, image)
            checkSession()
        }
        val completed = if (active["state"].asString == "READY") service.get("/files/${active["fileId"].asString}")
        else requireNotNull(write("complete:$sessionKey", "POST", "/file-uploads/$id/complete", JsonObject()).body).asJsonObject
        if (completed["state"].asString != "READY")
            throw UploadProblem(UploadFailure.TEMPORARY, "服务器尚未确认图片，请重试")
        val fileId = completed["id"].asString
        db.withTransaction {
            dao.saveValue(SyncValueEntity(hashKey, hash)); dao.saveValue(SyncValueEntity(fileKey, fileId))
            dao.deleteOperation("complete:$sessionKey")
        }
        fileId
    }

    /** 快照中途失败不更换游标；全部页及文件就绪后才一次性替换已同步集合。 */
    private suspend fun pull() {
        val cursor = dao.value("cursor")?.value
        if (cursor == null) {
            dao.clearValues("snapshot:")
            val snapshot = service.createSnapshot(UUID.randomUUID().toString())
            var token: String? = null
            var finalCursor: String
            val seenTokens = mutableSetOf<String>()
            while (true) {
                checkSession()
                val page = service.snapshot(snapshot["id"].asString, token)
                for (item in page["items"].asJsonArray) {
                    val change = item.asJsonObject
                    dao.saveValue(SyncValueEntity("snapshot:${change["entityType"].asString}:${change["entityId"].asString}", change.toString()))
                }
                token = page["nextPageToken"]?.takeUnless { it.isJsonNull }?.asString
                if (token == null) { finalCursor = SyncRules.nextCursor(page); break }
                check(seenTokens.add(token)) { "服务器分页游标重复，已停止同步" }
            }
            val changes = normalizedChanges(dao.values("snapshot:").map { JsonParser.parseString(it.value).asJsonObject }).toMutableList()
            val downloaded = prepareImages(changes)
            checkSession()
            db.withTransaction {
                val keys = changes.map { "${it["entityType"].asString}:${it["entityId"].asString}" }.toSet()
                // 服务端不再可见的旧记录从本工作区撤去；未上传的新记录保留。
                for (old in dao.resources()) if (old.key !in keys) removeRemote(old.kind, old.resourceId)
                applyChanges(changes, downloaded)
                dao.saveValue(SyncValueEntity("cursor", finalCursor)); dao.clearValues("snapshot:")
            }
        } else {
            var next: String = cursor
            val seen = mutableSetOf<String>()
            while (true) {
                checkSession()
                val page = service.changes(next)
                val changes = normalizedChanges(page["items"].asJsonArray.map { it.asJsonObject }).toMutableList()
                val downloaded = prepareImages(changes)
                val updatedCursor = SyncRules.nextCursor(page)
                checkSession()
                db.withTransaction { applyChanges(changes, downloaded); dao.saveValue(SyncValueEntity("cursor", updatedCursor)) }
                if (!page["hasMore"].asBoolean) break
                check(seen.add(updatedCursor)) { "服务器增量游标重复，已停止同步" }; next = updatedCursor
            }
        }
    }

    /** 已级联删除的子项不再取图；先归并页内同一资源，最后按父子依赖写入。 */
    private fun normalizedChanges(changes: List<JsonObject>): List<JsonObject> {
        val latest = SyncRules.latestChanges(changes)
        val deletedPatients = latest.filter { it["entityType"].asString == "PATIENT" && it["operation"].asString == "DELETE" }.map { it["entityId"].asString }.toSet()
        val deletedLesions = latest.filter { it["entityType"].asString == "LESION" &&
            (it["operation"].asString == "DELETE" || it["payload"]?.takeUnless { p -> p.isJsonNull }?.asJsonObject?.get("patientId")?.asString in deletedPatients)
        }.map { it["entityId"].asString }.toSet()
        return latest.map { change ->
            if (change["operation"].asString != "UPSERT") change else {
                val payload = change["payload"].asJsonObject
                val removed = when(change["entityType"].asString) {
                    "LESION" -> payload["patientId"].asString in deletedPatients
                    "CAPTURE" -> payload["lesionId"].asString in deletedLesions
                    else -> false
                }
                if (removed) change.deepCopy().apply { addProperty("operation", "DELETE"); add("payload", JsonNull.INSTANCE) } else change
            }
        }
    }

    /** 下载并校验变更所需原图，将已不可见图片对应的变更转为删除。 */
    private suspend fun prepareImages(changes: MutableList<JsonObject>): Map<String, String> = withContext(Dispatchers.IO) {
        val result = mutableMapOf<String, String>()
        directory.mkdirs()
        for (change in changes) {
            if (change["entityType"].asString != "CAPTURE" || change["operation"].asString != "UPSERT") continue
            val json = change["payload"].asJsonObject
            val fileId = json["imageFileId"].asString
            require(runCatching { UUID.fromString(fileId) }.isSuccess) { "服务器文件ID不合法" }
            val destination = File(directory, "remote-$fileId.img")
            val metadata = try { service.downloadUrl(fileId) } catch (error: BackendException) {
                if (error.status != 404) throw error
                // 变更日志中的旧UPSERT可能已被后续删除，当前图片不可见时按撤去可见性处理。
                change.addProperty("operation", "DELETE"); change.add("payload", JsonNull.INSTANCE); continue
            }
            val expectedSize = metadata["sizeBytes"].asLong
            val expectedHash = metadata["sha256"].asString
            if (!destination.isFile || runCatching { SyncRules.verifyFile(destination, expectedSize, expectedHash) }.isFailure) {
                val temporary = File.createTempFile("download-", ".part", directory)
                try {
                    api.downloadSigned(metadata["url"].asString, temporary)
                    checkSession(); SyncRules.verifyFile(temporary, expectedSize, expectedHash)
                    java.nio.file.Files.move(temporary.toPath(), destination.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                } catch (error: BackendException) {
                    if (error.status != 404) throw error
                    change.addProperty("operation", "DELETE"); change.add("payload", JsonNull.INSTANCE); continue
                } finally { temporary.delete() }
            }
            result[json["id"].asString] = destination.path
        }
        result
    }

    /** 按父子依赖应用远端版本，覆盖本地修改前先保存冲突备份。 */
    private suspend fun applyChanges(changes: List<JsonObject>, images: Map<String, String>) {
        val order = mapOf("PATIENT" to 0, "LESION" to 1, "CAPTURE" to 2)
        for (change in changes.sortedBy { if(it["operation"].asString == "DELETE") 10 - (order[it["entityType"].asString] ?: 0) else order[it["entityType"].asString] ?: 99 }) {
            val kind = change["entityType"].asString
            val id = change["entityId"].asString
            val previous = dao.resource("$kind:$id")
            val revision = change["revision"].asLong
            if (previous != null && revision <= previous.revision) continue
            if (change["operation"].asString == "DELETE") { removeRemote(kind, id); continue }
            require(change["operation"].asString == "UPSERT") { "未知同步操作" }
            val json = change["payload"].asJsonObject
            // 拉取期间又发生本地编辑时，先保存可恢复备份，再接收服务器版本并推进该页游标。
            if (isDirty(kind, id, previous?.json)) {
                backups.save(kind, id, "同步时发现本地修改，已保存可恢复的独立备份")
                pendingIssues.add("本地修改与云端冲突，已单独备份")
            }
            when (kind) {
                "PATIENT" -> db.patients().upsert(P0Mapping.patient(json).toEntity())
                "LESION" -> { require(db.patients().get(json["patientId"].asString) != null) { "同步缺少父患者" }; db.lesions().upsert(P0Mapping.lesion(json).toEntity()) }
                "CAPTURE" -> {
                    require(db.lesions().get(json["lesionId"].asString) != null) { "同步缺少父病灶" }
                    val path = requireNotNull(images[id])
                    db.captures().upsert(P0Mapping.capture(json, path).toEntity())
                    dao.saveValue(SyncValueEntity("image-file:$id", json["imageFileId"].asString))
                    dao.saveValue(SyncValueEntity("image-hash:$id", SyncRules.sha256(File(path))))
                    db.uploads().markUploaded("upload-$id")
                }
                else -> error("未知同步实体")
            }
            saveRemote(kind, json)
        }
    }

    /** 对照远端基线或同步状态判断本地记录是否还有未提交修改。 */
    private suspend fun isDirty(kind: String, id: String, previous: String?): Boolean {
        val old = previous?.let { JsonParser.parseString(it).asJsonObject }
        return when (kind) {
            "PATIENT" -> db.patients().get(id)?.let { old == null || P0Mapping.patientPatch(it.toDomain(), old).size() > 0 } ?: false
            "LESION" -> db.lesions().get(id)?.let { old == null || it.bodySite != old["bodySite"].asString || it.note != old["note"].asString } ?: false
            "CAPTURE" -> db.captures().get(id)?.let { it.syncStatus != "SYNCED" } ?: false
            else -> false
        }
    }

    /** 保存服务器正文及原始长整型版本，作为后续同步基线。 */
    private suspend fun saveRemote(kind: String, json: JsonObject) {
        val id = json["id"].asString
        dao.saveResource(RemoteResourceEntity("$kind:$id", kind, id, json["revision"].asLong, json.toString()))
    }

    /** 删除/撤权以服务端可见性为准，连同子记录和草稿一起移出视图；照片不越界删除。 */
    private suspend fun removeRemote(kind: String, id: String, preserve: Boolean = true) {
        if (preserve && hasUnsentWork(kind, id)) {
            backups.save(kind, id, "服务器已删除关联记录，未上传内容及草稿已备份")
            pendingIssues.add("远端删除涉及未完成内容，请从本地备份恢复")
        }
        when (kind) {
            "PATIENT" -> {
                val lesionIds = db.lesions().all().filter { it.patientId == id }.map { it.id }.toSet()
                for (capture in db.captures().all().filter { it.lesionId in lesionIds }) { dao.deleteResource("CAPTURE:${capture.id}"); dao.deleteOperation("CAPTURE:${capture.id}") }
                lesionIds.forEach { dao.deleteResource("LESION:$it"); dao.deleteOperation("LESION:$it") }
                db.patients().deletePatientTasks(id); db.patients().deletePatientDrafts(id)
                db.clinic().deletePatientData(id)
                db.patients().deletePatientCaptures(id); db.patients().deletePatientLesions(id); db.patients().deletePatient(id)
            }
            "LESION" -> {
                for (capture in db.captures().all().filter { it.lesionId == id }) {
                    db.captures().delete(capture.id); dao.deleteResource("CAPTURE:${capture.id}")
                }
                for (draft in db.drafts().observeAll().first().filter { it.lesionId == id }) db.drafts().delete(draft.captureId)
                db.lesions().delete(id)
            }
            "CAPTURE" -> db.captures().delete(id)
        }
        dao.deleteResource("$kind:$id"); dao.deleteOperation("$kind:$id")
        if(kind == "CAPTURE") { dao.deleteValue("image-file:$id"); dao.deleteValue("image-hash:$id") }
    }

    /** 检查目标及子记录是否含未提交编辑、采集或草稿。 */
    private suspend fun hasUnsentWork(kind: String, id: String): Boolean {
        val lesions = db.lesions().all().filter { (kind == "PATIENT" && it.patientId == id) || (kind == "LESION" && it.id == id) }
        val lesionIds = lesions.map { it.id }.toSet()
        if (db.drafts().observeAll().first().any { it.lesionId in lesionIds }) return true
        for (lesion in lesions) if (isDirty("LESION", lesion.id, dao.resource("LESION:${lesion.id}")?.json)) return true
        for (capture in db.captures().all().filter { it.lesionId in lesionIds || kind == "CAPTURE" && it.id == id })
            if (capture.syncStatus != "SYNCED") return true
        return isDirty(kind, id, dao.resource("$kind:$id")?.json)
    }

    /** 在线删除必须先带本资源版本提交；412错误保留本机记录，供用户比较后处理。 */
    suspend fun deletePatient(id: String, localDelete: suspend () -> Int): Int = mutex.withLock {
        checkSession()
        val resource = dao.resource("PATIENT:$id")
        if (resource != null) try { write("delete-patient:$id", "DELETE", "/patients/$id", etag = quoted(resource.revision)) }
            catch (error: BackendException) { if(error.status != 404) throw error }
        val remaining = localDelete()
        db.withTransaction { removeRemote("PATIENT", id); dao.deleteOperation("delete-patient:$id") }
        remaining
    }

    /** 为资源版本添加协议要求的引号，供条件写入使用。 */
    private fun quoted(revision: Long) = "\"$revision\""
}

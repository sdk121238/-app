package com.example.vitiligo.sync

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.vitiligo.data.local.*
import com.example.vitiligo.data.remote.ApiExecutor
import com.example.vitiligo.data.remote.ApiResponse
import com.example.vitiligo.data.remote.BackendException
import com.example.vitiligo.data.sync.WorkspaceSync
import com.example.vitiligo.domain.model.CaptureRecord
import com.example.vitiligo.domain.model.Lesion
import com.example.vitiligo.domain.model.Patient
import com.example.vitiligo.domain.model.SyncStatus
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 真 Room 6、真 PNG 和真实文件读写；只替换网络边界，不模拟 DAO/事务/Bitmap。 */
@RunWith(AndroidJUnit4::class)
class WorkspaceSyncDeviceTest {
    private lateinit var db: VitiligoDatabase
    private lateinit var directory: File
    private lateinit var source: File
    private lateinit var backend: Backend
    private lateinit var sync: WorkspaceSync

    /** 创建独立 Room 数据库、原始 PNG 及网络替身，隔离每个同步用例。 */
    @Before fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(context, VitiligoDatabase::class.java).build()
        directory = File(context.cacheDir, "workspace-sync-test-${UUID.randomUUID()}")
        check(directory.mkdirs())
        source = File(directory, "original.png")
        val bitmap = Bitmap.createBitmap(20, 12, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.rgb(45, 90, 135))
            source.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }
        backend = Backend(source.readBytes())
        sync = WorkspaceSync(db, directory, backend) {}
    }

    /** 关闭测试数据库并清理本用例缓存目录，释放设备资源。 */
    @After fun tearDown() {
        db.close()
        // 仅清理本测试生成的随机缓存目录，不接触工作区照片。
        directory.deleteRecursively()
    }

    /** 验证新采集先上传原始字节并完成文件，再创建采集和读取快照。 */
    @Test fun freshRecordsUploadOriginalBytesCompleteBeforeCaptureThenReadSnapshot() = runBlocking {
        seedLocal()
        sync.synchronize()
        assertSucceeded()
        assertEquals(listOf(
            "GET /system/capabilities", "POST /patients", "POST /lesions", "POST /file-uploads",
            "POST /file-uploads/$UPLOAD/sign-single", "PUT signed-upload",
            "POST /file-uploads/$UPLOAD/complete", "POST /captures", "POST /sync/snapshots",
            "GET /sync/snapshots/$SNAPSHOT", "GET /sync/snapshots/$SNAPSHOT?pageToken=page%2B2%2F%3D",
            "POST /files/$FILE/download-url", "GET signed-download",
        ), backend.events)
        assertArrayEquals(source.readBytes(), backend.uploadedBytes)
        val upload = backend.calls.single { it.path == "/file-uploads" }.body!!.asJsonObject
        assertEquals(digest(source.readBytes()), upload["sha256"].asString)
        assertEquals(source.length(), upload["sizeBytes"].asLong)
        assertEquals(20, upload["width"].asInt)
        assertEquals(12, upload["height"].asInt)
        assertEquals("image/png", upload["mimeType"].asString)
        val capture = backend.calls.single { it.path == "/captures" }.body!!.asJsonObject
        assertEquals(FILE, capture["imageFileId"].asString)
        assertTrue(capture["referenceOnly"].isJsonNull)
        assertTrue(capture["analysis"].isJsonNull)
        assertFalse(capture.has("imagePath"))
        assertFalse(capture.toString().contains(directory.path))
        assertNotNull(db.patients().get(PATIENT))
        assertNotNull(db.lesions().get(LESION))
        assertEquals(SyncStatus.SYNCED, db.captures().get(CAPTURE)!!.toDomain().syncStatus)
        assertNull(db.captures().get(CAPTURE)!!.toDomain().analysis)
        assertEquals("snapshot+cursor/=", db.sync().value("cursor")!!.value)
        assertEquals(FILE, db.sync().value("image-file:$CAPTURE")!!.value)
        assertEquals(3, db.sync().resources().size)
        assertTrue(db.sync().values("snapshot:").isEmpty())
        assertEquals(0L, count("sync_operations"))
        assertEquals(1L, count("upload_tasks", "status = 'SYNCED' AND lastError IS NULL"))
        assertArrayEquals(source.readBytes(), File(directory, "remote-$FILE.img").readBytes())
    }

    /** 验证患者新增字段往返一致，显式清空后不产生重复写入。 */
    @Test fun patientApi11FieldsRoundTripAndExplicitClearsDoNotCauseRepeatedWrites() = runBlocking {
        val patient = Patient(PATIENT, "设备测试患者", createdAt = TIME,
            phoneNumber = "+8613800000000", gender = "FEMALE", birthYearMonth = "1990-06",
            attendingDoctorId = DOCTOR)
        db.patients().upsert(patient.toEntity())
        // 独立声明接口预期，禁止使用生产映射生成期望正文。
        backend.expectedPatientCreate = json("""{"id":"$PATIENT","name":"设备测试患者","birthDate":null,"phoneNumber":"+8613800000000","gender":"FEMALE","birthYearMonth":"1990-06","attendingDoctorId":"$DOCTOR","clientCreatedAt":$TIME}""")
        sync.synchronize()
        assertSucceeded()
        assertEquals(patient.toEntity(), db.patients().get(PATIENT))
        val create = backend.calls.single { it.method == "POST" && it.path == "/patients" }
        assertEquals(backend.expectedPatientCreate, create.body)
        assertFalse(create.body!!.asJsonObject.has("age"))
        assertFalse(create.body.asJsonObject.has("attendingDoctor"))
        val baseline = json(db.sync().resource("PATIENT:$PATIENT")!!.json)
        assertEquals("+8613800000000", baseline["phoneNumber"].asString)
        assertEquals("FEMALE", baseline["gender"].asString)
        assertEquals("1990-06", baseline["birthYearMonth"].asString)
        assertEquals(DOCTOR, baseline["attendingDoctorId"].asString)
        db.patients().upsert(db.patients().get(PATIENT)!!.copy(
            phoneNumber = null, gender = null, birthYearMonth = null, attendingDoctorId = null))
        backend.expectedPatientPatch = json("""{"phoneNumber":null,"gender":null,"birthYearMonth":null,"attendingDoctorId":null}""")
        sync = WorkspaceSync(db, directory, backend) {}
        sync.synchronize()
        assertSucceeded()
        val patch = backend.calls.single { it.method == "PATCH" && it.path == "/patients/$PATIENT" }
        assertEquals(backend.expectedPatientPatch, patch.body)
        assertEquals("\"1\"", patch.etag)
        assertEquals(patient.copy(phoneNumber = null, gender = null, birthYearMonth = null,
            attendingDoctorId = null, updatedAt = TIME + 1, version = 2).toEntity(), db.patients().get(PATIENT))
        assertEquals(2L, db.sync().resource("PATIENT:$PATIENT")!!.revision)
        assertNull(db.sync().operation("PATIENT:$PATIENT"))
        val requestCount = backend.calls.size
        sync = WorkspaceSync(db, directory, backend) {}
        sync.synchronize()
        assertSucceeded()
        assertFalse(backend.calls.drop(requestCount).any { it.method == "PATCH" || it.method == "POST" && it.path == "/patients" })
        assertEquals(1, backend.patientPatchCommits)
    }

    /** 验证分页快照按父子依赖恢复空库，并校验下载位图。 */
    @Test fun pagedSnapshotRestoresEmptyRoomWithParentOrderingAndVerifiedBitmap() = runBlocking {
        backend.seedRemote()
        sync.synchronize()
        assertSucceeded()
        // 第一页只有采集；父记录在第二页，必须读完再按依赖顺序写入。
        assertEquals(PATIENT, db.lesions().get(LESION)!!.patientId)
        assertEquals("设备测试患者", db.patients().get(PATIENT)!!.name)
        assertNull(db.patients().get(PATIENT)!!.birthDate)
        val record = db.captures().get(CAPTURE)!!.toDomain()
        assertEquals(LESION, record.lesionId)
        assertEquals(SyncStatus.SYNCED, record.syncStatus)
        assertNull(record.referenceOnly)
        assertNull(record.analysis)
        assertEquals("GALLERY", record.source)
        assertTrue(JsonParser.parseString(record.metadataJson).asJsonObject["originalCapturedAt"].isJsonNull)
        assertEquals(File(directory, "remote-$FILE.img").path, record.imagePath)
        assertArrayEquals(source.readBytes(), File(record.imagePath).readBytes())
        val decoded = requireNotNull(BitmapFactory.decodeFile(record.imagePath))
        try { assertEquals(20, decoded.width); assertEquals(12, decoded.height) } finally { decoded.recycle() }
        assertEquals(0, backend.calls.count { it.method == "POST" && it.path in CREATE_PATHS })
        assertEquals(1, backend.downloadCount)
    }

    /** 验证空增量页推进游标，重复同步不重复创建或上传。 */
    @Test fun emptyIncrementalPagesAdvanceCursorAndRepeatedSyncDoesNotCreateOrUploadAgain() = runBlocking {
        seedLocal()
        sync.synchronize()
        assertSucceeded()
        backend.incrementalPages = listOf(
            json("""{"items":[],"nextCursor":"empty+cursor/=","hasMore":true}"""),
            json("""{"items":[],"nextCursor":"final+cursor/=","hasMore":false}"""),
        )
        // 新用例实例排除“只靠内存防重”；会话、文件映射及游标必须来自 Room。
        sync = WorkspaceSync(db, directory, backend) {}
        sync.synchronize()
        assertSucceeded()
        assertEquals("final+cursor/=", db.sync().value("cursor")!!.value)
        assertEquals(listOf("/sync/changes?cursor=snapshot%2Bcursor%2F%3D",
            "/sync/changes?cursor=empty%2Bcursor%2F%3D"),
            backend.calls.filter { it.path.startsWith("/sync/changes?") }.map { it.path })
        for (path in CREATE_PATHS) assertEquals("重复创建 $path", 1, backend.calls.count { it.method == "POST" && it.path == path })
        assertEquals(1, backend.putCount)
        assertEquals(1, backend.downloadCount)
        assertEquals(1, backend.calls.count { it.path == "/sync/snapshots" })
        assertEquals(1L, count("patients"))
        assertEquals(1L, count("lesions"))
        assertEquals(1L, count("captures"))
    }

    /** 验证远端患者删除先备份草稿，恢复时为整棵数据树分配新标识。 */
    @Test fun serverPatientTombstoneBacksUpDraftAndRestoresWholePatientWithNewIds() = runBlocking {
        seedLocal()
        sync.synchronize()
        assertSucceeded()
        val draftPhoto = File(directory, "draft-original.png").apply { writeBytes(source.readBytes()) }
        val draftBytes = draftPhoto.readBytes()
        val draft = CaptureDraftEntity("draft", LESION, draftPhoto.path, "草稿设备", TIME + 10,
            editorState = "{\"points\":[[2,3]],\"note\":\"未完成编辑\"}", referenceOnly = true,
            qualityNote = "保留原始草稿")
        db.drafts().upsert(draft)
        backend.incrementalPages = listOf(json("""{"items":[{"entityType":"PATIENT","entityId":"$PATIENT","operation":"DELETE","revision":2,"payload":null}],"nextCursor":"deleted","hasMore":false}"""))
        sync.synchronize()
        assertTrue("远端删除涉及草稿应给出待处理警告", sync.progress.value.failed)
        assertFalse(sync.progress.value.busy)
        assertNull(db.patients().get(PATIENT))
        assertNull(db.lesions().get(LESION))
        assertNull(db.captures().get(CAPTURE))
        assertNull(db.drafts().get("draft"))
        assertEquals(0L, count("upload_tasks"))
        assertEquals(0L, count("remote_resources"))
        assertEquals("deleted", db.sync().value("cursor")!!.value)
        // 服务端删除不能让同步用例越过照片清理边界。
        assertTrue(source.isFile)
        assertArrayEquals(draftBytes, draftPhoto.readBytes())
        val backup = sync.conflicts().single()
        assertEquals("设备测试患者", backup.name)
        assertTrue(backup.reason.isNotBlank())
        // 新用例对象只能从持久化备份恢复，不能依赖上次同步时的内存对象。
        sync = WorkspaceSync(db, directory, backend) {}
        assertEquals(backup, sync.conflicts().single())
        val restoredPatientId = sync.restoreConflict(backup.key)
        assertNotEquals(PATIENT, restoredPatientId)
        UUID.fromString(restoredPatientId)
        assertNotNull(db.patients().get(restoredPatientId))
        assertNull(db.patients().get(PATIENT))
        val restoredLesion = db.lesions().all().single()
        assertNotEquals(LESION, restoredLesion.id)
        assertEquals(restoredPatientId, restoredLesion.patientId)
        assertEquals("手臂", restoredLesion.bodySite)
        val restoredCapture = db.captures().all().single()
        assertNotEquals(CAPTURE, restoredCapture.id)
        assertEquals(restoredLesion.id, restoredCapture.lesionId)
        assertEquals(SyncStatus.PENDING.name, restoredCapture.syncStatus)
        assertArrayEquals(source.readBytes(), File(restoredCapture.imagePath).readBytes())
        val restoredDraft = requireNotNull(db.drafts().getForLesion(restoredLesion.id))
        assertNotEquals(draft.captureId, restoredDraft.captureId)
        assertEquals(draft.copy(captureId = restoredDraft.captureId, lesionId = restoredLesion.id), restoredDraft)
        assertArrayEquals(draftBytes, File(restoredDraft.imagePath).readBytes())
        assertTrue(sync.conflicts().isEmpty())
        assertEquals(0L, count("remote_resources"))
        assertEquals(1L, count("upload_tasks", "status = 'PENDING' AND attempts = 0"))
        assertEquals("deleted", db.sync().value("cursor")!!.value)
    }

    /** 验证文件完成失败后保留持久化幂等键及空 JSON 正文供重试。 */
    @Test fun failedCompleteRetainsDurableKeyAndEmptyJsonAcrossRetry() = runBlocking {
        seedLocal()
        backend.failNextComplete = true
        sync.synchronize()
        assertTrue(sync.progress.value.message, sync.progress.value.failed)
        assertFalse(sync.progress.value.busy)
        assertNull(db.sync().value("cursor"))
        assertNull(db.sync().resource("CAPTURE:$CAPTURE"))
        assertEquals(0, backend.calls.count { it.path == "/captures" })
        val persisted = db.sync().operation("complete:upload:$CAPTURE:${digest(source.readBytes())}")!!
        assertEquals("{}", persisted.body)
        assertNotNull(persisted.idempotencyKey)
        assertNull(persisted.errorCode)
        assertEquals(1L, count("upload_tasks", "status = 'FAILED' AND attempts = 1"))
        sync = WorkspaceSync(db, directory, backend) {}
        sync.synchronize()
        assertSucceeded()
        val completions = backend.calls.filter { it.path == "/file-uploads/$UPLOAD/complete" }
        assertEquals(2, completions.size)
        assertEquals(persisted.idempotencyKey, completions[0].key)
        assertEquals(completions[0], completions[1])
        assertEquals(JsonObject(), completions[1].body)
        assertEquals(1, backend.calls.count { it.path == "/file-uploads" })
        assertEquals(1, backend.calls.count { it.path == "/captures" })
        assertEquals(0L, count("sync_operations"))
        assertEquals(1L, count("upload_tasks", "status = 'SYNCED' AND lastError IS NULL"))
        assertEquals(SyncStatus.SYNCED, db.captures().get(CAPTURE)!!.toDomain().syncStatus)
    }

    /** 验证快照下载损坏时不应用数据和游标，重试后可完整恢复。 */
    @Test fun corruptSnapshotDownloadLeavesRowsAndCursorUnappliedThenRetryRestores() = runBlocking {
        backend.seedRemote()
        backend.corruptDownload = true
        sync.synchronize()
        assertTrue(sync.progress.value.message, sync.progress.value.failed)
        assertNull(db.sync().value("cursor"))
        assertEquals(0L, count("patients"))
        assertEquals(0L, count("lesions"))
        assertEquals(0L, count("captures"))
        assertEquals(0L, count("remote_resources"))
        assertFalse(File(directory, "remote-$FILE.img").exists())
        assertTrue(directory.listFiles()!!.none { it.extension == "part" })
        backend.corruptDownload = false
        sync.synchronize()
        assertSucceeded()
        assertEquals("snapshot+cursor/=", db.sync().value("cursor")!!.value)
        assertNotNull(db.captures().get(CAPTURE))
        assertEquals(2, backend.downloadCount)
    }

    /** 验证明确请求失败后修改正文会采用新的幂等键。 */
    @Test fun correctedBodyAfterDefinitive4xxUsesNewIdempotencyKey() = runBlocking {
        db.patients().upsert(Patient(PATIENT, "被拒绝的姓名", null, TIME).toEntity())
        backend.rejectNextPatientCreate = true
        sync.synchronize()
        val rejected = backend.calls.single { it.method == "POST" && it.path == "/patients" }
        assertNotNull(rejected.key)
        val operation = requireNotNull(db.sync().operation("PATIENT:$PATIENT"))
        assertEquals("VALIDATION_ERROR", operation.errorCode)
        assertEquals(rejected.key, operation.idempotencyKey)
        // 已确定失败后允许用户修正；不确定的网络失败仍不能随意替换请求。
        db.patients().upsert(db.patients().get(PATIENT)!!.copy(name = "设备测试患者"))
        sync = WorkspaceSync(db, directory, backend) {}
        sync.synchronize()
        assertSucceeded()
        val creates = backend.calls.filter { it.method == "POST" && it.path == "/patients" }
        assertEquals(2, creates.size)
        assertNotEquals(creates[0].key, creates[1].key)
        assertEquals("被拒绝的姓名", creates[0].body!!.asJsonObject["name"].asString)
        assertEquals("设备测试患者", creates[1].body!!.asJsonObject["name"].asString)
        assertEquals("设备测试患者", db.patients().get(PATIENT)!!.name)
        assertNotNull(db.sync().resource("PATIENT:$PATIENT"))
        assertNull(db.sync().operation("PATIENT:$PATIENT"))
    }

    /** 验证补丁响应丢失再遇版本冲突时读取现状对账，避免重复修改。 */
    @Test fun lostPatchResponseThen412ReconcilesCurrentGetWithoutSecondMutation() = runBlocking {
        seedLocal()
        sync.synchronize()
        assertSucceeded()
        db.patients().upsert(db.patients().get(PATIENT)!!.copy(name = "已修改的姓名"))
        backend.loseNextPatientPatchResponse = true
        sync.synchronize()
        val pending = requireNotNull(db.sync().operation("PATIENT:$PATIENT"))
        assertNull(pending.errorCode)
        assertEquals("\"1\"", pending.etag)
        assertEquals(1, backend.patientPatchCommits)
        sync = WorkspaceSync(db, directory, backend) {}
        sync.synchronize()
        assertSucceeded()
        val patches = backend.calls.filter { it.method == "PATCH" && it.path == "/patients/$PATIENT" }
        assertEquals(2, patches.size)
        assertEquals("未知结果必须重放原方法、正文和 ETag", patches[0], patches[1])
        assertEquals(1, backend.patientPatchPreconditionFailures)
        assertEquals("服务器只能变更一次", 1, backend.patientPatchCommits)
        assertTrue("412 后必须读取当前资源核对", backend.calls.any { it.method == "GET" && it.path == "/patients/$PATIENT" })
        assertEquals("已修改的姓名", db.patients().get(PATIENT)!!.name)
        val resource = requireNotNull(db.sync().resource("PATIENT:$PATIENT"))
        assertEquals(2L, resource.revision)
        assertEquals("已修改的姓名", json(resource.json)["name"].asString)
        assertNull(db.sync().operation("PATIENT:$PATIENT"))
        assertEquals(1, backend.calls.count { it.method == "POST" && it.path == "/patients" })
    }

    /** 验证同页采集先更新后删除时不请求已不可访问的图片。 */
    @Test fun samePageCaptureUpsertThenDeleteNeverRequestsInaccessibleImage() = runBlocking {
        db.sync().saveValue(SyncValueEntity("cursor", "before-delete"))
        backend.seedRemote()
        backend.downloadUnavailable = true
        backend.incrementalPages = listOf(JsonObject().apply {
            add("items", JsonArray().apply {
                add(change("PATIENT", patientFixture()))
                add(change("LESION", lesionFixture()))
                add(change("CAPTURE", captureFixture()))
                add(json("""{"entityType":"CAPTURE","entityId":"$CAPTURE","operation":"DELETE","revision":2,"payload":null}"""))
            })
            addProperty("nextCursor", "after-delete")
            addProperty("hasMore", false)
        })
        sync.synchronize()
        assertSucceeded()
        assertEquals("after-delete", db.sync().value("cursor")!!.value)
        assertNotNull(db.patients().get(PATIENT))
        assertNotNull(db.lesions().get(LESION))
        assertNull(db.captures().get(CAPTURE))
        assertNull(db.sync().resource("CAPTURE:$CAPTURE"))
        assertNull(db.sync().value("image-file:$CAPTURE"))
        assertEquals(0, backend.calls.count { it.path == "/files/$FILE/download-url" })
        assertEquals(0, backend.downloadCount)
    }

    /** 验证增量页无变化时仍可补回本地缺失的已同步照片。 */
    @Test fun missingSyncedPhotoDownloadsAgainEvenWhenIncrementalPageHasNoChanges() = runBlocking {
        backend.seedRemote()
        sync.synchronize()
        assertSucceeded()
        val before = requireNotNull(db.captures().get(CAPTURE))
        val archivedBytes = File(before.imagePath).readBytes()
        assertEquals(SyncStatus.SYNCED.name, before.syncStatus)
        assertTrue(File(before.imagePath).delete())
        val requestCount = backend.calls.size
        sync = WorkspaceSync(db, directory, backend) {}
        sync.synchronize()
        assertSucceeded()
        val after = requireNotNull(db.captures().get(CAPTURE))
        assertArrayEquals(archivedBytes, File(after.imagePath).readBytes())
        assertEquals(before.copy(imagePath = after.imagePath), after)
        assertEquals(2, backend.downloadCount)
        assertEquals(0, backend.putCount)
        val retryCalls = backend.calls.drop(requestCount)
        assertEquals(1, retryCalls.count { it.path == "/files/$FILE/download-url" })
        assertEquals(1, retryCalls.count { it.path == "/sync/changes?cursor=snapshot%2Bcursor%2F%3D" })
        assertFalse(retryCalls.any { it.method == "PATCH" || it.method == "POST" && it.path in CREATE_PATHS })
        assertEquals("incremental", db.sync().value("cursor")!!.value)
    }

    /** 验证创建结果未知时先重放原正文，下次同步再补交后续编辑。 */
    @Test fun editedUnknownPostFirstReplaysOriginalThenPatchesNewEditOnFollowingSync() = runBlocking {
        db.patients().upsert(Patient(PATIENT, "设备测试患者", null, TIME).toEntity())
        backend.loseNextPatientCreateResponse = true
        sync.synchronize()
        val pending = requireNotNull(db.sync().operation("PATIENT:$PATIENT"))
        assertNull(pending.errorCode)
        assertNotNull(pending.idempotencyKey)
        assertNull(db.sync().resource("PATIENT:$PATIENT"))
        db.patients().upsert(db.patients().get(PATIENT)!!.copy(name = "已修改的姓名"))
        sync = WorkspaceSync(db, directory, backend) {}
        sync.synchronize()
        assertTrue("旧请求已确认但新编辑待同步，应提示未完成", sync.progress.value.failed)
        assertFalse(sync.progress.value.busy)
        val creates = backend.calls.filter { it.method == "POST" && it.path == "/patients" }
        assertEquals(2, creates.size)
        assertEquals("先重放未知结果请求，禁止用新正文替换", creates[0], creates[1])
        assertEquals(pending.idempotencyKey, creates[1].key)
        assertEquals("设备测试患者", creates[1].body!!.asJsonObject["name"].asString)
        assertEquals("已修改的姓名", db.patients().get(PATIENT)!!.name)
        assertEquals("设备测试患者", json(db.sync().resource("PATIENT:$PATIENT")!!.json)["name"].asString)
        assertNull(db.sync().operation("PATIENT:$PATIENT"))
        assertEquals(0, backend.patientPatchCommits)
        sync.synchronize()
        assertSucceeded()
        assertEquals(2, backend.calls.count { it.method == "POST" && it.path == "/patients" })
        val patch = backend.calls.single { it.method == "PATCH" && it.path == "/patients/$PATIENT" }
        assertEquals("\"1\"", patch.etag)
        assertEquals(json("""{"name":"已修改的姓名"}"""), patch.body)
        assertEquals(1, backend.patientPatchCommits)
        assertEquals(2L, db.sync().resource("PATIENT:$PATIENT")!!.revision)
        assertEquals("已修改的姓名", db.patients().get(PATIENT)!!.name)
        assertNull(db.sync().operation("PATIENT:$PATIENT"))
    }

    /** 写入患者、病灶、采集及上传任务，构造完整离线待同步链。 */
    private suspend fun seedLocal() {
        db.patients().upsert(Patient(PATIENT, "设备测试患者", null, TIME).toEntity())
        db.lesions().upsert(Lesion(LESION, PATIENT, "手臂", "", TIME).toEntity())
        db.captures().upsert(CaptureRecord(CAPTURE, LESION, source.path, TIME,
            deviceModel = "测试手机", source = "GALLERY", assetKind = "CAPTURE_IMAGE",
            metadataJson = "{\"originalCapturedAt\":null}").toEntity())
        db.uploads().upsert(UploadTaskEntity("upload-$CAPTURE", CAPTURE, "PENDING", 0, null))
    }

    /** 断言同步已结束且未失败，避免仅凭数据结果漏掉后台错误。 */
    private fun assertSucceeded() {
        assertFalse(sync.progress.value.message, sync.progress.value.failed)
        assertFalse(sync.progress.value.busy)
    }

    /** 按表及条件统计实际数据库记录，核对同步落库结果。 */
    private fun count(table: String, where: String = "1"): Long =
        db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM $table WHERE $where").use {
            check(it.moveToFirst()); it.getLong(0)
        }

    private data class Call(val method: String, val path: String, val body: JsonElement?,
        val key: String?, val etag: String?, val authorized: Boolean)

    /** 有状态合同替身：校验父依赖、READY 门槛、原始字节和幂等正文，不调用生产映射造响应。 */
    private class Backend(private val bytes: ByteArray) : ApiExecutor {
        val calls = mutableListOf<Call>()
        val events = mutableListOf<String>()
        var uploadedBytes: ByteArray? = null
        var putCount = 0
        var downloadCount = 0
        var failNextComplete = false
        var corruptDownload = false
        var rejectNextPatientCreate = false
        var loseNextPatientCreateResponse = false
        var loseNextPatientPatchResponse = false
        var downloadUnavailable = false
        var patientPatchCommits = 0
        var patientPatchPreconditionFailures = 0
        var expectedPatientCreate = patientCreateFixture()
        var expectedPatientPatch = json("""{"name":"已修改的姓名"}""")
        var incrementalPages = listOf(json("""{"items":[],"nextCursor":"incremental","hasMore":false}"""))
        private var incrementalIndex = 0
        private var patient: JsonObject? = null
        private var lesion: JsonObject? = null
        private var capture: JsonObject? = null
        private var uploadState = "PENDING"
        private val successfulWrites = mutableMapOf<String, Pair<Call, ApiResponse>>()
        private val rejectedWrites = mutableMapOf<String, Call>()

        /** 初始化远端患者、病灶和可下载采集，供快照恢复用例使用。 */
        fun seedRemote() {
            patient = patientFixture()
            lesion = lesionFixture()
            capture = captureFixture()
            uploadState = "READY"
        }

        /** 校验路由、依赖、条件头及幂等正文，模拟有状态服务端响应。 */
        override suspend fun request(method: String, path: String, body: JsonElement?,
            idempotencyKey: String?, etag: String?, authorized: Boolean): ApiResponse {
            val call = Call(method, path, body?.deepCopy(), idempotencyKey, etag, authorized)
            calls += call
            events += "$method $path"
            assertTrue("同步业务请求必须授权", authorized)
            if (method == "POST" && !path.endsWith("/download-url")) {
                assertFalse("写操作缺少幂等键", idempotencyKey.isNullOrBlank())
                rejectedWrites[idempotencyKey]?.let { original ->
                    assertEquals("被拒绝的幂等键不能换正文复用", original, call)
                    throw BackendException(422, "VALIDATION_ERROR", "device-rejected-replay")
                }
                successfulWrites[idempotencyKey]?.let { (original, response) ->
                    assertEquals("同键改变了请求", original, call)
                    return response
                }
            }
            val result = when {
                method == "GET" && path == "/system/capabilities" ->
                    json("""{"apiVersion":"1.1.0","maxUploadBytes":104857600,"acceptedMimeTypes":["image/jpeg","image/png"],"multipartEnabled":false,"cloudDraftsEnabled":false,"serverAlgorithmsEnabled":false,"maxPageSize":100,"maxSyncBatch":0}""")
                method == "POST" && path == "/patients" -> {
                    if (rejectNextPatientCreate) {
                        rejectNextPatientCreate = false
                        assertEquals("被拒绝的姓名", body!!.asJsonObject["name"].asString)
                        rejectedWrites[requireNotNull(idempotencyKey)] = call
                        throw BackendException(422, "VALIDATION_ERROR", "device-rejected-create")
                    }
                    assertEquals(expectedPatientCreate, body)
                    patientFixture().apply {
                        for (field in PATIENT_WRITABLE_FIELDS) add(field, expectedPatientCreate[field].deepCopy())
                    }.also { patient = it }
                }
                method == "GET" && path == "/patients/$PATIENT" ->
                    patient?.deepCopy() ?: throw BackendException(404, "NOT_FOUND")
                method == "GET" && path == "/lesions/$LESION" ->
                    lesion?.deepCopy() ?: throw BackendException(404, "NOT_FOUND")
                method == "GET" && path == "/captures/$CAPTURE" ->
                    capture?.deepCopy() ?: throw BackendException(404, "NOT_FOUND")
                method == "PATCH" && path == "/patients/$PATIENT" -> {
                    val current = requireNotNull(patient)
                    assertEquals(expectedPatientPatch, body)
                    if (etag != "\"${current["revision"].asLong}\"") {
                        patientPatchPreconditionFailures++
                        throw BackendException(412, "REVISION_CONFLICT", "device-patch-stale")
                    }
                    val updated = current.deepCopy().apply {
                        for ((field, value) in expectedPatientPatch.entrySet()) add(field, value.deepCopy())
                        addProperty("revision", current["revision"].asLong + 1)
                        addProperty("updatedAt", TIME + 1)
                    }
                    patient = updated
                    patientPatchCommits++
                    if (loseNextPatientPatchResponse) {
                        loseNextPatientPatchResponse = false
                        throw BackendException(0, "NETWORK_UNAVAILABLE", "device-patch-response-lost")
                    }
                    updated
                }
                method == "POST" && path == "/lesions" -> {
                    assertNotNull("病灶必须在患者创建后发送", patient)
                    assertEquals(json("""{"id":"$LESION","patientId":"$PATIENT","bodySite":"手臂","note":"","clientCreatedAt":$TIME}"""), body)
                    lesionFixture().also { lesion = it }
                }
                method == "POST" && path == "/file-uploads" -> {
                    assertNotNull(patient)
                    assertEquals(PATIENT, body!!.asJsonObject["patientId"].asString)
                    assertEquals("SINGLE", body.asJsonObject["strategy"].asString)
                    uploadFixture()
                }
                method == "GET" && path == "/file-uploads/$UPLOAD" -> uploadFixture()
                method == "POST" && path == "/file-uploads/$UPLOAD/sign-single" -> {
                    assertNull(body)
                    json("""{"url":"https://objects.test/upload","urlExpiresAt":$EXPIRES,"requiredHeaders":{"Content-Type":"image/png"}}""")
                }
                method == "POST" && path == "/file-uploads/$UPLOAD/complete" -> {
                    assertEquals(JsonObject(), body)
                    assertArrayEquals("complete 前必须已经 PUT 原始 PNG", bytes, uploadedBytes)
                    if (failNextComplete) {
                        failNextComplete = false
                        throw BackendException(503, "SERVER_ERROR", "device-complete-retry")
                    }
                    uploadState = "READY"
                    fileFixture()
                }
                method == "GET" && path == "/files/$FILE" -> fileFixture()
                method == "POST" && path == "/captures" -> {
                    assertNotNull(lesion)
                    assertEquals("READY", uploadState)
                    assertEquals(captureCreateFixture(), body)
                    captureFixture().also { capture = it }
                }
                method == "POST" && path == "/sync/snapshots" -> {
                    assertNull(body)
                    json("""{"id":"$SNAPSHOT","expiresAt":$EXPIRES}""")
                }
                method == "GET" && path == "/sync/snapshots/$SNAPSHOT" -> JsonObject().apply {
                    addProperty("snapshotId", SNAPSHOT)
                    add("items", JsonArray().apply { capture?.let { add(change("CAPTURE", it)) } })
                    addProperty("nextPageToken", "page+2/=")
                    add("nextCursor", JsonNull.INSTANCE)
                }
                method == "GET" && path == "/sync/snapshots/$SNAPSHOT?pageToken=page%2B2%2F%3D" -> JsonObject().apply {
                    addProperty("snapshotId", SNAPSHOT)
                    add("items", JsonArray().apply {
                        lesion?.let { add(change("LESION", it)) }
                        patient?.let { add(change("PATIENT", it)) }
                    })
                    add("nextPageToken", JsonNull.INSTANCE)
                    addProperty("nextCursor", "snapshot+cursor/=")
                }
                method == "POST" && path == "/files/$FILE/download-url" -> {
                    assertNull(body)
                    assertNull(idempotencyKey)
                    if (downloadUnavailable) throw BackendException(404, "NOT_FOUND", "device-deleted-image")
                    json("""{"url":"https://objects.test/download","expiresAt":$EXPIRES,"sha256":"${digest(bytes)}","sizeBytes":${bytes.size},"mimeType":"image/png"}""")
                }
                method == "GET" && path.startsWith("/sync/changes?cursor=") ->
                    incrementalPages[(incrementalIndex++).coerceAtMost(incrementalPages.lastIndex)].deepCopy()
                else -> throw AssertionError("未声明的网络调用 $method $path")
            }
            val response = ApiResponse(result, if (result.has("revision")) "\"${result["revision"].asLong}\"" else null)
            if (method == "POST" && idempotencyKey != null) successfulWrites[idempotencyKey] = call to response
            // 服务端已提交并缓存幂等响应，客户端未收到；后续相同键只能重放原始响应。
            if (method == "POST" && path == "/patients" && loseNextPatientCreateResponse) {
                loseNextPatientCreateResponse = false
                throw BackendException(0, "NETWORK_UNAVAILABLE", "device-create-response-lost")
            }
            return response
        }

        /** 核对签名地址、请求头和原始上传字节，再推进文件上传状态。 */
        override suspend fun putSigned(url: String, headers: Map<String, String>, file: File) {
            events += "PUT signed-upload"
            assertEquals("https://objects.test/upload", url)
            assertEquals(mapOf("Content-Type" to "image/png"), headers)
            uploadedBytes = file.readBytes()
            assertArrayEquals(bytes, uploadedBytes)
            putCount++
            uploadState = "UPLOADING"
        }

        /** 校验文件已就绪并写入下载内容，支持注入损坏字节验证回滚。 */
        override suspend fun downloadSigned(url: String, destination: File) {
            events += "GET signed-download"
            assertEquals("https://objects.test/download", url)
            assertEquals("READY", uploadState)
            downloadCount++
            destination.writeBytes(if (corruptDownload) bytes.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() } else bytes)
        }

        /** 构造包含当前状态与签名地址的上传会话响应。 */
        private fun uploadFixture() = json("""{"id":"$UPLOAD","fileId":"$FILE","strategy":"SINGLE","state":"$uploadState","uploadUrl":"https://objects.test/upload","requiredHeaders":{"Content-Type":"image/png"},"expiresAt":$EXPIRES,"urlExpiresAt":$EXPIRES,"acceptedParts":[],"error":null}""")
        /** 构造含真实字节长度和摘要的文件响应，供完整性校验。 */
        private fun fileFixture() = json("""{"id":"$FILE","kind":"IMAGE","sizeBytes":${bytes.size},"sha256":"${digest(bytes)}","mimeType":"image/png","width":20,"height":12,"state":"$uploadState","createdAt":$TIME}""")
    }

    companion object {
        private const val PATIENT = "10000000-0000-4000-8000-000000000001"
        private const val LESION = "10000000-0000-4000-8000-000000000002"
        private const val CAPTURE = "10000000-0000-4000-8000-000000000003"
        private const val UPLOAD = "10000000-0000-4000-8000-000000000004"
        private const val FILE = "10000000-0000-4000-8000-000000000005"
        private const val SNAPSHOT = "10000000-0000-4000-8000-000000000006"
        private const val DOCTOR = "10000000-0000-4000-8000-000000000007"
        private const val TIME = 1793850000000L
        private const val EXPIRES = 4102444800000L
        private val CREATE_PATHS = setOf("/patients", "/lesions", "/file-uploads", "/captures")
        private val PATIENT_WRITABLE_FIELDS = setOf("name", "birthDate", "phoneNumber", "gender", "birthYearMonth", "attendingDoctorId")
        /** 将固定样本正文解析为 JSON 对象，独立于生产映射生成预期。 */
        private fun json(value: String): JsonObject = JsonParser.parseString(value).asJsonObject
        /** 计算样本字节的 SHA-256 摘要，验证传输前后内容一致。 */
        private fun digest(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
            .digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
        /** 构造仅含可写字段的患者创建预期，不混入服务端字段。 */
        private fun patientCreateFixture() = json("""{"id":"$PATIENT","name":"设备测试患者","birthDate":null,"phoneNumber":null,"gender":null,"birthYearMonth":null,"attendingDoctorId":null,"clientCreatedAt":$TIME}""")
        /** 构造带版本和时间戳的患者响应，供快照及增量同步使用。 */
        private fun patientFixture() = json("""{"id":"$PATIENT","name":"设备测试患者","birthDate":null,"phoneNumber":null,"gender":null,"birthYearMonth":null,"attendingDoctorId":null,"revision":1,"createdAt":$TIME,"updatedAt":$TIME,"deletedAt":null}""")
        /** 构造关联固定患者的病灶响应，检验父子依赖顺序。 */
        private fun lesionFixture() = json("""{"id":"$LESION","patientId":"$PATIENT","bodySite":"手臂","note":"","revision":1,"createdAt":$TIME,"updatedAt":$TIME,"deletedAt":null}""")
        /** 构造引用远端文件标识的采集创建预期，避免泄露本地路径。 */
        private fun captureCreateFixture() = json("""{"id":"$CAPTURE","lesionId":"$LESION","imageFileId":"$FILE","capturedAt":$TIME,"deviceModel":"测试手机","source":"GALLERY","assetKind":"CAPTURE_IMAGE","referenceOnly":null,"qualityNote":null,"calibration":null,"analysis":null,"annotation":null,"metadata":{"originalCapturedAt":null}}""")
        /** 在采集创建样本上补齐服务端版本、时间及审核状态。 */
        private fun captureFixture() = captureCreateFixture().apply {
            addProperty("revision", 1); addProperty("contentRevision", 1)
            addProperty("createdAt", TIME); addProperty("updatedAt", TIME)
            add("deletedAt", JsonNull.INSTANCE); addProperty("reviewStatus", "NOT_SUBMITTED")
        }
        /** 将资源封装为更新事件，并复制载荷以隔离后续修改。 */
        private fun change(kind: String, resource: JsonObject) = JsonObject().apply {
            addProperty("entityType", kind); addProperty("entityId", resource["id"].asString)
            addProperty("operation", "UPSERT"); addProperty("revision", resource["revision"].asLong)
            add("payload", resource.deepCopy())
        }
    }
}

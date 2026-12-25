/** 持久采集会话：拍后先登记草稿，编辑自动保存，提交事务由数据服务完成；屏幕旋转不重启写入。 */
package com.example.vitiligo.camera

import android.graphics.BitmapFactory
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import android.net.Uri
import java.io.File
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.algorithms.ContourGeometry
import com.example.vitiligo.domain.auth.AccountRole
import com.example.vitiligo.data.local.CaptureDraftEntity
import com.example.vitiligo.data.local.isVerifiedV1Sticker
import com.example.vitiligo.data.sync.PatientWorkspace
import com.example.vitiligo.domain.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class CaptureSessionUiState(val draft: CaptureDraftEntity? = null, val loading: Boolean = true,
    val busy: Boolean = false, val error: String? = null, val completed: CaptureRecord? = null,
    val identity: CaptureIdentity? = null, val referencePath: String? = null, val pendingPhoto: String? = null,
    val takingPhoto: Boolean = false, val pickingPhoto: Boolean = false,
    val savedCaptureId: String? = null, val referenceAnnotation: LesionAnnotation? = null) {
    val contextLabel: String get() = identity?.contextLabel.orEmpty()
}

class CaptureSessionViewModel(private val app: VitiligoApplication, private val lesionId: String,
    private val draftId: String?, banlanWorkspace: PatientWorkspace? = null,
    private val replacesCaptureId: String? = null) : ViewModel() {
    // 捕获创建时工作区；退出/切换身份后旧回调不能写入另一个账号。
    private val banlan = banlanWorkspace != null
    private val workspace = banlanWorkspace ?: app.workspace
    private val session = if (banlan) null else app.auth.session.value
    private val doctor = session?.let { !it.offline && it.profile.role == AccountRole.HOSPITAL_STAFF } == true
    private val mutable = MutableStateFlow(CaptureSessionUiState())
    val state = mutable.asStateFlow()
    private val editorMutex = Mutex()
    private var pendingEditor: String? = null
    private var lastEditor: String? = null
    private var editorJob: Job? = null
    private var savedRecordJob: Job? = null
    private data class PendingPhoto(
        val path: String, val device: String, val referenceOnly: Boolean, val qualityNote: String?,
        val doctorLiveMarkerGatePassed: Boolean = false,
    )
    private var pendingCapture: PendingPhoto? = null
    private var restoredImportUri: Uri? = null
    private var replacementTargetId = replacesCaptureId
    private var supersededDraftId: String? = null
    /** 展示采集错误并解除拍照占用，使用户能够重试。 */
    fun reportError(message: String) {
        mutable.value = mutable.value.copy(error = message,
            busy = if (state.value.takingPhoto) false else state.value.busy, takingPhoto = false)
    }
    /** 拍照开始即由 ViewModel 持有操作状态，旋转后新页面仍知道旧拍摄尚未结束。 */
    fun beginCapture(): Boolean {
        if (state.value.busy || state.value.loading || state.value.draft != null || state.value.pickingPhoto ||
            state.value.identity == null || pendingCapture != null) return false
        mutable.value = mutable.value.copy(busy = true, takingPhoto = true, error = null)
        return true
    }
    /** 先锁住来源选择并释放预览；不需要相机授权，取消选择也不会产生空记录。 */
    fun beginPhotoSelection(): Boolean {
        if (state.value.busy || state.value.loading || state.value.draft != null ||
            state.value.pickingPhoto || pendingCapture != null || state.value.identity == null) return false
        mutable.value = mutable.value.copy(pickingPhoto = true, error = null)
        return true
    }
    /** 结束相册选择状态，使界面恢复拍摄入口。 */
    fun cancelPhotoSelection() { mutable.value = mutable.value.copy(pickingPhoto = false) }

    /**
     * 由会话持有导入工作，屏幕旋转不重复复制。副本登记失败后交给待登记状态保管，
     * 用户可重试；复制或解码失败则删除未交付的副本，相册原文件始终不受影响。
     */
    fun importPhoto(uri: Uri) {
        // 系统重建进程时，选择器结果可能早于病例加载返回；等待加载结束再接收，避免状态被初始化覆盖。
        if (state.value.loading) { restoredImportUri = uri; return }
        if (state.value.busy || state.value.draft != null || pendingCapture != null) return
        cancelPhotoSelection()
        if (state.value.identity == null) { reportError("当前病例不可用，无法导入图片，请返回患者档案重试"); return }
        runOperation {
            var photo: File? = null
            var handedOff = false
            try {
                withContext(Dispatchers.IO) {
                    photo = GalleryPhotoImporter.import(app.contentResolver, uri, workspace.directory)
                }
                currentCoroutineContext().ensureActive()
                val path = requireNotNull(photo).absolutePath
                pendingCapture = PendingPhoto(path, "相册导入 · ${android.os.Build.MODEL}", banlan,
                    if (banlan) "相册照片只保存外观"
                    else "相册导入，记录时间为导入时间；未执行实时拍摄门控。分析副本已修正方向并按需缩小，请核实尺度与颜色参考。")
                handedOff = true
                mutable.value = mutable.value.copy(pendingPhoto = path)
                registerPendingPhoto()
            } catch (e: OutOfMemoryError) {
                throw IllegalStateException("图片解码内存不足，请选择分辨率较低的图片", e)
            } finally {
                if (!handedOff) withContext(NonCancellable + Dispatchers.IO) { photo?.delete() }
            }
        }
    }
    init {
        viewModelScope.launch {
            try {
                val lesion = workspace.lesions.get(lesionId) ?: error("病灶不存在，请返回患者档案")
                val patient = workspace.patients.get(lesion.patientId) ?: error("患者不存在")
                val ordinal = lesionOrdinals(workspace.lesions.observeForPatient(patient.id).first())[lesionId]
                    ?: error("无法确认病灶编号，请返回患者档案")
                val identity = patient.captureIdentity(ordinal, lesion.bodySite).let {
                    if (banlan) it.copy(patientName = lesion.note, lesionNumber = null) else it
                }
                val draft = draftId?.let { workspace.drafts.get(it) }
                    ?: replacesCaptureId?.let { workspace.database.drafts().getReplacement(it) }
                require(draftId == null || draft != null || replacesCaptureId != null) { "草稿已完成或已删除" }
                require(draft == null || draft.lesionId == lesionId) { "草稿不属于当前病灶" }
                replacementTargetId = draft?.replacesCaptureId ?: replacesCaptureId
                val history = workspace.captures.observeForLesion(lesionId).first().filter { it.id != replacementTargetId && it.source != "MATESPEC" }
                val reference = withContext(Dispatchers.IO) {
                    val available = history.filter { File(it.imagePath).isFile }
                    val preferred = when {
                        banlan -> available.sortedByDescending { it.capturedAt }.take(1)
                        doctor -> available.filter(CaptureRecord::isStandardClinicCapture).ifEmpty { available }
                        else -> available
                    }
                    val outlined = preferred.firstNotNullOfOrNull { record ->
                        val annotation = record.annotation ?: return@firstNotNullOfOrNull null
                        if (record.referenceOnly == true ||
                            annotation.points.size !in 3..EditorDraftSnapshot.MAX_CONTOUR_POINTS ||
                            !ContourGeometry.isValid(annotation.points)
                        ) return@firstNotNullOfOrNull null
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeFile(record.imagePath, bounds)
                        if (bounds.outWidth == annotation.imageWidth && bounds.outHeight == annotation.imageHeight)
                            record.imagePath to annotation else null
                    }
                    val fallback = if (doctor) preferred.firstOrNull(CaptureRecord::hasFollowUpMeasurement) else null
                    outlined ?: (fallback ?: preferred.firstOrNull())?.let { it.imagePath to null }
                }
                pendingEditor = draft?.editorState; lastEditor = pendingEditor
                mutable.value = CaptureSessionUiState(draft = draft, loading = false,
                    identity = identity, referencePath = reference?.first,
                    referenceAnnotation = reference?.second)
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { mutable.value = mutable.value.copy(loading = false, error = e.message ?: "无法打开采集") }
            restoredImportUri?.let { uri -> restoredImportUri = null; importPhoto(uri) }
        }
    }
    /** 接收已落盘照片并登记草稿，登记失败时保留待重试信息。 */
    fun captured(path: String, device: String, referenceOnly: Boolean) {
        captured(path, device, referenceOnly, liveMarkerGatePassed = false)
    }

    internal fun captured(path: String, device: String, referenceOnly: Boolean, liveMarkerGatePassed: Boolean) {
        val doctorGate = !referenceOnly && liveMarkerGatePassed && state.value.takingPhoto &&
            (banlan || doctor && session?.sessionId == app.auth.session.value?.sessionId)
        acceptCapturedPhoto(PendingPhoto(path, device, referenceOnly,
            if (referenceOnly) "用户选择仅拍参考照片，本次按参考记录保存" else null, doctorGate))
    }

    internal fun capturedReference(path: String, device: String, reason: ReferenceCaptureReason) {
        acceptCapturedPhoto(PendingPhoto(path, device, referenceOnly = true, qualityNote = reason.qualityNote))
    }

    private fun acceptCapturedPhoto(photo: PendingPhoto) {
        if (mutable.value.busy && !mutable.value.takingPhoto) return
        pendingCapture = photo
        mutable.value = mutable.value.copy(busy = true, takingPhoto = false, error = null, pendingPhoto = photo.path)
        viewModelScope.launch {
            try {
                registerPendingPhoto()
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { mutable.value = mutable.value.copy(error = "照片已写入，但草稿登记失败：${e.message}")
            } finally { mutable.value = mutable.value.copy(busy = false) }
        }
    }
    /** 为待接收照片创建草稿，成功后移交文件并清空临时会话状态。 */
    private suspend fun registerPendingPhoto() {
        val photo = requireNotNull(pendingCapture)
        val draft = workspace.drafts.create(
            lesionId, photo.path, photo.device, photo.referenceOnly, photo.qualityNote, photo.doctorLiveMarkerGatePassed,
            banlanOrigin = if (!banlan) null else if (photo.device.startsWith("相册导入")) "ALBUM_IMPORT" else "CAMERA_LIVE",
            replacesCaptureId = replacementTargetId,
            supersedesDraftId = supersededDraftId,
        )
        supersededDraftId = null
        pendingEditor = null; lastEditor = null; pendingCapture = null
        mutable.value = mutable.value.copy(draft = draft, completed = null, pendingPhoto = null, savedCaptureId = null)
    }
    /** 重试登记已保存的照片，避免重新拍摄或导入。 */
    fun retryRegistration() = runOperation { if (pendingCapture != null) registerPendingPhoto() }
    /** 更新会话内的编辑快照，并防抖保存以减少频繁写入。 */
    fun editorChanged(snapshot: String) {
        if (state.value.completed != null || state.value.draft == null || snapshot == pendingEditor) return
        pendingEditor = snapshot
        // Room 自动保存之外，同步更新会话快照；旋转时不能重新灌入最初载入的旧内容。
        mutable.value = mutable.value.copy(draft = state.value.draft?.copy(editorState = snapshot))
        editorJob?.cancel()
        editorJob = viewModelScope.launch {
            delay(250)
            try { persistEditor()
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { mutable.value = mutable.value.copy(error = "编辑草稿未能保存：${e.message}") }
        }
    }
    /** 串行写入尚未保存的最新快照，避免并发或重复更新。 */
    private suspend fun persistEditor() = editorMutex.withLock {
        val draft = state.value.draft ?: return@withLock
        val value = pendingEditor ?: return@withLock
        if (value != lastEditor) { workspace.drafts.saveEditor(draft.captureId, value); lastEditor = value }
    }
    /** 确认照片已登记并保存最新编辑，再执行离开回调。 */
    fun leave(after: () -> Unit) = runOperation {
        require(pendingCapture == null) { "请先重试登记照片，确认草稿保存成功后再退出。" }
        editorJob?.cancelAndJoin(); persistEditor(); after()
    }
    /** 保存当前草稿并重置编辑会话，为重新采集准备界面。 */
    fun retake() = runOperation {
        editorJob?.cancelAndJoin()
        val draft = state.value.draft
        persistEditor()
        supersededDraftId = draft?.takeIf { it.replacesCaptureId != null }?.captureId
        mutable.value = mutable.value.copy(draft = null, error = null)
        pendingEditor = null; lastEditor = null
    }
    /** 保存最新编辑并将草稿提交为仅照片记录。 */
    internal fun photoOnly(reason: ReferenceSaveReason) = runOperation {
        val draft = state.value.draft ?: return@runOperation
        editorJob?.cancelAndJoin()
        persistEditor()
        archive(draft) {
            // Persist the reference classification and any QC/marker reason with the history row.
            val current = requireNotNull(workspace.drafts.get(draft.captureId)) { "草稿不存在或已完成" }
            val note = listOfNotNull(current.qualityNote, reason.qualityNote).joinToString("；").ifBlank { null }
            if (!current.referenceOnly || note != current.qualityNote) {
                workspace.database.drafts().upsert(current.copy(referenceOnly = true, qualityNote = note))
            }
            workspace.drafts.savePhotoOnly(draft.captureId)
        }
    }
    /** 保存编辑后提交标定、轮廓与分析结果，生成完成提示。 */
    fun complete(calibration: CalibrationInfo, analysis: AnalysisResult, annotation: LesionAnnotation) = runOperation {
        val draft = state.value.draft ?: return@runOperation
        require(!draft.referenceOnly && calibration.isVerifiedV1Sticker()) { "定量分析需要已验证的 V1 标定贴及完整参考色块。" }
        require(ContourGeometry.isValid(annotation.points)) { "请确认有效的闭合轮廓。" }
        editorJob?.cancelAndJoin(); persistEditor()
        archive(draft) { workspace.drafts.complete(draft.captureId, calibration, analysis, annotation) }
    }

    /** 消费版量测及外观记录走同一个本机事务。 */
    internal fun completeBanlan(
        tag: String?, calibration: CalibrationInfo? = null, analysis: AnalysisResult? = null,
        annotation: LesionAnnotation? = null, appearanceReason: BanlanAppearanceReason? = null,
    ) = runOperation {
        check(banlan)
        val draft = state.value.draft ?: return@runOperation
        if (annotation != null) require(ContourGeometry.isValid(annotation.points))
        editorJob?.cancelAndJoin()
        persistEditor()
        val batch = app.getSharedPreferences("banlan_profile", android.content.Context.MODE_PRIVATE).getString("patchBatch", null)
        val record = workspace.drafts.saveBanlan(draft.captureId, calibration, analysis, annotation, tag,
            resumed = draftId != null, patchBatch = batch, appearanceReason = appearanceReason?.name)
        showArchive(record)
    }

    private suspend fun archive(draft: CaptureDraftEntity, save: suspend () -> Unit) {
        val record = workspace.database.withTransaction {
            save()
            checkNotNull(workspace.captures.get(draft.captureId)) { "无法读取本次保存的记录" }
        }
        showArchive(record)
    }

    private fun showArchive(record: CaptureRecord) {
        pendingEditor = null
        lastEditor = null
        mutable.value = mutable.value.copy(draft = null, savedCaptureId = record.id, completed = record)
        savedRecordJob?.cancel()
        savedRecordJob = viewModelScope.launch {
            workspace.captures.observeForLesion(lesionId).map { records -> records.find { it.id == record.id } }
                .filterNotNull().distinctUntilChanged().collect { updated ->
                    mutable.update { if (it.completed?.id == updated.id) it.copy(completed = updated) else it }
                }
        }
    }

    fun startNext() {
        val current = state.value
        val record = current.completed ?: return
        if (current.busy) return
        savedRecordJob?.cancel()
        val useAsReference = !doctor || record.isStandardClinicCapture() || current.referencePath == null
        mutable.value = current.copy(completed = null, savedCaptureId = null, error = null,
            referencePath = if (useAsReference) record.imagePath else current.referencePath,
            referenceAnnotation = if (useAsReference) record.annotation else current.referenceAnnotation)
    }
    /** 互斥执行会话操作，统一处理忙碌状态、取消和错误提示。 */
    private fun runOperation(block: suspend () -> Unit) {
        if (state.value.busy || state.value.loading) return
        mutable.value = mutable.value.copy(busy = true, error = null)
        viewModelScope.launch {
            try { block()
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { mutable.value = mutable.value.copy(error = e.message ?: "操作失败，照片草稿仍保留")
            } finally { mutable.value = mutable.value.copy(busy = false) }
        }
    }
}

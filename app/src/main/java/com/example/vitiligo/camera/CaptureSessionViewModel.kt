/** 持久采集会话：拍后先登记草稿，编辑自动保存，提交事务由数据服务完成；屏幕旋转不重启写入。 */
package com.example.vitiligo.camera

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.data.local.CaptureDraftEntity
import com.example.vitiligo.domain.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class CaptureSessionUiState(val draft: CaptureDraftEntity? = null, val loading: Boolean = true,
    val busy: Boolean = false, val error: String? = null, val completed: String? = null,
    val contextLabel: String = "", val referencePath: String? = null, val pendingPhoto: String? = null,
    val takingPhoto: Boolean = false)

class CaptureSessionViewModel(private val app: VitiligoApplication, private val lesionId: String, private val draftId: String?) : ViewModel() {
    private val mutable = MutableStateFlow(CaptureSessionUiState())
    val state = mutable.asStateFlow()
    private val editorMutex = Mutex()
    private var pendingEditor: String? = null
    private var lastEditor: String? = null
    private var editorJob: Job? = null
    private var pendingCapture: Triple<String, String, Boolean>? = null
    fun reportError(message: String) {
        mutable.value = mutable.value.copy(error = message,
            busy = if (state.value.takingPhoto) false else state.value.busy, takingPhoto = false)
    }
    /** 拍照开始即由 ViewModel 持有操作状态，旋转后新页面仍知道旧拍摄尚未结束。 */
    fun beginCapture(): Boolean {
        if (state.value.busy || state.value.loading || state.value.draft != null) return false
        mutable.value = mutable.value.copy(busy = true, takingPhoto = true, error = null)
        return true
    }
    init {
        viewModelScope.launch {
            try {
                val lesion = app.lesions.get(lesionId) ?: error("病灶不存在，请返回患者档案")
                val patient = app.patients.get(lesion.patientId) ?: error("患者不存在")
                val reference = app.captures.observeForLesion(lesionId).first().firstOrNull()?.imagePath
                val draft = draftId?.let { app.drafts.get(it) ?: error("草稿已完成或已删除") }
                require(draft == null || draft.lesionId == lesionId) { "草稿不属于当前病灶" }
                pendingEditor = draft?.editorState; lastEditor = pendingEditor
                mutable.value = CaptureSessionUiState(draft = draft, loading = false,
                    contextLabel = "${patient.name} · ${lesion.bodySite}", referencePath = reference)
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { mutable.value = mutable.value.copy(loading = false, error = e.message ?: "无法打开采集") }
        }
    }
    fun captured(path: String, device: String, referenceOnly: Boolean) {
        if (mutable.value.busy && !mutable.value.takingPhoto) return
        pendingCapture = Triple(path, device, referenceOnly)
        mutable.value = mutable.value.copy(busy = true, takingPhoto = false, error = null, pendingPhoto = path)
        viewModelScope.launch {
            try {
                val draft = app.drafts.create(lesionId, path, device, referenceOnly,
                    if (referenceOnly) "用户选择参考照片，未通过标准采集质量门控" else null)
                pendingEditor = null; lastEditor = null
                pendingCapture = null
                mutable.value = mutable.value.copy(draft = draft, completed = null, pendingPhoto = null)
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { mutable.value = mutable.value.copy(error = "照片已写入，但草稿登记失败：${e.message}")
            } finally { mutable.value = mutable.value.copy(busy = false) }
        }
    }
    fun retryRegistration() { pendingCapture?.let { captured(it.first, it.second, it.third) } }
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
    private suspend fun persistEditor() = editorMutex.withLock {
        val draft = state.value.draft ?: return@withLock
        val value = pendingEditor ?: return@withLock
        if (value != lastEditor) { app.drafts.saveEditor(draft.captureId, value); lastEditor = value }
    }
    fun leave(after: () -> Unit) = runOperation {
        require(pendingCapture == null) { "请先重试登记照片，确认草稿保存成功后再退出。" }
        editorJob?.cancelAndJoin(); persistEditor(); after()
    }
    fun retake() = runOperation {
        editorJob?.cancelAndJoin(); persistEditor()
        mutable.value = mutable.value.copy(draft = null, error = null)
        pendingEditor = null; lastEditor = null
    }
    fun photoOnly() = runOperation {
        val draft = state.value.draft ?: return@runOperation
        editorJob?.cancelAndJoin(); persistEditor(); app.drafts.savePhotoOnly(draft.captureId)
        mutable.value = mutable.value.copy(completed = "照片已保存，尚未完成定量分析。可在历史记录中查看。")
    }
    fun complete(calibration: CalibrationInfo, analysis: AnalysisResult, annotation: LesionAnnotation) = runOperation {
        val draft = state.value.draft ?: return@runOperation
        editorJob?.cancelAndJoin(); persistEditor()
        app.drafts.complete(draft.captureId, calibration, analysis, annotation)
        mutable.value = mutable.value.copy(completed = "原图、轮廓与分析结果已保存。\n面积：${analysis.areaMm2?.let { "%.2f".format(it) } ?: "—"} mm²\n综合色差 ΔE：${analysis.colorDifference?.let { "%.2f".format(it) } ?: "—"}")
    }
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

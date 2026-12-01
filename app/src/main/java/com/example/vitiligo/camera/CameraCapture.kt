/**
 * CameraX 采集与照片复核界面。
 * 相机阶段把预览、全分辨率拍照和低分辨率实时分析绑定到同一 ViewPort，保证叠加框与预览坐标一致；
 * 只有最新质量报告通过、坐标映射成功且稳定帧数达标时才开放快门。复核阶段在原图上人工勾画病灶，
 * 使用已验证的 V1 标定贴和邻近正常皮肤参考计算面积与色差，保存记录和离线上传任务。
 */
package com.example.vitiligo.camera

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.data.sync.PatientWorkspace
import com.example.vitiligo.presentation.banlan.BanlanCameraTheme
import com.example.vitiligo.presentation.components.InfoCard

/** 草稿在数据库登记后才进入复核；返回时等待编辑写入，不把内存状态当成已保存。 */
@Composable
fun CaptureSessionScreen(lesionId: String, onBack: () -> Unit, draftId: String? = null,
    onSaved: ((String) -> Unit)? = null, onOpenHistory: ((String) -> Unit)? = null,
    banlanWorkspace: PatientWorkspace? = null, replacesCaptureId: String? = null,
    spotToolbar: (@Composable (enabled: Boolean) -> Unit)? = null) {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    val banlan = banlanWorkspace != null
    val factory = remember(app, lesionId, draftId, banlanWorkspace, replacesCaptureId) { object : androidx.lifecycle.ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        /** 创建绑定当前病灶与草稿的会话模型，供页面恢复采集状态。 */
        override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T =
            CaptureSessionViewModel(app, lesionId, draftId, banlanWorkspace, replacesCaptureId) as T
    } }
    val vm: CaptureSessionViewModel = androidx.lifecycle.viewmodel.compose.viewModel(
        key = "capture-$lesionId-${draftId ?: "new"}-${replacesCaptureId.orEmpty()}", factory = factory)
    val state by vm.state.collectAsState()
    val identity = state.identity
    // 保存事务结束后按采集 ID 打开医生对比页，避免把另一条新记录误作本次照片。
    val afterSave by rememberUpdatedState(onSaved)
    LaunchedEffect(state.savedCaptureId) {
        state.savedCaptureId?.let { afterSave?.invoke(it) }
    }
    // 选择器注册在会话根部；相机预览移除和旋转不会丢掉返回结果的接收者。
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) vm.cancelPhotoSelection() else vm.importPhoto(uri)
    }
    val selectPhoto = {
        if (vm.beginPhotoSelection()) {
            try { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
            catch (e: Exception) { vm.cancelPhotoSelection(); vm.reportError("无法打开图片选择器：${e.message}") }
        }
    }
    BackHandler { if (!state.busy && !state.pickingPhoto) { if (state.completed != null) onBack() else vm.leave(onBack) } }
    if (state.busy && !state.takingPhoto) AlertDialog(onDismissRequest = {}, confirmButton = {}, title = { Text("正在保存") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { LinearProgressIndicator(Modifier.fillMaxWidth()); Text("请稍候，正在将照片或编辑内容写入本机。") }
    })
    Column(Modifier.fillMaxSize()) {
        state.error?.let {
            val message = when {
                !banlan -> it
                state.draft != null || state.pendingPhoto != null -> "没有保存成功，已经帮你暂存，稍后再试"
                state.identity == null -> "暂时打不开这个小斑点"
                else -> "这次没拍下来，再试一次吧"
            }
            Text(message, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
        }
        Box(Modifier.weight(1f)) {
            when {
                state.loading || (banlan && state.completed != null) -> CircularProgressIndicator(Modifier.padding(24.dp))
                state.completed != null -> {
                    val record = state.completed!!
                    SavedCaptureScreen(record, state.contextLabel, onBack,
                        onOpenHistory = onOpenHistory?.let { open -> { open(record.id) } },
                        onContinue = vm::startNext)
                }
                state.draft != null -> {
                    val draft = state.draft!!
                    key(draft.captureId, draft.imagePath) {
                        if (banlan) BanlanReviewScreen(
                            draft, app.openCvReady, state.busy, onBack = { vm.leave(onBack) },
                            onRetake = vm::retake, onEditorState = vm::editorChanged,
                            onSaveAppearance = { tag, reason -> vm.completeBanlan(tag, appearanceReason = reason) },
                            onSaveMeasurement = { calibration, analysis, annotation, tag ->
                                vm.completeBanlan(tag, calibration, analysis, annotation)
                            },
                        ) else CaptureReviewScreen(draft.imagePath, app.openCvReady,
                            onBack = { vm.leave(onBack) }, onRetake = vm::retake, initialEditorState = draft.editorState,
                            onEditorState = vm::editorChanged, referenceOnly = draft.referenceOnly,
                            onPhotoOnly = vm::photoOnly, contextLabel = state.contextLabel, sourceNote = draft.qualityNote,
                            saving = state.busy, onAnalyze = vm::complete)
                    }
                }
                state.pendingPhoto != null && !state.busy -> Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    InfoCard("照片草稿尚未登记", "照片文件仍保留，请重试写入草稿记录。登记成功后即可恢复编辑。")
                    Button(onClick = vm::retryRegistration) { Text("重试登记照片") }
                }
                identity == null -> OutlinedButton(onClick = onBack, modifier = Modifier.padding(20.dp)) {
                    Text(if (banlan) "返回小斑点" else "返回病例")
                }
                state.pickingPhoto -> Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text("请从系统相册选择一张图片", style = MaterialTheme.typography.titleMedium)
                    if (banlan) Text("相册照片只保存外观")
                    else {
                        Text(state.contextLabel)
                        Text("取消选择将返回拍摄页；选中的图片会复制到本机并进入分析复核。")
                    }
                }
                state.busy && !state.takingPhoto -> Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(if (state.pendingPhoto == null) "正在导入图片，请稍候…" else "正在登记照片，随后进入复核…")
                }
                else -> {
                    val camera: @Composable () -> Unit = {
                        CameraCaptureScreen(app.openCvReady,
                            onCaptured = { path, device -> vm.captured(path, device, false) },
                            onCameraError = vm::reportError,
                            onBack = { vm.leave(onBack) }, referencePath = state.referencePath, identity = identity,
                            sessionBusy = state.busy, onCaptureStarted = { vm.beginCapture() },
                            onImportPhoto = selectPhoto.takeUnless { replacesCaptureId != null },
                            referenceAnnotation = state.referenceAnnotation,
                            onGatedCaptured = { path, device, passed -> vm.captured(path, device, banlan && !passed, passed) },
                            onReferenceCaptured = vm::capturedReference,
                            banlanMode = banlan, captureDirectory = banlanWorkspace?.directory,
                            spotToolbar = spotToolbar)
                    }
                    if (banlan) BanlanCameraTheme {
                        Surface(Modifier.fillMaxSize(), content = camera)
                    } else camera()
                }
            }
        }
    }
}

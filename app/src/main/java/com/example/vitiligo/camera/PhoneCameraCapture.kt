/** 手机采集与复拍构图参考，和持久草稿复核页面分开维护。 */
package com.example.vitiligo.camera

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.camera.view.PreviewView.ImplementationMode
import androidx.camera.view.PreviewView.ScaleType
import androidx.camera.view.transform.CoordinateTransform
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.core.content.ContextCompat
import androidx.core.view.doOnLayout
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.domain.model.LesionAnnotation
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/**
 * 仅使用手机 CameraX 采集，沿用原图复核与保存流程。
 * 仅参考照片通过独立回调交给父流程；父流程应将草稿标记为 referenceOnly，禁用定量分析。
 */
@Composable
internal fun CameraCaptureScreen(
    openCvReady: Boolean,
    onCaptured: (String, String) -> Unit,
    onCameraError: (String) -> Unit,
    onBack: () -> Unit,
    identity: CaptureIdentity,
    referencePath: String? = null,
    onReferenceCaptured: ((String, String, ReferenceCaptureReason) -> Unit)? = null,
    sessionBusy: Boolean = false,
    onCaptureStarted: () -> Boolean = { true },
    onImportPhoto: (() -> Unit)? = null,
    referenceAnnotation: LesionAnnotation? = null,
    onGatedCaptured: ((String, String, Boolean) -> Unit)? = null,
) {
    val screenActive = remember { AtomicBoolean(true) }
    var captureBusy by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { screenActive.set(false) } }
    val leaveScreen = {
        // 拍照完成回调交付前禁止离开，避免原图因页面失效而被清理。
        if (!captureBusy && !sessionBusy) {
            screenActive.set(false)
            onBack()
        }
    }
    val currentCaptured by rememberUpdatedState(onCaptured)
    val currentGatedCaptured by rememberUpdatedState(onGatedCaptured)
    val currentReferenceCaptured by rememberUpdatedState(onReferenceCaptured)
    val currentError by rememberUpdatedState(onCameraError)
    val currentCaptureStarted by rememberUpdatedState(onCaptureStarted)
    var showCaptureHelp by rememberSaveable { mutableStateOf(false) }
    var ghostEnabled by rememberSaveable(referencePath) { mutableStateOf(true) }
    var ghostAlpha by rememberSaveable { mutableFloatStateOf(0.18f) }
    var showGuide by rememberSaveable { mutableStateOf(false) }
    var showGhostSettings by rememberSaveable { mutableStateOf(false) }
    val guide = remember(identity.bodySite) { bodyFramingGuidance(identity.bodySite) }
    // 原图只在 IO 线程按尺寸采样；路径变化时不展示上一张照片。
    val reference by key(referencePath, referenceAnnotation) {
        produceState<Pair<String, ReferencePreview?>?>(null) {
            if (!referencePath.isNullOrBlank()) {
                value = referencePath to withContext(Dispatchers.IO) { loadReferencePreview(referencePath, referenceAnnotation) }
            }
        }
    }
    val ghost = reference?.takeIf { it.first == referencePath }?.second
    // 始终接管系统返回；忙碌时消费事件，不能交给父页面处理。
    BackHandler { if (!captureBusy && !sessionBusy) leaveScreen() }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        LiveCaptureHeader(
            identity = identity,
            enabled = !captureBusy && !sessionBusy,
            onBack = leaveScreen,
            onFraming = { showGhostSettings = true },
            onGallery = onImportPhoto,
            onHelp = { showCaptureHelp = true },
        )
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
            CameraXCaptureScreen(
                openCvReady,
                { path, markerGatePassed ->
                    val gated = currentGatedCaptured
                    if (gated == null) currentCaptured(path, android.os.Build.MODEL)
                    else gated(path, android.os.Build.MODEL, markerGatePassed)
                },
                { error -> currentError(error) },
                ghost,
                !referencePath.isNullOrBlank() && reference == null,
                ghostEnabled,
                ghostAlpha,
                identity.bodySite.takeIf { showGuide },
                if (onReferenceCaptured != null) ({ path, reason ->
                    currentReferenceCaptured?.invoke(path, android.os.Build.MODEL, reason)
                }) else null,
                screenActive,
                sessionBusy,
                { busy -> captureBusy = busy },
                { currentCaptureStarted() },
            )
        }
    }
    if (showCaptureHelp) AlertDialog(
        onDismissRequest = { showCaptureHelp = false },
        title = { Text("标定贴与拍摄指导") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("首次使用，请以 100% 实际大小打印标定贴，并用尺核对方形标记边长为 20 mm。")
                Text("将贴片放在病灶附近的同一平面，让黑、灰、白参考块完整入镜，避开反光。")
                Text("手机尽量正对皮肤，保持稳定。根据实时质控提示调整距离、光线或角度。")
                Text("绿色方框标记已解码的 ArUco 方码。白边深色线标记历史病灶轮廓，虚线角标是部位取景参考。")
                Text("复拍时目视核对历史照片和轮廓，在底部点「我已对齐」。画面稳定后手动拍摄。")
                Text("复核时会重新检查原图，面积使用原图比例。")
                if (onReferenceCaptured != null) Text("没有标定贴也可拍参考照，记录外观，不计算面积。")
            }
        },
        confirmButton = { TextButton(onClick = { showCaptureHelp = false }) { Text("返回取景") } },
    )
    // 参考图设置不再常驻预览上方；弹窗开关不会改变 PreviewView 的尺寸或坐标映射。
    if (showGhostSettings) AlertDialog(
        onDismissRequest = { showGhostSettings = false },
        title = { Text("构图参考") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(guide)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("显示部位取景框", Modifier.weight(1f))
                    Switch(
                        checked = showGuide,
                        onCheckedChange = { showGuide = it },
                        modifier = Modifier.semantics { contentDescription = "显示部位取景框" },
                    )
                }
                if (!referencePath.isNullOrBlank()) {
                    Text(when {
                        reference?.first != referencePath -> "正在加载上次照片…"
                        ghost == null -> "上次照片无法读取，请按实时画面构图"
                        else -> "历史照片与轮廓供目视核对"
                    })
                    if (ghost != null) Text(MANUAL_REFERENCE_ALIGNMENT_HINT)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("显示历史叠图", Modifier.weight(1f))
                        Switch(checked = ghostEnabled, onCheckedChange = { ghostEnabled = it }, enabled = ghost != null,
                            modifier = Modifier.semantics { contentDescription = "显示历史叠图" })
                    }
                    if (ghostEnabled && ghost != null) {
                        Text("历史照片透明度 ${(ghostAlpha * 100).roundToInt()}%")
                        Slider(value = ghostAlpha, onValueChange = { ghostAlpha = it }, valueRange = 0f..REFERENCE_PHOTO_MAX_ALPHA,
                            modifier = Modifier.semantics { contentDescription = "历史照片透明度" })
                        Text("调到 0% 时只保留历史轮廓。", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { showGhostSettings = false }) { Text("返回取景") } },
    )
}

/** 手机相机采集：实时门控、坐标映射及生命周期释放。 */
@Composable
@androidx.annotation.OptIn(markerClass = [androidx.camera.view.TransformExperimental::class])
private fun CameraXCaptureScreen(
    openCvReady: Boolean,
    onCaptured: (String, Boolean) -> Unit,
    onCameraError: (String) -> Unit,
    ghost: ReferencePreview?,
    referenceLoading: Boolean,
    ghostEnabled: Boolean,
    ghostAlpha: Float,
    framingGuide: String?,
    onReferenceCaptured: ((String, ReferenceCaptureReason) -> Unit)?,
    screenActive: AtomicBoolean,
    sessionBusy: Boolean,
    onCaptureBusyChanged: (Boolean) -> Unit,
    onCaptureStarted: () -> Boolean,
) {
    val context = LocalContext.current
    val algorithms = (context.applicationContext as VitiligoApplication).algorithms
    val capturesDirectory = remember { (context.applicationContext as VitiligoApplication).capturesDirectory }
    val lifecycleOwner = LocalLifecycleOwner.current
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var imageAnalysis by remember { mutableStateOf<ImageAnalysis?>(null) }
    var cameraProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var liveReport by remember { mutableStateOf<LiveFrameReport?>(null) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var previewView by remember { mutableStateOf<PreviewView?>(null) }
    var previewSize by remember { mutableStateOf(IntSize.Zero) }
    var previewStreaming by remember { mutableStateOf(false) }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val mainExecutor = remember(context) { ContextCompat.getMainExecutor(context) }
    val cameraScreenActive = remember { AtomicBoolean(true) }
    val captureInFlight = remember { AtomicBoolean(false) }
    var captureBusy by remember { mutableStateOf(false) }
    var showReferenceConfirmation by remember { mutableStateOf(false) }
    var referenceReason by rememberSaveable { mutableStateOf<ReferenceCaptureReason?>(null) }
    var showAdvancedQc by rememberSaveable { mutableStateOf(false) }
    val currentCaptured by rememberUpdatedState(onCaptured)
    val currentReferenceCaptured by rememberUpdatedState(onReferenceCaptured)
    val currentCameraError by rememberUpdatedState(onCameraError)
    val currentCaptureBusyChanged by rememberUpdatedState(onCaptureBusyChanged)
    val currentCaptureStarted by rememberUpdatedState(onCaptureStarted)
    var liveClock by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) { while (true) { delay(150); liveClock = android.os.SystemClock.elapsedRealtime() } }
    DisposableEffect(previewView, lifecycleOwner) {
        val stream = previewView?.previewStreamState
        val observer = Observer<PreviewView.StreamState> { previewStreaming = it == PreviewView.StreamState.STREAMING }
        stream?.observe(lifecycleOwner, observer)
        onDispose { stream?.removeObserver(observer) }
    }
    // 页面退出时先标记失效，再解除分析和相机绑定；异步 Provider 回调会检查此标记，避免离屏后重新绑定。
    DisposableEffect(lifecycleOwner, cameraScreenActive) {
        onDispose {
            cameraScreenActive.set(false)
            imageAnalysis?.clearAnalyzer()
            cameraProvider?.unbindAll()
            analysisExecutor.shutdown()
        }
    }
    val now = maxOf(liveClock, android.os.SystemClock.elapsedRealtime())
    val cameraReady = granted && previewStreaming && imageCapture != null && cameraError == null
    val freshReport = liveReport?.takeIf { cameraReady && it.isFreshAt(now) }
    val savingPhoto = captureBusy || sessionBusy
    val crop = remember(ghost, previewSize) { ghost?.centerCrop(previewSize) }
    val needsAlignment = ghost != null || referenceLoading
    var alignment by remember(ghost, ghostEnabled, ghostAlpha, previewSize) { mutableStateOf<ManualLiveAlignment?>(null) }
    val manuallyAligned = alignment?.corners?.matchesMarker(freshReport?.markerCorners.orEmpty(), previewSize) == true
    LaunchedEffect(freshReport?.capturedAtElapsedMs, manuallyAligned) {
        val current = alignment ?: return@LaunchedEffect
        val frame = freshReport
        alignment = when {
            !manuallyAligned || frame == null -> null
            frame.capturedAtElapsedMs <= current.lastFrameAt -> current
            else -> current.copy(
                lastFrameAt = frame.capturedAtElapsedMs,
                stableFrames = if (frame.passesMarkerQualityChecks) minOf(current.stableFrames + 1, frame.stableFrames) else 0,
            )
        }
    }
    fun gateAfterAlignment(report: LiveFrameReport?, aligned: Boolean): LiveFrameReport? {
        if (!needsAlignment || !aligned || report == null) return report
        val stableFrames = minOf(alignment?.stableFrames ?: 0, report.stableFrames)
        return report.copy(stableFrames = stableFrames,
            canCapture = report.canCapture && stableFrames >= LiveCaptureThresholds().minimumStableFrames)
    }
    val decision = liveCaptureDecision(gateAfterAlignment(freshReport, manuallyAligned), cameraReady, savingPhoto, openCvReady, cameraError,
        needsAlignment, manuallyAligned, referenceLoading)
    // 两个入口共用原子锁，连点和确认弹窗都不能绕过正在拍摄的状态。
    /** 复核会话与质量门控并取得拍摄锁，将照片保存到应用私有目录。 */
    fun takePhoto(reason: ReferenceCaptureReason? = null) {
        val referenceOnly = reason != null
        if (!cameraScreenActive.get() || !screenActive.get() || !cameraReady || savingPhoto || captureInFlight.get() ||
            previewView?.previewStreamState?.value != PreviewView.StreamState.STREAMING) return
        val capture = imageCapture ?: return
        if (referenceOnly && currentReferenceCaptured == null) return
        // 即使无贴画面质控通过，也只能从参考照入口拍摄。
        val clickReport = liveReport?.takeIf { it.isFreshAt(android.os.SystemClock.elapsedRealtime()) }
        val clickAligned = alignment?.corners?.matchesMarker(clickReport?.markerCorners.orEmpty(), previewSize) == true
        val markerGatePassed = !referenceOnly && liveCaptureDecision(gateAfterAlignment(clickReport, clickAligned), cameraReady, savingPhoto, openCvReady,
            cameraError, needsAlignment, clickAligned, referenceLoading).canShoot
        if (!referenceOnly && !markerGatePassed) return
        if (!captureInFlight.compareAndSet(false, true)) return
        if (!currentCaptureStarted()) { captureInFlight.set(false); return }
        captureBusy = true
        // 同步通知外层，立即保护系统返回和页头返回，不等待父流程收到照片。
        currentCaptureBusyChanged(true)
        // 应用私有目录保存原图；叠加图只绘制在预览上，不写入照片。
        val file = File(capturesDirectory, "${UUID.randomUUID()}.jpg")
        try {
            check(file.parentFile?.isDirectory == true || file.parentFile?.mkdirs() == true) { "无法创建照片目录" }
            capture.takePicture(ImageCapture.OutputFileOptions.Builder(file).build(), mainExecutor, object : ImageCapture.OnImageSavedCallback {
                /** 将成功保存的照片交给当前会话登记，支持旋转后的旧回调交付。 */
                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                    // 即使旧界面因旋转而销毁，成功结果仍交给存活的 ViewModel 登记草稿。
                    // 成功后保持忙碌，直到父页面接收结果并离开，防止重复提交。
                    if (reason != null) currentReferenceCaptured?.invoke(file.absolutePath, reason)
                    else currentCaptured(file.absolutePath, markerGatePassed)
                }
                /** 清理失败照片并释放拍摄占用，将错误反馈给会话。 */
                override fun onError(exception: ImageCaptureException) {
                    file.delete()
                    captureInFlight.set(false)
                    captureBusy = false
                    currentCaptureBusyChanged(false)
                    currentCameraError("拍照失败：${exception.message ?: "未知错误"}")
                }
            })
        } catch (error: Exception) {
            file.delete()
            captureInFlight.set(false)
            captureBusy = false
            currentCaptureBusyChanged(false)
            currentCameraError("拍照失败：${error.message ?: "未知错误"}")
        }
    }
    Column(Modifier.fillMaxSize()) {
        if (!granted) {
            Text("需要相机权限才能拍摄", Modifier.padding(20.dp))
            Button(onClick = { launcher.launch(Manifest.permission.CAMERA) }, Modifier.padding(horizontal = 20.dp)) { Text("允许相机权限") }
        } else {
            // 预览占用工具栏和紧凑操作栏之外的全部空间，去掉四周留白和圆角裁剪。
            Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                AndroidView(factory = { viewContext ->
                    PreviewView(viewContext).apply {
                        previewView = this
                        implementationMode = ImplementationMode.COMPATIBLE
                        scaleType = ScaleType.FILL_CENTER
                        // AndroidView 不会自动裁剪原生视图。限制 TextureView 的变换画面在预览自身范围内。
                        outlineProvider = android.view.ViewOutlineProvider.BOUNDS
                        clipToOutline = true
                        clipChildren = true
                        val future = ProcessCameraProvider.getInstance(viewContext)
                        future.addListener({
                            if (!cameraScreenActive.get() || !screenActive.get()) return@addListener
                            runCatching {
                                val provider = future.get()
                                doOnLayout {
                                    if (!cameraScreenActive.get() || !screenActive.get()) return@doOnLayout
                                    try {
                                        val viewPort = viewPort ?: error("取景区域尚未布局完成")
                                        val rotation = display?.rotation ?: android.view.Surface.ROTATION_0
                                        val preview = Preview.Builder().setTargetRotation(rotation).build().also { it.surfaceProvider = surfaceProvider }
                                        val capture = ImageCapture.Builder().setTargetRotation(rotation).build()
                                        val analysis = ImageAnalysis.Builder()
                                            .setTargetResolution(android.util.Size(640, 480))
                                            .setTargetRotation(rotation)
                                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                            .build()
                                        if (openCvReady) analysis.setAnalyzer(analysisExecutor, algorithms.live.create { report, sourceTransform ->
                                            if (!cameraScreenActive.get() || !screenActive.get()) return@create
                                            mainExecutor.execute {
                                                if (!cameraScreenActive.get() || !screenActive.get()) return@execute
                                                liveReport = if (report.markerCorners.isEmpty()) report
                                                else {
                                                    val targetTransform = outputTransform
                                                    val mapped = if (sourceTransform != null && targetTransform != null) {
                                                        runCatching {
                                                            val points = report.markerCorners.flatMap { listOf(it.x, it.y) }.toFloatArray()
                                                            CoordinateTransform(sourceTransform, targetTransform).mapPoints(points)
                                                            List(points.size / 2) { i -> LivePoint(points[i * 2], points[i * 2 + 1]) }
                                                        }.getOrNull()
                                                    } else null
                                                    val verified = mapped?.takeIf { points ->
                                                        width == previewSize.width && height == previewSize.height &&
                                                            points.size == 4 && points.all {
                                                                it.x.isFinite() && it.y.isFinite() &&
                                                                    it.x in 0f..width.toFloat() && it.y in 0f..height.toFloat()
                                                            }
                                                    }
                                                    if (verified != null) report.copy(markerCorners = verified)
                                                    else report.copy(markerCorners = emptyList(), markerPixelsPerMm = null,
                                                        canCapture = false, guidance = "正在定位方码，请将标定贴完整移入画面")
                                                }
                                            }
                                        })
                                        // 共用 PreviewView 的 ViewPort，使分析帧和预览视野裁剪一致，后续才能正确映射叠加点。
                                        val group = UseCaseGroup.Builder()
                                            .setViewPort(viewPort)
                                            .addUseCase(preview)
                                            .addUseCase(capture)
                                            .apply { if (openCvReady) addUseCase(analysis) }
                                            .build()
                                        provider.unbindAll()
                                        provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, group)
                                        cameraProvider = provider
                                        imageCapture = capture
                                        imageAnalysis = analysis
                                        cameraError = null
                                    } catch (error: Exception) {
                                        cameraError = "相机初始化失败：${error.message ?: "未知错误"}"
                                    }
                                }
                            }.onFailure { error ->
                                if (cameraScreenActive.get() && screenActive.get()) {
                                    cameraError = "相机初始化失败：${error.message ?: "未知错误"}"
                                }
                            }
                        }, mainExecutor)
                    }
                }, modifier = Modifier.fillMaxSize().clipToBounds().onSizeChanged { previewSize = it })
                if (framingGuide != null) LiveFramingOverlay(framingGuide)
                if (ghostEnabled && ghost != null && crop != null) ReferenceGhost(ghost, crop, ghostAlpha, manuallyAligned)
                Canvas(Modifier.fillMaxSize()) {
                    val report = freshReport
                    if (report?.markerPixelsPerMm != null && report.markerCorners.size == 4) {
                        val corners = report.markerCorners
                        val path = Path().apply {
                            moveTo(corners[0].x, corners[0].y)
                            corners.drop(1).forEach { lineTo(it.x, it.y) }
                            close()
                        }
                        drawPath(path, Color(0xCC102319), style = Stroke(4.dp.toPx()))
                        drawPath(path, Color(0xFF69EA9E), style = Stroke(2.dp.toPx()))
                    }
                }
            }
            Surface(shadowElevation = 4.dp) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                    LiveCaptureStatusRow(decision, enabled = !savingPhoto,
                        onDetails = { showAdvancedQc = true }, modifier = Modifier.fillMaxWidth())
                    Button(
                        onClick = {
                            if (decision.canAlign) {
                                val alignedFrame = liveReport?.takeIf { it.isFreshAt(android.os.SystemClock.elapsedRealtime()) }
                                val current = liveCaptureDecision(alignedFrame, cameraReady, savingPhoto, openCvReady,
                                    cameraError, needsAlignment, false, referenceLoading)
                                if (current.canAlign && alignedFrame != null) alignment = ManualLiveAlignment(
                                    alignedFrame.markerCorners, alignedFrame.capturedAtElapsedMs,
                                )
                            } else takePhoto()
                        },
                        enabled = decision.canAlign || decision.canShoot,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) { Text(decision.buttonLabel, maxLines = 1) }
                    if (onReferenceCaptured != null) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("参考照仅记录外观，不计算面积", Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            TextButton(onClick = { referenceReason = null; showReferenceConfirmation = true },
                                enabled = cameraReady && !savingPhoto, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text("仅拍参考照")
                            }
                        }
                    }
                }
            }
        }
    }
    if (showAdvancedQc) LiveCaptureQualitySheet(decision) {
        showAdvancedQc = false
    }
    if (showReferenceConfirmation && onReferenceCaptured != null) {
        AlertDialog(
            onDismissRequest = { showReferenceConfirmation = false },
            title = { Text("仅拍参考照片") },
        text = {
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("参考照仅记录外观，不计算面积。请选择原因。")
                ReferenceCaptureReason.entries.forEach { option ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(selected = referenceReason == option, role = Role.RadioButton,
                                onClick = { referenceReason = option }),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        RadioButton(selected = referenceReason == option, onClick = null)
                        Text(option.label)
                    }
                }
            }
        },
            confirmButton = {
                TextButton(
                    enabled = cameraReady && !savingPhoto && referenceReason != null,
                    onClick = {
                        referenceReason?.let { reason ->
                            showReferenceConfirmation = false
                            takePhoto(reason)
                        }
                    },
                ) { Text("拍摄参考照片") }
            },
            dismissButton = { TextButton(onClick = { showReferenceConfirmation = false }) { Text("继续调整") } },
        )
    }
}

private data class ManualLiveAlignment(val corners: List<LivePoint>, val lastFrameAt: Long, val stableFrames: Int = 0)

/** 只提供构图参考，不使用框内占比判定距离或标准拍摄资格。 */
@Composable
private fun LiveFramingOverlay(bodySite: String) {
    val aspect = when {
        listOf("额", "脸", "面部", "颊", "头").any { bodySite.contains(it) } -> 1.4f
        listOf("臂", "腿", "肘", "膝").any { bodySite.contains(it) } -> 0.72f
        else -> 1f
    }
    Canvas(Modifier.fillMaxSize().semantics { contentDescription = "部位取景参考" }) {
        val width = minOf(size.width * 0.78f, size.height * 0.56f * aspect)
        val height = width / aspect
        val left = (size.width - width) / 2f
        val top = (size.height - height) / 2f
        val arm = minOf(width, height) * 0.15f
        for (x in listOf(left, left + width)) for (y in listOf(top, top + height)) {
            val corner = Offset(x, y)
            val horizontal = Offset(x + if (x == left) arm else -arm, y)
            val vertical = Offset(x, y + if (y == top) arm else -arm)
            drawLine(Color.Black.copy(alpha = .65f), corner, horizontal, 4.dp.toPx())
            drawLine(Color.Black.copy(alpha = .65f), corner, vertical, 4.dp.toPx())
            drawLine(Color.White.copy(alpha = .9f), corner, horizontal, 2.dp.toPx())
            drawLine(Color.White.copy(alpha = .9f), corner, vertical, 2.dp.toPx())
        }
    }
}

/** 贴片移位、不可见或预览改变后，本次人工对齐确认失效。 */
private fun List<LivePoint>.matchesMarker(current: List<LivePoint>, viewport: IntSize): Boolean {
    if (size != 4 || current.size != 4 || viewport.width <= 0 || viewport.height <= 0) return false
    val tolerance = minOf(viewport.width, viewport.height) * 0.025f
    return indices.all { i ->
        val dx = this[i].x - current[i].x
        val dy = this[i].y - current[i].y
        dx * dx + dy * dy <= tolerance * tolerance
    }
}

private const val MAX_LIVE_REPORT_AGE_MS = 900L

private fun LiveFrameReport.isFreshAt(elapsedMs: Long): Boolean =
    elapsedMs - capturedAtElapsedMs in 0..MAX_LIVE_REPORT_AGE_MS

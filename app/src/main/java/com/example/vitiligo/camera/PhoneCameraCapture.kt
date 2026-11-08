/** 手机采集与复拍构图参考，和持久草稿复核页面分开维护。 */
package com.example.vitiligo.camera

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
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
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.draw.clipToBounds
import androidx.core.content.ContextCompat
import com.example.vitiligo.VitiligoApplication
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 仅使用手机 CameraX 采集，沿用原图复核与保存流程。
 * 仅参考照片通过独立回调交给父流程；父流程应将草稿标记为 referenceOnly，禁用定量分析。
 */
@Composable
fun CameraCaptureScreen(
    openCvReady: Boolean,
    onCaptured: (String, String) -> Unit,
    onCameraError: (String) -> Unit,
    onBack: () -> Unit,
    referencePath: String? = null,
    contextLabel: String = "",
    onReferenceCaptured: ((String, String) -> Unit)? = null,
    sessionBusy: Boolean = false,
    onCaptureStarted: () -> Boolean = { true },
    onImportPhoto: (() -> Unit)? = null,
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
    val currentReferenceCaptured by rememberUpdatedState(onReferenceCaptured)
    val currentError by rememberUpdatedState(onCameraError)
    val currentCaptureStarted by rememberUpdatedState(onCaptureStarted)
    var ghostEnabled by rememberSaveable(referencePath) { mutableStateOf(true) }
    var ghostAlpha by rememberSaveable { mutableFloatStateOf(0.3f) }
    var showGhostSettings by rememberSaveable { mutableStateOf(false) }
    // 原图只在 IO 线程按尺寸采样；路径变化时不展示上一张照片。
    val reference by produceState<Pair<String, Bitmap?>?>(null, referencePath) {
        value = null
        if (!referencePath.isNullOrBlank()) {
            value = referencePath to withContext(Dispatchers.IO) { loadReferencePreview(referencePath) }
        }
    }
    val ghostBitmap = reference?.takeIf { it.first == referencePath }?.second
    // 始终接管系统返回；忙碌时消费事件，不能交给父页面处理。
    BackHandler { if (!captureBusy && !sessionBusy) leaveScreen() }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Surface(Modifier.fillMaxWidth()) {
            // 相册、构图与返回共用一行；长病例名称省略显示，不向下挤占取景区域。
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = leaveScreen, enabled = !captureBusy && !sessionBusy) { Text("返回") }
                Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                    Text("拍照采集", style = MaterialTheme.typography.titleSmall, maxLines = 1)
                    if (contextLabel.isNotBlank()) Text(contextLabel, style = MaterialTheme.typography.bodySmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (!referencePath.isNullOrBlank()) {
                    TextButton(onClick = { showGhostSettings = true }, enabled = !captureBusy && !sessionBusy) { Text("构图") }
                }
                if (onImportPhoto != null) {
                    TextButton(onClick = onImportPhoto, enabled = !captureBusy && !sessionBusy) { Text("相册") }
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
            CameraXCaptureScreen(
                openCvReady,
                { path -> currentCaptured(path, android.os.Build.MODEL) },
                { error -> currentError(error) },
                leaveScreen,
                ghostBitmap,
                ghostEnabled,
                ghostAlpha,
                if (onReferenceCaptured != null) ({ path ->
                    currentReferenceCaptured?.invoke(path, android.os.Build.MODEL)
                }) else null,
                screenActive,
                { busy -> captureBusy = busy },
                { currentCaptureStarted() },
            )
        }
    }
    // 参考图设置不再常驻预览上方；弹窗开关不会改变 PreviewView 的尺寸或坐标映射。
    if (showGhostSettings) AlertDialog(
        onDismissRequest = { showGhostSettings = false },
        title = { Text("复拍构图参考") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("将上次照片半透明叠加，帮助重复构图；不会写入本次原图，也不代表精确配准。")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("上次照片叠加", Modifier.weight(1f))
                    Switch(checked = ghostEnabled, onCheckedChange = { ghostEnabled = it }, enabled = ghostBitmap != null)
                }
                Text(when {
                    reference?.first != referencePath -> "正在加载上次照片…"
                    ghostBitmap == null -> "上次照片无法读取，请按实时画面构图"
                    else -> "参考图已加载"
                })
                if (ghostEnabled && ghostBitmap != null) {
                    Text("叠加不透明度 ${(ghostAlpha * 100).toInt()}%")
                    Slider(value = ghostAlpha, onValueChange = { ghostAlpha = it }, valueRange = 0.1f..0.7f)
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
    onCaptured: (String) -> Unit,
    onCameraError: (String) -> Unit,
    onBack: () -> Unit,
    ghostBitmap: Bitmap?,
    ghostEnabled: Boolean,
    ghostAlpha: Float,
    onReferenceCaptured: ((String) -> Unit)?,
    screenActive: AtomicBoolean,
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
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val mainExecutor = remember(context) { ContextCompat.getMainExecutor(context) }
    val cameraScreenActive = remember { AtomicBoolean(true) }
    val captureInFlight = remember { AtomicBoolean(false) }
    var captureBusy by remember { mutableStateOf(false) }
    var showReferenceConfirmation by remember { mutableStateOf(false) }
    var showAdvancedQc by rememberSaveable { mutableStateOf(false) }
    val currentCaptured by rememberUpdatedState(onCaptured)
    val currentReferenceCaptured by rememberUpdatedState(onReferenceCaptured)
    val currentCameraError by rememberUpdatedState(onCameraError)
    val currentCaptureBusyChanged by rememberUpdatedState(onCaptureBusyChanged)
    val currentCaptureStarted by rememberUpdatedState(onCaptureStarted)
    var liveClock by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) { while (true) { delay(150); liveClock = android.os.SystemClock.elapsedRealtime() } }
    // 页面退出时先标记失效，再解除分析和相机绑定；异步 Provider 回调会检查此标记，避免离屏后重新绑定。
    DisposableEffect(lifecycleOwner, cameraScreenActive) {
        onDispose {
            cameraScreenActive.set(false)
            imageAnalysis?.clearAnalyzer()
            cameraProvider?.unbindAll()
            analysisExecutor.shutdown()
        }
    }
    val currentReport = liveReport
    val fresh = currentReport != null && liveClock - currentReport.capturedAtElapsedMs in 0..MAX_LIVE_REPORT_AGE_MS
    // 界面快门状态要求报告新鲜、质量门控通过且拍照用例已创建；点击回调会再次校验报告时效。
    val cameraReady = granted && imageCapture != null && cameraError == null
    val shutterReady = fresh && currentReport?.canCapture == true && cameraReady && !captureBusy
    val guidance = when {
        captureBusy -> "正在保存照片，请稍候…"
        cameraError != null -> cameraError ?: "相机不可用"
        currentReport == null -> if (openCvReady) "正在启动相机并检测画面…" else "OpenCV 未就绪，实时质量提示不可用"
        fresh -> currentReport.guidance
        else -> "实时检测状态已过期，请等待相机恢复分析。"
    }
    // 两个入口共用原子锁，连点和确认弹窗都不能绕过正在拍摄的状态。
    /** 复核会话与质量门控并取得拍摄锁，将照片保存到应用私有目录。 */
    fun takePhoto(referenceOnly: Boolean) {
        if (!cameraScreenActive.get() || !screenActive.get() || !cameraReady || captureInFlight.get()) return
        val capture = imageCapture ?: return
        if (referenceOnly && currentReferenceCaptured == null) return
        if (!referenceOnly) {
            val report = liveReport
            val reportAge = report?.let { android.os.SystemClock.elapsedRealtime() - it.capturedAtElapsedMs }
            if (report?.canCapture != true || reportAge == null || reportAge !in 0..MAX_LIVE_REPORT_AGE_MS) {
                report?.let { liveReport = it.copy(canCapture = false, guidance = "拍摄条件已过期，请等待实时检测恢复") }
                return
            }
        }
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
                    if (referenceOnly) currentReferenceCaptured?.invoke(file.absolutePath)
                    else currentCaptured(file.absolutePath)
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
            OutlinedButton(onClick = onBack, enabled = !captureBusy, modifier = Modifier.padding(20.dp)) { Text("返回") }
        } else {
            // 预览占用工具栏和紧凑操作栏之外的全部空间，去掉四周留白和圆角裁剪。
            Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                AndroidView(factory = { viewContext ->
                    PreviewView(viewContext).apply {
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
                                post {
                                    if (!cameraScreenActive.get() || !screenActive.get()) return@post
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
                                        analysis.setAnalyzer(analysisExecutor, algorithms.live.create { report, sourceTransform ->
                                            if (!cameraScreenActive.get() || !screenActive.get()) return@create
                                            mainExecutor.execute {
                                                if (!cameraScreenActive.get() || !screenActive.get()) return@execute
                                                val targetTransform = outputTransform
                                                val mapped = if (report.markerCorners.isEmpty() && report.targetCorners.isEmpty()) {
                                                    // 无标定贴报告不含覆盖多边形；保留曝光、清晰度和稳定性门控结果。
                                                    report
                                                } else if (sourceTransform != null && targetTransform != null && report.markerCorners.size == 4 && report.targetCorners.size == 4) {
                                                    runCatching {
                                                        val transform = CoordinateTransform(sourceTransform, targetTransform)
                                                        /** 把分析帧角点映射到预览像素坐标，使叠加框与取景一致。 */
                                                        fun map(points: List<LivePoint>): List<LivePoint> {
                                                            val coordinates = points.flatMap { listOf(it.x, it.y) }.toFloatArray()
                                                            transform.mapPoints(coordinates)
                                                            return coordinates.toList().chunked(2).map { LivePoint(it[0], it[1]) }
                                                        }
                                                        report.copy(markerCorners = map(report.markerCorners), targetCorners = map(report.targetCorners))
                                                    }.getOrElse { report.copy(markerCorners = emptyList(), targetCorners = emptyList(), canCapture = false, guidance = "预览坐标定位失败，请重新对准标定贴") }
                                                } else report.copy(markerCorners = emptyList(), targetCorners = emptyList(), canCapture = false, guidance = "正在建立预览坐标，请稍候")
                                                liveReport = mapped
                                            }
                                        })
                                        // 共用 PreviewView 的 ViewPort，使分析帧和预览视野裁剪一致，后续才能正确映射叠加点。
                                        val group = UseCaseGroup.Builder()
                                            .setViewPort(viewPort)
                                            .addUseCase(preview)
                                            .addUseCase(capture)
                                            .addUseCase(analysis)
                                            .build()
                                        provider.unbindAll()
                                        provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, group)
                                        cameraProvider = provider
                                        imageCapture = capture
                                        imageAnalysis = analysis
                                        cameraError = null
                                    } catch (error: Exception) {
                                        cameraError = "相机初始化失败：${error.message ?: "未知错误"}"
                                        if (cameraScreenActive.get() && screenActive.get()) currentCameraError(cameraError!!)
                                    }
                                }
                            }.onFailure { error ->
                                if (cameraScreenActive.get() && screenActive.get()) {
                                    cameraError = "相机初始化失败：${error.message ?: "未知错误"}"
                                    currentCameraError(cameraError!!)
                                }
                            }
                        }, mainExecutor)
                    }
                }, modifier = Modifier.fillMaxSize().clipToBounds())
                if (ghostEnabled && ghostBitmap != null) {
                    // 与 FILL_CENTER 预览共用同一裁剪容器，仅作视觉构图参考。
                    Image(
                        bitmap = ghostBitmap.asImageBitmap(),
                        contentDescription = "上次照片：仅作构图视觉引导",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                        alpha = ghostAlpha,
                    )
                }
                Canvas(Modifier.fillMaxSize()) {
                    val report = liveReport
                    val corners = report?.targetCorners.orEmpty()
                    if (fresh && report != null && corners.size == 4) {
                        val path = androidx.compose.ui.graphics.Path().apply {
                            moveTo(corners[0].x, corners[0].y)
                            corners.drop(1).forEach { lineTo(it.x, it.y) }
                            close()
                        }
                        drawPath(path, if (report.canCapture) Color.Green else Color.Yellow, style = Stroke(3.dp.toPx()))
                        report.markerCorners.forEach { drawCircle(Color.Magenta, 5.dp.toPx(), androidx.compose.ui.geometry.Offset(it.x, it.y)) }
                    }
                }
            }
            Surface(shadowElevation = 4.dp) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                    // 关键原因仍然可见，完整内容放进弹窗，不随质控展开而挤小画面。
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(guidance, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                            minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            color = if (cameraError != null || (!fresh && currentReport != null)) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                        TextButton(onClick = { showAdvancedQc = true }, enabled = !captureBusy) { Text("详情") }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(onClick = { takePhoto(referenceOnly = false) }, enabled = shutterReady,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                            Text(if (captureBusy) "正在保存…" else "拍照")
                        }
                        if (onReferenceCaptured != null) {
                            OutlinedButton(
                                onClick = { if (cameraReady && !captureInFlight.get()) showReferenceConfirmation = true },
                                enabled = cameraReady && !captureBusy,
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            ) { Text("仅保存参考") }
                        }
                    }
                }
            }
        }
    }
    if (showAdvancedQc) AlertDialog(
        onDismissRequest = { showAdvancedQc = false },
        title = { Text("拍摄检查详情") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(guidance)
                if (currentReport != null && fresh) {
                    if (currentReport.markerId != null) {
                        Text("标定贴占比 ${currentReport.targetSizeRatio?.times(100)?.let { "%.1f".format(it) } ?: "—"}% · 透视对称度 ${currentReport.perspectiveRatio?.times(100)?.let { "%.1f".format(it) } ?: "—"}%")
                        Text("参考色块：${if (currentReport.referenceBlocksVisible == true) "可见" else "未通过"} · 灰阶对比 ${currentReport.referenceBlockContrast?.let { "%.1f".format(it) } ?: "—"}")
                    } else {
                        Text("未检测到标定贴：距离、角度、面积尺度和颜色校正不可用。", color = MaterialTheme.colorScheme.tertiary)
                    }
                    Text("画面曝光 ${(currentReport.meanExposure?.times(100))?.toInt() ?: 0}% · 高光裁切 ${(currentReport.clippedPixelRatio?.times(100))?.toInt() ?: 0}% · 清晰度 ${"%.1f".format(currentReport.sharpness ?: 0.0)}")
                    Text("拍摄提示为工程参考，需在目标手机上验证。", style = MaterialTheme.typography.bodySmall)
                } else Text("暂无有效的实时质控数据", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = { showAdvancedQc = false }) { Text("返回取景") } },
    )
    if (showReferenceConfirmation && onReferenceCaptured != null) {
        AlertDialog(
            onDismissRequest = { showReferenceConfirmation = false },
            title = { Text("仅保存参考照片") },
            text = { Text("此操作不要求质量检查通过，照片仅供外观记录与复拍构图参考，不用于定量分析。确认仅保存参考照片？") },
            confirmButton = {
                TextButton(
                    enabled = cameraReady && !captureBusy,
                    onClick = {
                        showReferenceConfirmation = false
                        takePhoto(referenceOnly = true)
                    },
                ) { Text("确认仅保存参考照片") }
            },
            dismissButton = { TextButton(onClick = { showReferenceConfirmation = false }) { Text("继续调整") } },
        )
    }
}

private const val MAX_LIVE_REPORT_AGE_MS = 900L

/** 参考图限长边解码并修正 EXIF 方向，避免在主线程加载完整原图。 */
private fun loadReferencePreview(path: String): Bitmap? = try {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) null else {
        var sampleSize = 1
        while (bounds.outWidth / sampleSize > 1600 || bounds.outHeight / sampleSize > 1600) sampleSize *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val bitmap = BitmapFactory.decodeFile(path, options)
        if (bitmap == null) null else {
            val orientation = runCatching {
                ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
            val matrix = Matrix().apply {
                when (orientation) {
                    ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
                    ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
                    ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
                    ExifInterface.ORIENTATION_TRANSPOSE -> { setRotate(90f); postScale(-1f, 1f) }
                    ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
                    ExifInterface.ORIENTATION_TRANSVERSE -> { setRotate(-90f); postScale(-1f, 1f) }
                    ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(270f)
                }
            }
            if (matrix.isIdentity) bitmap else {
                Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true).also {
                    if (it !== bitmap) bitmap.recycle()
                }
            }
        }
    }
} catch (_: Exception) {
    null
}

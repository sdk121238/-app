/**
 * CameraX 采集与照片复核界面。
 * 相机阶段把预览、全分辨率拍照和低分辨率实时分析绑定到同一 ViewPort，保证叠加框与预览坐标一致；
 * 只有最新质量报告通过、坐标映射成功且稳定帧数达标时才开放快门。复核阶段在原图上人工勾画病灶，
 * 结合 ArUco 或手动尺度、邻近正常皮肤参考完成基础面积/颜色计算，最后由上层保存记录和离线任务。
 */
package com.example.vitiligo.camera

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.domain.analysis.BasicCalibrationAnalyzer
import com.example.vitiligo.domain.analysis.BasicLesionAnalyzer
import com.example.vitiligo.domain.model.CaptureRecord
import com.example.vitiligo.domain.model.LabColor
import com.example.vitiligo.domain.model.RgbColor
import com.example.vitiligo.domain.repository.OfflineCaptureWorkflow
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.hypot

/** 相机预览和原图保存。失败时把可读错误交给上层显示。 */
@Composable
fun CameraCaptureScreen(openCvReady: Boolean, onCaptured: (String, String) -> Unit, onCameraError: (String) -> Unit, onBack: () -> Unit) {
    // 必须先选设备再创建相机预览；独立选择页不包含 AndroidView，避免手机预览遮挡选择入口。
    var source by rememberSaveable { mutableStateOf<CameraSource?>(null) }
    if (source == null) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("选择采集相机", style = MaterialTheme.typography.headlineSmall)
            Text("选择设备后才会启动相机。使用外接相机时，请连接设备并允许 USB 访问。")
            Button(onClick = { source = CameraSource.PHONE_CAMERAX }, modifier = Modifier.fillMaxWidth()) { Text("使用手机相机") }
            OutlinedButton(onClick = { source = CameraSource.ORBBEC }, modifier = Modifier.fillMaxWidth()) { Text("使用 Orbbec Gemini") }
            OutlinedButton(onClick = onBack) { Text("返回病灶") }
        }
        return
    }
    // 系统返回键先退出当前预览并释放设备，再回到选择页；不依赖预览上方按钮可见。
    BackHandler { source = null }
    // 切换栏独立占位并绘制在采集内容之上；避开系统状态栏，防止预览启动后覆盖按钮或点击区域。
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Surface(Modifier.fillMaxWidth().zIndex(1f), color = MaterialTheme.colorScheme.surface) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(source == CameraSource.PHONE_CAMERAX, { source = CameraSource.PHONE_CAMERAX }, label = { Text("手机相机") })
                FilterChip(source == CameraSource.ORBBEC, { source = CameraSource.ORBBEC }, label = { Text("Orbbec Gemini") })
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
            when (source) {
                CameraSource.PHONE_CAMERAX -> CameraXCaptureScreen(openCvReady, { path -> onCaptured(path, android.os.Build.MODEL) }, onCameraError, onBack)
                CameraSource.ORBBEC -> OrbbecCaptureScreen(onCaptured, onCameraError, onBack)
                null -> Unit
            }
        }
    }
}

/** 保留原 CameraX 采集实现，作为手机相机默认适配路径。 */
@Composable
private fun CameraXCaptureScreen(openCvReady: Boolean, onCaptured: (String) -> Unit, onCameraError: (String) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var imageAnalysis by remember { mutableStateOf<ImageAnalysis?>(null) }
    var cameraProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var previewView by remember { mutableStateOf<PreviewView?>(null) }
    var liveReport by remember { mutableStateOf<LiveFrameReport?>(null) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val mainExecutor = remember(context) { ContextCompat.getMainExecutor(context) }
    val cameraScreenActive = remember { AtomicBoolean(true) }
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
    val fresh = currentReport != null && liveClock - currentReport.capturedAtElapsedMs <= MAX_LIVE_REPORT_AGE_MS
    // 界面快门状态要求报告新鲜、质量门控通过且拍照用例已创建；点击回调会再次校验报告时效。
    val shutterReady = fresh && currentReport?.canCapture == true && imageCapture != null
    Column(Modifier.fillMaxSize()) {
        if (!granted) {
            Text("需要相机权限才能拍摄", Modifier.padding(20.dp))
            Button(onClick = { launcher.launch(Manifest.permission.CAMERA) }, Modifier.padding(horizontal = 20.dp)) { Text("允许相机权限") }
            OutlinedButton(onClick = onBack, Modifier.padding(20.dp)) { Text("返回") }
        } else {
            Box(Modifier.weight(1f).fillMaxWidth().padding(8.dp).clipToBounds()) {
                AndroidView(factory = { viewContext ->
                    PreviewView(viewContext).apply {
                        implementationMode = ImplementationMode.COMPATIBLE
                        scaleType = ScaleType.FILL_CENTER
                        // AndroidView 不会自动裁剪原生视图。限制 TextureView 的变换画面在预览自身范围内。
                        outlineProvider = android.view.ViewOutlineProvider.BOUNDS
                        clipToOutline = true
                        clipChildren = true
                        previewView = this
                        val future = ProcessCameraProvider.getInstance(viewContext)
                        future.addListener({
                            if (!cameraScreenActive.get()) return@addListener
                            runCatching {
                                val provider = future.get()
                                post {
                                    if (!cameraScreenActive.get()) return@post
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
                                        analysis.setAnalyzer(analysisExecutor, LiveCaptureAnalyzer { report, sourceTransform ->
                                            if (!cameraScreenActive.get()) return@LiveCaptureAnalyzer
                                            mainExecutor.execute {
                                                if (!cameraScreenActive.get()) return@execute
                                                val targetTransform = outputTransform
                                            val mapped = if (report.markerCorners.isEmpty() && report.targetCorners.isEmpty()) {
                                                // 无标定贴报告不含覆盖多边形；保留曝光、清晰度和稳定性门控结果。
                                                report
                                            } else if (sourceTransform != null && targetTransform != null && report.markerCorners.size == 4 && report.targetCorners.size == 4) {
                                                    runCatching {
                                                        val transform = CoordinateTransform(sourceTransform, targetTransform)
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
                                        onCameraError(cameraError!!)
                                    }
                                }
                            }.onFailure { error ->
                                cameraError = "相机初始化失败：${error.message ?: "未知错误"}"
                                onCameraError(cameraError!!)
                            }
                        }, mainExecutor)
                    }
                }, modifier = Modifier.fillMaxSize().clipToBounds())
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
            Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        when { currentReport == null -> if (openCvReady) "正在启动相机并检测画面…" else "OpenCV 未就绪，实时质量提示不可用"; fresh -> currentReport.guidance; else -> "实时检测状态已过期，请等待相机恢复分析。" },
                        style = MaterialTheme.typography.titleSmall,
                        color = if (fresh || currentReport == null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
                    )
                    if (currentReport != null) {
                        if (fresh) {
                            if (currentReport.markerId != null) {
                                Text("标定贴占比 ${currentReport.targetSizeRatio?.times(100)?.let { "%.1f".format(it) } ?: "—"}% · 透视对称度 ${currentReport.perspectiveRatio?.times(100)?.let { "%.1f".format(it) } ?: "—"}%")
                                Text("参考色块：${if (currentReport.referenceBlocksVisible == true) "可见" else "未通过"} · 灰阶对比 ${currentReport.referenceBlockContrast?.let { "%.1f".format(it) } ?: "—"}")
                            } else {
                                Text("未检测到标定贴：距离、角度、面积尺度和颜色校正不可用；可拍照，分析时需手动标定。", color = MaterialTheme.colorScheme.tertiary)
                            }
                            Text("画面曝光 ${(currentReport.meanExposure?.times(100))?.toInt() ?: 0}% · 高光裁切 ${(currentReport.clippedPixelRatio?.times(100))?.toInt() ?: 0}% · 清晰度 ${"%.1f".format(currentReport.sharpness ?: 0.0)}")
                            Text("拍摄提示为工程参考，需在目标手机上验证。", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            cameraError?.let { Text(it, Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error) }
            Button(onClick = {
                val capture = imageCapture ?: return@Button onCameraError("相机尚未准备完成")
                val clickReport = liveReport
                val reportAge = clickReport?.let { android.os.SystemClock.elapsedRealtime() - it.capturedAtElapsedMs }
                if (clickReport?.canCapture != true || reportAge == null || reportAge !in 0..MAX_LIVE_REPORT_AGE_MS) {
                    clickReport?.let { liveReport = it.copy(canCapture = false, guidance = "拍摄条件已过期，请等待实时检测恢复") }
                    return@Button
                }
                // 使用应用私有目录保存原图；不申请公共存储权限，也不会因卸载外部文件管理而丢失路径语义。
                val file = File(context.filesDir, "captures/${System.currentTimeMillis()}.jpg").apply { parentFile?.mkdirs() }
                capture.takePicture(ImageCapture.OutputFileOptions.Builder(file).build(), mainExecutor, object : ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) = ContextCompat.getMainExecutor(context).execute { onCaptured(file.absolutePath) }
                    override fun onError(exception: ImageCaptureException) = ContextCompat.getMainExecutor(context).execute { onCameraError("拍照失败：${exception.message ?: "未知错误"}") }
                })
            }, enabled = shutterReady, modifier = Modifier.fillMaxWidth().padding(16.dp)) { Text(if (shutterReady) "条件合格 · 拍照" else "等待曝光、清晰度和稳定性检查") }
        }
    }
}

/** 外接 Orbbec 使用 SDK 彩色帧作预览和原图来源，拍后仍进入同一个人工复核与 Room 离线保存流程。 */
@Composable
private fun OrbbecCaptureScreen(onCaptured: (String, String) -> Unit, onCameraError: (String) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val controller = remember(context) { OrbbecCameraController(context) }
    val scope = rememberCoroutineScope()
    val state by controller.state.collectAsState()
    val bitmap by controller.latestBitmap.collectAsState()
    var saving by remember { mutableStateOf(false) }
    var frameClock by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(controller) { while (true) { delay(150); frameClock = android.os.SystemClock.elapsedRealtime() } }
    val frameFresh = state.frameAtElapsedMs > 0 && frameClock - state.frameAtElapsedMs in 0..1000L
    LaunchedEffect(controller) { controller.connect() }
    DisposableEffect(controller) { onDispose { controller.close() } }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(state.message, Modifier.padding(horizontal = 16.dp), color = if (state.error == null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error)
        state.firmware?.let { Text("设备 ${state.deviceName ?: "Orbbec"} · 固件 $it", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall) }
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp).background(Color.Black), contentAlignment = androidx.compose.ui.Alignment.Center) {
            if (bitmap != null) Image(bitmap!!.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            else Text("连接 Gemini 215，并在 Android USB 授权弹窗中允许访问", color = Color.White, modifier = Modifier.padding(24.dp))
        }
        Text("Orbbec 原图会进入同一标定、病灶勾画和本地保存流程。实时质量框与拍摄门控目前由手机 CameraX 提供。", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
        Button(
            enabled = bitmap != null && frameFresh && state.error == null && !saving,
            onClick = {
                val current = bitmap ?: return@Button
                if (android.os.SystemClock.elapsedRealtime() - state.frameAtElapsedMs !in 0..1000L) return@Button
                saving = true
                scope.launch {
                    val file = File(context.filesDir, "captures/${System.currentTimeMillis()}_orbbec.jpg").apply { parentFile?.mkdirs() }
                    val saved = withContext(Dispatchers.IO) {
                        runCatching {
                            file.outputStream().use { check(current.compress(Bitmap.CompressFormat.JPEG, 100, it)) { "JPEG 编码失败" } }
                            check(file.length() > 0) { "照片文件为空" }
                            file
                        }.onFailure { file.delete() }
                    }
                    saving = false
                    saved.onSuccess { onCaptured(it.absolutePath, "Orbbec ${state.deviceName ?: "Gemini"} ${state.firmware.orEmpty()}") }
                        .onFailure { onCameraError("保存 Orbbec 原图失败：${it.message}") }
                }
            },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        ) { Text(if (saving) "正在保存原图…" else "拍摄并进入分析") }
        OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { Text("返回") }
    }
}

private const val MAX_LIVE_REPORT_AGE_MS = 900L

/** 将照片交给轮廓编辑器，分析完成后写入 Room 和离线上传队列。 */
@Composable
fun CaptureSessionScreen(lesionId: String, onBack: () -> Unit) {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    val scope = rememberCoroutineScope()
    var capturedPath by remember { mutableStateOf<String?>(null) }
    var capturedDevice by remember { mutableStateOf(android.os.Build.MODEL) }
    var error by remember { mutableStateOf<String?>(null) }
    var resultText by remember { mutableStateOf<String?>(null) }
    when {
        resultText != null -> Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(resultText!!)
            Button(onClick = onBack) { Text("返回病灶") }
        }
        capturedPath == null -> {
            CameraCaptureScreen(app.openCvReady, { path, device -> capturedPath = path; capturedDevice = device }, { error = it }, onBack)
            error?.let { Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) }
        }
        else -> CaptureReviewScreen(capturedPath!!, app.openCvReady, onBack, onRetake = { capturedPath = null }) { calibration, analysis, path ->
            // 先持久化采集记录，再创建本地上传任务；保存失败时向用户展示错误，不伪装成功。
            scope.launch {
                val record = CaptureRecord(UUID.randomUUID().toString(), lesionId, path, System.currentTimeMillis(), calibration, analysis, capturedDevice)
                val saved = OfflineCaptureWorkflow(app.captures, app.uploads).saveCapture(record)
                resultText = if (saved.isSuccess) "已保存原图、标定信息和分析结果，并加入待上传队列\n面积：${analysis.areaMm2} mm²\n综合色差：${analysis.colorDifference}" else "保存失败：${saved.exceptionOrNull()?.message}"
            }
        }
    }
}

/** 使用真实照片像素和用户勾画的多边形完成基础分析。 */
@Composable
private fun CaptureReviewScreen(imagePath: String, openCvReady: Boolean, onBack: () -> Unit, onRetake: () -> Unit, onAnalyze: (com.example.vitiligo.domain.model.CalibrationInfo, com.example.vitiligo.domain.model.AnalysisResult, String) -> Unit) {
    val bitmap = remember(imagePath) { BitmapFactory.decodeFile(imagePath) }
    val marker by produceState(MarkerInspection(false, null), bitmap, openCvReady) {
        value = if (bitmap == null || !openCvReady) MarkerInspection(true, null)
        else MarkerInspection(true, withContext(Dispatchers.Default) { detectCalibrationTarget(bitmap) })
    }
    val quality by produceState<ImageQualityReport?>(initialValue = null, bitmap) {
        value = bitmap?.let { withContext(Dispatchers.Default) { inspectImageQuality(it) } }
    }
    // 所有标注点使用照片原始像素坐标；屏幕绘制时单独缩放，因此预览布局变化不会改变分析几何。
    var points by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var scalePoints by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var referencePoint by remember { mutableStateOf<Offset?>(null) }
    var mode by remember { mutableStateOf("lesion") }
    var markerWidthMm by remember { mutableStateOf("10") }
    var imageSize by remember { mutableStateOf(IntSize.Zero) }
    var error by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("照片分析：标定、勾画病灶并选取邻近正常皮肤", style = MaterialTheme.typography.titleMedium)
        if (bitmap != null) {
            // 点击坐标从当前显示区域换算回原图像素，再依据 mode 更新病灶点、手动尺度端点或参考点。
            Box(Modifier.fillMaxWidth().aspectRatio(bitmap.width.toFloat() / bitmap.height.toFloat()).background(Color.Black).onSizeChanged { imageSize = it }.pointerInput(mode, imageSize) { detectTapGestures { tap ->
                if (imageSize.width > 0 && imageSize.height > 0) {
                    val imagePoint = Offset(tap.x * bitmap.width / imageSize.width, tap.y * bitmap.height / imageSize.height)
                    when (mode) { "scale" -> scalePoints = if (scalePoints.size >= 2) listOf(imagePoint) else scalePoints + imagePoint; "reference" -> referencePoint = imagePoint; else -> points = points + imagePoint }
                }
            } }) {
                Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                Canvas(Modifier.fillMaxSize()) {
                    fun screen(p: Offset) = Offset(p.x * size.width / bitmap.width, p.y * size.height / bitmap.height)
                    val displayPoints = points.map(::screen)
                    if (displayPoints.size > 1) {
                        val path = Path().apply { moveTo(displayPoints.first().x, displayPoints.first().y); displayPoints.drop(1).forEach { lineTo(it.x, it.y) } }
                        drawPath(path, Color.Red, style = androidx.compose.ui.graphics.drawscope.Stroke(4f))
                    }
                    displayPoints.forEach { drawCircle(Color.Yellow, 8f, it) }
                    val markerDisplay = marker.result?.corners.orEmpty().map(::screen)
                    if (markerDisplay.size == 4) {
                        val markerPath = Path().apply { moveTo(markerDisplay[0].x, markerDisplay[0].y); markerDisplay.drop(1).forEach { lineTo(it.x, it.y) }; close() }
                        drawPath(markerPath, Color.Magenta, style = androidx.compose.ui.graphics.drawscope.Stroke(3f))
                    }
                    val scaleDisplay = scalePoints.map(::screen)
                    if (scaleDisplay.size == 2) drawLine(Color.Cyan, scaleDisplay[0], scaleDisplay[1], 4f)
                    scaleDisplay.forEach { drawCircle(Color.Cyan, 8f, it) }
                    referencePoint?.let { drawCircle(Color.Green, 10f, screen(it)) }
                }
            }
            quality?.let { report ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("拍摄质量参考：${(report.score * 100).toInt()} 分")
                        Text("曝光均值 ${(report.meanExposure * 100).toInt()}% · 边缘细节 ${"%.2f".format(report.edgeEnergy)}")
                        if (report.warnings.isEmpty()) Text("未发现明显曝光或清晰度异常；仍请确认标定贴完整可见、与皮肤处于同一平面且镜头正对拍摄区域。")
                        else report.warnings.forEach { Text("• $it", color = MaterialTheme.colorScheme.error) }
                        Text("此提示为基础图像启发式检查，不能替代人工确认或临床质量验证。", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        if (!openCvReady) Text("自动标定组件未能初始化；可继续使用手动标定。", color = MaterialTheme.colorScheme.error)
        else if (!marker.finished) LinearProgressIndicator(Modifier.fillMaxWidth())
        else marker.result?.let { result ->
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) {
                Text(if (result.detected) "已识别标准贴片 ID 0 · 自动比例 ${"%.2f".format(result.pixelsPerMm)} px/mm" else "未完成自动标定：${result.failureReason ?: "请检查标定贴"}")
                if (result.detected) Text(if (result.colorCorrection != null) "灰阶参考块已采样，将应用基础颜色校正。" else "比例尺可用；灰阶块未通过检查，颜色不校正。")
                Text("标定贴需平整并与皮肤处于同一平面；结果仅供随访参考。", style = MaterialTheme.typography.bodySmall)
            } }
        }
        Text("点击模式：${when(mode) { "scale" -> "标定尺两端 (${scalePoints.size}/2)"; "reference" -> "正常皮肤参考点"; else -> "病灶轮廓 (${points.size} 点)" }}")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(mode == "lesion", { mode = "lesion" }, label = { Text("勾画病灶") })
            FilterChip(mode == "scale", { mode = "scale" }, label = { Text("标定尺") })
            FilterChip(mode == "reference", { mode = "reference" }, label = { Text("正常皮肤") })
        }
        if (marker.result?.detected != true) OutlinedTextField(markerWidthMm, { markerWidthMm = it }, label = { Text("手动标定尺实际长度 mm") }, modifier = Modifier.fillMaxWidth())
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { when(mode) { "scale" -> scalePoints = scalePoints.dropLast(1); "reference" -> referencePoint = null; else -> points = points.dropLast(1) } }) { Text("撤销/清除当前点") }
            Button(onClick = {
                if (bitmap == null || points.size < 3) { error = "请至少点击 3 个轮廓点"; return@Button }
                val automatic = marker.result?.takeIf { it.detected }
                if (automatic == null && scalePoints.size != 2) { error = "自动识别未成功，请切换到标定尺模式，点击标定物两端"; return@Button }
                if (referencePoint == null) { error = "请切换到正常皮肤模式，点击病灶旁正常皮肤"; return@Button }
                // 优先使用贴片内置尺寸；只有自动检测不可用时才允许用户输入实际长度并点选两端。
                val calibration = if (automatic != null) {
                    val refs = automatic.swatchRgb.filter { it.r in 0..255 && it.g in 0..255 && it.b in 0..255 }.map(::rgbToLab)
                    com.example.vitiligo.domain.model.CalibrationInfo("aruco-4x4-50-id-0", 20.0, automatic.pixelsPerMm!!, refs, quality?.score ?: 0.0, automatic.swatchRgb, automatic.colorCorrection)
                } else {
                    val mm = markerWidthMm.toDoubleOrNull()
                    val px = hypot((scalePoints[1].x - scalePoints[0].x).toDouble(), (scalePoints[1].y - scalePoints[0].y).toDouble())
                    if (mm == null || mm <= 0 || px < 1) { error = "请输入有效标定物长度并重新标定"; return@Button }
                    BasicCalibrationAnalyzer().analyze("manual-marker", mm, px).getOrThrow().copy(qualityScore = quality?.score ?: 0.0)
                }
                val correction = calibration.colorCorrection
                // 病灶颜色与邻近正常皮肤均采用同一拍照校正参数，减少两者因整体色偏造成的差异。
                val average = averageColor(bitmap, points, correction) ?: run { error = "轮廓内没有有效像素，请重新勾画"; return@Button }
                val refPixel = referencePoint!!.let { bitmap.getPixel(it.x.toInt().coerceIn(0, bitmap.width - 1), it.y.toInt().coerceIn(0, bitmap.height - 1)) }
                val refRgb = RgbColor(android.graphics.Color.red(refPixel), android.graphics.Color.green(refPixel), android.graphics.Color.blue(refPixel))
                val ref = rgbToLab(correction?.apply(refRgb) ?: refRgb)
                val analysis = BasicLesionAnalyzer().analyze(polygonArea(points).toInt(), average, ref, calibration)
                    .copy(algorithmVersion = if (automatic != null) "v1-aruco-basic" else "v1-manual-basic")
                onAnalyze(calibration, analysis, imagePath)
            }) { Text("计算并保存") }
        }
        OutlinedButton(onClick = onRetake, modifier = Modifier.fillMaxWidth()) { Text("重拍照片") }
        OutlinedButton(onClick = onBack) { Text("取消") }
    }
}

/** 多边形鞋带公式，得到用户勾画轮廓的像素面积。 */
private fun polygonArea(points: List<Offset>): Double = abs(points.indices.sumOf { index ->
    val next = points[(index + 1) % points.size]
    (points[index].x.toDouble() * next.y) - (next.x.toDouble() * points[index].y)
}) / 2.0

/** 在轮廓包围盒内采样真实图像像素，生成 V1 简化 Lab 值。 */
private data class MarkerInspection(val finished: Boolean, val result: MarkerDetectionResult?)

/** 在轮廓内采样并先应用标定贴生成的 RGB 线性校正，再转换为 Lab。 */
private fun averageColor(bitmap: Bitmap, points: List<Offset>, correction: com.example.vitiligo.domain.model.ColorCorrection?): LabColor? {
    val minX = points.minOf { it.x }.toInt().coerceIn(0, bitmap.width - 1); val maxX = points.maxOf { it.x }.toInt().coerceIn(0, bitmap.width - 1)
    val minY = points.minOf { it.y }.toInt().coerceIn(0, bitmap.height - 1); val maxY = points.maxOf { it.y }.toInt().coerceIn(0, bitmap.height - 1)
    var total = 0L; var r = 0L; var g = 0L; var b = 0L
    val stride = ((maxX - minX + maxY - minY) / 800).coerceAtLeast(1)
    for (y in minY..maxY step stride) for (x in minX..maxX step stride) if (insidePolygon(x.toFloat(), y.toFloat(), points)) {
        val color = bitmap.getPixel(x, y); r += android.graphics.Color.red(color); g += android.graphics.Color.green(color); b += android.graphics.Color.blue(color); total++
    }
    if (total == 0L) return null
    val rgb = RgbColor((r / total).toInt(), (g / total).toInt(), (b / total).toInt())
    val adjusted = correction?.apply(rgb) ?: rgb
    return rgbToLab(android.graphics.Color.rgb(adjusted.r, adjusted.g, adjusted.b))
}

/** Convert sRGB to CIE Lab using the D65 reference white. */
private fun rgbToLab(color: Int): LabColor {
    fun linear(value: Int): Double { val v = value / 255.0; return if (v <= 0.04045) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4) }
    val r = linear(android.graphics.Color.red(color)); val g = linear(android.graphics.Color.green(color)); val b = linear(android.graphics.Color.blue(color))
    val x = (0.4124564 * r + 0.3575761 * g + 0.1804375 * b) / 0.95047
    val y = 0.2126729 * r + 0.7151522 * g + 0.0721750 * b
    val z = (0.0193339 * r + 0.1191920 * g + 0.9503041 * b) / 1.08883
    fun f(v: Double) = if (v > 0.008856) Math.cbrt(v) else 7.787 * v + 16.0 / 116.0
    val fx = f(x); val fy = f(y); val fz = f(z)
    return LabColor(116 * fy - 16, 500 * (fx - fy), 200 * (fy - fz))
}

/** Convert a byte RGB sample to the shared integer-color Lab conversion. */
private fun rgbToLab(color: RgbColor): LabColor = rgbToLab(android.graphics.Color.rgb(color.r, color.g, color.b))

private fun insidePolygon(x: Float, y: Float, points: List<Offset>): Boolean {
    var inside = false
    for (i in points.indices) { val j = (i + points.size - 1) % points.size; val pi = points[i]; val pj = points[j]; if ((pi.y > y) != (pj.y > y) && x < (pj.x - pi.x) * (y - pi.y) / (pj.y - pi.y) + pi.x) inside = !inside }
    return inside
}

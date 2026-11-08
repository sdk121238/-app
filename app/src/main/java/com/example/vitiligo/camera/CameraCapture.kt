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
import androidx.compose.runtime.saveable.listSaver
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.PickVisualMediaRequest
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
import androidx.core.content.ContextCompat
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.algorithms.*
import com.example.vitiligo.domain.model.ImagePoint
import com.example.vitiligo.domain.model.LesionAnnotation
import com.example.vitiligo.presentation.components.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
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

/** 草稿在数据库登记后才进入复核；返回时等待编辑写入，不把内存状态当成已保存。 */
@Composable
fun CaptureSessionScreen(lesionId: String, onBack: () -> Unit, draftId: String? = null) {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    val factory = remember(app, lesionId, draftId) { object : androidx.lifecycle.ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        /** 创建绑定当前病灶与草稿的会话模型，供页面恢复采集状态。 */
        override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T = CaptureSessionViewModel(app, lesionId, draftId) as T
    } }
    val vm: CaptureSessionViewModel = androidx.lifecycle.viewmodel.compose.viewModel(key = "capture-$lesionId-${draftId ?: "new"}", factory = factory)
    val state by vm.state.collectAsState()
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
    if (state.busy) AlertDialog(onDismissRequest = {}, confirmButton = {}, title = { Text("正在保存") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { LinearProgressIndicator(Modifier.fillMaxWidth()); Text("请稍候，正在将照片或编辑内容写入本机。") }
    })
    Column(Modifier.fillMaxSize()) {
        state.error?.let { Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) }
        Box(Modifier.weight(1f)) {
            when {
                state.loading -> CircularProgressIndicator(Modifier.padding(24.dp))
                state.completed != null -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    PageHeading("本次记录已保存", state.contextLabel, onBack)
                    InfoCard("已保存在本机", state.completed!!)
                    Button(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("返回随访记录") }
                }
                state.draft != null -> {
                    val draft = state.draft!!
                    key(draft.captureId) { CaptureReviewScreen(draft.imagePath, app.openCvReady,
                        onBack = { vm.leave(onBack) }, onRetake = vm::retake, initialEditorState = draft.editorState,
                        onEditorState = vm::editorChanged, referenceOnly = draft.referenceOnly,
                        onPhotoOnly = vm::photoOnly, contextLabel = state.contextLabel, sourceNote = draft.qualityNote,
                        onAnalyze = { calibration, analysis, _, annotation -> vm.complete(calibration, analysis, annotation) }) }
                }
                state.pendingPhoto != null -> Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    InfoCard("照片草稿尚未登记", "照片文件仍保留，请重试写入草稿记录。登记成功后即可恢复编辑。")
                    Button(onClick = vm::retryRegistration) { Text("重试登记照片") }
                }
                state.contextLabel.isBlank() -> OutlinedButton(onClick = onBack, modifier = Modifier.padding(20.dp)) { Text("返回病例") }
                state.pickingPhoto -> Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text("请从系统相册选择一张图片", style = MaterialTheme.typography.titleMedium)
                    Text(state.contextLabel)
                    Text("取消选择将返回拍摄页；选中的图片会复制到本机并进入分析复核。")
                }
                state.busy && !state.takingPhoto -> Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("正在导入图片，请稍候…")
                }
                else -> CameraCaptureScreen(app.openCvReady,
                    onCaptured = { path, device -> vm.captured(path, device, false) },
                    onCameraError = vm::reportError,
                    onBack = { vm.leave(onBack) }, referencePath = state.referencePath, contextLabel = state.contextLabel,
                    sessionBusy = state.busy, onCaptureStarted = { vm.beginCapture() },
                    onImportPhoto = selectPhoto,
                    onReferenceCaptured = { path, device -> vm.captured(path, device, true) })
            }
        }
    }
}

/** 三步复核：照片/尺度、轮廓、正常皮肤与保存；顶点编辑只在用户需要时展开。 */
@Composable
private fun CaptureReviewScreen(imagePath: String, openCvReady: Boolean, onBack: () -> Unit, onRetake: () -> Unit,
    initialEditorState: String?, onEditorState: (String) -> Unit, referenceOnly: Boolean, onPhotoOnly: () -> Unit,
    contextLabel: String, sourceNote: String? = null,
    onAnalyze: (com.example.vitiligo.domain.model.CalibrationInfo, com.example.vitiligo.domain.model.AnalysisResult, String, LesionAnnotation) -> Unit) {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    val algorithms = app.algorithms
    val scope = rememberCoroutineScope()
    val bitmap by produceState<Bitmap?>(null, imagePath) { value = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(imagePath) } }
    val marker by produceState(MarkerInspection(false, null), bitmap, openCvReady) {
        val image = bitmap
        value = if (image == null || !openCvReady) MarkerInspection(true, null)
        else MarkerInspection(true, withContext(Dispatchers.Default) { algorithms.sticker.inspect(image) })
    }
    val quality by produceState<ImageQualityReport?>(null, bitmap) { value = bitmap?.let { withContext(Dispatchers.Default) { algorithms.quality.inspect(it) } } }
    var editor by remember(imagePath) { mutableStateOf(EditorDraftSnapshot.decode(initialEditorState) ?: EditorDraftSnapshot()) }
    var error by remember { mutableStateOf<String?>(null) }
    var segmenting by remember { mutableStateOf(false) }
    var calculating by remember { mutableStateOf(false) }
    var advanced by remember { mutableStateOf(false) }
    var autoAttempted by remember { mutableStateOf(false) }
    var tolerance by remember { mutableFloatStateOf(26f) }
    var seed by remember { mutableStateOf<ImagePoint?>(null) }
    var selected by remember { mutableStateOf<Int?>(null) }
    var undo by remember { mutableStateOf<List<EditorDraftSnapshot>>(emptyList()) }
    var imageSize by remember { mutableStateOf(IntSize.Zero) }
    val working = segmenting || calculating
    /** 将当前编辑状态交给会话保存，支持退出和旋转后恢复。 */
    fun snapshot() = onEditorState(editor.encode())
    /** 等待分割或计算结束后保存快照并返回。 */
    fun leave() { if (!working) { snapshot(); onBack() } }
    /** 记录有限撤销历史并替换轮廓，同时撤销旧的确认状态。 */
    fun changeContour(next: List<ImagePoint>, source: String? = editor.segmentationVersion, edited: Boolean = true) {
        undo = (undo + editor).takeLast(30)
        editor = editor.copy(points = next, segmentationVersion = source, edited = edited, confirmed = false)
        selected = null
    }
    /** 使用种子、容差和贴片排除区域生成轮廓建议，失败时开放手动修正。 */
    fun segment() {
        val image = bitmap ?: return
        if (working || !marker.finished || !openCvReady) return
        val inputSeed = seed; val inputTolerance = tolerance.toInt()
        segmenting = true; autoAttempted = true; error = null
        scope.launch {
            try {
                val excluded = withContext(Dispatchers.Default) { stickerExclusion(marker.result?.corners.orEmpty().map { ImagePoint(it.x,it.y) }) }
                val result = algorithms.segmentation.segment(SegmentationRequest(image, inputSeed, excluded, inputTolerance))
                if (result.success) { changeContour(result.points, result.version, false); editor = editor.copy(mode = "edit") }
                else { error = result.message; advanced = true }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (e: Exception) { error = "自动建议暂不可用，请手动修正：${e.message}"; advanced = true
            } finally { segmenting = false }
        }
    }
    LaunchedEffect(editor) { snapshot() }
    LaunchedEffect(editor.step, marker.finished, bitmap) {
        if (editor.step == 1 && !referenceOnly && editor.points.isEmpty() && !autoAttempted) segment()
    }
    BackHandler { leave() }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            PageHeading(if (referenceOnly) "保留参考照片" else "照片复核", contextLabel, ::leave)
            Text("照片已保留为草稿；退出时会保存编辑进度。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            sourceNote?.let { InfoCard("图片来源与采集说明", it) }
            if (referenceOnly) InfoCard("仅照片记录", "本次使用参考拍摄模式，不生成面积或色差。可保存照片，或重新进行标准拍摄。")
            else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("1 照片与尺度", "2 确认轮廓", "3 分析保存").forEachIndexed { i, title -> Text(title, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
                        color = if (i == editor.step) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                Text(when (editor.step) { 0 -> "检查照片与标定贴；没有贴片时点选已知长度的标尺两端。"; 1 -> "检查自动建议的轮廓。正确时直接确认，有误时展开修正工具。"; else -> "点击病灶旁的正常皮肤作为本张照片的颜色参考。" })
            }
            if (bitmap == null) Text("正在加载照片；若无法显示，可先保留草稿后重新拍摄。")
            bitmap?.let { image ->
                val mode = if (editor.step == 0) "scale" else if (editor.step == 2) "reference" else editor.mode
                Box(Modifier.fillMaxWidth().aspectRatio(image.width.toFloat()/image.height).background(Color.Black)
                    .onSizeChanged { imageSize = it }.pointerInput(mode, imageSize, working, referenceOnly) {
                        detectTapGestures { tap ->
                            if (working || referenceOnly || imageSize.width == 0 || imageSize.height == 0) return@detectTapGestures
                            val point = ImagePoint((tap.x*image.width/imageSize.width).coerceIn(0f,image.width.toFloat()), (tap.y*image.height/imageSize.height).coerceIn(0f,image.height.toFloat()))
                            /** 寻找距本次点击最近的轮廓顶点，供选择、插入和删除使用。 */
                            fun closest() = editor.points.indices.minByOrNull { val p=editor.points[it]; (p.x-point.x)*(p.x-point.x)+(p.y-point.y)*(p.y-point.y) }
                            when (mode) {
                                "scale" -> if (marker.result?.detected != true) editor = editor.copy(scale = if (editor.scale.size >= 2) listOf(point) else editor.scale+point)
                                "reference" -> editor = editor.copy(reference = point)
                                "seed" -> { seed = point; error = "已选择种子，点击重新生成建议。" }
                                "edit" -> if (selected == null) selected = closest() else selected?.let { index -> if (index in editor.points.indices) changeContour(editor.points.toMutableList().also { it[index]=point }) }
                                "insert" -> changeContour(editor.points.toMutableList().also { it.add((closest() ?: -1)+1,point) })
                                "delete" -> closest()?.let { index -> changeContour(editor.points.filterIndexed { i,_ -> i != index }) }
                                else -> changeContour(editor.points+point, if (editor.points.isEmpty()) null else editor.segmentationVersion)
                            }
                        }
                    }) {
                    Image(image.asImageBitmap(), "采集原图", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                    Canvas(Modifier.fillMaxSize()) {
                        /** 将原图坐标缩放到画布坐标，使轮廓和参考点与照片对齐。 */
                        fun p(v: ImagePoint) = Offset(v.x*size.width/image.width,v.y*size.height/image.height)
                        if (editor.points.size >= 2) {
                            val path=Path().apply { moveTo(p(editor.points[0]).x,p(editor.points[0]).y);editor.points.drop(1).forEach { val q=p(it);lineTo(q.x,q.y) };if(editor.points.size>=3)close() }
                            drawPath(path,if(editor.confirmed)Color.Green else Color.Yellow,style=Stroke(3.dp.toPx()))
                        }
                        editor.points.forEach { drawCircle(Color.Yellow,4.dp.toPx(),p(it)) }
                        selected?.let { editor.points.getOrNull(it)?.let { v -> drawCircle(Color.Cyan,8.dp.toPx(),p(v),style=Stroke(2.dp.toPx())) } }
                        editor.scale.forEach { drawCircle(Color.Cyan,5.dp.toPx(),p(it)) }
                        if(editor.scale.size==2)drawLine(Color.Cyan,p(editor.scale[0]),p(editor.scale[1]),3.dp.toPx())
                        editor.reference?.let { drawCircle(Color.Green,6.dp.toPx(),p(it)) }
                        seed?.let { drawCircle(Color.Magenta,5.dp.toPx(),p(it)) }
                    }
                }
            }
            if (!referenceOnly && editor.step == 0) {
                if (!marker.finished) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (marker.result?.detected == true) StatusPill("已自动标定 · ${"%.2f".format(marker.result!!.pixelsPerMm)} px/mm")
                else {
                    InfoCard("需要手动尺度", "在照片上依次点标尺两端，并填写它的实际长度。暂时没有尺度也可以先保存照片。")
                    OutlinedTextField(editor.markerMm,{editor=editor.copy(markerMm=it)},label={Text("标尺实际长度（mm）")},modifier=Modifier.fillMaxWidth())
                    Text("已选 ${editor.scale.size}/2 个端点")
                    TextButton(onClick={editor=editor.copy(scale=emptyList())},enabled=!working){Text("重选标尺端点")}
                }
                quality?.let { report -> InfoCard("照片质量参考", if(report.warnings.isEmpty()) "未发现明显曝光或清晰度异常，请确认照片完整且对焦清楚。" else report.warnings.joinToString("；")) }
            }
            if (!referenceOnly && editor.step == 1) {
                if(segmenting) LinearProgressIndicator(Modifier.fillMaxWidth())
                Text("当前轮廓 ${editor.points.size} 点")
                TextButton(onClick={advanced=!advanced},enabled=!working){Text(if(advanced)"收起修正工具" else "轮廓不准确，进行修正")}
                if(advanced) {
                    listOf("lesion" to "手动勾画", "edit" to "移动顶点：先选点再选新位置", "insert" to "插入顶点", "delete" to "删除顶点", "seed" to "选择病灶内部种子").forEach { (value,label) ->
                        FilterChip(editor.mode==value,{editor=editor.copy(mode=value);selected=null},enabled=!working,label={Text(label)})
                    }
                    Text("区域容差 ${tolerance.toInt()}",style=MaterialTheme.typography.bodySmall)
                    Slider(tolerance,{tolerance=it},valueRange=8f..65f,enabled=!working)
                    OutlinedButton(onClick=::segment,enabled=!working&&openCvReady){Text("重新生成建议")}
                    OutlinedButton(onClick={if(undo.isNotEmpty()){editor=undo.last().copy(confirmed=false);undo=undo.dropLast(1);selected=null}},enabled=!working&&undo.isNotEmpty()){Text("撤销修改")}
                    OutlinedButton(onClick={changeContour(emptyList(),null);editor=editor.copy(mode="lesion")},enabled=!working){Text("清空并手动勾画")}
                }
            }
            if (!referenceOnly && editor.step == 2) {
                StatusPill(if(editor.reference==null)"尚未选取正常皮肤" else "已选择正常皮肤参考")
                Text("轮廓已确认；保存后可在历史记录中查看本次分析。",style=MaterialTheme.typography.bodyMedium)
            }
            error?.let { Text(it,color=MaterialTheme.colorScheme.error) }
            OutlinedButton(onClick={if(!working){snapshot();onRetake()}},enabled=!working,modifier=Modifier.fillMaxWidth()){Text("重新拍照或选图（保留当前草稿）")}
        }
        Surface(shadowElevation=4.dp) {
            Column(Modifier.fillMaxWidth().padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                if(!referenceOnly) Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    if(editor.step>0) OutlinedButton(onClick={
                        val previous=editor.step-1
                        editor=editor.copy(step=previous,mode=if(previous==1) { if(editor.points.isEmpty()) "lesion" else "edit" } else "scale")
                        selected=null;error=null
                    },enabled=!working){Text("上一步")}
                    Button(modifier=Modifier.weight(1f),enabled=!working&&bitmap!=null&&marker.finished,onClick={
                        error=null
                        when(editor.step) {
                            0 -> {
                                val mm=editor.markerMm.toDoubleOrNull()
                                if(marker.result?.detected!=true&&(editor.scale.size!=2||mm==null||!mm.isFinite()||mm<=0)) error="请完成尺度标定，或先保存照片。"
                                else editor=editor.copy(step=1,mode=if(editor.points.isEmpty())"lesion" else "edit")
                            }
                            1 -> if(!ContourGeometry.isValid(editor.points)) {error="轮廓不足三个点、发生交叉或退化，请修正。";advanced=true}
                                else {editor=editor.copy(confirmed=true,step=2,mode="reference");selected=null}
                            else -> {
                                val image=bitmap?:return@Button
                                val normal=editor.reference
                                if(normal==null){error="请点击病灶旁的正常皮肤参考点。";return@Button}
                                if(!editor.confirmed||!ContourGeometry.isValid(editor.points)){error="请返回确认轮廓。";return@Button}
                                val automatic=marker.result?.takeIf{it.detected}
                                val calibration=if(automatic!=null) {
                                    val refs=automatic.swatchRgb.map(::rgbToLab)
                                    com.example.vitiligo.domain.model.CalibrationInfo("aruco-4x4-50-id-0",20.0,automatic.pixelsPerMm!!,refs,quality?.score?:0.0,automatic.swatchRgb,automatic.colorCorrection)
                                } else {
                                    val mm=editor.markerMm.toDoubleOrNull()
                                    if(mm==null||!mm.isFinite()||mm<=0||editor.scale.size!=2){error="手动标定无效，请返回第一步。";return@Button}
                                    val px=hypot((editor.scale[1].x-editor.scale[0].x).toDouble(),(editor.scale[1].y-editor.scale[0].y).toDouble())
                                    val result=algorithms.calibration.analyze("manual-marker",mm,px)
                                    if(result.isFailure){error="尺度无效，请重选标尺两端。";return@Button}
                                    result.getOrThrow().copy(qualityScore=quality?.score?:0.0)
                                }
                                val polygon=editor.points.toList()
                                val annotation=LesionAnnotation(polygon,image.width,image.height,editor.segmentationVersion,editor.edited)
                                snapshot();calculating=true
                                scope.launch {
                                    try {
                                        val analysis=withContext(Dispatchers.Default){algorithms.measurement.analyze(image,polygon,normal,calibration)}
                                        if(!analysis.isValid)error=analysis.failureReason?:"本次分析未通过" else onAnalyze(calibration,analysis,imagePath,annotation)
                                    } catch(e:kotlinx.coroutines.CancellationException){throw e
                                    } catch(e:Exception){error="分析失败，草稿已保留：${e.message}"
                                    } finally{calculating=false}
                                }
                            }
                        }
                    }){Text(when(editor.step){0->"下一步：检查轮廓";1->"确认轮廓，下一步";else->if(calculating)"正在计算…" else "计算并保存"})}
                }
                TextButton(onClick={if(!working){snapshot();onPhotoOnly()}},enabled=!working,modifier=Modifier.fillMaxWidth()){Text(if(referenceOnly)"保存为仅照片记录" else "暂不分析，先保存照片")}
                TextButton(onClick=::leave,enabled=!working,modifier=Modifier.fillMaxWidth()){Text("保存草稿并退出")}
            }
        }
    }
}
private data class MarkerInspection(val finished: Boolean, val result: MarkerDetectionResult?)

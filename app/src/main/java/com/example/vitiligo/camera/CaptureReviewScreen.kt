package com.example.vitiligo.camera

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.algorithms.AlgorithmModules
import com.example.vitiligo.algorithms.ContourGeometry
import com.example.vitiligo.algorithms.SegmentationRequest
import com.example.vitiligo.algorithms.rgbToLab
import com.example.vitiligo.algorithms.stickerExclusion
import com.example.vitiligo.data.local.V1_STICKER_MARKER_ID
import com.example.vitiligo.data.local.isVerifiedV1Sticker
import com.example.vitiligo.domain.model.AnalysisResult
import com.example.vitiligo.domain.model.CalibrationInfo
import com.example.vitiligo.domain.model.ImagePoint
import com.example.vitiligo.domain.model.LesionAnnotation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal sealed class ReferenceSaveReason(val qualityNote: String?) {
    data object UserChoice : ReferenceSaveReason(null)
    class UnverifiedSticker(message: String) : ReferenceSaveReason("标定贴未验证：$message")
    class PhotoQcFailed(val warning: String) : ReferenceSaveReason("照片质控未通过：$warning")
}

@Composable
internal fun CaptureReviewScreen(
    imagePath: String,
    openCvReady: Boolean,
    onBack: () -> Unit,
    onRetake: () -> Unit,
    initialEditorState: String?,
    onEditorState: (String) -> Unit,
    referenceOnly: Boolean,
    onPhotoOnly: (ReferenceSaveReason) -> Unit,
    contextLabel: String,
    sourceNote: String?,
    saving: Boolean,
    onAnalyze: (CalibrationInfo, AnalysisResult, LesionAnnotation) -> Unit,
) {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    val algorithms = app.algorithms
    val scope = rememberCoroutineScope()
    val photo = rememberCapturePhoto(imagePath)
    val image = photo.bitmap
    val inspection = rememberReviewInspection(image, openCvReady, referenceOnly, algorithms)
    val calibration = inspection?.calibration
    val referenceReason = inspection?.let {
        when {
            it.qcFailure != null -> ReferenceSaveReason.PhotoQcFailed(it.qcFailure)
            referenceOnly -> ReferenceSaveReason.UserChoice
            calibration == null -> ReferenceSaveReason.UnverifiedSticker(it.markerFailure)
            else -> null
        }
    }
    val referenceReview = referenceOnly || referenceReason != null
    val canMeasure = calibration != null && referenceReason == null
    var editor by remember(imagePath) { mutableStateOf(EditorDraftSnapshot.decode(initialEditorState) ?: EditorDraftSnapshot()) }
    var error by remember { mutableStateOf<String?>(null) }
    var segmenting by remember { mutableStateOf(false) }
    var calculating by remember { mutableStateOf(false) }
    var autoAttempted by remember { mutableStateOf(editor.originalCandidatePoints.isNotEmpty()) }
    var tolerance by rememberSaveable { mutableFloatStateOf(26f) }
    var seed by remember { mutableStateOf<ImagePoint?>(null) }
    var selected by remember { mutableStateOf<Int?>(null) }
    var undo by remember { mutableStateOf<List<EditorDraftSnapshot>>(emptyList()) }
    var menu by remember { mutableStateOf(false) }
    var showDetails by rememberSaveable { mutableStateOf(false) }
    var showSensitivity by rememberSaveable { mutableStateOf(false) }
    var confirmQcReference by rememberSaveable { mutableStateOf(false) }
    val working = segmenting || calculating || saving
    val step = if (canMeasure) editor.step else 0
    val tool = ContourTool.fromDraft(editor)
    val polygonValid = remember(image, editor.points) {
        image != null && editor.points.all { it.x in 0f..image.width.toFloat() && it.y in 0f..image.height.toFloat() } &&
            ContourGeometry.isValid(editor.points)
    }
    val normal = editor.reference?.takeIf {
        image != null && it.x >= 0f && it.x < image.width && it.y >= 0f && it.y < image.height
    }

    fun snapshot() = onEditorState(editor.encode())
    fun leave() { if (!working) { snapshot(); onBack() } }
    fun previous() {
        if (working) return
        if (step == 0) leave()
        else {
            editor = editor.copy(step = step - 1, confirmed = false)
            selected = null
            error = null
        }
    }
    fun saveReference() {
        if (working || image == null || inspection == null) return
        if (referenceReason is ReferenceSaveReason.PhotoQcFailed) confirmQcReference = true
        else { snapshot(); onPhotoOnly(referenceReason ?: ReferenceSaveReason.UserChoice) }
    }
    fun changeContour(points: List<ImagePoint>, version: String? = editor.segmentationVersion, edited: Boolean = true) {
        if (points.size > EditorDraftSnapshot.MAX_CONTOUR_POINTS) {
            error = "轮廓点数已达上限，请移动或删除现有顶点。"
            return
        }
        undo = (undo + editor).takeLast(30)
        editor = editor.copy(points = points, segmentationVersion = version, edited = edited, confirmed = false)
        error = null
        selected = null
    }
    fun selectTool(next: ContourTool) {
        editor = editor.copy(mode = next.mode)
        selected = null
        error = null
    }
    fun editAt(point: ImagePoint, radius: Float) {
        val points = editor.points
        val nearbyVertex = points.indices.minByOrNull { distanceSquared(point, points[it]) }
            ?.takeIf { distanceSquared(point, points[it]) <= radius * radius }
        when (ContourTool.fromDraft(editor)) {
            ContourTool.DRAW -> changeContour(points + point, if (points.isEmpty()) null else editor.segmentationVersion)
            ContourTool.MOVE -> {
                val index = selected
                if (index == null) selected = nearbyVertex
                else if (index in points.indices) changeContour(points.toMutableList().also { it[index] = point })
            }
            ContourTool.INSERT -> {
                val edgeCount = if (points.size >= 3) points.size else points.lastIndex
                (0 until edgeCount).map { it to segmentDistanceSquared(point, points[it], points[(it + 1) % points.size]) }
                    .minByOrNull { it.second }?.takeIf { it.second <= radius * radius }?.let { (index, _) ->
                        changeContour(points.toMutableList().also { it.add(index + 1, point) })
                    }
            }
            ContourTool.DELETE -> nearbyVertex?.let { index -> changeContour(points.filterIndexed { i, _ -> i != index }) }
            ContourTool.SEED -> { seed = point; error = null }
        }
    }
    fun segment(sensitivity: Int) {
        val bitmap = image ?: return
        if (working || !canMeasure || step != 1) return
        val inputSeed = seed
        val corners = inspection?.marker?.corners.orEmpty()
        segmenting = true
        autoAttempted = true
        error = null
        scope.launch {
            try {
                val result = withContext(Dispatchers.Default) {
                    val excluded = stickerExclusion(corners.map { ImagePoint(it.x, it.y) })
                    algorithms.segmentation.segment(SegmentationRequest(bitmap, inputSeed, excluded, sensitivity))
                }
                if (result.success && result.points.size in 3..EditorDraftSnapshot.MAX_CONTOUR_POINTS &&
                    result.version.isNotBlank() && result.version.length <= EditorDraftSnapshot.MAX_CANDIDATE_VERSION_LENGTH &&
                    result.points.all { it.x in 0f..bitmap.width.toFloat() && it.y in 0f..bitmap.height.toFloat() }
                ) {
                    val points = result.points.toList()
                    if (editor.originalCandidatePoints.isEmpty()) editor = editor.copy(
                        originalCandidatePoints = points, originalCandidateVersion = result.version,
                    )
                    changeContour(points, result.version, edited = false)
                    selectTool(ContourTool.MOVE)
                } else {
                    error = if (result.success) "自动建议无效，请手动勾画。" else result.message
                }
            } catch (e: CancellationException) { throw e
            } catch (_: Exception) {
                error = "自动建议暂不可用，可手动勾画。"
            } finally {
                segmenting = false
            }
        }
    }
    fun advance() {
        if (working || !canMeasure || image == null) return
        error = null
        when (step) {
            0 -> editor = editor.copy(step = 1)
            1 -> if (polygonValid) {
                editor = editor.copy(step = 2, confirmed = true)
                selected = null
            }
            2 -> {
                if (!polygonValid || !editor.confirmed || normal == null) return
                val polygon = editor.points.toList()
                val annotation = LesionAnnotation(polygon, image.width, image.height, editor.segmentationVersion, editor.edited)
                snapshot()
                calculating = true
                scope.launch {
                    try {
                        val result = withContext(Dispatchers.Default) { algorithms.measurement.analyze(image, polygon, normal, calibration) }
                        if (result.isValid) onAnalyze(calibration, result, annotation)
                        else error = result.failureReason ?: "本次分析未通过"
                    } catch (e: CancellationException) { throw e
                    } catch (e: Exception) {
                        error = "分析失败，草稿已保留：${e.message}"
                    } finally {
                        calculating = false
                    }
                }
            }
        }
    }

    LaunchedEffect(editor) { snapshot() }
    LaunchedEffect(step, canMeasure) {
        if (step == 1 && canMeasure && editor.points.isEmpty() && !autoAttempted) segment(tolerance.toInt())
    }
    BackHandler { previous() }

    if (showSensitivity && step == 1) {
        SensitivityDialog(tolerance, seed != null, { showSensitivity = false }) { next ->
            tolerance = next
            showSensitivity = false
            segment(next.toInt())
        }
    }
    if (confirmQcReference && referenceReason is ReferenceSaveReason.PhotoQcFailed) {
        AlertDialog(
            onDismissRequest = { confirmQcReference = false },
            title = { Text("确认保存为参考照片") },
            text = { Text("质控未通过。${referenceReason.warning}\n\n照片将保留在历史中，仅供参考，不计入面积、色差或趋势。") },
            confirmButton = { TextButton(onClick = {
                confirmQcReference = false; snapshot(); onPhotoOnly(referenceReason)
            }, enabled = !working) { Text("确认仅保存参考照片") } },
            dismissButton = { TextButton(onClick = { confirmQcReference = false }) { Text("返回复核") } },
        )
    }
    if (showDetails && sourceNote != null) {
        AlertDialog(onDismissRequest = { showDetails = false }, title = { Text("图片来源与采集说明") },
            text = { Text(sourceNote) }, confirmButton = { TextButton(onClick = { showDetails = false }) { Text("关闭") } })
    }

    val canvas: @Composable (Modifier) -> Unit = { modifier ->
        if (image != null) {
            val editTap: ((ImagePoint, Float) -> Unit)? = when {
                working || !canMeasure -> null
                step == 1 -> ::editAt
                step == 2 -> { point, _ ->
                    if (point.x < image.width && point.y < image.height) {
                        editor = editor.copy(reference = point)
                        error = null
                    }
                }
                else -> null
            }
            CapturePhotoCanvas(image, modifier,
                points = if (step > 0) editor.points else emptyList(),
                closed = tool.closesOutline(editor), confirmed = step == 2 && editor.confirmed && polygonValid,
                showVertices = step == 1, selected = selected, reference = if (step == 2) normal else null,
                seed = if (step == 1) seed else null, onImageTap = editTap)
        } else {
            Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center) {
                if (photo.finished) Text("无法读取照片", Modifier.padding(12.dp))
                else CircularProgressIndicator(Modifier.size(28.dp))
            }
        }
    }
    val controls: @Composable () -> Unit = {
        when {
            image == null && photo.finished -> ReviewStatus("请重新拍照或选择其他图片。", error = true)
            inspection == null -> {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                ReviewStatus("正在检查照片质量…")
            }
            referenceReason is ReferenceSaveReason.PhotoQcFailed -> {
                ReviewStatus("质控未通过", error = true)
                ReviewStatus(referenceReason.warning, error = true)
            }
            referenceReason is ReferenceSaveReason.UnverifiedSticker -> {
                ReviewStatus("V1 标定贴未验证", error = true)
                ReviewStatus(inspection.markerFailure)
            }
            referenceReview -> ReviewStatus("仅照片记录，不计入定量趋势。")
            step == 0 -> {
                ReviewStatus("已验证 V1 标定贴与参考色块")
                ReviewStatus("双指缩放查看细节，继续确认病灶轮廓。")
            }
            step == 1 -> {
                ReviewStatus(when {
                    segmenting -> "正在生成自动轮廓…"
                    editor.points.isEmpty() -> "尚未勾画轮廓"
                    editor.segmentationVersion == null -> "人工轮廓 · ${editor.points.size} 点"
                    editor.edited -> "已手动修正的轮廓 · ${editor.points.size} 点"
                    else -> "自动建议轮廓 · ${editor.points.size} 点"
                }, lines = 1)
                ContourToolbar(tool, !working, editor.points.isNotEmpty(), undo.isNotEmpty(), ::selectTool,
                    onUndo = {
                        undo.lastOrNull()?.let { previous ->
                            editor = editor.copy(points = previous.points, segmentationVersion = previous.segmentationVersion,
                                edited = previous.edited, confirmed = false)
                            undo = undo.dropLast(1)
                            selected = null
                            error = null
                        }
                    }, onClear = { changeContour(emptyList(), null); selectTool(ContourTool.DRAW) },
                    onSensitivity = { showSensitivity = true })
                ReviewStatus(when {
                    error != null -> error!!
                    tool == ContourTool.DRAW && editor.points.size >= 3 && !polygonValid ->
                        "当前闭合会交叉或退化，可继续加点或修正。"
                    editor.points.size >= 3 && !polygonValid -> "轮廓有交叉或退化，请修正后继续。"
                    else -> tool.hint
                }, error = error != null || editor.points.size >= 3 && !polygonValid, lines = 2)
            }
            else -> ReviewStatus(error ?: when {
                !editor.confirmed || !polygonValid -> "请返回确认有效的闭合轮廓。"
                normal == null -> "点选病灶旁的正常皮肤作为颜色参考。"
                else -> "已选择正常皮肤参考"
            }, error = error != null)
        }
        when {
            image == null && photo.finished -> Button(onClick = { snapshot(); onRetake() },
                modifier = Modifier.fillMaxWidth(), enabled = !working) { Text("重新拍照或选图") }
            referenceReview -> {
                if (referenceReason is ReferenceSaveReason.PhotoQcFailed || referenceReason is ReferenceSaveReason.UnverifiedSticker) {
                    OutlinedButton(onClick = { snapshot(); onRetake() }, modifier = Modifier.fillMaxWidth(),
                        enabled = !working) { Text("重新拍照或选图") }
                }
                Button(onClick = ::saveReference, modifier = Modifier.fillMaxWidth(),
                    enabled = !working && image != null && inspection != null) { Text("保存为仅照片记录") }
            }
            else -> Button(onClick = ::advance, modifier = Modifier.fillMaxWidth(),
                enabled = !working && canMeasure && when (step) {
                    1 -> polygonValid
                    2 -> polygonValid && editor.confirmed && normal != null
                    else -> true
                }) {
                Text(when (step) {
                    0 -> "下一步：检查轮廓"
                    1 -> if (editor.segmentationVersion != null && !editor.edited) "接受自动轮廓" else "确认轮廓，下一步"
                    else -> if (calculating) "正在计算…" else "计算并保存"
                })
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        CaptureEditorHeader(
            title = when {
                referenceReview -> "保留参考照片"
                step == 1 -> "确认轮廓"
                step == 2 -> "分析保存"
                else -> "照片复核"
            },
            contextLabel = contextLabel, backLabel = if (step > 0) "上一步" else "返回",
            enabled = !working, menuOpen = menu, onMenu = { menu = it }, onBack = ::previous,
        ) {
            DropdownMenuItem(text = { Text("重新拍照或选图") }, onClick = { menu = false; snapshot(); onRetake() })
            if (!referenceReview) DropdownMenuItem(text = { Text("保存为仅照片记录") },
                onClick = { menu = false; saveReference() }, enabled = inspection != null && image != null)
            if (sourceNote != null) DropdownMenuItem(text = { Text("图片来源与采集说明") },
                onClick = { menu = false; showDetails = true })
            DropdownMenuItem(text = { Text("保存草稿并退出") }, onClick = { menu = false; leave() })
        }
        if (!referenceReview && canMeasure) {
            CaptureReviewProgress(step + 1, 3, Modifier.padding(horizontal = 12.dp))
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
            if (maxWidth >= 560.dp && maxHeight < 440.dp) {
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    canvas(Modifier.weight(1f).fillMaxHeight())
                    Column(Modifier.widthIn(max = 340.dp).weight(.8f, fill = false).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) { controls() }
                }
            } else {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    canvas(Modifier.weight(1f).fillMaxWidth())
                    controls()
                }
            }
        }
    }
}

@Composable
private fun ReviewStatus(message: String, error: Boolean = false, lines: Int? = null) {
    Text(message, style = MaterialTheme.typography.bodySmall, minLines = lines ?: 1, maxLines = lines ?: 3,
        overflow = TextOverflow.Ellipsis,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun SensitivityDialog(value: Float, seeded: Boolean, onDismiss: () -> Unit, onApply: (Float) -> Unit) {
    var next by rememberSaveable { mutableFloatStateOf(value) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("自动识别灵敏度") },
        text = {
            Column {
                Text(if (seeded) "将从所选病灶中心开始识别。" else "还未点选病灶中心，将从图像中心附近开始识别。")
                Text("区域容差：${next.toInt()}")
                Slider(next, { next = it }, valueRange = 8f..65f, steps = 56)
            }
        },
        confirmButton = { TextButton(onClick = { onApply(next) }) { Text("重新生成建议") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

private data class ReviewInspection(
    val marker: MarkerDetectionResult?,
    val calibration: CalibrationInfo?,
    val markerFailure: String,
    val qcFailure: String?,
)

@Composable
private fun rememberReviewInspection(image: Bitmap?, openCvReady: Boolean, referenceOnly: Boolean, algorithms: AlgorithmModules): ReviewInspection? {
    val result by produceState<ReviewInspection?>(null, image, openCvReady, referenceOnly) {
        value = null
        if (image == null) return@produceState
        value = withContext(Dispatchers.Default) {
            val quality = try { algorithms.quality.inspect(image)
            } catch (e: CancellationException) { throw e
            } catch (_: Exception) { null }
            val qcFailure = if (quality == null) "无法完成照片质控，请重新拍摄。"
                else quality.warnings.takeIf { it.isNotEmpty() }?.joinToString("；")
            val marker = if (openCvReady && !referenceOnly && qcFailure == null) {
                try { algorithms.sticker.inspect(image)
                } catch (e: CancellationException) { throw e
                } catch (_: Exception) { null }
            } else null
            val calibration = marker?.takeIf { it.detected }?.let { sticker ->
                CalibrationInfo(V1_STICKER_MARKER_ID, MarkerDetectionResult.MARKER_EDGE_MM, requireNotNull(sticker.pixelsPerMm),
                    sticker.swatchRgb.map(::rgbToLab), quality?.score ?: 0.0, sticker.swatchRgb, sticker.colorCorrection)
            }?.takeIf(CalibrationInfo::isVerifiedV1Sticker)
            ReviewInspection(marker, calibration,
                marker?.failureReason ?: "需要完整的 V1 标定贴和黑、灰、白参考色块。", qcFailure)
        }
    }
    return result
}

private fun distanceSquared(a: ImagePoint, b: ImagePoint): Float {
    val dx = a.x - b.x
    val dy = a.y - b.y
    return dx * dx + dy * dy
}

private fun segmentDistanceSquared(point: ImagePoint, start: ImagePoint, end: ImagePoint): Float {
    val length = distanceSquared(start, end)
    if (length == 0f) return distanceSquared(point, start)
    val dx = end.x - start.x
    val dy = end.y - start.y
    val t = (((point.x - start.x) * dx + (point.y - start.y) * dy) / length).coerceIn(0f, 1f)
    return distanceSquared(point, ImagePoint(start.x + t * dx, start.y + t * dy))
}

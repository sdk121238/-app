/**
 * 病灶历史与结果页：单一 LazyColumn 承载摘要、趋势和记录，避免小屏上摘要挤掉列表。
 * 面积和综合色差只展示真实保存的结果；原图并排显示不等同于像素级配准。
 */
package com.example.vitiligo.presentation

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.camera.CaptureReviewProgress
import com.example.vitiligo.camera.captureIdentity
import com.example.vitiligo.data.local.ClinicConclusion
import com.example.vitiligo.data.repository.ClinicReviewBasis
import com.example.vitiligo.data.repository.clinicReviewBasis
import com.example.vitiligo.data.repository.decodeClinicReviewNote
import com.example.vitiligo.domain.model.AREA_CHANGE_ATTENTION_PERCENT
import com.example.vitiligo.domain.model.CaptureRecord
import com.example.vitiligo.domain.model.CLINIC_STICKER_ID
import com.example.vitiligo.domain.model.COLOR_REFERENCE_NOTE
import com.example.vitiligo.domain.model.LesionAnnotation
import com.example.vitiligo.domain.model.MANUAL_CALIBRATION_ID
import com.example.vitiligo.domain.model.formatClinicArea
import com.example.vitiligo.domain.model.Lesion
import com.example.vitiligo.domain.model.SyncStatus
import com.example.vitiligo.domain.model.earlierFollowUp
import com.example.vitiligo.domain.model.isClinicAreaChangeAttention
import com.example.vitiligo.domain.model.isStandardClinicCapture
import com.example.vitiligo.domain.model.lesionOrdinals
import com.example.vitiligo.domain.repository.CaptureRepository
import com.example.vitiligo.presentation.components.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.first
import java.text.DateFormat
import java.util.Date

private class CaptureHistoryViewModel(repository: CaptureRepository, lesionId: String) : ViewModel() {
    val records: StateFlow<List<CaptureRecord>> = repository.observeForLesion(lesionId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
}
private class CaptureHistoryViewModelFactory(private val repository: CaptureRepository, private val lesionId: String) : androidx.lifecycle.ViewModelProvider.Factory {
    /** 为指定病灶注入采集仓库，创建历史记录状态容器。 */
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = CaptureHistoryViewModel(repository, lesionId) as T
}

/** 展示病灶历史、有效分析趋势与所选两次采集的照片对比。 */
@Composable
fun CaptureHistoryScreen(
    lesionId: String,
    onBack: (() -> Unit)? = null,
    onCapture: ((String) -> Unit)? = null,
    doctorWorkflow: Boolean = false,
    savedCaptureId: String? = null,
    onNextCapture: ((String, String?) -> Unit)? = null,
    onFinishVisit: (() -> Unit)? = null,
) {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    val workspace = remember(app) { app.workspace }
    val vm = viewModel<CaptureHistoryViewModel>(key = "history-$lesionId", factory = CaptureHistoryViewModelFactory(workspace.captures, lesionId))
    val recordsState = vm.records.collectAsStateWithLifecycle()
    // LazyColumn 的内容构建可能先于父级重组运行。必须在这里读取一次状态值，
    // 让分支、排序、摘要、比较和列表项共同捕获同一份快照；不能在延迟 DSL 中
    // 再读取委托状态，否则会出现“新列表非空、旧排序为空”并在 last() 处闪退。
    val records = recordsState.value
    val caseContext by key(workspace, lesionId) {
        produceState<Pair<String, String?>>("随访记录" to null) {
            val lesion = workspace.lesions.get(lesionId) ?: return@produceState
            val patient = workspace.patients.get(lesion.patientId) ?: return@produceState
            val ordinal = lesionOrdinals(workspace.lesions.observeForPatient(patient.id).first())[lesionId]
            value = patient.captureIdentity(ordinal, lesion.bodySite).contextLabel to patient.id
        }
    }
    val next by produceState<NextLesion?>(null, lesionId, savedCaptureId) {
        if (savedCaptureId != null && onNextCapture != null) {
            val lesion = workspace.lesions.get(lesionId) ?: return@produceState
            val ordered = workspace.lesions.observeForPatient(lesion.patientId).first()
                .sortedWith(compareByDescending<Lesion> { it.updatedAt }.thenBy { it.id })
            val current = ordered.indexOfFirst { it.id == lesionId }
            val sibling = if (current >= 0) ordered.getOrNull(current + 1) else null
            if (sibling != null) value = NextLesion(sibling.id, sibling.bodySite, workspace.drafts.latestForLesion(sibling.id)?.captureId)
        }
    }
    val chronological = remember(records) { records.sortedWith(compareBy<CaptureRecord> { it.capturedAt }.thenBy { it.id }) }
    val latest = chronological.lastOrNull()
    val saved = chronological.find { it.id == savedCaptureId }
    val reviewBasis = remember(saved, records) { saved?.let { clinicReviewBasis(it, records) } }
    val storedConclusion = if (doctorWorkflow && saved != null) {
        remember(workspace.clinic, saved.id) { workspace.clinic.observeConclusion(saved.id) }
            .collectAsStateWithLifecycle(initialValue = null).value
    } else null
    val report = if (doctorWorkflow && saved != null) {
        caseContext.second?.let { rememberDoctorCaseReport(workspace, it) }
    } else null
    val pinned = savedCaptureId != null
    val baselineOptions = if (pinned) {
        if (saved == null) emptyList() else chronological.takeWhile { it.id != saved.id }
    } else chronological
    var baselineId by rememberSaveable(lesionId, savedCaptureId) { mutableStateOf<String?>(null) }
    var comparisonId by rememberSaveable(lesionId, savedCaptureId) { mutableStateOf<String?>(null) }
    var firstBaseline by rememberSaveable(lesionId, savedCaptureId) { mutableStateOf(false) }
    var showAlignment by rememberSaveable(lesionId, savedCaptureId) { mutableStateOf(!doctorWorkflow) }
    val comparison = if (pinned) saved else chronological.find { it.id == comparisonId } ?: latest
    val baseline = baselineOptions.find { it.id == baselineId && it.id != comparison?.id }
        ?: comparison?.let { earlierFollowUp(chronological, it, firstBaseline, standardOnly = true) }
    val selectedPair = listOfNotNull(baseline, comparison).sortedWith(compareBy<CaptureRecord> { it.capturedAt }.thenBy { it.id })
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val title = when {
        !pinned -> "历史与趋势"
        reviewBasis?.firstRecord == true -> "首次记录已保存"
        reviewBasis?.areaChange != null -> "本次随访对比"
        else -> "本次随访记录"
    }
    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { PageHeading(title, "${caseContext.first} · ${records.size} 次拍摄", onBack, eyebrowMaxLines = 1) }
        if (saved != null && reviewBasis != null) item {
            SavedCaptureOverview(saved, workspace.sync == null, reviewBasis, storedConclusion,
                onCompare = if (selectedPair.size == 2) ({ scope.launch { list.animateScrollToItem(2) }; Unit }) else null)
        }
        if (savedCaptureId != null && saved == null && latest != null) item { Text("暂未找到本次采集，可查看下方历史记录。") }
        if (!pinned && !doctorWorkflow && onCapture != null) item { OutlinedButton(onClick = { onCapture(lesionId) }) { Text("为此病灶再次拍照") } }
        if (latest == null) item { EmptyState("暂无拍摄记录", "拍照保存后，可在这里查看原图和随访变化。") }
        else {
            if (selectedPair.size == 2) item {
                CompareLatestCaptures(newer = selectedPair.last(), older = selectedPair.first())
            }
            if (!pinned && selectedPair.size < 2 && comparison != null) item {
                InfoCard("暂无两次记录可比较", "首次标准拍摄将作为后续随访的基线。")
            }
            val nextLesion = next
            if (saved != null && nextLesion != null && onNextCapture != null) item {
                Button(onClick = { onNextCapture(nextLesion.id, nextLesion.draftId) }, modifier = Modifier.fillMaxWidth()) {
                    Text("${if (nextLesion.draftId == null) "拍摄下一处" else "继续拍摄下一处"} · ${nextLesion.bodySite}")
                }
            }
            if (saved != null && reviewBasis != null && onFinishVisit != null) item {
                ClinicConclusionPanel(workspace.clinic, saved.id, reviewBasis, storedConclusion, onFinishVisit)
            }
            if (report != null) item {
                OutlinedButton(onClick = { report.open(lesionId) }, enabled = report.enabled,
                    modifier = Modifier.fillMaxWidth()) { Text("导出随访报告 PDF") }
            }
            if (doctorWorkflow && onCapture != null) item {
                OutlinedButton(onClick = { onCapture(lesionId) }, modifier = Modifier.fillMaxWidth()) { Text("为此病灶再次拍照") }
            }
            if (baseline != null && comparison != null) {
                item {
                    OutlinedCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(if (pinned) "选择较早的参照记录" else "选择两次拍摄", style = MaterialTheme.typography.titleLarge)
                            Text("默认优先选择上一次标准拍摄。非标准记录只对照原图。", style = MaterialTheme.typography.bodySmall)
                            if (doctorWorkflow) TextButton(onClick = {
                                firstBaseline = !firstBaseline
                                baselineId = null
                                comparisonId = null
                            }) { Text(if (firstBaseline) "切换上次记录" else "切换首次基线") }
                            HistoryRecordPicker("基线记录", baselineOptions, baseline.id, comparison.id) { baselineId = it }
                            if (!pinned) HistoryRecordPicker("对比记录", chronological, comparison.id, baseline.id) { comparisonId = it }
                        }
                    }
                }
                if (doctorWorkflow) item { OutlinedButton(onClick = { showAlignment = !showAlignment }) {
                    Text(if (showAlignment) "收起滑块与叠加" else "展开滑块与叠加")
                } }
                if (showAlignment) item { HistoricalAlignmentPanel(newer = selectedPair.last(), older = selectedPair.first()) }
            }
            item { OutlinedCard(colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    Text("随访变化", style = MaterialTheme.typography.titleLarge)
                    val standard = chronological.filter(CaptureRecord::isStandardClinicCapture)
                    TrendChart("2D 投影面积 · cm²", standard.mapNotNull { it.analysis?.areaMm2 }) { formatClinicArea(it) }
                    TrendChart("与同图正常皮肤的色差 · ΔE", standard.mapNotNull { it.analysis?.colorDifference?.takeIf(Double::isFinite) })
                    if (standard.size == 1) Text("无历史基线，暂不计算变化", style = MaterialTheme.typography.bodySmall)
                    Text("趋势仅纳入标准拍摄。横向间隔表示拍摄顺序。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } }
            item { Text("完整拍摄记录", style = MaterialTheme.typography.titleLarge) }
        }
        items(records, key = { it.id }) { record ->
            OutlinedCard(Modifier.fillMaxWidth(), colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(DateFormat.getDateTimeInstance().format(Date(record.capturedAt)), style = MaterialTheme.typography.titleMedium)
                    ClinicCaptureKindPill(record.isStandardClinicCapture(), historyAnalysisLabel(record))
                    ExpandableHistoryPhoto(record, Modifier.fillMaxWidth().height(220.dp), "拍摄原图")
                    CaptureMeasurementDetails(record)
                    record.qualityNote?.takeIf(String::isNotBlank)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    StatusPill(syncLabel(record.syncStatus, workspace.sync == null), clinicSyncTone(record.syncStatus, workspace.sync == null))
                }
            }
        }
    }
}

/** 同病例的下一项采集入口，存在草稿时直接恢复。 */
private data class NextLesion(val id: String, val bodySite: String, val draftId: String?)

/** 已保存的原图和轮廓与记录 ID 一起展示，避免将其他病灶的照片误作本次结果。 */
@Composable
private fun SavedCaptureOverview(
    record: CaptureRecord,
    localOnly: Boolean,
    basis: ClinicReviewBasis,
    conclusion: ClinicConclusion?,
    onCompare: (() -> Unit)?,
) {
    val standard = record.isStandardClinicCapture()
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("本次照片已保存", style = MaterialTheme.typography.titleMedium)
            if (record.validAnalysis() != null) CaptureReviewProgress(3, 3)
            StatusPill(syncLabel(record.syncStatus, localOnly), clinicSyncTone(record.syncStatus, localOnly))
            ClinicCaptureKindPill(standard, historyAnalysisLabel(record))
            ExpandableHistoryPhoto(record, Modifier.fillMaxWidth().height(170.dp), "已保存的原图与轮廓")
            CaptureMeasurementDetails(record)
            val change = basis.areaChange
            when {
                basis.firstRecord -> Text(
                    if (standard) "本次标准面积可作为后续随访基线。" else "暂无同一病灶的标准面积基线。",
                    style = MaterialTheme.typography.bodySmall,
                )
                change != null -> {
                    val label = clinicAssessmentLabel(change.suggestedAssessment)
                    val attention = if (isClinicAreaChangeAttention(change.percent)) " · 需关注" else ""
                    Text("系统建议 · $label$attention", style = MaterialTheme.typography.titleSmall)
                    val baselineDate = doctorWorkbenchDateTime(change.baselineCapturedAt)
                    Text("较上次标准面积 ${signedValue(change.percent)}% · $baselineDate", style = MaterialTheme.typography.bodySmall)
                    Text("暂行工作流关注阈值 ±${AREA_CHANGE_ATTENTION_PERCENT.toInt()}%，仅供医生复核。",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            clinicAssessmentLabel(conclusion?.assessment)?.let { label ->
                Text("已保存医生结论 · $label", style = MaterialTheme.typography.titleSmall)
                decodeClinicReviewNote(conclusion?.note.orEmpty()).discrepancyReason?.let { reason ->
                    Text("医生调整原因 · $reason", style = MaterialTheme.typography.bodySmall)
                }
            }
            if (record.referenceOnly == true) Text(record.qualityNote ?: "参考照片不计算面积或色差。", style = MaterialTheme.typography.bodySmall)
            if (onCompare != null) OutlinedButton(onClick = onCompare) { Text("查看历史对比") }
        }
    }
}

@Composable
private fun CaptureMeasurementDetails(record: CaptureRecord) {
    record.calibration?.let { calibration ->
        val marker = when (calibration.markerId) {
            CLINIC_STICKER_ID -> "已识别标定贴 · ArUco ID 0"
            MANUAL_CALIBRATION_ID -> "手动标定"
            else -> calibration.markerId
        }
        val mmPerPixel = calibration.pixelsPerMm.takeIf { it.isFinite() && it > 0.0 }
            ?.let { 1.0 / it }?.takeIf(Double::isFinite)
        val scale = mmPerPixel?.let { " · %.4g mm/px".format(it) }.orEmpty()
        Text("$marker$scale", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
    }
    val analysis = record.validAnalysis() ?: return
    val standard = record.isStandardClinicCapture()
    analysis.areaMm2?.takeIf { it.isFinite() && it > 0 }?.let {
        Text("${if (standard) "面积" else "面积（不纳入趋势）"} ${formatClinicArea(it)}", style = MaterialTheme.typography.titleSmall)
    }
    analysis.colorDifference?.takeIf(Double::isFinite)?.let {
        Text("色差 ΔE ${formatValue(it)}", style = MaterialTheme.typography.titleSmall)
        Text(COLOR_REFERENCE_NOTE, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 选择器禁用另一栏已选记录，确保照片对比与配准始终接收同一对不同记录。 */
@Composable
private fun HistoryRecordPicker(label: String, records: List<CaptureRecord>, selectedId: String, excludedId: String?, onSelect: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val selected = records.first { it.id == selectedId }
    Box {
        OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
            Text("$label：第${records.indexOf(selected) + 1}次 · ${DateFormat.getDateTimeInstance().format(Date(selected.capturedAt))}")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            records.forEachIndexed { index, record ->
                DropdownMenuItem(
                    text = { Text("第${index + 1}次 · ${DateFormat.getDateTimeInstance().format(Date(record.capturedAt))} · ${historyAnalysisLabel(record)}") },
                    enabled = record.id != excludedId,
                    onClick = { onSelect(record.id); expanded = false },
                )
            }
        }
    }
}

/** 无效分析不能进入摘要、差值或趋势，即使旧记录中仍有数值。 */
private fun CaptureRecord.validAnalysis() = analysis?.takeIf { referenceOnly != true && it.isValid }
/** 区分仅照片记录与分析有效性，为历史卡片提供状态文案。 */
private fun historyAnalysisLabel(record: CaptureRecord): String = when {
    record.qualityNote?.contains("照片质控未通过：") == true -> "照片质控未通过 · 仅供参考"
    record.referenceOnly == true -> "仅照片记录 · 不计算面积"
    record.isStandardClinicCapture() -> "标准采集"
    record.calibration?.markerId == MANUAL_CALIBRATION_ID -> "旧记录 · 手动标定"
    record.source == "GALLERY" -> "相册导入 · 不纳入趋势"
    record.analysis?.isValid == true && record.calibration != null -> "非标准采集"
    else -> "旧版记录 · 无质控数据"
}

/** 原图和轮廓共用历史渲染器，点按可按屏幕大小查看。 */
@Composable
private fun ExpandableHistoryPhoto(record: CaptureRecord, modifier: Modifier, description: String) {
    var expanded by rememberSaveable(record.id) { mutableStateOf(false) }
    CapturePhoto(record.imagePath, modifier.clickable(role = Role.Button, onClickLabel = "全屏查看照片") {
        expanded = true
    }, description, annotation = record.annotation)
    if (expanded) {
        Dialog(onDismissRequest = { expanded = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize().systemBarsPadding().padding(12.dp)) {
                    TextButton(onClick = { expanded = false }, modifier = Modifier.align(androidx.compose.ui.Alignment.End)) {
                        Text("关闭照片")
                    }
                    CapturePhoto(record.imagePath, Modifier.fillMaxWidth().weight(1f), description,
                        maxDimension = 2000, annotation = record.annotation)
                }
            }
        }
    }
}

/** 历史照片在 IO 线程解码为展示尺寸，保留磁盘原图，避免列表同时解码多张全分辨率照片。 */
@Composable
internal fun CapturePhoto(path: String, modifier: Modifier, description: String, maxDimension: Int = 1200,
    annotation: LesionAnnotation? = null) = key(path, maxDimension) {
    var finished by remember { mutableStateOf(false) }
    val bitmap by produceState<Bitmap?>(null) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, bounds)
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxDimension) sample *= 2
                BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
            }.getOrNull()
        }
        finished = true
    }
    Surface(modifier, shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceVariant) {
        val photo = bitmap
        if (photo == null) Box(Modifier.fillMaxSize().padding(12.dp), contentAlignment = androidx.compose.ui.Alignment.Center) { Text(if (finished) "原图无法读取" else "正在加载照片…", style = MaterialTheme.typography.bodySmall) }
        else Box(Modifier.fillMaxSize()) {
            Image(photo.asImageBitmap(), description, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            if (annotation != null && annotation.imageWidth > 0 && annotation.imageHeight > 0 && annotation.points.size >= 3) {
                Canvas(Modifier.matchParentSize()) {
                    val scale = minOf(size.width / photo.width, size.height / photo.height)
                    val width = photo.width * scale
                    val height = photo.height * scale
                    val offsetX = (size.width - width) / 2f
                    val offsetY = (size.height - height) / 2f
                    val outline = Path().apply {
                        annotation.points.forEachIndexed { index, point ->
                            val x = offsetX + point.x / annotation.imageWidth * width
                            val y = offsetY + point.y / annotation.imageHeight * height
                            if (index == 0) moveTo(x, y) else lineTo(x, y)
                        }
                        close()
                    }
                    drawPath(outline, androidx.compose.ui.graphics.Color.White.copy(alpha = .9f), style = Stroke(2.dp.toPx()))
                }
            }
        }
    }
}

/** 并排展示选定照片，仅对两次标准测量显示面积差值。 */
@Composable
private fun CompareLatestCaptures(newer: CaptureRecord, older: CaptureRecord) {
    val showDelta = newer.isStandardClinicCapture() && older.isStandardClinicCapture()
    val areaDelta = if (showDelta) newer.validAnalysis()?.areaMm2?.let { n -> older.validAnalysis()?.areaMm2?.let { n - it } } else null
    OutlinedCard(colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("所选两次对比", style = MaterialTheme.typography.titleLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                listOf("较早" to older, "较晚" to newer).forEach { (label, record) ->
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(historyAnalysisLabel(record), style = MaterialTheme.typography.labelSmall)
                        ExpandableHistoryPhoto(record, Modifier.fillMaxWidth().height(130.dp), "$label 采集照片")
                        Text("$label · ${DateFormat.getDateInstance().format(Date(record.capturedAt))}", style = MaterialTheme.typography.labelSmall)
                        if (record.isStandardClinicCapture()) Text(formatClinicArea(record.validAnalysis()?.areaMm2), style = MaterialTheme.typography.titleSmall)
                    }
                }
            }
            Text(if (showDelta) "所选面积差值 ${formatClinicArea(areaDelta, signed = true)}"
                else "本组仅对照原图。", style = MaterialTheme.typography.bodySmall)
            Text("原图并排展示，未进行像素级配准。数字差值只描述有效分析结果，不代表改善、恶化或疗效。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** 使用自绘折线显示已保存结果，单个数值显示为一个点，缺失值不伪装为零。 */
@Composable
internal fun TrendChart(title: String, values: List<Double>, timestamps: List<Long>? = null, connect: List<Boolean>? = null, display: (Double) -> String = { formatValue(it) }) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        if (values.isEmpty()) Text("暂无可绘制的数据", style = MaterialTheme.typography.bodySmall)
        else {
            val chartColor = MaterialTheme.colorScheme.primary
            val gridColor = MaterialTheme.colorScheme.outlineVariant
            Canvas(Modifier.fillMaxWidth().height(100.dp)) {
                val min = values.minOrNull() ?: 0.0
                val max = values.maxOrNull() ?: min
                val spread = (max - min).takeIf { it > 0.0 } ?: 1.0
                val inset = 8.dp.toPx()
                val points = values.mapIndexed { index, value ->
                    val times = timestamps?.takeIf { it.size == values.size }
                    val elapsed = times?.let { it.last().toDouble() - it.first().toDouble() } ?: 0.0
                    val ratio = when {
                        times != null && elapsed > 0 -> (times[index].toDouble() - times.first().toDouble()) / elapsed
                        times != null -> 0.5
                        values.size > 1 -> index.toDouble() / (values.size - 1)
                        else -> 0.5
                    }
                    val x = inset + (size.width - inset * 2) * ratio.toFloat()
                    val y = size.height - inset - ((value - min) / spread * (size.height - inset * 2)).toFloat()
                    androidx.compose.ui.geometry.Offset(x, y)
                }
                listOf(.25f, .75f).forEach { ratio -> drawLine(gridColor, androidx.compose.ui.geometry.Offset(0f, size.height * ratio), androidx.compose.ui.geometry.Offset(size.width, size.height * ratio), 1.dp.toPx()) }
                points.zipWithNext().forEachIndexed { index, (start, end) ->
                    if (connect?.getOrNull(index) != false) drawLine(chartColor, start, end, 3.dp.toPx())
                }
                points.forEach { drawCircle(chartColor, 4.dp.toPx(), it) }
            }
            Text("最早 ${display(values.first())} · 最近 ${display(values.last())}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** 把有限数值显示为两位小数，缺失或非有限值使用占位符。 */
private fun formatValue(value: Double?): String = value?.takeIf { it.isFinite() }?.let { "%.2f".format(it) } ?: "—"
/** 为变化量保留正负号和两位小数，无有效数值时显示占位符。 */
private fun signedValue(value: Double?): String = value?.takeIf { it.isFinite() }?.let { "%+.2f".format(it) } ?: "—"
/** 只翻译显示文案，数据库仍沿用稳定的英文枚举名称，兼容现有任务记录。 */
internal fun syncLabel(status: SyncStatus, localOnly: Boolean = false): String = if (localOnly) "已保存在本机" else when (status) {
    SyncStatus.LOCAL_ONLY -> "已保存在本机"
    SyncStatus.PENDING -> "已保存在本机 · 待上传"
    SyncStatus.UPLOADING -> "正在同步"
    SyncStatus.SYNCED -> "已同步"
    SyncStatus.FAILED -> "已保存在本机 · 上传失败"
}

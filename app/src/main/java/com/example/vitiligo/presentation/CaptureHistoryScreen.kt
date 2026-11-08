/**
 * 病灶历史与结果页：单一 LazyColumn 承载摘要、趋势和记录，避免小屏上摘要挤掉列表。
 * 面积和综合色差只展示真实保存的结果；原图并排显示不等同于像素级配准。
 */
package com.example.vitiligo.presentation

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.domain.model.CaptureRecord
import com.example.vitiligo.domain.model.SyncStatus
import com.example.vitiligo.presentation.components.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import java.text.DateFormat
import java.util.Date

private class CaptureHistoryViewModel(repository: com.example.vitiligo.domain.repository.CaptureRepository, lesionId: String) : ViewModel() {
    val records: StateFlow<List<CaptureRecord>> = repository.observeForLesion(lesionId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
}
private class CaptureHistoryViewModelFactory(private val app: VitiligoApplication, private val lesionId: String) : androidx.lifecycle.ViewModelProvider.Factory {
    /** 为指定病灶注入采集仓库，创建历史记录状态容器。 */
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = CaptureHistoryViewModel(app.captures, lesionId) as T
}

/** 展示病灶历史、有效分析趋势与所选两次采集的照片对比。 */
@Composable
fun CaptureHistoryScreen(lesionId: String, onBack: (() -> Unit)? = null, onCapture: ((String) -> Unit)? = null) {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    val vm = viewModel<CaptureHistoryViewModel>(key = "history-$lesionId", factory = CaptureHistoryViewModelFactory(app, lesionId))
    val recordsState = vm.records.collectAsStateWithLifecycle()
    // LazyColumn 的内容构建可能先于父级重组运行。必须在这里读取一次状态值，
    // 让分支、排序、摘要、比较和列表项共同捕获同一份快照；不能在延迟 DSL 中
    // 再读取委托状态，否则会出现“新列表非空、旧排序为空”并在 last() 处闪退。
    val records = recordsState.value
    val bodySite by produceState("随访记录", lesionId) { value = app.lesions.get(lesionId)?.bodySite ?: "随访记录" }
    val chronological = remember(records) { records.sortedWith(compareBy<CaptureRecord> { it.capturedAt }.thenBy { it.id }) }
    val latest = chronological.lastOrNull()
    var baselineId by rememberSaveable(lesionId) { mutableStateOf<String?>(null) }
    var comparisonId by rememberSaveable(lesionId) { mutableStateOf<String?>(null) }
    // 首次记录作为默认基线；新增记录不会覆盖用户已选的比较对象。
    val baseline = chronological.find { it.id == baselineId } ?: chronological.firstOrNull()
    val comparison = chronological.find { it.id == comparisonId && it.id != baseline?.id }
        ?: chronological.lastOrNull { it.id != baseline?.id }
    val selectedPair = listOfNotNull(baseline, comparison).sortedWith(compareBy<CaptureRecord> { it.capturedAt }.thenBy { it.id })
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { PageHeading("历史与趋势", "$bodySite · ${records.size} 次采集", onBack) }
        if (onCapture != null) item { Button(onClick = { onCapture(lesionId) }, modifier = Modifier.fillMaxWidth()) { Text("为此病灶再次拍照") } }
        if (latest == null) item { EmptyState("等待第一份采集记录", "返回病灶并开始拍照，完成标定、勾画和保存后即可查看。") }
        else {
            item { Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MetricCard("最近面积 · mm²", formatValue(latest.validAnalysis()?.areaMm2), Modifier.weight(1f))
                MetricCard("综合色差 · ΔE", formatValue(latest.validAnalysis()?.colorDifference), Modifier.weight(1f))
            } }
            if (baseline != null && comparison != null) {
                item {
                    OutlinedCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("选择两次采集", style = MaterialTheme.typography.titleLarge)
                            Text("默认首次与最新；可任选两条不同记录。配准以所选记录中较晚的一张为参考。", style = MaterialTheme.typography.bodySmall)
                            HistoryRecordPicker("基线记录", chronological, baseline.id, comparison.id) { baselineId = it }
                            HistoryRecordPicker("对比记录", chronological, comparison.id, baseline.id) { comparisonId = it }
                        }
                    }
                }
                item { CompareLatestCaptures(newer = selectedPair.last(), older = selectedPair.first()) }
                item { HistoricalAlignmentPanel(newer = selectedPair.last(), older = selectedPair.first()) }
            }
            item { OutlinedCard(colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    Text("随访变化", style = MaterialTheme.typography.titleLarge)
                    TrendChart("2D 投影面积 · mm²", chronological.mapNotNull { it.validAnalysis()?.areaMm2?.takeIf { value -> value.isFinite() } })
                    TrendChart("综合色差 · ΔE", chronological.mapNotNull { it.validAnalysis()?.colorDifference?.takeIf { value -> value.isFinite() } })
                    Text("只绘制有效分析数值；缺失记录被跳过，横向间隔不代表时间。数值受距离、角度、光照和标定影响，不能单独用于判断疗效。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } }
            item { Text("完整采集记录", style = MaterialTheme.typography.titleLarge) }
        }
        items(records, key = { it.id }) { record ->
            OutlinedCard(Modifier.fillMaxWidth(), colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(DateFormat.getDateTimeInstance().format(Date(record.capturedAt)), style = MaterialTheme.typography.titleMedium)
                    StatusPill(historyAnalysisLabel(record))
                    CapturePhoto(record.imagePath, Modifier.fillMaxWidth().height(220.dp), "采集原图")
                    Text("2D 面积  ${formatValue(record.validAnalysis()?.areaMm2)} mm²", style = MaterialTheme.typography.titleMedium)
                    Text("综合色差 ΔE  ${formatValue(record.validAnalysis()?.colorDifference)}")
                    record.analysis?.failureReason?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Text("标定比例 ${formatValue(record.calibration?.pixelsPerMm)} px/mm", style = MaterialTheme.typography.bodySmall)
                    Text("采集设备：${record.deviceModel}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (record.deviceModel.startsWith("相册导入")) Text("相册分析副本 · 此记录时间为导入时间，未执行实时拍摄检查。", style = MaterialTheme.typography.bodySmall)
                    record.annotation?.let { annotation ->
                        Text("已保存轮廓 ${annotation.points.size} 点 · ${annotation.segmentationVersion ?: "人工轮廓"} · ${if (annotation.edited) "经过人工修正" else "人工确认"}", style = MaterialTheme.typography.bodySmall)
                    }
                    StatusPill(syncLabel(record.syncStatus))
                }
            }
        }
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
private fun CaptureRecord.validAnalysis() = analysis?.takeIf { it.isValid }
/** 区分仅照片记录与分析有效性，为历史卡片提供状态文案。 */
private fun historyAnalysisLabel(record: CaptureRecord): String = when {
    record.analysis == null || (record.calibration == null && record.annotation == null &&
        record.analysis.areaMm2 == null && record.analysis.colorDifference == null) -> "仅照片记录"
    record.analysis.isValid -> "分析有效"
    else -> "分析无效 · 仅供照片参考"
}

/** 历史照片在 IO 线程解码为展示尺寸，保留磁盘原图，避免列表同时解码多张全分辨率照片。 */
@Composable
private fun CapturePhoto(path: String, modifier: Modifier, description: String) {
    var finished by remember(path) { mutableStateOf(false) }
    val bitmap by produceState<Bitmap?>(null, path) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, bounds)
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1200) sample *= 2
                BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
            }.getOrNull()
        }
        finished = true
    }
    Surface(modifier, shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceVariant) {
        val photo = bitmap
        if (photo == null) Box(Modifier.fillMaxSize().padding(12.dp), contentAlignment = androidx.compose.ui.Alignment.Center) { Text(if (finished) "原图无法读取" else "正在加载照片…", style = MaterialTheme.typography.bodySmall) }
        else Image(photo.asImageBitmap(), description, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
    }
}

/** 并排展示选定照片，仅对两次有效分析计算面积和色差变化。 */
@Composable
private fun CompareLatestCaptures(newer: CaptureRecord, older: CaptureRecord) {
    val areaDelta = newer.validAnalysis()?.areaMm2?.let { n -> older.validAnalysis()?.areaMm2?.let { n - it } }
    val colorDelta = newer.validAnalysis()?.colorDifference?.let { n -> older.validAnalysis()?.colorDifference?.let { n - it } }
    OutlinedCard(colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("所选两次对比", style = MaterialTheme.typography.titleLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                listOf("较早" to older, "较晚" to newer).forEach { (label, record) ->
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(historyAnalysisLabel(record), style = MaterialTheme.typography.labelSmall)
                        CapturePhoto(record.imagePath, Modifier.fillMaxWidth().height(130.dp), "$label 采集照片")
                        Text("$label · ${DateFormat.getDateInstance().format(Date(record.capturedAt))}", style = MaterialTheme.typography.labelSmall)
                        Text("${formatValue(record.validAnalysis()?.areaMm2)} mm²", style = MaterialTheme.typography.titleSmall)
                    }
                }
            }
            Text("面积变化 ${signedValue(areaDelta)} mm² · 色差变化 ${signedValue(colorDelta)}", style = MaterialTheme.typography.bodySmall)
            Text("原图并排展示，未进行像素级配准。数字差值只描述有效分析结果，不代表改善、恶化或疗效。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** 使用自绘折线显示已保存结果，单个数值显示为一个点，缺失值不伪装为零。 */
@Composable
private fun TrendChart(title: String, values: List<Double>) {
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
                    val x = if (values.size == 1) size.width / 2 else inset + (size.width - inset * 2) * index / (values.size - 1)
                    val y = size.height - inset - ((value - min) / spread * (size.height - inset * 2)).toFloat()
                    androidx.compose.ui.geometry.Offset(x, y)
                }
                listOf(.25f, .75f).forEach { ratio -> drawLine(gridColor, androidx.compose.ui.geometry.Offset(0f, size.height * ratio), androidx.compose.ui.geometry.Offset(size.width, size.height * ratio), 1.dp.toPx()) }
                points.zipWithNext().forEach { (start, end) -> drawLine(chartColor, start, end, 3.dp.toPx()) }
                points.forEach { drawCircle(chartColor, 4.dp.toPx(), it) }
            }
            Text("最早 ${formatValue(values.first())}  →  最近 ${formatValue(values.last())}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** 把有限数值显示为两位小数，缺失或非有限值使用占位符。 */
private fun formatValue(value: Double?): String = value?.takeIf { it.isFinite() }?.let { "%.2f".format(it) } ?: "—"
/** 为变化量保留正负号和两位小数，无有效数值时显示占位符。 */
private fun signedValue(value: Double?): String = value?.takeIf { it.isFinite() }?.let { "%+.2f".format(it) } ?: "—"
/** 只翻译显示文案，数据库仍沿用稳定的英文枚举名称，兼容现有任务记录。 */
internal fun syncLabel(status: SyncStatus): String = when (status) {
    SyncStatus.LOCAL_ONLY -> "已保存在本机"
    SyncStatus.PENDING -> "本地待同步"
    SyncStatus.UPLOADING -> "正在同步"
    SyncStatus.SYNCED -> "已同步"
    SyncStatus.FAILED -> "同步失败"
}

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
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = CaptureHistoryViewModel(app.captures, lesionId) as T
}

@Composable
fun CaptureHistoryScreen(lesionId: String, onBack: (() -> Unit)? = null) {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    val vm = viewModel<CaptureHistoryViewModel>(key = "history-$lesionId", factory = CaptureHistoryViewModelFactory(app, lesionId))
    val records by vm.records.collectAsStateWithLifecycle()
    val bodySite by produceState("随访记录", lesionId) { value = app.lesions.get(lesionId)?.bodySite ?: "随访记录" }
    val chronological = remember(records) { records.reversed() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { PageHeading("历史与趋势", "$bodySite · ${records.size} 次采集", onBack) }
        if (records.isEmpty()) item { EmptyState("等待第一份采集记录", "返回病灶并开始拍照，完成标定、勾画和保存后即可查看。") }
        else {
            val latest = records.first()
            item { Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MetricCard("最近面积 · mm²", formatValue(latest.analysis?.areaMm2), Modifier.weight(1f))
                MetricCard("综合色差 · ΔE", formatValue(latest.analysis?.colorDifference), Modifier.weight(1f))
            } }
            if (records.size >= 2) item { CompareLatestCaptures(records[0], records[1]) }
            if (records.size >= 2) item { HistoricalAlignmentPanel(newer = records[0], older = records[1]) }
            item { OutlinedCard(colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    Text("随访变化", style = MaterialTheme.typography.titleLarge)
                    TrendChart("2D 投影面积 · mm²", chronological.mapNotNull { it.analysis?.areaMm2?.takeIf { value -> value.isFinite() } })
                    TrendChart("综合色差 · ΔE", chronological.mapNotNull { it.analysis?.colorDifference?.takeIf { value -> value.isFinite() } })
                    Text("按采集顺序绘制已保存数值；请结合拍摄距离、角度与标定条件解读变化。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } }
            item { Text("完整采集记录", style = MaterialTheme.typography.titleLarge) }
        }
        items(records, key = { it.id }) { record ->
            OutlinedCard(Modifier.fillMaxWidth(), colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(DateFormat.getDateTimeInstance().format(Date(record.capturedAt)), style = MaterialTheme.typography.titleMedium)
                    CapturePhoto(record.imagePath, Modifier.fillMaxWidth().height(220.dp), "采集原图")
                    Text("2D 面积  ${formatValue(record.analysis?.areaMm2)} mm²", style = MaterialTheme.typography.titleMedium)
                    Text("综合色差 ΔE  ${formatValue(record.analysis?.colorDifference)}")
                    record.analysis?.failureReason?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Text("标定比例 ${formatValue(record.calibration?.pixelsPerMm)} px/mm", style = MaterialTheme.typography.bodySmall)
                    Text("采集设备：${record.deviceModel}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    record.annotation?.let { annotation ->
                        Text("已保存轮廓 ${annotation.points.size} 点 · ${annotation.segmentationVersion ?: "人工轮廓"} · ${if (annotation.edited) "经过人工修正" else "人工确认"}", style = MaterialTheme.typography.bodySmall)
                    }
                    StatusPill(syncLabel(record.syncStatus))
                }
            }
        }
    }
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

@Composable
private fun CompareLatestCaptures(newer: CaptureRecord, older: CaptureRecord) {
    val areaDelta = newer.analysis?.areaMm2?.let { n -> older.analysis?.areaMm2?.let { n - it } }
    val colorDelta = newer.analysis?.colorDifference?.let { n -> older.analysis?.colorDifference?.let { n - it } }
    OutlinedCard(colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("最近两次对比", style = MaterialTheme.typography.titleLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                listOf("较早" to older, "最近" to newer).forEach { (label, record) ->
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        CapturePhoto(record.imagePath, Modifier.fillMaxWidth().height(130.dp), "$label 采集照片")
                        Text("$label · ${DateFormat.getDateInstance().format(Date(record.capturedAt))}", style = MaterialTheme.typography.labelSmall)
                        Text("${formatValue(record.analysis?.areaMm2)} mm²", style = MaterialTheme.typography.titleSmall)
                    }
                }
            }
            Text("面积变化 ${signedValue(areaDelta)} mm² · 色差变化 ${signedValue(colorDelta)}", style = MaterialTheme.typography.bodySmall)
            Text("原图并排展示，未进行像素级配准。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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

private fun formatValue(value: Double?): String = value?.takeIf { it.isFinite() }?.let { "%.2f".format(it) } ?: "—"
private fun signedValue(value: Double?): String = value?.takeIf { it.isFinite() }?.let { "%+.2f".format(it) } ?: "—"
/** 只翻译显示文案，数据库仍沿用稳定的英文枚举名称，兼容现有任务记录。 */
internal fun syncLabel(status: SyncStatus): String = when (status) {
    SyncStatus.LOCAL_ONLY -> "已保存在本机"
    SyncStatus.PENDING -> "本地待同步"
    SyncStatus.UPLOADING -> "正在同步"
    SyncStatus.SYNCED -> "已同步"
    SyncStatus.FAILED -> "同步失败"
}

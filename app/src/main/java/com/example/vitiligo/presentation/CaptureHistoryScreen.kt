/**
 * 病灶随访历史页：从 Room 订阅采集记录，展示原图、面积/综合色差、最近两次摘要和趋势。
 * 当前对比只是数值与原图并排展示，未做像素配准；页面提示用于防止把未对齐照片误读为精确进展。
 */
package com.example.vitiligo.presentation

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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.domain.model.CaptureRecord
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import java.text.DateFormat
import java.util.Date

/** 单个病灶历史数据的订阅状态，按路由中的病灶 ID 创建。 */
private class CaptureHistoryViewModel(repository: com.example.vitiligo.domain.repository.CaptureRepository, lesionId: String) : ViewModel() {
    val records: StateFlow<List<CaptureRecord>> = repository.observeForLesion(lesionId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
}

private class CaptureHistoryViewModelFactory(private val app: VitiligoApplication, private val lesionId: String) : androidx.lifecycle.ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = CaptureHistoryViewModel(app.captures, lesionId) as T
}

@Composable
fun CaptureHistoryScreen(lesionId: String) {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    val vm = viewModel<CaptureHistoryViewModel>(key = "history-$lesionId", factory = CaptureHistoryViewModelFactory(app, lesionId))
    val records by vm.records.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("采集历史", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(12.dp))
        if (records.isEmpty()) Text("暂无采集记录。完成拍照、标定和分析后，记录会自动保存在本机。")
        else {
            val chronological = records.reversed()
            if (records.size >= 2) {
                CompareLatestCaptures(records[0], records[1])
                Spacer(Modifier.height(12.dp))
            }
            TrendChart("2D 投影面积趋势 (mm²)", chronological.mapNotNull { it.analysis?.areaMm2 })
            TrendChart("综合色差趋势 (ΔE)", chronological.mapNotNull { it.analysis?.colorDifference })
            Text("趋势仅反映已保存的分析值；本机 V1 尚未完成自动图像配准，需结合原图确认拍摄角度、距离和标定条件。", style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(8.dp))
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(records, key = { it.id }) { record ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(DateFormat.getDateTimeInstance().format(Date(record.capturedAt)), style = MaterialTheme.typography.titleSmall)
                        val bitmap = remember(record.imagePath) { BitmapFactory.decodeFile(record.imagePath) }
                        if (bitmap != null) Image(bitmap.asImageBitmap(), "采集原图", Modifier.fillMaxWidth().heightIn(max = 260.dp), contentScale = ContentScale.Fit)
                        Text("面积：${record.analysis?.areaMm2?.let { "%.2f".format(it) } ?: "未分析"} mm²")
                        Text("综合色差 ΔE：${record.analysis?.colorDifference?.let { "%.2f".format(it) } ?: "未分析"}")
                        Text("标定：${record.calibration?.let { "%.2f".format(it.pixelsPerMm) + " px/mm" } ?: "无"} · ${record.syncStatus}")
                    }
                }
            }
        }
    }
}

@Composable
private fun CompareLatestCaptures(newer: CaptureRecord, older: CaptureRecord) {
    // records 查询已按时间倒序；参数顺序明确为新记录、旧记录，变化量按“新减旧”计算。
    val newerBitmap = remember(newer.imagePath) { BitmapFactory.decodeFile(newer.imagePath) }
    val olderBitmap = remember(older.imagePath) { BitmapFactory.decodeFile(older.imagePath) }
    val areaDelta = if (newer.analysis?.areaMm2 != null && older.analysis?.areaMm2 != null) newer.analysis.areaMm2 - older.analysis.areaMm2 else null
    val colorDelta = if (newer.analysis?.colorDifference != null && older.analysis?.colorDifference != null) newer.analysis.colorDifference - older.analysis.colorDifference else null
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("最近两次采集对比", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("较早 · ${DateFormat.getDateInstance().format(Date(older.capturedAt))}", style = MaterialTheme.typography.bodySmall)
                    olderBitmap?.let { Image(it.asImageBitmap(), "较早采集照片", Modifier.fillMaxWidth().height(120.dp), contentScale = ContentScale.Crop) }
                    Text("面积 ${older.analysis?.areaMm2?.let { "%.2f".format(it) } ?: "—"} mm²")
                    Text("ΔE ${older.analysis?.colorDifference?.let { "%.2f".format(it) } ?: "—"}")
                }
                Column(Modifier.weight(1f)) {
                    Text("最近 · ${DateFormat.getDateInstance().format(Date(newer.capturedAt))}", style = MaterialTheme.typography.bodySmall)
                    newerBitmap?.let { Image(it.asImageBitmap(), "最近采集照片", Modifier.fillMaxWidth().height(120.dp), contentScale = ContentScale.Crop) }
                    Text("面积 ${newer.analysis?.areaMm2?.let { "%.2f".format(it) } ?: "—"} mm²")
                    Text("ΔE ${newer.analysis?.colorDifference?.let { "%.2f".format(it) } ?: "—"}")
                }
            }
            Text("变化：面积 ${areaDelta?.let { "%+.2f mm²".format(it) } ?: "数据不足"}；综合色差 ${colorDelta?.let { "%+.2f".format(it) } ?: "数据不足"}")
            Text("原图并排展示，未做像素级配准。", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun TrendChart(title: String, values: List<Double>) {
    // 使用 Canvas 绘制轻量折线，不依赖图表库；值按传入的时间顺序归一化到当前绘图区。
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        if (values.isEmpty()) {
            Text("暂无可绘制的数据", style = MaterialTheme.typography.bodySmall)
        } else {
            val chartColor = MaterialTheme.colorScheme.primary
            Canvas(Modifier.fillMaxWidth().height(96.dp)) {
                val minValue = values.minOrNull() ?: 0.0
                val maxValue = values.maxOrNull() ?: minValue
                val spread = (maxValue - minValue).takeIf { it > 0.0 } ?: 1.0
                val points = values.mapIndexed { index, value ->
                    val x = if (values.size == 1) size.width / 2 else size.width * index / (values.size - 1)
                    val y = size.height - ((value - minValue) / spread * (size.height - 16.dp.toPx()) + 8.dp.toPx()).toFloat()
                    androidx.compose.ui.geometry.Offset(x, y)
                }
                drawLine(Color.LightGray, androidx.compose.ui.geometry.Offset(0f, size.height - 4.dp.toPx()), androidx.compose.ui.geometry.Offset(size.width, size.height - 4.dp.toPx()), 1.dp.toPx())
                points.zipWithNext().forEach { (start, end) -> drawLine(chartColor, start, end, 3.dp.toPx()) }
                points.forEach { drawCircle(chartColor, 5.dp.toPx(), it) }
            }
            Text("最早 ${"%.2f".format(values.first())}   →   最近 ${"%.2f".format(values.last())}", style = MaterialTheme.typography.bodySmall)
        }
    }
}

package com.example.vitiligo.presentation.banlan

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.example.vitiligo.algorithms.*
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** 校准期间保留实时取景，禁用普通快门和参数调整。 */
@Composable
internal fun CalibrationSteps(white: Boolean, busy: Boolean, ready: Boolean, error: String,
    take: () -> Unit, restart: () -> Unit, cancel: () -> Unit) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        CaptureSteps(if (white) 1 else 0, listOf("暗场", "白板"))
        Text(if (white) "移开遮光盖，用漫反射白参考板铺满画面。保持与拍摄时相同的光照、距离和角度，避开反光。"
            else "先固定曝光、增益和补光。用不透光的镜头盖完全遮住镜头，等待画面稳定。请准备好漫反射白参考板。",
            style = MaterialTheme.typography.bodyMedium)
        Text("参考只用于本次连接，不计入足迹。", style = MaterialTheme.typography.bodySmall)
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        Button(onClick = take, enabled = !busy && ready, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(when {
                busy -> "正在检查参考…"
                !ready -> "等待画面"
                white -> "采集白板并校准"
                else -> "采集暗场"
            })
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            if (white) TextButton(onClick = restart, enabled = !busy) { Text("重拍暗场") }
            TextButton(onClick = cancel, enabled = !busy) { Text("取消校准") }
        }
    }
}

private fun percent(value: Double) = String.format(Locale.ROOT, "%.1f%%", value * 100)
private fun signal(value: Double) = String.format(Locale.ROOT, "%.4g", value)
private fun nm(value: Double) = value.toString().removeSuffix(".0")

/** 只评估实际保存的光谱，读取失败不影响原始文件导出。 */
@Composable
internal fun SpectrumReportPanel(folder: File, cube: SpectralCube) {
    val loaded by produceState<Result<SpectralReport>?>(null, cube) {
        value = withContext(Dispatchers.IO) { runCatching { SpectralReport.read(folder, cube) } }
    }
    val report = loaded?.getOrNull()
    if (report == null) {
        if (loaded == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else Text("质量评价暂不可用，请检查数据文件。")
        return
    }
    val quality = report.quality
    val low = quality.bands.minOf { it.validFraction }
    val warnings = quality.warnings + listOfNotNull(report.note,
        if ((report.rawClipping?.fraction ?: 0.0) >= .01) "RAW 满码像素较多，建议减少曝光后重拍。" else null)
    val points = remember(report) {
        quality.bands.mapNotNull { row ->
            SpectralSample(row.wavelengthNm ?: return@mapNotNull null, row.relative ?: row.mean ?: return@mapNotNull null)
        }.sortedBy { it.x }
    }
    var details by rememberSaveable(folder.name) { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.large) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("采集质量", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Text(if (warnings.isNotEmpty()) "建议复核" else "信号未见明显异常",
                    color = if (warnings.isEmpty()) Color(0xFF215A4A) else Color(0xFF8B431D),
                    style = MaterialTheme.typography.labelLarge)
            }
            Text("最低波段有效率 ${percent(low)}  ·  " + if (quality.calibrated) "已做黑白校准" else "未做黑白校准",
                style = MaterialTheme.typography.bodyMedium)
            if (cube.woodLamp) Text("伍德灯采集只显示原始发光信号，常规反射光分析不适用。", style = MaterialTheme.typography.bodySmall)
            else if (!quality.calibrated) Text("当前显示原始信号。需要相对曲线时，请在拍摄前完成黑白参考校准。", style = MaterialTheme.typography.bodySmall)
            warnings.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF803B1E)) }
            TextButton(onClick = { details = !details }) { Text(if (details) "收起检查项" else "逐波段检查 ›") }
            if (details) {
                report.verifiedAt?.let {
                    Text("校准确认时间 " + java.text.SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(java.util.Date(it)))
                }
                val raw = report.rawClipping
                Text(if (raw == null) "未识别 RAW 存储格式，无法确认原始满码比例。"
                    else "RAW 满码比例 ${percent(raw.fraction)}（按 ${raw.storageBits} 位存储上限，传感器实际饱和点可能更低）",
                    style = MaterialTheme.typography.bodySmall)
                report.settings?.let {
                    Text("曝光 ${it.exposureMs.ifBlank { "未知" }} ms · 增益 ${it.gain ?: "—"} · 补光 ${when(it.led) {true -> "开"; false -> "关"; null -> "—"}}")
                }
                Text("纹理对比 ${quality.focusContrast?.let(::percent) ?: "—"}。低纹理不一定失焦，请目视检查。")
                quality.bands.forEach { row ->
                    val label = row.wavelengthNm?.let { nm(it) + " nm" } ?: "波段 ${row.index + 1}"
                    Text("$label   有效 ${percent(row.validFraction)}" +
                        (row.outsideFraction?.let { "   超参考 ${percent(it)}" } ?: "") +
                        if (row.flat) "   近乎平坦" else "", style = MaterialTheme.typography.bodySmall)
                }
                Text("正且有限的像素计为有效。超参考指校准后小于 0 或超过 1.05 的有效像素。此检查不能确认绝对曝光、对焦或肤质。", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    SpectralPlot("全图光谱曲线", points, quality.calibrated)
}

/** 光谱图按真实波长间隔排布。点按折线查看最近的真实波段，不插值读数。 */
@Composable
internal fun SpectralPlot(title: String, points: List<SpectralSample>, calibrated: Boolean) {
    if (points.size < 2 || points.last().x <= points.first().x) {
        Text("有效波长不足，无法绘制$title。", style = MaterialTheme.typography.bodySmall)
        return
    }
    var cursor by remember(points) { mutableIntStateOf(points.size / 2) }
    val x0 = points.first().x
    val x1 = points.last().x
    val min = minOf(0.0, points.minOf { minOf(it.first, it.second ?: it.first) })
    val max = maxOf(0.0, points.maxOf { maxOf(it.first, it.second ?: it.first) })
    val top = if (max > min) max else min + 1
    val current = points[cursor]
    val teal = Color(0xFF19645B)
    val grid = MaterialTheme.colorScheme.outlineVariant
    val readout = nm(current.x) + " nm    " + if (current.second != null)
        "A  ${signal(current.first)}    B  ${signal(current.second)}" else signal(current.first)
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(if (calibrated) "黑白校准后相对信号 · 无量纲" else "原始平均信号 · 任意单位",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (current.second != null) Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("● A 关注区", color = BanlanPlum)
            Text("■ B 参照区", color = teal)
        }
        Row(Modifier.fillMaxWidth()) {
            Column(Modifier.height(134.dp).padding(end = 6.dp), verticalArrangement = Arrangement.SpaceBetween) {
                Text(signal(top), style = MaterialTheme.typography.labelSmall)
                Text(signal(min), style = MaterialTheme.typography.labelSmall)
            }
            Column(Modifier.weight(1f)) {
                Canvas(Modifier.fillMaxWidth().height(134.dp).padding(5.dp)
                    .semantics { contentDescription = "$title，$readout" }
                    .pointerInput(points) {
                        detectTapGestures { pos ->
                            val wavelength = x0 + (x1-x0)*pos.x/size.width
                            cursor = points.indices.minBy { abs(points[it].x - wavelength) }
                        }
                    }) {
                    fun x(p: SpectralSample) = ((p.x-x0)/(x1-x0)).toFloat() * size.width
                    fun y(v: Double) = ((top-v)/(top-min)).toFloat() * size.height
                    repeat(5) {
                        val h = size.height * it/4
                        drawLine(grid, Offset(0f,h), Offset(size.width,h), 1.dp.toPx())
                    }
                    drawLine(BanlanGold, Offset(x(current),0f), Offset(x(current),size.height), 2.dp.toPx())
                    fun series(second: Boolean, color: Color) {
                        var previous: Offset? = null
                        points.forEachIndexed { i, p ->
                            val v = if (second) p.second else p.first
                            if (v == null) { previous = null; return@forEachIndexed }
                            val pos = Offset(x(p), y(v))
                            previous?.let { drawLine(color, it, pos, 2.dp.toPx()) }
                            val r = if (i == cursor) 5.dp.toPx() else 3.dp.toPx()
                            if (second) drawRect(color, pos - Offset(r,r), androidx.compose.ui.geometry.Size(2*r,2*r))
                            else drawCircle(color, r, pos)
                            previous = pos
                        }
                    }
                    series(false, BanlanPlum)
                    if (current.second != null) series(true, teal)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(nm(x0), style = MaterialTheme.typography.bodySmall)
                    Text("波长 / nm", style = MaterialTheme.typography.bodySmall)
                    Text(nm(x1), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Text(readout, style = MaterialTheme.typography.titleSmall)
        Text("点曲线查看波段均值。缺少波长或有效信号的波段不显示，连线仅供观察。", style = MaterialTheme.typography.bodySmall)
    }
}

/** 选区变化时取消旧结果。原始指数与校准曲线分开标示。 */
@Composable
internal fun RegionCurves(folder: File, cube: SpectralCube, selection: SkinDifference) {
    val result by key(cube, selection) {
        produceState<Result<Pair<List<SpectralSample>, Boolean>>?>(null) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    val profile = SpectralReport.read(folder, cube).calibration
                    SpectralMetrics.regions(cube, selection, profile) to (profile != null)
                }
            }
        }
    }
    val pair = result?.getOrNull()
    if (pair != null) SpectralPlot("选区光谱对比", pair.first, pair.second)
    else if (result == null) LinearProgressIndicator(Modifier.fillMaxWidth())
    else Text("暂时无法读取选区曲线。")
}

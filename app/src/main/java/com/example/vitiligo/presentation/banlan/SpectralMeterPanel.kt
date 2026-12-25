package com.example.vitiligo.presentation.banlan

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.vitiligo.algorithms.OpticalSettings
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

/** 直方图按 4 个灰阶并一柱，平方根缩放让少量过亮像素也可见。 */
@Composable
internal fun ExposureMeter(values: MateSpecControls, histogram: LiveHistogram?, enabled: Boolean,
    tuning: AtomicBoolean?, autoAdjust: () -> Unit) {
    val state = values.optics()
    val clipped = histogram?.let { String.format(Locale.ROOT, "%.2f%%", it.clipped * 100) } ?: "—"
    val advice = histogram?.let(values::recommend)
    val warning = (histogram?.clipped ?: 0.0) >= .01
    val tint = if (warning) Color(0xFFFFB18B) else BanlanMint
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Canvas(Modifier.weight(1f).height(39.dp).semantics {
                contentDescription = "波段预览亮度直方图，预览饱和 $clipped"
            }) {
                val bins = histogram?.bins ?: return@Canvas
                val bars = IntArray(64) { i -> (0..3).sumOf { bins[4 * i + it] } }
                val peak = bars.max().coerceAtLeast(1)
                val step = size.width / bars.size
                bars.forEachIndexed { i, n ->
                    val height = size.height * sqrt(n.toFloat() / peak)
                    drawRect(if (i == 63 && warning) tint else BanlanGold,
                        Offset(i * step, size.height - height), Size(step * .84f, height))
                }
                drawLine(Color.White.copy(alpha = .5f), Offset(0f, size.height), Offset(size.width, size.height))
            }
            Column {
                Text("预览饱和 $clipped", color = tint, style = MaterialTheme.typography.labelMedium)
                Text("曝光 ${state.exposureMs.ifBlank { "—" }} ms · 增益 ${state.gain ?: "—"}",
                    style = MaterialTheme.typography.labelSmall)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(when {
                tuning != null -> "调节中，请保持画面稳定"
                advice == null -> "等待 MSI 画面"
                else -> advice.text
            }, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            if (tuning != null) TextButton(onClick = { tuning.set(false) }) { Text("停止调节") }
            else FilledTonalButton(onClick = autoAdjust, enabled = enabled && advice?.adjustable == true) {
                Text("自动调参")
            }
        }
    }
}

/** 快速验证只采白板。参数不一致时先单独确认恢复，避免切灯后立即取到旧帧。 */
@Composable
internal fun WhiteCheckSteps(saved: OpticalSettings, current: OpticalSettings, busy: Boolean,
    ready: Boolean, status: String, take: () -> Unit, redo: () -> Unit, cancel: () -> Unit) {
    val restore = saved != current
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("快速白板验证", style = MaterialTheme.typography.titleMedium)
        Text(if (restore) "先恢复校准时的相机参数，再拍白板。"
            else "用同一块漫反射白板铺满画面，保持原来的照明、距离和角度，避开阴影和反光。",
            style = MaterialTheme.typography.bodyMedium)
        Text("曝光 ${saved.exposureMs} ms · 增益 ${saved.gain ?: "—"} · 补光 " +
            when (saved.led) { true -> "开"; false -> "关"; null -> "—" },
            style = MaterialTheme.typography.bodySmall)
        if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodyMedium)
        Button(take, enabled = ready && !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(when {
                busy -> "正在检查…"
                !ready -> "等待画面"
                restore -> "恢复上述参数"
                else -> "拍白板并验证"
            })
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            TextButton(redo, enabled = !busy) { Text("重做黑白校准") }
            TextButton(cancel, enabled = !busy) { Text("取消") }
        }
    }
}

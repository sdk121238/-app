package com.example.vitiligo.presentation.banlan

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.algorithms.*
import java.util.Locale
import kotlinx.coroutines.*
import kotlin.math.abs

internal val SkinMetric.label get() = when (this) {
    SkinMetric.PIGMENT -> "色素"
    SkinMetric.HEMOGLOBIN -> "血红蛋白"
    SkinMetric.WATER -> "水分"
}

internal fun SkinMap.number(value: Float): String {
    if (!value.isFinite()) return "无效"
    val water = metric == SkinMetric.WATER
    if (abs(value) < (if (water) .0005f else .05f)) return "0"
    return String.format(Locale.ROOT, if (water) "%+.3f" else "%+.1f", value)
}

internal val SkinMap.channelText get() = bands.joinToString(" / ") { it.nm.toString().removeSuffix(".0") } + " nm"
internal val SkinMap.baseText get() = reference?.let { "参照圈 (${it.center.x}, ${it.center.y}) · 半径 ${it.radius} px" } ?: "全图有效像素中位数"

@Composable
internal fun HeatmapEntry(cube: SkinSpectrum, reference: MapReference? = null) {
    var open by remember(cube) { mutableStateOf(false) }
    OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Text(if (reference == null) "查看皮肤热力图  ›" else "以 B 区为参照查看热力图  ›")
    }
    if (open) HeatmapDialog(cube, reference) { open = false }
}

/** 热力图与原波段尺寸一致。滑动时只改变绘制透明度，不重新计算指数。 */
internal data class RenderedMap(val map: SkinMap, val colors: Bitmap, val base: Bitmap)
private fun render(cube: SkinSpectrum, map: SkinMap): RenderedMap {
    val original = cube.rawBand(map.bands.first().index)
    var lo = Float.POSITIVE_INFINITY
    var hi = Float.NEGATIVE_INFINITY
    for (i in map.values.indices) if (map.values[i].isFinite()) {
        lo = minOf(lo, original[i])
        hi = maxOf(hi, original[i])
    }
    fun bitmap(pixel: (Int) -> Int) = Bitmap.createBitmap(IntArray(map.values.size, pixel),
        map.width, map.height, Bitmap.Config.ARGB_8888)
    return RenderedMap(map, bitmap { MapColors.color(map.values[it], map.limit) }, bitmap { i ->
        if (!map.values[i].isFinite()) MapColors.INVALID else {
            val v = if (hi > lo) ((original[i] - lo) / (hi - lo) * 255).toInt().coerceIn(0,255) else 128
            (255 shl 24) or (v * 0x010101)
        }
    })
}

/** 支持近红外独立文件，不要求它含红光或能做 A/B 色素分析。 */
@Composable
internal fun HeatmapDialog(cube: SkinSpectrum, initial: MapReference?, imported: Boolean = false, close: () -> Unit) {
    val algorithm = (LocalContext.current.applicationContext as VitiligoApplication).algorithms.skinMaps
    val available = remember(cube) { SkinMetric.entries.filter { algorithm.bands(cube, it).isNotEmpty() } }
    var metric by remember(cube) { mutableStateOf(when {
        imported && SkinMetric.WATER in available -> SkinMetric.WATER
        else -> available.firstOrNull() ?: SkinMetric.PIGMENT
    }) }
    var reference by remember(cube) { mutableStateOf(initial) }
    var cursor by remember(cube) { mutableStateOf<SkinPoint?>(null) }
    var opacity by remember { mutableFloatStateOf(.9f) }
    val image by key(cube, metric, reference) {
        val chosen = metric
        val base = reference
        produceState<Result<RenderedMap>?>(null) {
            if (chosen in available) value = withContext(Dispatchers.Default) {
                runCatching { render(cube, algorithm.compute(cube, chosen, base)) }
            }
        }
    }
    val frame = image?.getOrNull()
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Box(Modifier.safeDrawingPadding()) {
                BanlanPage("皮肤热力图", onBack = close, fixedTitle = true,
                    subtitle = if (imported) "外部光谱 · 仅本次查看" else "同图相对分布 · 试验版") {
                    item {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            SkinMetric.entries.forEach { kind ->
                                val active = kind == metric
                                Box(Modifier.weight(1f).heightIn(min = 48.dp)
                                    .background(if (active) BanlanPlum else MaterialTheme.colorScheme.surfaceContainer,
                                        MaterialTheme.shapes.medium)
                                    .semantics { selected = active }
                                    .clickable(role = Role.Tab) { metric = kind }, contentAlignment = Alignment.Center) {
                                    Text(kind.label, style = MaterialTheme.typography.labelLarge,
                                        color = if (active) Color.White else MaterialTheme.colorScheme.onSurface)
                                }
                            }
                        }
                    }
                    if (metric !in available) item {
                        val range = cube.wavelengthsNm.filterNotNull()
                        Text(when (metric) {
                            SkinMetric.WATER -> "本组缺少可用的近红外波段。水分吸收图需要约 850 和 970 nm。可从「我的 → 导入光谱看热力图」打开兼容数据。"
                            SkinMetric.PIGMENT -> "缺少约 660 nm 的红光波段，无法计算色素指数。"
                            SkinMetric.HEMOGLOBIN -> "需同时具备约 560 和 660 nm 波段才能计算血红蛋白相关指数。"
                        })
                        if (range.isNotEmpty()) Text("本组有效波长 ${range.min()}–${range.max()} nm",
                            Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodySmall)
                    } else if (frame == null) item {
                        if (image == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else {
                            Text(image?.exceptionOrNull()?.message ?: "计算失败，请检查文件。")
                            if (reference != null) TextButton({ reference = null }) { Text("恢复全图中位数") }
                        }
                    } else {
                        val map = frame.map
                        val p = cursor
                        item {
                            MapImage(frame, opacity, p) { cursor = it }
                            Spacer(Modifier.height(12.dp))
                            Box(Modifier.fillMaxWidth().height(10.dp).background(
                                Brush.horizontalGradient(MapColors.stops.map { Color(it) }), MaterialTheme.shapes.small))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("较低 ${map.number(-map.limit)}", style = MaterialTheme.typography.labelMedium)
                                Text("参照 0", style = MaterialTheme.typography.labelMedium)
                                Text("${map.number(map.limit)} 较高", style = MaterialTheme.typography.labelMedium)
                            }
                            Text("深灰为无效信号 · 自动色阶 · 无量纲", Modifier.padding(top = 4.dp),
                                style = MaterialTheme.typography.bodySmall)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("灰度", style = MaterialTheme.typography.labelMedium)
                                Slider(opacity, { opacity = it }, Modifier.weight(1f).padding(horizontal = 10.dp)
                                    .semantics { contentDescription = "热力图叠加强度" })
                                Text("热图", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                        item {
                            val v = p?.let { map.values[it.y * map.width + it.x] }
                            Text(if (p != null && v != null) "点读 (${p.x}, ${p.y})  ·  ${map.number(v)}"
                                else "点按图像查看该位置的指数差", style = MaterialTheme.typography.titleSmall)
                            Text("参照 · ${map.baseText}", style = MaterialTheme.typography.bodyMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(enabled = v?.isFinite() == true, onClick = {
                                    p?.let { reference = MapReference(it, initial?.radius ?: 2) }
                                }) { Text("以此处为参照") }
                                if (reference != null) TextButton({ reference = null }) { Text("恢复全图") }
                                if (initial != null && reference != initial) TextButton({ reference = initial }) { Text("用 B 区") }
                            }
                        }
                        item {
                            Text(when (metric) {
                                SkinMetric.PIGMENT -> "红光吸收相关的色素指数。阴影和毛发也可能让指数升高。"
                                SkinMetric.HEMOGLOBIN -> "红绿光计算的红斑指数，反映血红蛋白相关的光学差异，受色素和光照影响。"
                                SkinMetric.WATER -> "近红外水吸收指数。只能比较同图水分相关信号，不能推算角质层含水率或干燥程度。"
                            }, style = MaterialTheme.typography.bodyMedium)
                            Text("${map.channelText} · 原始波段 · 有效 ${map.validCount} / ${map.values.size}",
                                Modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.bodySmall)
                            Text("全图包含背景。请选光照相近的皮肤作参照，避开高光和阴影。颜色仅表示本图内的相对差异，不代表浓度或诊断结果。",
                                style = MaterialTheme.typography.bodySmall)
                            ExportHeatmap(frame)
                        }
                    }
                }
            }
        }
    }
}

/** 坐标按实际图像的像素中心投影，不包含外边距。 */
@Composable
private fun MapImage(frame: RenderedMap, alpha: Float, cursor: SkinPoint?, choose: (SkinPoint) -> Unit) {
    val map = frame.map
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(Modifier.heightIn(max = 360.dp).aspectRatio(map.width.toFloat() / map.height)
            .pointerInput(map) {
                detectTapGestures { pos ->
                    choose(SkinPoint((pos.x / size.width * map.width).toInt().coerceIn(0,map.width - 1),
                        (pos.y / size.height * map.height).toInt().coerceIn(0,map.height - 1)))
                }
            }) {
            Image(frame.base.asImageBitmap(), null, Modifier.matchParentSize())
            Image(frame.colors.asImageBitmap(), "${map.metric.label}相对热力图", Modifier.matchParentSize(),
                alpha = alpha, filterQuality = FilterQuality.None)
            Canvas(Modifier.matchParentSize()) {
                fun ring(p: SkinPoint, radius: Float, color: Color) {
                    val center = Offset((p.x + .5f) * size.width / map.width, (p.y + .5f) * size.height / map.height)
                    drawCircle(Color.Black, radius, center, style = Stroke(4.dp.toPx()))
                    drawCircle(color, radius, center, style = Stroke(2.dp.toPx()))
                }
                map.reference?.let { ring(it.center, (it.radius + .5f) * size.width / map.width, Color.White) }
                cursor?.let { ring(it, 8.dp.toPx(), Color.Yellow) }
            }
        }
    }
}

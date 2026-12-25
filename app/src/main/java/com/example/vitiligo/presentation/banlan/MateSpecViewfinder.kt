/** 光谱取景与控制台。预览和控件分开布局，调参时不遮挡图像。 */
package com.example.vitiligo.presentation.banlan

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.vitiligo.presentation.components.AppGlyph
import com.example.vitiligo.presentation.components.Glyph
import kotlin.math.roundToInt

/** 取景使用中性黑底，避免背景色干扰观察。 */
@Composable
internal fun SpectralViewfinder(
    frame: Bitmap?, error: String?, mode: MateSpecMode, band: MateSpecBand?,
    horizontal: Boolean, vertical: Boolean, expanded: Boolean, onExpand: () -> Unit,
    onBands: () -> Unit, onResetBand: () -> Unit, enabled: Boolean,
) {
    Column(Modifier.fillMaxSize().background(Color.Black)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (mode == MateSpecMode.Msi) {
                TextButton(onClick = onBands, enabled = enabled) {
                    Text(band?.label ?: "全部波段")
                    Text("  ▾")
                }
            } else Text(mode.name.uppercase(), style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.weight(1f))
            if (frame != null) Text("${frame.width} × ${frame.height}", style = MaterialTheme.typography.labelMedium,
                color = Color.LightGray)
            TextButton(onClick = onExpand) { Text(if (expanded) "还原" else "全屏") }
        }
        Box(Modifier.fillMaxWidth().weight(1f).clipToBounds(), contentAlignment = Alignment.Center) {
            if (frame == null) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    if (error == null) CircularProgressIndicator(Modifier.size(28.dp))
                    Text(error ?: "正在等待预览画面…", Modifier.padding(top = 8.dp),
                        style = MaterialTheme.typography.bodySmall)
                    if (band != null) TextButton(onClick = onResetBand) { Text("返回全部波段") }
                }
            } else key(mode, band, expanded, frame.width, frame.height) {
                var zoom by remember { mutableFloatStateOf(1f) }
                var offset by remember { mutableStateOf(Offset.Zero) }
                var bounds by remember { mutableStateOf(IntSize.Zero) }
                val transform = rememberTransformableState { scale, pan, _ ->
                    zoom = (zoom * scale).coerceIn(1f, 5f)
                    val fit = minOf(bounds.width.toFloat() / frame.width, bounds.height.toFloat() / frame.height)
                    val limitX = ((frame.width * fit * zoom - bounds.width) / 2f).coerceAtLeast(0f)
                    val limitY = ((frame.height * fit * zoom - bounds.height) / 2f).coerceAtLeast(0f)
                    offset = Offset((offset.x + pan.x).coerceIn(-limitX, limitX),
                        (offset.y + pan.y).coerceIn(-limitY, limitY))
                }
                Image(frame.asImageBitmap(), "MateSpec 相机预览",
                    Modifier.fillMaxSize().onSizeChanged { bounds = it }.transformable(transform)
                        .pointerInput(Unit) {
                            detectTapGestures(onDoubleTap = {
                                zoom = if (zoom > 1f) 1f else 2f
                                offset = Offset.Zero
                            })
                        }.graphicsLayer {
                            scaleX = if (horizontal) -zoom else zoom
                            scaleY = if (vertical) -zoom else zoom
                            translationX = offset.x
                            translationY = offset.y
                        }, contentScale = ContentScale.Fit)
                if (zoom > 1f) Text("%.1f×".format(zoom), Modifier.align(Alignment.BottomEnd)
                    .background(Color.Black.copy(alpha = .7f)).padding(6.dp), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

/** 左右步进与拖动共用设备档位，松手才发一次 USB 控制命令。 */
@Composable
private fun SpectralAdjustment(
    name: String, position: Int, last: Int, enabled: Boolean,
    display: (Int) -> String, apply: (Int) -> Unit,
) {
    var pending by remember(position, enabled, last) { mutableStateOf<Int?>(null) }
    val index = pending ?: position
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.width(76.dp)) {
            Text(name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(display(index), style = MaterialTheme.typography.titleSmall, maxLines = 1)
        }
        @Composable fun step(delta: Int) {
            val label = if (delta < 0) "降低$name" else "增加$name"
            FilledTonalIconButton(onClick = { apply(index + delta) },
                enabled = enabled && index + delta in 0..last, modifier = Modifier.size(48.dp)
                    .semantics { contentDescription = label }) {
                Text(if (delta < 0) "−" else "+", style = MaterialTheme.typography.titleLarge)
            }
        }
        step(-1)
        Slider(value = index.toFloat(), onValueChange = { pending = it.roundToInt() },
            modifier = Modifier.weight(1f).semantics { contentDescription = name },
            enabled = enabled && last > 0, valueRange = 0f..last.coerceAtLeast(1).toFloat(),
            steps = if (last in 2..30) last - 1 else 0,
            onValueChangeFinished = {
                pending?.takeIf { it != position }?.let(apply)
                pending = null
            })
        step(1)
    }
}

@Composable
internal fun SpectralControls(
    mode: MateSpecMode, values: MateSpecControls, enabled: Boolean, canSave: Boolean, professional: Boolean, linked: Boolean,
    wood: Boolean, toggleWood: () -> Unit,
    calibrated: Boolean, onCalibrate: () -> Unit, canVerify: Boolean, verify: () -> Unit,
    histogram: LiveHistogram?, tuning: java.util.concurrent.atomic.AtomicBoolean?, autoAdjust: () -> Unit,
    onMode: (MateSpecMode) -> Unit, onExposure: (Int) -> Unit, onGain: (Int) -> Unit,
    onLed: (Boolean) -> Unit, onSave: () -> Unit, onData: () -> Unit, onDisplay: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (mode == MateSpecMode.Msi) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (wood) "伍德灯 · 自动分割" else "普通光谱", Modifier.weight(1f),
                        style = MaterialTheme.typography.labelLarge)
                    TextButton(toggleWood, enabled = enabled) { Text(if (wood) "切回普通" else "伍德灯模式 ›") }
                }
                ExposureMeter(values, histogram, enabled, tuning, autoAdjust)
                if (!wood && canVerify) TextButton(onClick = verify, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                    Text(if (calibrated) "已校准 · 快速验证白板" else "已存校准 · 快速验证白板 ›")
                }
            }
            if (professional && !wood) Row(Modifier.fillMaxWidth().clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainer)
                .padding(3.dp)) {
                for (choice in MateSpecMode.entries) {
                    val selected = mode == choice
                    Box(Modifier.weight(1f).heightIn(min = 48.dp).clip(CircleShape)
                        .background(if (selected) BanlanGold else Color.Transparent)
                        .clickable(enabled = enabled && !selected, role = Role.Tab) { onMode(choice) }
                        .semantics { this.selected = selected }, contentAlignment = Alignment.Center) {
                        Text(choice.name.uppercase(), color = if (selected) BanlanPlum else Color.White,
                            fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            if (wood) Text("外置伍德灯 · 关闭补光，保留周围皮肤", style = MaterialTheme.typography.bodySmall)
            else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (mode == MateSpecMode.Msi) {
                    TextButton(onClick = onCalibrate, enabled = enabled, modifier = Modifier.weight(1f)) {
                        Text(when {
                            calibrated && !canVerify -> "✓ 已校准 · 重做"
                            canVerify -> "重做黑白校准"
                            else -> "黑白参考校准 ›"
                        })
                    }
                } else Text("切回 MSI 可校准拍摄", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                Text(if (values.ledSupported) "LED 补光" else "不支持补光",
                    style = MaterialTheme.typography.labelMedium)
                Switch(values.ledEnabled, onCheckedChange = onLed, enabled = enabled && values.ledSupported,
                    modifier = Modifier.padding(start = 8.dp).semantics { contentDescription = "LED 补光" })
            }
            if (professional) SpectralAdjustment("曝光", values.selectedExposure, values.exposureLabels.lastIndex,
                enabled && values.exposureSupported && values.exposureLabels.isNotEmpty(),
                { values.exposureLabels.getOrNull(it)?.let { label -> "$label ms" } ?: "—" }, onExposure)
            val step = values.gainStep
            if (professional) SpectralAdjustment("增益", ((values.gain - values.gainMin) / step).coerceAtLeast(0),
                ((values.gainMax - values.gainMin) / step).coerceAtLeast(0), enabled && values.gainSupported,
                { if (values.gainSupported) (values.gainMin + it * step).toString() else "—" },
                { onGain(values.gainMin + it * step) })
        }
        HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly) {
            @Composable fun tool(icon: Glyph, label: String, click: () -> Unit) {
                Column(Modifier.sizeIn(minWidth = 68.dp, minHeight = 64.dp).clip(MaterialTheme.shapes.medium)
                    .clickable(enabled = enabled, onClick = click),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    AppGlyph(icon)
                    Text(label, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelMedium)
                }
            }
            tool(Glyph.DOCUMENT, "采集记录", onData)
            val msi = mode == MateSpecMode.Msi
            val label = when {
                !enabled -> "处理中…"
                !msi -> "切回 MSI"
                !canSave -> "等待画面"
                wood -> "拍摄并分割"
                linked -> "拍下来"
                else -> "采集单帧"
            }
            val ready = enabled && (!msi || canSave)
            val color = if (ready) BanlanGold else MaterialTheme.colorScheme.outlineVariant
            Column(Modifier.clip(MaterialTheme.shapes.medium)
                .clickable(enabled = ready, role = Role.Button) {
                    if (msi) onSave() else onMode(MateSpecMode.Msi)
                }.padding(horizontal = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(62.dp).border(2.dp, color, CircleShape).padding(6.dp)
                    .background(color, CircleShape), contentAlignment = Alignment.Center) {
                    AppGlyph(if (msi) Glyph.CAMERA else Glyph.SYNC, tint = BanlanPlum)
                }
                Text(label, Modifier.padding(top = 3.dp), style = MaterialTheme.typography.labelLarge)
            }
            tool(Glyph.SETTINGS, "显示设置", onDisplay)
        }
    }
}

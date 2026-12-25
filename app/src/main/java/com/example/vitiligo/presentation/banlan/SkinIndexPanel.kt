package com.example.vitiligo.presentation.banlan

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.algorithms.*
import java.io.File
import java.util.Locale
import kotlinx.coroutines.*

private val targetColor = Color(0xFFFFCE79)
private val referenceColor = Color(0xFF84E8E0)
private fun number(v: Double) = String.format(Locale.ROOT, "%.1f", v)
private fun signed(v: Double) = if (kotlin.math.abs(v) < .05) "0.0" else String.format(Locale.ROOT, "%+.1f", v)

/** 复核与历史共用一个入口，不把手机照片的坐标转用到光谱画面。 */
@Composable
internal fun SkinIndexPanel(folder: File, cube: SpectralCube) {
    val algorithm = (LocalContext.current.applicationContext as VitiligoApplication).algorithms.skinIndices
    val channels = remember(cube, algorithm) { runCatching { algorithm.select(cube) } }
    var open by rememberSaveable(folder.name) { mutableStateOf(false) }
    val bands = channels.getOrNull()
    var hasAnalysis by rememberSaveable(folder.name) { mutableStateOf(false) }
    LaunchedEffect(folder, cube) {
        hasAnalysis = withContext(Dispatchers.IO) { SkinIndexStore.read(folder, cube, algorithm.version) != null }
    }
    Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large)
        .background(MaterialTheme.colorScheme.primaryContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            LensArtwork(modifier = Modifier.size(44.dp))
            Column(Modifier.weight(1f)) {
                Text("皮肤光谱分析", style = MaterialTheme.typography.titleMedium)
                Text(if (hasAnalysis) "已保存选区 · 可重新调整" else "同图对照 · 试验版",
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (bands == null || minOf(cube.width, cube.height) < 10) {
            Text(channels.exceptionOrNull()?.message ?: "光谱图过小，无法分区取样。")
        } else {
            if (bands.green == null) Text("缺少绿光波段，本次只能查看色素指数差值。")
            else if (!hasAnalysis) Text("在图上点两处皮肤，查看色素和红斑指数的差值。",
                style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(if (hasAnalysis) "查看分析结果" else "开始选区分析")
            }
            if (open) Dialog(onDismissRequest = {},
                properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false, dismissOnBackPress = false)) {
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.safeDrawingPadding()) {
                        IndexEditor(folder, cube, algorithm, bands, onSaved = { hasAnalysis = true }) { open = false }
                    }
                }
            }
        }
    }
}

private data class IndexPreview(val bitmap: Bitmap, val selection: SkinIndexStore.Selection?)

/** 文件加载与计算都在后台执行。更换任一取样点即丢弃旧结果，避免错存。 */
@Composable
private fun IndexEditor(folder: File, cube: SpectralCube, algorithm: SkinIndexAlgorithm,
    bands: SkinChannels, onSaved: () -> Unit, close: () -> Unit) {
    val loaded by produceState<Result<IndexPreview>?>(null, cube) {
        value = withContext(Dispatchers.IO) {
            runCatching { IndexPreview(cube.bitmap(bands.red.index), SkinIndexStore.read(folder, cube, algorithm.version)) }
        }
    }
    val preview = loaded?.getOrNull()
    if (preview == null) {
        androidx.activity.compose.BackHandler(onBack = close)
        BanlanPage("皮肤光谱分析", onBack = close) {
            item { if (loaded == null) BanlanLoading() else Text("无法读取红光图像，请检查原始文件。") }
        }
        return
    }
    val stored = preview.selection
    val maxRadius = (minOf(cube.width, cube.height) / 6).coerceIn(2, 64)
    fun encode(p: SkinPoint?) = if (p == null) -1 else p.y * cube.width + p.x
    fun decode(i: Int) = if (i < 0) null else SkinPoint(i % cube.width, i / cube.width)
    var first by rememberSaveable { mutableIntStateOf(encode(stored?.target)) }
    var second by rememberSaveable { mutableIntStateOf(encode(stored?.reference)) }
    var radius by rememberSaveable { mutableIntStateOf((stored?.radius ?: (maxRadius / 3)).coerceIn(2, maxRadius)) }
    var selectingA by rememberSaveable { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(stored) }
    var error by remember { mutableStateOf("") }
    val a = decode(first)
    val b = decode(second)
    val selection = if (a != null && b != null) SkinIndexStore.Selection(a, b, radius) else null
    val result by key(cube, selection) {
        produceState<Result<SkinDifference>?>(null) {
            if (selection != null) value = withContext(Dispatchers.IO) {
                runCatching { algorithm.analyze(cube, selection.target, selection.reference, selection.radius) }
            }
        }
    }
    val data = result?.getOrNull()
    val scope = rememberCoroutineScope()
    val unchanged = saved != null && saved == selection
    var askLeave by remember { mutableStateOf(false) }
    val leave = {
        if (!saving) {
            if ((a != null || b != null) && !unchanged) askLeave = true else close()
        }
    }
    androidx.activity.compose.BackHandler(onBack = leave)
    if (askLeave) AlertDialog(
        onDismissRequest = { askLeave = false }, title = { Text("离开选区分析？") },
        text = { Text("这次选区调整还没有保存。原始光谱和已保存的分析会保留。") },
        confirmButton = { TextButton(onClick = { askLeave = false }) { Text("继续编辑") } },
        dismissButton = { TextButton(onClick = close) { Text("放弃调整") } })
    BanlanPage("皮肤光谱分析", onBack = leave, fixedTitle = true,
        footer = {
            Column {
                if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
                Button(enabled = !saving && data != null, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    onClick = {
                        if (data == null) return@Button
                        if (unchanged) { close(); return@Button }
                        saving = true
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) { SkinIndexStore.save(folder, cube, data) }
                                saved = selection
                                onSaved()
                                error = ""
                            } catch (e: CancellationException) { throw e }
                            catch (_: Exception) { error = "未能保存，请检查本机存储空间。" }
                            finally { saving = false }
                        }
                    }) {
                    Text(when {
                        saving -> "正在保存…"
                        a == null -> "等待选择关注区"
                        b == null -> "等待选择参照区"
                        result == null -> "正在计算…"
                        data == null -> "请调整取样圈"
                        unchanged -> "已保存 · 完成"
                        saved != null -> "更新本次分析"
                        else -> "保存分析结果"
                    })
                }
            }
        }) {
        item {
            CaptureSteps(when { a == null -> 0; b == null -> 1; else -> 2 }, listOf("关注区", "参照区", "看结果"))
            val hint = when {
                selection != null && result?.isFailure == true -> result?.exceptionOrNull()?.message ?: "请调整取样位置。"
                selection != null -> "选中 A 或 B，再点图片可移动取样圈。"
                selectingA -> "点一下你想观察的位置。"
                else -> "点旁边光照相近的皮肤，避开阴影和反光。"
            }
            Text(hint, Modifier.padding(top = 10.dp).semantics { liveRegion = LiveRegionMode.Polite },
                color = if (result?.isFailure == true) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                listOf(true, false).forEach { isA ->
                    val selected = selectingA == isA
                    val done = if (isA) a != null else b != null
                    val name = if (isA) "关注区" else "参照区"
                    Row(Modifier.weight(1f).heightIn(min = 48.dp).clip(MaterialTheme.shapes.medium)
                        .background(if (selected) BanlanPlum else MaterialTheme.colorScheme.surfaceContainer)
                        .semantics { this.selected = selected; stateDescription = if (done) "已取样" else "待取样" }
                        .clickable(enabled = !saving) { selectingA = isA }.padding(6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(24.dp).background(if (isA) targetColor else referenceColor, CircleShape),
                            contentAlignment = Alignment.Center) {
                            Text(if (isA) "A" else "B", color = BanlanPlum, style = MaterialTheme.typography.labelMedium)
                        }
                        Text(name, style = MaterialTheme.typography.labelMedium,
                            color = if (selected) Color.White else BanlanPlum)
                    }
                }
                TextButton(enabled = !saving && (a != null || b != null),
                    onClick = { first = -1; second = -1; selectingA = true; error = "" }) { Text("重选") }
            }
            Spacer(Modifier.height(8.dp))
            SamplingImage(preview.bitmap, a, b, radius) { point ->
                if (!saving) {
                    error = ""
                    if (selectingA) {
                        first = encode(point)
                        if (second < 0) selectingA = false
                    } else {
                        second = encode(point)
                        if (first < 0) selectingA = true
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("取样半径 $radius px", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                OutlinedButton({ radius-- }, enabled = !saving && radius > 2) { Text("缩小") }
                Spacer(Modifier.width(8.dp))
                OutlinedButton({ radius++ }, enabled = !saving && radius < maxRadius) { Text("放大") }
            }
            if (selection != null && result == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (data != null) {
                DifferenceCard(data)
                HeatmapEntry(cube, MapReference(data.reference.center, data.radiusPx))
                Text("色素与红斑指数使用原始信号。黑白校准只用于光谱曲线和质量检查。", style = MaterialTheme.typography.bodySmall)
                RegionCurves(folder, cube, data)
            }
        }
        item {
            Text("仅供同图观察，不能用于诊断或判断炎症程度。", style = MaterialTheme.typography.bodySmall)
            QuickHelp("选区与计算说明", "选区要完整落在皮肤内，避开毛发、标定贴、反光和阴影。两圈不要重叠。计算使用红光 ${number(bands.red.nm)} nm" +
                (bands.green?.let { " 和绿光 ${number(it.nm)} nm" } ?: "") +
                " 的原始信号。画面为红光预览。反射率校准尚未验证，光照、肤色和角度会影响结果。")
        }
    }
}

/** 取样和绘图使用相同的整幅图边界，圆心对齐原图像素中心。 */
@Composable
private fun SamplingImage(bitmap: Bitmap, a: SkinPoint?, b: SkinPoint?, radius: Int, onPick: (SkinPoint) -> Unit) {
    val pick by rememberUpdatedState(onPick)
    val w = bitmap.width
    val h = bitmap.height
    Box(Modifier.fillMaxWidth().aspectRatio(w.toFloat() / h).clip(MaterialTheme.shapes.medium)
        .pointerInput(w, h) {
            detectTapGestures { p ->
                pick(SkinPoint((p.x * w / size.width).toInt().coerceIn(0, w - 1),
                    (p.y * h / size.height).toInt().coerceIn(0, h - 1)))
            }
        }) {
        Image(bitmap.asImageBitmap(), "红光取样图", Modifier.matchParentSize(), contentScale = ContentScale.FillBounds)
        val paint = remember {
            android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = BanlanPlum.toArgb()
                textAlign = android.graphics.Paint.Align.CENTER
                isFakeBoldText = true
            }
        }
        Canvas(Modifier.matchParentSize()) {
            for ((point, color) in listOf(a to targetColor, b to referenceColor)) {
                if (point == null) continue
                val center = Offset((point.x + .5f) * size.width / w, (point.y + .5f) * size.height / h)
                val r = radius * size.width / w
                drawCircle(Color.Black, r, center, style = Stroke(4.dp.toPx()))
                drawCircle(color, r, center, style = Stroke(2.dp.toPx()))
                drawCircle(color, 2.dp.toPx(), center)
                val badge = 11.dp.toPx()
                val sign = if (color == targetColor) "A" else "B"
                val above = center.y - r - badge - 3.dp.toPx()
                val below = center.y + r + badge + 3.dp.toPx()
                val y = if ((sign == "A" && above >= badge) || below > size.height - badge) above else below
                if (size.minDimension < badge * 2) continue
                val anchor = Offset(center.x.coerceIn(badge, size.width - badge), y.coerceIn(badge, size.height - badge))
                drawCircle(Color.Black, badge + 1.dp.toPx(), anchor)
                drawCircle(color, badge, anchor)
                paint.textSize = 13.dp.toPx()
                drawContext.canvas.nativeCanvas.drawText(sign, anchor.x, anchor.y - (paint.ascent() + paint.descent())/2, paint)
            }
        }
    }
}

@Composable
private fun DifferenceCard(data: SkinDifference) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.primaryContainer) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("关注区 A − 参照区 B  ·  无量纲", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("色素指数 ΔMI")
                    Text(signed(data.deltaMI), style = MaterialTheme.typography.headlineMedium)
                }
                Column(Modifier.weight(1f)) {
                    Text("红斑指数 ΔEI")
                    if (data.deltaEI == null) Text("缺少绿光波段")
                    else Text(signed(data.deltaEI), style = MaterialTheme.typography.headlineMedium)
                }
            }
            Text("正值表示关注区的指数较高，负值表示较低。", style = MaterialTheme.typography.bodySmall)
            Text("有效像素   A ${data.target.valid}/${data.target.total}   B ${data.reference.valid}/${data.reference.total}",
                style = MaterialTheme.typography.labelMedium)
        }
    }
}

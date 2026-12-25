package com.example.vitiligo.presentation.banlan

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.vitiligo.algorithms.WoodLabel
import java.io.File
import kotlinx.coroutines.*

/** 候选区填充与边界分开着色。所有坐标均为 BSQ 原尺寸，不使用取景镜像坐标。 */
private fun overlay(mask: ByteArray,w: Int,h: Int): Bitmap {
    val colors = IntArray(mask.size) { i ->
        when (mask[i]) {
            WoodLabel.CANDIDATE.code -> {
                val edge = i%w == 0 || i%w == w-1 || i < w || i >= mask.size-w ||
                    mask[i-1] != mask[i] || mask[i+1] != mask[i] || mask[i-w] != mask[i] || mask[i+w] != mask[i]
                if (edge) 0xFFFF9B28.toInt() else 0x86FF8821.toInt()
            }
            WoodLabel.SURROUND.code -> 0x473DCBBC
            else -> 0xA8363240.toInt()
        }
    }
    return Bitmap.createBitmap(colors,w,h,Bitmap.Config.ARGB_8888)
}

@Composable
private fun WoodImage(base: Bitmap, mask: ByteArray, visible: Boolean, touch: Modifier = Modifier) {
    val w = base.width
    val h = base.height
    val layer by produceState<Bitmap?>(null,mask) {
        value = withContext(Dispatchers.Default) { overlay(mask,w,h) }
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(Modifier.heightIn(max = 380.dp).aspectRatio(w.toFloat()/h).then(touch)) {
            Image(base.asImageBitmap(),"伍德灯蓝光波段",Modifier.matchParentSize())
            if (visible) layer?.let { Image(it.asImageBitmap(),"候选区与周围区域",Modifier.matchParentSize(),
                filterQuality = FilterQuality.None) }
        }
    }
    Text("橙色  候选脱色区   ·   青色  周围可比区   ·   灰色  不确定",style = MaterialTheme.typography.bodySmall)
    Text("候选 ${mask.count { it == WoodLabel.CANDIDATE.code }} 像素   ·   不确定 ${mask.count { it == WoodLabel.UNKNOWN.code }} 像素",
        style = MaterialTheme.typography.labelLarge)
}

@Composable
internal fun WoodPanel(folder: File, cube: SpectralCube) {
    val loaded by produceState<Result<Pair<WoodRecord,Bitmap>>?>(null,folder) {
        value = withContext(Dispatchers.IO) { runCatching {
            val record = WoodStore.read(folder,cube)
            record to cube.bitmap(record.bands[1].index)
        } }
    }
    Text("伍德灯  ·  候选区分割",style = MaterialTheme.typography.titleMedium)
    val pair = loaded?.getOrNull()
    if (pair == null) {
        if (loaded == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else Text((loaded?.exceptionOrNull() as? IllegalArgumentException)?.message
            ?: "无法读取分割结果，原始光谱仍可查看和导出。")
        return
    }
    var record by remember(pair) { mutableStateOf(pair.first) }
    var original by remember(record) { mutableStateOf(false) }
    var visible by remember { mutableStateOf(true) }
    var edit by remember { mutableStateOf(false) }
    val mask = remember(record,original) {
        record.decode(if (original) record.automatic else record.reviewed ?: record.automatic)
    }
    Text(if (original || record.reviewed == null) "自动结果 · 待人工核对" else "已人工复核")
    WoodImage(pair.second,mask,visible)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton({ visible = !visible }) { Text(if (visible) "只看原图" else "显示分割") }
        if (record.reviewed != null) TextButton({ original = !original; visible = true }) {
            Text(if (original) "看人工复核" else "看最初分割")
        }
    }
    record.notice?.let { Text("自动分析提示 · $it",style = MaterialTheme.typography.bodyMedium) }
    Text("仅提示相对蓝光增强。周围区域不代表已确认正常皮肤，结果不能诊断或排除白癜风。像素数不用于跨次比较。",
        style = MaterialTheme.typography.bodySmall)
    OutlinedButton({ edit = true }, Modifier.fillMaxWidth()) { Text("核对与修正轮廓") }
    if (edit) WoodEditor(folder,record,pair.second) { update ->
        if (update != null) { record = update; original = false; visible = true }
        edit = false
    }
}

/** 按笔画记录撤销快照。拖动时连接相邻落点，快速划动不会只留下离散点。 */
@Composable
private fun WoodEditor(folder: File, record: WoodRecord, base: Bitmap, close: (WoodRecord?) -> Unit) {
    var mask by remember { mutableStateOf(record.decode(record.reviewed ?: record.automatic)) }
    val undo = remember { mutableStateListOf<ByteArray>() }
    var tool by remember { mutableStateOf(WoodLabel.CANDIDATE) }
    var radius by remember { mutableIntStateOf(3) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var discard by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val exit = { if (!saving) { if (undo.isEmpty()) close(null) else discard = true } }
    Dialog(onDismissRequest = exit, properties = DialogProperties(usePlatformDefaultWidth = false,
        dismissOnClickOutside = false)) {
        Surface(Modifier.fillMaxSize()) {
            Box(Modifier.safeDrawingPadding()) {
                BanlanPage("核对候选区",onBack = exit,fixedTitle = true,footer = {
                    Column {
                        if (error.isNotEmpty()) Text(error,color = MaterialTheme.colorScheme.error)
                        Button(enabled = !saving,modifier = Modifier.fillMaxWidth(),onClick = {
                            saving = true
                            val snapshot = mask
                            scope.launch {
                                try {
                                    val result = withContext(Dispatchers.IO) { WoodStore.confirm(folder,record,snapshot) }
                                    close(result)
                                } catch (e: CancellationException) { throw e }
                                catch (_: Exception) { error = "未保存，请检查本机空间后重试。" }
                                finally { saving = false }
                            }
                        }) { Text(if (saving) "保存中…" else "保存复核结果") }
                    }
                }) {
                    item {
                        Text("点按或拖动修正。反光、背景、毛发等可标为不确定。",style = MaterialTheme.typography.bodyMedium)
                        Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.SpaceBetween) {
                            for ((label,kind) in listOf("补画" to WoodLabel.CANDIDATE, "周围" to WoodLabel.SURROUND,
                                "不确定" to WoodLabel.UNKNOWN)) {
                                FilterChip(tool == kind,{ tool = kind },{ Text(label) },enabled = !saving)
                            }
                        }
                        val touch = Modifier.pointerInput(tool,radius,saving) {
                            if (saving) return@pointerInput
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                down.consume()
                                if (undo.size >= 10) undo.removeAt(0)
                                undo.add(mask)
                                fun at(x: Float,y: Float) = com.example.vitiligo.algorithms.SkinPoint(
                                    (x / size.width * base.width).toInt().coerceIn(0,base.width-1),
                                    (y / size.height * base.height).toInt().coerceIn(0,base.height-1))
                                var last = at(down.position.x,down.position.y)
                                mask = WoodBrush.stroke(mask,base.width,last,last,radius,tool)
                                while (true) {
                                    val change = awaitPointerEvent().changes.find { it.id == down.id } ?: break
                                    change.consume()
                                    if (!change.pressed) break
                                    val next = at(change.position.x,change.position.y)
                                    if (next != last) mask = WoodBrush.stroke(mask,base.width,last,next,radius,tool)
                                    last = next
                                }
                            }
                        }
                        WoodImage(base,mask,true,touch)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("笔刷 $radius px")
                            Slider(radius.toFloat(),{ radius = it.toInt() },Modifier.weight(1f),valueRange = 1f..12f,steps = 10)
                        }
                        Row {
                            TextButton({ mask = undo.removeAt(undo.lastIndex) },enabled = !saving && undo.isNotEmpty()) { Text("撤销") }
                            TextButton({
                                if (undo.size >= 10) undo.removeAt(0)
                                undo.add(mask)
                                mask = record.decode(record.automatic)
                            },enabled = !saving) { Text("恢复自动分割") }
                        }
                        Text("保存将更新本次复核，原始光谱与自动分割会保留。",style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        if (discard) AlertDialog(onDismissRequest = { discard = false },title = { Text("放弃未保存的修正？") },
            confirmButton = { TextButton({ close(null) }) { Text("放弃") } },
            dismissButton = { TextButton({ discard = false }) { Text("继续编辑") } })
    }
}

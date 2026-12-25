package com.example.vitiligo.presentation.banlan

import android.graphics.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.vitiligo.algorithms.MapColors
import com.example.vitiligo.algorithms.SkinMetric
import kotlinx.coroutines.*
import kotlin.math.roundToInt

/** 输出完整色阶及参照，避免单独发送无图例的伪彩色图。导出不含底图和个人标识。 */
internal fun RenderedMap.poster(): Bitmap {
    val factor = minOf(1000f / map.width, 1200f / map.height)
    val w = (map.width * factor).roundToInt().coerceAtLeast(1)
    val h = (map.height * factor).roundToInt().coerceAtLeast(1)
    val output = Bitmap.createBitmap(1080, h + 365, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(output)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(60,37,45) }
    canvas.drawColor(Color.rgb(253,249,245))
    val label = when (map.metric) {
        SkinMetric.HEMOGLOBIN -> "血红蛋白相关 · 红斑指数差"
        SkinMetric.PIGMENT -> "色素指数差"
        SkinMetric.WATER -> "水分吸收指数差"
    }
    paint.textSize = 40f
    canvas.drawText("斑斓   /   $label",40f,62f,paint)
    paint.textSize = 28f
    canvas.drawText("原始波段  ${map.channelText}     参照  ${map.baseText}",40f,114f,paint)
    val x = (1080 - w) / 2
    canvas.drawBitmap(colors, null, Rect(x,146,x+w,146+h),null)
    val y = 170f + h
    paint.shader = LinearGradient(40f,y,1040f,y,MapColors.stops.toIntArray(),null,Shader.TileMode.CLAMP)
    canvas.drawRect(40f,y,1040f,y+24,paint)
    paint.shader = null
    canvas.drawText("较低  ${map.number(-map.limit)}",40f,y+64,paint)
    paint.textAlign = Paint.Align.CENTER
    canvas.drawText("0",540f,y+64,paint)
    paint.textAlign = Paint.Align.RIGHT
    canvas.drawText("${map.number(map.limit)}  较高",1040f,y+64,paint)
    paint.textAlign = Paint.Align.LEFT
    canvas.drawText("深灰为无效信号   ·   无量纲   ·   本图自动色阶，范围外沿用端点颜色",40f,y+119,paint)
    canvas.drawText("仅供同图观察，包含背景。不能推算实际浓度、含水率或用于诊断。",40f,y+163,paint)
    return output
}

@Composable
internal fun ExportHeatmap(frame: RenderedMap) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember(frame) { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        if (uri != null) scope.launch {
            busy = true
            try {
                withContext(Dispatchers.IO) {
                    val output = frame.poster()
                    try {
                        requireNotNull(context.contentResolver.openOutputStream(uri)).use {
                            check(output.compress(Bitmap.CompressFormat.PNG, 100, it))
                        }
                    } finally { output.recycle() }
                }
                status = "已导出带图例的热力图"
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { status = "导出失败，请检查存储空间和保存位置。" }
            finally { busy = false }
        }
    }
    OutlinedButton(onClick = { save.launch("斑斓-${frame.map.metric.label}-热力图.png") },
        enabled = !busy, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Text(if (busy) "正在导出…" else "导出纯热力图与图例  ·  PNG")
    }
    if (status.isNotEmpty()) Text(status)
}

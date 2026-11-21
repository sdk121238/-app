package com.example.vitiligo.presentation

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.algorithms.RegistrationResult
import com.example.vitiligo.domain.model.CaptureRecord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt

/** 只有点击按钮才读取照片；记录更换或离开组合时自动取消，避免旧结果覆盖新记录。 */
@Composable
fun HistoricalAlignmentPanel(newer: CaptureRecord, older: CaptureRecord, consumer: Boolean = false) {
    key(newer.id, newer.imagePath, newer.version, older.id, older.imagePath, older.version) {
        AlignmentContent(newer, older, consumer)
    }
}

/** 按用户请求读取并配准两张照片，展示匹配结果与可调透明度叠图。 */
@Composable
private fun AlignmentContent(newer: CaptureRecord, older: CaptureRecord, consumer: Boolean) {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    val previewHeight = LocalConfiguration.current.screenHeightDp.dp * 0.5f
    val photoAspect by produceState(4f / 3f, newer.imagePath, older.imagePath) {
        value = withContext(Dispatchers.IO) {
            alignmentPhotoAspect(newer.imagePath) ?: alignmentPhotoAspect(older.imagePath) ?: 4f / 3f
        }
    }
    var request by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var reference by remember { mutableStateOf<Bitmap?>(null) }
    var result by remember { mutableStateOf<RegistrationResult?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var alpha by remember { mutableFloatStateOf(0.5f) }
    var split by remember { mutableFloatStateOf(0.5f) }

    LaunchedEffect(request) {
        if (request == 0) return@LaunchedEffect
        var loadedReference: Bitmap? = null
        var loadedMoving: Bitmap? = null
        var computed: RegistrationResult? = null
        var published = false
        try {
            withContext(Dispatchers.IO) {
                // 在外层持有资源，即使 IO 返回调度被取消也能在 finally 回收。
                loadedReference = loadAlignmentBitmap(newer.imagePath)
                coroutineContext.ensureActive()
                loadedMoving = loadAlignmentBitmap(older.imagePath)
                coroutineContext.ensureActive()
            }
            computed = app.algorithms.registration.align(checkNotNull(loadedReference), checkNotNull(loadedMoving))
            coroutineContext.ensureActive()
            result = computed
            if (computed.success) {
                reference = loadedReference
                // 已发布图像由 Compose 持有，交给 GC 回收，避免渲染线程仍使用时 recycle。
                published = true
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = failure.localizedMessage ?: "照片读取或配准失败。"
        } finally {
            loadedMoving?.recycle()
            if (!published) {
                loadedReference?.recycle()
                computed?.aligned?.recycle()
            }
            busy = false
        }
    }

    OutlinedCard(Modifier.fillMaxWidth(), colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!consumer) {
            Text("原图滑块对比", style = MaterialTheme.typography.titleLarge)
            Text("左侧较早 · 右侧较晚 · 原图未配准", style = MaterialTheme.typography.bodySmall)
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(Modifier.heightIn(max = previewHeight).aspectRatio(photoAspect).drawWithContent {
                    drawContent()
                    val x = size.width * split
                    if (split > 0f && split < 1f) {
                        drawLine(Color.Black, Offset(x, 0f), Offset(x, size.height), 3.dp.toPx())
                        drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                    }
                }) {
                    CapturePhoto(newer.imagePath, Modifier.matchParentSize(), "较晚原图", maxDimension = 1000)
                    CapturePhoto(older.imagePath, Modifier.matchParentSize().drawWithContent {
                        clipRect(right = size.width * split) { this@drawWithContent.drawContent() }
                    }, "较早原图", maxDimension = 1000)
                }
            }
            Slider(split, { split = it }, modifier = Modifier.semantics { contentDescription = "原图对比滑块" })
            }
            Text(if (consumer) "对准两张照片" else "所选两次 · 平面配准", style = MaterialTheme.typography.titleMedium)
            Text(if (consumer) "试着将较早照片对准最近一张，再叠起来看看。" else "以较晚照片为参考，通过图像特征匹配生成叠加。", style = MaterialTheme.typography.bodySmall)
            Button(enabled = app.openCvReady && !busy, onClick = {
                // 点击即禁用按钮，避免同一帧重复提交。
                busy = true
                reference = null
                result = null
                error = null
                alpha = 0.5f
                request++
            }) { Text(if (consumer) { if (busy) "正在对准…" else "对准照片" } else if (busy) "正在读取并配准…" else "运行历史配准") }
            if (!app.openCvReady) Text(if (consumer) "暂时无法对准，可以继续拖动滑块查看照片。" else "当前无法运行配准，可使用原图滑块对比。" , style = MaterialTheme.typography.bodySmall)
            error?.let { Text(if (consumer) "照片暂时读不到，可以稍后再试。" else it, color = MaterialTheme.colorScheme.error) }
            result?.let { registration ->
                Text(if (consumer) { if (registration.success) "两张照片已对准，可调整叠加透明度。" else "这两张暂时对不齐，可以继续查看原图。" } else registration.message, color = if (registration.success) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
                if (!consumer) Text("比率检验匹配 ${registration.matches} 对 · RANSAC 内点 ${registration.inliers} 对", style = MaterialTheme.typography.bodySmall)
                val base = reference
                val overlay = registration.aligned
                if (base != null && overlay != null) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Box(Modifier.heightIn(max = previewHeight).aspectRatio(base.width.toFloat() / base.height)) {
                            Image(base.asImageBitmap(), "较晚照片参考图", Modifier.matchParentSize(), contentScale = ContentScale.FillBounds)
                            Image(overlay.asImageBitmap(), if (consumer) "对准后的较早照片" else "配准后的较早照片", Modifier.matchParentSize(), contentScale = ContentScale.FillBounds, alpha = alpha)
                        }
                    }
                    Text("较早照片叠加不透明度 ${(alpha * 100).roundToInt()}%", style = MaterialTheme.typography.bodySmall)
                    Slider(value = alpha, onValueChange = { alpha = it }, valueRange = 0f..1f)
                }
            }
            Text(if (consumer) "叠图帮助回看外观。姿势、曲面和光线会影响对齐效果，空白表示照片未覆盖的范围。" else "配准叠图仅供观察构图。皮肤曲面、姿态和光照可能造成偏差。透明区域表示较早照片未覆盖。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** 原图对比与配准均以较晚照片的尺寸为参考。 */
private fun alignmentPhotoAspect(path: String): Float? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth > 0 && bounds.outHeight > 0) bounds.outWidth.toFloat() / bounds.outHeight else null
}.getOrNull()

/** 先读尺寸再按二次幂采样，最后精确缩至最长边 1000，禁止全尺寸照片进入配准。 */
private fun loadAlignmentBitmap(path: String): Bitmap {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    require(bounds.outWidth > 0 && bounds.outHeight > 0) { "照片无法读取，请确认本地原图仍存在。" }
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight).toLong() > 1000L * sample) sample *= 2
    val decoded = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }) ?: error("照片解码失败，请重新采集。")
    try {
        val scale = minOf(1.0, 1000.0 / maxOf(decoded.width, decoded.height))
        val bounded = Bitmap.createScaledBitmap(decoded, (decoded.width * scale).roundToInt().coerceAtLeast(1),
            (decoded.height * scale).roundToInt().coerceAtLeast(1), true)
        if (bounded !== decoded) decoded.recycle()
        return bounded
    } catch (failure: Throwable) {
        decoded.recycle()
        throw failure
    }
}

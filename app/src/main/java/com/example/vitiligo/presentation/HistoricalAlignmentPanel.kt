package com.example.vitiligo.presentation

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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
fun HistoricalAlignmentPanel(newer: CaptureRecord, older: CaptureRecord) {
    key(newer.id, newer.imagePath, newer.version, older.id, older.imagePath, older.version) {
        AlignmentContent(newer, older)
    }
}

/** 按用户请求读取并配准两张照片，展示匹配结果与可调透明度叠图。 */
@Composable
private fun AlignmentContent(newer: CaptureRecord, older: CaptureRecord) {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    var request by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var reference by remember { mutableStateOf<Bitmap?>(null) }
    var result by remember { mutableStateOf<RegistrationResult?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var alpha by remember { mutableFloatStateOf(0.5f) }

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
            Text("最近两次 · 平面配准", style = MaterialTheme.typography.titleLarge)
            Text("以最近照片为参考，将较早照片进行特征匹配并叠加。", style = MaterialTheme.typography.bodySmall)
            Button(enabled = !busy, onClick = {
                // 点击即禁用按钮，避免同一帧重复提交。
                busy = true
                reference = null
                result = null
                error = null
                alpha = 0.5f
                request++
            }) { Text(if (busy) "正在读取并配准…" else "运行历史配准") }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            result?.let { registration ->
                Text(registration.message, color = if (registration.success) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
                Text("比率检验匹配 ${registration.matches} 对 · RANSAC 内点 ${registration.inliers} 对", style = MaterialTheme.typography.bodySmall)
                val base = reference
                val overlay = registration.aligned
                if (base != null && overlay != null) {
                    Box(Modifier.fillMaxWidth().aspectRatio(base.width.toFloat() / base.height)) {
                        Image(base.asImageBitmap(), "最近照片参考图", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                        Image(overlay.asImageBitmap(), "配准后的较早照片", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds, alpha = alpha)
                    }
                    Text("较早照片叠加不透明度 ${(alpha * 100).roundToInt()}%", style = MaterialTheme.typography.bodySmall)
                    Slider(value = alpha, onValueChange = { alpha = it }, valueRange = 0f..1f)
                }
            }
            Text("仅为平面视觉对齐。皮肤曲面、姿态、光照和病灶变化可能造成偏差；通过检查也不代表像素级真实对应或临床真值，不能据此判断疗效或测量变化。透明区域表示较早照片未覆盖。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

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

package com.example.vitiligo.presentation.banlan

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.example.vitiligo.camera.loadReferencePreview
import com.example.vitiligo.domain.model.CaptureRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.floor
import kotlin.math.ceil

/** 缩略图沿用照片与标注的同一 EXIF 变换，按原框选范围加少量边缘裁切。 */
@Composable
internal fun BanlanRecordThumbnail(record: CaptureRecord, modifier: Modifier, shape: Shape = MaterialTheme.shapes.medium) {
    var attempt by remember(record.id, record.imagePath) { mutableIntStateOf(0) }
    val result by produceState<Pair<Boolean, Bitmap?>>(false to null, record.id, record.imagePath, record.annotation, attempt) {
        value = false to null
        val decoded = withContext(Dispatchers.IO) {
            val preview = loadReferencePreview(record.imagePath, record.annotation) ?: return@withContext null
            val bitmap = preview.bitmap
            val points = preview.outline
            if (points.isEmpty()) return@withContext bitmap
            val minX = points.minOf { it.x }; val minY = points.minOf { it.y }
            val maxX = points.maxOf { it.x }; val maxY = points.maxOf { it.y }
            val pad = maxOf(maxX - minX, maxY - minY) * 0.12f
            val left = floor((minX - pad).toDouble()).toInt().coerceIn(0, bitmap.width - 1)
            val top = floor((minY - pad).toDouble()).toInt().coerceIn(0, bitmap.height - 1)
            val right = ceil((maxX + pad).toDouble()).toInt().coerceIn(left + 1, bitmap.width)
            val bottom = ceil((maxY + pad).toDouble()).toInt().coerceIn(top + 1, bitmap.height)
            Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top).also { if (it !== bitmap) bitmap.recycle() }
        }
        value = true to decoded
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (result.first && result.second == null) attempt++
    }
    Surface(modifier, shape = shape, color = MaterialTheme.colorScheme.surfaceVariant) {
        Box(contentAlignment = Alignment.Center) {
            val photo = result.second
            if (photo != null) Image(photo.asImageBitmap(), "框选范围", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Text(if (result.first) "照片暂不可用" else "正在加载照片")
        }
    }
}

package com.example.vitiligo.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.vitiligo.domain.model.ImagePoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class CapturePhoto(val finished: Boolean = false, val bitmap: Bitmap? = null)

@Composable
internal fun rememberCapturePhoto(path: String): CapturePhoto {
    val photo by produceState(CapturePhoto(), path) {
        value = CapturePhoto()
        val bitmap = withContext(Dispatchers.IO) {
            try {
                BitmapFactory.decodeFile(path)
            } catch (_: RuntimeException) {
                null
            } catch (_: OutOfMemoryError) {
                null
            }
        }
        value = CapturePhoto(true, bitmap)
    }
    return photo
}

/** The image, annotations and touch mapping all use the same fit/zoom transform. */
@Composable
internal fun CapturePhotoCanvas(
    bitmap: Bitmap,
    modifier: Modifier = Modifier,
    points: List<ImagePoint> = emptyList(),
    closed: Boolean = false,
    confirmed: Boolean = false,
    showVertices: Boolean = false,
    selected: Int? = null,
    reference: ImagePoint? = null,
    seed: ImagePoint? = null,
    onImageTap: ((ImagePoint, Float) -> Unit)? = null,
) {
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    var zoom by remember(bitmap) { mutableFloatStateOf(1f) }
    var pan by remember(bitmap) { mutableStateOf(Offset.Zero) }
    val tap by rememberUpdatedState(onImageTap)
    val description = if (closed && confirmed) "采集原图与已确认轮廓" else "采集原图"
    Box(modifier.clip(RoundedCornerShape(12.dp)).background(Color(0xFF191B1D))) {
        Canvas(Modifier.fillMaxSize().semantics { contentDescription = description }.pointerInput(bitmap) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                var moved = false
                var multiple = false
                var cancelled = down.isConsumed
                do {
                    val event = awaitPointerEvent()
                    val tracked = event.changes.firstOrNull { it.id == down.id }
                    if (event.changes.any { it.isConsumed }) cancelled = true
                    if (event.changes.count { it.pressed || it.previousPressed } > 1) multiple = true
                    if (tracked != null && (tracked.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
                    if (!cancelled && (multiple || moved && zoom > 1f)) {
                        val anchor = event.calculateCentroid(useCurrent = false)
                        if (anchor.isSpecified) {
                            val old = PhotoViewport.fit(size, image.width, image.height, zoom, pan)
                            val nextZoom = (zoom * event.calculateZoom()).coerceIn(1f, 6f)
                            val newFit = PhotoViewport.fit(size, image.width, image.height, nextZoom, Offset.Zero)
                            val nextPan = anchor + event.calculatePan() -
                                (anchor - old.origin) * (nextZoom / zoom) - newFit.origin
                            pan = PhotoViewport.fit(size, image.width, image.height, nextZoom, nextPan).pan
                            zoom = nextZoom
                        }
                        event.changes.forEach { if (it.position != it.previousPosition) it.consume() }
                    }
                    val action = tap
                    if (action != null && !cancelled && !moved && !multiple && tracked != null && !tracked.pressed) {
                        val viewport = PhotoViewport.fit(size, image.width, image.height, zoom, pan)
                        viewport.toImage(tracked.position, image.width, image.height)?.let { point ->
                            action(point, 24.dp.toPx() / viewport.scale)
                            tracked.consume()
                        }
                    }
                } while (event.changes.any { it.pressed })
            }
        }) {
            val viewport = PhotoViewport.fit(IntSize(size.width.toInt(), size.height.toInt()), image.width, image.height, zoom, pan)
            withTransform({
                translate(viewport.origin.x, viewport.origin.y)
                scale(viewport.scale, viewport.scale, pivot = Offset.Zero)
            }) { drawImage(image) }
            val contourColor = if (confirmed) Color(0xFF78F0AB) else Color(0xFFFFDF69)
            if (points.size >= 2) {
                val outline = Path().apply {
                    val start = viewport.toCanvas(points.first())
                    moveTo(start.x, start.y)
                    points.drop(1).forEach { point -> viewport.toCanvas(point).let { lineTo(it.x, it.y) } }
                    if (closed) close()
                }
                drawPath(outline, Color.Black.copy(alpha = .65f), style = Stroke(4.dp.toPx()))
                drawPath(outline, contourColor, style = Stroke(2.dp.toPx()))
            }
            if (showVertices) points.forEachIndexed { index, point ->
                val center = viewport.toCanvas(point)
                if (index == selected) drawCircle(Color.Cyan, 8.dp.toPx(), center, style = Stroke(2.dp.toPx()))
                drawCircle(contourColor, 3.dp.toPx(), center)
            }
            reference?.let { drawCircle(Color(0xFF78F0AB), 5.dp.toPx(), viewport.toCanvas(it)) }
            seed?.let { drawCircle(Color.Magenta, 5.dp.toPx(), viewport.toCanvas(it)) }
        }
        if (zoom > 1f) {
            FilledTonalButton(onClick = { zoom = 1f; pan = Offset.Zero },
                modifier = Modifier.align(Alignment.TopEnd).padding(4.dp)) { Text("重置缩放") }
        }
    }
}

internal data class PhotoViewport(val origin: Offset, val scale: Float, val pan: Offset) {
    fun toCanvas(point: ImagePoint): Offset = origin + Offset(point.x, point.y) * scale

    fun toImage(position: Offset, width: Int, height: Int): ImagePoint? {
        val point = (position - origin) / scale
        return if (point.x in 0f..width.toFloat() && point.y in 0f..height.toFloat()) ImagePoint(point.x, point.y) else null
    }

    companion object {
        fun fit(canvas: IntSize, width: Int, height: Int, zoom: Float, pan: Offset): PhotoViewport {
            val scale = minOf(canvas.width.toFloat() / width, canvas.height.toFloat() / height) * zoom
            val inset = Offset((canvas.width - width * scale) / 2f, (canvas.height - height * scale) / 2f)
            val limitX = (-inset.x).coerceAtLeast(0f)
            val limitY = (-inset.y).coerceAtLeast(0f)
            val constrained = Offset(pan.x.coerceIn(-limitX, limitX), pan.y.coerceIn(-limitY, limitY))
            return PhotoViewport(inset + constrained, scale, constrained)
        }
    }
}

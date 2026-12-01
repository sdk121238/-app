package com.example.vitiligo.presentation.banlan

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.vitiligo.camera.loadReferencePreview
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 非破坏性查看：方向与相机参考图一致，限长边解码，缩放不影响原图和框选数据。 */
@Composable
internal fun BanlanPhotoPreview(path: String, description: String, modifier: Modifier = Modifier) {
    val photo by produceState<Pair<Boolean, ImageBitmap?>>(false to null, path) {
        value = false to null
        val image = withContext(Dispatchers.IO) { loadReferencePreview(path, null)?.bitmap?.asImageBitmap() }
        value = true to image
    }
    var expanded by rememberSaveable(path) { mutableStateOf(false) }
    val (finished, image) = photo
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val aspect = image?.let { it.width.toFloat() / it.height } ?: 1f
            Box(Modifier.width(minOf(maxWidth, 480.dp * aspect)).aspectRatio(aspect)
                .clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceVariant)
                .clickable(enabled = image != null) { expanded = true }
                .semantics { contentDescription = "$description，点按放大" }, contentAlignment = Alignment.Center) {
                when {
                    image != null -> Image(image, null, Modifier.matchParentSize(), contentScale = ContentScale.Fit)
                    finished -> Text("照片暂不可用")
                    else -> BanlanLoading()
                }
                if (image != null) Surface(Modifier.align(Alignment.BottomEnd).padding(8.dp),
                    color = Color.Black.copy(alpha = 0.65f), contentColor = Color.White, shape = MaterialTheme.shapes.small) {
                    Text("放大查看", Modifier.padding(horizontal = 10.dp, vertical = 6.dp), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
    if (expanded && image != null) BanlanPhotoDialog(image, description) { expanded = false }
}

/** 两指缩放、放大后单指拖动、双击缩放；工具栏始终位于图像变换层外。 */
@Composable
internal fun BanlanPhotoDialog(image: ImageBitmap, description: String, onDismiss: () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    fun reset() { scale = 1f; offset = Offset.Zero }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = Color(0xFF15131B), contentColor = Color.White) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("查看照片", Modifier.weight(1f).padding(start = 12.dp), style = MaterialTheme.typography.titleMedium)
                    Text("${(scale * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
                    TextButton(onClick = ::reset, colors = ButtonDefaults.textButtonColors(contentColor = Color.White)) { Text("复位") }
                    TextButton(onClick = onDismiss, colors = ButtonDefaults.textButtonColors(contentColor = Color.White)) { Text("关闭照片") }
                }
                Text("双指缩放 · 放大后拖动 · 双击放大或复位", Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodySmall)
                Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()
                    .pointerInput(image) { detectTransformGestures { _, pan, zoom, _ ->
                        val next = (scale * zoom).coerceIn(1f, 5f)
                        val limitX = size.width * (next - 1f) / 2f
                        val limitY = size.height * (next - 1f) / 2f
                        offset = if (next == 1f) Offset.Zero else Offset(
                            (offset.x + pan.x).coerceIn(-limitX, limitX),
                            (offset.y + pan.y).coerceIn(-limitY, limitY))
                        scale = next
                    } }
                    .pointerInput(image) { detectTapGestures(onDoubleTap = { if (scale > 1f) reset() else scale = 2f }) },
                    contentAlignment = Alignment.Center) {
                    Image(image, description, Modifier.fillMaxSize().graphicsLayer {
                        scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y
                    }, contentScale = ContentScale.Fit)
                }
            }
        }
    }
}

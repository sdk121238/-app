package com.example.vitiligo.presentation.banlan

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.domain.model.CaptureRecord
import com.example.vitiligo.domain.model.Lesion
import java.io.File
import kotlinx.coroutines.*

/** 切换时卸载另一台相机的预览。草稿编辑和替换旧照片时不开放切换。 */
@Composable
internal fun CameraSourceTabs(spectral: Boolean, enabled: Boolean, switch: () -> Unit) {
    Row(Modifier.widthIn(max = 250.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainer)
        .padding(3.dp), verticalAlignment = Alignment.CenterVertically) {
        listOf("手机相机", "光谱相机").forEachIndexed { i, name ->
            val active = (i == 1) == spectral
            Box(Modifier.weight(1f).heightIn(min = 48.dp).clip(CircleShape)
                .background(if (active) BanlanGold else Color.Transparent)
                .semantics { selected = active }
                .clickable(enabled = enabled && !active, role = Role.Tab, onClick = switch),
                contentAlignment = Alignment.Center) {
                Text(name, style = MaterialTheme.typography.labelLarge, color = if (active) BanlanPlum else MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

/** 复核与历史详情使用完全相同的 ENVI 文件和单波段渲染。 */
@Composable
private fun SpectrumImage(folder: File, initial: Int?, onReady: (Int?) -> Unit = {}) {
    val result by produceState<Result<SpectralCube>?>(null, folder) {
        value = withContext(Dispatchers.IO) { runCatching { SpectralCube.open(folder) } }
    }
    val cube = result?.getOrNull()
    if (cube == null) {
        if (result == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else {
            val cause = result?.exceptionOrNull()
            LaunchedEffect(folder, cause) { android.util.Log.e("BanlanMateSpec", "读取光谱失败", cause) }
            val reason = (cause as? IllegalArgumentException)?.message ?: "文件读取异常（${cause?.javaClass?.simpleName}）。"
            Text("$reason 可从光谱设备管理导出原始文件。", color = MaterialTheme.colorScheme.error)
        }
        return
    }
    val blue = if (cube.woodLamp) cube.wavelengthsNm.indices.minByOrNull {
        kotlin.math.abs((cube.wavelengthsNm[it] ?: 0.0) - 480.0)
    } else null
    var index by rememberSaveable(folder.name) { mutableIntStateOf(initial?.takeIf { it in 0 until cube.bands } ?: blue ?: cube.bands / 2) }
    val label = cube.label(index)
    val frame by key(folder, index) {
        produceState<Result<android.graphics.Bitmap>?>(null) {
            onReady(null)
            value = withContext(Dispatchers.IO) { runCatching { cube.bitmap(index) } }
            if (value?.isSuccess == true) onReady(index)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("光谱预览", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Text("${index + 1} / ${cube.bands}  ·  $label", style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Box(Modifier.fillMaxWidth().heightIn(max = 330.dp).aspectRatio(cube.width.toFloat() / cube.height)
            .clip(MaterialTheme.shapes.large).background(Color.Black), contentAlignment = Alignment.Center) {
            val image = frame?.getOrNull()
            when {
                image != null -> Image(image.asImageBitmap(), label, Modifier.fillMaxSize())
                frame == null -> CircularProgressIndicator()
                else -> Text("该波段不可用，请切换波段", color = Color.White)
            }
        }
        val scroll = androidx.compose.foundation.lazy.rememberLazyListState(initialFirstVisibleItemIndex = (index - 1).coerceAtLeast(0))
        LazyRow(state = scroll, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(cube.bands) { i ->
                FilterChip(index == i, { if (i != index) { onReady(null); index = i } }, { Text(cube.label(i)) })
            }
        }
        Text("左右滑动选择波段。保存时会保留全部波段。",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (cube.woodLamp) WoodPanel(folder,cube) else HeatmapEntry(cube)
        SpectrumReportPanel(folder, cube)
        if (!cube.woodLamp) SkinIndexPanel(folder, cube)
        if (!cube.woodLamp) QuickHelp("为什么每个波段的亮度不同？",
            "各波段单独调整灰度以便看清细节，亮暗不能直接比较。选区分析使用原始信号，与这里选哪个波段无关。光谱图不参与面积测量。\n\n原始尺寸  ${cube.width} × ${cube.height}  ·  ENVI")
    }
}

/** 归档前展示真实波段、拍摄时间和目标部位，旧数据也要经过同一确认。 */
@Composable
internal fun SpectrumReview(folder: File, spots: List<Lesion>, initialSpot: String?, phone: CaptureRecord?,
    onClose: () -> Unit, onLinked: (String, String) -> Unit) {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    val scope = rememberCoroutineScope()
    var selected by rememberSaveable(folder.name) { mutableStateOf(initialSpot) }
    var index by remember(folder) { mutableStateOf<Int?>(null) }
    val spot = spots.find { it.id == selected }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    BackHandler { if (!busy) onClose() }
    BanlanPage(if (phone == null) "确认光谱记录" else "确认联合拍摄", fixedTitle = true,
        subtitle = spot?.let { "${it.note} · ${it.bodySite}" } ?: "选择要关联的小斑点", onBack = { if (!busy) onClose() },
        footer = {
            Column {
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
                else if (spot != null && index != null) Text(
                    if (phone == null) "可先保存，再到足迹里分析。" else "请确认两张图拍的是同一处皮肤。",
                    Modifier.padding(bottom = 6.dp), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(enabled = !busy && spot != null && index != null,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                    onClick = {
                        val target = spot ?: return@Button
                        val band = index ?: return@Button
                        busy = true
                        scope.launch {
                            try {
                                val id = app.banlanWorkspace.linkSpectrum(folder, target.id, phone?.id, band)
                                onLinked(target.id, id)
                            } catch (e: CancellationException) { throw e }
                            catch (e: Exception) { error = e.message ?: "关联未完成，原始数据仍在采集记录中" }
                            finally { busy = false }
                        }
                    }) { Text(if (busy) "正在保存…" else if (spot == null) "请选择小斑点"
                        else if (index == null) "等待可用的光谱画面"
                        else if (phone == null) "保存至足迹" else "确认并合并记录") }
            }
        }) {
        item {
            Text(captureTime(folder), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (initialSpot == null) {
                if (spots.isEmpty()) Text("请先在首页新建小斑点，再回来关联。")
                Column {
                    spots.forEach { choice ->
                        FilterChip(selected == choice.id, { selected = choice.id },
                            { Text("${choice.note} · ${choice.bodySite}") }, enabled = !busy)
                    }
                }
            }
        }
        if (phone != null) item {
            Text("手机外观照片 · ${banlanDate(phone.capturedAt)}")
            BanlanPhotoPreview(phone.imagePath, "本次手机照片")
            Text("请核对两张图的部位。仅合并记录，不共用框选范围。")
        }
        item { SpectrumImage(folder, null) { index = it } }
        item { QuickHelp("暂时不保存到足迹，可以找回来吗？",
            "可以。原始光谱已保留在本机。打开「我的 → 光谱设备管理 → 采集记录」，按时间找到它，再点「关联」。") }
    }
}

/** 从足迹直接浏览和导出这一份光谱，无需重新连接相机。 */
@Composable
internal fun SavedSpectrum(record: CaptureRecord) {
    val name = record.spectralName ?: return
    val folder = LocalContext.current.spectralRoot.spectralFolder(name)
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val export = rememberSpectrumExport({ busy = it }, { message = it })
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!record.spectralOnly) Text("补拍光谱 · ${captureTime(folder)}", style = MaterialTheme.typography.titleSmall)
        SpectrumImage(folder, record.banlanDetails()?.get("previewBand")?.asInt)
        OutlinedButton(onClick = { export(name) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("导出本次光谱 ZIP") }
        Text("包含未裁剪的原始光谱、设备信息和已保存的选区分析，请妥善保管。", style = MaterialTheme.typography.bodySmall)
        if (message.isNotBlank()) Text(message)
    }
}

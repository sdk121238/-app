package com.example.vitiligo.presentation.banlan

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.vitiligo.camera.loadReferencePreview
import com.example.vitiligo.camera.BanlanCaptureSettings
import com.example.vitiligo.data.local.CaptureDraftEntity
import com.example.vitiligo.presentation.components.AppGlyph
import com.example.vitiligo.presentation.components.Glyph
import androidx.compose.material3.HorizontalDivider
import com.example.vitiligo.domain.model.CaptureRecord
import com.example.vitiligo.domain.model.Lesion
import com.example.vitiligo.presentation.TrendChart
import com.example.vitiligo.presentation.compatibleMeasurementRecords
import com.example.vitiligo.presentation.HistoricalAlignmentPanel
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun BanlanSpotDetail(
    spot: Lesion?,
    records: List<CaptureRecord>?,
    note: String,
    reminderSummary: String?,
    onBack: () -> Unit,
    onCapture: () -> Unit,
    onFootprints: () -> Unit,
    onCompare: () -> Unit,
    onNote: () -> Unit,
    onReminder: () -> Unit,
    onRename: () -> Unit,
    onTrend: () -> Unit,
    onExport: (Int?) -> Unit,
    exportEnabled: Boolean,
    otherSite: String?,
    drafts: List<CaptureDraftEntity>,
    onResumeDraft: (String) -> Unit,
    onDelete: suspend () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var confirmDelete by rememberSaveable(spot?.id) { mutableStateOf(false) }
    var chooseReportRange by rememberSaveable(spot?.id) { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var deleteFailed by remember { mutableStateOf(false) }
    val history = rememberSpotHistory(spot, records)
    val measured = remember(history) { history.orEmpty().count { it.isBanlanMeasured() } }
    BanlanPage(spot?.note ?: "小斑点", onBack = onBack) {
        if (spot == null) {
            item {
                if (records == null) BanlanLoading() else Text("找不到这个小斑点。")
            }
            return@BanlanPage
        }
        item {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(spot.bodySite, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = onRename) { Text("改名") }
            }
        }
        otherSite?.takeIf(String::isNotBlank)?.let { detail ->
            item { Text("其他部位说明：$detail", style = MaterialTheme.typography.bodySmall) }
        }
        item { BanlanButton("拍一拍", onCapture) }
        if (drafts.isNotEmpty()) {
            item { Text("继续未完成的拍摄", style = MaterialTheme.typography.titleMedium) }
            items(drafts.size, key = { drafts[it].captureId }) { index ->
                val draft = drafts[index]
                BanlanDraftLink(spot, draft, drafts.size - index) { onResumeDraft(draft.captureId) }
            }
        }
        item {
            val latest = history?.firstOrNull()
            when {
                history == null -> BanlanLoading()
                latest == null -> Text("拍一拍，收下这个小斑点的第一张照片。")
                else -> Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (history.size == 1) Text("第一张", style = MaterialTheme.typography.labelMedium)
                        BanlanPhotoPreview(latest.imagePath, "最近一次拍摄的照片")
                        Text(banlanDate(latest.capturedAt), style = MaterialTheme.typography.labelLarge)
                        BanlanSpotCaptureSummary(latest)
                    }
                }
            }
        }
        val count = history.orEmpty().size
        val measuredCount = history.orEmpty().count { it.isBanlanMeasured() }
        item { Text("拍过 $count 次 · 已测量 $measuredCount 次 · 含光谱 ${history.orEmpty().count { it.hasSpectrum }} 次", style = MaterialTheme.typography.bodySmall) }
        item { BanlanSpotEntry("足迹", Glyph.DOCUMENT, "$count 张", onFootprints) }
        item { BanlanSpotEntry("对一对", Glyph.TARGET, if (measured >= 2) "可对比 $measured 张" else "需要 2 张已测量照片", onCompare) }
        item { BanlanSpotEntry("变化曲线", Glyph.CHART, "$measured 条可比较的测量", onTrend) }
        item { TextButton(enabled = exportEnabled, onClick = { chooseReportRange = true }) { Text("生成手账 PDF") } }
        item { HorizontalDivider() }
        item {
            Column {
                Text("设置", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                androidx.compose.material3.ListItem(
                    headlineContent = { Text("备注") },
                    supportingContent = { Text(note.ifBlank { "添加备注" }, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "备注" }.clickable(onClick = onNote),
                )
                androidx.compose.material3.ListItem(
                    headlineContent = { Text("提醒") },
                    supportingContent = { Text(reminderSummary ?: "未设置") },
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "提醒" }.clickable(onClick = onReminder),
                )
            }
        }
        item {
            TextButton(onClick = { confirmDelete = true; deleteFailed = false }) {
                Text("删除小斑点", color = MaterialTheme.colorScheme.error)
            }
        }
    }
    if (chooseReportRange) AlertDialog(
        onDismissRequest = { chooseReportRange = false },
        title = { Text("选一个手账范围") },
        text = {
            Column {
                listOf("最近 30 天" to 30, "最近 90 天" to 90, "全部记录" to null).forEach { (label, days) ->
                    TextButton(onClick = { chooseReportRange = false; onExport(days) }) { Text(label) }
                }
            }
        },
        confirmButton = { TextButton(onClick = { chooseReportRange = false }) { Text("取消") } },
    )
    if (confirmDelete && spot != null) AlertDialog(
        onDismissRequest = { if (!deleting) confirmDelete = false },
        title = { Text("删除这个小斑点？") },
        text = { Text(if (deleteFailed) "删除未完成，请重试。"
            else "将删除「${spot.note}」的照片、关联光谱原始文件、草稿、备注和提醒。删除后无法撤销。") },
        dismissButton = { TextButton(enabled = !deleting, onClick = { confirmDelete = false }) { Text("取消") } },
        confirmButton = {
            TextButton(enabled = !deleting, onClick = {
                deleting = true
                scope.launch {
                    try { onDelete() }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { deleteFailed = true }
                    finally { deleting = false }
                }
            }) { Text(if (deleting) "正在删除…" else "确认删除", color = MaterialTheme.colorScheme.error) }
        },
    )
}

@Composable
private fun BanlanSpotEntry(label: String, icon: Glyph, status: String, onClick: () -> Unit) {
    OutlinedCard(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            AppGlyph(icon)
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("›", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun BanlanFootprintWall(
    spot: Lesion?,
    records: List<CaptureRecord>?,
    onBack: () -> Unit,
    onCapture: () -> Unit,
    onOpen: (String) -> Unit,
    onCompare: () -> Unit,
    onExport: () -> Unit,
    exportEnabled: Boolean,
) {
    val history = rememberSpotHistory(spot, records)
    var filter by rememberSaveable(spot?.id) { mutableStateOf(BanlanPhotoFilter.ALL) }
    val zone = java.time.ZoneId.systemDefault()
    val days = remember(history, filter, zone) { banlanFootprintDays(history.orEmpty(), filter, zone) }
    val measuredCount = history.orEmpty().count { it.isBanlanMeasured() }
    BanlanPage("足迹", subtitle = spot?.let { "${it.note.ifBlank { it.bodySite }} · ${it.bodySite}" }, masthead = {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                AppGlyph(Glyph.BACK, Modifier.semantics { contentDescription = "返回" })
            }
            TextButton(onClick = onExport, enabled = exportEnabled && !history.isNullOrEmpty()) { Text("导出手账") }
        }
    }) {
        if (spot != null) {
            item {
                Text("${history.orEmpty().size} 次拍摄 · $measuredCount 次已测量 · ${history.orEmpty().count { it.hasSpectrum }} 次含光谱", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (filter == BanlanPhotoFilter.ALL) history?.firstOrNull()?.let { latest ->
                item(key = "featured-${latest.id}") { BanlanFootprintFeature(latest) { onOpen(latest.id) } }
            }
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onCompare, enabled = measuredCount >= 2, modifier = Modifier.weight(1f),
                        shape = MaterialTheme.shapes.medium) { Text("对一对照片") }
                    TextButton(onClick = onCapture) { Text("拍一拍") }
                }
            }
            item {
                Column {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Text("拍摄记录", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.headlineSmall)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        BanlanPhotoFilter.entries.forEach { option ->
                            FilterChip(selected = filter == option, onClick = { filter = option }, label = { Text(option.label) })
                        }
                    }
                }
            }
            if (filter == BanlanPhotoFilter.APPEARANCE) item { Text("外观照片可以回看，不参与大小变化曲线。", style = MaterialTheme.typography.bodySmall) }
        }
        when {
            records == null -> item { BanlanLoading() }
            spot == null -> item { Text("找不到这个小斑点。") }
            history.isNullOrEmpty() -> item { Text("第一张照片会收在这里。") }
            days.isEmpty() -> item { Text("这里还没有${filter.label}的记录，试试切回全部。") }
            else -> days.forEach { day ->
                item(key = "day-${day.date}") {
                    Text("${day.date.format(java.time.format.DateTimeFormatter.ofPattern("yyyy 年 M 月 d 日"))} · ${day.records.size} 张",
                        style = MaterialTheme.typography.titleSmall)
                }
                items(day.records, key = { it.id }) { record ->
                    BanlanFootprintTile(record, zone) { onOpen(record.id) }
                }
            }
        }
    }
}

/** 最近一张保留大图，测量值与外观记录用各自的状态说明。 */
@Composable
private fun BanlanFootprintFeature(record: CaptureRecord, onOpen: () -> Unit) {
    Surface(onClick = onOpen, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary) {
        Column {
            BanlanRecordThumbnail(record, Modifier.fillMaxWidth().aspectRatio(1.9f), shape = RectangleShape)
            val area = record.analysis?.areaMm2?.takeIf { record.isBanlanMeasured() }
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (area != null && !record.hasSpectrum) "平面大小" else record.recordLabel(), style = MaterialTheme.typography.titleSmall)
                    Text(banlanDate(record.capturedAt), style = MaterialTheme.typography.bodySmall)
                }
                if (area != null) Text("约 ${banlanArea(area)}", style = MaterialTheme.typography.headlineMedium, color = BanlanGold)
            }
        }
    }
}

/** 历史照片按日期排列，状态与缩略图始终指向同一条记录。 */
@Composable
private fun BanlanFootprintTile(record: CaptureRecord, zone: java.time.ZoneId, onOpen: () -> Unit) {
    Row(Modifier.fillMaxWidth().testTag("banlan-footprint-${record.id}").clickable(onClick = onOpen)
        .padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        BanlanRecordThumbnail(record, Modifier.size(width = 68.dp, height = 54.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(java.time.Instant.ofEpochMilli(record.capturedAt).atZone(zone)
                .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")), style = MaterialTheme.typography.labelLarge)
            val area = record.analysis?.areaMm2?.takeIf { record.isBanlanMeasured() }
            Text(if (area != null) "${record.recordLabel()} · 约 ${banlanArea(area)}" else record.recordLabel(),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            record.banlanMetadata().stringValue("banlanTag")?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        Text("›", Modifier.padding(end = 4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BanlanCompare(spot: Lesion?, records: List<CaptureRecord>?, onBack: () -> Unit) {
    val history = rememberSpotHistory(spot, records)
    var leftId by rememberSaveable(spot?.id) { mutableStateOf<String?>(null) }
    var rightId by rememberSaveable(spot?.id) { mutableStateOf<String?>(null) }
    var picker by rememberSaveable(spot?.id) { mutableStateOf<BanlanCompareSide?>(null) }
    var sideBySide by rememberSaveable(spot?.id) { mutableStateOf(false) }
    var enlarged by rememberSaveable(spot?.id) { mutableStateOf<BanlanCompareSide?>(null) }
    val candidates = remember(history) { history.orEmpty().filter { it.isBanlanMeasured() } }
    val selection = banlanCompareSelection(candidates, leftId, rightId)
    val leftPhoto = selection?.first?.let { rememberBanlanComparePhoto(it) }
    val rightPhoto = selection?.second?.let { rememberBanlanComparePhoto(it) }

    BanlanPage("对一对", onBack = onBack) {
        if (spot != null) item { Text(spot.note, style = MaterialTheme.typography.titleMedium) }
        when {
            records == null -> item { BanlanLoading() }
            spot == null -> item { Text("找不到这个小斑点。") }
            selection == null || leftPhoto == null || rightPhoto == null ->
                item { Text("收下两张已测量照片后，就可以对一对。") }
            else -> {
                val (left, right) = selection
                item {
                    Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.medium) {
                        Text(banlanComparisonGuidance(left, right), Modifier.fillMaxWidth().padding(14.dp), style = MaterialTheme.typography.bodySmall)
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        BanlanCompareSelectionCard(left, candidates.size - candidates.indexOf(left), leftPhoto, BanlanCompareSide.LEFT, Modifier.weight(1f)) {
                            picker = BanlanCompareSide.LEFT
                        }
                        BanlanCompareSelectionCard(right, candidates.size - candidates.indexOf(right), rightPhoto, BanlanCompareSide.RIGHT, Modifier.weight(1f)) {
                            picker = BanlanCompareSide.RIGHT
                        }
                    }
                }
                item {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        listOf("滑块对照", "并排对照").forEachIndexed { index, label ->
                            SegmentedButton(selected = sideBySide == (index == 1), onClick = { sideBySide = index == 1 },
                                shape = SegmentedButtonDefaults.itemShape(index, 2)) { Text(label) }
                        }
                    }
                }
                item {
                    if (sideBySide) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            BanlanCompareThumbnail(leftPhoto, Modifier.weight(1f).aspectRatio(leftPhoto.image?.let { banlanPhotoAspect(it.width, it.height) } ?: 1f))
                            BanlanCompareThumbnail(rightPhoto, Modifier.weight(1f).aspectRatio(rightPhoto.image?.let { banlanPhotoAspect(it.width, it.height) } ?: 1f))
                        }
                    } else if (leftPhoto.image != null && rightPhoto.image != null) {
                        key(left.id, right.id) { BanlanPhotoWipe(leftPhoto.image, rightPhoto.image) }
                    } else {
                        BanlanComparePhotoEmpty(leftPhoto, rightPhoto)
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = { enlarged = BanlanCompareSide.LEFT }, enabled = leftPhoto.image != null) { Text("放大左图") }
                        TextButton(onClick = { enlarged = BanlanCompareSide.RIGHT }, enabled = rightPhoto.image != null) { Text("放大右图") }
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("左图", style = MaterialTheme.typography.labelLarge)
                            BanlanSpotCaptureSummary(left)
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("右图", style = MaterialTheme.typography.labelLarge)
                            BanlanSpotCaptureSummary(right)
                        }
                    }
                }
                item {
                    val change = remember(left, right) { banlanMeasurementChange(left, right) }
                    if (change != null) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("变化（右图减左图）", style = MaterialTheme.typography.titleMedium)
                            Text("平面大小差 ${banlanArea(change.areaCm2 * 100, signed = true)}")
                            change.colorDifference?.let { Text("ΔE*ab 数值差 ${signedBanlanNumber(it)}（无量纲）") }
                        }
                    }
                }
                item {
                    val (newer, older) = if (left.capturedAt >= right.capturedAt) left to right else right to left
                    HistoricalAlignmentPanel(newer, older, consumer = true)
                }
            }
        }
    }

    val enlargedImage = when (enlarged) { BanlanCompareSide.LEFT -> leftPhoto?.image; BanlanCompareSide.RIGHT -> rightPhoto?.image; null -> null }
    if (enlargedImage != null) BanlanPhotoDialog(enlargedImage, "${enlarged?.label}照片") { enlarged = null }

    val side = picker
    if (side != null && selection != null) {
        val (left, right) = selection
        val selected = if (side == BanlanCompareSide.LEFT) left else right
        val other = if (side == BanlanCompareSide.LEFT) right else left
        BanlanComparePicker(side, candidates, selected.id, other.id, onDismiss = { picker = null }) { id ->
            leftId = if (side == BanlanCompareSide.LEFT) id else left.id
            rightId = if (side == BanlanCompareSide.RIGHT) id else right.id
            picker = null
        }
    }
}

private enum class BanlanCompareSide(val label: String, val tag: String) {
    LEFT("左图", "banlan-compare-left"),
    RIGHT("右图", "banlan-compare-right"),
}

@Composable
private fun BanlanCompareSelectionCard(
    record: CaptureRecord,
    number: Int,
    photo: BanlanComparePhoto,
    side: BanlanCompareSide,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    OutlinedCard(onClick = onClick, modifier = modifier.compareTestTag(side.tag)) {
        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("选择${side.label}", style = MaterialTheme.typography.labelLarge)
            BanlanCompareThumbnail(photo, Modifier.fillMaxWidth().height(72.dp))
            Text(
                "${banlanMeasurementDate(record.capturedAt)} · 第 $number 张",
                Modifier.compareTestTag("${side.tag}-selected-${record.id}", mergeDescendants = true),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun BanlanComparePicker(
    side: BanlanCompareSide,
    history: List<CaptureRecord>,
    selectedId: String,
    excludedId: String,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择${side.label}") },
        text = {
            LazyColumn(
                Modifier.fillMaxWidth().heightIn(max = 360.dp).compareTestTag("banlan-compare-options"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(history.filterNot { it.id == excludedId }, key = { it.id }) { record ->
                    OutlinedCard(
                        onClick = { onSelect(record.id) },
                        modifier = Modifier.fillMaxWidth().compareTestTag("banlan-compare-option-${record.id}"),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            BanlanPhoto(record.imagePath, Modifier.size(68.dp), null, crop = true)
                            Column(Modifier.weight(1f)) {
                                Text("${banlanMeasurementDate(record.capturedAt)} · 第 ${history.size - history.indexOf(record)} 张")
                                if (record.id == selectedId) Text("当前${side.label}", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

private data class BanlanComparePhoto(val finished: Boolean = false, val image: ImageBitmap? = null)

@Composable
private fun rememberBanlanComparePhoto(record: CaptureRecord): BanlanComparePhoto =
    key(record.id, record.imagePath, record.version) {
        val photo by produceState(BanlanComparePhoto()) {
            val image = withContext(Dispatchers.IO) {
                loadReferencePreview(record.imagePath, annotation = null)?.bitmap?.asImageBitmap()
            }
            value = BanlanComparePhoto(finished = true, image = image)
        }
        photo
    }

@Composable
private fun BanlanCompareThumbnail(photo: BanlanComparePhoto, modifier: Modifier) {
    Box(
        modifier.clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        when {
            photo.image != null -> Image(photo.image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            photo.finished -> Text("照片暂不可用", Modifier.padding(4.dp), style = MaterialTheme.typography.labelSmall)
            else -> BanlanLoading()
        }
    }
}

@Composable
private fun BanlanComparePhotoEmpty(left: BanlanComparePhoto, right: BanlanComparePhoto) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (left.finished && left.image == null) Text("左图照片暂不可用")
        if (right.finished && right.image == null) Text("右图照片暂不可用")
        val image = left.image ?: right.image
        if (image != null) {
            Image(
                image,
                if (left.image != null) "左图" else "右图",
                Modifier.fillMaxWidth().height(256.dp)
                    .clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceVariant),
                contentScale = ContentScale.Fit,
            )
        }
        if (!left.finished || !right.finished) BanlanLoading()
    }
}

@Composable
private fun BanlanPhotoWipe(left: ImageBitmap, right: ImageBitmap) {
    var split by rememberSaveable { mutableFloatStateOf(0.5f) }
    val updateSplit by rememberUpdatedState<(Float) -> Unit> { split = it }
    Column {
        Box(
            Modifier.fillMaxWidth()
                .aspectRatio(minOf(banlanPhotoAspect(left.width, left.height), banlanPhotoAspect(right.width, right.height)))
                .clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .compareTestTag("banlan-compare-photos")
                .pointerInput(Unit) {
                    detectHorizontalDragGestures { change, _ ->
                        if (size.width > 0) updateSplit((change.position.x / size.width).coerceIn(0f, 1f))
                    }
                }
                .drawWithContent {
                    drawContent()
                    if (split > 0f && split < 1f) {
                        val x = size.width * split
                        val top = Offset(x, 0f)
                        val bottom = Offset(x, size.height)
                        val center = Offset(x, size.height / 2)
                        drawLine(Color.Black, top, bottom, 3.dp.toPx())
                        drawLine(Color.White, top, bottom, 1.dp.toPx())
                        drawCircle(Color.Black, 7.dp.toPx(), center)
                        drawCircle(Color.White, 5.dp.toPx(), center)
                    }
                },
        ) {
            // Both photos fit the entire viewport before each layer is clipped at the divider.
            Image(
                left,
                "左图",
                Modifier.matchParentSize().drawWithContent {
                    clipRect(right = size.width * split) { this@drawWithContent.drawContent() }
                },
                contentScale = ContentScale.Fit,
            )
            Image(
                right,
                "右图",
                Modifier.matchParentSize().drawWithContent {
                    clipRect(left = size.width * split) { this@drawWithContent.drawContent() }
                },
                contentScale = ContentScale.Fit,
            )
        }
        Slider(
            value = split,
            onValueChange = updateSplit,
            modifier = Modifier.fillMaxWidth()
                .compareTestTag("banlan-compare-slider")
                .semantics { contentDescription = "照片对比滑块" },
        )
    }
}

@OptIn(ExperimentalComposeUiApi::class)
private fun Modifier.compareTestTag(tag: String, mergeDescendants: Boolean = false): Modifier =
    semantics(mergeDescendants = mergeDescendants) {
        testTag = tag
        testTagsAsResourceId = true
    }

@Composable
private fun rememberSpotHistory(spot: Lesion?, records: List<CaptureRecord>?): List<CaptureRecord>? =
    remember(spot?.id, records) {
        records?.filter { it.lesionId == spot?.id }
            ?.sortedWith(compareByDescending<CaptureRecord> { it.capturedAt }.thenBy { it.id })
            ?.distinctBy { it.id }
    }

/** Resolve the pair from newest-first history, keeping either still-valid selection. */
internal fun banlanCompareSelection(
    history: List<CaptureRecord>,
    leftId: String?,
    rightId: String?,
): Pair<CaptureRecord, CaptureRecord>? {
    val requestedRight = history.firstOrNull { it.id == rightId }
    val left = history.firstOrNull { it.id == leftId }
        ?: history.filterNot { it.id == requestedRight?.id }.let { remaining ->
            if (requestedRight == null) remaining.getOrNull(1) else remaining.firstOrNull()
        }
        ?: return null
    val right = requestedRight?.takeIf { it.id != left.id }
        ?: history.firstOrNull { it.id != left.id }
        ?: return null
    return left to right
}

@Composable
private fun BanlanSpotCaptureSummary(record: CaptureRecord) {
    val displayRecord = remember(record) {
        if (record.banlanMetadata().isMeasured()) record else record.copy(analysis = null)
    }
    BanlanCaptureSummary(displayRecord)
}

internal data class BanlanMeasurementChange(val areaCm2: Double, val colorDifference: Double?)

internal fun banlanMeasurementChange(left: CaptureRecord, right: CaptureRecord): BanlanMeasurementChange? {
    if (left.lesionId != right.lesionId || left.id == right.id) return null
    val leftMetadata = left.banlanMetadata()
    val rightMetadata = right.banlanMetadata()
    if (!leftMetadata.isMeasured() || !rightMetadata.isMeasured()) return null
    if (!left.isBanlanMeasured() || !right.isBanlanMeasured()) return null
    val gap = kotlin.math.abs(right.capturedAt.toDouble() - left.capturedAt)
    if (gap < BanlanCaptureSettings.minimumComparisonGapMs) return null
    val leftBox = leftMetadata?.get("boxAreaMm2")?.let { runCatching { it.asDouble }.getOrNull() }
    val rightBox = rightMetadata?.get("boxAreaMm2")?.let { runCatching { it.asDouble }.getOrNull() }
    if (leftBox == null || rightBox == null || !leftBox.isFinite() || !rightBox.isFinite() ||
        minOf(leftBox, rightBox) <= 0 || kotlin.math.abs(leftBox - rightBox) / maxOf(leftBox, rightBox) >
        BanlanCaptureSettings.maxBoxAreaDifference) return null

    val calibrationVersion = leftMetadata.stringValue("calibrationVersion") ?: return null
    if (calibrationVersion != rightMetadata.stringValue("calibrationVersion")) return null
    val leftAnalysis = checkNotNull(left.analysis)
    val rightAnalysis = checkNotNull(right.analysis)
    if (leftAnalysis.algorithmVersion.isBlank() || leftAnalysis.algorithmVersion != rightAnalysis.algorithmVersion) return null

    val areaCm2 = (checkNotNull(rightAnalysis.areaMm2) - checkNotNull(leftAnalysis.areaMm2)) / 100.0
    val leftColor = leftAnalysis.colorDifference?.takeIf { it.isFinite() && it >= 0.0 }
    val rightColor = rightAnalysis.colorDifference?.takeIf { it.isFinite() && it >= 0.0 }
    return BanlanMeasurementChange(areaCm2, if (leftColor != null && rightColor != null) rightColor - leftColor else null)
}

private fun CaptureRecord.banlanMetadata(): JsonObject? =
    runCatching { JsonParser.parseString(metadataJson).asJsonObject }.getOrNull()

private fun JsonObject?.isMeasured(): Boolean = stringValue("banlanCaptureType") == "MEASURED"

private fun JsonObject?.stringValue(name: String): String? =
    this?.get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
        ?.asString?.takeIf { it.isNotBlank() }

private fun signedBanlanNumber(value: Double): String =
    if (value > 0.0) "+${banlanNumber(value)}" else banlanNumber(value)

/** 复用随访页的绘图组件，按真实日期展示相同计量版本的记录。 */
@Composable
internal fun BanlanTrend(spot: Lesion?, records: List<CaptureRecord>?, onBack: () -> Unit) {
    var days by rememberSaveable { mutableStateOf(0) }
    val history = rememberSpotHistory(spot, records)
    val measured = remember(history) { compatibleMeasurementRecords(history.orEmpty().filter { it.isBanlanMeasured() }) }
    val visible = remember(measured, days) {
        val start = if (days == 0) Long.MIN_VALUE else java.time.LocalDate.now().minusDays(days.toLong() - 1)
            .atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        measured.filter { it.capturedAt >= start }
    }
    BanlanPage("变化曲线", onBack = onBack) {
        if (spot != null) item { Text(spot.note, style = MaterialTheme.typography.titleLarge) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(30 to "30 天", 90 to "90 天", 0 to "全部").forEach { (value, label) ->
                    FilterChip(days == value, onClick = { days = value }, label = { Text(label) })
                }
            }
        }
        when {
            records == null -> item { BanlanLoading() }
            visible.isEmpty() -> item { Text("这个时间段还没有可测量的记录。只记下样子的照片可以在足迹中回看。") }
            else -> {
                item { TrendChart("大小（平面，约 cm²）",
                    visible.map { checkNotNull(it.analysis?.areaMm2) / 100.0 }, visible.map { it.capturedAt },
                    connect = visible.zipWithNext { a, b -> banlanMeasurementChange(a, b) != null }) { "约 ${banlanArea(it * 100)}" } }
                item { Text("${banlanDate(visible.first().capturedAt)} — ${banlanDate(visible.last().capturedAt)}") }
                item { Text("测量点按拍摄时间显示。间隔不足、框选差异过大或测量版本不一致时不连线。", style = MaterialTheme.typography.bodySmall) }
                items(visible.asReversed(), key = { it.id }) { record ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp)) {
                            Text(banlanDate(record.capturedAt))
                            BanlanCaptureSummary(record)
                        }
                    }
                }
            }
        }
    }
}

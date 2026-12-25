package com.example.vitiligo.presentation.banlan

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.vitiligo.domain.model.CaptureRecord
import com.example.vitiligo.domain.model.Lesion
import com.example.vitiligo.presentation.components.AppGlyph
import com.example.vitiligo.presentation.components.Glyph
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

@Composable
internal fun BanlanHome(
    spots: List<Lesion>?,
    recordsBySpot: Map<String, List<CaptureRecord>>,
    reminderDueDates: Map<String, LocalDate>,
    activeReminderIds: Set<String>,
    onPick: () -> Unit,
    onCreateSpot: () -> Unit,
    onFootprints: (String) -> Unit,
    onSpotCapture: (String) -> Unit,
    onSpotRename: (String) -> Unit,
    onPauseReminder: (String) -> Unit,
    onReminderSettings: () -> Unit,
    onOpenFootprints: (String) -> Unit,
    onAllSpots: () -> Unit,
    followUpDays: Long,
    onSpotReminder: (String) -> Unit,
    showAppearanceTip: Boolean,
    onDismissAppearanceTip: () -> Unit,
    onCaptureGuide: () -> Unit,
) {
    var showTipThisVisit by remember { mutableStateOf(showAppearanceTip) }
    val (today, zone) = rememberBanlanLocalDay()
    val state = remember(spots, recordsBySpot, reminderDueDates, activeReminderIds, today, zone) {
        spots?.let { resolveBanlanHome(it, recordsBySpot, reminderDueDates, activeReminderIds, today, zone) }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.widthIn(max = 680.dp).fillMaxSize(),
            contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        BanlanBrand(Modifier.weight(1f))
                        IconButton(onClick = onReminderSettings) {
                            AppGlyph(Glyph.BELL, Modifier.semantics { contentDescription = "提醒设置" })
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("皮肤手账", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
                        Text(today.format(DateTimeFormatter.ofPattern("M 月 d 日 · EEEE", Locale.SIMPLIFIED_CHINESE)),
                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (state == null) {
                item { Box(Modifier.padding(horizontal = 20.dp)) { BanlanLoading() } }
                return@LazyColumn
            }
            if (state.highlight == BanlanHomeHighlight.Empty) {
                item { FirstJournalCard(onCreateSpot) }
                item { Box(Modifier.padding(horizontal = 22.dp)) { CameraChoices() } }
                return@LazyColumn
            }
            item {
                val featured = state.highlight as? BanlanHomeHighlight.FeaturedSpot
                val spot = featured?.spot ?: state.quickSpots.firstOrNull()
                BanlanHomeGreeting(
                    highlight = state.highlight, spot = spot,
                    record = if (featured != null) featured.record else spot?.let { recordsBySpot[it.id]?.firstOrNull() },
                    onPick = onPick, onFootprints = onOpenFootprints, dueDates = reminderDueDates,
                    suggestedDate = today.plusDays(followUpDays), onSpotReminder = onSpotReminder, onSpotCapture = onSpotCapture,
                    needsFirstMeasurement = recordsBySpot.values.any { history -> history.any { !it.hasSpectrum } } &&
                        recordsBySpot.values.none { history -> history.any { it.isBanlanMeasured() } },
                )
            }
            (state.highlight as? BanlanHomeHighlight.Regular)?.change?.let { change ->
                item { BanlanHomeChangeCard(change) { onFootprints(change.spot.id) } }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("小斑点速览", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                        BanlanSecondaryLink("全部", onAllSpots)
                    }
                    if (state.quickSpots.isNotEmpty()) {
                        LazyRow(
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = 22.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            items(state.quickSpots, key = { it.id }) { spot ->
                                BanlanManageableSpotCard(
                                    spot = spot,
                                    latest = recordsBySpot[spot.id]?.firstOrNull(),
                                    reminderActive = spot.id in activeReminderIds,
                                    onClick = { onFootprints(spot.id) },
                                    onCapture = { onSpotCapture(spot.id) },
                                    onRename = { onSpotRename(spot.id) },
                                    onPause = { onPauseReminder(spot.id) },
                                    modifier = Modifier.width(166.dp),
                                    compactSummary = true,
                                )
                            }
                        }
                    }
                }
            }
            if (showTipThisVisit && state.quickSpots.any { spot ->
                    recordsBySpot[spot.id]?.firstOrNull()?.let { !it.hasSpectrum && !it.isBanlanMeasured() } == true
                }) {
                item {
                    LaunchedEffect(Unit) { onDismissAppearanceTip() }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("「只记下样子」只保存外观。想量大小时，放上小贴，等检查项都亮绿灯。",
                            Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { showTipThisVisit = false }) { Text("知道了") }
                    }
                }
            }
            item {
                Row(Modifier.padding(horizontal = 22.dp).fillMaxWidth().clip(MaterialTheme.shapes.medium)
                    .background(MaterialTheme.colorScheme.surfaceContainer).clickable(onClick = onCaptureGuide)
                    .padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    AppGlyph(Glyph.CAMERA)
                    Text("拍摄指南", Modifier.padding(start = 12.dp).weight(1f), style = MaterialTheme.typography.titleSmall)
                    Text("手机与光谱  ›", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

/** 首页的两个次级跳转采用同样的文字和箭头样式。 */
@Composable
private fun BanlanSecondaryLink(label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick) { Text("$label ›", style = MaterialTheme.typography.labelLarge) }
}

@Composable
private fun BanlanHomeGreeting(
    highlight: BanlanHomeHighlight, spot: Lesion?, record: CaptureRecord?,
    onPick: () -> Unit, onFootprints: (String) -> Unit,
    dueDates: Map<String, LocalDate>, suggestedDate: LocalDate, onSpotReminder: (String) -> Unit, onSpotCapture: (String) -> Unit,
    needsFirstMeasurement: Boolean,
) {
    val greeting = when (highlight) {
        BanlanHomeHighlight.Empty -> "先选一块皮肤开始吧"
        is BanlanHomeHighlight.First -> banlanFirstGreeting(highlight.record)
        is BanlanHomeHighlight.Due -> if (needsFirstMeasurement) BANLAN_FIRST_MEASUREMENT_HINT
            else "好久没见你的小斑点啦，今天拍一拍？"
        is BanlanHomeHighlight.Today -> if (highlight.record.hasSpectrum) "今天的光谱已收进足迹"
            else if (highlight.record.isBanlanMeasured()) "今天的这一张已收进足迹"
            else BANLAN_FIRST_MEASUREMENT_HINT
        is BanlanHomeHighlight.Regular -> if (needsFirstMeasurement) BANLAN_FIRST_MEASUREMENT_HINT
            else "今天想看看哪一块？"
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)
        .clip(MaterialTheme.shapes.extraLarge).background(MaterialTheme.colorScheme.surfaceContainer)) {
        if (record != null && spot != null) {
            Box(Modifier.fillMaxWidth().aspectRatio(1.94f).heightIn(min = 126.dp)
                .clickable(role = Role.Button) { onFootprints(spot.id) }) {
                BanlanRecordThumbnail(record, Modifier.matchParentSize())
                Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                    0f to Color.Transparent, .65f to Color(0x8A26171D), 1f to Color(0xF526171D))))
                Text(record.recordLabel(), Modifier.padding(12.dp).clip(MaterialTheme.shapes.medium)
                    .background(Color(0xE6432731)).padding(horizontal = 12.dp, vertical = 6.dp),
                    color = Color.White, style = MaterialTheme.typography.labelMedium)
                Column(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
                    Text(spot.note.ifBlank { spot.bodySite }, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleLarge, color = Color.White)
                    Text("${spot.bodySite}   ·   ${banlanDate(record.capturedAt)}",
                        color = Color.White, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (spot != null && record == null) Text("${spot.note} · ${spot.bodySite}", style = MaterialTheme.typography.titleLarge)
            Text(greeting, style = MaterialTheme.typography.titleMedium)
            val capture = { if (spot != null) onSpotCapture(spot.id) else onPick() }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val done = highlight is BanlanHomeHighlight.Today && (highlight.record.hasSpectrum || highlight.record.isBanlanMeasured())
                if (done) OutlinedButton(onClick = capture, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                    Text("拍下一张")
                } else Button(onClick = capture, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                    Text(if (record == null) "拍一拍" else "拍下一张")
                }
                if (spot != null && record != null) BanlanSecondaryLink("查看足迹") { onFootprints(spot.id) }
            }
            if (spot != null) {
                val next = dueDates[spot.id] ?: suggestedDate
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { onSpotReminder(spot.id) },
                    verticalAlignment = Alignment.CenterVertically) {
                    AppGlyph(Glyph.BELL, Modifier.size(18.dp))
                    Text(if (spot.id in dueDates) "下次回访" else "建议回访", Modifier.weight(1f).padding(start = 8.dp),
                        style = MaterialTheme.typography.bodyMedium)
                    Text("${next.monthValue} 月 ${next.dayOfMonth} 日  ›", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
private fun BanlanHomeChangeCard(change: BanlanHomeChange, onClick: () -> Unit) {
    val name = change.spot.note.ifBlank { change.spot.bodySite }
    val magnitude = banlanNumber(abs(change.percent))
    val amount = if (magnitude == "0") "不到 0.01%" else "约 ${magnitude}%"
    val summary = when {
        change.percent > 0 -> "${name}的平面大小比上次测量大了（${amount}）"
        change.percent < 0 -> "${name}的平面大小比上次测量小了（${amount}）"
        else -> "${name}的平面大小与上次测量相同"
    }
    OutlinedCard(onClick = onClick, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("最近变化", style = MaterialTheme.typography.titleMedium)
            Text(summary, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/** 首页、档案与拍摄选择共用一张卡，菜单有可发现的按钮。 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun BanlanManageableSpotCard(
    spot: Lesion, latest: CaptureRecord?, reminderActive: Boolean,
    onClick: () -> Unit, onCapture: () -> Unit, onRename: () -> Unit, onPause: () -> Unit,
    modifier: Modifier = Modifier,
    records: List<CaptureRecord> = listOfNotNull(latest), selected: Boolean = false,
    selectionMode: Boolean = false,
    compactSummary: Boolean = false,
) {
    var menuOpen by remember(spot.id) { mutableStateOf(false) }
    OutlinedCard(
        modifier = modifier.clip(MaterialTheme.shapes.large).combinedClickable(
            role = Role.Button, onLongClick = { if (!selectionMode) menuOpen = true }, onClick = onClick),
        shape = MaterialTheme.shapes.large,
        border = if (selectionMode && selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else CardDefaults.outlinedCardBorder(),
        colors = CardDefaults.outlinedCardColors(containerColor = if (selectionMode && selected)
            MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface),
    ) {
        if (compactSummary) {
            Row(Modifier.fillMaxWidth().heightIn(min = 78.dp).padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (latest != null) BanlanRecordThumbnail(latest, Modifier.width(48.dp).aspectRatio(4f / 3f))
                else AppGlyph(Glyph.TARGET, Modifier.size(38.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(spot.note.ifBlank { spot.bodySite }, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleSmall)
                    Text(when {
                        latest == null -> "还没拍过"
                        else -> latest.recordLabel()
                    }, style = MaterialTheme.typography.labelSmall)
                }
            }
        } else {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(spot.note.ifBlank { spot.bodySite }, Modifier.weight(1f).padding(start = 6.dp),
                        style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (selectionMode && selected) Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary) {
                        AppGlyph(Glyph.CHECK, Modifier.padding(6.dp).semantics { contentDescription = "已选择" })
                    }
                    if (!selectionMode) IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(48.dp)) {
                        Text("⋯", Modifier.semantics { contentDescription = "${spot.note}的更多操作" }, style = MaterialTheme.typography.titleLarge)
                    }
                }
                if (latest != null) {
                    BanlanRecordThumbnail(latest, Modifier.fillMaxWidth().aspectRatio(4f / 3f))
                } else {
                    Surface(Modifier.fillMaxWidth().aspectRatio(4f / 3f),
                        color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.medium) {
                        Box(contentAlignment = Alignment.Center) { Text("还没拍过", style = MaterialTheme.typography.bodySmall) }
                    }
                }
                Text(spot.bodySite, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(latest?.recordLabel().orEmpty(), style = MaterialTheme.typography.bodySmall)
                Text("拍过 ${records.size} 次 · 已测量 ${records.count { it.isBanlanMeasured() }} 次",
                    style = MaterialTheme.typography.bodySmall)
                val spectra = records.count { it.hasSpectrum }
                if (spectra > 0) Text("含光谱 $spectra 次", style = MaterialTheme.typography.labelMedium)
                latest?.let { Text(banlanDate(it.capturedAt), style = MaterialTheme.typography.bodySmall) }
                val pair = records.filter { it.isBanlanMeasured() }.take(2)
                if (pair.size == 2) {
                    val change = banlanMeasurementChange(pair[1], pair[0])
                    val previous = pair[1].analysis?.areaMm2
                    if (change != null && previous != null && previous > 0) {
                        val percent = change.areaCm2 * 10000.0 / previous
                        val changeColor = when {
                            percent > 0 -> BanlanOrange.copy(alpha = 0.2f)
                            percent < 0 -> Color(0xFF5B8DEF).copy(alpha = 0.15f)
                            else -> MaterialTheme.colorScheme.surfaceVariant
                        }
                        Surface(color = changeColor,
                            shape = MaterialTheme.shapes.small) {
                            Text("比上次${if (percent > 0) "大" else if (percent < 0) "小" else "相同"} ${banlanNumber(abs(percent))}%",
                                Modifier.padding(6.dp), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
    if (menuOpen) ModalBottomSheet(onDismissRequest = { menuOpen = false }) {
        Text(spot.note, Modifier.padding(20.dp), style = MaterialTheme.typography.titleLarge)
        ListItem(headlineContent = { Text("拍一拍") }, leadingContent = { AppGlyph(Glyph.CAMERA) },
            modifier = Modifier.combinedClickable(onClick = { menuOpen = false; onCapture() }))
        ListItem(headlineContent = { Text("改名") }, leadingContent = { AppGlyph(Glyph.DOCUMENT) },
            modifier = Modifier.combinedClickable(onClick = { menuOpen = false; onRename() }))
        if (latest?.isBanlanMeasured() == false && !latest.hasSpectrum) {
            ListItem(headlineContent = { Text("只记下样子") },
                supportingContent = { Text("只保存外观，不计算大小。") })
        }
        ListItem(headlineContent = { Text("暂停提醒") },
            supportingContent = { if (!reminderActive) Text("还没设置提醒") },
            leadingContent = { AppGlyph(Glyph.SETTINGS) },
            modifier = Modifier.combinedClickable(enabled = reminderActive, onClick = { menuOpen = false; onPause() }))
        Spacer(Modifier.height(24.dp))
    }
}

private fun banlanLocalDay(): Pair<LocalDate, ZoneId> {
    val zone = ZoneId.systemDefault()
    return LocalDate.now(zone) to zone
}

@Composable
private fun rememberBanlanLocalDay(): Pair<LocalDate, ZoneId> {
    val context = LocalContext.current.applicationContext
    var localDay by remember { mutableStateOf(banlanLocalDay()) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                localDay = banlanLocalDay()
            }
        }
        val filter = IntentFilter(Intent.ACTION_DATE_CHANGED).apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        localDay = banlanLocalDay()
        onDispose { context.unregisterReceiver(receiver) }
    }
    return localDay
}

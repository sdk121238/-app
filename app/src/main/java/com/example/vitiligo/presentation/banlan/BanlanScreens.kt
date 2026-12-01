package com.example.vitiligo.presentation.banlan

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.vitiligo.BuildConfig
import com.example.vitiligo.camera.BanlanAppearanceReason
import com.example.vitiligo.camera.ReferenceCaptureReason
import com.example.vitiligo.camera.banlanPhotoQualityIssue
import com.example.vitiligo.camera.inspectImageQuality
import com.example.vitiligo.camera.loadReferencePreview
import com.example.vitiligo.camera.referenceOrientationMatrix
import com.example.vitiligo.data.local.CaptureDraftEntity
import com.example.vitiligo.domain.model.CaptureRecord
import com.example.vitiligo.domain.model.Lesion
import com.example.vitiligo.domain.model.isStandardClinicCapture
import com.example.vitiligo.presentation.components.AppGlyph
import com.example.vitiligo.presentation.components.Glyph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import java.time.LocalDate
import java.util.Locale

private const val BOUNDARIES = "斑斓用来记录关注区域的外观、平面大小和颜色差。记录供个人回看，不能代替医生的专业意见。急性或拿不准的情况，先问医生。凸起的水泡等部位用照片估算平面大小时，误差可能更大。"

private enum class OnboardingStep { WELCOME, BOUNDARIES, STICKER, FIRST_SHOT }

@Composable
internal fun BanlanOnboarding(boundariesAccepted: Boolean, onAccept: () -> Unit, onFinish: (Boolean) -> Unit) {
    var step by rememberSaveable {
        mutableStateOf(if (boundariesAccepted) OnboardingStep.STICKER else OnboardingStep.WELCOME)
    }
    BackHandler(enabled = step == OnboardingStep.BOUNDARIES || step == OnboardingStep.FIRST_SHOT) {
        step = if (step == OnboardingStep.BOUNDARIES) OnboardingStep.WELCOME else OnboardingStep.STICKER
    }
    when (step) {
        OnboardingStep.WELCOME -> BanlanPage("斑斓", lead = { BanlanMark() }) {
            item { Text("每一抹颜色，都在悄悄讲故事", style = MaterialTheme.typography.headlineSmall) }
            item { BanlanButton("开始使用") { step = OnboardingStep.BOUNDARIES } }
        }
        OnboardingStep.BOUNDARIES -> BanlanPage("使用说明", onBack = { step = OnboardingStep.WELCOME }) {
            item { Text(BOUNDARIES) }
            item { Text("照片和记录保存在这台手机上。") }
            item {
                BanlanButton("我已了解，继续") {
                    onAccept()
                    step = OnboardingStep.STICKER
                }
            }
        }
        OnboardingStep.STICKER -> BanlanStickerGuide(onContinue = { step = OnboardingStep.FIRST_SHOT })
        OnboardingStep.FIRST_SHOT -> BanlanPage("第一张", onBack = { step = OnboardingStep.STICKER }) {
            item { Text("选一块想记录的皮肤，给它起个名字。") }
            item { BanlanButton("拍一拍") { onFinish(true) } }
            item { TextButton(onClick = { onFinish(false) }) { Text("稍后再拍") } }
        }
    }
}

@Composable
internal fun BanlanStickerGuide(onBack: (() -> Unit)? = null, onContinue: (() -> Unit)? = null) {
    BanlanPage("认识小贴", onBack = onBack) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    AppGlyph(Glyph.TARGET)
                    Text("把小贴放在想记录的皮肤旁边，让小贴和这块皮肤都在画面里。")
                    Text("手边没有小贴，也可以选择“只记录外观”。")
                }
            }
        }
        if (onContinue != null) {
            item { BanlanButton("继续", onContinue) }
            item { TextButton(onClick = onContinue) { Text("跳过") } }
        }
    }
}

@Composable
internal fun BanlanAbout(onBack: () -> Unit) {
    BanlanPage("关于与声明", onBack = onBack) {
        item { Text("斑斓 · ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.titleLarge) }
        item { Text(BOUNDARIES) }
    }
}

private enum class BanlanTab(val label: String, val icon: Glyph) {
    HOME("首页", Glyph.HOME), ME("我的", Glyph.ACCOUNT),
}

@Composable
internal fun BanlanMain(
    spots: List<Lesion>?,
    homeRequest: Int,
    records: List<CaptureRecord>,
    onPick: () -> Unit,
    captureReady: Boolean,
    onCreateSpot: () -> Unit,
    onAllSpots: () -> Unit,
    onFootprints: (String) -> Unit,
    onSpotCapture: (String) -> Unit,
    onSpotRename: (String) -> Unit,
    onPauseReminder: (String) -> Unit,
    onReminderSettings: () -> Unit,
    onOpenFootprints: (String) -> Unit,
    myPage: @Composable () -> Unit,
    reminderDueDates: Map<String, LocalDate>,
    activeReminderIds: Set<String>,
    followUpDays: Long,
    onSpotReminder: (String) -> Unit,
    showAppearanceTip: Boolean,
    onDismissAppearanceTip: () -> Unit,
    onCaptureGuide: () -> Unit,
) {
    var tab by rememberSaveable { mutableStateOf(BanlanTab.HOME) }
    var lastHomeRequest by rememberSaveable { mutableStateOf(homeRequest) }
    LaunchedEffect(homeRequest) {
        if (lastHomeRequest != homeRequest) {
            tab = BanlanTab.HOME
            lastHomeRequest = homeRequest
        }
    }
    val recordsBySpot = remember(records) { records.groupBy { it.lesionId } }
    BackHandler(enabled = tab != BanlanTab.HOME) { tab = BanlanTab.HOME }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            when (tab) {
                BanlanTab.HOME -> BanlanHome(
                    spots = spots,
                    recordsBySpot = recordsBySpot,
                    reminderDueDates = reminderDueDates,
                    activeReminderIds = activeReminderIds,
                    onPick = onPick,
                    onCreateSpot = onCreateSpot,
                    onFootprints = onFootprints,
                    onSpotCapture = onSpotCapture,
                    onSpotRename = onSpotRename,
                    onPauseReminder = onPauseReminder,
                    onReminderSettings = onReminderSettings,
                    onOpenFootprints = onOpenFootprints,
                    onAllSpots = onAllSpots,
                    followUpDays = followUpDays,
                    onSpotReminder = onSpotReminder,
                    showAppearanceTip = showAppearanceTip,
                    onDismissAppearanceTip = onDismissAppearanceTip,
                    onCaptureGuide = onCaptureGuide,
                )
                BanlanTab.ME -> myPage()
            }
        }
        Surface(color = MaterialTheme.colorScheme.surface) {
            Column {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                // 三个入口等宽，深梅色的拍拍按钮位于屏幕中线。
                Row(Modifier.fillMaxWidth().height(76.dp), verticalAlignment = Alignment.CenterVertically) {
                    BanlanDestinationItem(BanlanTab.HOME, tab) { tab = BanlanTab.HOME }
                    NavigationBarItem(selected = false, enabled = captureReady, onClick = onPick, icon = {
                        val scheme = MaterialTheme.colorScheme
                        Box(Modifier.size(width = 64.dp, height = 32.dp)
                            .background(if (captureReady) scheme.primary else scheme.surfaceVariant, CircleShape),
                            contentAlignment = Alignment.Center) {
                            AppGlyph(Glyph.CAMERA, Modifier.size(20.dp),
                                tint = if (captureReady) scheme.onPrimary else scheme.onSurfaceVariant)
                        }
                    }, label = { Text("拍拍") })
                    BanlanDestinationItem(BanlanTab.ME, tab) { tab = BanlanTab.ME }
                }
            }
        }
    }
}

@Composable
private fun RowScope.BanlanDestinationItem(destination: BanlanTab, current: BanlanTab, onClick: () -> Unit) {
    NavigationBarItem(
        selected = destination == current,
        onClick = onClick,
        icon = { AppGlyph(destination.icon, tint = LocalContentColor.current) },
        label = { Text(destination.label) },
        colors = NavigationBarItemDefaults.colors(indicatorColor = MaterialTheme.colorScheme.primaryContainer),
    )
}

@Composable
internal fun BanlanSpotsPage(
    spots: List<Lesion>?,
    records: List<CaptureRecord>,
    activeReminderIds: Set<String>,
    onBack: () -> Unit,
    onCreate: () -> Unit,
    onOpenSpot: (String) -> Unit,
    onCapture: (String) -> Unit,
    onRename: (String) -> Unit,
    onPauseReminder: (String) -> Unit,
) {
    val recordsBySpot = remember(records) { records.groupBy { it.lesionId } }
    BanlanPage("小斑点", onBack = onBack, fixedTitle = true) {
        item { BanlanButton("新建小斑点", onCreate) }
        when {
            spots == null -> item { BanlanLoading() }
            spots.isEmpty() -> item { Text("还没有小斑点。") }
            else -> items(spots.chunked(2), key = { it.first().id }) { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { spot ->
                        val spotRecords = recordsBySpot[spot.id].orEmpty()
                        BanlanManageableSpotCard(
                            spot = spot,
                            latest = spotRecords.firstOrNull(),
                            reminderActive = spot.id in activeReminderIds,
                            onClick = { onOpenSpot(spot.id) },
                            onCapture = { onCapture(spot.id) },
                            onRename = { onRename(spot.id) },
                            onPause = { onPauseReminder(spot.id) },
                            modifier = Modifier.weight(1f),
                            records = spotRecords,
                        )
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
internal fun BanlanPickSpot(
    spots: List<Lesion>?,
    drafts: List<CaptureDraftEntity>,
    onBack: () -> Unit,
    onCreate: () -> Unit,
    onPick: (String) -> Unit,
    onResume: (String, String) -> Unit,
    records: List<CaptureRecord>,
    showGuide: Boolean, onGuide: () -> Unit, onGuideSeen: () -> Unit,
) {
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var guideVisible by rememberSaveable { mutableStateOf(showGuide) }
    if (guideVisible) LaunchedEffect(Unit) { onGuideSeen() }
    val namesById = remember(spots) { spots.orEmpty().associateBy { it.id } }
    val ownedDrafts = remember(namesById, drafts) { drafts.filter { it.lesionId in namesById } }
    val latestBySpot = remember(records) { records.groupBy { it.lesionId }.mapValues { it.value.first() } }
    val selectedSpot = namesById[selected]
    BanlanPage("选择小斑点", onBack = onBack, fixedTitle = true, footer = {
        if (spots?.isNotEmpty() == true) {
            Button(onClick = {
                selectedSpot?.let { onPick(it.id) }
            }, enabled = selectedSpot != null, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(selectedSpot?.let { "选择并拍 ${it.note.ifBlank { it.bodySite }}" } ?: "先选一个小斑点",
                    maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
        }
    }) {
        item {
            if (guideVisible) BanlanCapturePreparation(onDismiss = { guideVisible = false })
            else TextButton(onClick = onGuide) { Text("怎么拍得一样？") }
        }
        item { BanlanButton("新建小斑点", onCreate) }
        if (spots == null) item { BanlanLoading() }
        if (spots?.isEmpty() == true) item { Text("先为想记录的部位新建一个小斑点。") }
        if (ownedDrafts.isNotEmpty()) {
            item { Text("继续未完成的拍摄", style = MaterialTheme.typography.titleMedium) }
            ownedDrafts.groupBy { it.lesionId }.forEach { (spotId, entries) ->
                items(entries.size, key = { entries[it].captureId }) { index ->
                    val draft = entries[index]
                    BanlanDraftLink(namesById.getValue(spotId), draft, entries.size - index) {
                        onResume(spotId, draft.captureId)
                    }
                }
            }
        }
        if (spots != null) {
            items(spots, key = { it.id }) { spot ->
                val isSelected = selected == spot.id
                OutlinedCard(
                    onClick = { selected = spot.id },
                    modifier = Modifier.fillMaxWidth().semantics { this.selected = isSelected },
                    border = BorderStroke(1.dp, if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        val latest = latestBySpot[spot.id]
                        if (latest != null) BanlanPhoto(latest.imagePath, Modifier.size(48.dp), null, crop = true)
                        else AppGlyph(Glyph.TARGET, Modifier.size(48.dp).padding(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(spot.note.ifBlank { spot.bodySite }, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleMedium)
                            Text(spot.bodySite, style = MaterialTheme.typography.bodySmall)
                        }
                        if (isSelected) AppGlyph(Glyph.CHECK, tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}

@Composable
internal fun BanlanCaptureSpotToolbar(
    spots: List<Lesion>, currentId: String, enabled: Boolean, onSwitch: (String) -> Unit, onPick: () -> Unit,
) {
    val ordered = remember(spots, currentId) { spots.sortedByDescending { it.id == currentId } }
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(ordered, key = { it.id }) { spot ->
                val current = spot.id == currentId
                FilterChip(
                    selected = current, enabled = enabled,
                    onClick = { if (!current) onSwitch(spot.id) },
                    label = { Text(spot.note.ifBlank { spot.bodySite }, Modifier.widthIn(max = 126.dp),
                        maxLines = 1, overflow = TextOverflow.Ellipsis) },
                )
            }
        }
        TextButton(onClick = onPick, enabled = enabled) { Text("选择与草稿") }
    }
}

@Composable
internal fun BanlanNewSpot(onBack: () -> Unit, create: suspend (String, String) -> Unit, onCreated: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var site by rememberSaveable { mutableStateOf("") }
    var customSite by rememberSaveable { mutableStateOf("") }
    var showBodyMap by rememberSaveable { mutableStateOf(false) }
    val resolvedSite = if (site == "其他") customSite.trim().takeIf(String::isNotEmpty)?.let { "其他 · $it" } ?: "其他" else site
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val valid = name.isNotBlank() && resolvedSite.isNotBlank()
    val submit: () -> Unit = {
        if (valid && !saving) {
            saving = true
            failed = false
            focus.clearFocus()
            scope.launch {
                try {
                    create(name, resolvedSite)
                    onCreated()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    failed = true
                } finally {
                    saving = false
                }
            }
        }
    }
    BackHandler(enabled = saving) { }
    BanlanPage("新建小斑点", onBack = if (saving) null else onBack, fixedTitle = true) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("名字", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = name, onValueChange = { name = it.take(32) },
                    placeholder = { Text("比如：左手背的小星星") },
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "小斑点名字" },
                    singleLine = true, enabled = !saving,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                )
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("部位", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("手背", "前臂", "面部", "其他").forEach { option ->
                        FilterChip(selected = site == option, enabled = !saving,
                            onClick = { site = option }, label = { Text(option) })
                    }
                }
                OutlinedButton(onClick = { focus.clearFocus(); showBodyMap = true }, enabled = !saving, modifier = Modifier.heightIn(min = 48.dp)) { Text("身体图选部位") }
                if (site.isNotBlank()) Text("已选部位：${if (site == "其他") customSite.ifBlank { "其他" } else site}", style = MaterialTheme.typography.bodySmall)
            }
        }
        if (site == "其他") item {
            OutlinedTextField(value = customSite, onValueChange = { customSite = it.take(32) },
                label = { Text("自定义部位") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        }
        if (failed) item { Text("没有保存成功，稍后再试。", color = MaterialTheme.colorScheme.error) }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!valid) Text(when {
                    name.isBlank() && resolvedSite.isBlank() -> "请填写名字并选择部位"
                    name.isBlank() -> "还需要填写名字"
                    else -> "还需要选择部位"
                }, style = MaterialTheme.typography.bodySmall)
                Button(onClick = submit, enabled = valid && !saving, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(if (saving) "正在保存…" else "保存并拍一拍")
                }
            }
        }
    }
    if (showBodyMap) BanlanBodyMapSheet(resolvedSite, onDismiss = { showBodyMap = false }) { selected ->
        if (selected.startsWith("其他 · ")) { site = "其他"; customSite = selected.removePrefix("其他 · ") }
        else { site = selected; customSite = "" }
        showBodyMap = false
    }
}

/** 选择记录对象时说明完整拍摄流程，实际检查仍由相机判断。 */
@Composable
internal fun BanlanCapturePreparation(onDismiss: (() -> Unit)? = null) {
    Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("每次尽量拍得一样", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                if (onDismiss != null) IconButton(onClick = onDismiss,
                    modifier = Modifier.semantics { contentDescription = "关闭拍照提示" }) {
                    Text("×", style = MaterialTheme.typography.titleLarge)
                }
            }
            Text("把小贴放在小斑点旁边，等检查项都亮绿灯再拍。每次尽量用相近的光线和姿势。",
                Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
internal fun BanlanSaved(
    spot: Lesion?, record: CaptureRecord?, loading: Boolean, onBack: () -> Unit,
    onHome: () -> Unit,
    onRetake: (replacePhoto: Boolean) -> Unit, onFootprints: () -> Unit,
    onExportForDoctor: () -> Unit, exportEnabled: Boolean,
) {
    val spotLabel = spot?.let { "${it.note.ifBlank { it.bodySite }} · ${it.bodySite}" }
    val measured = record?.isBanlanMeasured() == true
    val replacePhoto = record != null && !record.isStandardClinicCapture()
    val needsCare = remember(record?.metadataJson) { record?.let(::banlanRecordTags).orEmpty().any { it in BANLAN_FEELINGS } }
    val savedReason = remember(record) { record?.banlanRecordedAppearanceReason() }
    val legacyIssue by produceState<BanlanAppearanceReason?>(null, record?.imagePath, savedReason, measured) {
        value = null
        if (record != null && !measured && savedReason == null &&
            record.source in setOf("CAMERA", "CAMERA_LIVE")) {
            value = withContext(Dispatchers.IO) {
                val preview = loadReferencePreview(record.imagePath, null) ?: return@withContext null
                try { banlanPhotoQualityIssue(inspectImageQuality(preview.bitmap)) }
                finally { preview.bitmap.recycle() }
            }
        }
    }
    BanlanPage("拍摄记录", onBack = onBack, fixedTitle = true, subtitle = spotLabel, footer = {
        if (!loading && record != null) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            BanlanButton(if (replacePhoto) "重拍这张" else "再拍一张") { onRetake(replacePhoto) }
            if (replacePhoto) Text("保存新照片后会替换这一张。", style = MaterialTheme.typography.bodySmall)
        }
    }) {
        when {
            loading -> item { BanlanLoading() }
            record == null -> item { Text("找不到这次拍摄。") }
            else -> {
                item { Text(record.banlanSourceLabel(), style = MaterialTheme.typography.bodySmall) }
                item {
                    Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.medium) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("已保存在这台手机", style = MaterialTheme.typography.titleMedium)
                            BanlanCaptureSummary(record, showCareSuggestion = false)
                            if (!measured) Text(
                                (savedReason ?: legacyIssue ?: BanlanAppearanceReason.UNAVAILABLE).guidance,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
                if (needsCare) item {
                    OutlinedCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp)) {
                            BanlanCareSuggestion(onExportForDoctor = onExportForDoctor, exportEnabled = exportEnabled)
                        }
                    }
                }
                item { BanlanPhotoPreview(record.imagePath, "这次拍摄的照片") }
                if (measured) item {
                    var details by rememberSaveable(record.id) { mutableStateOf(false) }
                    TextButton(onClick = { details = !details }) { Text(if (details) "收起测量详情" else "测量详情") }
                    if (details) {
                        val data = record.banlanDetails()
                        Text("小贴批次：${data?.get("banlanPatchBatch")?.asString ?: "未登记"}")
                        Text("标定版本：${data?.get("calibrationVersion")?.asString ?: "未记录"}")
                        Text("算法版本：${record.analysis?.algorithmVersion ?: "未记录"}")
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        TextButton(onClick = onFootprints) { Text("查看足迹") }
                        TextButton(onClick = onHome) { Text("回首页") }
                    }
                }
            }
        }
    }
}

private val BANLAN_FEELINGS = setOf("疼痛", "渗液", "短期内迅速变大")

private fun banlanRecordTags(record: CaptureRecord): List<String> =
    record.banlanDetails()?.get("banlanTag")
        ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
        ?.split('、')?.filter(String::isNotBlank).orEmpty()

private fun CaptureRecord.banlanRecordedAppearanceReason(): BanlanAppearanceReason? {
    val stored = banlanDetails()?.get("banlanAppearanceReason")
        ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
    return BanlanAppearanceReason.entries.firstOrNull { it.name == stored } ?: when {
        source in setOf("ALBUM_IMPORT", "GALLERY") || deviceModel.startsWith("相册导入") -> BanlanAppearanceReason.ALBUM
        ReferenceCaptureReason.fromQualityNote(qualityNote) == ReferenceCaptureReason.NO_STICKER -> BanlanAppearanceReason.STICKER
        ReferenceCaptureReason.fromQualityNote(qualityNote) == ReferenceCaptureReason.CANNOT_ALIGN -> BanlanAppearanceReason.ALIGNMENT
        else -> null
    }
}

@Composable
internal fun BanlanCaptureSummary(record: CaptureRecord, showCareSuggestion: Boolean = true) {
    val analysis = record.analysis?.takeIf { record.isBanlanMeasured() }
    val labels = remember(record.metadataJson) { banlanRecordTags(record) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(if (analysis == null) "只记下样子" else "已测量", style = MaterialTheme.typography.titleMedium)
        if (analysis != null) {
            val areaMm2 = checkNotNull(analysis.areaMm2)
            Text("大小（平面，约 ${banlanArea(areaMm2)}）")
            analysis.colorDifference?.takeIf { it.isFinite() && it >= 0.0 }?.let {
                Text("ΔE*ab ${banlanNumber(it)}（无量纲）")
                Text(BANLAN_COLOR_REFERENCE, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (analysis == null && showCareSuggestion) Text("只保存外观，不计算大小。", style = MaterialTheme.typography.bodySmall)
        if (labels.isNotEmpty()) {
            val life = labels.filterNot { it in BANLAN_FEELINGS }
            val selectedFeelings = labels.filter { it in BANLAN_FEELINGS }
            if (life.isNotEmpty()) Text("生活记录 · ${life.joinToString("、")}", style = MaterialTheme.typography.bodySmall)
            if (selectedFeelings.isNotEmpty()) {
                Text("我的感受 · ${selectedFeelings.joinToString("、")}", style = MaterialTheme.typography.bodySmall)
                if (showCareSuggestion) BanlanCareSuggestion()
            }
        }
    }
}

/** 拍摄和记录共用同一提示，入口给出就诊时可以准备的资料。 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun BanlanCareSuggestion(onExportForDoctor: (() -> Unit)? = null, exportEnabled: Boolean = true) {
    var showHelp by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("这些感受值得找医生看看。", style = MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { showHelp = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text("了解怎么去看") }
            if (onExportForDoctor != null) OutlinedButton(
                onClick = onExportForDoctor, enabled = exportEnabled, modifier = Modifier.heightIn(min = 48.dp),
            ) { Text("生成给医生看的手账") }
        }
    }
    if (showHelp) AlertDialog(
        onDismissRequest = { showHelp = false },
        title = { Text("了解怎么去看") },
        text = { Text("可以通过常用的医院挂号方式预约皮肤科。就诊时可带上拍摄记录，告诉医生这些感受从什么时候开始、后来有什么变化。") },
        confirmButton = { TextButton(onClick = { showHelp = false }) { Text("知道了") } },
    )
}

@Composable
internal fun BanlanDraftLink(spot: Lesion, draft: CaptureDraftEntity, number: Int, onClick: () -> Unit) {
    OutlinedCard(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            BanlanPhoto(draft.imagePath, Modifier.size(56.dp), "草稿照片", crop = true)
            Column {
                Text("${spot.note.ifBlank { spot.bodySite }} · ${spot.bodySite}", style = MaterialTheme.typography.titleMedium)
                Text("草稿 $number · ${banlanMeasurementDate(draft.capturedAt)}", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
internal fun BanlanPage(
    title: String, onBack: (() -> Unit)? = null, lead: (@Composable () -> Unit)? = null,
    fixedTitle: Boolean = false, footer: (@Composable () -> Unit)? = null, subtitle: String? = null,
    masthead: (@Composable () -> Unit)? = null,
    content: LazyListScope.() -> Unit,
) {
    val header: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (onBack != null) IconButton(onClick = onBack) {
                AppGlyph(Glyph.BACK, Modifier.semantics { contentDescription = "返回" })
            }
            if (lead != null) lead()
            Column(Modifier.weight(1f)) {
                Text(title, Modifier.semantics { heading() },
                    style = if (masthead != null) MaterialTheme.typography.displaySmall else MaterialTheme.typography.headlineMedium)
                if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        if (fixedTitle) Box(Modifier.fillMaxWidth().padding(start = 20.dp, top = 16.dp, end = 20.dp)) { header() }
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = if (fixedTitle) 12.dp else 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (!fixedTitle) item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    masthead?.invoke()
                    header()
                }
            }
            content()
        }
        if (footer != null) Surface {
            Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) { footer() }
        }
    }
}

@Composable
internal fun BanlanButton(label: String, onClick: () -> Unit) {
    Button(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        shape = MaterialTheme.shapes.medium) { Text(label) }
}

@Composable
internal fun BanlanLoading() {
    CircularProgressIndicator(Modifier.size(28.dp))
}

@Composable
internal fun BanlanPhoto(path: String, modifier: Modifier, description: String?, crop: Boolean = false) {
    val photo by produceState<Pair<Boolean, Bitmap?>>(false to null, path, crop) {
        value = false to null
        val bitmap = withContext(Dispatchers.IO) {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, bounds)
                val targetSize = if (crop) 256 else 960
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= targetSize) sample *= 2
                val bitmap = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
                    ?: return@runCatching null
                var oriented: Bitmap? = null
                try {
                    val matrix = referenceOrientationMatrix(path)
                    val result = if (matrix.isIdentity) bitmap
                        else Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
                    oriented = result
                    result
                } finally {
                    if (oriented !== bitmap) bitmap.recycle()
                }
            }.getOrNull()
        }
        value = true to bitmap
    }
    Surface(modifier, color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.medium) {
        Box(contentAlignment = Alignment.Center) {
            val (finished, bitmap) = photo
            if (bitmap != null) {
                Image(bitmap.asImageBitmap(), description, Modifier.fillMaxSize(), contentScale = if (crop) ContentScale.Crop else ContentScale.Fit)
            } else if (!crop) {
                if (finished) Text("照片暂不可用") else BanlanLoading()
            } else {
                AppGlyph(Glyph.TARGET)
            }
        }
    }
}

internal fun banlanDate(time: Long): String {
    val date = java.time.Instant.ofEpochMilli(time).atZone(java.time.ZoneId.systemDefault())
    val today = LocalDate.now()
    return when (date.toLocalDate()) {
        today -> "今天 " + date.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
        today.minusDays(1) -> "昨天 " + date.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
        else -> date.format(java.time.format.DateTimeFormatter.ofPattern(if (date.year == today.year) "M 月 d 日" else "yyyy 年 M 月 d 日"))
    }
}

internal fun banlanNumber(value: Double): String = NumberFormat.getNumberInstance(Locale.SIMPLIFIED_CHINESE).apply {
    maximumFractionDigits = 2
}.format(value)

/** 比较和草稿保留每一天的分钟，避免同日多张记录难以辨认。 */
internal fun banlanMeasurementDate(time: Long): String =
    java.time.format.DateTimeFormatter.ofPattern("M 月 d 日 HH:mm", Locale.SIMPLIFIED_CHINESE)
        .withZone(java.time.ZoneId.systemDefault()).format(java.time.Instant.ofEpochMilli(time))

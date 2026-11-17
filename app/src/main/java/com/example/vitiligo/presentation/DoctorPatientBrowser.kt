package com.example.vitiligo.presentation

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.data.local.ClinicPlan
import com.example.vitiligo.data.remote.ApiExecutor
import com.example.vitiligo.data.remote.BackendException
import com.example.vitiligo.data.sync.P0Service
import com.example.vitiligo.data.sync.PatientWorkspace
import com.example.vitiligo.domain.auth.AccountRole
import com.example.vitiligo.domain.model.AREA_CHANGE_ATTENTION_PERCENT
import com.example.vitiligo.domain.model.Patient
import com.example.vitiligo.domain.model.formatClinicArea
import com.example.vitiligo.presentation.components.AppGlyph
import com.example.vitiligo.presentation.components.ClinicStatusTone
import com.example.vitiligo.presentation.components.Glyph
import com.example.vitiligo.presentation.components.PageHeading
import com.example.vitiligo.presentation.components.StatusPill
import java.io.File
import java.time.Duration
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/** 由首页导航承接本机随访、档案、草稿及可选的门诊入口。 */
data class DoctorWorkbenchActions(
    val onOpenPatient: (String) -> Unit,
    val onManagePatients: () -> Unit,
    val onDrafts: () -> Unit,
    val onCalibrationTarget: (() -> Unit)? = null,
    val onScanPatient: (() -> Unit)? = null,
    val onSync: (() -> Unit)? = null,
    val onQuickCapture: ((String) -> Unit)? = null,
)

/** 医生全库只读入口；不用患者工作区，避免把跨账号资料同步到本机数据库。 */
@Composable
fun DoctorPatientBrowser(onBack: () -> Unit) = DoctorPatientBrowserEntry(onBack, workbench = null)

/** 医生工作台入口；首页可省略返回动作。 */
@Composable
fun DoctorPatientBrowser(onBack: (() -> Unit)?, workbench: DoctorWorkbenchActions) =
    DoctorPatientBrowserEntry(onBack, workbench)

@Composable
internal fun PatientOnlineCases(onBack: () -> Unit, onLocalCases: () -> Unit, onQuickCapture: ((String) -> Unit)?) =
    DoctorPatientBrowserEntry(onBack, workbench = null, onLocalCases = onLocalCases, onQuickCapture = onQuickCapture)

/** 按会话隔离本机工作区、在线请求及浏览状态。 */
@Composable
private fun DoctorPatientBrowserEntry(
    onBack: (() -> Unit)?, workbench: DoctorWorkbenchActions?, onLocalCases: (() -> Unit)? = null,
    onQuickCapture: ((String) -> Unit)? = null,
) {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    val session by app.auth.session.collectAsStateWithLifecycle()
    val active = session
    if (active == null || (workbench == null && (active.offline || active.profile.role != AccountRole.HOSPITAL_STAFF))) {
        if (onBack != null) BackHandler(onBack = onBack)
        Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (workbench == null) {
                PageHeading("医生患者浏览", "在线只读", onBack)
                Text("此页面仅供在线登录的医院医生使用。请返回并核对登录状态。")
            } else {
                PageHeading("今日随访", "本机病例", onBack)
                Text("请重新登录以查看当前档案。")
            }
        }
        return
    }
    // 会话或权限改变即移除整个子树，包括列表、筛选和图片弹窗。
    key(active.sessionId, active.profile.id, active.profile.role, active.offline) {
        val sessionId = active.sessionId
        val offline = active.offline
        val profileId = active.profile.id
        val api = remember(app) { if (workbench != null || offline) null else app.auth.boundToSession(sessionId) }
        val sessionIsCurrent = remember(app) { {
            val current = app.auth.session.value
            current != null && current.sessionId == sessionId && current.offline == offline &&
                current.profile.id == profileId && current.profile.role == active.profile.role
        } }
        val workspace = if (workbench != null || onQuickCapture != null) remember(app) {
            app.workspace.takeIf { sessionIsCurrent() }
        } else null
        val canCaptureOnline: (DoctorBrowserRow, String) -> Boolean = { patient, scope ->
            sessionIsCurrent() && canQuickCaptureOnlineCase(app.auth.session.value?.profile?.permissions.orEmpty(),
                profileId, patient.attendingDoctorId, scope)
        }
        DoctorPatientBrowserContent(api, sessionIsCurrent, onBack, workbench, workspace,
            onLocalCases, onQuickCapture, canCaptureOnline)
    }
}

/** 工作台仅显示本机病例，在线目录复用分页、逐层返回及图片预览。 */
@Composable
private fun DoctorPatientBrowserContent(
    api: ApiExecutor?,
    sessionIsCurrent: () -> Boolean,
    onBack: (() -> Unit)?,
    workbench: DoctorWorkbenchActions?,
    patientWorkspace: PatientWorkspace?,
    onLocalCases: (() -> Unit)?,
    onQuickCapture: ((String) -> Unit)?,
    canCaptureOnline: (DoctorBrowserRow, String) -> Boolean,
) {
    val workspace = patientWorkspace.takeIf { workbench != null }
    val scope = rememberCoroutineScope()
    val defaultScope = if (workbench == null) "all" else "mine"
    val controller = remember(api, defaultScope) {
        api?.takeIf { workbench == null }?.let { DoctorBrowserController(P0Service(it), scope, sessionIsCurrent = sessionIsCurrent) }
    }
    val state = controller?.state?.collectAsStateWithLifecycle()?.value ?: DoctorBrowserState(scope = defaultScope)
    var query by rememberSaveable { mutableStateOf("") }
    var directoryScope by rememberSaveable { mutableStateOf("all") }
    val patientScope = if (workbench == null) directoryScope else defaultScope
    var preview by remember { mutableStateOf<DoctorBrowserRow?>(null) }
    val back: () -> Unit = {
        if (preview != null) preview = null
        else if (controller?.back() != true && onBack != null) {
            controller?.close()
            onBack()
        }
    }
    val isPatientList = state.level == DoctorBrowserLevel.PATIENTS
    val backAction = back.takeIf { !isPatientList || onBack != null }
    BackHandler(enabled = backAction != null, onBack = back)
    DisposableEffect(controller) { onDispose { controller?.close() } }
    LaunchedEffect(controller) { controller?.search(query, patientScope) }
    // 输入立即筛选本机档案，同时撤销上一条在线请求。
    val search: () -> Unit = {
        preview = null
        controller?.search(query, patientScope)
    }

    var localReadFailed by remember { mutableStateOf(false) }
    val allPatients = remember(workspace) {
        workspace?.patients?.observeAll()?.catch { localReadFailed = true }
    }?.collectAsStateWithLifecycle(initialValue = null)?.value
    val archived = remember(workspace) {
        workspace?.database?.patients()?.observeArchivedPatientIds()
    }?.collectAsStateWithLifecycle(initialValue = null)?.value
    val localPatients = remember(allPatients, archived) {
        if (archived == null) null else {
            val excluded = archived.toHashSet()
            allPatients?.filterNot { it.id in excluded }
        }
    }
    val lastCaptures = remember(workspace) {
        workspace?.database?.captures()?.observePatientLastCapture()
            ?.map { rows -> rows.associate { it.patientId to it.capturedAt } }?.catch { emit(emptyMap()) }
    }?.collectAsStateWithLifecycle(initialValue = emptyMap())?.value.orEmpty()
    var plansReadFailed by remember { mutableStateOf(false) }
    val plans = remember(workspace) {
        workspace?.clinic?.observePlans()?.catch { plansReadFailed = true }
    }?.collectAsStateWithLifecycle(initialValue = null)?.value
    var measurementsReadFailed by remember { mutableStateOf(false) }
    val lesionsByPatient = remember(workspace) {
        workspace?.database?.captures()?.observeWorkbenchLesionCaptures()
            ?.map(::doctorWorkbenchLesions)?.flowOn(Dispatchers.Default)?.catch { measurementsReadFailed = true }
    }?.collectAsStateWithLifecycle(initialValue = null)?.value
    val draftCount = remember(workspace) {
        workspace?.drafts?.observeAll()?.map { it.size }?.catch { /* 草稿入口仍可打开。 */ }
    }?.collectAsStateWithLifecycle(initialValue = null)?.value
    val preferences = LocalContext.current.getSharedPreferences("clinic_onboarding", android.content.Context.MODE_PRIVATE)
    var showGuide by remember { mutableStateOf(!preferences.getBoolean("calibration_guide_seen", false)) }
    val actions = if (isPatientList) workbench else null
    val searchIndex by produceState<List<PatientListEntry>>(emptyList(), localPatients) {
        value = withContext(Dispatchers.Default) { localPatients.orEmpty().buildSearchIndex() }
    }
    val cases = remember(localPatients, searchIndex, query) {
        val text = query.trim()
        if (text.isEmpty()) localPatients else localPatients?.let {
            val normalized = normalizePatientQuery(text)
            searchIndex.filter { it.matches(text, normalized) }.map { it.patient }
        }
    }
    var selectedSite by rememberSaveable { mutableStateOf<String?>(null) }
    var areaFilter by rememberSaveable { mutableStateOf(DoctorAreaFilter.ANY) }
    val filterActive = selectedSite != null || areaFilter != DoctorAreaFilter.ANY
    val ownedMatches = remember(cases, lesionsByPatient, selectedSite, areaFilter) {
        cases.orEmpty().mapNotNull { patient ->
            val matchingLesions = lesionsByPatient?.get(patient.id).orEmpty().matchingDoctorLesions(selectedSite, areaFilter)
            if (filterActive && lesionsByPatient != null && matchingLesions.isEmpty()) null
            else patient to matchingLesions.largestDoctorAreaChange()
        }.toMap()
    }
    val ownedSites = remember(lesionsByPatient) {
        lesionsByPatient?.values.orEmpty().asSequence().flatten().map { it.site }.distinct().sorted().toList()
    }
    val today = if (actions != null) remember { doctorWorkbenchDays() }
        .collectAsStateWithLifecycle(initialValue = LocalDate.now(doctorWorkbenchZone)).value else null
    val sections = remember(ownedMatches, plans, today) {
        if (plans != null && today != null) {
            val evidence = ownedMatches.mapKeys { it.key.id }
            doctorFollowUpSections(ownedMatches.keys.toList(), plans, today)
                .mapValues { (_, cases) -> cases.prioritizeDoctorAttention(evidence) }
        } else emptyMap()
    }
    val todayStats = remember(localPatients, plans, today) {
        if (localPatients != null && plans != null && today != null) doctorTodayStats(localPatients, plans, today) else null
    }
    val primarySections = listOf(DoctorFollowUpSection.TODAY, DoctorFollowUpSection.OVERDUE, DoctorFollowUpSection.COMPLETED)
    val openLocal: (String) -> Unit = { id ->
        if (actions != null && sessionIsCurrent()) actions.onOpenPatient(id)
    }
    val onlineCapturePatient = state.patient?.takeIf {
        onQuickCapture != null && state.level == DoctorBrowserLevel.LESIONS && canCaptureOnline(it, state.scope)
    }
    val onlineCaptureLesions = if (onlineCapturePatient != null && patientWorkspace != null) {
        rememberOnlineCaptureLesions(patientWorkspace, onlineCapturePatient.id)
    } else emptySet()
    val title = when (state.level) {
        DoctorBrowserLevel.PATIENTS -> when {
            workbench != null -> "今日随访"
            onLocalCases != null -> "患者档案"
            else -> "医生患者浏览"
        }
        DoctorBrowserLevel.LESIONS -> "患者病灶"
        DoctorBrowserLevel.CAPTURES -> "采集历史"
    }
    val subtitle = when {
        actions != null -> today?.let { "本机病例 · ${it.monthValue}月${it.dayOfMonth}日" } ?: "本机病例"
        else -> "在线病例"
    }
    // 每个层级使用新的滚动状态；搜索输入不重建文本框，以保留键盘焦点。
    key(state.level, state.patient?.id, state.lesion?.id) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { PageHeading(title, subtitle, backAction) }
                    actions?.onSync?.let { onSync -> TodaySyncStatus(onClick = { if (sessionIsCurrent()) onSync() }) }
                }
            }
            if (todayStats != null) item { TodaySummary(todayStats) }
            if (actions != null && (draftCount ?: 0) > 0) item(key = "today-drafts") {
                OutlinedCard(Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text("未完成拍摄 · $draftCount 份", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        TextButton(onClick = { if (sessionIsCurrent()) actions.onDrafts() }) { Text("查看草稿") }
                    }
                }
            }
            if (isPatientList) {
                if (onLocalCases != null) item { PatientCaseScopeTabs(online = true, onSelect = { if (!it) onLocalCases() }) }
                if (actions == null) item {
                    DoctorPatientScope(patientScope) {
                        directoryScope = it
                        controller?.search(query, it)
                    }
                }
                item {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it.take(128); search() },
                        singleLine = true,
                        label = { Text(if (actions == null) "按患者姓名搜索" else "搜索患者") },
                        placeholder = if (actions != null) { { Text("搜索姓名、尾号或编号", maxLines = 1, overflow = TextOverflow.Ellipsis) } } else null,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            } else {
                item {
                    val patient = requireNotNull(state.patient)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        patient.profile?.let { profile ->
                            PatientCardHeading(patient.title, profile)
                            PatientCardFacts(profile, state.completeLesionCount)
                        }
                        state.lesion?.let { Text("病灶：${it.title}", style = MaterialTheme.typography.bodyMedium) }
                    }
                }
            }
            if (actions != null) {
                item {
                    DoctorOwnedCaseFilters(ownedSites, selectedSite, { selectedSite = it }, areaFilter, { areaFilter = it },
                        enabled = lesionsByPatient != null)
                }
                if (measurementsReadFailed) item { Text("本机部位和面积变化读取失败。", color = MaterialTheme.colorScheme.error) }
                if (plansReadFailed) item { Text("随访排期读取失败。", color = MaterialTheme.colorScheme.error) }
                when {
                    localReadFailed -> item { Text("本机病例读取失败。", color = MaterialTheme.colorScheme.error) }
                    cases == null -> item { Text("正在读取本机病例…") }
                    plans != null && query.isBlank() && !filterActive && primarySections.none { sections[it].orEmpty().isNotEmpty() } -> item {
                        com.example.vitiligo.presentation.components.EmptyState(
                            "今日暂无计划随访", "可从患者列表开始。")
                    }
                    ownedMatches.isEmpty() -> item {
                        Text("没有匹配的病例。")
                    }
                }
                if (plans != null && ownedMatches.isNotEmpty()) {
                    val displayed = if (query.isNotBlank() || filterActive) DoctorFollowUpSection.entries else primarySections
                    val (attention, regular) = displayed.flatMap { section ->
                        sections[section].orEmpty().map { section to it }
                    }.partition { (_, case) -> ownedMatches[case.patient]?.change?.needsAttention == true }
                    fun LazyListScope.caseCards(cases: List<Pair<DoctorFollowUpSection, DoctorFollowUpCase>>) {
                        items(cases, key = { (_, case) -> "local:${case.patient.id}" }) { (section, case) ->
                            val patient = case.patient
                            val patientLesions = lesionsByPatient?.get(patient.id)
                            DoctorWorkbenchLocalCard(patient, lastCaptures[patient.id], case.plan, section, ownedMatches[patient],
                                lesionsByPatient?.let { patientLesions.orEmpty().size }, today, onOpen = { openLocal(patient.id) }, onCapture = {
                                    val only = patientLesions?.singleOrNull()
                                    if (only != null && actions.onQuickCapture != null && sessionIsCurrent()) actions.onQuickCapture(only.id)
                                    else openLocal(patient.id)
                                })
                        }
                    }
                    if (attention.isNotEmpty()) {
                        item { Text("需关注病例 · ${attention.size}", style = MaterialTheme.typography.titleMedium) }
                        caseCards(attention)
                    }
                    regular.groupBy { (section, _) -> section }.forEach { (section, sectionCases) ->
                        if (sectionCases.isNotEmpty()) item {
                            Text("${section.title} · ${sectionCases.size}", style = MaterialTheme.typography.titleMedium)
                        }
                        caseCards(sectionCases)
                    }
                } else if (plans == null && !plansReadFailed && cases != null) {
                    item { Text("正在读取随访排期…") }
                }
                if (showGuide && actions.onCalibrationTarget != null) item {
                    OutlinedCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("首次拍摄准备", style = MaterialTheme.typography.titleMedium)
                            Text("打印标定贴，拍摄时将它与病灶放在同一平面。", style = MaterialTheme.typography.bodyMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = actions.onCalibrationTarget) { Text("查看拍摄指导") }
                                TextButton(onClick = {
                                    preferences.edit().putBoolean("calibration_guide_seen", true).apply()
                                    showGuide = false
                                }) { Text("知道了") }
                            }
                        }
                    }
                }
                item { DoctorWorkbenchShortcuts(actions, draftCount == null, !showGuide, sessionIsCurrent) }
            }
            if (controller == null) return@LazyColumn
            item { TextButton(onClick = { controller.refresh() }, enabled = !state.loading) { Text("从头刷新") } }
            if (state.loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()); Text("正在读取…") }
            state.error?.let { message -> item {
                Text(message, color = MaterialTheme.colorScheme.error)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { if (state.cursorExpired) controller.refresh() else controller.retry() }) {
                        Text(if (state.cursorExpired) "从头刷新" else "重试")
                    }
                    if (backAction != null) TextButton(onClick = backAction) { Text("返回") }
                }
            } }
            if (!state.loading && state.error == null && state.rows.isEmpty()) item {
                Text(when (state.level) {
                    DoctorBrowserLevel.PATIENTS -> "暂无符合条件的患者。"
                    DoctorBrowserLevel.LESIONS -> "此患者暂无病灶记录。"
                    DoctorBrowserLevel.CAPTURES -> "此病灶暂无采集记录。"
                })
            }
            items(state.rows, key = { "online:${it.id}" }) { row ->
                OutlinedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val profile = row.profile
                        if (profile != null) {
                            PatientCardHeading(row.title, profile)
                            PatientCardFacts(profile)
                        } else {
                            Text(row.title, style = MaterialTheme.typography.titleMedium)
                            if (row.detail.isNotEmpty()) Text(row.detail, style = MaterialTheme.typography.bodySmall)
                        }
                        if (state.level == DoctorBrowserLevel.CAPTURES) {
                            if (row.fileId != null) TextButton(onClick = { preview = row }, enabled = !state.loading) { Text("预览图片") }
                            else Text("无可预览图片")
                        } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { controller.open(row) }, enabled = !state.loading) {
                                Text(if (isPatientList) "查看病灶" else "查看采集历史")
                            }
                            if (onlineCapturePatient != null && row.id in onlineCaptureLesions) {
                                TextButton(onClick = {
                                    if (canCaptureOnline(onlineCapturePatient, state.scope)) onQuickCapture?.invoke(row.id)
                                }, enabled = !state.loading && state.error == null) { Text("拍摄") }
                            }
                        }
                    }
                }
            }
            if (state.next != null && state.error == null) item {
                OutlinedButton(onClick = { controller.more() }, enabled = !state.loading, modifier = Modifier.fillMaxWidth()) { Text("加载更多") }
            }
        }
    }
    if (api != null) preview?.let { row ->
        DoctorImagePreview(api, requireNotNull(row.fileId), row.title, sessionIsCurrent) { preview = null }
    }
}

/** 在线病例只允许从当前工作区已同步且未归档的病灶进入采集。 */
@Composable
private fun rememberOnlineCaptureLesions(workspace: PatientWorkspace, patientId: String): Set<String> = key(workspace, patientId) {
    val available = remember {
        combine(workspace.database.patients().observeArchivedPatientIds(), workspace.database.lesions().observeForPatient(patientId)) { archived, lesions ->
            if (patientId in archived) emptySet() else lesions.mapTo(hashSetOf()) { it.id }
        }.catch { emit(emptySet()) }
    }
    available.collectAsStateWithLifecycle(initialValue = emptySet()).value
}

/** 独立在线目录可切换查阅范围。 */
@Composable
private fun DoctorPatientScope(selected: String, onSelect: (String) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        SegmentedButton(selected = selected == "all", onClick = { if (selected != "all") onSelect("all") },
            shape = SegmentedButtonDefaults.itemShape(0, 2)) { Text("全部") }
        SegmentedButton(selected = selected == "mine", onClick = { if (selected != "mine") onSelect("mine") },
            shape = SegmentedButtonDefaults.itemShape(1, 2)) { Text("我主治") }
    }
}

/** 今日概况独立于当前检索条件；逾期患者单独计数。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TodaySummary(stats: DoctorTodayStats) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("今日预约完成 ${stats.completedOfScheduledToday} / ${stats.scheduledToday}", style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                StatusPill("待随访 ${stats.waitingToday + stats.pendingOverdue} · 含逾期 ${stats.pendingOverdue}", ClinicStatusTone.WAITING)
                StatusPill("今日已完成 ${stats.completedToday}", ClinicStatusTone.DONE)
            }
            if (stats.overdueCompletedToday > 0) {
                Text("今日已完成含 ${stats.overdueCompletedToday} 位逾期补做", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** 其他工作区操作保留在随访列表之后。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DoctorWorkbenchShortcuts(
    actions: DoctorWorkbenchActions, draftsUnavailable: Boolean, includeCalibration: Boolean, sessionIsCurrent: () -> Boolean,
) {
    val secondary = buildList {
        actions.onScanPatient?.let { add("扫码查找患者" to it) }
        if (draftsUnavailable) add("查看草稿" to actions.onDrafts)
        if (includeCalibration) actions.onCalibrationTarget?.let { add("标定贴" to it) }
    }
    var expanded by remember { mutableStateOf(false) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { if (sessionIsCurrent()) actions.onManagePatients() }) { Text("打开患者列表") }
        if (secondary.isNotEmpty()) Box {
            TextButton(onClick = { expanded = true }) { Text("更多工具 ▾") }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                secondary.forEach { (label, action) ->
                    DropdownMenuItem(text = { Text(label) }, onClick = {
                        expanded = false
                        if (sessionIsCurrent()) action()
                    })
                }
            }
        }
    }
}

/** 只筛选本机病例；筛选说明明确基线和阈值单位。 */
@Composable
private fun DoctorOwnedCaseFilters(
    sites: List<String>, selectedSite: String?, onSite: (String?) -> Unit,
    area: DoctorAreaFilter, onArea: (DoctorAreaFilter) -> Unit, enabled: Boolean,
) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (sites.isNotEmpty()) Box {
            var expanded by remember { mutableStateOf(false) }
            FilterChip(selected = selectedSite != null, onClick = { expanded = true }, enabled = enabled,
                label = { Text(selectedSite ?: "全部部位", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                modifier = Modifier.widthIn(max = 140.dp), trailingIcon = { Text("▾") })
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                (listOf(null) + sites).forEach { site ->
                    DropdownMenuItem(text = { Text(site ?: "全部部位") }, onClick = { expanded = false; onSite(site) })
                }
            }
        }
        DoctorAreaFilter.entries.forEach { option ->
            FilterChip(selected = area == option, onClick = { onArea(option) }, enabled = enabled,
                label = { Text(option.title) })
        }
    }
}

/** 按上海午夜刷新归类，前台长时间打开时也会切到新的一天。 */
private fun doctorWorkbenchDays() = flow {
    while (currentCoroutineContext().isActive) {
        val now = ZonedDateTime.now(doctorWorkbenchZone)
        emit(now.toLocalDate())
        val midnight = now.toLocalDate().plusDays(1).atStartOfDay(doctorWorkbenchZone)
        delay(Duration.between(now, midnight).toMillis().coerceIn(1L, 60_000L))
    }
}

/** 可导航的本机病例卡片，展示排期及符合当前筛选的实际变化。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DoctorWorkbenchLocalCard(
    patient: Patient, lastCapture: Long?, plan: ClinicPlan?, section: DoctorFollowUpSection,
    lesion: DoctorWorkbenchLesion?, lesionCount: Int?, today: LocalDate?,
    onOpen: () -> Unit, onCapture: (() -> Unit)? = null,
) {
    val profile = patient.cardProfile(today ?: LocalDate.now(doctorWorkbenchZone))
    val lastVisit = plan?.completedAt ?: lastCapture
    val days = if (today != null && lastVisit != null) ChronoUnit.DAYS.between(doctorWorkbenchDate(lastVisit), today).coerceAtLeast(0) else null
    val status = when (section) {
        DoctorFollowUpSection.COMPLETED -> "本次已完成" to ClinicStatusTone.DONE
        DoctorFollowUpSection.OVERDUE -> (today?.let { patientFollowUpLabel(plan?.dueAt, it) } ?: "逾期") to ClinicStatusTone.OVERDUE
        DoctorFollowUpSection.TODAY -> PatientListFilter.DUE.label to ClinicStatusTone.WAITING
        else -> section.title to ClinicStatusTone.WAITING
    }
    OutlinedCard(onClick = onOpen, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 14.dp, top = 12.dp, end = 14.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PatientCardHeading(patient.name, profile)
            PatientCardFacts(profile, lesionCount)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                StatusPill(status.first, status.second)
                if (lesion?.change?.needsAttention == true) StatusPill("需关注", ClinicStatusTone.OVERDUE)
            }
            if (section == DoctorFollowUpSection.COMPLETED && plan?.completedAt != null) {
                Text("本次就诊 · ${doctorWorkbenchDateTime(plan.completedAt)}", style = MaterialTheme.typography.labelMedium)
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(when (days) { null -> "暂无随访"; 0L -> "上次随访 · 今天"; else -> "上次随访 · ${days} 天前" },
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (plan != null) Text("复诊日期 · ${doctorWorkbenchDateTime(plan.dueAt)}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            lesion?.change?.let { change ->
                val percent = String.format(Locale.SIMPLIFIED_CHINESE, "%+.1f%%", change.percent)
                Text("${lesion.site} · 面积 $percent（${formatClinicArea(change.deltaMm2, signed = true)}）",
                    style = MaterialTheme.typography.bodyMedium)
                if (change.needsAttention) {
                    Text("连续标准面积 ${formatClinicArea(change.baselineMm2)} → ${formatClinicArea(change.currentMm2)}",
                        style = MaterialTheme.typography.bodySmall)
                    Text("暂定提醒阈值 · 面积增大或缩小 ≥ ${AREA_CHANGE_ATTENTION_PERCENT.toInt()}%",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (onCapture != null && lesionCount != null && lesionCount > 0 && section != DoctorFollowUpSection.COMPLETED) {
                TextButton(onClick = onCapture, modifier = Modifier.align(Alignment.End)) {
                    AppGlyph(Glyph.CAMERA, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (lesionCount == 1) "拍摄" else "选择病灶")
                }
            }
        }
    }
}

/** 在弹窗内加载所选采集图片，显示读取状态并支持失败重试。 */
@Composable
private fun DoctorImagePreview(api: ApiExecutor, fileId: String, title: String, sessionIsCurrent: () -> Boolean, onClose: () -> Unit) {
    val cache = LocalContext.current.cacheDir
    var bitmap by remember(fileId) { mutableStateOf<Bitmap?>(null) }
    var error by remember(fileId) { mutableStateOf<String?>(null) }
    var attempt by remember(fileId) { mutableStateOf(0) }
    LaunchedEffect(api, fileId, attempt) {
        bitmap = null; error = null
        try {
            val loaded = loadDoctorPreview(api, fileId, cache, sessionIsCurrent)
            try {
                currentCoroutineContext().ensureActive()
                if (sessionIsCurrent()) bitmap = loaded
                else throw BackendException(401, "SESSION_EXPIRED")
            } catch (e: Exception) { loaded.recycle(); throw e }
            // 已显示的位图随弹窗状态释放，由 GC 回收，避免 recycle 与 Compose 绘制竞争。
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) { error = doctorBrowserError(e) }
    }
    Dialog(onDismissRequest = onClose) {
        Surface(shape = MaterialTheme.shapes.large) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                val image = bitmap
                if (image != null) Image(image.asImageBitmap(), contentDescription = "采集图片预览", contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp))
                else if (error == null) { CircularProgressIndicator(); Text("正在读取图片…") }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error); TextButton(onClick = { attempt++ }) { Text("重新获取图片") } }
                TextButton(onClick = onClose) { Text("关闭") }
            }
        }
    }
}

/** 签名地址仅作本次传输参数；临时文件在解码后立即删除，关闭/取消同样走 finally。 */
private const val DOCTOR_PREVIEW_MAX_BYTES = 100L * 1024 * 1024

/** 校验文件元数据后临时下载并采样解码，退出时清理临时资源。 */
private suspend fun loadDoctorPreview(api: ApiExecutor, fileId: String, cache: File, sessionIsCurrent: () -> Boolean): Bitmap {
    // 位图句柄留在调度边界外，IO 已完成但返回主线程时被取消，也能回收未展示的位图。
    var decoded: Bitmap? = null
    try {
        return withContext(Dispatchers.IO) {
            /** 下载与解码各阶段核对会话，账号变化时立即中断预览。 */
            fun checkSession() { if (!sessionIsCurrent()) throw BackendException(401, "SESSION_EXPIRED") }
            checkSession()
            val service = P0Service(api)
            val metadata = service.file(fileId)
            require(metadata.doctorText("state") == "READY")
            require(metadata.doctorText("mimeType")?.startsWith("image/") == true)
            val size = requireNotNull(metadata["sizeBytes"]?.asLong)
            require(size in 1L..DOCTOR_PREVIEW_MAX_BYTES)
            checkSession()
            val signed = service.downloadUrl(fileId)
            val url = requireNotNull(signed.doctorText("url"))
            checkSession()
            val temporary = File.createTempFile("doctor-preview-", ".image", cache)
            try {
                api.downloadSigned(url, temporary)
                currentCoroutineContext().ensureActive(); checkSession()
                require(temporary.length() in 1L..DOCTOR_PREVIEW_MAX_BYTES)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(temporary.absolutePath, bounds)
                val options = BitmapFactory.Options().apply {
                    inSampleSize = doctorPreviewSample(bounds.outWidth, bounds.outHeight)
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val image = requireNotNull(BitmapFactory.decodeFile(temporary.absolutePath, options))
                decoded = image
                currentCoroutineContext().ensureActive(); checkSession()
                image
            } finally {
                // 下载取消可能发生在任意挂起点，清理不受取消影响；文件名不包含业务标识。
                withContext(NonCancellable + Dispatchers.IO) { temporary.delete() }
            }
        }
    } catch (e: Exception) { decoded?.recycle(); throw e }
}

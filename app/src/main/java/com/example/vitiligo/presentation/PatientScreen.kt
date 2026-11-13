package com.example.vitiligo.presentation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.data.local.PatientDao
import com.example.vitiligo.data.local.PatientListStatus
import com.example.vitiligo.domain.auth.AccountRole
import com.example.vitiligo.domain.model.Patient
import com.example.vitiligo.domain.repository.PatientRepository
import com.example.vitiligo.presentation.components.*
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/** Search and manage patients in the current local workspace. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PatientScreen(
    onPatientSelected: (String) -> Unit,
    onBack: (() -> Unit)? = null,
    onScanPatient: (() -> Unit)? = null,
    initialFilter: PatientListFilter = PatientListFilter.ALL,
    onQuickCapture: ((String) -> Unit)? = null,
) {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    val session by app.auth.session.collectAsStateWithLifecycle()
    val workspace = app.workspace
    val workspaceKey = session?.sessionId ?: workspace.id
    val vm = viewModel<PatientViewModel>(key = "patient-list:$workspaceKey",
        factory = PatientViewModelFactory(workspace.patients, workspace.database.patients(), workspace.clinic::setPatientArchived))
    val rows by vm.list.collectAsStateWithLifecycle()
    val creation by vm.creation.collectAsStateWithLifecycle()
    val archiveOperation by vm.archiveOperation.collectAsStateWithLifecycle()
    var query by rememberSaveable(workspaceKey) { mutableStateOf("") }
    var filter by rememberSaveable(workspaceKey, initialFilter) { mutableStateOf(initialFilter) }
    var showArchived by rememberSaveable(workspaceKey) { mutableStateOf(false) }
    var creating by rememberSaveable(workspaceKey) { mutableStateOf(false) }
    var editingId by rememberSaveable(workspaceKey) { mutableStateOf<String?>(null) }
    var onlineCases by rememberSaveable(workspaceKey) { mutableStateOf(false) }
    val doctor = session?.let { !it.offline && it.profile.role == AccountRole.HOSPITAL_STAFF } == true
    if (onlineCases && doctor) {
        PatientOnlineCases(onBack = { onlineCases = false }, onLocalCases = { onlineCases = false }, onQuickCapture = onQuickCapture)
        return
    }
    BackHandler(enabled = showArchived) { showArchived = false }
    val lesionIdsFlow = remember(workspace) {
        val ids: Flow<Map<String, Set<String>>?> = workspace.database.captures().observeWorkbenchLesionCaptures().map { lesions ->
            lesions.groupBy({ it.patientId }, { it.lesionId }).mapValues { (_, ids) -> ids.toSet() }
        }
        ids.flowOn(Dispatchers.Default).catch { emit(null) }
    }
    val lesionIdsByPatient by lesionIdsFlow.collectAsStateWithLifecycle(initialValue = null)

    val busy = archiveOperation.saving || creation.saving
    val editing = rows.firstOrNull { it.first.patient.id == editingId }?.first?.patient
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(creation.completedId) {
        if (creation.completedId != null) {
            creating = false
            editingId = null
            vm.clearCreationFeedback()
            snackbar.showSnackbar("患者档案已保存")
        }
    }
    LaunchedEffect(archiveOperation.message) {
        archiveOperation.message?.let { snackbar.showSnackbar(it) }
    }
    if (creating || editing != null) {
        PatientFormDialog(editing, busy, creation.error, onDismiss = { creating = false; editingId = null },
            onSave = { values ->
                vm.createPatient(values.name, values.phone, values.gender, values.yearMonth, values.doctorId, editing,
                    hospitalChartNumber = values.hospitalChartNumber)
            })
    }

    val today = rememberPatientListToday()
    val visible = remember(rows, query, filter, today, showArchived) {
        val input = query.trim()
        val normalized = normalizePatientQuery(input)
        rows.filter { (entry, status) ->
            status.archived == showArchived && entry.matches(input, normalized) &&
                (showArchived || when (filter) {
                    PatientListFilter.ALL -> true
                    PatientListFilter.NEW_LESIONS -> status.hasNewLesions
                    else -> status.followUpFilter(today) == filter
                })
        }.sortedWith(patientListOrder(today))
    }
    var archiveMenu by remember { mutableStateOf(false) }
    var fabHeight by remember { mutableIntStateOf(0) }
    val fabClearance = with(LocalDensity.current) { maxOf(92.dp, fabHeight.toDp() + 32.dp) }
    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            if (!showArchived) ExtendedFloatingActionButton(
                text = { Text("新建患者") },
                icon = { AppGlyph(Glyph.PLUS, Modifier.size(20.dp)) },
                modifier = Modifier.onSizeChanged { fabHeight = it.height },
                onClick = {
                    if (!busy) {
                        vm.clearCreationFeedback()
                        creating = true
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 20.dp, bottom = if (showArchived) 20.dp else fabClearance),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                val count = rows.count { it.second.archived == showArchived }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        PageHeading(if (showArchived) "已归档患者" else "患者档案", "本机病例 · $count 位患者",
                            if (showArchived) ({ showArchived = false }) else onBack)
                    }
                    Box {
                        TextButton(onClick = { archiveMenu = true },
                            modifier = Modifier.semantics { contentDescription = "档案列表更多操作" }) {
                            Text("更多 ▾")
                        }
                        DropdownMenu(expanded = archiveMenu, onDismissRequest = { archiveMenu = false }) {
                            DropdownMenuItem(
                                text = { Text(if (showArchived) "返回患者列表" else "查看已归档患者") },
                                onClick = { archiveMenu = false; showArchived = !showArchived },
                            )
                        }
                    }
                }
            }
            if (doctor) item { PatientCaseScopeTabs(online = false, onSelect = { onlineCases = it }) }
            item {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(query, { query = it.take(128) }, singleLine = true,
                        placeholder = {
                            Text("姓名 / 病历号 / 编号 / 尾号", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        },
                        modifier = Modifier.weight(1f).semantics { contentDescription = "搜索患者" })
                    if (onScanPatient != null && !showArchived) {
                        OutlinedButton(onClick = onScanPatient, modifier = Modifier.fillMaxHeight()) { Text("扫码") }
                    }
                }
            }
            if (!showArchived) item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PatientListFilter.entries.forEach { option ->
                        FilterChip(selected = filter == option, onClick = { filter = option }, label = { Text(option.label) })
                    }
                }
            }
            if (visible.isEmpty()) item {
                when {
                    showArchived && query.isBlank() -> EmptyState("暂无归档患者", "可通过患者卡片的更多操作归档。")
                    rows.isEmpty() && query.isBlank() && filter == PatientListFilter.ALL ->
                        EmptyState("创建第一份患者档案", "点击“新建患者”，随后添加病灶开始采集。")
                    else -> EmptyState("没有匹配的患者", "请尝试其他关键词或更换筛选条件。")
                }
            }
            items(visible, key = { it.first.patient.id }) { (entry, status) ->
                val patient = entry.patient
                val lesions = lesionIdsByPatient?.let { it[patient.id].orEmpty() }
                val knownDoctor = patient.attendingDoctorName ?: session?.profile?.takeIf { it.id == patient.attendingDoctorId }?.displayName
                val open = { onPatientSelected(patient.id) }
                CompactPatientCard(
                    patient = patient,
                    systemNumber = entry.systemNumber,
                    attending = patientAttendingLabel(knownDoctor, patient.attendingDoctorUnavailable),
                    lesionCount = lesions?.size,
                    status = status,
                    today = today,
                    enabled = !busy,
                    onOpen = open,
                    onCapture = if (!status.archived && onQuickCapture != null && !lesions.isNullOrEmpty()) ({
                        val only = lesions.singleOrNull()
                        if (only != null) onQuickCapture(only) else open()
                    }) else null,
                    onEdit = { vm.clearCreationFeedback(); editingId = patient.id },
                    onToggleArchive = { vm.setArchived(patient.id, !status.archived) },
                )
            }
        }
    }
}

@Composable
internal fun PatientCaseScopeTabs(online: Boolean, onSelect: (Boolean) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        SegmentedButton(selected = !online, onClick = { if (online) onSelect(false) },
            shape = SegmentedButtonDefaults.itemShape(0, 2)) { Text("本机病例") }
        SegmentedButton(selected = online, onClick = { if (!online) onSelect(true) },
            shape = SegmentedButtonDefaults.itemShape(1, 2)) { Text("在线病例") }
    }
}

@Composable
internal fun PatientCardIdentifier(hospitalChartNumber: String?, systemNumber: String) {
    if (!hospitalChartNumber.isNullOrBlank()) {
        Text("医院病历号 $hospitalChartNumber", style = MaterialTheme.typography.labelLarge)
    } else {
        Text("系统编号 $systemNumber", style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CompactPatientCard(
    patient: Patient,
    systemNumber: String,
    attending: String?,
    lesionCount: Int?,
    status: PatientListStatus,
    today: LocalDate,
    enabled: Boolean,
    onOpen: () -> Unit,
    onCapture: (() -> Unit)?,
    onEdit: () -> Unit,
    onToggleArchive: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    OutlinedCard(onClick = onOpen, enabled = enabled, modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Row(Modifier.padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(patient.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                PatientCardIdentifier(patient.hospitalChartNumber, systemNumber)
                val facts = listOfNotNull(patientIdentitySummary(patient, today).takeIf { it.isNotEmpty() },
                    attending, lesionCount?.let { "$it 处病灶" })
                if (facts.isNotEmpty()) Text(facts.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("上次拍摄 · ${patientLastShotLabel(status.lastVisitAt, today)}", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (!status.archived) {
                    status.dueAt?.let {
                        Text("复诊日期 · ${patientDueDateLabel(it)}", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        status.followUpLabel(today)?.let {
                            StatusPill(it, if (status.followUpFilter(today) == PatientListFilter.OVERDUE) ClinicStatusTone.OVERDUE else ClinicStatusTone.WAITING)
                        }
                        if (status.hasNewLesions) StatusPill(PatientListFilter.NEW_LESIONS.label)
                    }
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Box {
                    TextButton(onClick = { menu = true }, enabled = enabled,
                        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics { contentDescription = "${patient.name}的更多操作" },
                        contentPadding = PaddingValues(horizontal = 8.dp)) {
                        Text("更多 ▾")
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("编辑患者") }, onClick = { menu = false; onEdit() })
                        DropdownMenuItem(text = { Text(if (status.archived) "恢复患者" else "归档患者") },
                            onClick = { menu = false; onToggleArchive() })
                    }
                }
                if (onCapture != null) {
                    val label = if (lesionCount == 1) "拍摄" else "选择病灶"
                    TextButton(onClick = onCapture, enabled = enabled, contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier.semantics { contentDescription = "${patient.name} · $label" }) {
                        Text(label)
                    }
                }
            }
        }
    }
}

private class PatientViewModelFactory(
    private val repository: PatientRepository,
    private val dao: PatientDao,
    private val archivePatient: suspend (String, Boolean) -> Unit,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = PatientViewModel(repository, dao, archivePatient) as T
}

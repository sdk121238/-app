/** 病灶管理：由 patientId 隔离列表，卡片上的采集与历史入口沿用真实业务路由。 */
package com.example.vitiligo.presentation

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.compose.ui.platform.LocalContext
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.data.local.LesionLastCapture
import com.example.vitiligo.domain.model.Lesion
import com.example.vitiligo.domain.model.formatClinicArea
import com.example.vitiligo.domain.model.lesionOrdinals
import com.example.vitiligo.presentation.components.*
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import java.util.UUID

/** 常用部位仅帮助填入文本，最后保存的仍是用户可编辑的 bodySite。 */
private val COMMON_BODY_SITES = listOf(
    "前额", "面颊", "颈侧",
    "前胸", "上背", "腹部", "腰侧",
    "上臂", "前臂", "手背", "手指",
    "大腿", "膝前", "小腿", "踝部", "足背",
)
internal val BODY_SITE_PRESETS = COMMON_BODY_SITES + listOf(
    "头皮", "眼周", "鼻周", "口周", "耳周", "下颌", "肩部", "腋下", "脐周", "臀部",
    "肘部", "手腕", "手掌", "指尖", "膝后", "脚跟", "足底", "足趾",
)

/** 提供常用部位快捷选择和自定义输入，将最终文本交给调用方。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BodySiteInput(value: String, onValueChange: (String) -> Unit, enabled: Boolean = true) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(value, { onValueChange(it.take(128)) }, enabled = enabled, singleLine = true,
            label = { Text("病灶部位") }, supportingText = { Text("可补充侧别和位置，例如左手背、右膝前") },
            modifier = Modifier.fillMaxWidth())
        TextButton(onClick = { expanded = !expanded }, enabled = enabled) { Text(if (expanded) "只看常用部位" else "更多部位") }
        if (expanded) DoctorBodySitePresets(value, onValueChange, enabled)
        else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            COMMON_BODY_SITES.forEach { site ->
                FilterChip(selected = value == site, onClick = { onValueChange(site) }, enabled = enabled, label = { Text(site) })
            }
        }
    }
}

class LesionViewModel(private val repository: com.example.vitiligo.domain.repository.LesionRepository, private val patientId: String) : androidx.lifecycle.ViewModel() {
    /** 订阅指定患者的病灶；新增记录成功后 Room 会自动刷新此列表。 */
    val lesions: StateFlow<List<Lesion>> = repository.observeForPatient(patientId).stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000), emptyList())
    private val creationState = MutableStateFlow(CreationUiState())
    val creation = creationState.asStateFlow()
    private var pendingLesion: Lesion? = null
    /** 沿用旧调用入口，将部位输入交给统一的病灶创建流程。 */
    fun add(bodySite: String) = create(bodySite)
    /** 旋转期间由 ViewModel 保持写入；失败重试复用同一 ID，避免重复病灶。 */
    fun create(bodySite: String) {
        if (bodySite.isBlank() || creationState.value.saving) return
        val lesion = pendingLesion?.copy(bodySite = bodySite.trim())
            ?: Lesion(UUID.randomUUID().toString(), patientId, bodySite.trim(), createdAt = System.currentTimeMillis())
        pendingLesion = lesion
        creationState.value = CreationUiState(saving = true)
        viewModelScope.launch {
            try {
                repository.save(lesion)
                pendingLesion = null
                creationState.value = CreationUiState(completedId = lesion.id)
            } catch (error: CancellationException) { throw error
            } catch (error: Exception) { creationState.value = CreationUiState(error = "创建失败：${error.message ?: "请重试"}") }
        }
    }
    /** 保存结束后清空创建反馈，避免下次弹窗沿用旧提示。 */
    fun clearCreationFeedback() {
        if (!creationState.value.saving) creationState.value = CreationUiState()
    }
}

/** 展示当前工作区的病灶、随访计划、标准测量及本机草稿。 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
fun PatientDetailScreen(
    patientId: String,
    onOpenCapture: (String) -> Unit,
    onOpenHistory: (String) -> Unit,
    onBack: (() -> Unit)? = null,
    onResumeDraft: ((String, String) -> Unit)? = null,
    doctorWorkflow: Boolean = false,
    onTimeline: (() -> Unit)? = null,
    onOpenLesionDrafts: ((String) -> Unit)? = null,
) {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    val workspace = app.workspace
    val vm = viewModel<LesionViewModel>(key = "${workspace.id}:$patientId", factory = LesionViewModelFactory(workspace.lesions, patientId))
    val observedLesions = vm.lesions.collectAsStateWithLifecycle().value
    val ordinals = remember(observedLesions) { lesionOrdinals(observedLesions) }
    val lesions = remember(observedLesions, ordinals) { observedLesions.sortedBy { ordinals.getValue(it.id) } }
    val creation by vm.creation.collectAsStateWithLifecycle()
    val patientFlow = remember(workspace, patientId) { workspace.patients.observe(patientId) }
    val patient by patientFlow.collectAsStateWithLifecycle(initialValue = null)
    val today = rememberPatientListToday()
    val doctorWorkspace = workspace.takeIf { doctorWorkflow }
    val (latestCaptures, drafts) = run {
        val database = workspace.database
        // 每个病例统一订阅两类记录，切换病例或工作区时重新初始化采集状态。
        key(database, patientId) {
            val capturesFlow = remember { database.captures().observeLatestForPatient(patientId) }
            val captures = capturesFlow.collectAsStateWithLifecycle<List<LesionLastCapture>?>(initialValue = null).value
            val patientDrafts = if (onResumeDraft != null) {
                val draftsFlow = remember { database.drafts().observeForPatient(patientId) }
                draftsFlow.collectAsStateWithLifecycle(initialValue = emptyList()).value
            } else emptyList()
            captures to patientDrafts
        }
    }
    val capturesByLesion = remember(latestCaptures) { latestCaptures?.associateBy { it.lesionId } }
    val draftsByLesion = remember(drafts) { drafts.groupBy { it.lesionId } }
    val recentVisitAt = remember(latestCaptures) { latestCaptures?.maxOfOrNull { it.capturedAt } }
    val areasByLesion = key(workspace.id, patientId) {
        val areasFlow = remember(workspace, patientId) {
            workspace.database.captures().observeWorkbenchLesionCaptures()
                .map { doctorCaseAreas(it, patientId) }
                .flowOn(Dispatchers.Default)
        }
        areasFlow.collectAsStateWithLifecycle(initialValue = null).value
    }
    val report = if (doctorWorkspace != null) key(doctorWorkspace.id, patientId) {
        rememberDoctorCaseReport(doctorWorkspace, patientId)
    } else null
    var showMap by rememberSaveable(workspace.id, patientId) { mutableStateOf(doctorWorkflow) }
    var selectedLesionId by rememberSaveable(workspace.id, patientId) { mutableStateOf<String?>(null) }
    val selectedLesion = lesions.firstOrNull { it.id == selectedLesionId }
    val visibleLesions = selectedLesion?.let { listOf(it) } ?: lesions
    var site by rememberSaveable(patientId) { mutableStateOf("") }
    var creating by rememberSaveable(patientId) { mutableStateOf(false) }
    val saving = creation.saving
    LaunchedEffect(creation.completedId) {
        if (creation.completedId != null) {
            creating = false
            site = ""
            selectedLesionId = null
            vm.clearCreationFeedback()
        }
    }
    if (creating) AlertDialog(
        onDismissRequest = { if (!saving) creating = false }, title = { Text("添加随访病灶") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            BodySiteInput(site, { site = it }, enabled = !saving)
            creation.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        } },
        confirmButton = { TextButton(enabled = site.isNotBlank() && !saving, onClick = {
            vm.create(site)
        }) { Text(if (saving) "正在保存…" else "创建病灶") } },
        dismissButton = { TextButton(enabled = !saving, onClick = { creating = false }) { Text("取消") } },
    )
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (doctorWorkflow) {
            item {
                val recentVisit = when {
                    recentVisitAt != null -> formatCaseCaptureTime(recentVisitAt)
                    latestCaptures == null -> "正在读取…"
                    else -> "暂无采集记录"
                }
                PageHeading(patient?.name ?: "患者档案", "病例详情 · 上次拍摄：$recentVisit", onBack)
            }
        } else {
            item { PageHeading("病灶与随访", patient?.name ?: "患者档案", onBack) }
        }
        patient?.let { record ->
            item {
                val profile = record.cardProfile(today)
                OutlinedCard(Modifier.fillMaxWidth(),
                    colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("基本信息", style = MaterialTheme.typography.titleSmall)
                        PatientCardDemographics(profile)
                        PatientCardFacts(profile, lesions.size)
                    }
                }
            }
        }
        if (patient != null) item(key = "case-clinic-actions") {
            key(workspace.id, patientId, doctorWorkflow) { DoctorCaseClinic(workspace, patientId, canManageConsent = doctorWorkflow) }
        }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.clearCreationFeedback(); creating = true }, enabled = !saving && patient != null) {
                    AppGlyph(Glyph.PLUS, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("添加病灶")
                }
                if (onTimeline != null) TextButton(onClick = onTimeline) { Text("随访时间轴") }
                if (lesions.isNotEmpty() && (!doctorWorkflow || !showMap)) {
                    TextButton(onClick = { showMap = !showMap; if (!showMap) selectedLesionId = null }) {
                        Text(if (showMap) "收起人体示意" else "身体部位示意")
                    }
                }
            }
        }
        if (showMap && lesions.isNotEmpty()) item {
            DoctorCaseBodyMap(lesions, selectedLesion?.id) { selectedLesionId = it }
        }
        if (lesions.isEmpty()) item { EmptyState("还没有随访病灶", "点击“添加病灶”后，即可选择相机开始拍照。") }
        items(visibleLesions, key = { it.id }) { lesion ->
            val lesionDrafts = draftsByLesion[lesion.id].orEmpty()
            PatientLesionCard(
                lesion = lesion,
                ordinal = ordinals.getValue(lesion.id),
                capture = capturesByLesion?.get(lesion.id),
                capturesLoaded = capturesByLesion != null,
                draftId = lesionDrafts.firstOrNull()?.captureId,
                draftCount = lesionDrafts.size,
                area = areasByLesion?.get(lesion.id),
                areasLoaded = areasByLesion != null,
                doctorWorkflow = doctorWorkflow,
                report = report,
                onOpenCapture = onOpenCapture,
                onOpenHistory = onOpenHistory,
                onResumeDraft = onResumeDraft,
                onOpenLesionDrafts = onOpenLesionDrafts,
            )
        }
    }
}

/** 显示病灶最近一次已保存的采集，并提供复拍、历史和草稿入口。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PatientLesionCard(
    lesion: Lesion,
    ordinal: Int,
    capture: LesionLastCapture?,
    capturesLoaded: Boolean,
    draftId: String?,
    draftCount: Int,
    area: DoctorCaseArea?,
    areasLoaded: Boolean,
    doctorWorkflow: Boolean,
    report: DoctorReportAction?,
    onOpenCapture: (String) -> Unit,
    onOpenHistory: (String) -> Unit,
    onResumeDraft: ((String, String) -> Unit)?,
    onOpenLesionDrafts: ((String) -> Unit)?,
) {
    OutlinedCard(Modifier.fillMaxWidth(), colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                val thumbnail = Modifier.size(76.dp)
                if (capture != null) {
                    CapturePhoto(capture.imagePath, thumbnail, "${lesion.bodySite}最近采集照片", maxDimension = 240)
                } else {
                    Surface(thumbnail, shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceVariant) {
                        Box(contentAlignment = Alignment.Center) {
                            AppGlyph(Glyph.CAMERA, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("病灶 $ordinal", style = MaterialTheme.typography.labelMedium)
                    Text(lesion.bodySite.ifBlank { "未标注部位" }, style = MaterialTheme.typography.titleMedium)
                    Text(
                        when {
                            capture != null -> "上次采集：${formatCaseCaptureTime(capture.capturedAt)}"
                            capturesLoaded -> "暂无采集记录"
                            else -> "正在读取采集记录…"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (area != null) LesionAreaTrend(area)
            else if (areasLoaded) Text("暂无标准面积", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            val actionPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
            val hasDraftAction = draftId != null && onResumeDraft != null
            if (draftId != null && onResumeDraft != null) {
                Text("未完成拍摄 · $draftCount 份", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Button(onClick = { onResumeDraft(lesion.id, draftId) }, contentPadding = actionPadding) { Text("继续拍摄") }
                    if (draftCount > 1 && onOpenLesionDrafts != null) {
                        TextButton(onClick = { onOpenLesionDrafts(lesion.id) }, contentPadding = actionPadding) { Text("查看此病灶草稿") }
                    }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (capturesLoaded || !doctorWorkflow) {
                    val captureLabel = when {
                        !doctorWorkflow -> "开始拍照采集"
                        capture == null -> "建立基线"
                        else -> "复拍"
                    }
                    if (hasDraftAction) OutlinedButton(onClick = { onOpenCapture(lesion.id) }, contentPadding = actionPadding) { Text(captureLabel) }
                    else Button(onClick = { onOpenCapture(lesion.id) }, contentPadding = actionPadding) { Text(captureLabel) }
                }
                OutlinedButton(onClick = { onOpenHistory(lesion.id) }, contentPadding = actionPadding) {
                    Text("查看历史与趋势")
                }
                if (capture != null && report != null) {
                    TextButton(onClick = { report.open(lesion.id) }, enabled = report.enabled, contentPadding = actionPadding) {
                        Text("导出随访 PDF")
                    }
                }
            }
        }
    }
}

/** 文字提供面积、时间与差值，折线只补充标准测量的走势。 */
@Composable
private fun LesionAreaTrend(area: DoctorCaseArea) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("最近标准面积：${formatClinicArea(area.latest)}", style = MaterialTheme.typography.labelLarge)
            Text("标准采集日期 · ${patientDueDateLabel(area.capturedAt)}", style = MaterialTheme.typography.bodySmall)
            Text(area.change?.let { "较上次标准采集：${formatClinicArea(it, signed = true)}" } ?: "待第二次标准采集对比",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val points = area.trend
        val tint = MaterialTheme.colorScheme.primary
        if (points.size > 1) Canvas(Modifier.size(width = 64.dp, height = 28.dp)) {
            val lowest = points.min()
            val span = points.max() - lowest
            val inset = 3.dp.toPx()
            val coordinates = points.mapIndexed { index, value ->
                val position = if (span > 0.0) ((value - lowest) / span).toFloat() else 0.5f
                Offset(inset + (size.width - 2 * inset) * index / points.lastIndex,
                    size.height - inset - (size.height - 2 * inset) * position)
            }
            coordinates.zipWithNext().forEach { (from, to) -> drawLine(tint, from, to, 2.dp.toPx(), StrokeCap.Round) }
            drawCircle(tint, 2.5.dp.toPx(), coordinates.last())
        }
    }
}

/** 用本地日期与时间格式显示病例中的采集时间。 */
internal fun formatCaseCaptureTime(capturedAt: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(capturedAt))

/** 以 patientId 区分 ViewModel 实例，避免切换患者后沿用其他人的病灶列表。 */
private class LesionViewModelFactory(private val repository: com.example.vitiligo.domain.repository.LesionRepository, private val patientId: String) : androidx.lifecycle.ViewModelProvider.Factory {
    /** 为指定患者创建病灶状态容器，并注入对应仓库。 */
    @Suppress("UNCHECKED_CAST")
    override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T = LesionViewModel(repository, patientId) as T
}

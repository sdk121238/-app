/** 患者档案页：真实 Room 列表、姓名搜索、创建弹窗和带关联范围说明的永久删除。 */
package com.example.vitiligo.presentation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.LocalContext
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.domain.model.Patient
import com.example.vitiligo.domain.model.PatientDetails
import com.example.vitiligo.domain.auth.AccountRole
import com.example.vitiligo.presentation.components.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/** 展示可搜索的本地患者列表，并处理建档、编辑和删除确认。 */
@Composable
fun PatientScreen(onPatientSelected: (String) -> Unit, onBack: (() -> Unit)? = null) {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    val vm = viewModel<PatientViewModel>(factory = PatientViewModelFactory(app.patients))
    val patients by vm.patients.collectAsStateWithLifecycle()
    val creation by vm.creation.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var creating by rememberSaveable { mutableStateOf(false) }
    // 只保存稳定 ID；旋转后从当前工作区列表恢复编辑目标，表单自己恢复未提交输入。
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    val editing = patients.firstOrNull { it.id == editingId }
    var browseDoctor by rememberSaveable { mutableStateOf(false) }
    val session by app.auth.session.collectAsStateWithLifecycle()
    val doctor = session?.let { !it.offline && it.profile.role == AccountRole.HOSPITAL_STAFF } == true
    if (browseDoctor && doctor) {
        DoctorPatientBrowser(onBack = { browseDoctor = false })
        return
    }
    val scope = rememberCoroutineScope()
    var deleteTarget by remember { mutableStateOf<Patient?>(null) }
    var deleting by remember { mutableStateOf(false) }
    val busy = deleting || creation.saving
    var message by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(creation.completedId) {
        if (creation.completedId != null) {
            creating = false; editingId = null; message = "患者档案已保存"
            vm.clearCreationFeedback()
        }
    }
    // 搜索只改变可见列表，不改变实体 ID；删除始终针对点击时的患者对象。
    val visible = remember(patients, query) { patients.filter { it.name.contains(query.trim(), ignoreCase = true) } }
    if (creating || editing != null) PatientFormDialog(editing, busy, creation.error,
        onDismiss = { creating = false; editingId = null }, onSave = { values ->
            vm.createPatient(values.name, values.phone, values.gender, values.yearMonth, values.doctorId, editing)
        })
    // 删除沿用既有事务用例：确认后同时清理此患者关联记录与应用私有目录中的照片。
    deleteTarget?.let { patient -> AlertDialog(
        onDismissRequest = { if (!busy) deleteTarget = null },
        title = { Text("删除患者 ${patient.name}？") },
        text = { Text("将永久删除该患者信息、全部病灶、采集记录、分析结果、待上传任务和关联照片。此操作无法撤销。") },
        confirmButton = { TextButton(enabled = !busy, onClick = {
            deleting = true
            scope.launch {
                try {
                    val remaining = app.patientDeletion.delete(patient.id)
                    deleteTarget = null
                    message = if (remaining == 0) "患者及关联数据已删除" else "患者记录已删除，但 $remaining 个照片文件未能清理"
                } catch (error: CancellationException) { throw error
                } catch (error: Exception) { message = "删除失败：${error.message ?: "请稍后重试"}"
                } finally { deleting = false }
            }
        }) { Text(if (busy) "正在删除…" else "永久删除", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(enabled = !busy, onClick = { deleteTarget = null }) { Text("取消") } },
    ) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { PageHeading("患者档案", "${if (session?.offline == false) "个人工作区" else "病例管理"} · ${patients.size} 位患者", onBack) }
        if (doctor) item { OutlinedButton(onClick = { browseDoctor = true }, modifier = Modifier.fillMaxWidth()) { Text("在线查阅患者 · 全部 / 我主治的") } }
        item { Button(onClick = { vm.clearCreationFeedback(); creating = true }, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)) {
            AppGlyph(Glyph.PLUS, Modifier.size(20.dp), MaterialTheme.colorScheme.onPrimary); Spacer(Modifier.width(8.dp)); Text("新建患者")
        } }
        item { OutlinedTextField(query, { query = it }, singleLine = true, label = { Text("搜索患者姓名") }, modifier = Modifier.fillMaxWidth()) }
        message?.let { item { InfoCard("操作结果", it) } }
        if (visible.isEmpty()) item { EmptyState(if (patients.isEmpty()) "创建第一份患者档案" else "没有匹配的患者", if (patients.isEmpty()) "点击上方“新建患者”，随后添加病灶开始采集。" else "请尝试其他姓名或清空搜索。") }
        items(visible, key = { it.id }) { patient ->
            CompactPatientCard(patient, enabled = !busy, onOpen = { onPatientSelected(patient.id) },
                onEdit = { vm.clearCreationFeedback(); editingId = patient.id }, onDelete = { message = null; deleteTarget = patient })
        }
    }
}

/** 整卡打开详情，更多菜单集中编辑/删除，减少纵向空白并保留足够触控范围。 */
@Composable
internal fun CompactPatientCard(patient: Patient, enabled: Boolean, onOpen: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    OutlinedCard(onClick = onOpen, enabled = enabled, modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Row(Modifier.padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                Text(patient.name.take(1), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(patient.name, style = MaterialTheme.typography.titleMedium)
                Text(patientSummary(patient), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("查看病灶与随访记录", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
            Box {
                TextButton(onClick = { menu = true }, enabled = enabled, modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics { contentDescription = "${patient.name}的更多操作" }, contentPadding = PaddingValues(0.dp)) { Text("⋮", style = MaterialTheme.typography.headlineSmall) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("编辑患者") }, onClick = { menu = false; onEdit() })
                    DropdownMenuItem(text = { Text("删除患者", color = MaterialTheme.colorScheme.error) }, onClick = { menu = false; onDelete() })
                }
            }
        }
    }
}

/** 缺少资料时展示建档时间，避免把未知年龄/性别显示成有效数值。 */
private fun patientSummary(patient: Patient): String {
    val sex = when (patient.gender) { "MALE" -> "男"; "FEMALE" -> "女"; "OTHER" -> "其他"; "UNKNOWN" -> "性别未知"; else -> null }
    val details = listOfNotNull(sex, PatientDetails.ageYears(patient)?.let { "${it}岁" }, patient.phoneNumber)
    return details.joinToString(" · ").ifBlank { "建档于 ${DateFormat.getDateInstance().format(Date(patient.createdAt))}" }
}

/** 为列表 ViewModel 注入患者 Repository；可观察列表不会因弹窗和搜索状态更新而重新创建。 */
private class PatientViewModelFactory(private val repository: com.example.vitiligo.domain.repository.PatientRepository) : androidx.lifecycle.ViewModelProvider.Factory {
    /** 用患者仓库创建列表状态容器，使页面持续观察本地记录。 */
    @Suppress("UNCHECKED_CAST")
    override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T = PatientViewModel(repository) as T
}

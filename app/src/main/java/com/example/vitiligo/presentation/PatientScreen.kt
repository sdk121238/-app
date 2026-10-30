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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.LocalContext
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.domain.model.Patient
import com.example.vitiligo.presentation.components.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@Composable
fun PatientScreen(onPatientSelected: (String) -> Unit, onBack: (() -> Unit)? = null) {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    val vm = viewModel<PatientViewModel>(factory = PatientViewModelFactory(app.patients))
    val patients by vm.patients.collectAsStateWithLifecycle()
    val creation by vm.creation.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var creating by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var deleteTarget by remember { mutableStateOf<Patient?>(null) }
    var deleting by remember { mutableStateOf(false) }
    val busy = deleting || creation.saving
    var message by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(creation.completedId) {
        if (creation.completedId != null) {
            creating = false; name = ""; message = "患者档案已创建"
            vm.clearCreationFeedback()
        }
    }
    // 搜索只改变可见列表，不改变实体 ID；删除始终针对点击时的患者对象。
    val visible = remember(patients, query) { patients.filter { it.name.contains(query.trim(), ignoreCase = true) } }
    if (creating) AlertDialog(
        onDismissRequest = { if (!busy) creating = false },
        title = { Text("新建患者档案") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("创建后可添加病灶并开始拍照随访。")
            OutlinedTextField(name, { name = it }, enabled = !busy, singleLine = true, label = { Text("患者姓名") }, modifier = Modifier.fillMaxWidth())
            creation.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        } },
        confirmButton = { TextButton(enabled = name.isNotBlank() && !busy, onClick = {
            vm.createPatient(name)
        }) { Text(if (busy) "正在创建…" else "创建患者") } },
        dismissButton = { TextButton(enabled = !busy, onClick = { creating = false }) { Text("取消") } },
    )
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
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { PageHeading("患者档案", "病例管理 · ${patients.size} 位患者", onBack) }
        item { Button(onClick = { vm.clearCreationFeedback(); creating = true }, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)) {
            AppGlyph(Glyph.PLUS, Modifier.size(20.dp), MaterialTheme.colorScheme.onPrimary); Spacer(Modifier.width(8.dp)); Text("新建患者")
        } }
        item { OutlinedTextField(query, { query = it }, singleLine = true, label = { Text("搜索患者姓名") }, modifier = Modifier.fillMaxWidth()) }
        message?.let { item { InfoCard("操作结果", it) } }
        if (visible.isEmpty()) item { EmptyState(if (patients.isEmpty()) "创建第一份患者档案" else "没有匹配的患者", if (patients.isEmpty()) "点击上方“新建患者”，随后添加病灶开始采集。" else "请尝试其他姓名或清空搜索。") }
        items(visible, key = { it.id }) { patient ->
            OutlinedCard(Modifier.fillMaxWidth(), colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.size(48.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape), contentAlignment = Alignment.Center) { Text(patient.name.take(1), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary) }
                        Column(Modifier.weight(1f)) {
                            Text(patient.name, style = MaterialTheme.typography.titleMedium)
                            Text("建档于 ${DateFormat.getDateInstance().format(Date(patient.createdAt))}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    FilledTonalButton(onClick = { onPatientSelected(patient.id) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("查看病灶与随访记录") }
                    TextButton(onClick = { message = null; deleteTarget = patient }, enabled = !busy, modifier = Modifier.align(Alignment.End)) { Text("删除患者", color = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }
}

/** 为列表 ViewModel 注入患者 Repository；可观察列表不会因弹窗和搜索状态更新而重新创建。 */
private class PatientViewModelFactory(private val repository: com.example.vitiligo.domain.repository.PatientRepository) : androidx.lifecycle.ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T = PatientViewModel(repository) as T
}

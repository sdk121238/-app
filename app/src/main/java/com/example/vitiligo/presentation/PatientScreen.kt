/** 患者管理界面：把输入提交给 PatientViewModel，并以生命周期安全方式观察 Room 列表。 */
package com.example.vitiligo.presentation

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.vitiligo.VitiligoApplication
import androidx.compose.ui.platform.LocalContext
import com.example.vitiligo.domain.model.Patient
import kotlinx.coroutines.launch

@Composable
fun PatientScreen(onPatientSelected: (String) -> Unit) {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    val vm = viewModel<PatientViewModel>(factory = PatientViewModelFactory(app.patients))
    val patients by vm.patients.collectAsStateWithLifecycle()
    var name by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    var deleteTarget by remember { mutableStateOf<Patient?>(null) }
    var deleting by remember { mutableStateOf(false) }
    var deleteMessage by remember { mutableStateOf<String?>(null) }
    // 破坏性操作必须明确说明关联数据范围，确认前不执行任何数据库或文件删除。
    deleteTarget?.let { patient ->
        AlertDialog(
            onDismissRequest = { if (!deleting) deleteTarget = null },
            title = { Text("删除患者 ${patient.name}？") },
            text = { Text("将永久删除该患者信息、全部病灶、采集记录、分析结果、待上传任务和关联照片。此操作无法撤销。") },
            confirmButton = {
                TextButton(enabled = !deleting, onClick = {
                    deleting = true
                    scope.launch {
                        try {
                            val remaining = app.patientDeletion.delete(patient.id)
                            deleteTarget = null
                            deleteMessage = if (remaining == 0) "患者及关联数据已删除" else "患者记录已删除，但 $remaining 个照片文件未能清理"
                        } catch (error: Exception) {
                            deleteMessage = "删除失败：${error.message ?: "请稍后重试"}"
                        } finally { deleting = false }
                    }
                }) { Text(if (deleting) "正在删除…" else "永久删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(enabled = !deleting, onClick = { deleteTarget = null }) { Text("取消") } },
        )
    }
    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("患者", style = MaterialTheme.typography.headlineMedium)
        OutlinedTextField(name, { name = it }, label = { Text("患者姓名") }, modifier = Modifier.fillMaxWidth())
        Button(onClick = { vm.addPatient(name); name = "" }, enabled = name.isNotBlank()) { Text("新建患者") }
        deleteMessage?.let { Text(it) }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(patients, key = { it.id }) { patient ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(enabled = !deleting, onClick = { onPatientSelected(patient.id) }, modifier = Modifier.weight(1f)) { Text(patient.name) }
                    TextButton(enabled = !deleting, onClick = { deleteMessage = null; deleteTarget = patient }) { Text("删除", color = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }
}

/** 将 Application 持有的患者 Repository 注入 ViewModel，避免 ViewModel 直接依赖 Android 全局对象。 */
private class PatientViewModelFactory(private val repository: com.example.vitiligo.domain.repository.PatientRepository) : androidx.lifecycle.ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T = PatientViewModel(repository) as T
}

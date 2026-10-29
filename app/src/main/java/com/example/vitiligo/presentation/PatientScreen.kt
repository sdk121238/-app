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

@Composable
fun PatientScreen(onPatientSelected: (String) -> Unit) {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    val vm = viewModel<PatientViewModel>(factory = PatientViewModelFactory(app.patients))
    val patients by vm.patients.collectAsStateWithLifecycle()
    var name by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("患者", style = MaterialTheme.typography.headlineMedium)
        OutlinedTextField(name, { name = it }, label = { Text("患者姓名") }, modifier = Modifier.fillMaxWidth())
        Button(onClick = { vm.addPatient(name); name = "" }, enabled = name.isNotBlank()) { Text("新建患者") }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(patients, key = { it.id }) { patient ->
                OutlinedButton(onClick = { onPatientSelected(patient.id) }, modifier = Modifier.fillMaxWidth()) { Text(patient.name) }
            }
        }
    }
}

/** 将 Application 持有的患者 Repository 注入 ViewModel，避免 ViewModel 直接依赖 Android 全局对象。 */
private class PatientViewModelFactory(private val repository: com.example.vitiligo.domain.repository.PatientRepository) : androidx.lifecycle.ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T = PatientViewModel(repository) as T
}

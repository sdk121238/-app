/** 当前患者的病灶管理界面；patientId 同时限定列表查询和新建病灶的归属。 */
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
import androidx.lifecycle.viewModelScope
import androidx.compose.ui.platform.LocalContext
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.domain.model.Lesion
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID

class LesionViewModel(private val repository: com.example.vitiligo.domain.repository.LesionRepository, private val patientId: String) : androidx.lifecycle.ViewModel() {
    /** 订阅指定患者的病灶变更，Flow 转为可供 Compose 收集的状态流。 */
    val lesions: StateFlow<List<Lesion>> = repository.observeForPatient(patientId).stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000), emptyList())
    /** 新建非空部位的病灶；数据库写入放在 ViewModel 协程作用域执行。 */
    fun add(bodySite: String) {
        if (bodySite.isBlank()) return
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            repository.save(Lesion(UUID.randomUUID().toString(), patientId, bodySite.trim(), createdAt = now))
        }
    }
}

@Composable
fun PatientDetailScreen(patientId: String, onOpenCapture: (String) -> Unit, onOpenHistory: (String) -> Unit) {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    val vm = viewModel<LesionViewModel>(key = patientId, factory = LesionViewModelFactory(app.lesions, patientId))
    val lesions by vm.lesions.collectAsStateWithLifecycle()
    var site by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("病灶管理", style = MaterialTheme.typography.headlineMedium)
        OutlinedTextField(site, { site = it }, label = { Text("病灶部位") }, modifier = Modifier.fillMaxWidth())
        Button(onClick = { vm.add(site); site = "" }, enabled = site.isNotBlank()) { Text("新建病灶") }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(lesions, key = { it.id }) { lesion ->
                Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp)) {
                    Text(lesion.bodySite)
                    Button(onClick = { onOpenCapture(lesion.id) }) { Text("开始采集") }
                    OutlinedButton(onClick = { onOpenHistory(lesion.id) }) { Text("查看采集历史") }
                } }
            }
        }
    }
}

/** 为每个 patientId 创建带正确查询范围的病灶 ViewModel。 */
private class LesionViewModelFactory(private val repository: com.example.vitiligo.domain.repository.LesionRepository, private val patientId: String) : androidx.lifecycle.ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T = LesionViewModel(repository, patientId) as T
}

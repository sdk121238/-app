/** 病灶管理：由 patientId 隔离列表，卡片上的采集与历史入口沿用真实业务路由。 */
package com.example.vitiligo.presentation

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.compose.ui.platform.LocalContext
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.domain.model.Lesion
import com.example.vitiligo.domain.model.Patient
import com.example.vitiligo.presentation.components.*
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.UUID

class LesionViewModel(private val repository: com.example.vitiligo.domain.repository.LesionRepository, private val patientId: String) : androidx.lifecycle.ViewModel() {
    /** 订阅指定患者的病灶；新增记录成功后 Room 会自动刷新此列表。 */
    val lesions: StateFlow<List<Lesion>> = repository.observeForPatient(patientId).stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000), emptyList())
    private val creationState = MutableStateFlow(CreationUiState())
    val creation = creationState.asStateFlow()
    private var pendingLesion: Lesion? = null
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
    fun clearCreationFeedback() {
        if (!creationState.value.saving) creationState.value = CreationUiState()
    }
}

@Composable
fun PatientDetailScreen(patientId: String, onOpenCapture: (String) -> Unit, onOpenHistory: (String) -> Unit, onBack: (() -> Unit)? = null) {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    val vm = viewModel<LesionViewModel>(key = patientId, factory = LesionViewModelFactory(app.lesions, patientId))
    val lesions by vm.lesions.collectAsStateWithLifecycle()
    val creation by vm.creation.collectAsStateWithLifecycle()
    val patient by produceState<Patient?>(null, patientId) { value = app.patients.get(patientId) }
    var site by rememberSaveable(patientId) { mutableStateOf("") }
    var creating by rememberSaveable(patientId) { mutableStateOf(false) }
    val saving = creation.saving
    LaunchedEffect(creation.completedId) {
        if (creation.completedId != null) { creating = false; site = ""; vm.clearCreationFeedback() }
    }
    if (creating) AlertDialog(
        onDismissRequest = { if (!saving) creating = false }, title = { Text("添加随访病灶") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("给拍摄部位取一个便于辨认的名称，例如左手背。")
            OutlinedTextField(site, { site = it }, enabled = !saving, singleLine = true, label = { Text("病灶部位") }, modifier = Modifier.fillMaxWidth())
            creation.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        } },
        confirmButton = { TextButton(enabled = site.isNotBlank() && !saving, onClick = {
            vm.create(site)
        }) { Text(if (saving) "正在保存…" else "创建病灶") } },
        dismissButton = { TextButton(enabled = !saving, onClick = { creating = false }) { Text("取消") } },
    )
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { PageHeading("病灶与随访", patient?.name ?: "患者档案", onBack) }
        item { InfoCard("一个病灶，持续记录", "为同一部位保留连续的照片和分析结果。每次采集尽量保持相同角度、光线与标定条件。") }
        item { Button(onClick = { vm.clearCreationFeedback(); creating = true }, enabled = !saving, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)) {
            AppGlyph(Glyph.PLUS, Modifier.size(20.dp), MaterialTheme.colorScheme.onPrimary); Spacer(Modifier.width(8.dp)); Text("添加病灶")
        } }
        if (lesions.isEmpty()) item { EmptyState("还没有随访病灶", "点击“添加病灶”后，即可选择相机开始拍照。") }
        items(lesions, key = { it.id }) { lesion ->
            OutlinedCard(Modifier.fillMaxWidth(), colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    StatusPill("持续随访")
                    Text(lesion.bodySite, style = MaterialTheme.typography.titleLarge)
                    Text("标准采集 · 本地留档 · 历史对比", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(onClick = { onOpenCapture(lesion.id) }, modifier = Modifier.fillMaxWidth()) {
                        AppGlyph(Glyph.CAMERA, Modifier.size(20.dp), MaterialTheme.colorScheme.onPrimary); Spacer(Modifier.width(8.dp)); Text("开始拍照采集")
                    }
                    OutlinedButton(onClick = { onOpenHistory(lesion.id) }, modifier = Modifier.fillMaxWidth()) { Text("查看历史与趋势") }
                }
            }
        }
    }
}

/** 以 patientId 区分 ViewModel 实例，避免切换患者后沿用其他人的病灶列表。 */
private class LesionViewModelFactory(private val repository: com.example.vitiligo.domain.repository.LesionRepository, private val patientId: String) : androidx.lifecycle.ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T = LesionViewModel(repository, patientId) as T
}

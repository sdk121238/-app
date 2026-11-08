/** 数据管理页：离线状态、在线手动同步、失败任务和可恢复的冲突备份。 */
package com.example.vitiligo.presentation

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import com.example.vitiligo.presentation.components.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.domain.model.UploadTask
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import com.example.vitiligo.data.sync.*

class UploadQueueViewModel(repository: com.example.vitiligo.domain.repository.UploadQueueRepository, private val sync: WorkspaceSync? = null) : androidx.lifecycle.ViewModel() {
    /** 将 Room 队列 Flow 缓存为生命周期感知的界面状态。 */
    val tasks: StateFlow<List<UploadTask>> = repository.observePending().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val progress = sync?.progress ?: MutableStateFlow(SyncProgress(message = "离线工作区不执行云端同步"))
    val conflicts = MutableStateFlow<List<ConflictSummary>>(emptyList())
    var restoring by mutableStateOf(false); private set
    var recoveryMessage by mutableStateOf<String?>(null); private set
    init { if(sync != null) viewModelScope.launch { conflicts.value = sync.conflicts() } }
    /** 空闲时同步当前工作区，完成后刷新可恢复的冲突备份。 */
    fun synchronize() { if(sync != null && !progress.value.busy && !restoring) viewModelScope.launch {
        sync.synchronize(); conflicts.value = sync.conflicts()
    } }
    /** 把选定冲突备份恢复为独立病例，并向界面报告恢复结果。 */
    fun restore(key: String) {
        if(sync == null || progress.value.busy || restoring) return
        restoring = true
        viewModelScope.launch {
            try { sync.restoreConflict(key); conflicts.value = sync.conflicts(); recoveryMessage = "已恢复为新的独立病例，请到患者列表检查后再同步。"
            } catch(error: kotlinx.coroutines.CancellationException) { throw error
            } catch(error: Exception) { recoveryMessage = "恢复未完成，备份仍然保留。"
            } finally { restoring = false }
        }
    }
}

/** 展示本地保存数量、同步进度、待处理任务和冲突恢复入口。 */
@Composable
fun UploadQueueScreen() {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    val workspace = remember { app.workspace }
    val vm = viewModel<UploadQueueViewModel>(factory = UploadQueueViewModelFactory(workspace.uploads, workspace.sync))
    val progress by vm.progress.collectAsStateWithLifecycle()
    val conflicts by vm.conflicts.collectAsStateWithLifecycle()
    val tasks by vm.tasks.collectAsStateWithLifecycle()
    val captures by remember(app) { app.database.captures().observeAll() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val drafts by remember(app) { app.drafts.observeAll() }.collectAsStateWithLifecycle(initialValue = emptyList())
    var details by remember { mutableStateOf(workspace.sync != null) }
    // 说明、空状态和记录共享一个滚动容器，字体放大后也能看到所有任务。
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { PageHeading("数据管理", if(workspace.sync == null) "离线工作区" else "个人账号 · 本地与云端") }
        item { InfoCard("照片与分析先保存在本机", if(workspace.sync == null) "原有离线病例保持独立，不自动归入云端账号。登录服务器后使用独立工作区。" else "点击同步，上传当前账号的新病例和照片，并拉取服务器历史。未完成草稿仅在本机保存。") }
        if(workspace.sync != null) item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = vm::synchronize, enabled = !progress.busy && !vm.restoring, modifier = Modifier.fillMaxWidth()) { Text(if(progress.busy) "正在同步…" else "同步当前账号的数据") }
                if(progress.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(progress.message, color = if(progress.failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        vm.recoveryMessage?.let { item { InfoCard("本地恢复", it) } }
        items(conflicts, key = { it.key }) { backup ->
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${backup.name} · 本地备份", style = MaterialTheme.typography.titleMedium)
                    Text(backup.reason)
                    Text("恢复会创建独立病例，不覆盖服务器版本。", style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = { vm.restore(backup.key) }, enabled = !progress.busy && !vm.restoring) { Text("恢复为新病例") }
                }
            }
        }
        item { Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MetricCard("已保存记录", captures.size.toString(), Modifier.weight(1f))
            MetricCard("未完成草稿", drafts.size.toString(), Modifier.weight(1f))
        } }
        item { TextButton(onClick = { details = !details }) { Text(if (details) "收起待同步任务" else "查看待同步任务") } }
        if (details) item { Text("待处理与失败任务保留在本机；网络恢复后点击同步重试。", style = MaterialTheme.typography.bodySmall) }
        if (details && tasks.isEmpty()) item { EmptyState("当前没有同步任务", "照片和草稿的数量见上方本机保存状态。") }
        items(if (details) tasks else emptyList(), key = { it.id }) { task ->
            OutlinedCard(Modifier.fillMaxWidth(), colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatusPill(syncLabel(task.status))
                    Text("采集记录", style = MaterialTheme.typography.titleMedium)
                    Text(task.captureId, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("重试次数：${task.attempts}", style = MaterialTheme.typography.bodySmall)
                    task.lastError?.let { Text("失败原因：$it", color = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }
}

/** 把本地上传队列 Repository 注入页面 ViewModel。 */
private class UploadQueueViewModelFactory(private val repository: com.example.vitiligo.domain.repository.UploadQueueRepository, private val sync: WorkspaceSync?) : androidx.lifecycle.ViewModelProvider.Factory {
    /** 为队列页面注入上传仓库和当前工作区的同步服务。 */
    @Suppress("UNCHECKED_CAST")
    override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T = UploadQueueViewModel(repository, sync) as T
}

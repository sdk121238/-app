/** 离线队列状态页；只订阅并展示本地 PENDING/FAILED 任务，不会在 V1 执行网络上传。 */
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

class UploadQueueViewModel(repository: com.example.vitiligo.domain.repository.UploadQueueRepository) : androidx.lifecycle.ViewModel() {
    /** 将 Room 队列 Flow 缓存为生命周期感知的界面状态。 */
    val tasks: StateFlow<List<UploadTask>> = repository.observePending().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
}

@Composable
fun UploadQueueScreen() {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    val vm = viewModel<UploadQueueViewModel>(factory = UploadQueueViewModelFactory(app.uploads))
    val tasks by vm.tasks.collectAsStateWithLifecycle()
    val captures by remember(app) { app.database.captures().observeAll() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val drafts by remember(app) { app.drafts.observeAll() }.collectAsStateWithLifecycle(initialValue = emptyList())
    var details by remember { mutableStateOf(false) }
    // 说明、空状态和记录共享一个滚动容器，字体放大后也能看到所有任务。
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { PageHeading("数据管理", "本机保存状态") }
        item { InfoCard("照片与分析保存在本机", "完成记录无需等待上传。当前未开启云端同步；未完成的标注可从首页草稿继续。") }
        item { Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MetricCard("已保存记录", captures.size.toString(), Modifier.weight(1f))
            MetricCard("未完成草稿", drafts.size.toString(), Modifier.weight(1f))
        } }
        item { TextButton(onClick = { details = !details }) { Text(if (details) "收起同步预留信息" else "查看同步预留信息") } }
        if (details) item { Text("以下任务供后续连接后端时使用，不影响本地记录的保存。", style = MaterialTheme.typography.bodySmall) }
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
private class UploadQueueViewModelFactory(private val repository: com.example.vitiligo.domain.repository.UploadQueueRepository) : androidx.lifecycle.ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T = UploadQueueViewModel(repository) as T
}

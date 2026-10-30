/** 离线队列状态页；只订阅并展示本地 PENDING/FAILED 任务，不会在 V1 执行网络上传。 */
package com.example.vitiligo.presentation

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import com.example.vitiligo.presentation.components.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
    // 说明、空状态和记录共享一个滚动容器，字体放大后也能看到所有任务。
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { PageHeading("本地任务", "记录留档 · ${tasks.size} 项待同步") }
        item { InfoCard("记录已保存在本机", "当前为离线版本，尚未连接后端。待上传任务用于保留后续同步状态，不会在此页面执行网络上传。") }
        if (tasks.isEmpty()) item { EmptyState("当前没有待同步任务", "完成一次拍照、分析并保存后，将自动创建任务。") }
        items(tasks, key = { it.id }) { task ->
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

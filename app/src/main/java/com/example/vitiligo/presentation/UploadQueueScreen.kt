/** 离线队列状态页；只订阅并展示本地 PENDING/FAILED 任务，不会在 V1 执行网络上传。 */
package com.example.vitiligo.presentation

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("待上传队列", style = MaterialTheme.typography.headlineMedium)
        if (tasks.isEmpty()) {
            Text("当前没有待上传记录")
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(tasks, key = { it.id }) { task ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("采集记录：${task.captureId}")
                            Text("状态：${task.status}")
                            Text("重试次数：${task.attempts}")
                            task.lastError?.let { Text("失败原因：$it") }
                        }
                    }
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

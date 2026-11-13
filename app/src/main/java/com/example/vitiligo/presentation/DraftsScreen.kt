/** 未完成采集只读取本机持久化草稿；丢弃前确认，失败时保留列表和错误提示。 */
package com.example.vitiligo.presentation

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.presentation.components.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/** 展示持久化草稿，恢复前校验有效性，并在确认后丢弃草稿。 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
fun DraftsScreen(onResume: (String, String) -> Unit, onBack: () -> Unit, lesionId: String? = null) {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    val workspace = app.workspace
    val scope = rememberCoroutineScope()
    var retry by remember { mutableIntStateOf(0) }
    var loaded by remember(retry) { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var discardId by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val drafts by remember(workspace, lesionId, retry) {
        workspace.drafts.observeAll().map { rows -> if (lesionId == null) rows else rows.filter { it.lesionId == lesionId } }
            .onEach { loaded = true }.catch {
                error = "草稿读取失败：${it.localizedMessage ?: "请重试"}"
            }
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val ordered = remember(drafts) { drafts.sortedByDescending { it.capturedAt } }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            val scopeLabel = if (lesionId == null) "本机草稿" else "此病灶"
            PageHeading("未完成拍摄", if (loaded) "$scopeLabel · ${drafts.size} 份待继续" else "正在读取…", onBack)
        }
        error?.let { message ->
            item {
                Text(message, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { error = null; retry++ }) { Text("重新读取") }
            }
        }
        if (loaded && drafts.isEmpty()) item { EmptyState("暂无未完成拍摄", "未完成的照片和编辑进度会保留在这里。") }
        items(ordered, key = { it.captureId }) { draft ->
            var nameError by remember(draft.lesionId, retry) { mutableStateOf<String?>(null) }
            val title by produceState("正在读取患者与部位…", draft.lesionId, retry) {
                try {
                    val lesion = workspace.lesions.get(draft.lesionId)
                    val patient = lesion?.let { workspace.patients.get(it.patientId) }
                    value = listOfNotNull(patient?.name ?: "患者已不存在", patient?.hospitalChartNumber?.let { "医院病历号 $it" },
                        patient?.systemNumber?.let { "系统编号 $it" },
                        lesion?.ordinal?.let { "病灶 $it" }, lesion?.bodySite ?: "病灶已不存在").joinToString(" · ")
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    value = "患者与部位读取失败"
                    nameError = failure.localizedMessage ?: "请重新读取"
                }
            }
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    nameError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    Text(DateFormat.getDateTimeInstance().format(Date(draft.capturedAt)))
                    Text(if (draft.referenceOnly) "仅照片参考" else if (draft.editorState != null) "已保留编辑进度" else "待继续标定与勾画")
                    draft.qualityNote?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    Text("采集设备：${draft.deviceModel}", style = MaterialTheme.typography.bodySmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(enabled = !busy, onClick = {
                            busy = true
                            scope.launch {
                                try {
                                    // 恢复前复核，避免列表中已失效的草稿进入采集页。
                                    val current = workspace.drafts.get(draft.captureId)
                                    checkNotNull(current) { "该草稿已不存在，请重新读取列表。" }
                                    val lesion = workspace.lesions.get(current.lesionId)
                                    checkNotNull(lesion) { "该病灶已不存在，无法继续采集。" }
                                    checkNotNull(workspace.patients.get(lesion.patientId)) { "该患者已不存在，无法继续采集。" }
                                    onResume(current.lesionId, current.captureId)
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (failure: Exception) {
                                    error = "无法恢复草稿：${failure.localizedMessage ?: "请重试"}"
                                } finally {
                                    busy = false
                                }
                            }
                        }) { Text("继续拍摄") }
                        TextButton(enabled = !busy, onClick = { discardId = draft.captureId }) { Text("丢弃草稿") }
                    }
                }
            }
        }
    }
    discardId?.let { id ->
        AlertDialog(
            onDismissRequest = { if (!busy) discardId = null },
            title = { Text("丢弃这份草稿？") },
            text = { Text("未完成的照片与编辑进度将被丢弃，无法恢复。") },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    busy = true
                    scope.launch {
                        try {
                            workspace.drafts.discard(id)
                            discardId = null
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            // 关闭弹窗，让失败信息在列表上可见，草稿仍由真实数据源决定。
                            discardId = null
                            error = "丢弃失败：${failure.localizedMessage ?: "请重试"}"
                        } finally {
                            busy = false
                        }
                    }
                }) { Text(if (busy) "正在丢弃…" else "确认丢弃") }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { discardId = null }) { Text("保留草稿") } },
        )
    }
}

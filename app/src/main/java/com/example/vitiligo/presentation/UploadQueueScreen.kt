package com.example.vitiligo.presentation

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.data.local.UploadQueueRecord
import com.example.vitiligo.data.local.toDomain
import com.example.vitiligo.data.sync.UploadFailure
import com.example.vitiligo.domain.auth.AuthSession
import com.example.vitiligo.domain.model.clinicRecordNumber
import com.example.vitiligo.domain.model.lesionOrdinals
import com.example.vitiligo.presentation.auth.AccountExit
import com.example.vitiligo.presentation.auth.AccountExitConfirmation
import com.example.vitiligo.presentation.auth.authViewModel
import com.example.vitiligo.presentation.components.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** 只显示当前在线会话的过期状态，避免把旧会话的标记带到新账号。 */
@Composable
private fun expiredSyncSession(app: VitiligoApplication): AuthSession? {
    val session by app.auth.session.collectAsStateWithLifecycle()
    val reauthenticationSessionId by app.auth.reauthenticationSessionId.collectAsStateWithLifecycle()
    return session?.takeIf { !it.offline && it.sessionId == reauthenticationSessionId }
}

/** Inline link from Today. Existing workspaces have no last-success timestamp until a full sync succeeds. */
@Composable
fun TodaySyncStatus(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    val workspace = app.workspace
    val localOnly = workspace.sync == null
    val expired = expiredSyncSession(app) != null
    val summary = if (!localOnly) {
        val state by remember(workspace) { workspace.database.sync().observeSyncSummary() }
            .collectAsStateWithLifecycle(initialValue = null)
        state
    } else null
    val counts = listOfNotNull(
        summary?.pending?.takeIf { it > 0 }?.let { "$it 项待上传" },
        summary?.attention?.takeIf { it > 0 }?.let { "$it 项需处理" },
    )
    val detail = when {
        localOnly -> "离线 · 仅此设备"
        expired -> "登录已过期"
        counts.isNotEmpty() -> counts.joinToString(" · ")
        else -> summary?.lastSuccessAt?.takeIf { it > 0L }?.let { "上次成功 ${doctorWorkbenchDateTime(it)}" }
    }
    TextButton(onClick = onClick, modifier = modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("同步状态", style = MaterialTheme.typography.labelLarge)
            detail?.let {
                Text(it, style = MaterialTheme.typography.bodySmall,
                    color = when {
                        expired -> MaterialTheme.colorScheme.error
                        counts.isNotEmpty() -> ClinicPendingTextColor
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    })
            }
        }
    }
}

/** 已同步记录留在采集历史，草稿留在草稿页。 */
@Composable
fun UploadQueueScreen(onBack: (() -> Unit)? = null) {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    val workspace = app.workspace
    val sync = workspace.sync
    val expiredSession = expiredSyncSession(app)
    if (sync == null) {
        Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            PageHeading("同步详情", "本机数据", onBack)
            InfoCard("记录保存在此设备上", "离线记录仅在本机可用。未完成的拍摄可在草稿页继续编辑。")
        }
        return
    }

    val dao = workspace.database.sync()
    val records by remember(dao) { dao.observeUploadQueue() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val lesions by remember(dao) { dao.observeQueueLesions() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val failure by remember(dao) { dao.observeSyncFailure() }.collectAsStateWithLifecycle(initialValue = null)
    val progress by sync.progress.collectAsStateWithLifecycle()
    val uploading by sync.uploadingCaptureId.collectAsStateWithLifecycle()
    val conflicts by sync.conflictBackups.collectAsStateWithLifecycle(initialValue = emptyList())
    val ordinals = remember(lesions) {
        lesions.map { it.toDomain() }.groupBy { it.patientId }.values
            .flatMap { lesionOrdinals(it).entries }.associate { it.key to it.value }
    }
    val scope = rememberCoroutineScope()
    val authVm = if (expiredSession != null) authViewModel() else null
    var showSignIn by rememberSaveable(expiredSession?.sessionId) { mutableStateOf(false) }
    var showWaiting by rememberSaveable { mutableStateOf(false) }
    var actionInProgress by remember(sync) { mutableStateOf(false) }
    var actionMessage by remember(sync) { mutableStateOf<String?>(null) }
    val canAct = !progress.busy && !actionInProgress
    val canRetry = canAct && expiredSession == null

    fun perform(errorMessage: String, action: suspend () -> Unit) {
        if (!canAct || actionInProgress) return
        actionInProgress = true
        actionMessage = null
        scope.launch {
            try {
                action()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                actionMessage = errorMessage
            } finally {
                actionInProgress = false
            }
        }
    }

    val failed = records.filter { it.status == "FAILED" }
    val waiting = records.filter { it.status != "FAILED" }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            PageHeading("同步详情", "当前账号", onBack)
            if (expiredSession == null) {
                Text("联网后会自动同步。未完成的采集可在草稿页继续编辑。",
                    style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (expiredSession != null) item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                InfoCard("登录已过期", "同步已暂停，记录仍保存在此设备上。请使用原账号重新登录以继续同步。")
                Button(onClick = { showSignIn = true }, enabled = authVm?.busy == false) { Text("重新登录") }
                authVm?.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }
        if (expiredSession == null && progress.busy) item {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text("正在同步", style = MaterialTheme.typography.bodySmall)
        }
        actionMessage?.let { message -> item { InfoCard("本机记录", message) } }
        failure?.let { UploadFailure.fromStored(it) }?.takeUnless { expiredSession != null && it == UploadFailure.SIGN_IN }?.let { reason ->
            item {
                InfoCard("同步需要处理", reason.instruction())
                if (expiredSession == null) {
                    OutlinedButton(
                        enabled = canRetry,
                        onClick = { perform("同步暂未完成，请稍后重试。") { sync.synchronize() } },
                    ) { Text("重试同步") }
                }
            }
        }
        if (expiredSession == null && failed.isEmpty() && conflicts.isEmpty() && failure == null) item {
            EmptyState("没有需要处理的同步问题", "联网后，待上传的采集记录会自动同步。")
        }
        items(failed, key = { it.captureId }) { record ->
            UploadRecordCard(record, ordinals[record.lesionId], uploading == record.captureId,
                retryEnabled = canRetry,
                onRetry = if (expiredSession == null) {
                    { perform("暂时无法重试，请重新打开同步详情。") { sync.retryUpload(record.captureId) } }
                } else null)
        }
        items(conflicts, key = { it.key }) { backup ->
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${backup.name} · 本地备份", style = MaterialTheme.typography.titleMedium)
                    Text(backup.reason)
                    OutlinedButton(enabled = canAct, onClick = {
                        perform("恢复未完成，备份仍然保留。") {
                            sync.restoreConflict(backup.key)
                            actionMessage = "已恢复为新的独立病例，请到患者列表查看。"
                        }
                    }) { Text("恢复为新病例") }
                }
            }
        }
        if (waiting.isNotEmpty()) item {
            TextButton(onClick = { showWaiting = !showWaiting }) {
                Text(if (showWaiting) "收起待上传记录" else "查看待上传记录（${waiting.size}）")
            }
        }
        if (showWaiting) items(waiting, key = { it.captureId }) { record ->
            UploadRecordCard(record, ordinals[record.lesionId], uploading == record.captureId)
        }
    }
    if (expiredSession != null && showSignIn) {
        AccountExitConfirmation(expiredSession, AccountExit.SIGN_IN_AGAIN) { showSignIn = false }
    }
}

@Composable
private fun UploadRecordCard(
    record: UploadQueueRecord,
    ordinal: Int?,
    uploading: Boolean,
    retryEnabled: Boolean = false,
    onRetry: (() -> Unit)? = null,
) {
    val failed = record.status == "FAILED"
    val label = when {
        uploading -> "正在上传"
        failed -> "上传失败"
        else -> "等待上传"
    }
    val title = listOf(
        record.patientName?.takeIf { it.isNotBlank() } ?: "未找到患者姓名",
        ordinal?.let { "病灶 $it" } ?: "病灶编号未知",
        record.bodySite?.takeIf { it.isNotBlank() } ?: "部位未知",
        doctorWorkbenchDateTime(record.capturedAt),
    ).joinToString(" · ")
    val failure = UploadFailure.fromStored(record.lastError)
    val needsAction = failed && !uploading && !failure.automaticRetry
    val tone = when {
        needsAction -> ClinicStatusTone.FAILURE
        uploading -> ClinicStatusTone.BRAND
        else -> ClinicStatusTone.WAITING
    }
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            record.patientId?.let { Text("系统编号 ${clinicRecordNumber(it)}", style = MaterialTheme.typography.bodySmall) }
            StatusPill(label, tone)
            if (failed && !uploading) {
                Text(failure.instruction(), color = if (needsAction) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                if (onRetry != null) OutlinedButton(onClick = onRetry, enabled = retryEnabled) { Text("重试上传") }
            }
        }
    }
}

private fun UploadFailure.instruction(): String = when (this) {
    UploadFailure.NETWORK -> "网络连接中断。连接网络后会自动重试，也可以手动重试。"
    UploadFailure.TEMPORARY -> "服务器暂时无法完成同步。系统会稍后自动重试。"
    UploadFailure.SIGN_IN -> "上次同步时登录已过期。请在“我的”确认登录状态后重试。"
    UploadFailure.PERMISSION -> "当前账号缺少上传权限。请联系管理员确认权限，再重试。"
    UploadFailure.PARENT -> "关联的患者或病灶尚未同步。请检查患者档案和病灶资料，再重试。"
    UploadFailure.CONFLICT -> "云端记录已更改或不可访问。请核对当前病例，再重试。"
    UploadFailure.MISSING_IMAGE -> "本机找不到原图。请从相册重新导入原图，或重新采集。"
    UploadFailure.INVALID_IMAGE -> "原图格式或大小不符合要求。请重新导入符合要求的 JPEG 或 PNG 原图。"
    UploadFailure.INVALID_RECORD -> "服务器未接受这条记录。请检查病例、病灶和采集资料，再重试。"
    UploadFailure.UNAVAILABLE -> "服务器尚未开启图片上传。请联系管理员确认服务状态，再重试。"
    UploadFailure.UNKNOWN -> "同步暂未完成。请手动重试，若仍失败请联系管理员。"
}

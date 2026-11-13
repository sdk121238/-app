package com.example.vitiligo.presentation.auth

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.*
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.domain.auth.AccountRole
import com.example.vitiligo.domain.auth.AuthSession
import com.example.vitiligo.presentation.components.Glyph
import com.example.vitiligo.data.sync.*
import com.example.vitiligo.data.remote.BackendException
import com.google.gson.JsonObject
import kotlinx.coroutines.*
import java.util.UUID

/** 资料版本只使用 /auth/me 的 ETag；改密表单不保存到 SavedState 或偏好文件。 */
class OnlineAccountViewModel(private val app: VitiligoApplication, private val sessionId: String) : ViewModel() {
    private val service = P0Service(app.auth.boundToSession(sessionId))
    private val currentProfile get() = app.auth.session.value?.takeIf { !it.offline && it.sessionId == sessionId }?.profile
    var name by mutableStateOf(currentProfile?.displayName.orEmpty()); private set
    private var etag: String? = null
    var busy by mutableStateOf(false); private set
    var message by mutableStateOf<String?>(null); private set
    var sessionExpired by mutableStateOf(false); private set
    init { if (currentProfile != null) load() }
    /** 读取服务器显示名与 ETag，为后续资料更新获取当前版本。 */
    private suspend fun readProfile() {
        val result = service.me()
        name = requireNotNull(result.body).asJsonObject["displayName"].asString
        etag = result.etag
    }
    /** 通过统一忙碌与错误处理流程加载当前账号资料。 */
    fun load() = operate { readProfile() }
    /** 校验显示名并携带资料版本更新，随后刷新会话中的个人资料。 */
    fun saveName(value: String) = operate {
        require(currentProfile?.role == AccountRole.PATIENT) { "当前账号无法修改显示名。" }
        require(value.trim().length in 1..128) { "请输入 1～128 个字符的显示名。" }
        if (etag == null) readProfile()
        require(currentProfile?.role == AccountRole.PATIENT) { "当前账号无法修改显示名。" }
        val result = service.updateProfile(JsonObject().apply { addProperty("displayName", value.trim()) }, requireNotNull(etag) { "暂时无法更新显示名，请稍后重试。" })
        etag = result.etag; name = requireNotNull(result.body).asJsonObject["displayName"].asString
        app.auth.reloadProfile()
        message = "显示名已更新"
    }
    /** 校验新密码长度后提交改密请求，并提示其他会话已失效。 */
    fun changePassword(current: String, next: String) = operate {
        require(next.length >= 12 && next.toByteArray(Charsets.UTF_8).size <= 72) { "新密码至少 12 个字符，编码后最多 72 字节。" }
        service.changePassword(JsonObject().apply { addProperty("currentPassword", current); addProperty("newPassword", next) }, UUID.randomUUID().toString())
        message = "密码已修改，其他设备上的登录已失效。"
    }
    /** 防止重复提交，在 ViewModel 协程中执行操作并统一更新反馈。 */
    private fun operate(action: suspend () -> Unit) {
        if (busy) return
        busy = true; message = null
        viewModelScope.launch {
            try { action() } catch (error: CancellationException) { throw error
            } catch (error: BackendException) {
                if (error.status == 401 && error.code == "SESSION_EXPIRED") sessionExpired = true
                message = "${error.message}${error.requestId?.let { "（请求ID：$it）" }.orEmpty()}"
                if (error.status == 412) etag = null
            } catch (error: IllegalArgumentException) { message = error.message ?: "请检查输入内容。"
            } catch (_: Exception) { message = "操作未完成，请稍后重试。"
            } finally { busy = false }
        }
    }
}

@Composable
internal fun onlineAccountViewModel(session: AuthSession): OnlineAccountViewModel {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    return viewModel(key = session.sessionId, factory = remember(app, session.sessionId) {
        object : ViewModelProvider.Factory {
            /** 创建绑定当前会话的账号状态容器，避免切换账号后复用旧资料。 */
            @Suppress("UNCHECKED_CAST") override fun <T : ViewModel> create(modelClass: Class<T>): T = OnlineAccountViewModel(app, session.sessionId) as T
        }
    })
}

/** 在线患者可编辑显示名，医生的显示名由医院维护。 */
@Composable
fun OnlineAccountPanel(session: AuthSession, vm: OnlineAccountViewModel = onlineAccountViewModel(session)) {
    if (session.offline) return
    val canEditName = session.profile.role == AccountRole.PATIENT
    var editing by remember(session.sessionId) { mutableStateOf(false) }
    var changing by remember(session.sessionId) { mutableStateOf(false) }
    var name by remember(session.sessionId) { mutableStateOf("") }
    var current by remember(session.sessionId) { mutableStateOf("") }
    var next by remember(session.sessionId) { mutableStateOf("") }
    AccountSection("账号与安全") {
        if (canEditName) {
            val displayName = vm.name.ifBlank { session.profile.displayName }.accountLabel()
            AccountActionRow(Glyph.ACCOUNT, "修改显示名", displayName ?: "设置账号显示名", !vm.busy) {
                name = displayName.orEmpty()
                editing = true
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
        AccountActionRow(Glyph.CHECK, "修改密码", "更新账号登录密码", !vm.busy) { changing = true }
    }
    if(vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    vm.message?.let { Text(it) }
    if(editing && canEditName) AlertDialog(onDismissRequest = { editing = false }, title = { Text("修改显示名") },
        text = { OutlinedTextField(name, { name = it.take(128) }, label = { Text("显示名") }, singleLine = true) },
        confirmButton = { TextButton(onClick = { vm.saveName(name); editing = false }, enabled = name.isNotBlank()) { Text("保存") } },
        dismissButton = { TextButton(onClick = { editing = false }) { Text("取消") } })
    if(changing) AlertDialog(onDismissRequest = { changing = false; current = ""; next = "" }, title = { Text("修改密码") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("新密码至少 12 个字符，编码后最多 72 字节。修改后，其他设备上的登录会失效。")
            PasswordInput(current, { current = it }, label = "当前密码", modifier = Modifier.fillMaxWidth())
            PasswordInput(next, { next = it }, label = "新密码", modifier = Modifier.fillMaxWidth())
        } }, confirmButton = { TextButton(onClick = { vm.changePassword(current, next); current = ""; next = ""; changing = false }, enabled = current.isNotBlank() && next.length >= 12) { Text("修改密码") } },
        dismissButton = { TextButton(onClick = { changing = false; current = ""; next = "" }) { Text("取消") } })
}

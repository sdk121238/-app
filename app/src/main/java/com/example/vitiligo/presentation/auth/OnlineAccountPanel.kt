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
    var name by mutableStateOf(app.auth.session.value?.profile?.displayName.orEmpty()); private set
    private var etag: String? = null
    var busy by mutableStateOf(false); private set
    var message by mutableStateOf<String?>(null); private set
    init { load() }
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
        require(value.trim().length in 1..128) { "显示名应为1～128个字符" }
        if (etag == null) readProfile()
        val result = service.updateProfile(JsonObject().apply { addProperty("displayName", value.trim()) }, requireNotNull(etag) { "服务器未返回资料版本" })
        etag = result.etag; name = requireNotNull(result.body).asJsonObject["displayName"].asString
        app.auth.reloadProfile()
        message = "显示名已更新"
    }
    /** 校验新密码长度后提交改密请求，并提示其他会话已失效。 */
    fun changePassword(current: String, next: String) = operate {
        require(next.length >= 12 && next.toByteArray(Charsets.UTF_8).size <= 72) { "新密码至少12个字符，UTF-8编码不超过72字节" }
        service.changePassword(JsonObject().apply { addProperty("currentPassword", current); addProperty("newPassword", next) }, UUID.randomUUID().toString())
        message = "密码已修改，其他会话已失效"
    }
    /** 防止重复提交，在 ViewModel 协程中执行操作并统一更新反馈。 */
    private fun operate(action: suspend () -> Unit) {
        if (busy) return
        busy = true; message = null
        viewModelScope.launch {
            try { action() } catch (error: CancellationException) { throw error
            } catch (error: BackendException) { message = "${error.message}${error.requestId?.let { "（请求ID：$it）" }.orEmpty()}"; if(error.status == 412) etag = null
            } catch (error: Exception) { message = error.message ?: "操作失败，请重试"
            } finally { busy = false }
        }
    }
}

/** 展示在线账号资料和服务地址，提供修改显示名与密码的表单。 */
@Composable
fun OnlineAccountPanel(session: AuthSession) {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    val vm = viewModel<OnlineAccountViewModel>(key = session.sessionId, factory = remember(app, session.sessionId) {
        object : ViewModelProvider.Factory {
            /** 创建绑定当前会话的账号状态容器，避免切换账号后复用旧资料。 */
            @Suppress("UNCHECKED_CAST") override fun <T : ViewModel> create(modelClass: Class<T>): T = OnlineAccountViewModel(app, session.sessionId) as T
        }
    })
    var editing by remember { mutableStateOf(false) }
    var changing by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var current by remember { mutableStateOf("") }
    var next by remember { mutableStateOf("") }
    AccountSection("账号与安全") {
        AccountDetailRow(Glyph.PATIENT, "登录账号", session.profile.account)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        AccountActionRow(Glyph.PATIENT, "修改显示名", vm.name.ifBlank { session.profile.displayName }, !vm.busy) {
            name = vm.name; editing = true
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        AccountActionRow(Glyph.CHECK, "修改密码", "管理登录密码，保护账号安全", !vm.busy) { changing = true }
    }
    AccountSection("服务连接") {
        AccountDetailRow(Glyph.TASKS, "服务器地址", app.backendSettings.baseUrl)
    }
    if(vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    vm.message?.let { Text(it) }
    if(editing) AlertDialog(onDismissRequest = { editing = false }, title = { Text("修改显示名") },
        text = { OutlinedTextField(name, { name = it.take(128) }, label = { Text("显示名") }, singleLine = true) },
        confirmButton = { TextButton(onClick = { vm.saveName(name); editing = false }, enabled = name.isNotBlank()) { Text("保存") } },
        dismissButton = { TextButton(onClick = { editing = false }) { Text("取消") } })
    if(changing) AlertDialog(onDismissRequest = { changing = false; current = ""; next = "" }, title = { Text("修改密码") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("新密码至少12个字符，最多72个UTF-8字节。修改后其他会话将失效。")
            PasswordInput(current, { current = it }, label = "当前密码", modifier = Modifier.fillMaxWidth())
            PasswordInput(next, { next = it }, label = "新密码", modifier = Modifier.fillMaxWidth())
        } }, confirmButton = { TextButton(onClick = { vm.changePassword(current, next); current = ""; next = ""; changing = false }, enabled = current.isNotBlank() && next.length >= 12) { Text("修改密码") } },
        dismissButton = { TextButton(onClick = { changing = false; current = ""; next = "" }) { Text("取消") } })
}

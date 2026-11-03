package com.example.vitiligo.presentation.auth

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.domain.auth.*
import com.example.vitiligo.presentation.components.InfoCard
import com.example.vitiligo.presentation.components.PageHeading
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** 提交任务归 ViewModel 持有，旋转不重复登录；UI 不持久保存密码。 */
class AuthViewModel(private val repository: AuthRepository) : ViewModel() {
    val offlineMode = repository.offlineMode
    var busy by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    fun login(account: String, password: String, role: AccountRole) = operate { repository.login(LoginRequest(account, password, role)) }
    fun offline() = operate { repository.continueOffline() }
    fun logout() = operate { repository.logout() }
    private fun operate(action: suspend () -> Unit) {
        if (busy) return
        busy = true; error = null
        viewModelScope.launch {
            try { action() } catch (e: CancellationException) { throw e
            } catch (e: Exception) { error = when (e) {
                is AuthException -> when(e.code) {
                    AuthErrorCode.INVALID_CREDENTIALS -> "账号或密码错误"
                    AuthErrorCode.ACCOUNT_DISABLED -> "账号暂不可用，请联系管理员"
                    AuthErrorCode.SESSION_EXPIRED -> "登录已过期，请重新登录"
                    AuthErrorCode.NETWORK_UNAVAILABLE -> "网络不可用，请稍后重试"
                    AuthErrorCode.SERVER_ERROR -> "服务暂不可用，请稍后重试"
                }
                is IllegalArgumentException -> e.message
                else -> "操作未完成，请稍后重试。"
            }
            } finally { busy = false }
        }
    }
}

@Composable
private fun authViewModel(): AuthViewModel {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    return viewModel(factory = remember(app) { object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = AuthViewModel(app.auth) as T
    } })
}

/** 原生登录入口：离线可直接使用，角色选项用于未来统一客户端，不声称身份已经校验。 */
@Composable
fun LoginScreen() {
    val vm = authViewModel()
    var account by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") } // 不进入 savedInstanceState 或偏好文件。
    var role by rememberSaveable { mutableStateOf(AccountRole.PATIENT) }
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Spacer(Modifier.height(12.dp))
        PageHeading("欢迎使用", "白癜风数字化随访")
        if(vm.offlineMode) InfoCard("离线模式 · 身份未验证", "当前不校验密码，也不连接服务器。所有身份共用本机病例与照片，不代表真实医院账号权限。")
        else InfoCard("统一账号登录", "请使用已开通的账号，身份与权限以服务器返回为准。")
        Text("使用身份", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FilterChip(selected = role == AccountRole.PATIENT, onClick = { role = AccountRole.PATIENT }, enabled = !vm.busy, label = { Text("患者") })
            FilterChip(selected = role == AccountRole.HOSPITAL_STAFF, onClick = { role = AccountRole.HOSPITAL_STAFF }, enabled = !vm.busy, label = { Text("医院工作人员") })
        }
        OutlinedTextField(account, { account = it.take(128) }, label = { Text("账号或本机称呼") }, singleLine = true, enabled = !vm.busy, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(password, { password = it }, label = { Text(if(vm.offlineMode) "密码（离线可不填）" else "密码") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            enabled = !vm.busy, modifier = Modifier.fillMaxWidth())
        vm.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Button(onClick = { vm.login(account, password, role); password = "" }, enabled = !vm.busy && account.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text(if(vm.busy) "正在进入…" else if(vm.offlineMode) "离线进入" else "登录") }
        if(vm.offlineMode) {
            OutlinedButton(onClick = { password = ""; vm.offline() }, enabled = !vm.busy, modifier = Modifier.fillMaxWidth()) { Text("直接离线使用") }
            Text("账号将来由后端统一验证；当前仅保存本机身份摘要，不上传密码。", style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** 账户摘要与退出入口；退出只清除会话，数据仍由现有病例模块管理。 */
@Composable
fun AccountScreen(session: AuthSession) {
    val vm = authViewModel()
    var confirm by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        PageHeading("我的账号", "统一客户端")
        if(session.offline) InfoCard("离线模式 · 身份未验证", "当前身份仅用于本机展示；没有云端认证、权限审核或账号数据隔离。")
        else InfoCard("已登录", "账号信息与权限由服务器提供。")
        Text("称呼：${session.profile.displayName}", style = MaterialTheme.typography.titleMedium)
        Text("身份：${when(session.profile.role) { AccountRole.PATIENT -> "患者"; AccountRole.HOSPITAL_STAFF -> if(session.offline) "医院工作人员（离线演示）" else "医院工作人员"; AccountRole.GUEST -> "本机访客" }}")
        if(session.offline) Text("病例、病灶、采集和历史共用本机数据；退出或切换身份不会清除这些数据。")
        vm.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        OutlinedButton(onClick = { confirm = true }, enabled = !vm.busy, modifier = Modifier.fillMaxWidth()) { Text("退出登录 / 切换身份") }
    }
    if (confirm) AlertDialog(onDismissRequest = { if(!vm.busy) confirm = false }, title = { Text("退出当前身份？") },
        text = { Text("将返回登录页，患者资料、照片、草稿及历史记录保留在本机。") },
        confirmButton = { TextButton(onClick = { vm.logout(); confirm = false }, enabled = !vm.busy) { Text("退出") } },
        dismissButton = { TextButton(onClick = { confirm = false }, enabled = !vm.busy) { Text("取消") } })
}

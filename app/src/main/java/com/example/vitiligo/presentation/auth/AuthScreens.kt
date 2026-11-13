package com.example.vitiligo.presentation.auth

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.vitiligo.BuildConfig
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.data.remote.BackendSettings
import com.example.vitiligo.domain.auth.*
import com.example.vitiligo.presentation.components.InfoCard
import com.example.vitiligo.presentation.components.PageHeading
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

/** 提交任务归 ViewModel 持有，旋转不重复登录；UI 不持久保存密码。 */
class AuthViewModel(private val repository: AuthRepository) : ViewModel() {
    val offlineMode = repository.offlineMode
    var busy by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    var cooldownSeconds by mutableIntStateOf(0); private set
    /** 登录页只提交凭据，身份由服务器确认。 */
    fun login(account: String, password: String) {
        if (cooldownSeconds == 0) operate { repository.login(LoginRequest(account, password)) }
    }
    /** 切换到原有离线工作区，并复用认证操作的忙碌与错误处理。 */
    fun offline() = operate { repository.continueOffline() }
    /** 执行退出登录，并让界面观察认证状态变化。 */
    fun logout() = operate { repository.logout() }
    /** 防止认证操作重复提交，统一转换错误并处理服务端重试倒计时。 */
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
                is IllegalArgumentException -> e.message ?: "请检查输入内容"
                else -> "操作未完成，请稍后重试。"
            } + if(e is AuthException) e.requestId?.let { "（请求ID：$it）" }.orEmpty() else ""
                if(e is AuthException && e.retryAfterSeconds != null) {
                    cooldownSeconds = e.retryAfterSeconds.coerceIn(0, 3600).toInt()
                    viewModelScope.launch { while(cooldownSeconds > 0) { delay(1000); cooldownSeconds-- } }
                }
            } finally { busy = false }
        }
    }
}

/** 从应用认证仓库获取生命周期内复用的认证状态容器。 */
@Composable
internal fun authViewModel(): AuthViewModel {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    return viewModel(factory = remember(app) { object : ViewModelProvider.Factory {
        /** 为认证页面创建使用应用认证仓库的 ViewModel。 */
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = AuthViewModel(app.auth) as T
    } })
}

/** 原生登录入口：服务器个人账号使用真实密码，原有离线工作区有独立入口。 */
@Composable
fun LoginScreen() {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    val vm = authViewModel()
    var account by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") } // 不进入 savedInstanceState 或偏好文件。
    var setupOpen by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Spacer(Modifier.height(12.dp))
        Box(if (BuildConfig.DEBUG) Modifier.pointerInput(vm.busy) {
            detectTapGestures(onLongPress = { if (!vm.busy) setupOpen = true })
        } else Modifier) {
            PageHeading("欢迎使用", "白癜风数字化随访")
        }
        InfoCard("账号登录", "请使用已开通的账号登录。患者或医生身份由服务器确认。")
        OutlinedTextField(account, { account = it.take(128) }, label = { Text("账号") }, singleLine = true, enabled = !vm.busy, modifier = Modifier.fillMaxWidth())
        PasswordInput(password, { password = it }, label = "密码",
            enabled = !vm.busy, modifier = Modifier.fillMaxWidth())
        vm.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Button(onClick = {
            vm.login(account, password)
            password = ""
        }, enabled = !vm.busy && vm.cooldownSeconds == 0 && account.isNotBlank() && password.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text(if(vm.busy) "正在登录…" else if(vm.cooldownSeconds > 0) "${vm.cooldownSeconds} 秒后重试" else "登录") }
        OutlinedButton(onClick = { password = ""; vm.offline() }, enabled = !vm.busy, modifier = Modifier.fillMaxWidth()) { Text("进入离线工作区") }
        Text("离线使用无需登录。记录仅保存在此设备上，与线上账号的数据分开保存。", style = MaterialTheme.typography.bodySmall)
    }
    if (BuildConfig.DEBUG && setupOpen) {
        IntegrationSetupDialog(app.backendSettings, onDismiss = { setupOpen = false }, onSaved = {
            password = ""
            setupOpen = false
        })
    }
}

/** 联调地址仅在调试版登录页的长按入口内可见。 */
@Composable
private fun IntegrationSetupDialog(settings: BackendSettings, onDismiss: () -> Unit, onSaved: () -> Unit) {
    var address by remember { mutableStateOf(settings.baseUrl) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("联调设置") },
        text = {
            OutlinedTextField(address, { address = it; error = null }, label = { Text("服务器 API 地址") },
                singleLine = true, modifier = Modifier.fillMaxWidth(), isError = error != null,
                supportingText = { error?.let { Text(it) } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
        },
        confirmButton = {
            TextButton(onClick = {
                try {
                    settings.baseUrl = address
                    onSaved()
                } catch (failure: Exception) {
                    error = failure.message ?: "无法保存联调设置"
                }
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

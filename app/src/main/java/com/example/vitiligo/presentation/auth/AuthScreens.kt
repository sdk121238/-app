package com.example.vitiligo.presentation.auth

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
import kotlinx.coroutines.delay

/** 提交任务归 ViewModel 持有，旋转不重复登录；UI 不持久保存密码。 */
class AuthViewModel(private val repository: AuthRepository) : ViewModel() {
    val offlineMode = repository.offlineMode
    var busy by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    var cooldownSeconds by mutableIntStateOf(0); private set
    /** 冷却结束后提交账号凭据与角色，通过统一流程更新认证状态。 */
    fun login(account: String, password: String, role: AccountRole) { if(cooldownSeconds == 0) operate { repository.login(LoginRequest(account, password, role)) } }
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
    var address by rememberSaveable { mutableStateOf(app.backendSettings.baseUrl) }
    var addressError by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Spacer(Modifier.height(12.dp))
        PageHeading("欢迎使用", "白癜风数字化随访")
        InfoCard("账号登录", "使用后端开通的患者或医生账号。身份由服务器确认；云端账号与原有离线病例分开保存。")
        OutlinedTextField(address, { address = it; addressError = null }, label = { Text("服务器 API 地址") },
            supportingText = { Text("USB 联调示例：http://127.0.0.1:8080/api/v1") }, singleLine = true, enabled = !vm.busy, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(account, { account = it.take(128) }, label = { Text("账号") }, singleLine = true, enabled = !vm.busy, modifier = Modifier.fillMaxWidth())
        PasswordInput(password, { password = it }, label = "密码",
            enabled = !vm.busy, modifier = Modifier.fillMaxWidth())
        vm.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        addressError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Button(onClick = {
            try { app.backendSettings.baseUrl = address; vm.login(account, password, AccountRole.PATIENT); password = "" }
            catch (error: Exception) { addressError = error.message ?: "服务器地址无效" }
        }, enabled = !vm.busy && vm.cooldownSeconds == 0 && account.isNotBlank() && password.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text(if(vm.busy) "正在登录…" else if(vm.cooldownSeconds > 0) "${vm.cooldownSeconds}秒后重试" else "登录服务器") }
        OutlinedButton(onClick = { password = ""; vm.offline() }, enabled = !vm.busy, modifier = Modifier.fillMaxWidth()) { Text("使用原有离线工作区") }
        Text("离线工作区无需账号，不会自动上传旧病例。登录后可在“数据管理”主动同步当前账号的病例。", style = MaterialTheme.typography.bodySmall)
    }
}

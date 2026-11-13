package com.example.vitiligo.presentation.auth

import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.presentation.components.PageHeading

/** 设备解锁开关按服务器和账号所属的工作区保存。 */
internal fun doctorUnlockEnabled(app: VitiligoApplication): Boolean =
    Build.VERSION.SDK_INT >= 30 && app.getSharedPreferences("doctor_unlock", Context.MODE_PRIVATE)
        .getBoolean(app.workspace.id, false)

/** 启用时要求设备已有可用生物识别或设备锁。 */
@RequiresApi(30)
@Composable
internal fun DoctorUnlockSetting() {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    val key = app.workspace.id
    val settings = remember(app) { app.getSharedPreferences("doctor_unlock", Context.MODE_PRIVATE) }
    val available = remember(app) {
        app.getSystemService(BiometricManager::class.java)?.canAuthenticate(authenticators) == BiometricManager.BIOMETRIC_SUCCESS
    }
    var enabled by remember(key) { mutableStateOf(settings.getBoolean(key, false)) }
    AccountSection("快捷解锁") {
        ListItem(headlineContent = { Text("生物识别解锁") }, supportingContent = {
            Text(if (available) "应用冷启动时，用设备生物识别或锁屏凭据恢复已登录会话。"
                else "请先在系统设置中配置生物识别或锁屏凭据。")
        }, trailingContent = {
            Switch(checked = enabled, enabled = available || enabled, onCheckedChange = {
                settings.edit().putBoolean(key, it).apply()
                enabled = it
            })
        })
    }
}

@RequiresApi(30)
private val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL

/** 系统验证成功后显示已登录的医生工作区。 */
@RequiresApi(30)
@Composable
internal fun DoctorUnlockScreen(onUnlocked: () -> Unit) {
    val context = LocalContext.current
    val vm = authViewModel()
    var message by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf(false) }
    var cancellation by remember { mutableStateOf<CancellationSignal?>(null) }
    val unlocked by rememberUpdatedState(onUnlocked)
    DisposableEffect(Unit) { onDispose { cancellation?.cancel() } }

    /** 由系统弹窗验证指纹等凭据，取消时继续锁定工作区。 */
    fun unlock() {
        val manager = context.getSystemService(BiometricManager::class.java)
        if (manager?.canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
            message = "设备验证暂不可用，请重新登录账号。"
            return
        }
        val signal = CancellationSignal()
        cancellation = signal
        message = null
        pending = true
        BiometricPrompt.Builder(context).setTitle("解锁医生工作台")
            .setAllowedAuthenticators(authenticators).build()
            .authenticate(signal, context.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                /** 系统确认身份后恢复当前会话的导航。 */
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    if (!signal.isCanceled) unlocked()
                }
                /** 失败或取消后允许重试或重新登录。 */
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    pending = false
                    message = errString.toString()
                }
            })
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        PageHeading("解锁医生工作台", "设备身份验证")
        Button(onClick = ::unlock, enabled = !pending && !vm.busy, modifier = Modifier.fillMaxWidth()) { Text("验证身份") }
        OutlinedButton(onClick = { cancellation?.cancel(); vm.logout() }, enabled = !vm.busy) { Text("重新登录账号") }
        (vm.error ?: message)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

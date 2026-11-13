package com.example.vitiligo.presentation.auth

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.vitiligo.BuildConfig
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.data.sync.SyncRules
import com.example.vitiligo.domain.auth.AccountRole
import com.example.vitiligo.domain.auth.AuthSession
import com.example.vitiligo.presentation.components.AppGlyph
import com.example.vitiligo.presentation.components.ClinicStatusTone
import com.example.vitiligo.presentation.components.Glyph
import com.example.vitiligo.presentation.components.InfoCard
import com.example.vitiligo.presentation.components.PageHeading
import com.example.vitiligo.presentation.components.StatusPill
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

internal enum class AccountExit(val title: String, val action: String) {
    LEAVE_OFFLINE("离开离线模式？", "返回登录页"),
    SIGN_OUT("退出登录？", "退出登录"),
    SWITCH("切换账号？", "切换账号"),
    SIGN_IN_AGAIN("重新登录？", "前往登录"),
}

/** 个人名片、工作区和账号操作分组展示；退出仍保留病例，不改变认证或数据隔离规则。 */
@Composable
fun AccountScreen(session: AuthSession, onAudit: (() -> Unit)? = null) {
    val vm = authViewModel()
    val app = LocalContext.current.applicationContext as VitiligoApplication
    val isDoctor = !session.offline && session.profile.role == AccountRole.HOSPITAL_STAFF
    val reauthenticationSessionId by app.auth.reauthenticationSessionId.collectAsStateWithLifecycle()
    val expiryMarked = !session.offline && reauthenticationSessionId == session.sessionId
    val onlineVm = if (session.offline || expiryMarked) null else onlineAccountViewModel(session)
    val needsSignIn = expiryMarked || onlineVm?.sessionExpired == true
    var confirmation by rememberSaveable(session.sessionId) { mutableStateOf<AccountExit?>(null) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        PageHeading("我的", "账号与安全")
        AccountProfileCard(session, needsSignIn)
        if (needsSignIn) {
            InfoCard("登录已过期", "记录仍保存在此设备上。请使用原账号重新登录以继续同步。")
            Button(onClick = { confirmation = AccountExit.SIGN_IN_AGAIN }, enabled = !vm.busy,
                modifier = Modifier.fillMaxWidth()) { Text("重新登录") }
        }
        if (isDoctor) {
            AccountSection("医生资料") {
                AccountDetailRow(Glyph.ACCOUNT, "显示名", "显示名由医院维护。")
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                AccountDetailRow(Glyph.ACCOUNT, "执业资料", "请联系医院管理员补充医院、科室及职称。")
            }
        }
        AccountSection("数据与记录") {
            AccountDetailRow(Glyph.TASKS, "本机数据",
                when {
                    session.offline -> "离线记录保存在此设备上。"
                    needsSignIn -> "此设备上的记录仍可使用。重新登录后可继续同步。"
                    isDoctor -> "本机病例按账号保存。可在“患者”切换在线病例，在“今日”查看同步详情。"
                    else -> "病例和采集按账号保存。可在“今日”打开“同步详情”。"
                })
            if (isDoctor && onAudit != null) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                AccountActionRow(Glyph.DOCUMENT, "审计记录", "查看本机操作记录", true, onAudit)
            }
        }
        if (onlineVm != null && !needsSignIn) OnlineAccountPanel(session, onlineVm)
        if (isDoctor && !needsSignIn && Build.VERSION.SDK_INT >= 30) {
            DoctorUnlockSetting()
        }
        vm.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (session.offline) {
            OutlinedButton(onClick = { confirmation = AccountExit.LEAVE_OFFLINE },
                enabled = !vm.busy, modifier = Modifier.fillMaxWidth()) {
                Text("返回登录页")
            }
        } else {
            OutlinedButton(onClick = { confirmation = AccountExit.SWITCH }, enabled = !vm.busy,
                modifier = Modifier.fillMaxWidth()) { Text("切换账号") }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            val colors = MaterialTheme.colorScheme
            OutlinedButton(
                onClick = { confirmation = AccountExit.SIGN_OUT },
                enabled = !vm.busy,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.error),
                border = BorderStroke(1.dp, if (vm.busy) colors.outlineVariant else colors.error),
            ) { Text("退出登录") }
        }
        Text("白癜风数字化随访  ·  V${BuildConfig.VERSION_NAME}",
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 8.dp),
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    confirmation?.let { exit ->
        AccountExitConfirmation(session, exit) { confirmation = null }
    }
}

/** 退出、切换和重新登录共用确认步骤，并显示当前工作区的待同步数量。 */
@Composable
internal fun AccountExitConfirmation(session: AuthSession, exit: AccountExit, onDismiss: () -> Unit) {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    val vm = authViewModel()
    val pendingCount by remember(app, session.sessionId) {
        if (session.offline) flowOf(0) else {
            val expectedId = SyncRules.workspace(app.backendSettings.baseUrl, session.profile.id)
            app.workspace.takeIf { it.id == expectedId }?.database?.sync()?.observeUploadQueue()
                ?.map { records -> records.size }
                ?.catch { emit(-1) }
                ?: flowOf(-1)
        }
    }.collectAsStateWithLifecycle(initialValue = null)
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = { if (!vm.busy) onDismiss() },
        title = { Text(exit.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (session.offline) {
                    Text("患者资料、照片、草稿和随访记录将保留在本机。")
                    Text("返回登录页后，可再次进入离线模式。")
                } else {
                    when (val count = pendingCount) {
                        null -> Text("正在读取待同步记录数量…")
                        -1 -> Text("暂时无法读取待同步记录数量。")
                        0 -> Text("待同步采集记录：0 条")
                        else -> InfoCard("待同步采集记录：$count 条", "这些记录尚未上传，将继续保存在此设备上。")
                    }
                    Text("患者资料、照片、草稿和随访记录将保留在本机，重新登录此账号后可继续使用。")
                    if (exit == AccountExit.SWITCH) Text("返回登录页后，可使用其他账号登录。")
                    Text("使用同一账号登录后，可在“今日”打开“同步详情”继续处理。")
                }
            }
        },
        confirmButton = {
            val confirm = {
                if (app.auth.session.value?.sessionId == session.sessionId) vm.logout()
                onDismiss()
            }
            val enabled = !vm.busy && (session.offline || pendingCount != null)
            if (exit == AccountExit.SIGN_OUT) {
                Button(onClick = confirm, enabled = enabled,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = colors.onError)) {
                    Text(exit.action)
                }
            } else TextButton(onClick = confirm, enabled = enabled) { Text(exit.action) }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !vm.busy) { Text("取消") } },
    )
}

/** 隐藏服务器引导账号的占位文本，仅用于界面显示。 */
internal fun String.accountLabel(): String? = trim().takeIf {
    it.isNotEmpty() && !it.equals("local-owner", ignoreCase = true)
}

/** 名片允许长显示名自然换行，在线身份只取会话角色。 */
@Composable
private fun AccountProfileCard(session: AuthSession, needsSignIn: Boolean) {
    val colors = MaterialTheme.colorScheme
    val (fallbackName, roleLabel) = if (session.offline) {
        "离线访客" to "未登录线上账号"
    } else when (session.profile.role) {
        AccountRole.PATIENT -> "患者账号" to "患者"
        AccountRole.HOSPITAL_STAFF -> "医生账号" to "医生"
        AccountRole.GUEST -> "账号" to "访客"
    }
    OutlinedCard(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        colors = CardDefaults.outlinedCardColors(containerColor = colors.surface)) {
        Row(Modifier.fillMaxWidth().padding(18.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Surface(shape = CircleShape, color = colors.primaryContainer, modifier = Modifier.size(48.dp)) {
                Box(contentAlignment = Alignment.Center) { AppGlyph(Glyph.ACCOUNT, tint = colors.onPrimaryContainer) }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val displayName = if (session.offline) null else session.profile.displayName.accountLabel()
                Text(displayName ?: fallbackName, style = MaterialTheme.typography.titleLarge)
                StatusPill(roleLabel, if (session.offline || needsSignIn) ClinicStatusTone.WAITING else ClinicStatusTone.BRAND)
                if (!session.offline) {
                    Text(if (needsSignIn) "上次登录时的账号角色" else "账号角色由服务器确认",
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
            }
        }
    }
}

/** 分组标题与白色卡片共用间距，内容通过插槽复用到在线账号面板。 */
@Composable
internal fun AccountSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, Modifier.padding(start = 4.dp), style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = MaterialTheme.shapes.medium) { Column(content = content) }
    }
}

/** 信息项优先给予文本宽度，支持长内容和大字号换行。 */
@Composable
internal fun AccountDetailRow(icon: Glyph, title: String, description: String) {
    Row(Modifier.fillMaxWidth().padding(18.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.shapes.small),
            contentAlignment = Alignment.Center) { AppGlyph(icon) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** 整行可点击且遵循忙碌状态，比窄按钮更易操作；装饰箭头无需单独朗读。 */
@Composable
internal fun AccountActionRow(icon: Glyph, title: String, description: String, enabled: Boolean, onClick: () -> Unit) {
    Surface(onClick = onClick, enabled = enabled, color = MaterialTheme.colorScheme.surface) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { AccountDetailRow(icon, title, description) }
            Text("›", Modifier.padding(end = 20.dp), style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

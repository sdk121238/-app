package com.example.vitiligo.presentation.auth

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.vitiligo.BuildConfig
import com.example.vitiligo.domain.auth.AccountRole
import com.example.vitiligo.domain.auth.AuthSession
import com.example.vitiligo.presentation.components.AppGlyph
import com.example.vitiligo.presentation.components.Glyph
import com.example.vitiligo.presentation.components.PageHeading

/** 个人名片、工作区和账号操作分组展示；退出仍保留病例，不改变认证或数据隔离规则。 */
@Composable
fun AccountScreen(session: AuthSession) {
    val vm = authViewModel()
    var confirm by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)) {
        PageHeading("我的", "白癜风数字化随访")
        AccountProfileCard(session)
        AccountSection("当前工作区") {
            AccountDetailRow(Glyph.TASKS, if (session.offline) "本机离线工作区" else "个人云端工作区",
                if (session.offline) "患者资料、照片和随访历史保存在本机，可离线使用。"
                else "病例按账号与服务器独立保存，前往“数据管理”主动同步。")
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            AccountDetailRow(Glyph.CHECK, if (session.offline) "身份尚未验证" else "数据与账号隔离",
                if (session.offline) "离线身份仅供本机展示，共用本机病例，不代表云端认证或医院授权。"
                else "原有离线病例保留在独立工作区，不会自动上传到此账号。")
        }
        if (!session.offline) OnlineAccountPanel(session)
        vm.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            OutlinedButton(onClick = { confirm = true }, enabled = !vm.busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), shape = MaterialTheme.shapes.medium) {
                Text(if (session.offline) "离开离线工作区 / 登录账号" else "退出登录 / 切换账号")
            }
            Text("退出后，本机资料与随访记录仍会保留", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text("白癜风数字化随访  ·  V${BuildConfig.VERSION_NAME}",
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 8.dp),
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (confirm) AlertDialog(onDismissRequest = { if (!vm.busy) confirm = false },
        title = { Text(if (session.offline) "离开离线工作区？" else "退出当前账号？") },
        text = { Text("将返回登录页，患者资料、照片、草稿及历史记录保留在本机。") },
        confirmButton = { TextButton(onClick = { vm.logout(); confirm = false }, enabled = !vm.busy) { Text("退出") } },
        dismissButton = { TextButton(onClick = { confirm = false }, enabled = !vm.busy) { Text("取消") } })
}

/** 名片允许长显示名自然换行，身份徽标独占一行，避免小屏幕相互挤压。 */
@Composable
private fun AccountProfileCard(session: AuthSession) {
    val colors = MaterialTheme.colorScheme
    val role = when (session.profile.role) {
        AccountRole.PATIENT -> "患者"
        AccountRole.HOSPITAL_STAFF -> if (session.offline) "医生 · 离线演示" else "医生"
        AccountRole.GUEST -> "本机访客"
    }
    Card(shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.background(Brush.linearGradient(listOf(colors.primary, colors.onPrimaryContainer)))
            .fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Surface(shape = CircleShape, color = colors.onPrimary.copy(alpha = 0.18f), modifier = Modifier.size(64.dp)) {
                    Box(contentAlignment = Alignment.Center) { AppGlyph(Glyph.PATIENT, Modifier.size(32.dp), colors.onPrimary) }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(session.profile.displayName.ifBlank { "我的账号" }, style = MaterialTheme.typography.titleLarge,
                        color = colors.onPrimary, fontWeight = FontWeight.Bold)
                    Text(if (session.offline) "安心记录每一次变化" else "记录变化，持续随访",
                        style = MaterialTheme.typography.bodySmall, color = colors.onPrimary.copy(alpha = 0.85f))
                }
            }
            Surface(color = colors.onPrimary.copy(alpha = 0.16f), shape = MaterialTheme.shapes.small) {
                Text("$role  ·  ${if (session.offline) "离线模式" else "已登录"}",
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.labelMedium, color = colors.onPrimary)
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

/** 信息项优先给予文本宽度；无需对齐固定列宽，服务器地址和大字号均可换行。 */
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

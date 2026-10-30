/** 首页：突出标准采集主入口，统计直接订阅本机患者和待同步任务，不使用演示数据。 */
package com.example.vitiligo.presentation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.BuildConfig
import com.example.vitiligo.presentation.components.*

@Composable
fun HomeScreen(onPatients: () -> Unit, onUploadQueue: () -> Unit, onCalibrationTarget: () -> Unit) {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    val patients by remember(app) { app.patients.observeAll() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val tasks by remember(app) { app.uploads.observePending() }.collectAsStateWithLifecycle(initialValue = emptyList())
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        PageHeading("记录皮肤的变化", "白癜风数字化随访")
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primary)) {
            Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppGlyph(Glyph.CAMERA, tint = Color.White)
                    Text("本机离线采集", style = MaterialTheme.typography.labelLarge, color = Color.White)
                }
                Text("开始一次标准采集", style = MaterialTheme.typography.headlineSmall, color = Color.White)
                Text("选择患者与病灶，用照片记录每一次变化。", color = Color.White.copy(alpha = .88f), style = MaterialTheme.typography.bodyMedium)
                Button(onClick = onPatients, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp), colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = MaterialTheme.colorScheme.primary)) {
                    AppGlyph(Glyph.PLUS, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
                    Text(if (patients.isEmpty()) "创建患者并开始采集" else "选择患者并拍照")
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MetricCard("患者档案", patients.size.toString(), Modifier.weight(1f))
            MetricCard("待同步记录", tasks.size.toString(), Modifier.weight(1f))
        }
        Text("采集与随访", style = MaterialTheme.typography.titleLarge)
        HomeEntry("患者档案", "管理患者、病灶与历史记录", Glyph.PATIENT, onPatients)
        HomeEntry("标定贴与拍摄指导", "生成实际尺寸 PDF，了解标准拍摄方法", Glyph.TARGET, onCalibrationTarget)
        HomeEntry("本地记录与待上传任务", "查看已保存记录的队列状态", Glyph.TASKS, onUploadQueue)
        InfoCard("第一次使用", "先创建患者，再添加病灶。拍摄前可选择手机相机或 Orbbec Gemini；分析完成后保存到本机。")
        Text("V${BuildConfig.VERSION_NAME} · 离线版本，数据保存在本机。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 整张卡片可点击，避免只有小按钮可进入；标题和说明保持独立层级。 */
@Composable
private fun HomeEntry(title: String, description: String, glyph: Glyph, onClick: () -> Unit) {
    OutlinedCard(onClick = onClick, modifier = Modifier.fillMaxWidth(), colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(46.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape), contentAlignment = Alignment.Center) { AppGlyph(glyph) }
            Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.titleMedium); Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Text("›", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleLarge)
        }
    }
}

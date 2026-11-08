/** 首页：突出标准采集主入口，统计直接订阅本机草稿和已保存记录，不使用演示数据。 */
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.onEach

/** 订阅本机草稿与采集记录，展示统计及常用随访入口。 */
@Composable
fun HomeScreen(
    onPatients: () -> Unit,
    onUploadQueue: () -> Unit,
    onCalibrationTarget: () -> Unit,
    onCapture: (String, String?) -> Unit,
    onHistory: (String) -> Unit,
    onDrafts: () -> Unit,
) {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    val patients by remember(app) { app.patients.observeAll() }.collectAsStateWithLifecycle(initialValue = emptyList())
    var loadError by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var draftsLoaded by remember(retry) { mutableStateOf(false) }
    var capturesLoaded by remember(retry) { mutableStateOf(false) }
    val drafts by remember(app, retry) {
        app.drafts.observeAll().onEach { draftsLoaded = true }.catch { loadError = "草稿读取失败：${it.localizedMessage ?: "请重试"}" }
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val captures by remember(app, retry) {
        app.database.captures().observeAll().onEach { capturesLoaded = true }.catch { loadError = "已保存记录读取失败：${it.localizedMessage ?: "请重试"}" }
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val recentIds = remember(captures, drafts) {
        (captures.map { it.lesionId to it.capturedAt } + drafts.map { it.lesionId to it.capturedAt })
            .sortedByDescending { it.second }.distinctBy { it.first }.take(5).map { it.first }
    }
    val recent by produceState<List<Pair<String, String>>>(emptyList(), recentIds, patients, retry) {
        value = emptyList()
        try {
            value = recentIds.mapNotNull { id ->
                val lesion = app.lesions.get(id) ?: return@mapNotNull null
                val patient = app.patients.get(lesion.patientId) ?: return@mapNotNull null
                id to "${patient.name} · ${lesion.bodySite}"
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            loadError = "最近病灶读取失败：${failure.localizedMessage ?: "请重试"}"
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        PageHeading("记录皮肤的变化", "白癜风数字化随访")
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primary)) {
            Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppGlyph(Glyph.CAMERA, tint = Color.White)
                    Text("本机离线采集", style = MaterialTheme.typography.labelLarge, color = Color.White)
                }
                val target = recent.firstOrNull()
                val pending = target?.let { candidate -> drafts.firstOrNull { it.lesionId == candidate.first } }
                Text(if (target == null) "开始一次标准采集" else "继续上次随访", style = MaterialTheme.typography.headlineSmall, color = Color.White)
                Text(target?.second ?: "选择患者与病灶，用照片记录每一次变化。", color = Color.White.copy(alpha = .88f), style = MaterialTheme.typography.bodyMedium)
                Button(onClick = { if (target != null) onCapture(target.first, pending?.captureId) else onPatients() }, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp), colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = MaterialTheme.colorScheme.primary)) {
                    AppGlyph(Glyph.PLUS, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
                    Text(when { pending != null -> "继续这份草稿"; target != null -> "再次拍摄此病灶"; patients.isEmpty() -> "创建患者并开始采集"; else -> "选择患者并拍照" })
                }
                if (target != null) TextButton(onClick = onPatients) { Text("切换患者或病灶", color = Color.White) }
            }
        }
        HomeEntry("继续未完成采集 · ${if (draftsLoaded) drafts.size else "…"} 份草稿", "恢复照片与编辑进度，或管理未完成记录", Glyph.CAMERA, onDrafts)
        loadError?.let { message ->
            Text(message, color = MaterialTheme.colorScheme.error)
            TextButton(onClick = { loadError = null; retry++ }) { Text("重新读取") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MetricCard("未完成草稿", if (draftsLoaded) drafts.size.toString() else "—", Modifier.weight(1f))
            MetricCard("已保存记录", if (capturesLoaded) captures.size.toString() else "—", Modifier.weight(1f))
        }
        if (recent.isNotEmpty()) {
            Text("最近采集病灶", style = MaterialTheme.typography.titleLarge)
            recent.forEach { (lesionId, title) ->
                OutlinedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(title, style = MaterialTheme.typography.titleMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { onCapture(lesionId, null) }) { Text("再次拍照") }
                            TextButton(onClick = { onHistory(lesionId) }) { Text("查看历史") }
                        }
                    }
                }
            }
        }
        Text("采集与随访", style = MaterialTheme.typography.titleLarge)
        HomeEntry("患者档案", "管理患者、病灶与历史记录", Glyph.PATIENT, onPatients)
        HomeEntry("标定贴与拍摄指导", "生成实际尺寸 PDF，了解标准拍摄方法", Glyph.TARGET, onCalibrationTarget)
        HomeEntry("数据管理", "查看本机记录与本地任务信息", Glyph.TASKS, onUploadQueue)
        InfoCard("第一次使用", "先创建患者，再添加病灶。使用手机相机拍照；分析完成后保存到本机。")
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

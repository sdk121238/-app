package com.example.vitiligo.presentation.banlan

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import com.example.vitiligo.presentation.components.AppGlyph
import com.example.vitiligo.presentation.components.Glyph
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.room.withTransaction
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.data.local.toDomain
import com.google.gson.GsonBuilder
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** 导出经系统文件选择器由用户决定去处，删除前明确照片和草稿的数量。 */
@Composable
internal fun BanlanAccountPage(
    page: String, app: VitiligoApplication, reminders: BanlanReminderStore, notes: BanlanSpotNotes, onBack: () -> Unit,
    onPage: (String) -> Unit = {}, onReminder: () -> Unit = {}, onTutorial: () -> Unit = {}, onAbout: () -> Unit = {},
) {
    val prefs = remember(app) { app.getSharedPreferences("banlan_profile", Context.MODE_PRIVATE) }
    var nickname by rememberSaveable { mutableStateOf(prefs.getString("nickname", "我的斑斓").orEmpty()) }
    var batch by rememberSaveable { mutableStateOf(prefs.getString("patchBatch", "").orEmpty()) }
    val consentPreferences = remember(app) { app.getSharedPreferences("banlan_consents", Context.MODE_PRIVATE) }
    var consent by remember { mutableStateOf(consentPreferences.getBoolean("algorithm_improvement", false)) }
    var pendingConsent by remember { mutableStateOf<Boolean?>(null) }
    fun saveConsent(value: Boolean) {
        val history = org.json.JSONArray(consentPreferences.getString("history", "[]"))
        history.put(org.json.JSONObject().put("type", "algorithm_improvement").put("version", "1")
            .put("granted", value).put("at", System.currentTimeMillis()))
        if (consentPreferences.edit().putBoolean("algorithm_improvement", value).putString("history", history.toString()).commit()) {
            consent = value
        }
    }
    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var deleteCount by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val workspace = app.banlanWorkspace
    BackHandler(enabled = busy) { }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) {
            busy = true
            scope.launch {
                try {
                    exportBanlanArchive(app, notes, reminders, requireNotNull(app.contentResolver.openOutputStream(uri, "wt")))
                    feedback = "已导出脱敏照片、记录、草稿、备注和提醒设置"
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) {
                    feedback = "导出未完成，请重试"
                    withContext(Dispatchers.IO) { runCatching { app.contentResolver.delete(uri, null, null) } }
                } finally { busy = false }
            }
        }
    }
    val title = when (page) { "me" -> "我的"; "profile" -> "个人资料"; "patch" -> "我的小贴"; "login" -> "本机存储说明"; else -> "隐私与数据" }
    BanlanPage(title, onBack = if (busy || page == "me") null else onBack) {
        when (page) {
            "profile" -> {
                item { OutlinedTextField(nickname, { nickname = it.take(32) }, label = { Text("昵称") }, modifier = Modifier.fillMaxWidth()) }
                item { BanlanButton("保存昵称") { prefs.edit().putString("nickname", nickname.trim().ifBlank { "我的斑斓" }).apply(); onBack() } }
            }
            "patch" -> {
                item { Text("小贴规格 · ArUco 4×4 ID 0 · 标记边长 20 mm · 黑灰白色块") }
                item { Text("填写包装上的批次，保存在本机。拍照时仍会检查画面中的小贴。") }
                item { OutlinedTextField(batch, { batch = it.take(64) }, label = { Text("小贴批次") }, modifier = Modifier.fillMaxWidth()) }
                item { Button(enabled = batch.isNotBlank(), onClick = { prefs.edit().putString("patchBatch", batch.trim()).apply(); feedback = "已保存小贴批次" }) { Text("绑定到本机") } }
            }
            "login" -> {
                item { Text("当前为本机模式，照片和记录保存在这台手机。") }
                item { Text("账号与云同步将在后续版本接入。现在可从「隐私与数据」导出本机记录。") }
            }
            else -> {
                if (page == "me") {
                    item {
                        val name = prefs.getString("nickname", "我的斑斓").orEmpty().ifBlank { "我的斑斓" }
                        Surface(color = BanlanPlum, contentColor = Color.White, shape = MaterialTheme.shapes.extraLarge) {
                            Column(Modifier.fillMaxWidth().background(Brush.linearGradient(
                                listOf(BanlanPlum, Color(0xFF633C4C)))).padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Row(Modifier.fillMaxWidth().clickable { onPage("profile") }.heightIn(min = 54.dp),
                                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Surface(Modifier.size(48.dp), shape = CircleShape, color = Color(0xFFEBD3AE), contentColor = BanlanPlum) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(name.substring(0, name.offsetByCodePoints(0, 1)), style = MaterialTheme.typography.titleLarge)
                                        }
                                    }
                                    Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                                    Text("编辑  ›", style = MaterialTheme.typography.labelLarge)
                                }
                                HorizontalDivider(color = Color.White.copy(alpha = .2f))
                                Row(Modifier.fillMaxWidth().clickable { onPage("login") }.heightIn(min = 48.dp),
                                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Column(Modifier.weight(1f)) {
                                        Text("仅保存在本机", style = MaterialTheme.typography.titleSmall)
                                        Text("换机或卸载前，请先导出记录。", color = Color(0xFFF8EAE8),
                                            style = MaterialTheme.typography.bodySmall)
                                    }
                                    Text("说明  ›", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                    item {
                        Column {
                            BanlanSettingsHeading("拍摄与回访")
                            BanlanSettingsRow("我的小贴", Glyph.TARGET) { onPage("patch") }
                            BanlanSettingsRow("光谱设备管理", Glyph.USB, hint = "连接相机、关联旧记录或导出光谱") { onPage("spectral-camera") }
                            SpectrumImportEntry { open ->
                                BanlanSettingsRow("导入光谱看热力图", Glyph.DOCUMENT, hint = "HDR + BSQ · 支持近红外水分分析", onClick = open)
                            }
                            BanlanSettingsRow("提醒设置", Glyph.BELL, onClick = onReminder)
                            BanlanSettingsRow("拍摄指南", Glyph.CAMERA, onClick = onTutorial)
                        }
                    }
                } else {
                    item { Text("本机模式", style = MaterialTheme.typography.titleLarge) }
                    item { Text("照片、框选范围、测量结果与备注保存在这台手机。换手机后不会自动恢复，卸载会移除本机数据。") }
                }
                item {
                    Column {
                        if (page == "me") {
                            BanlanSettingsHeading("隐私与数据")
                            BanlanSettingsRow("查看隐私详情", Glyph.DOCUMENT) { onPage("privacy") }
                        }
                        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("数据用途授权", style = MaterialTheme.typography.titleMedium)
                                Text("用于改进算法 · 可随时撤回", style = MaterialTheme.typography.bodySmall)
                                Text(if (consent) "现在：开启" else "现在：关闭", style = MaterialTheme.typography.bodySmall)
                            }
                            Switch(checked = consent, enabled = !busy, modifier = Modifier.semantics { contentDescription = "数据用途授权开关" }, onCheckedChange = { value ->
                                if (value) pendingConsent = true else saveConsent(false)
                            })
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        if (consent) {
                            Text("已记录授权选择。当前版本仍只在本机处理，后续联网使用前会再次说明范围。",
                                Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodySmall)
                        }
                        BanlanSettingsRow("导出本机记录与照片", Glyph.DOCUMENT, enabled = !busy) { exporter.launch("斑斓记录-${java.time.LocalDate.now()}.zip") }
                    }
                }
                item {
                    QuickHelp("导出包含哪些内容？", "包含记录、草稿、备注、提醒和经过隐私处理的照片。照片去掉定位与设备信息。面部照片仅保留框选附近区域，无法裁切时只导出文字记录。原始光谱和选区分析需从足迹或光谱设备管理单独导出 ZIP。")
                }
                if (page == "me") {
                    item {
                        Column {
                            BanlanSettingsHeading("使用帮助")
                            BanlanSettingsRow("关于与声明", Glyph.DOCUMENT, onClick = onAbout)
                        }
                    }
                }
                item { TextButton(enabled = !busy, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error), onClick = {
                    scope.launch {
                        val counts = withContext(Dispatchers.IO) {
                            val db = workspace.database
                            val spots = db.lesions().all().filter { it.patientId == "banlan-local-owner" }
                            val ids = spots.map { it.id }.toSet()
                            val photos = db.captures().all().count { it.lesionId in ids }
                            val drafts = db.drafts().observeForPatient("banlan-local-owner").first().size
                            "${spots.size} 个小斑点、$photos 条拍摄记录、$drafts 份草稿和 ${app.spectralRoot.completedSpectra().size} 组光谱（含未关联）"
                        }
                        deleteCount = counts
                    }
                }) { Text("删除全部本机记录") } }
            }
        }
        if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        feedback?.let { item { Text(it) } }
    }
    if (pendingConsent == true) AlertDialog(
        onDismissRequest = { pendingConsent = null },
        title = { Text("用于改进算法的数据授权") },
        text = { Text("你的照片和记录属于个人数据。此次仅保存本机授权选择和条款版本，当前版本不会上传数据；后续联网使用前会再说明数据范围、用途和保存方式，并再次征求同意。你可随时关闭开关撤回。") },
        dismissButton = { TextButton(onClick = { pendingConsent = null }) { Text("暂不开启") } },
        confirmButton = { TextButton(onClick = { saveConsent(true); pendingConsent = null }) { Text("记录授权选择") } },
    )
    if (deleteCount != null) AlertDialog(onDismissRequest = { if (!busy) deleteCount = null },
        title = { Text("删除全部本机记录？") }, text = { Text("将删除$deleteCount、对应照片、备注、提醒和已存光谱校准。删除后无法恢复，可先导出。") },
        dismissButton = { TextButton(enabled = !busy, onClick = { deleteCount = null }) { Text("取消") } },
        confirmButton = { TextButton(enabled = !busy, onClick = {
            busy = true
            scope.launch {
                try {
                    val remaining = workspace.patientDeletion.delete("banlan-local-owner") + withContext(Dispatchers.IO) {
                        val cache = java.io.File(app.noBackupFilesDir, "spectral-reference")
                        val failed = if (!cache.exists() || cache.deleteRecursively()) 0 else 1
                        failed + app.spectralRoot.removeSpectra(app.spectralRoot.completedSpectra().map { it.name })
                    }
                    notes.clear()
                    reminders.replaceLastCaptures(emptyMap())
                    feedback = if (remaining == 0) "本机记录与照片已删除" else "记录已删除，$remaining 项文件未能删除，请重试清理应用数据"
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { feedback = "删除未完成，请重试" }
                finally { busy = false; deleteCount = null }
            }
        }) { Text("确认删除") } })
}

/** 设置项使用统一列表行。 */
@Composable
private fun BanlanSettingsRow(label: String, glyph: Glyph, enabled: Boolean = true, hint: String? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(enabled = enabled, onClick = onClick)
        .padding(horizontal = 4.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(36.dp).background(MaterialTheme.colorScheme.surfaceContainer, CircleShape),
            contentAlignment = Alignment.Center) { AppGlyph(glyph, Modifier.size(19.dp)) }
        Column(Modifier.weight(1f)) {
            Text(label)
            if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text("›", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.titleLarge)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

/** 用细线划分设置分组，使相邻操作保持在同一列表里。 */
@Composable
private fun BanlanSettingsHeading(label: String) {
    Text(label, Modifier.padding(bottom = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

/** 生成面向用户的本机档案副本，记录原照片另行保存在应用内。 */
internal suspend fun exportBanlanArchive(
    app: VitiligoApplication, notes: BanlanSpotNotes, reminders: BanlanReminderStore, output: java.io.OutputStream,
) {
    val workspace = app.banlanWorkspace
    val prefs = app.getSharedPreferences("banlan_profile", Context.MODE_PRIVATE)
    withContext(Dispatchers.IO) {
        ZipOutputStream(output).use { zip ->
            val snapshot = workspace.database.withTransaction {
                val spots = workspace.database.lesions().all().filter { it.patientId == "banlan-local-owner" }
                val ids = spots.map { it.id }.toSet()
                val captures = workspace.database.captures().all().filter { it.lesionId in ids }
                    .map { it.toDomain() }.filterNot { it.isBanlanTestRecord() }
                val drafts = workspace.database.drafts().observeForPatient("banlan-local-owner").first()
                    .filterNot { it.banlanOrigin == "DEBUG_INJECTED" || it.deviceModel == "合成测试" }
                Triple(spots, captures, drafts)
            }
            val faceSpots = snapshot.first.filter { it.bodySite == "面部" }.map { it.id }.toSet()
            val exportedCaptures = snapshot.second.map { capture ->
                val file = File(capture.imagePath).canonicalFile
                require(file.path.startsWith(workspace.directory.canonicalPath + File.separator))
                val name = "photos/capture-${capture.id}.png"
                val bitmap = banlanExportPhoto(file.path, capture.annotation, capture.lesionId in faceSpots)
                val savedName = if (bitmap == null) "" else try {
                    zip.putNextEntry(ZipEntry(name))
                    check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, zip))
                    zip.closeEntry()
                    name
                } finally { bitmap.recycle() }
                capture.copy(imagePath = savedName, deviceModel = "", annotation = null)
            }
            val exportedDrafts = snapshot.third.map { draft ->
                val file = File(draft.imagePath).canonicalFile
                require(file.path.startsWith(workspace.directory.canonicalPath + File.separator))
                val name = "photos/draft-${draft.captureId}.png"
                val bitmap = banlanExportPhoto(file.path, null, draft.lesionId in faceSpots)
                val savedName = if (bitmap == null) "" else try {
                    zip.putNextEntry(ZipEntry(name))
                    check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, zip))
                    zip.closeEntry()
                    name
                } finally { bitmap.recycle() }
                draft.copy(imagePath = savedName, deviceModel = "", editorState = null)
            }
            val settings = reminders.settings.value
            val metadata = mapOf(
                "formatVersion" to 2,
                "subjects" to snapshot.first,
                "captures" to exportedCaptures,
                "drafts" to exportedDrafts,
                "notes" to notes.values.value,
                "otherBodySites" to notes.bodySites.value,
                "reminders" to mapOf("defaultEnabled" to settings.defaultEnabled,
                    "defaultFrequencyDays" to settings.defaultSchedule.frequency.days,
                    "defaultTime" to settings.defaultSchedule.time.toString(),
                    "overrides" to settings.overrides.mapValues { (_, value) ->
                        mapOf("paused" to value.paused, "frequencyDays" to value.schedule?.frequency?.days,
                            "time" to value.schedule?.time?.toString(), "nextDate" to value.nextDate?.toString())
                    }),
                "profile" to prefs.all,
                "consents" to app.getSharedPreferences("banlan_consents", Context.MODE_PRIVATE).all,
            )
            zip.putNextEntry(ZipEntry("records.json"))
            zip.write(GsonBuilder().setPrettyPrinting().create().toJson(metadata).toByteArray(Charsets.UTF_8))
            zip.closeEntry()

        }
    }
}

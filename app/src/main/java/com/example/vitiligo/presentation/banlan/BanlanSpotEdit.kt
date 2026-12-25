package com.example.vitiligo.presentation.banlan

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 个人备注与旧版用作小斑点名字的拍摄记录字段分开保存。 */
internal class BanlanSpotNotes(context: Context) {
    private val prefs = context.getSharedPreferences("banlan_spot_notes", Context.MODE_PRIVATE)
    private val notes = MutableStateFlow(prefs.all.mapNotNull { (key, value) ->
        (value as? String)?.takeUnless { key.startsWith(BODY_KEY) }?.let { key to it }
    }.toMap())
    val values = notes.asStateFlow()
    private val body = MutableStateFlow(prefs.all.mapNotNull { (key, value) ->
        (value as? String)?.takeIf { key.startsWith(BODY_KEY) }?.let { key.removePrefix(BODY_KEY) to it }
    }.toMap())
    val bodySites = body.asStateFlow()

    private companion object {
        const val BODY_KEY = "body_site:"
        const val OLD_LINE = "部位补充："
    }
    private val writes = Mutex()

    suspend fun clear() = withContext(Dispatchers.IO) {
        writes.withLock {
            check(prefs.edit().clear().commit())
            notes.value = emptyMap()
            body.value = emptyMap()
        }
    }

    suspend fun deleteSpot(spotId: String) = withContext(Dispatchers.IO) {
        writes.withLock {
            check(prefs.edit().remove(spotId).remove(BODY_KEY + spotId).commit())
            notes.update { it - spotId }
            body.update { it - spotId }
        }
    }

    suspend fun save(spotId: String, rawValue: String) = withContext(Dispatchers.IO) {
        writes.withLock { saveLocked(spotId, rawValue.trim()) }
    }

    /** 把旧版自动插入的部位行移到单独字段，普通备注保持原样。 */
    suspend fun preserveBodySite(spotId: String, detail: String? = null) = withContext(Dispatchers.IO) {
        writes.withLock {
            val original = notes.value[spotId].orEmpty()
            val lines = original.lines()
            val legacy = lines.filter { it.startsWith(OLD_LINE) }.map { it.removePrefix(OLD_LINE).trim() }
            if (detail == null && legacy.isEmpty()) return@withLock
            val supplemental = (body.value[spotId].orEmpty().lines() + legacy + listOfNotNull(detail))
                .filter(String::isNotBlank).distinct().joinToString("\n")
            val personal = if (legacy.isEmpty()) original else lines.filterNot { it.startsWith(OLD_LINE) }.joinToString("\n").trim()
            val edit = prefs.edit().putString(BODY_KEY + spotId, supplemental)
            if (personal.isBlank()) edit.remove(spotId) else edit.putString(spotId, personal)
            check(edit.commit())
            body.update { it + (spotId to supplemental) }
            notes.update { if (personal.isBlank()) it - spotId else it + (spotId to personal) }
        }
    }

    private fun saveLocked(spotId: String, value: String) {
        val edit = prefs.edit()
        if (value.isEmpty()) edit.remove(spotId) else edit.putString(spotId, value)
        check(edit.commit())
        notes.update { if (value.isEmpty()) it - spotId else it + (spotId to value) }
    }
}

/** 新建、改名和备注共用保存流程。保存时阻止重复提交和返回，失败后保留输入。 */
@Composable
private fun SpotForm(
    title: String,
    action: String,
    valid: Boolean,
    onBack: () -> Unit,
    onSave: suspend () -> Unit,
    fixedTitle: Boolean = false,
    hint: String? = null,
    fields: LazyListScope.(saving: Boolean) -> Unit,
) {
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    BackHandler(enabled = saving) { }
    BanlanPage(title, onBack = if (saving) null else onBack, fixedTitle = fixedTitle) {
        fields(saving)
        if (failed) item { Text("没有保存成功，稍后再试", color = MaterialTheme.colorScheme.error) }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall)
                Button(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    enabled = valid && !saving,
                    onClick = {
                        if (saving) return@Button
                        focus.clearFocus()
                        saving = true
                        failed = false
                        scope.launch {
                            try {
                                onSave()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                failed = true
                            } finally {
                                saving = false
                            }
                        }
                    },
                ) { Text(if (saving) "正在保存…" else action) }
            }
        }
    }
}

@Composable
internal fun BanlanNewSpot(onBack: () -> Unit, create: suspend (String, String) -> Unit, onCreated: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var site by rememberSaveable { mutableStateOf("") }
    var customSite by rememberSaveable { mutableStateOf("") }
    var showBodyMap by rememberSaveable { mutableStateOf(false) }
    val resolvedSite = if (site == "其他") customSite.trim().takeIf(String::isNotEmpty)?.let { "其他 · $it" } ?: "其他" else site
    val focus = LocalFocusManager.current
    val hint = when {
        name.isBlank() && resolvedSite.isBlank() -> "请填写名字并选择部位"
        name.isBlank() -> "还需要填写名字"
        resolvedSite.isBlank() -> "还需要选择部位"
        else -> null
    }
    SpotForm(
        title = "新建小斑点", action = "保存并拍一拍", valid = hint == null,
        onBack = onBack, fixedTitle = true, hint = hint,
        onSave = {
            create(name, resolvedSite)
            onCreated()
        },
    ) { saving ->
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("名字", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = name, onValueChange = { name = it.take(32) },
                    placeholder = { Text("比如：左手背的小星星") },
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "小斑点名字" },
                    singleLine = true, enabled = !saving,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                )
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("部位", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("手背", "前臂", "面部", "其他").forEach { option ->
                        FilterChip(selected = site == option, enabled = !saving,
                            onClick = { site = option }, label = { Text(option) })
                    }
                }
                OutlinedButton(onClick = { focus.clearFocus(); showBodyMap = true }, enabled = !saving, modifier = Modifier.heightIn(min = 48.dp)) { Text("身体图选部位") }
                if (site.isNotBlank()) Text("已选部位：${if (site == "其他") customSite.ifBlank { "其他" } else site}", style = MaterialTheme.typography.bodySmall)
            }
        }
        if (site == "其他") item {
            OutlinedTextField(value = customSite, onValueChange = { customSite = it.take(32) },
                enabled = !saving, label = { Text("自定义部位") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        }
    }
    if (showBodyMap) BanlanBodyMapSheet(resolvedSite, onDismiss = { showBodyMap = false }) { selected ->
        if (selected.startsWith("其他 · ")) { site = "其他"; customSite = selected.removePrefix("其他 · ") }
        else { site = selected; customSite = "" }
        showBodyMap = false
    }
}

@Composable
internal fun BanlanSpotEdit(
    original: String,
    renaming: Boolean,
    onBack: () -> Unit,
    onSave: suspend (String) -> Unit,
) {
    var input by rememberSaveable { mutableStateOf(original) }
    val limit = if (renaming) 32 else 500
    SpotForm(
        title = if (renaming) "改名" else "备注",
        action = if (renaming) "保存名字" else "保存备注",
        valid = input.length <= limit && (!renaming || input.isNotBlank()),
        onBack = onBack,
        onSave = {
            onSave(input.trim())
            onBack()
        },
    ) { saving ->
        item {
            OutlinedTextField(
                value = input, onValueChange = { if (it.length <= limit || it.length < input.length) input = it },
                label = { Text(if (renaming) "小斑点名字" else "写下这段时间的观察") },
                singleLine = renaming, minLines = if (renaming) 1 else 4,
                enabled = !saving, modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

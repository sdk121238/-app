package com.example.vitiligo.presentation.banlan

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Keep personal notes separate from the spot name used by the original capture records. */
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

/** Both edit pages keep their input if saving fails or the screen rotates. */
@Composable
internal fun BanlanSpotEdit(
    original: String,
    renaming: Boolean,
    onBack: () -> Unit,
    onSave: suspend (String) -> Unit,
) {
    var input by rememberSaveable { mutableStateOf(original) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val title = if (renaming) "改名" else "备注"
    val limit = if (renaming) 32 else 500
    val valid = input.length <= limit && (!renaming || input.isNotBlank())
    BackHandler(enabled = saving) { }
    BanlanPage(title, onBack = if (saving) null else onBack) {
        item {
            OutlinedTextField(
                value = input, onValueChange = { if (it.length <= limit || it.length < input.length) input = it },
                label = { Text(if (renaming) "小斑点名字" else "写下这段时间的观察") },
                singleLine = renaming, minLines = if (renaming) 1 else 4,
                enabled = !saving, modifier = Modifier.fillMaxWidth(),
            )
        }
        if (failed) item { Text("没有保存成功，稍后再试", color = MaterialTheme.colorScheme.error) }
        item {
            Button(
                modifier = Modifier.fillMaxWidth(), enabled = valid && !saving, onClick = {
                    focus.clearFocus()
                    saving = true
                    failed = false
                    scope.launch {
                        try {
                            onSave(input.trim())
                            onBack()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            failed = true
                        } finally {
                            saving = false
                        }
                    }
                },
            ) { Text(if (renaming) "保存名字" else "保存备注") }
        }
    }
}

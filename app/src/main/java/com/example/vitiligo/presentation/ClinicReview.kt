package com.example.vitiligo.presentation

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.data.local.ClinicConclusion
import com.example.vitiligo.data.repository.ClinicReviewBasis
import com.example.vitiligo.data.repository.ClinicService
import com.example.vitiligo.data.repository.FIRST_RECORD_ASSESSMENT
import com.example.vitiligo.data.repository.RECORD_ONLY_ASSESSMENT
import com.example.vitiligo.data.repository.decodeClinicReviewNote
import com.example.vitiligo.presentation.components.PageHeading
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

private val assessments = mapOf(
    "STABLE" to "稳定",
    "SHRUNK" to "缩小",
    "ENLARGED" to "扩大",
    "NEW" to "新发",
    FIRST_RECORD_ASSESSMENT to "首次记录",
    RECORD_ONLY_ASSESSMENT to "仅记录",
)

/** 记录页和结论编辑器使用同一套临床术语。 */
internal fun clinicAssessmentLabel(value: String?): String? = assessments[value]

/** 结论与当前采集绑定，提交后记录本次随访完成并返回今日列表。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ClinicConclusionPanel(
    clinic: ClinicService,
    captureId: String,
    basis: ClinicReviewBasis,
    stored: ClinicConclusion?,
    onFinished: () -> Unit,
) {
    var choice by rememberSaveable(captureId, basis) { mutableStateOf<String?>(null) }
    var note by rememberSaveable(captureId) { mutableStateOf<String?>(null) }
    var reason by rememberSaveable(captureId, basis) { mutableStateOf<String?>(null) }
    var confirmed by remember(captureId, basis, stored) { mutableStateOf(false) }
    var pending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val assessment = (choice ?: stored?.assessment)?.takeIf { it in basis.applicableAssessments } ?: basis.prefillAssessment
    val savedNote = remember(stored) { decodeClinicReviewNote(stored?.note.orEmpty()) }
    val text = note ?: savedNote.note
    val differsFromSuggestion = basis.isOverride(assessment)
    val change = basis.areaChange
    val discrepancy = reason ?: savedNote.discrepancyReason.orEmpty().takeIf {
        assessment == stored?.assessment &&
            savedNote.baselineId == change?.baselineId && savedNote.suggestedAssessment == change?.suggestedAssessment
    }.orEmpty()
    val reasonRequired = differsFromSuggestion && discrepancy.isBlank()
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("医生结论", style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                basis.applicableAssessments.forEach { key ->
                    FilterChip(selected = assessment == key, onClick = {
                        if (assessment != key) {
                            choice = key
                            reason = null
                            confirmed = false
                        }
                    }, enabled = !pending, label = { Text(assessments.getValue(key)) })
                }
            }
            if (differsFromSuggestion) {
                OutlinedTextField(discrepancy, { reason = it.take(500) },
                    label = { Text("与系统建议不一致的原因（必填）") }, modifier = Modifier.fillMaxWidth(), enabled = !pending)
            }
            OutlinedTextField(text, { note = it.take(500) }, label = { Text("补充说明（选填）") },
                modifier = Modifier.fillMaxWidth(), enabled = !pending)
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
                    value = confirmed, enabled = !pending, role = Role.Checkbox, onValueChange = { confirmed = it },
                ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Checkbox(checked = confirmed, onCheckedChange = null, enabled = !pending)
                Text("确认医生结论")
            }
            if (!pending && (!confirmed || reasonRequired)) {
                Text(if (reasonRequired) "请填写原因并确认医生结论后提交。" else "请先确认医生结论。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(enabled = confirmed && !reasonRequired && !pending, modifier = Modifier.fillMaxWidth(), onClick = {
                pending = true
                error = null
                scope.launch {
                    try {
                        clinic.submitConclusion(captureId, assessment, text, discrepancy, basis)
                        onFinished()
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { error = "随访结论未保存，请核对后重试。" }
                    finally { pending = false }
                }
            }) { Text(if (pending) "正在保存…" else "完成随访，下一位") }
        }
    }
}

/** 显示当前工作区的操作记录和本机时间，不列出照片路径或凭据。 */
@Composable
internal fun ClinicAuditScreen(onBack: () -> Unit) {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    val entries by remember(app) { app.workspace.clinic.observeAudit() }.collectAsStateWithLifecycle(initialValue = emptyList())
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { PageHeading("操作记录", "本机数据", onBack) }
        if (entries.isEmpty()) item { Text("暂无操作记录。") }
        items(entries, key = { it.id }) { event ->
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(auditLabel(event.action), style = MaterialTheme.typography.titleSmall)
                    Text(DateFormat.getDateTimeInstance().format(Date(event.recordedAt)), style = MaterialTheme.typography.bodySmall)
                    Text("操作账号 ${event.actorId} · 对象 ${event.targetId}", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

/** 翻译可见的操作名，未知操作保留原始代码以便追查。 */
private fun auditLabel(action: String): String = when (action) {
    "CAPTURE_SAVED", "CAPTURE_FINALIZED" -> "保存采集"
    "PATIENT_DELETED" -> "删除病例"
    "PATIENT_CREATED" -> "新建病例"
    "PATIENT_UPDATED" -> "更新病例"
    "PATIENT_ARCHIVED" -> "归档病例"
    "PATIENT_RESTORED" -> "恢复病例"
    "LESION_CREATED" -> "新增病灶"
    "LESION_UPDATED" -> "更新病灶"
    "FOLLOW_UP_SCHEDULED" -> "安排随访"
    "FOLLOW_UP_COMPLETED", "CONCLUSION_SUBMITTED" -> "提交随访结论"
    "CONCLUSION_OVERRIDE" -> "医生结论与系统建议不一致"
    "CONSENT_CONFIRMED" -> "登记知情同意"
    "CONSENT_REVOKED" -> "登记撤回同意"
    "REPORT_EXPORTED" -> "导出随访报告"
    else -> action
}

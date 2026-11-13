package com.example.vitiligo.presentation

import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.CalendarContract
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.vitiligo.data.sync.PatientWorkspace
import com.example.vitiligo.presentation.components.ClinicStatusTone
import com.example.vitiligo.presentation.components.StatusPill
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private enum class ClinicDialog { DATE, TODAY, CONSENTS, RECORD, REVOKE }
private val caseClinicZone = ZoneId.of("Asia/Shanghai")
private val appointmentFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(caseClinicZone)

/** 当前工作区可安排复诊；医生权限只用于知情同意操作。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DoctorCaseClinic(workspace: PatientWorkspace, patientId: String, canManageConsent: Boolean) {
    val clinic = workspace.clinic
    val context = LocalContext.current
    val consents = if (canManageConsent) {
        remember(clinic, patientId) { clinic.observeConsents(patientId) }
            .collectAsStateWithLifecycle(initialValue = emptyList()).value
    } else emptyList()
    var readError by remember(clinic, patientId) { mutableStateOf(false) }
    val plans by remember(clinic, patientId) {
        clinic.observePlans().map { plans -> plans.filter { it.patientId == patientId } }.catch { readError = true }
    }.collectAsStateWithLifecycle(initialValue = null)
    val plan = plans?.firstOrNull()
    val archived by remember(workspace, patientId) {
        workspace.database.patients().observeArchivedPatientIds().map { patientId in it }.catch { readError = true }
    }.collectAsStateWithLifecycle(initialValue = null)
    val canSchedule = plans != null && archived == false && !readError
    val today = rememberPatientListToday()
    val dueToday = plan?.let { it.completedAt == null && doctorWorkbenchDate(it.dueAt) == today } == true
    val completedToday = plan?.completedAt?.let { doctorWorkbenchDate(it) == today } == true
    val scope = rememberCoroutineScope()
    var dialog by rememberSaveable { mutableStateOf<ClinicDialog?>(null) }
    var revokeId by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var feedback by rememberSaveable { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    /** 串行提交本病例的操作，失败时保留当前表单以便重试。 */
    fun submit(success: String, keepList: Boolean = false, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                action()
                revokeId = null
                dialog = if (keepList) ClinicDialog.CONSENTS else null
                feedback = success
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = "保存失败，请重试。"
            } finally {
                busy = false
            }
        }
    }

    fun addToday() {
        if (!canSchedule || dueToday || completedToday) return
        val dueAt = System.currentTimeMillis()
        submit("已加入今日随访") { clinic.schedule(patientId, dueAt) }
    }

    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("下次随访日期", style = MaterialTheme.typography.labelLarge)
            Text(when {
                readError -> "无法读取复诊日期"
                plans == null -> "正在读取…"
                plan == null -> "未安排复诊"
                else -> appointmentFormat.format(Instant.ofEpochMilli(plan.dueAt)) +
                    if (plan.completedAt != null) " · 已完成" else ""
            }, style = MaterialTheme.typography.titleMedium)
            if (archived == true) StatusPill("已归档 · 恢复后可安排复诊", ClinicStatusTone.NEUTRAL)
            else if (dueToday) StatusPill("已在今日随访", ClinicStatusTone.WAITING)
            else if (completedToday) StatusPill("今日随访已完成", ClinicStatusTone.DONE)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (archived != true && !dueToday && !completedToday) {
                    Button(enabled = !busy && canSchedule, onClick = {
                        if (plan != null && plan.completedAt == null) {
                            error = null
                            dialog = ClinicDialog.TODAY
                        } else addToday()
                    }) { Text("加入今日随访") }
                }
                TextButton(enabled = !busy && canSchedule, onClick = { error = null; dialog = ClinicDialog.DATE }) { Text("安排复诊") }
                plan?.takeIf { it.completedAt == null }?.let { appointment ->
                    TextButton(enabled = !busy, onClick = {
                        try {
                            context.startActivity(Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
                                .putExtra(CalendarContract.Events.TITLE, "门诊随访")
                                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, appointment.dueAt))
                        } catch (_: ActivityNotFoundException) {
                            feedback = "设备没有可用的日历应用。"
                        }
                    }) { Text("添加日历提醒") }
                }
            }
            if (canManageConsent) FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(enabled = !busy, onClick = { error = null; dialog = ClinicDialog.RECORD }) { Text("登记签署证据") }
                TextButton(enabled = !busy, onClick = { error = null; dialog = ClinicDialog.CONSENTS }) { Text("查看同意记录") }
            }
            if (dialog == null) CaseClinicError(error)
            feedback?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }

    when (dialog.takeIf { canManageConsent || it == ClinicDialog.DATE || it == ClinicDialog.TODAY }) {
        ClinicDialog.TODAY -> AlertDialog(
            onDismissRequest = { if (!busy) dialog = null },
            title = { Text("改为今日随访？") },
            text = {
                Column {
                    plan?.let { Text("原预约 ${appointmentFormat.format(Instant.ofEpochMilli(it.dueAt))} 将改为今天。") }
                    CaseClinicError(error)
                }
            },
            confirmButton = {
                TextButton(enabled = !busy && canSchedule && !dueToday && !completedToday, onClick = { addToday() }) { Text("确认改为今天") }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { dialog = null }) { Text("取消") } },
        )
        ClinicDialog.DATE -> CaseAppointmentDialog(
            initialDueAt = plan?.dueAt,
            busy = busy,
            error = error,
            onDismiss = { dialog = null },
            onSchedule = { dueAt ->
                if (canSchedule) {
                    val displayTime = appointmentFormat.format(Instant.ofEpochMilli(dueAt))
                    submit("已安排复诊：$displayTime") { clinic.schedule(patientId, dueAt) }
                } else error = "当前无法安排复诊，请核对档案状态。"
            },
        )
        ClinicDialog.RECORD -> CaseConsentDialog(
            busy = busy,
            error = error,
            onDismiss = { dialog = null },
            onRecord = { version, signer ->
                submit("已登记签署证据") { clinic.confirmConsent(patientId, version, signer) }
            },
        )
        ClinicDialog.CONSENTS -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("同意记录") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (consents.isEmpty()) Text("暂无登记的签署证据。")
                    consents.forEach { consent ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("版本 ${consent.documentVersion} · ${if (consent.revoked) "已撤销" else "已登记"}")
                            Text("签署人：${consent.signer}", style = MaterialTheme.typography.bodySmall)
                            Text(formatCaseCaptureTime(consent.recordedAt), style = MaterialTheme.typography.bodySmall)
                            if (!consent.revoked) {
                                TextButton(onClick = {
                                    error = null
                                    revokeId = consent.id
                                    dialog = ClinicDialog.REVOKE
                                }) { Text("撤销此记录") }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { dialog = null }) { Text("关闭") } },
        )
        ClinicDialog.REVOKE -> {
            val revoking = consents.firstOrNull { it.id == revokeId && !it.revoked }
            val backToList = { revokeId = null; dialog = ClinicDialog.CONSENTS }
            AlertDialog(
                onDismissRequest = { if (!busy) backToList() },
                title = { Text("撤销此同意记录？") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (revoking != null) Text("表单版本：${revoking.documentVersion}\n签署人：${revoking.signer}")
                        else Text("此记录当前不可撤销。")
                        CaseClinicError(error)
                    }
                },
                confirmButton = {
                    TextButton(enabled = !busy && revoking != null, onClick = {
                        if (revoking != null) {
                            submit("已撤销所选同意记录", keepList = true) { clinic.revokeConsent(patientId, revoking.id) }
                        }
                    }) { Text("确认撤销") }
                },
                dismissButton = { TextButton(enabled = !busy, onClick = backToList) { Text("取消") } },
            )
        }
        null -> Unit
    }
}

/** 日期选择器使用 UTC 编码日历日期；排期与今日列表统一按上海时间。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CaseAppointmentDialog(
    initialDueAt: Long?,
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onSchedule: (Long) -> Unit,
) {
    val initial = remember(initialDueAt) { initialDueAt?.let { Instant.ofEpochMilli(it).atZone(caseClinicZone) } }
    val initialDate = remember(initial) {
        (initial?.toLocalDate() ?: LocalDate.now(caseClinicZone)).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    }
    val picker = rememberDatePickerState(initialSelectedDateMillis = initialDate)
    val time = rememberTimePickerState(initialHour = initial?.hour ?: 9, initialMinute = initial?.minute ?: 0, is24Hour = true)
    var choosingTime by rememberSaveable { mutableStateOf(false) }
    if (choosingTime) {
        AlertDialog(
            onDismissRequest = { if (!busy) onDismiss() },
            title = { Text("选择复诊时间") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    TimeInput(state = time)
                    CaseClinicError(error)
                }
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    val day = Instant.ofEpochMilli(requireNotNull(picker.selectedDateMillis)).atOffset(ZoneOffset.UTC).toLocalDate()
                    onSchedule(day.atTime(time.hour, time.minute).atZone(caseClinicZone).toInstant().toEpochMilli())
                }) { Text("保存复诊时间") }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { choosingTime = false }) { Text("返回选日期") } },
        )
        return
    }
    DatePickerDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        confirmButton = {
            TextButton(enabled = !busy && picker.selectedDateMillis != null, onClick = { choosingTime = true }) { Text("下一步：选择时间") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("取消") } },
    ) {
        DatePicker(state = picker)
        if (error != null) Box(Modifier.padding(horizontal = 24.dp)) { CaseClinicError(error) }
    }
}

/** 只登记机构批准表单的版本和签署人，要求先确认已完成签署。 */
@Composable
private fun CaseConsentDialog(busy: Boolean, error: String?, onDismiss: () -> Unit, onRecord: (String, String) -> Unit) {
    var version by rememberSaveable { mutableStateOf("") }
    var signer by rememberSaveable { mutableStateOf("") }
    var signed by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("登记知情同意签署证据") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("请先由签署人签署本机构批准的知情同意书。此处登记表单版本与签署人。")
                OutlinedTextField(version, { version = it }, enabled = !busy, singleLine = true, label = { Text("表单版本") })
                OutlinedTextField(signer, { signer = it }, enabled = !busy, singleLine = true, label = { Text("签署人") })
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = signed, onCheckedChange = { signed = it }, enabled = !busy)
                    Text("已核对批准的表单及签署结果")
                }
                CaseClinicError(error)
            }
        },
        confirmButton = {
            TextButton(
                enabled = signed && version.isNotBlank() && signer.isNotBlank() && !busy,
                onClick = { onRecord(version.trim(), signer.trim()) },
            ) { Text("登记签署证据") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("取消") } },
    )
}

/** 在对应表单中显示保存错误，便于核对后重试。 */
@Composable
private fun CaseClinicError(error: String?) {
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
}

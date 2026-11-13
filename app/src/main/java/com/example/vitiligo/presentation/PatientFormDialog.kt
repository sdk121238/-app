package com.example.vitiligo.presentation

import android.view.WindowManager
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.domain.auth.AccountRole
import com.example.vitiligo.domain.model.Patient
import com.example.vitiligo.domain.model.PatientDetails
import com.example.vitiligo.data.remote.ApiExecutor
import com.example.vitiligo.data.sync.P0Service
import com.example.vitiligo.data.remote.BackendException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.time.YearMonth

/** 仅包含可编辑字段；年龄、服务端医生摘要和版本不作为创建/修改输入。 */
internal data class PatientFormValues(
    val name: String, val phone: String?, val gender: String?, val yearMonth: String?, val doctorId: String?,
    val hospitalChartNumber: String?,
)

/** 表单独占窗口，输入区滚动，保存与取消固定在键盘上方。 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun PatientFormDialog(patient: Patient?, saving: Boolean, error: String?, onDismiss: () -> Unit,
    onSave: (PatientFormValues) -> Unit) {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    val session by app.auth.session.collectAsState()
    val online = session?.takeUnless { it.offline }
    val api = remember(online?.sessionId) { online?.let { app.auth.boundToSession(it.sessionId) } }
    val staff = online?.profile?.takeIf { it.role == AccountRole.HOSPITAL_STAFF && patient == null }
    val key = patient?.id ?: "new"
    var name by rememberSaveable(key) { mutableStateOf(patient?.name.orEmpty()) }
    var chart by rememberSaveable(key) { mutableStateOf(patient?.hospitalChartNumber.orEmpty()) }
    var phone by rememberSaveable(key) { mutableStateOf(patient?.phoneNumber.orEmpty()) }
    var gender by rememberSaveable(key) { mutableStateOf(patient?.gender) }
    var month by rememberSaveable(key) { mutableStateOf(patient?.birthYearMonth ?: patient?.birthDate?.take(7).orEmpty()) }
    var doctor by rememberSaveable(key) { mutableStateOf(patient?.attendingDoctorId) }
    var doctorName by rememberSaveable(key) { mutableStateOf(patient?.attendingDoctorName) }
    var doctorTouched by rememberSaveable(key) { mutableStateOf(false) }
    var pickingMonth by rememberSaveable(key) { mutableStateOf(false) }
    var phoneError by rememberSaveable(key) { mutableStateOf<String?>(null) }
    val phoneField = remember { BringIntoViewRequester() }

    LaunchedEffect(api, staff?.id, staff?.displayName, doctorTouched, saving) {
        if (api == null || staff == null || doctorTouched || doctor != null || saving) return@LaunchedEffect
        try {
            // 只有有效医生目录中的当前账号才能作为默认值，服务器仍校验写入。
            val result = P0Service(api).doctors(q = staff.displayName, limit = 50)
            val self = result.patientFormDoctors().firstOrNull { it.first == staff.id }
            if (self != null && !doctorTouched && !saving) {
                doctor = self.first
                doctorName = self.second
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // 无法确认目录资格时仍可不关联医生并保存档案。
        }
    }
    Dialog(
        onDismissRequest = { if (!saving) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect { window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE) }
        val focus = LocalFocusManager.current
        LaunchedEffect(phoneError) { if (phoneError != null) phoneField.bringIntoView() }
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.union(WindowInsets.ime))) {
                Text(if (patient == null) "新建患者档案" else "编辑患者档案",
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                    style = MaterialTheme.typography.headlineSmall)
                HorizontalDivider()
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedTextField(name, { name = it.take(128) }, enabled = !saving, singleLine = true,
                        label = { Text("患者姓名（必填）") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(chart, { chart = it.take(64) }, enabled = !saving, singleLine = true,
                        label = { Text("医院病历号（选填）") }, modifier = Modifier.fillMaxWidth())
                    val phoneMessage = phoneError
                    OutlinedTextField(phone, { phone = it.take(32); phoneError = null }, enabled = !saving, singleLine = true,
                        label = { Text("联系电话（选填）") }, isError = phoneMessage != null,
                        supportingText = if (phoneMessage != null) { { Text(phoneMessage) } } else null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        modifier = Modifier.fillMaxWidth().bringIntoViewRequester(phoneField))
                    Text("性别（选填）", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val options = listOf("MALE" to "男", "FEMALE" to "女", "OTHER" to "其他", "UNKNOWN" to "未知", null to "不填写")
                        options.forEach { (value, label) ->
                            FilterChip(selected = gender == value, onClick = { gender = value }, enabled = !saving, label = { Text(label) })
                        }
                    }
                    Text("出生年月（选填）", style = MaterialTheme.typography.labelLarge)
                    OutlinedButton(onClick = { focus.clearFocus(); pickingMonth = true }, enabled = !saving, modifier = Modifier.fillMaxWidth()) {
                        Text(month.ifBlank { "选择出生年月" })
                    }
                    if (month.isNotBlank()) TextButton(onClick = { month = "" }, enabled = !saving) { Text("清除出生年月") }
                    DoctorSelector(api, doctor, doctorName, onSelect = {
                        doctorTouched = true
                        doctor = it?.first
                        doctorName = it?.second
                    }, enabled = !saving)
                }
                HorizontalDivider()
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(onClick = onDismiss, enabled = !saving) { Text("取消") }
                        Button(enabled = !saving && name.isNotBlank(), modifier = Modifier.weight(1f), onClick = {
                            val normalizedPhone = PatientDetails.normalizePhoneNumber(phone)
                            phoneError = PatientDetails.validate(name.trim(), normalizedPhone)["phoneNumber"]
                            if (phoneError == null) {
                                focus.clearFocus()
                                onSave(PatientFormValues(name, normalizedPhone, gender, month.ifBlank { null },
                                    doctor, chart.trim().ifBlank { null }))
                            }
                        }) { Text(if (saving) "正在保存…" else if (patient == null) "创建患者" else "保存修改") }
                    }
                }
            }
        }
        if (pickingMonth) BirthMonthPicker(month, onDismiss = { pickingMonth = false }, onSelect = {
            month = it.toString()
            pickingMonth = false
        })
    }
}

/** 出生资料只保存年月；选择器不要求提供日。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BirthMonthPicker(current: String, onDismiss: () -> Unit, onSelect: (YearMonth) -> Unit) {
    val now = YearMonth.now(patientListZone)
    val initial = remember(current) { runCatching { YearMonth.parse(current) }.getOrNull() ?: now }
    var year by rememberSaveable { mutableStateOf(initial.year.toString().padStart(4, '0')) }
    var month by rememberSaveable { mutableIntStateOf(initial.monthValue) }
    val validYear = year.takeIf { it.length == 4 }?.toIntOrNull()?.takeIf { it in 1..now.year }
    val candidate = validYear?.let { YearMonth.of(it, month) }?.takeUnless { it > now }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("选择出生年月") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(year, { year = it.filter { digit -> digit in '0'..'9' }.take(4) },
                    label = { Text("出生年份") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(), singleLine = true)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (number in 1..12) {
                        FilterChip(selected = month == number, onClick = { month = number },
                            enabled = validYear != null && (validYear < now.year || number <= now.monthValue),
                            label = { Text("${number}月") })
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { candidate?.let(onSelect) }, enabled = candidate != null) { Text("确定") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** 医生只能来自服务器有效目录；翻页保留搜索条件，离线仍可保存未关联的患者。 */
@Composable
private fun DoctorSelector(api: ApiExecutor?, selected: String?, name: String?, onSelect: (Pair<String, String>?) -> Unit, enabled: Boolean) {
    var open by rememberSaveable { mutableStateOf(false) }
    Text("主治医生（选填）", style = MaterialTheme.typography.labelLarge)
    OutlinedButton(onClick = { open = true }, enabled = enabled && api != null, modifier = Modifier.fillMaxWidth()) {
        Text(if (selected == null) "选择主治医生" else name ?: "已关联医生 · 查看或更换")
    }
    if (api == null) Text("登录服务器后可选择有效医生；当前可先保存其他资料。", style = MaterialTheme.typography.bodySmall)
    if (selected != null) TextButton(onClick = { onSelect(null) }, enabled = enabled) { Text("取消主治关联") }
    if (open && api != null) {
        var query by remember { mutableStateOf("") }
        var page by remember { mutableStateOf<String?>(null) }
        var next by remember { mutableStateOf<String?>(null) }
        var doctors by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
        var loading by remember { mutableStateOf(true) }
        var error by remember { mutableStateOf<String?>(null) }
        var retry by remember { mutableIntStateOf(0) }
        var expired by remember { mutableStateOf(false) }
        LaunchedEffect(api, query, page, retry) {
            loading = true; error = null; expired = false
            if (page == null) doctors = emptyList()
            try {
                delay(250)
                val result = P0Service(api).doctors(q = query.trim().ifBlank { null }, limit = 50, pageToken = page)
                val received = result.patientFormDoctors()
                doctors = (if (page == null) received else doctors + received).distinctBy { it.first }
                next = result["nextPageToken"]?.takeUnless { it.isJsonNull }?.asString
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (failure: Exception) {
                expired = failure is BackendException && failure.status == 410
                error = if (expired) "医生目录分页已过期，请从头加载" else failure.message ?: "目录加载失败"
            } finally { loading = false }
        }
        AlertDialog(onDismissRequest = { open = false }, title = { Text("选择主治医生") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(query, { query = it.take(128); page = null; next = null; doctors = emptyList() },
                    singleLine = true, label = { Text("搜索医生姓名") }, modifier = Modifier.fillMaxWidth())
                Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
                    doctors.forEach { (id, displayName) ->
                        TextButton(onClick = { onSelect(id to displayName); open = false }, modifier = Modifier.fillMaxWidth()) { Text(displayName) }
                    }
                    if (doctors.isEmpty() && !loading && error == null) Text("暂无匹配的有效医生")
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error); TextButton(onClick = {
                        if (expired) { page = null; next = null; doctors = emptyList() }
                        retry++
                    }) { Text(if (expired) "从头加载" else "重试") } }
                    if (next != null && error == null) TextButton(onClick = { page = next }, enabled = !loading) { Text("加载更多医生") }
                }
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            } }, confirmButton = { TextButton(onClick = { open = false }) { Text("关闭") } })
    }
}

private fun com.google.gson.JsonObject.patientFormDoctors(): List<Pair<String, String>> =
    getAsJsonArray("items").mapNotNull { element ->
        val item = element.asJsonObject
        item.doctorText("id")?.let { it to (item.doctorText("displayName") ?: "医生") }
    }

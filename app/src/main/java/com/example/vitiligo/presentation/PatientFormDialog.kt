package com.example.vitiligo.presentation

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.domain.model.Patient
import com.example.vitiligo.data.sync.P0Service
import com.example.vitiligo.data.remote.BackendException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** 仅包含可编辑字段；年龄、服务端医生摘要和版本不作为创建/修改输入。 */
internal data class PatientFormValues(val name: String, val phone: String?, val gender: String?, val yearMonth: String?, val doctorId: String?)

/** 新建和编辑复用表单，资料可留空；键盘或大字号下可滚动浏览全部输入。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PatientFormDialog(patient: Patient?, saving: Boolean, error: String?, onDismiss: () -> Unit,
    onSave: (PatientFormValues) -> Unit) {
    val key = patient?.id ?: "new"
    var name by rememberSaveable(key) { mutableStateOf(patient?.name.orEmpty()) }
    var phone by rememberSaveable(key) { mutableStateOf(patient?.phoneNumber.orEmpty()) }
    var gender by rememberSaveable(key) { mutableStateOf(patient?.gender) }
    var month by rememberSaveable(key) { mutableStateOf(patient?.birthYearMonth ?: patient?.birthDate?.take(7).orEmpty()) }
    var doctor by rememberSaveable(key) { mutableStateOf(patient?.attendingDoctorId) }
    AlertDialog(onDismissRequest = { if (!saving) onDismiss() }, title = { Text(if (patient == null) "新建患者档案" else "编辑患者档案") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(name, { name = it.take(128) }, enabled = !saving, singleLine = true,
                label = { Text("患者姓名（必填）") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(phone, { phone = it.take(32) }, enabled = !saving, singleLine = true,
                label = { Text("联系电话（选填）") }, supportingText = { Text("可选 + 号及7～15位数字") }, modifier = Modifier.fillMaxWidth())
            Text("性别（选填）", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(null to "不填写", "MALE" to "男", "FEMALE" to "女", "OTHER" to "其他", "UNKNOWN" to "未知").forEach { (value, label) ->
                    FilterChip(selected = gender == value, onClick = { gender = value }, enabled = !saving, label = { Text(label) })
                }
            }
            OutlinedTextField(month, { month = it.take(7) }, enabled = !saving, singleLine = true,
                label = { Text("出生年月（选填）") }, placeholder = { Text("例如 1990-06") }, modifier = Modifier.fillMaxWidth())
            DoctorSelector(doctor, { doctor = it }, enabled = !saving)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        } },
        confirmButton = { TextButton(onClick = { onSave(PatientFormValues(name, phone.trim().ifBlank { null }, gender,
            month.trim().ifBlank { null }, doctor)) }, enabled = !saving && name.isNotBlank()) {
            Text(if (saving) "正在保存…" else if (patient == null) "创建患者" else "保存修改")
        } }, dismissButton = { TextButton(onClick = onDismiss, enabled = !saving) { Text("取消") } })
}

/** 医生只能来自服务器有效目录；翻页保留搜索条件，离线仍可保存未关联的患者。 */
@Composable
private fun DoctorSelector(selected: String?, onSelect: (String?) -> Unit, enabled: Boolean) {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    val session by app.auth.session.collectAsState()
    val api = remember(session?.sessionId) { session?.takeUnless { it.offline }?.let { app.auth.boundToSession(it.sessionId) } }
    var open by remember { mutableStateOf(false) }
    var selectedDoctor by remember { mutableStateOf<Pair<String, String>?>(null) }
    Text("主治医生（选填）", style = MaterialTheme.typography.labelLarge)
    OutlinedButton(onClick = { open = true }, enabled = enabled && api != null, modifier = Modifier.fillMaxWidth()) {
        Text(if (selected == null) "选择主治医生" else selectedDoctor?.takeIf { it.first == selected }?.second ?: "已关联医生 · 查看或更换")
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
                val received = result["items"].asJsonArray.map { it.asJsonObject.let { item ->
                    item["id"].asString to item["displayName"].takeUnless { value -> value.isJsonNull }?.asString.orEmpty().ifBlank { "医生" }
                } }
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
                    doctors.forEach { (id, name) -> TextButton(onClick = { selectedDoctor = id to name; onSelect(id); open = false }, modifier = Modifier.fillMaxWidth()) { Text(name) } }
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

package com.example.vitiligo.presentation

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.data.remote.ApiExecutor
import com.example.vitiligo.data.remote.BackendException
import com.example.vitiligo.data.sync.P0Service
import com.example.vitiligo.domain.auth.AccountRole
import com.example.vitiligo.presentation.components.PageHeading
import java.io.File
import kotlinx.coroutines.*

/** 医生全库只读入口；不用患者工作区，避免把跨账号资料同步到本机数据库。 */
@Composable
fun DoctorPatientBrowser(onBack: () -> Unit) {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    val session by app.auth.session.collectAsStateWithLifecycle()
    val active = session
    if (active == null || active.offline || active.profile.role != AccountRole.HOSPITAL_STAFF) {
        BackHandler(onBack = onBack)
        Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            PageHeading("医生患者浏览", "在线只读", onBack)
            Text("此页面仅供在线登录的医院医生使用。请返回并核对登录状态。")
        }
        return
    }
    // 会话或权限改变即移除整个子树，包括列表、筛选和图片弹窗。
    key(active.sessionId, active.profile.id, active.profile.role) {
        val sessionId = active.sessionId
        val api = remember(app, sessionId) { app.auth.boundToSession(sessionId) }
        val sessionIsCurrent = remember(app, sessionId) { {
            val current = app.auth.session.value
            current != null && current.sessionId == sessionId && !current.offline && current.profile.role == AccountRole.HOSPITAL_STAFF
        } }
        DoctorPatientBrowserContent(api, sessionIsCurrent, onBack)
    }
}

/** 连接浏览控制器与列表，处理筛选、分页、逐层返回和图片预览。 */
@Composable
private fun DoctorPatientBrowserContent(api: ApiExecutor, sessionIsCurrent: () -> Boolean, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val controller = remember(api) { DoctorBrowserController(P0Service(api), scope, sessionIsCurrent = sessionIsCurrent) }
    val state by controller.state.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var patientScope by remember { mutableStateOf("all") }
    var preview by remember { mutableStateOf<DoctorBrowserRow?>(null) }
    val back = {
        if (preview != null) preview = null
        else if (!controller.back()) { controller.close(); onBack() }
    }
    BackHandler(onBack = back)
    DisposableEffect(controller) { onDispose { controller.close() } }
    LaunchedEffect(controller) { controller.search("", "all") }
    // 输入即撤销旧请求并清空旧结果；只有服务器 q 负责匹配，不做本地假搜索。
    val search: (String, String) -> Unit = { q, filter ->
        preview = null; controller.search(q, filter)
    }
    val title = when (state.level) {
        DoctorBrowserLevel.PATIENTS -> "医生患者浏览"
        DoctorBrowserLevel.LESIONS -> "患者病灶"
        DoctorBrowserLevel.CAPTURES -> "采集历史"
    }
    // 每个层级使用新的滚动状态；搜索输入不重建文本框，以保留键盘焦点。
    key(state.level, state.patient?.id, state.lesion?.id) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { PageHeading(title, "在线只读 · ${if (state.scope == "mine") "我的主治患者" else "全部患者"}", back) }
            if (state.level == DoctorBrowserLevel.PATIENTS) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = patientScope == "all", onClick = { patientScope = "all"; search(query, patientScope) }, label = { Text("全部患者") })
                        FilterChip(selected = patientScope == "mine", onClick = { patientScope = "mine"; search(query, patientScope) }, label = { Text("我的主治患者") })
                    }
                    OutlinedTextField(value = query, onValueChange = { query = it.take(128); search(query, patientScope) },
                        singleLine = true, label = { Text("按患者姓名搜索") }, modifier = Modifier.fillMaxWidth())
                }
            } else {
                item {
                    Text(requireNotNull(state.patient).title, style = MaterialTheme.typography.titleMedium)
                    Text(state.patient!!.detail, style = MaterialTheme.typography.bodySmall)
                    state.lesion?.let { Text("病灶：${it.title}", style = MaterialTheme.typography.bodyMedium) }
                }
            }
            item { TextButton(onClick = { controller.refresh() }, enabled = !state.loading) { Text("从头刷新") } }
            if (state.loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()); Text("正在读取…") }
            state.error?.let { message -> item {
                Text(message, color = MaterialTheme.colorScheme.error)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { if (state.cursorExpired) controller.refresh() else controller.retry() }) {
                        Text(if (state.cursorExpired) "从头刷新" else "重试")
                    }
                    TextButton(onClick = back) { Text("返回") }
                }
            } }
            if (!state.loading && state.error == null && state.rows.isEmpty()) item {
                Text(when (state.level) {
                    DoctorBrowserLevel.PATIENTS -> "暂无符合条件的患者。"
                    DoctorBrowserLevel.LESIONS -> "此患者暂无病灶记录。"
                    DoctorBrowserLevel.CAPTURES -> "此病灶暂无采集记录。"
                })
            }
            items(state.rows, key = { it.id }) { row ->
                OutlinedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(row.title, style = MaterialTheme.typography.titleMedium)
                        Text(row.detail, style = MaterialTheme.typography.bodySmall)
                        if (state.level == DoctorBrowserLevel.CAPTURES) {
                            if (row.fileId != null) TextButton(onClick = { preview = row }, enabled = !state.loading) { Text("预览图片") }
                            else Text("无可预览图片")
                        } else TextButton(onClick = { controller.open(row) }, enabled = !state.loading) {
                            Text(if (state.level == DoctorBrowserLevel.PATIENTS) "查看病灶" else "查看采集历史")
                        }
                    }
                }
            }
            if (state.next != null && state.error == null) item {
                OutlinedButton(onClick = { controller.more() }, enabled = !state.loading, modifier = Modifier.fillMaxWidth()) { Text("加载更多") }
            }
        }
    }
    preview?.let { row ->
        DoctorImagePreview(api, requireNotNull(row.fileId), row.title, sessionIsCurrent) { preview = null }
    }
}

/** 在弹窗内加载所选采集图片，显示读取状态并支持失败重试。 */
@Composable
private fun DoctorImagePreview(api: ApiExecutor, fileId: String, title: String, sessionIsCurrent: () -> Boolean, onClose: () -> Unit) {
    val cache = LocalContext.current.cacheDir
    var bitmap by remember(fileId) { mutableStateOf<Bitmap?>(null) }
    var error by remember(fileId) { mutableStateOf<String?>(null) }
    var attempt by remember(fileId) { mutableStateOf(0) }
    LaunchedEffect(api, fileId, attempt) {
        bitmap = null; error = null
        try {
            val loaded = loadDoctorPreview(api, fileId, cache, sessionIsCurrent)
            try {
                currentCoroutineContext().ensureActive()
                if (sessionIsCurrent()) bitmap = loaded
                else throw BackendException(401, "SESSION_EXPIRED")
            } catch (e: Exception) { loaded.recycle(); throw e }
            // 已显示的位图随弹窗状态释放，由 GC 回收，避免 recycle 与 Compose 绘制竞争。
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) { error = doctorBrowserError(e) }
    }
    Dialog(onDismissRequest = onClose) {
        Surface(shape = MaterialTheme.shapes.large) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                val image = bitmap
                if (image != null) Image(image.asImageBitmap(), contentDescription = "采集图片预览", contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp))
                else if (error == null) { CircularProgressIndicator(); Text("正在读取图片…") }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error); TextButton(onClick = { attempt++ }) { Text("重新获取图片") } }
                TextButton(onClick = onClose) { Text("关闭") }
            }
        }
    }
}

/** 签名地址仅作本次传输参数；临时文件在解码后立即删除，关闭/取消同样走 finally。 */
private const val DOCTOR_PREVIEW_MAX_BYTES = 100L * 1024 * 1024

/** 校验文件元数据后临时下载并采样解码，退出时清理临时资源。 */
private suspend fun loadDoctorPreview(api: ApiExecutor, fileId: String, cache: File, sessionIsCurrent: () -> Boolean): Bitmap {
    // 位图句柄留在调度边界外，IO 已完成但返回主线程时被取消，也能回收未展示的位图。
    var decoded: Bitmap? = null
    try {
        return withContext(Dispatchers.IO) {
            /** 下载与解码各阶段核对会话，账号变化时立即中断预览。 */
            fun checkSession() { if (!sessionIsCurrent()) throw BackendException(401, "SESSION_EXPIRED") }
            checkSession()
            val service = P0Service(api)
            val metadata = service.file(fileId)
            require(metadata.doctorText("state") == "READY")
            require(metadata.doctorText("mimeType")?.startsWith("image/") == true)
            val size = requireNotNull(metadata["sizeBytes"]?.asLong)
            require(size in 1L..DOCTOR_PREVIEW_MAX_BYTES)
            checkSession()
            val signed = service.downloadUrl(fileId)
            val url = requireNotNull(signed.doctorText("url"))
            checkSession()
            val temporary = File.createTempFile("doctor-preview-", ".image", cache)
            try {
                api.downloadSigned(url, temporary)
                currentCoroutineContext().ensureActive(); checkSession()
                require(temporary.length() in 1L..DOCTOR_PREVIEW_MAX_BYTES)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(temporary.absolutePath, bounds)
                val options = BitmapFactory.Options().apply {
                    inSampleSize = doctorPreviewSample(bounds.outWidth, bounds.outHeight)
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val image = requireNotNull(BitmapFactory.decodeFile(temporary.absolutePath, options))
                decoded = image
                currentCoroutineContext().ensureActive(); checkSession()
                image
            } finally {
                // 下载取消可能发生在任意挂起点，清理不受取消影响；文件名不包含业务标识。
                withContext(NonCancellable + Dispatchers.IO) { temporary.delete() }
            }
        }
    } catch (e: Exception) { decoded?.recycle(); throw e }
}

package com.example.vitiligo.presentation

import com.example.vitiligo.data.remote.BackendException
import com.example.vitiligo.data.sync.P0Service
import com.google.gson.JsonObject
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.DateFormat
import java.util.Date

internal enum class DoctorBrowserLevel { PATIENTS, LESIONS, CAPTURES }
internal data class DoctorBrowserRow(val id: String, val title: String, val detail: String, val fileId: String? = null)
internal data class DoctorBrowserState(
    val level: DoctorBrowserLevel = DoctorBrowserLevel.PATIENTS,
    val query: String = "", val scope: String = "all",
    val patient: DoctorBrowserRow? = null, val lesion: DoctorBrowserRow? = null,
    val rows: List<DoctorBrowserRow> = emptyList(), val next: String? = null,
    val loading: Boolean = false, val error: String? = null, val cursorExpired: Boolean = false,
)

/** 页面内存状态，不进入 Room、SavedState 或偏好文件；调用方在主线程操作。 */
internal class DoctorBrowserController(
    private val service: P0Service, private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val sessionIsCurrent: () -> Boolean,
) {
    private val mutable = MutableStateFlow(DoctorBrowserState())
    val state = mutable.asStateFlow()
    private var generation = 0L
    private var job: Job? = null
    private var closed = false
    private var failedCursor: String? = null

    /** 切换姓名与主治范围筛选，清空旧列表后重新请求首屏。 */
    fun search(query: String, patientScope: String) {
        require(patientScope == "all" || patientScope == "mine")
        replace(DoctorBrowserState(query = query.trim(), scope = patientScope))
    }

    /** 仅允许打开当前有效列表项，逐层进入患者病灶和采集历史。 */
    fun open(row: DoctorBrowserRow) {
        val old = mutable.value
        if (old.loading || old.rows.none { it.id == row.id }) return
        when (old.level) {
            DoctorBrowserLevel.PATIENTS -> replace(old.copy(level = DoctorBrowserLevel.LESIONS, patient = row))
            DoctorBrowserLevel.LESIONS -> replace(old.copy(level = DoctorBrowserLevel.CAPTURES, lesion = row))
            DoctorBrowserLevel.CAPTURES -> Unit
        }
    }

    /** 返回上一浏览层级；已在患者列表时返回 false，交由页面退出。 */
    fun back(): Boolean {
        val old = mutable.value
        when (old.level) {
            DoctorBrowserLevel.CAPTURES -> replace(old.copy(level = DoctorBrowserLevel.LESIONS, lesion = null))
            DoctorBrowserLevel.LESIONS -> replace(old.copy(level = DoctorBrowserLevel.PATIENTS, patient = null, lesion = null))
            DoctorBrowserLevel.PATIENTS -> return false
        }
        return true
    }

    /** 列表空闲且无错误时，使用下一页游标追加记录。 */
    fun more() {
        val old = mutable.value
        if (!old.loading && old.error == null) old.next?.let { load(it) }
    }
    /** 空闲时重试上次失败的分页请求，保留原有浏览条件。 */
    fun retry() { if (!mutable.value.loading) load(failedCursor) }
    /** 保留当前层级与筛选条件，从第一页重新读取列表。 */
    fun refresh() = replace(mutable.value)
    /** 关闭控制器并取消请求、清空记录，使迟到响应无法更新页面。 */
    fun close() { closed = true; generation++; job?.cancel(); mutable.value = DoctorBrowserState() }

    /** 撤销旧请求并清空列表，为新的层级或筛选条件加载首屏。 */
    private fun replace(next: DoctorBrowserState) {
        if (closed) return
        // 先清空旧层级和旧筛选的结果，再启动请求，返回时不恢复陈旧列表栈。
        generation++; job?.cancel(); failedCursor = null
        mutable.value = next.copy(rows = emptyList(), next = null, error = null, loading = false, cursorExpired = false)
        load(null)
    }

    /** 按当前层级请求分页，通过请求代次与会话检查阻止旧结果回写。 */
    private fun load(cursor: String?) {
        if (closed) return
        val ticket = ++generation
        job?.cancel()
        // 重试快照也清除旧错误；成功发布时不能把上次失败状态重新带回。
        val request = mutable.value.copy(error = null, cursorExpired = false)
        failedCursor = cursor
        mutable.value = request.copy(loading = true, error = null, cursorExpired = false)
        job = scope.launch {
            try {
                checkSession()
                val page = withContext(io) {
                    val body = when (request.level) {
                        DoctorBrowserLevel.PATIENTS -> service.patients(q = request.query.ifBlank { null }, limit = 30, pageToken = cursor, scope = request.scope)
                        DoctorBrowserLevel.LESIONS -> service.lesions(requireNotNull(request.patient).id, limit = 30, pageToken = cursor)
                        DoctorBrowserLevel.CAPTURES -> service.captures(requireNotNull(request.lesion).id, limit = 30, pageToken = cursor)
                    }
                    parseDoctorPage(body, request.level)
                }
                currentCoroutineContext().ensureActive()
                checkSession()
                if (!closed && generation == ticket) {
                    val combined = if (cursor == null) page.first else request.rows + page.first
                    mutable.value = request.copy(rows = combined.distinctBy { it.id },
                        next = page.second?.takeUnless { it == cursor }, loading = false, error = null, cursorExpired = false)
                }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                if (!closed && generation == ticket) mutable.value = request.copy(
                    rows = if (sessionIsCurrent()) request.rows else emptyList(),
                    loading = false, error = doctorBrowserError(e), cursorExpired = e is BackendException && e.status == 410)
            }
        }
    }

    /** 会话失效时中断读取，阻止继续发布原账号的浏览资料。 */
    private fun checkSession() {
        if (!sessionIsCurrent()) throw BackendException(401, "SESSION_EXPIRED")
    }
}

/** 按患者、病灶或采集层级解析服务器列表，并提取下一页游标。 */
private fun parseDoctorPage(body: JsonObject, level: DoctorBrowserLevel): Pair<List<DoctorBrowserRow>, String?> {
    val items = body.getAsJsonArray("items") ?: error("无效列表")
    require(items.size() <= 100)
    val rows = items.map { element ->
        val item = element.asJsonObject
        val id = requireNotNull(item.doctorText("id"))
        when (level) {
            DoctorBrowserLevel.PATIENTS -> {
                val doctor = item["attendingDoctor"]?.takeIf { it.isJsonObject }?.asJsonObject
                val doctorName = when {
                    doctor?.get("unavailable")?.takeIf { it.isJsonPrimitive }?.asBoolean == true -> "原主治医师已停用"
                    doctor != null -> doctor.doctorText("displayName") ?: "主治医师资料不可用"
                    item.doctorText("attendingDoctorId") != null -> "主治医师资料不可用"
                    else -> "未关联主治医师"
                }
                val gender = when (item.doctorText("gender")) { "MALE" -> "男"; "FEMALE" -> "女"; "OTHER" -> "其他"; else -> "性别未知" }
                val age = item["age"]?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt?.let { "$it 岁" }
                DoctorBrowserRow(id, item.doctorText("name") ?: "未命名患者", listOfNotNull(
                    gender, age, item.doctorText("birthYearMonth")?.let { "出生年月：$it" },
                    item.doctorText("phoneNumber")?.let { "电话：$it" }, "主治：$doctorName").joinToString(" · "))
            }
            DoctorBrowserLevel.LESIONS -> DoctorBrowserRow(id, item.doctorText("bodySite") ?: "未标注部位", item.doctorText("note") ?: "无备注")
            DoctorBrowserLevel.CAPTURES -> {
                val at = item["capturedAt"]?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asLong
                val source = item.doctorText("source")
                val title = at?.let { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it)) } ?: "时间未知"
                DoctorBrowserRow(id, title, listOfNotNull(item.doctorText("deviceModel"), when (source) {
                    "GALLERY" -> "相册导入时间"; "CAMERA" -> "相机采集"; else -> "来源未知"
                }, if (item["referenceOnly"]?.takeIf { it.isJsonPrimitive }?.asBoolean == true) "仅供参考" else null).joinToString(" · "), item.doctorText("imageFileId"))
            }
        }
    }
    return rows to body.doctorText("nextPageToken")
}

/** 仅取非空的 JSON 字符串字段，忽略缺失或类型不符的值。 */
internal fun JsonObject.doctorText(key: String): String? = get(key)
    ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString?.takeIf { it.isNotBlank() }

/** 不展示异常原文，防止签名 URL 或服务器响应泄露到界面与日志。 */
internal fun doctorBrowserError(error: Exception): String = when {
    error is BackendException && error.status == 410 -> "分页已过期，请从头刷新。"
    error is BackendException && error.status == 401 -> "登录已失效，请返回并重新登录。"
    error is BackendException && error.status in listOf(403, 404) -> "记录不存在或当前账号无权查看，请返回或刷新。"
    else -> "读取失败，请检查网络后重试。"
}

/** 使用实际图片边界采样，两边均不超过 2048 像素，避免大图耗尽内存。 */
internal fun doctorPreviewSample(width: Int, height: Int): Int {
    require(width > 0 && height > 0 && width.toLong() * height <= 100_000_000L)
    var sample = 1
    while ((width.toLong() + sample - 1) / sample > 2048 || (height.toLong() + sample - 1) / sample > 2048) sample *= 2
    return sample
}

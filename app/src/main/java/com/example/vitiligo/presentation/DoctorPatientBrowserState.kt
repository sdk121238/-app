package com.example.vitiligo.presentation

import com.example.vitiligo.data.local.ClinicPlan
import com.example.vitiligo.data.local.WorkbenchLesionCapture
import com.example.vitiligo.data.remote.BackendException
import com.example.vitiligo.data.sync.P0Service
import com.example.vitiligo.domain.model.Patient
import com.example.vitiligo.domain.model.clinicAreaChangePercent
import com.example.vitiligo.domain.model.isClinicAreaChangeAttention
import com.example.vitiligo.domain.model.patientSystemNumber
import com.google.gson.JsonObject
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.DateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import kotlin.math.abs

internal enum class DoctorBrowserLevel { PATIENTS, LESIONS, CAPTURES }
internal data class DoctorBrowserRow(
    val id: String, val title: String, val detail: String, val fileId: String? = null,
    val caseNumber: String? = null, val attendingDoctorId: String? = null,
)
internal data class DoctorBrowserState(
    val level: DoctorBrowserLevel = DoctorBrowserLevel.PATIENTS,
    val query: String = "", val scope: String = "all",
    val patient: DoctorBrowserRow? = null, val lesion: DoctorBrowserRow? = null,
    val rows: List<DoctorBrowserRow> = emptyList(), val next: String? = null,
    val loading: Boolean = false, val error: String? = null, val cursorExpired: Boolean = false,
    val exhausted: Boolean = false,
) {
    val completeLesionCount: Int?
        get() = rows.size.takeIf { level == DoctorBrowserLevel.LESIONS && exhausted && !loading && error == null }
}

/** 仅提取末四位数字，用于工作台搜索和辨认患者。 */
private fun doctorPhoneSuffix(phone: String?): String? =
    phone?.filter(Char::isDigit)?.takeIf { it.length >= 4 }?.takeLast(4)

internal fun canQuickCaptureOnlineCase(permissions: Set<String>, doctorId: String, attendingDoctorId: String?, scope: String): Boolean =
    "capture:create" in permissions && "file:create" in permissions &&
        (attendingDoctorId == doctorId || (attendingDoctorId == null && scope == "mine"))

internal val doctorWorkbenchZone: ZoneId = ZoneId.of("Asia/Shanghai")
private val doctorWorkbenchTime = DateTimeFormatter.ofPattern("M月d日 HH:mm", Locale.SIMPLIFIED_CHINESE)
    .withZone(doctorWorkbenchZone)

internal fun doctorWorkbenchDateTime(epochMs: Long): String = doctorWorkbenchTime.format(Instant.ofEpochMilli(epochMs))

internal fun doctorWorkbenchDate(epochMs: Long): LocalDate = Instant.ofEpochMilli(epochMs).atZone(doctorWorkbenchZone).toLocalDate()

internal enum class DoctorFollowUpSection(val title: String) {
    TODAY("今日待随访"), OVERDUE("逾期"), COMPLETED("今日已完成"), UPCOMING("后续预约"), UNPLANNED("未排期"),
}

internal data class DoctorFollowUpCase(val patient: Patient, val plan: ClinicPlan?)

internal data class DoctorTodayStats(
    val scheduledToday: Int,
    val completedOfScheduledToday: Int,
    val waitingToday: Int,
    val pendingOverdue: Int,
    val completedToday: Int,
    val overdueCompletedToday: Int,
)

internal fun doctorTodayStats(patients: List<Patient>, plans: List<ClinicPlan>, today: LocalDate): DoctorTodayStats {
    val activeIds = patients.mapTo(hashSetOf()) { it.id }
    val active = plans.filter { it.patientId in activeIds }
    val scheduled = active.filter { doctorWorkbenchDate(it.dueAt) == today }
    val completed = active.filter { it.completedAt?.let(::doctorWorkbenchDate) == today }
    val waiting = scheduled.count { it.completedAt == null }
    return DoctorTodayStats(
        scheduled.size, scheduled.size - waiting, waiting,
        active.count { it.completedAt == null && doctorWorkbenchDate(it.dueAt) < today },
        completed.size, completed.count { doctorWorkbenchDate(it.dueAt) < today },
    )
}

/** 当前预约按上海日历日归类，保留已完成的计划状态。 */
internal fun doctorFollowUpSections(
    patients: List<Patient>, plans: List<ClinicPlan>, today: LocalDate,
): Map<DoctorFollowUpSection, List<DoctorFollowUpCase>> {
    val plansByPatient = plans.associateBy { it.patientId }
    return patients.map { patient ->
        DoctorFollowUpCase(patient, plansByPatient[patient.id])
    }.groupBy { case ->
        val plan = case.plan
        when {
            plan == null -> DoctorFollowUpSection.UNPLANNED
            plan.completedAt != null -> if (doctorWorkbenchDate(plan.completedAt) == today) {
                DoctorFollowUpSection.COMPLETED
            } else DoctorFollowUpSection.UNPLANNED
            doctorWorkbenchDate(plan.dueAt) < today -> DoctorFollowUpSection.OVERDUE
            doctorWorkbenchDate(plan.dueAt) == today -> DoctorFollowUpSection.TODAY
            else -> DoctorFollowUpSection.UPCOMING
        }
    }.mapValues { (_, cases) -> cases.sortedBy { it.plan?.dueAt } }
}

internal data class DoctorAreaChange(val baselineMm2: Double, val currentMm2: Double, val percent: Double) {
    val deltaMm2 get() = currentMm2 - baselineMm2
    val needsAttention get() = isClinicAreaChangeAttention(percent)
}
internal data class DoctorWorkbenchLesion(val id: String, val site: String, val change: DoctorAreaChange?)

internal enum class DoctorAreaFilter(val title: String) {
    ANY("全部变化"), INCREASE_10("增大 ≥ 10%"), INCREASE_25("增大 ≥ 25%"),
    DECREASE_10("缩小 ≥ 10%"), DECREASE_25("缩小 ≥ 25%");

    fun matches(change: DoctorAreaChange?): Boolean = when (this) {
        ANY -> true
        INCREASE_10 -> change != null && change.percent >= 10.0
        INCREASE_25 -> change != null && change.percent >= 25.0
        DECREASE_10 -> change != null && change.percent <= -10.0
        DECREASE_25 -> change != null && change.percent <= -25.0
    }
}

/** 同一病灶只对比最近两次标准采集，不把参考照片或其他部位算入差值。 */
internal fun doctorWorkbenchLesions(rows: List<WorkbenchLesionCapture>): Map<String, List<DoctorWorkbenchLesion>> =
    rows.groupBy { it.patientId to it.lesionId }.values.groupBy({ it.first().patientId }) { captures ->
        val areas = captures.asSequence()
            .mapNotNull { row -> row.standardArea()?.let { requireNotNull(row.capturedAt) to it } }
            .distinctBy { (capturedAt, _) -> capturedAt }
            .map { (_, area) -> area }
            .take(2).toList()
        val change = clinicAreaChangePercent(areas.getOrNull(1), areas.firstOrNull())?.let { percent ->
            DoctorAreaChange(areas[1], areas[0], percent)
        }
        val lesion = captures.first()
        DoctorWorkbenchLesion(lesion.lesionId, lesion.bodySite.trim().ifBlank { "未标注部位" }, change)
    }

/** 部位和阈值必须命中同一病灶；多处符合时展示变化幅度最大的一处。 */
internal fun List<DoctorWorkbenchLesion>.matchingDoctorLesions(site: String?, area: DoctorAreaFilter) =
    filter { (site == null || it.site == site) && area.matches(it.change) }

internal fun List<DoctorWorkbenchLesion>.largestDoctorAreaChange(): DoctorWorkbenchLesion? =
    filter { it.change != null }.maxByOrNull { abs(requireNotNull(it.change).percent) }

internal fun List<DoctorFollowUpCase>.prioritizeDoctorAttention(evidence: Map<String, DoctorWorkbenchLesion?>): List<DoctorFollowUpCase> =
    sortedByDescending { evidence[it.patient.id]?.change?.needsAttention == true }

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
        mutable.value = next.copy(rows = emptyList(), next = null, error = null, loading = false, cursorExpired = false, exhausted = false)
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
                        next = page.second?.takeUnless { it == cursor }, loading = false, error = null,
                        cursorExpired = false, exhausted = page.second == null)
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
                val attending = patientAttendingLabel(doctor?.doctorText("displayName"),
                    doctor?.get("unavailable")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean)
                val birthDate = item.doctorText("birthDate")
                val birthMonth = item.doctorText("birthYearMonth")
                val age = if (birthDate == null && birthMonth == null) {
                    item["age"]?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt
                        ?.takeIf { it > 0 }?.let { "$it 岁" }
                } else patientAgeLabel(birthDate, birthMonth, LocalDate.now(patientListZone))
                DoctorBrowserRow(id, item.doctorText("name") ?: "未命名患者", listOfNotNull(
                    patientGenderLabel(item.doctorText("gender")), age,
                    doctorPhoneSuffix(item.doctorText("phoneNumber"))?.let { "电话尾号 $it" }, attending).joinToString(" · "),
                    caseNumber = item.doctorText("hospitalChartNumber")?.let { "医院病历号 $it" }
                        ?: "系统编号 ${patientSystemNumber(id)}",
                    attendingDoctorId = item.doctorText("attendingDoctorId"))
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

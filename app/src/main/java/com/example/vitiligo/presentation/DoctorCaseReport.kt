package com.example.vitiligo.presentation

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.text.TextPaint
import android.text.TextUtils
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.data.sync.PatientWorkspace
import com.example.vitiligo.domain.model.CaptureRecord
import com.example.vitiligo.presentation.banlan.recordLabel
import com.example.vitiligo.presentation.banlan.isBanlanMeasured
import com.example.vitiligo.presentation.banlan.isBanlanTestRecord
import com.example.vitiligo.presentation.banlan.banlanMeasurementChange
import com.example.vitiligo.presentation.banlan.banlanExportPhoto
import com.example.vitiligo.presentation.banlan.banlanSourceLabel
import com.example.vitiligo.presentation.banlan.BANLAN_COLOR_REFERENCE
import com.example.vitiligo.domain.model.formatClinicArea
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class DoctorReportAction(val enabled: Boolean, private val request: (String, Int?) -> Unit) {
    fun open(lesionId: String, days: Int? = null) = request(lesionId, days)
}

/** 用系统文件选择器为当前病灶导出报告，写入成功后登记导出审计。 */
@Composable
internal fun rememberDoctorCaseReport(workspace: PatientWorkspace, patientId: String, consumer: Boolean = false): DoctorReportAction {
    val context = LocalContext.current.applicationContext
    val app = context as VitiligoApplication
    val scope = rememberCoroutineScope()
    var pendingLesionId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingDays by rememberSaveable { mutableStateOf<Int?>(null) }
    var pendingSessionId by rememberSaveable { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val lesionId = pendingLesionId
        val days = pendingDays
        pendingDays = null
        val sessionId = pendingSessionId
        pendingLesionId = null
        pendingSessionId = null
        if (uri != null && lesionId != null) {
            saving = true
            scope.launch {
                try {
                    val lesion = requireNotNull(workspace.lesions.get(lesionId))
                    require(lesion.patientId == patientId)
                    val patient = requireNotNull(workspace.patients.get(patientId))
                    val cutoff = days?.let {
                        java.time.LocalDate.now().minusDays(it.toLong() - 1L)
                            .atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    }
                    val records = workspace.captures.observeForLesion(lesionId).first()
                        .filter { cutoff == null || it.capturedAt >= cutoff }
                    val audited = withContext(Dispatchers.IO + NonCancellable) {
                        check(consumer || sessionId != null && app.auth.session.value?.sessionId == sessionId)
                        writeDoctorCasePdf(context.contentResolver, uri, if (consumer) lesion.note else patient.name, lesion.bodySite, records, consumer)
                        // 文件已关闭后再记录审计；页面退出时也完成这一步。
                        runCatching { workspace.clinic.log("REPORT_EXPORTED", patientId) }.isSuccess
                    }
                    val message = if (consumer) "手账已保存" else if (audited) "已导出随访报告" else "报告已保存，审计记录写入失败"
                    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    Toast.makeText(context, if (consumer) "手账导出失败，请重试" else "随访报告导出失败，请重试", Toast.LENGTH_LONG).show()
                } finally {
                    saving = false
                }
            }
        }
    }
    return DoctorReportAction(enabled = !saving && pendingLesionId == null) { lesionId, days ->
        if (!saving && pendingLesionId == null) {
            pendingLesionId = lesionId
            pendingDays = days
            pendingSessionId = if (consumer) null else app.auth.session.value?.sessionId
            try {
                picker.launch(if (consumer) "斑斓手账.pdf" else "病灶随访报告.pdf")
            } catch (_: Exception) {
                pendingLesionId = null
                pendingSessionId = null
                Toast.makeText(context, "无法打开系统文件选择器", Toast.LENGTH_LONG).show()
            }
        }
    }
}

/** 汇总完整标准测量序列，附上最早和最近的原图以保留历史照片语境。 */
internal fun writeDoctorCasePdf(
    resolver: ContentResolver,
    uri: Uri,
    patientName: String,
    bodySite: String,
    captures: List<CaptureRecord>,
    consumer: Boolean = false,
) {
    val records = captures.filterNot { consumer && it.isBanlanTestRecord() }.sortedWith(compareBy<CaptureRecord> { it.capturedAt }.thenBy { it.id })
    val measurementRecords = if (consumer) compatibleMeasurementRecords(records.filter { it.isBanlanMeasured() }) else records
    val areas = measurementRecords.mapNotNull { record -> record.standardClinicArea()?.let { record.capturedAt to it } }
    val face = consumer && bodySite == "面部"
    val dateFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())
    val pdf = PdfDocument()
    val photos = mutableListOf<Bitmap>()
    try {
        val page = pdf.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
        try {
            val canvas = page.canvas
            canvas.drawColor(Color.WHITE)
            val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(24, 38, 52) }
            val accent = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(12, 106, 112) }
            val rule = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(198, 213, 218); strokeWidth = 1f }

            canvas.reportText(text, if (consumer) "斑斓 · 个人手账" else "病灶随访报告", 40f, 57f, 24f)
            canvas.reportText(text, if (consumer) "小斑点：$patientName" else "患者：$patientName", 40f, 86f, 13f)
            canvas.reportText(text, if (consumer) "部位：$bodySite" else "病灶部位：$bodySite", 40f, 106f, 13f)
            canvas.reportText(text, "导出时间：${dateFormat.format(Instant.now())}", 40f, 126f, 11f)
            canvas.drawLine(40f, 146f, 555f, 146f, rule)
            canvas.reportText(text, if (consumer) "大小变化（平面估算，cm²）" else "标准采集面积趋势", 40f, 177f, 17f)
            if (areas.isEmpty()) {
                canvas.reportText(text, if (consumer) "暂无符合条件的面积测量。" else "暂无符合标准的测量数据。", 40f, 207f, 12f)
            } else {
                val latest = areas.last().second
                val change = if (consumer) measurementRecords.getOrNull(measurementRecords.lastIndex - 1)?.let { prior ->
                    banlanMeasurementChange(prior, measurementRecords.last())?.let { "，较上次 ${formatClinicArea(it.areaCm2 * 100, signed = true)}" }
                }.orEmpty() else areas.getOrNull(areas.lastIndex - 1)
                    ?.let { "，较上次 ${formatClinicArea(latest - it.second, signed = true)}" }.orEmpty()
                canvas.reportText(text, "共 ${areas.size} 次 · 最近 ${formatClinicArea(latest)}$change", 40f, 207f, 12f)
                drawReportTrend(canvas, text, rule, accent, areas, dateFormat,
                    if (consumer) measurementRecords.zipWithNext { a, b -> banlanMeasurementChange(a, b) != null } else null)
            }
            canvas.reportText(text, "原图对照", 40f, 483f, 17f)
            val first = records.firstOrNull()
            val last = records.lastOrNull()
            if (first == null || last == null) {
                canvas.reportText(text, "暂无已保存照片。", 40f, 512f, 12f)
            } else {
                drawReportPhoto(canvas, text, first, if (consumer) { if (first == last) "照片" else "第一张" } else if (first == last) "采集照片" else "最早采集", 40f, photos, dateFormat, consumer, face)
                if (first != last) drawReportPhoto(canvas, text, last, if (consumer) "最近一张" else "最近采集", 307f, photos, dateFormat, consumer, face)
            }
            canvas.drawLine(40f, 774f, 555f, 774f, rule)
            canvas.reportText(text, if (consumer) "供个人回看，不能代替医生的专业意见。仅同版本测量计入曲线。" else "仅标准采集计入面积和趋势。原图用于随访对照。", 40f, 796f, 11f)
        } finally {
            pdf.finishPage(page)
        }
        if (consumer) appendConsumerRecordPages(pdf, records, patientName, dateFormat, face)
        val output = requireNotNull(resolver.openOutputStream(uri, "w")) { "无法写入所选文件" }
        output.use { pdf.writeTo(it) }
    } finally {
        pdf.close()
        photos.forEach(Bitmap::recycle)
    }
}

/** 横坐标按实际采集时间间隔绘制，纵坐标从零开始。 */
private fun drawReportTrend(
    canvas: Canvas,
    text: TextPaint,
    rule: Paint,
    accent: Paint,
    areas: List<Pair<Long, Double>>,
    dateFormat: DateTimeFormatter,
    connect: List<Boolean>?,
) {
    val left = 88f
    val right = 550f
    val top = 246f
    val bottom = 389f
    val first = areas.first().first.toDouble()
    val elapsed = areas.last().first.toDouble() - first
    val maximum = areas.maxOf { it.second }
    val path = Path()
    canvas.drawLine(left, top, left, bottom, rule)
    canvas.drawLine(left, bottom, right, bottom, rule)
    canvas.reportText(text, "cm²", 40f, 232f, 10f)
    canvas.reportText(text, formatClinicArea(maximum).removeSuffix(" cm²"), 40f, top, 9f, 45f)
    canvas.reportText(text, "0", 40f, bottom, 9f)
    areas.forEachIndexed { index, (time, area) ->
        val x = if (elapsed > 0.0) left + ((time.toDouble() - first) / elapsed * (right - left)).toFloat()
            else (left + right) / 2
        val y = bottom - (area / maximum * (bottom - top)).toFloat()
        if (index == 0 || connect?.getOrNull(index - 1) == false) path.moveTo(x, y) else path.lineTo(x, y)
        canvas.drawCircle(x, y, 3f, accent)
    }
    val line = Paint(accent).apply { style = Paint.Style.STROKE; strokeWidth = 1.75f }
    canvas.drawPath(path, line)
    val start = dateFormat.format(Instant.ofEpochMilli(areas.first().first))
    canvas.reportText(text, start, left, 410f, 10f)
    if (elapsed > 0.0) {
        val end = dateFormat.format(Instant.ofEpochMilli(areas.last().first))
        canvas.reportText(text, end, right - text.measureText(end), 410f, 10f)
    }
}

/** 原图保持长宽比，只有合格的标准记录才显示面积。 */
private fun drawReportPhoto(
    canvas: Canvas,
    text: TextPaint,
    record: CaptureRecord,
    label: String,
    left: Float,
    photos: MutableList<Bitmap>,
    dateFormat: DateTimeFormatter,
    consumer: Boolean = false,
    face: Boolean = false,
) {
    val bounds = RectF(left, 525f, left + 248f, 702f)
    canvas.reportText(text, label, left, 514f, 12f)
    canvas.drawRect(bounds, Paint().apply { color = Color.rgb(237, 243, 245) })
    val photo = if (consumer) banlanExportPhoto(record.imagePath, record.annotation, face) else decodeReportPhoto(record.imagePath)
    if (photo == null) {
        canvas.reportText(text, "原图无法读取", left + 14f, 617f, 11f)
    } else {
        photos += photo
        val scale = minOf(bounds.width() / photo.width, bounds.height() / photo.height)
        val width = photo.width * scale
        val height = photo.height * scale
        val x = bounds.centerX() - width / 2
        val y = bounds.centerY() - height / 2
        canvas.drawBitmap(photo, null, RectF(x, y, x + width, y + height), Paint(Paint.FILTER_BITMAP_FLAG))
    }
    canvas.reportText(text, dateFormat.format(Instant.ofEpochMilli(record.capturedAt)), left, 724f, 11f)
    val area = record.standardClinicArea()?.takeIf { !consumer || record.isBanlanMeasured() }?.let { if (consumer) "大小（平面，约 ${formatClinicArea(it)}）" else "标准面积：${formatClinicArea(it)}" } ?: if (consumer) record.recordLabel() else "原图记录"
    canvas.reportText(text, area, left, 744f, 11f)
}

/** 只解码适合 PDF 的预览尺寸，限制图片内存占用。 */
private fun decodeReportPhoto(path: String): Bitmap? =
    com.example.vitiligo.camera.loadReferencePreview(path, null)?.bitmap

/** 截断超长字段并消除换行，保护页面边距。 */
private fun Canvas.reportText(paint: TextPaint, value: String, x: Float, y: Float, size: Float, width: Float = 515f) {
    paint.textSize = size
    val text = value.replace('\n', ' ').replace('\r', ' ')
    drawText(TextUtils.ellipsize(text, paint, width, TextUtils.TruncateAt.END).toString(), x, y, paint)
}


/** 手账复用报告引擎，并逐张列出全部照片、时间、标签和测量值。 */
private fun appendConsumerRecordPages(
    pdf: PdfDocument, records: List<CaptureRecord>, spotName: String, dates: DateTimeFormatter, face: Boolean,
) {
    for ((index, record) in records.withIndex()) {
        val page = pdf.startPage(PdfDocument.PageInfo.Builder(595, 842, index + 2).create())
        var bitmap: Bitmap? = null
        try {
            val canvas = page.canvas
            canvas.drawColor(Color.WHITE)
            val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(25, 15, 54) }
            canvas.reportText(text, "斑斓手账 · $spotName", 40f, 52f, 21f)
            canvas.reportText(text, dates.format(Instant.ofEpochMilli(record.capturedAt)), 40f, 82f, 13f)
            bitmap = banlanExportPhoto(record.imagePath, record.annotation, face)
            val photo = bitmap
            if (photo == null) canvas.reportText(text, "照片暂不可用", 40f, 150f, 14f)
            else {
                val scale = minOf(515f / photo.width, 440f / photo.height)
                val width = photo.width * scale
                val height = photo.height * scale
                val left = 40f + (515f - width) / 2
                canvas.drawBitmap(photo, null, RectF(left, 110f, left + width, 110f + height), Paint(Paint.FILTER_BITMAP_FLAG))
            }
            val area = record.standardClinicArea().takeIf { record.isBanlanMeasured() }
            canvas.reportText(text, if (area == null) record.recordLabel() else "已测量 · 大小（平面，约 ${formatClinicArea(area)}）", 40f, 588f, 14f)
            record.analysis?.colorDifference?.takeIf { area != null && it.isFinite() }?.let {
                canvas.reportText(text, "ΔE*ab：${"%.2f".format(it)}（无量纲）", 40f, 618f, 12f)
            }
            val metadata = runCatching { com.google.gson.JsonParser.parseString(record.metadataJson).asJsonObject }.getOrNull()
            metadata?.get("banlanTag")?.takeIf { it.isJsonPrimitive }?.asString?.let {
                canvas.reportText(text, "标签：$it", 40f, 648f, 12f)
            }
            canvas.reportText(text, "算法版本：${record.analysis?.algorithmVersion ?: "外观记录"}", 40f, 687f, 10f)
            canvas.reportText(text, record.banlanSourceLabel(), 40f, 715f, 10f)
            canvas.reportText(text, BANLAN_COLOR_REFERENCE, 40f, 746f, 10f)
            canvas.reportText(text, "记录供个人回看，不能代替医生的专业意见。", 40f, 770f, 10f)
        } finally {
            bitmap?.recycle()
            pdf.finishPage(page)
        }
    }
}

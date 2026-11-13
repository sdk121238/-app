package com.example.vitiligo.presentation

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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

internal data class DoctorReportAction(val enabled: Boolean, val open: (String) -> Unit)

/** 用系统文件选择器为当前病灶导出报告，写入成功后登记导出审计。 */
@Composable
internal fun rememberDoctorCaseReport(workspace: PatientWorkspace, patientId: String): DoctorReportAction {
    val context = LocalContext.current.applicationContext
    val app = context as VitiligoApplication
    val scope = rememberCoroutineScope()
    var pendingLesionId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingSessionId by rememberSaveable { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val lesionId = pendingLesionId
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
                    val records = workspace.captures.observeForLesion(lesionId).first()
                    val audited = withContext(Dispatchers.IO + NonCancellable) {
                        check(sessionId != null && app.auth.session.value?.sessionId == sessionId)
                        writeDoctorCasePdf(context.contentResolver, uri, patient.name, lesion.bodySite, records)
                        // 文件已关闭后再记录审计；页面退出时也完成这一步。
                        runCatching { workspace.clinic.log("REPORT_EXPORTED", patientId) }.isSuccess
                    }
                    val message = if (audited) "已导出随访报告" else "报告已保存，审计记录写入失败"
                    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    Toast.makeText(context, "随访报告导出失败，请重试", Toast.LENGTH_LONG).show()
                } finally {
                    saving = false
                }
            }
        }
    }
    return DoctorReportAction(enabled = !saving && pendingLesionId == null) { lesionId ->
        if (!saving && pendingLesionId == null) {
            pendingLesionId = lesionId
            pendingSessionId = app.auth.session.value?.sessionId
            try {
                picker.launch("病灶随访报告.pdf")
            } catch (_: Exception) {
                pendingLesionId = null
                pendingSessionId = null
                Toast.makeText(context, "无法打开系统文件选择器", Toast.LENGTH_LONG).show()
            }
        }
    }
}

/** 汇总完整标准测量序列，附上最早和最近的原图以保留历史照片语境。 */
private fun writeDoctorCasePdf(
    resolver: ContentResolver,
    uri: Uri,
    patientName: String,
    bodySite: String,
    captures: List<CaptureRecord>,
) {
    val records = captures.sortedWith(compareBy<CaptureRecord> { it.capturedAt }.thenBy { it.id })
    val areas = records.mapNotNull { record -> record.standardClinicArea()?.let { record.capturedAt to it } }
    val dateFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())
    val pdf = PdfDocument()
    val photos = mutableListOf<Bitmap>()
    try {
        val page = pdf.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
        try {
            val canvas = page.canvas
            val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(24, 38, 52) }
            val accent = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(12, 106, 112) }
            val rule = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(198, 213, 218); strokeWidth = 1f }

            canvas.reportText(text, "病灶随访报告", 40f, 57f, 24f)
            canvas.reportText(text, "患者：$patientName", 40f, 86f, 13f)
            canvas.reportText(text, "病灶部位：$bodySite", 40f, 106f, 13f)
            canvas.reportText(text, "导出时间：${dateFormat.format(Instant.now())}", 40f, 126f, 11f)
            canvas.drawLine(40f, 146f, 555f, 146f, rule)
            canvas.reportText(text, "标准采集面积趋势", 40f, 177f, 17f)
            if (areas.isEmpty()) {
                canvas.reportText(text, "暂无符合标准的测量数据。", 40f, 207f, 12f)
            } else {
                val latest = areas.last().second
                val change = areas.getOrNull(areas.lastIndex - 1)?.let { "，较上次 ${formatClinicArea(latest - it.second, signed = true)}" }.orEmpty()
                canvas.reportText(text, "共 ${areas.size} 次 · 最近 ${formatClinicArea(latest)}$change", 40f, 207f, 12f)
                drawReportTrend(canvas, text, rule, accent, areas, dateFormat)
            }
            canvas.reportText(text, "原图对照", 40f, 483f, 17f)
            val first = records.firstOrNull()
            val last = records.lastOrNull()
            if (first == null || last == null) {
                canvas.reportText(text, "暂无已保存照片。", 40f, 512f, 12f)
            } else {
                drawReportPhoto(canvas, text, first, if (first == last) "采集照片" else "最早采集", 40f, photos, dateFormat)
                if (first != last) drawReportPhoto(canvas, text, last, "最近采集", 307f, photos, dateFormat)
            }
            canvas.drawLine(40f, 774f, 555f, 774f, rule)
            canvas.reportText(text, "仅标准采集计入面积和趋势。原图用于随访对照。", 40f, 796f, 11f)
        } finally {
            pdf.finishPage(page)
        }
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
        if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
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
) {
    val bounds = RectF(left, 525f, left + 248f, 702f)
    canvas.reportText(text, label, left, 514f, 12f)
    canvas.drawRect(bounds, Paint().apply { color = Color.rgb(237, 243, 245) })
    val photo = decodeReportPhoto(record.imagePath)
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
    val area = record.standardClinicArea()?.let { "标准面积：${formatClinicArea(it)}" } ?: "原图记录"
    canvas.reportText(text, area, left, 744f, 11f)
}

/** 只解码适合 PDF 的预览尺寸，限制图片内存占用。 */
private fun decodeReportPhoto(path: String): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 960) sample *= 2
    return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
}

/** 截断超长字段并消除换行，保护页面边距。 */
private fun Canvas.reportText(paint: TextPaint, value: String, x: Float, y: Float, size: Float, width: Float = 515f) {
    paint.textSize = size
    val text = value.replace('\n', ' ').replace('\r', ' ')
    drawText(TextUtils.ellipsize(text, paint, width, TextUtils.TruncateAt.END).toString(), x, y, paint)
}

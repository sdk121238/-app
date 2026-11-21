/** 标定贴打印页：通过系统 CreateDocument 让用户选择 PDF 保存位置，并以 IO 调度器生成实际尺寸页面。 */
package com.example.vitiligo.presentation

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.example.vitiligo.presentation.components.*
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.vitiligo.VitiligoApplication
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.objdetect.Objdetect
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 展示贴片使用指导，并让用户选择保存位置后生成打印 PDF。 */
@Composable
fun CalibrationStickerScreen(onBack: () -> Unit, consumer: Boolean = false) {
    val context = LocalContext.current
    val app = context.applicationContext as VitiligoApplication
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    // SAF 返回的 URI 由用户授权写入；取消选择时不启动生成任务，也不申请额外文件权限。
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri: Uri? ->
        if (uri != null) scope.launch {
            saving = true
            message = runCatching { withContext(Dispatchers.IO) { writeCalibrationPdf(context, uri) } }
                .fold({ "已生成标定贴打印页。打印时选择“实际大小/100%”，不要选择“适合页面”。" }, { "PDF 生成失败：${it.message ?: "未知错误"}" })
            saving = false
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        PageHeading(if (consumer) "小贴与拍照教程" else "标定贴与拍摄指导", if (consumer) "打印与使用" else "标准采集准备", onBack)
        InfoCard("01 · 打印标准贴片", "规格 54 × 28 mm；ArUco DICT_4X4_50 ID 0，码边长 20 mm；黑、灰、白参考块各 8 × 20 mm。打印后用尺核对码的边长。")
        InfoCard(if (consumer) "02 · 放在小斑点旁边" else "02 · 放在病灶附近", if (consumer) "小贴与想记录的皮肤保持在同一平面，整张入镜，避开弯折、遮挡和反光。" else "让完整贴片与病灶处于同一拍摄平面，避开弯折、遮挡和反光。黑、灰、白参考块需一同入镜。")
        InfoCard("03 · 根据提示调整", "手机相机会提示曝光、清晰度与稳定性；识别到贴片后还可检查尺寸、角度和参考块。没有合格贴片时可拍参考照，不计算面积和色差。")
        if (consumer) Text("大小是平面估算。手指、膝盖等弧形部位的误差可能更大。")
        Text("打印时必须使用 100% 实际尺寸。不同打印机和材料会改变颜色块的反射值；未测量前仅用于工程验证，不是临床色彩标准。")
        Text("贴片材料与皮肤接触安全性需另行确认。初次请用尺测量打印出来的 20 mm 标记边长。", style = MaterialTheme.typography.bodySmall)
        if (!app.openCvReady) Text("OpenCV 初始化失败；无法生成有效 ArUco 码，请重启应用或检查安装包。", color = MaterialTheme.colorScheme.error)
        Button(onClick = { picker.launch("v1-aruco-calibration-target.pdf") }, enabled = app.openCvReady && !saving, modifier = Modifier.fillMaxWidth()) {
            Text("生成可打印 PDF")
        }
        if (saving) CircularProgressIndicator()
        message?.let { Text(it, color = if (it.startsWith("PDF 生成失败")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) }
        OutlinedButton(onClick = onBack) { Text("返回") }
    }
}

/** 在 A4 PDF 上按指定实际尺寸绘制标准 OpenCV 标记，并释放绘图资源。 */
private fun writeCalibrationPdf(context: Context, uri: Uri) {
    val dictionary = Objdetect.getPredefinedDictionary(Objdetect.DICT_4X4_50)
    val marker = Mat()
    val pdf = PdfDocument()
    var bitmap: Bitmap? = null
    try {
        Objdetect.generateImageMarker(dictionary, 0, 1200, marker, 1)
        bitmap = Bitmap.createBitmap(marker.cols(), marker.rows(), Bitmap.Config.ARGB_8888)
        Utils.matToBitmap(marker, bitmap)
        val pageInfo = PdfDocument.PageInfo.Builder(A4_WIDTH_PT, A4_HEIGHT_PT, 1).create()
        val page = pdf.startPage(pageInfo)
        drawSticker(page.canvas, bitmap)
        pdf.finishPage(page)
        val output = context.contentResolver.openOutputStream(uri) ?: throw IOException("无法写入所选文件")
        output.use { pdf.writeTo(it) }
    } finally {
        bitmap?.recycle()
        marker.release()
        pdf.close()
    }
}

/** 按实际毫米尺寸排布 ArUco 码、参考色块和打印核对说明。 */
private fun drawSticker(canvas: Canvas, marker: Bitmap) {
    // PDF 坐标以 point 为单位；pt(mm) 将贴片尺寸精确换算到 72 point/in 的页面坐标系。
    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.BLACK; textSize = 11f }
    canvas.drawText("V1 ArUco calibration target — print at 100% / actual size", pt(22.0), pt(36.0), textPaint)
    val x0 = pt(25.4)
    val y0 = pt(50.8)
    val mm = ::pt
    val paperPaint = Paint().apply { color = android.graphics.Color.WHITE }
    canvas.drawRect(x0, y0, x0 + mm(54.0), y0 + mm(28.0), paperPaint)
    val markerLeft = x0 + mm(2.0)
    val markerTop = y0 + mm(4.0)
    canvas.drawBitmap(marker, null, RectF(markerLeft, markerTop, markerLeft + mm(20.0), markerTop + mm(20.0)), Paint(Paint.FILTER_BITMAP_FLAG))
    drawSwatch(canvas, x0 + mm(24.0), y0 + mm(4.0), android.graphics.Color.rgb(16, 16, 16))
    drawSwatch(canvas, x0 + mm(34.0), y0 + mm(4.0), android.graphics.Color.rgb(128, 128, 128))
    drawSwatch(canvas, x0 + mm(44.0), y0 + mm(4.0), android.graphics.Color.rgb(240, 240, 240))
    val caption = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.DKGRAY; textSize = 9f }
    canvas.drawText("Target size: 54 × 28 mm. Verify the 20 mm marker edge with a ruler.", x0, y0 + mm(33.0), caption)
}

/** 绘制固定为 8 × 20 毫米的参考色块，供拍摄时校验颜色。 */
private fun drawSwatch(canvas: Canvas, left: Float, top: Float, color: Int) {
    val paint = Paint().apply { this.color = color }
    canvas.drawRect(left, top, left + pt(8.0), top + pt(20.0), paint)
}

/** 将毫米换算为 PDF 的点坐标，保证贴片按实际尺寸绘制。 */
private fun pt(mm: Double): Float = (mm * POINTS_PER_MM).toFloat()

private const val POINTS_PER_MM = 72.0 / 25.4
private const val A4_WIDTH_PT = 595
private const val A4_HEIGHT_PT = 842

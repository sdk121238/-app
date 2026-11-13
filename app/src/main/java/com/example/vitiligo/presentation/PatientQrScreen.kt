package com.example.vitiligo.presentation

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.presentation.components.PageHeading
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.objdetect.QRCodeDetector
import java.util.UUID

/** 识别患者编号并在当前工作区定位病例。二维码内容不作为身份或写入授权。 */
@Composable
internal fun PatientQrScreen(onBack: () -> Unit, onPatient: (String) -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as VitiligoApplication
    val workspace = remember(app) { app.workspace }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { image ->
        if (image == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            try {
                val payload = withContext(Dispatchers.Default) {
                    val mat = Mat()
                    try {
                        Utils.bitmapToMat(image, mat)
                        QRCodeDetector().detectAndDecode(mat)
                    } finally { mat.release(); image.recycle() }
                }
                val id = patientCodeId(payload)
                val identifier = payload.trim().takeIf { it.isNotEmpty() && it.length <= 64 }
                val patient = if (id != null) workspace.patients.get(id) else if (identifier != null) {
                    workspace.patients.observeAll().first().singleOrNull {
                        it.systemNumber.equals(identifier, ignoreCase = true) || it.hospitalChartNumber.equals(identifier, ignoreCase = true)
                    }
                } else null
                if (patient != null) onPatient(patient.id)
                else message = if (id == null && identifier == null) "未识别到患者二维码，请让完整二维码入镜。" else "当前档案没有唯一匹配，请核对病历号后从患者列表查找。"
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (_: Exception) {
                message = "识别失败，请重新拍摄。"
            } finally { busy = false }
        }
    }
    val open = {
        try { camera.launch(null) }
        catch (_: android.content.ActivityNotFoundException) { message = "设备没有可用的相机应用，请通过姓名查找。" }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) open() else message = "开启相机权限后可以扫描患者二维码。"
    }
    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        PageHeading("扫描患者二维码", "查找本机病例", onBack)
        Text("将含医院病历号、系统编号或患者标识的二维码放在取景框内并拍照。")
        Button(enabled = !busy && app.openCvReady, onClick = {
            message = null
            if (context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) open()
            else permission.launch(Manifest.permission.CAMERA)
        }) { Text("打开相机") }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (!app.openCvReady) Text("二维码识别暂不可用，可从工作台搜索患者。")
        message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

/** 支持 UUID 和机构生成的 vitiligo:patient:<UUID> 编码。 */
internal fun patientCodeId(payload: String): String? {
    val value = payload.trim().removePrefix("vitiligo:patient:")
    return runCatching { UUID.fromString(value).toString().takeIf { it.equals(value, ignoreCase = true) } }.getOrNull()
}

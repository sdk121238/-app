/**
 * 单 Activity Compose 应用入口。
 * NavHost 按功能路由患者列表、患者病灶、相机采集、历史、离线上传队列和标定贴说明；
 * 业务数据由各页面通过 Application 中的 Repository 获取，路由参数仅传递稳定 ID。
 */
package com.example.vitiligo

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.vitiligo.presentation.PatientScreen
import com.example.vitiligo.presentation.PatientDetailScreen
import com.example.vitiligo.presentation.HomeScreen
import com.example.vitiligo.presentation.UploadQueueScreen
import com.example.vitiligo.presentation.CaptureHistoryScreen
import com.example.vitiligo.presentation.CalibrationStickerScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { VitiligoApp() }
    }
}

@Composable
fun VitiligoApp() {
    MaterialTheme {
        Surface {
            val navController = rememberNavController()
            // 路由使用病灶/患者 ID，避免在导航栈中传递大型图片或 Room 实体对象。
            NavHost(navController, startDestination = "home") {
                composable("home") { HomeScreen(onPatients = { navController.navigate("patients") }, onUploadQueue = { navController.navigate("uploads") }, onCalibrationTarget = { navController.navigate("sticker") }) }
                composable("patients") { PatientScreen(onPatientSelected = { navController.navigate("patient/$it") }) }
                composable("patient/{patientId}") { backStack ->
                    PatientDetailScreen(
                        backStack.arguments?.getString("patientId") ?: "",
                        onOpenCapture = { lesionId -> navController.navigate("capture/$lesionId") },
                        onOpenHistory = { lesionId -> navController.navigate("history/$lesionId") },
                    )
                }
                composable("capture/{lesionId}") { backStack ->
                    com.example.vitiligo.camera.CaptureSessionScreen(backStack.arguments?.getString("lesionId") ?: "", onBack = { navController.popBackStack() })
                }
                composable("uploads") { UploadQueueScreen() }
                composable("history/{lesionId}") { backStack -> CaptureHistoryScreen(backStack.arguments?.getString("lesionId") ?: "") }
                composable("sticker") { CalibrationStickerScreen(onBack = { navController.popBackStack() }) }
            }
        }
    }
}

/** 原生 Compose 导航容器：统一安全区与顶层导航，相机/复核页面隐藏底栏。 */
package com.example.vitiligo

import android.os.Bundle
import android.net.Uri
import androidx.navigation.NavType
import androidx.navigation.navArgument
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.navigation.compose.*
import com.example.vitiligo.presentation.*
import com.example.vitiligo.presentation.components.*
import com.example.vitiligo.presentation.theme.VitiligoTheme

class MainActivity : ComponentActivity() {
    /** 设置系统栏与边到边布局，并挂载 Compose 应用入口。 */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 固定浅色背景配深色系统图标，Android 15 边到边布局也使用同一套安全区策略。
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(android.graphics.Color.WHITE, android.graphics.Color.WHITE))
        setContent { VitiligoApp() }
    }
}

/** 订阅认证会话，切换登录页或当前账号的导航界面。 */
@Composable
fun VitiligoApp() {
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as VitiligoApplication
    val session by app.auth.session.collectAsState()
    val current = session
    if (current == null) VitiligoTheme { com.example.vitiligo.presentation.auth.LoginScreen() }
    else key(current.sessionId) { AuthenticatedApp(current) }
}

/** 会话改变时销毁整棵导航树，退出后不能通过系统返回重进旧账号页面。 */
@Composable
private fun AuthenticatedApp(session: com.example.vitiligo.domain.auth.AuthSession) {
    VitiligoTheme {
        val navController = rememberNavController()
        val entry by navController.currentBackStackEntryAsState()
        val route = entry?.destination?.route ?: "home"
        val inCapture = route.startsWith("capture/")
        val selected = when {
            route == "account" -> "account"
            route == "uploads" -> "uploads"
            route == "patients" || route.startsWith("patient/") || route.startsWith("history/") -> "patients"
            else -> "home"
        }
        /** 切换顶层页面时清理详情栈，并避免重复打开当前页面。 */
        fun navigateTop(destination: String) {
            if (route == destination) return
            navController.navigate(destination) {
                // 顶层入口回到对应根页面，避免返回首页时又恢复刚弹出的患者详情栈。
                popUpTo("home")
                launchSingleTop = true
            }
        }
        // 所有入口共用同一条采集路由，草稿标识作为可空查询参数传递。
        fun openCapture(lesionId: String, draftId: String? = null) {
            val destination = "capture/${Uri.encode(lesionId)}" + (draftId?.let { "?draftId=${Uri.encode(it)}" } ?: "")
            navController.navigate(destination) { launchSingleTop = true }
        }
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (!inCapture) NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    listOf(Triple("home", "首页", Glyph.HOME), Triple("patients", "患者", Glyph.PATIENT), Triple("uploads", "数据管理", Glyph.TASKS), Triple("account", "我的", Glyph.PATIENT)).forEach { (destination, label, glyph) ->
                        NavigationBarItem(selected = selected == destination, onClick = { navigateTop(destination) },
                            icon = { AppGlyph(glyph, tint = if (selected == destination) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) }, label = { Text(label) })
                    }
                }
            },
        ) { padding ->
            // 消费 Scaffold 已处理的窗口边距，子页面不会再次重复添加状态栏或导航栏高度。
            NavHost(navController, startDestination = "home", modifier = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                composable("home") { HomeScreen(onPatients = { navigateTop("patients") }, onUploadQueue = { navigateTop("uploads") }, onCalibrationTarget = { navController.navigate("sticker") },
                    onCapture = { lesionId, draftId -> openCapture(lesionId, draftId) },
                    onHistory = { navController.navigate("history/${Uri.encode(it)}") },
                    onDrafts = { navController.navigate("drafts") }) }
                composable("patients") { PatientScreen(onPatientSelected = { navController.navigate("patient/$it") }, onBack = { navController.popBackStack() }) }
                composable("patient/{patientId}") { backStack ->
                    PatientDetailScreen(backStack.arguments?.getString("patientId") ?: "",
                        onOpenCapture = { openCapture(it) },
                        onOpenHistory = { navController.navigate("history/$it") }, onBack = { navController.popBackStack() })
                }
                composable("capture/{lesionId}?draftId={draftId}", arguments = listOf(
                    navArgument("draftId") { type = NavType.StringType; nullable = true; defaultValue = null },
                )) { backStack ->
                    com.example.vitiligo.camera.CaptureSessionScreen(backStack.arguments?.getString("lesionId") ?: "", onBack = { navController.popBackStack() }, draftId = backStack.arguments?.getString("draftId"))
                }
                composable("drafts") { DraftsScreen(onResume = { lesionId, draftId -> openCapture(lesionId, draftId) }, onBack = { navController.popBackStack() }) }
                composable("uploads") { UploadQueueScreen() }
                composable("account") { com.example.vitiligo.presentation.auth.AccountScreen(session) }
                composable("history/{lesionId}") { backStack -> CaptureHistoryScreen(backStack.arguments?.getString("lesionId") ?: "", onBack = { navController.popBackStack() }, onCapture = { openCapture(it) }) }
                composable("sticker") { CalibrationStickerScreen(onBack = { navController.popBackStack() }) }
            }
        }
    }
}

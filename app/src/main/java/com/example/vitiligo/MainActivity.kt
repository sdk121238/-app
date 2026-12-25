/** 原生 Compose 导航容器：统一安全区与顶层导航，相机/复核页面隐藏底栏。 */
package com.example.vitiligo

import android.os.Bundle
import android.os.Build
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
import com.example.vitiligo.domain.auth.AccountRole
import com.example.vitiligo.presentation.*
import com.example.vitiligo.presentation.components.*
import com.example.vitiligo.presentation.theme.VitiligoTheme
import com.example.vitiligo.presentation.auth.DoctorUnlockScreen
import com.example.vitiligo.presentation.auth.doctorUnlockEnabled
import com.example.vitiligo.presentation.banlan.BanlanApp
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var attachedCamera by mutableStateOf<Int?>(null)

    /** 仅接受已实际枚举的目标设备。系统授权仍由 UsbManager 确认。 */
    private fun acceptCamera(intent: android.content.Intent) {
        if (!BuildConfig.BANLAN || intent.action != android.hardware.usb.UsbManager.ACTION_USB_DEVICE_ATTACHED) return
        @Suppress("DEPRECATION")
        val usb = intent.getParcelableExtra<android.hardware.usb.UsbDevice>(android.hardware.usb.UsbManager.EXTRA_DEVICE) ?: return
        val actual = (getSystemService(USB_SERVICE) as android.hardware.usb.UsbManager).deviceList[usb.deviceName] ?: return
        if (actual.vendorId == 0x048e && actual.productId == 0xa333) attachedCamera = actual.deviceId
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        acceptCamera(intent)
    }

    /** 设置系统栏与边到边布局，并挂载 Compose 应用入口。 */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) acceptCamera(intent)
        // 固定浅色背景配深色系统图标，Android 15 边到边布局也使用同一套安全区策略。
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(android.graphics.Color.WHITE, android.graphics.Color.WHITE))
        setContent {
            if (BuildConfig.BANLAN) BanlanApp(application as VitiligoApplication, attachedCamera) { attachedCamera = null }
            else VitiligoApp()
        }
    }
}

/** 订阅认证会话，切换登录页或当前账号的导航界面。 */
@Composable
fun VitiligoApp() {
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as VitiligoApplication
    val session by app.auth.session.collectAsState()
    val current = session
    if (current == null) VitiligoTheme { com.example.vitiligo.presentation.auth.LoginScreen() }
    else key(current.sessionId) {
        val requiresUnlock = remember(current.sessionId) {
            !current.offline && current.profile.role == AccountRole.HOSPITAL_STAFF && doctorUnlockEnabled(app)
        }
        var unlocked by remember(current.sessionId) {
            mutableStateOf(!requiresUnlock || app.unlockedDoctorSession == current.sessionId)
        }
        if (Build.VERSION.SDK_INT >= 30 && !unlocked) VitiligoTheme { DoctorUnlockScreen { unlocked = true } }
        else {
            SideEffect { app.unlockedDoctorSession = current.sessionId }
            AuthenticatedApp(current)
        }
    }
}

/** 会话改变时销毁整棵导航树，退出后不能通过系统返回重进旧账号页面。 */
@Composable
private fun AuthenticatedApp(session: com.example.vitiligo.domain.auth.AuthSession) {
    val doctorWorkflow = !session.offline && session.profile.role == AccountRole.HOSPITAL_STAFF
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as VitiligoApplication
    val scope = rememberCoroutineScope()
    VitiligoTheme {
        val navController = rememberNavController()
        val entry by navController.currentBackStackEntryAsState()
        val route = entry?.destination?.route ?: "home"
        val inCapture = route.startsWith("capture/")
        val selected = when {
            route == "account" || route == "clinic-audit" -> "account"
            route == "records" || (route.startsWith("history/") && entry?.arguments?.getBoolean("fromRecords") == true) -> "records"
            route == "uploads" -> "home"
            route == "patients" || route.startsWith("patient/") || route.startsWith("history/") || route.startsWith("timeline/") -> "patients"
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

        /** 从病例列表进入时复用该病灶的未完成拍摄，并在读取后确认导航仍属于同一会话。 */
        fun openQuickCapture(lesionId: String, origin: String) {
            val workspace = app.workspace
            scope.launch {
                val draft = workspace.drafts.latestForLesion(lesionId)
                if (app.auth.session.value?.sessionId == session.sessionId &&
                    app.workspace === workspace && navController.currentDestination?.route == origin
                ) openCapture(lesionId, draft?.captureId)
            }
        }

        /** 打开病例原有病灶路由，工作台与档案共享同一份记录。 */
        fun openPatient(patientId: String) = navController.navigate("patient/${Uri.encode(patientId)}") { launchSingleTop = true }

        /** 保存后替换采集页，并将本次采集标识交给对比页。 */
        fun openHistory(lesionId: String, savedCaptureId: String? = null, fromRecords: Boolean = false) {
            val destination = "history/${Uri.encode(lesionId)}" +
                (savedCaptureId?.let { "?savedCaptureId=${Uri.encode(it)}&fromRecords=$fromRecords" } ?: "")
            navController.navigate(destination) {
                if (savedCaptureId != null && !fromRecords) navController.currentDestination?.id?.let { popUpTo(it) { inclusive = true } }
                launchSingleTop = true
            }
        }
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (!inCapture) NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    listOf(Triple("home", "今日", Glyph.HOME), Triple("patients", "患者", Glyph.PATIENT),
                        Triple("records", "记录", Glyph.DOCUMENT), Triple("account", "我的", Glyph.SETTINGS)).forEach { (destination, label, glyph) ->
                        NavigationBarItem(selected = selected == destination, onClick = { navigateTop(destination) },
                            icon = { AppGlyph(glyph, tint = if (selected == destination) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) }, label = { Text(label) })
                    }
                }
            },
        ) { padding ->
            // 消费 Scaffold 已处理的窗口边距，子页面不会再次重复添加状态栏或导航栏高度。
            NavHost(navController, startDestination = "home", modifier = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                composable("home") {
                    DoctorPatientBrowser(onBack = null, workbench = DoctorWorkbenchActions(
                            onOpenPatient = ::openPatient,
                            onManagePatients = { navigateTop("patients") },
                            onDrafts = { navController.navigate("drafts") },
                            onCalibrationTarget = { navController.navigate("sticker") },
                            onScanPatient = { navController.navigate("patient-code") },
                            onSync = { navController.navigate("uploads") },
                            onQuickCapture = { openQuickCapture(it, "home") },
                    ))
                }
                composable("patients") {
                    PatientScreen(onPatientSelected = ::openPatient,
                        onScanPatient = { navController.navigate("patient-code") },
                        onQuickCapture = { openQuickCapture(it, "patients") })
                }
                composable("records") {
                    ClinicRecordsScreen { lesionId, captureId -> openHistory(lesionId, captureId, fromRecords = true) }
                }
                composable("patient/{patientId}") { backStack ->
                    val patientId = backStack.arguments?.getString("patientId") ?: ""
                    PatientDetailScreen(patientId,
                        onOpenCapture = { openCapture(it) },
                        onOpenHistory = { openHistory(it) }, onBack = { navController.popBackStack() },
                        onResumeDraft = { lesionId, draftId -> openCapture(lesionId, draftId) }, doctorWorkflow = doctorWorkflow,
                        onTimeline = { navController.navigate("timeline/${Uri.encode(patientId)}") },
                        onOpenLesionDrafts = { lesionId -> navController.navigate("drafts?lesionId=${Uri.encode(lesionId)}") })
                }
                composable("timeline/{patientId}") { backStack ->
                    val patientId = backStack.arguments?.getString("patientId").orEmpty()
                    ClinicRecordsScreen(patientId = patientId, onBack = { navController.popBackStack() }) { lesionId, captureId ->
                        openHistory(lesionId, captureId, fromRecords = true)
                    }
                }
                composable("capture/{lesionId}?draftId={draftId}", arguments = listOf(
                    navArgument("draftId") { type = NavType.StringType; nullable = true; defaultValue = null },
                )) { backStack ->
                    val lesionId = backStack.arguments?.getString("lesionId") ?: ""
                    com.example.vitiligo.camera.CaptureSessionScreen(lesionId, onBack = { navController.popBackStack() },
                        draftId = backStack.arguments?.getString("draftId"), onSaved = { captureId ->
                            if (navController.currentBackStackEntry == backStack) openHistory(lesionId, captureId)
                        })
                }
                composable("drafts?lesionId={lesionId}", arguments = listOf(
                    navArgument("lesionId") { type = NavType.StringType; nullable = true; defaultValue = null },
                )) { backStack ->
                    DraftsScreen(onResume = { lesionId, draftId -> openCapture(lesionId, draftId) },
                        onBack = { navController.popBackStack() }, lesionId = backStack.arguments?.getString("lesionId"))
                }
                composable("uploads") { UploadQueueScreen(onBack = { navController.popBackStack() }) }
                composable("account") {
                    com.example.vitiligo.presentation.auth.AccountScreen(session,
                        onAudit = if (doctorWorkflow) {{ navController.navigate("clinic-audit") }} else null)
                }
                composable("history/{lesionId}?savedCaptureId={savedCaptureId}&fromRecords={fromRecords}", arguments = listOf(
                    navArgument("savedCaptureId") { type = NavType.StringType; nullable = true; defaultValue = null },
                    navArgument("fromRecords") { type = NavType.BoolType; defaultValue = false },
                )) { backStack ->
                    val fromRecords = backStack.arguments?.getBoolean("fromRecords") == true
                    CaptureHistoryScreen(backStack.arguments?.getString("lesionId") ?: "", onBack = { navController.popBackStack() },
                        onCapture = { openCapture(it) }, doctorWorkflow = doctorWorkflow,
                        savedCaptureId = backStack.arguments?.getString("savedCaptureId"),
                        onNextCapture = if (!fromRecords) { lesionId, draftId -> openCapture(lesionId, draftId) } else null,
                        onFinishVisit = if (doctorWorkflow && !fromRecords) {{ navigateTop("home") }} else null)
                }
                composable("sticker") { CalibrationStickerScreen(onBack = { navController.popBackStack() }) }
                if (doctorWorkflow) {
                    composable("clinic-audit") { ClinicAuditScreen { navController.popBackStack() } }
                }
                composable("patient-code") {
                    PatientQrScreen(onBack = { navController.popBackStack() }, onPatient = { id ->
                        navController.popBackStack()
                        openPatient(id)
                    })
                }
            }
        }
    }
}

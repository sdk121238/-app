package com.example.vitiligo.presentation.banlan

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.room.withTransaction
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.camera.CaptureSessionScreen
import com.example.vitiligo.data.local.toDomain
import com.example.vitiligo.data.sync.PatientWorkspace
import com.example.vitiligo.domain.model.Lesion
import com.example.vitiligo.domain.model.Patient
import com.example.vitiligo.presentation.rememberDoctorCaseReport
import com.example.vitiligo.presentation.CalibrationStickerScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.example.vitiligo.data.local.deleteUnreferencedCapturePhoto
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import java.util.UUID

internal const val BANLAN_OWNER_ID = "banlan-local-owner"
private const val BOUNDARIES_ACCEPTED = "boundaries_v1_accepted"
private const val ONBOARDING_FINISHED = "onboarding_finished"
private const val CAPTURE_ROUTE = "capture/{spotId}?draftId={draftId}&replacesCaptureId={replacesCaptureId}"
private const val RESULT_ROUTE = "saved/{spotId}/{captureId}"

/** 斑斓的独立入口。消费版只读写本机工作区。 */
@Composable
fun BanlanApp(app: VitiligoApplication, attachedCamera: Int? = null, consumeCamera: () -> Unit = {}) {
    val workspace = app.banlanWorkspace
    val preferences = remember(app) { app.getSharedPreferences("banlan_onboarding", Context.MODE_PRIVATE) }
    val nav = rememberNavController()
    var homeRequest by rememberSaveable { mutableStateOf(0) }
    var appearanceTipSeen by remember { mutableStateOf(preferences.getBoolean("appearance_tip_seen", false)) }
    var captureGuideSeen by remember { mutableStateOf(preferences.getBoolean("capture_guide_seen", false)) }
    val spots by remember(workspace) { workspace.lesions.observeForPatient(BANLAN_OWNER_ID) }
        .collectAsStateWithLifecycle(initialValue = null)
    val records by remember(workspace) {
        workspace.database.captures().observeAll().map { rows -> rows.map { it.toDomain() }.filterNot { it.isBanlanTestRecord() } }
            .flowOn(Dispatchers.Default)
    }.collectAsStateWithLifecycle(initialValue = null)
    val drafts by remember(workspace) { workspace.database.drafts().observeForPatient(BANLAN_OWNER_ID).map { rows ->
            rows.filterNot { it.banlanOrigin == "DEBUG_INJECTED" || it.deviceModel == "合成测试" }
        } }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val noteStore = remember(app) { BanlanSpotNotes(app) }
    val notes by noteStore.values.collectAsStateWithLifecycle()
    val otherSites by noteStore.bodySites.collectAsStateWithLifecycle()
    var sitesReady by remember(workspace) { mutableStateOf(false) }
    val reminderStore = remember(app) { BanlanReminderStore(app) }
    val reminderSettings by reminderStore.settings.collectAsStateWithLifecycle()
    LaunchedEffect(workspace) {
        workspace.database.withTransaction {
            workspace.database.lesions().all().filter { it.patientId == BANLAN_OWNER_ID }.forEach { row ->
                val normalized = banlanBodySite(row.bodySite)
                val detail = normalized.removePrefix("其他 · ").takeIf { it != normalized && it.isNotBlank() }
                noteStore.preserveBodySite(row.id, detail)
                val site = if (normalized.startsWith("其他 · ")) "其他" else normalized
                if (site != row.bodySite) workspace.database.lesions().upsert(row.copy(bodySite = site))
            }
        }
        sitesReady = true
    }
    val visibleSpots = remember(spots, sitesReady) {
        spots?.takeIf { sitesReady }?.map { spot ->
            if (spot.bodySite.startsWith("其他 · ")) spot.copy(bodySite = "其他") else spot
        }
    }
    val report = rememberDoctorCaseReport(workspace, BANLAN_OWNER_ID, consumer = true)
    LaunchedEffect(workspace) { workspace.drafts.cleanRetakePhotos() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { reminderStore.refresh() }
    LaunchedEffect(spots, records) {
        val localSpots = spots ?: return@LaunchedEffect
        val recorded = records ?: return@LaunchedEffect
        val latestBySpot = recorded.groupBy { it.lesionId }.mapValues { (_, rows) -> rows.maxOf { it.capturedAt } }
        reminderStore.replaceLastCaptures(localSpots.associate { spot -> spot.id to (latestBySpot[spot.id] ?: spot.createdAt) })
        reminderStore.refresh()
    }
    val back: () -> Unit = { nav.popBackStack() }

    fun openSpot(spotId: String, page: String, fromResult: Boolean = false) {
        val current = nav.currentBackStackEntry
        if (current?.destination?.route == "spot/{spotId}/{page}" &&
            current.arguments?.getString("spotId") == spotId && current.arguments?.getString("page") == page) return
        nav.navigate("spot/${Uri.encode(spotId)}/$page") {
            if (fromResult) popUpTo("main")
        }
    }

    fun openCapture(spotId: String, draftId: String? = null, replace: String? = null, replacesCaptureId: String? = null) {
        val replacement = replacesCaptureId ?: drafts.find { it.captureId == draftId }?.replacesCaptureId
        val query = buildList {
            if (draftId != null) add("draftId=${Uri.encode(draftId)}")
            if (replacement != null) add("replacesCaptureId=${Uri.encode(replacement)}")
        }
        val route = "capture/${Uri.encode(spotId)}" + if (query.isEmpty()) "" else query.joinToString("&", prefix = "?")
        nav.navigate(route) {
            if (replace != null) popUpTo(replace) { inclusive = true }
            launchSingleTop = true
        }
    }

    fun openDefaultCapture() {
        val currentSpots = visibleSpots ?: return
        val history = records ?: return
        val spot = banlanDefaultCaptureSpot(currentSpots, history)
        if (spot == null) nav.navigate("pick") { launchSingleTop = true }
        else openCapture(spot.id)
    }

    // 冷启动先走完首次使用说明。拍照、编辑和复核期间不强制切页。
    val currentEntry by nav.currentBackStackEntryAsState()
    LaunchedEffect(currentEntry, attachedCamera) {
        if (attachedCamera == null) return@LaunchedEffect
        when (currentEntry?.destination?.route) {
            null, "start", "onboarding", CAPTURE_ROUTE, "supplement/{spotId}/{captureId}" -> Unit
            "main" -> nav.navigate("account/spectral-camera") { launchSingleTop = true }
            "account/{page}" -> if (currentEntry?.arguments?.getString("page") != "spectral-camera") consumeCamera()
            else -> consumeCamera()
        }
    }
    BanlanTheme {
        Surface(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                NavHost(nav, startDestination = "start", modifier = Modifier.fillMaxSize()) {
                    composable("start") {
                        LaunchedEffect(Unit) {
                            val accepted = preferences.getBoolean(BOUNDARIES_ACCEPTED, false)
                            val finished = accepted && preferences.getBoolean(ONBOARDING_FINISHED, false)
                            nav.navigate(if (finished) "main" else "onboarding") {
                                popUpTo("start") { inclusive = true }
                            }
                        }
                    }
                    composable("onboarding") {
                        BanlanOnboarding(
                            boundariesAccepted = preferences.getBoolean(BOUNDARIES_ACCEPTED, false),
                            onAccept = { preferences.edit().putBoolean(BOUNDARIES_ACCEPTED, true).apply() },
                            onFinish = { firstShot ->
                                preferences.edit().putBoolean(ONBOARDING_FINISHED, true).apply()
                                nav.navigate("main") { popUpTo("onboarding") { inclusive = true } }
                                if (firstShot) nav.navigate("pick")
                            },
                        )
                    }
                    composable("main") {
                        BanlanMain(
                            spots = visibleSpots,
                            homeRequest = homeRequest,
                            records = records.orEmpty(),
                            onPick = ::openDefaultCapture,
                            captureReady = visibleSpots != null && records != null,
                            onCreateSpot = { nav.navigate("new-spot") { launchSingleTop = true } },
                            onAllSpots = { nav.navigate("spots") { launchSingleTop = true } },
                            onFootprints = { openSpot(it, "detail") },
                            onSpotCapture = { openCapture(it) },
                            onSpotRename = { openSpot(it, "rename") },
                            onPauseReminder = reminderStore::pause,
                            onReminderSettings = { nav.navigate("reminders") { launchSingleTop = true } },
                            reminderDueDates = reminderSettings.dueDates(),
                            activeReminderIds = reminderSettings.activeIds(),
                            followUpDays = reminderSettings.defaultSchedule.frequency.days,
                            onSpotReminder = { openSpot(it, "reminder") },
                            showAppearanceTip = !appearanceTipSeen,
                            onDismissAppearanceTip = {
                                appearanceTipSeen = true
                                preferences.edit().putBoolean("appearance_tip_seen", true).apply()
                            },
                            onCaptureGuide = { nav.navigate("capture-guide") },
                            onOpenFootprints = { openSpot(it, "footprints") },
                            myPage = {
                                BanlanAccountPage("me", app, reminderStore, noteStore, back,
                                    onPage = { nav.navigate("account/$it") },
                                    onReminder = { nav.navigate("reminders") },
                                    onTutorial = { nav.navigate("capture-guide") },
                                    onAbout = { nav.navigate("about") })
                            },
                        )
                    }
                    composable("spots") {
                        BanlanSpotsPage(
                            spots = visibleSpots,
                            records = records.orEmpty(),
                            activeReminderIds = reminderSettings.activeIds(),
                            onBack = back,
                            onCreate = { nav.navigate("new-spot") { launchSingleTop = true } },
                            onOpenSpot = { openSpot(it, "detail") },
                            onCapture = { openCapture(it) },
                            onRename = { openSpot(it, "rename") },
                            onPauseReminder = reminderStore::pause,
                        )
                    }
                    composable("pick") {
                        BanlanPickSpot(
                            spots = visibleSpots,
                            drafts = drafts,
                            onBack = back,
                            onCreate = { nav.navigate("new-spot") { launchSingleTop = true } },
                            onPick = { id ->
                                val previous = nav.previousBackStackEntry?.destination?.route
                                openCapture(id, replace = if (previous == CAPTURE_ROUTE) CAPTURE_ROUTE else "pick")
                            },
                            onResume = { id, draftId ->
                                val previous = nav.previousBackStackEntry?.destination?.route
                                openCapture(id, draftId, replace = if (previous == CAPTURE_ROUTE) CAPTURE_ROUTE else "pick")
                            },
                            records = records.orEmpty(),
                            showGuide = !captureGuideSeen,
                            onGuide = { nav.navigate("capture-guide") },
                            onGuideSeen = {
                                captureGuideSeen = true
                                preferences.edit().putBoolean("capture_guide_seen", true).apply()
                            },
                        )
                    }
                    composable("capture-guide") {
                        BanlanPage("拍摄指南", onBack = back) {
                            item { CameraChoices() }
                            item { BanlanCapturePreparation() }
                            item { androidx.compose.material3.OutlinedButton(onClick = { nav.navigate("sticker-guide") }) {
                                androidx.compose.material3.Text("查看小贴摆放示意")
                            } }
                            item { QuickHelp("怎样查看光谱分析？", "在足迹里打开含光谱的记录，点选分析。先选想观察的位置，再点旁边光照相近的皮肤。") }
                        }
                    }
                    composable("new-spot") { entry ->
                        val id = rememberSaveable { UUID.randomUUID().toString() }
                        BanlanNewSpot(
                            onBack = back,
                            create = { name, site -> workspace.createBanlanSpot(id, name, site, noteStore) },
                            onCreated = {
                                if (nav.currentBackStackEntry == entry) {
                                    val replace = if (nav.previousBackStackEntry?.destination?.route == "pick") {
                                        if (runCatching { nav.getBackStackEntry(CAPTURE_ROUTE) }.isSuccess) CAPTURE_ROUTE else "pick"
                                    } else "new-spot"
                                    openCapture(id, replace = replace)
                                }
                            },
                        )
                    }
                    composable(CAPTURE_ROUTE, arguments = listOf(
                        navArgument("draftId") { type = NavType.StringType; nullable = true; defaultValue = null },
                        navArgument("replacesCaptureId") { type = NavType.StringType; nullable = true; defaultValue = null },
                    )) { entry ->
                        val initialId = requireNotNull(entry.arguments?.getString("spotId"))
                        var spotId by rememberSaveable(initialId) { mutableStateOf(initialId) }
                        val replacement = entry.arguments?.getString("replacesCaptureId")
                        val draft = entry.arguments?.getString("draftId")
                        val canSwitch = replacement == null && draft == null
                        var spectral by rememberSaveable(initialId) {
                            val usb = app.getSystemService(Context.USB_SERVICE) as android.hardware.usb.UsbManager
                            mutableStateOf(canSwitch && preferences.getBoolean("lastSpectral", false) &&
                                usb.deviceList.values.any { it.vendorId == 0x048e && it.productId == 0xa333 })
                        }
                        fun saved(id: String, fromPhone: Boolean) {
                            if (nav.currentBackStackEntry != entry) return
                            preferences.edit().putBoolean("lastSpectral", !fromPhone).apply()
                            nav.navigate("saved/${Uri.encode(spotId)}/${Uri.encode(id)}") {
                                popUpTo(CAPTURE_ROUTE) { inclusive = true }
                                launchSingleTop = true
                            }
                            if (fromPhone && draft == null) nav.currentBackStackEntry?.savedStateHandle?.set("newPhoto", true)
                        }
                        if (spectral) MateSpecCameraPage(
                            onBack = back, spots = visibleSpots.orEmpty(), records = records.orEmpty(), spotId = spotId,
                            attachedId = attachedCamera, consumeAttach = consumeCamera,
                            onPhone = { spectral = false }, onSpot = { spotId = it },
                            onLinked = { _, id -> saved(id, false) },
                        ) else CaptureSessionScreen(
                            lesionId = spotId,
                            onBack = back,
                            draftId = draft,
                            onSaved = { saved(it, true) },
                            banlanWorkspace = workspace,
                            replacesCaptureId = replacement,
                            spotToolbar = if (canSwitch) { enabled ->
                                LaunchedEffect(attachedCamera, enabled) {
                                    if (attachedCamera != null && enabled && nav.currentBackStackEntry == entry) spectral = true
                                }
                                BanlanCaptureSpotToolbar(enabled, { spectral = true },
                                    { nav.navigate("pick") { launchSingleTop = true } })
                            } else null,
                        )
                    }
                    composable(RESULT_ROUTE) { entry ->
                        val spotId = requireNotNull(entry.arguments?.getString("spotId"))
                        val captureId = requireNotNull(entry.arguments?.getString("captureId"))
                        BanlanSaved(
                            onSupplement = if (entry.savedStateHandle.get<Boolean>("newPhoto") == true) {
                                { nav.navigate("supplement/${Uri.encode(spotId)}/${Uri.encode(captureId)}") { launchSingleTop = true } }
                            } else null,
                            spot = visibleSpots?.find { it.id == spotId },
                            record = records?.find { it.id == captureId && it.lesionId == spotId },
                            loading = records == null,
                            onBack = back,
                            onRetake = { replacePhoto ->
                                if (replacePhoto) openCapture(spotId, replacesCaptureId = captureId)
                                else openCapture(spotId, replace = RESULT_ROUTE)
                            },
                            onHome = { homeRequest++; nav.popBackStack("main", inclusive = false) },
                            onFootprints = { openSpot(spotId, "footprints", fromResult = true) },
                            onExportForDoctor = { report.open(spotId) },
                            exportEnabled = report.enabled,
                        )
                    }
                    composable("supplement/{spotId}/{captureId}") { entry ->
                        val spotId = requireNotNull(entry.arguments?.getString("spotId"))
                        val phone = records?.find { it.id == entry.arguments?.getString("captureId") && it.lesionId == spotId }
                        if (phone == null || phone.hasSpectrum) {
                            if (records != null) LaunchedEffect(Unit) {
                                if (nav.currentBackStackEntry == entry) back()
                            }
                        } else MateSpecCameraPage(onBack = back, spots = visibleSpots.orEmpty(),
                            records = records.orEmpty(), spotId = spotId, phone = phone,
                            attachedId = attachedCamera, consumeAttach = consumeCamera,
                            onLinked = { _, _ -> if (nav.currentBackStackEntry == entry) back() })
                    }
                    composable("spot/{spotId}/{page}") { entry ->
                        val spotId = requireNotNull(entry.arguments?.getString("spotId"))
                        val page = requireNotNull(entry.arguments?.getString("page"))
                        val spot = visibleSpots?.find { it.id == spotId }
                        val history = remember(records, spotId) { records?.filter { it.lesionId == spotId } }
                        when (page) {
                            "detail" -> BanlanSpotDetail(
                                spot, history, notes[spotId].orEmpty(), reminderSettings.summary(spotId), back,
                                onCapture = { openCapture(spotId) },
                                onFootprints = { openSpot(spotId, "footprints") },
                                onCompare = { openSpot(spotId, "compare") },
                                onNote = { openSpot(spotId, "note") },
                                onReminder = { openSpot(spotId, "reminder") },
                                onRename = { openSpot(spotId, "rename") },
                                onTrend = { openSpot(spotId, "trend") },
                                onExport = { days -> report.open(spotId, days) },
                                exportEnabled = report.enabled && !history.isNullOrEmpty(),
                                otherSite = otherSites[spotId],
                                drafts = drafts.filter { it.lesionId == spotId },
                                onResumeDraft = { openCapture(spotId, it) },
                                onDelete = {
                                    val left = workspace.deleteBanlanSpot(spotId, noteStore, app.spectralRoot)
                                    if (left > 0) android.widget.Toast.makeText(app, "有 $left 项文件未能清除", android.widget.Toast.LENGTH_LONG).show()
                                    back()
                                },
                            )
                            "footprints" -> BanlanFootprintWall(
                                spot, history, back, onCapture = { openCapture(spotId) },
                                onOpen = { captureId -> nav.navigate("saved/${Uri.encode(spotId)}/${Uri.encode(captureId)}") },
                                onCompare = { openSpot(spotId, "compare") },
                                onExport = { report.open(spotId) },
                                exportEnabled = report.enabled,
                            )
                            "compare" -> BanlanCompare(spot, history, back)
                            "trend" -> BanlanTrend(spot, history, back)
                            "reminder" -> if (spot != null) BanlanReminderScreen(reminderStore, spotId, spot.note, back)
                            "note", "rename" -> if (spot != null) {
                                val renaming = page == "rename"
                                BanlanSpotEdit(if (renaming) spot.note else notes[spotId].orEmpty(), renaming, back) { value ->
                                    if (renaming) workspace.renameBanlanSpot(spotId, value) else noteStore.save(spotId, value)
                                }
                            }
                        }
                    }
                    composable("reminders") { BanlanReminderScreen(reminderStore, onBack = back) }
                    composable("account/{page}") { entry ->
                        if (entry.arguments?.getString("page") == "spectral-camera") {
                            MateSpecCameraPage(onBack = back, spots = visibleSpots.orEmpty(), records = records.orEmpty(),
                                attachedId = attachedCamera, consumeAttach = consumeCamera,
                                onLinked = { id, _ -> openSpot(id, "footprints") })
                        } else BanlanAccountPage(requireNotNull(entry.arguments?.getString("page")), app, reminderStore, noteStore, back)
                    }
                    composable("sticker-guide") { CalibrationStickerScreen(onBack = back, consumer = true) }
                    composable("about") { BanlanAbout(onBack = back) }
                }
            }
        }
    }
}

/** Update the existing spot so photos, drafts and reminders keep the same spot ID. */
private suspend fun PatientWorkspace.renameBanlanSpot(id: String, name: String) = database.withTransaction {
    require(name.isNotBlank())
    val spot = requireNotNull(lesions.get(id)?.takeIf { it.patientId == BANLAN_OWNER_ID })
    lesions.save(spot.copy(note = name, updatedAt = System.currentTimeMillis()))
}

/** 首个小斑点与本机占位账号一起写入，失败时一并回滚。 */
private suspend fun PatientWorkspace.createBanlanSpot(id: String, rawName: String, rawSite: String, notes: BanlanSpotNotes) {
    val name = rawName.trim()
    val normalized = banlanBodySite(rawSite)
    val custom = normalized.removePrefix("其他 · ").takeIf { it != normalized && it.isNotBlank() }
    val bodySite = if (custom != null) "其他" else normalized
    require(name.isNotEmpty() && rawSite.isNotBlank())
    database.withTransaction {
        // 表单在旋转或进程恢复后沿用相同 ID，避免提交成功却未跳转时重复创建。
        if (lesions.get(id) != null) return@withTransaction
        val now = System.currentTimeMillis()
        if (patients.get(BANLAN_OWNER_ID) == null) {
            patients.save(Patient(id = BANLAN_OWNER_ID, name = "斑斓", createdAt = now))
        }
        if (custom != null) notes.preserveBodySite(id, custom)
        lesions.save(Lesion(id = id, patientId = BANLAN_OWNER_ID, bodySite = bodySite, note = name, createdAt = now))
    }
}


/** 先提交删除档案和关联记录，再清理已经没有引用的本机文件。 */
private suspend fun PatientWorkspace.deleteBanlanSpot(id: String, notes: BanlanSpotNotes, root: java.io.File): Int = withContext(Dispatchers.IO) {
    val (paths, spectra) = database.withTransaction {
        require(database.lesions().get(id)?.patientId == BANLAN_OWNER_ID)
        val paths = (database.captures().imagePathsForSpot(id) + database.drafts().imagePathsForSpot(id)).distinct()
        val names = database.captures().all().filter { it.lesionId == id }.mapNotNull { it.toDomain().spectralName }
        database.drafts().deleteForSpot(id)
        database.captures().deleteForSpot(id)
        database.lesions().delete(id)
        database.lesions().deleteOrdinal(id)
        paths to names
    }
    val failures = database.withTransaction {
        val retained = database.captures().imagePaths() + database.drafts().imagePaths()
        paths.count { !deleteUnreferencedCapturePhoto(directory, it, retained) }
    }
    notes.deleteSpot(id)
    failures + root.removeSpectra(spectra)
}

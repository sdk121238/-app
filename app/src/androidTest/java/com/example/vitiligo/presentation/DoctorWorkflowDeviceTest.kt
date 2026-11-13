package com.example.vitiligo.presentation

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.Manifest
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import android.accessibilityservice.AccessibilityService
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.vitiligo.MainActivity
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.camera.EditorDraftSnapshot
import com.example.vitiligo.data.sync.PatientWorkspace
import com.example.vitiligo.data.local.SyncValueEntity
import com.example.vitiligo.domain.auth.LoginRequest
import com.example.vitiligo.domain.model.CaptureRecord
import com.example.vitiligo.domain.model.ImagePoint
import com.example.vitiligo.domain.model.LesionAnnotation
import com.example.vitiligo.domain.model.AnalysisResult
import com.example.vitiligo.domain.model.CLINIC_STICKER_ID
import com.example.vitiligo.domain.model.CalibrationInfo
import com.example.vitiligo.domain.model.Lesion
import com.example.vitiligo.domain.model.Patient
import com.example.vitiligo.domain.model.SyncStatus
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.objdetect.Objdetect

/** 验证医生从工作台恢复草稿后，真实导航自动打开本次随访对比。 */
@RunWith(AndroidJUnit4::class)
class DoctorWorkflowDeviceTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as VitiligoApplication

    /** 以医生身份完成仅照片草稿，检查对比界面以及 Room 中的归档结果。 */
    @Test
    fun savingReferenceDraftFromWorkbenchOpensFollowUpComparison(): Unit = runBlocking {
        val previousSession = app.auth.session.value
        check(previousSession == null || previousSession.offline) { "设备测试需要未登录或离线状态" }
        val previousBaseUrl = app.backendSettings.baseUrl
        val doctorId = UUID.randomUUID().toString()
        val patientId = UUID.randomUUID().toString()
        val lesionId = UUID.randomUUID().toString()
        val nextLesionId = UUID.randomUUID().toString()
        val patientName = "欧阳明华"
        val chartNumber = "MZ-260841"
        val screenshots = InstrumentationRegistry.getArguments().getString("clinicScreenshots") == "true"

        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            launch(Dispatchers.IO) { serveDoctorApi(server, doctorId) }
            var testWorkspace: PatientWorkspace? = null
            try {
                if (previousSession?.offline == true) app.auth.logout()
                app.backendSettings.baseUrl = "http://127.0.0.1:${server.localPort}/api/v1"
                app.auth.login(LoginRequest("doctor-test", "loopback-password"))
                assertEquals(doctorId, app.auth.session.value?.profile?.id)

                val workspace = app.workspace.also { testWorkspace = it }
                val yesterday = System.currentTimeMillis() - 86_400_000L
                workspace.patients.save(Patient(patientId, patientName, createdAt = yesterday,
                    phoneNumber = "13900007316", gender = "FEMALE", birthYearMonth = "1986-04",
                    hospitalChartNumber = chartNumber))
                workspace.patients.save(Patient(UUID.randomUUID().toString(), patientName, createdAt = yesterday,
                    gender = "MALE", birthYearMonth = "1967-09"))
                workspace.lesions.save(Lesion(lesionId, patientId, "左手背", createdAt = yesterday))
                workspace.lesions.save(Lesion(nextLesionId, patientId, "右手背", createdAt = yesterday - 1))
                val previousPhoto = if (screenshots) writeIllustration(workspace.directory, "previous.png", 0)
                    else writePhoto(workspace.directory, "previous.png", Color.DKGRAY)
                val draftPhoto = if (screenshots) writeIllustration(workspace.directory, "draft.png", 12)
                    else writePhoto(workspace.directory, "draft.png", Color.LTGRAY)
                val contour = listOf(ImagePoint(176f, 182f), ImagePoint(219f, 149f), ImagePoint(284f, 143f),
                    ImagePoint(330f, 177f), ImagePoint(348f, 225f), ImagePoint(320f, 261f), ImagePoint(252f, 272f),
                    ImagePoint(195f, 247f), ImagePoint(164f, 214f))
                val previous = CaptureRecord("previous", lesionId, previousPhoto.path, yesterday,
                    deviceModel = "设备测试", referenceOnly = true)
                if (screenshots) {
                    val baseline = previous.copy(source = "CAMERA", referenceOnly = false,
                        calibration = CalibrationInfo(CLINIC_STICKER_ID, 20.0, 4.0, qualityScore = 0.95),
                        analysis = AnalysisResult(340.0, colorDifference = 11.0),
                        annotation = LesionAnnotation(contour, 640, 384),
                        syncStatus = SyncStatus.SYNCED,
                        metadataJson = """{"clinicCaptureKind":"STANDARD"}""")
                    workspace.captures.save(baseline.copy(capturedAt = yesterday - 8 * 86_400_000L))
                    workspace.captures.save(baseline.copy(id = "newer", imagePath = draftPhoto.path,
                        analysis = AnalysisResult(697.0, colorDifference = 9.0), syncStatus = SyncStatus.PENDING))
                } else workspace.captures.save(previous)
                repeat(10) { index ->
                    workspace.captures.save(CaptureRecord("older-$index", lesionId, previousPhoto.path,
                        yesterday - (index + 1) * 86_400_000L, deviceModel = "设备测试", referenceOnly = true,
                        syncStatus = SyncStatus.SYNCED))
                }
                val draft = workspace.drafts.create(lesionId, draftPhoto.path, "设备测试")
                if (screenshots) workspace.drafts.saveEditor(draft.captureId, EditorDraftSnapshot(
                    points = contour, step = 1, mode = "edit", originalCandidatePoints = contour,
                    originalCandidateVersion = "示例轮廓", segmentationVersion = "示例轮廓").encode())
                val nextDraft = workspace.drafts.create(nextLesionId, draftPhoto.path, "设备测试", referenceOnly = true)
                // 同日先拍后约的首次随访也应完成，并保留原排期。
                val dueAt = System.currentTimeMillis()
                workspace.clinic.schedule(patientId, dueAt)
                if (screenshots) {
                    workspace.database.sync().saveValue(SyncValueEntity("sync-attention", "NETWORK"))
                    screenshotClinicPages(chartNumber, workspace, lesionId)
                    return@use
                }

                ActivityScenario.launch(MainActivity::class.java).use {
                    awaitText("今日随访")
                    awaitText(chartNumber, click = true, scroll = true, exact = false)
                    awaitText("病例详情", scroll = true, exact = false)
                    awaitText("左手背", click = true, scroll = true)
                    awaitText("继续拍摄", click = true, scroll = true)
                    awaitText("保留参考照片")
                    awaitText("质控未通过", exact = false)
                    awaitText("保存为仅照片记录", click = true, scroll = true)
                    awaitText("确认仅保存参考照片", click = true)
                    awaitText("本次随访记录")
                    awaitText("本次照片已保存")
                    awaitText("所选两次对比", scroll = true)
                    awaitText("继续拍摄下一处 · 右手背", click = true, scroll = true)
                    awaitText("保留参考照片")
                    assertTrue(instrumentation.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
                    awaitText("医生结论", scroll = true)
                    awaitText("仅记录", scroll = true)
                    awaitText("确认医生结论", click = true, scroll = true)
                    awaitText("完成随访，下一位", click = true, scroll = true)
                    awaitText("今日随访", scroll = true)
                    awaitText("本次已完成", scroll = true)
                    awaitText("记录", click = true)
                    awaitText("拍摄与随访记录")
                    awaitText(chartNumber, click = true, scroll = true, exact = false)
                    awaitText("本次随访记录")
                }

                val saved = workspace.database.captures().get(draft.captureId)
                assertEquals(draft.captureId, saved?.id)
                assertEquals(lesionId, saved?.lesionId)
                assertTrue(saved?.referenceOnly == true)
                assertNull(workspace.drafts.get(draft.captureId))
                assertEquals(nextLesionId, workspace.drafts.get(nextDraft.captureId)?.lesionId)
                assertEquals("RECORD_ONLY", workspace.database.clinic().observeConclusion(draft.captureId).first()?.assessment)
                val plan = requireNotNull(workspace.database.clinic().plan(patientId))
                assertEquals(dueAt, plan.dueAt)
                assertTrue(plan.completedAt != null)
            } finally {
                try {
                    withContext(NonCancellable) {
                        try {
                            app.auth.logout()
                        } finally {
                            testWorkspace?.let { workspace ->
                                workspace.database.close()
                                app.deleteDatabase("vitiligo-${workspace.id}.db")
                                File(workspace.directory, "previous.png").delete()
                                File(workspace.directory, "draft.png").delete()
                                workspace.directory.delete()
                                workspace.directory.parentFile?.delete()
                            }
                            app.backendSettings.baseUrl = previousBaseUrl
                            if (previousSession?.offline == true) app.auth.continueOffline()
                        }
                    }
                } finally {
                    server.close()
                }
            }
        }
    }

    /** 通过真实导航采集评审截图，只在显式截图模式下运行。 */
    private fun screenshotClinicPages(chartNumber: String, workspace: PatientWorkspace, lesionId: String) {
        instrumentation.uiAutomation.grantRuntimePermission(app.packageName, Manifest.permission.CAMERA)
        ActivityScenario.launch(MainActivity::class.java).use {
            awaitText("今日随访")
            awaitText("需关注", scroll = true)
            awaitText("+105.0%", exact = false)
            screenshot("08-today-attention.png")
            awaitText("同步状态", click = true, scrollBack = true)
            awaitText("同步详情")
            awaitText("同步需要处理")
            screenshot("03-sync-detail.png")
            back()
            awaitText("今日随访")
            awaitText("我的", click = true)
            awaitText("设备测试医生")
            awaitText("退出登录", click = true, scroll = true)
            awaitText("待同步采集记录：1 条", exact = false)
            screenshot("05-pending-signout.png")
            awaitText("取消", click = true)
            awaitText("我的", exact = true)
            awaitText("今日", click = true)
            awaitText("今日随访")
            awaitText(chartNumber, click = true, scroll = true, exact = false)
            awaitText("基本信息")
            awaitText("添加病灶", click = true, scroll = true)
            awaitText("添加随访病灶")
            screenshot("04-add-lesion.png")
            awaitText("取消", click = true)
            awaitText("随访时间轴", click = true, scroll = true)
            awaitText("随访时间轴")
            awaitText("面积 7.0 cm²", scrollBack = true)
            screenshot("02-follow-up-timeline.png")
            awaitText("面积 7.0 cm²", click = true, scrollBack = true)
            awaitText("系统建议 · 扩大", exact = false, scroll = true)
            screenshot("09-standard-result.png")
            back()
            awaitText("随访时间轴", scrollBack = true)
            back()
            awaitText("病例详情", exact = false, scroll = true)
            awaitText("左手背", click = true, scroll = true)
            awaitText("查看历史与趋势", click = true, scroll = true)
            awaitText("所选两次对比", scroll = true)
            awaitText("随访变化", scroll = true)
            screenshot("01-lesion-history.png", 800)
            back()
            awaitText("复拍", click = true, scroll = true)
            awaitText("拍照并复核", exact = false)
            awaitText("仅拍参考照", ready = true)
            awaitText("参考照仅记录外观，不计算面积", exact = false)
            screenshot("06-live-capture.png", 1_500)
            awaitText("质控详情", click = true)
            awaitText("标定贴")
            awaitText("对齐")
            screenshot("10-live-quality-sheet.png")
            awaitText("返回取景", click = true, scroll = true)
            awaitText("仅拍参考照", click = true)
            awaitText("未带标定贴", click = true)
            awaitText("拍摄参考照片", ready = true)
            screenshot("11-live-reference-reason.png")
            awaitText("拍摄参考照片", click = true)
            awaitText("保留参考照片")
            val referenceDraft = runBlocking { requireNotNull(workspace.drafts.latestForLesion(lesionId)) }
            assertTrue(referenceDraft.referenceOnly)
            assertEquals("参考拍摄原因：未带标定贴", referenceDraft.qualityNote)
            back()
            awaitText("继续拍摄", scroll = true)
            runBlocking { workspace.drafts.discard(referenceDraft.captureId) }
        }
    }

    /** 把当前真实设备画面输出为 PNG，截图目录不包含真实病例资料。 */
    private fun screenshot(name: String, settleMillis: Long = 450) {
        instrumentation.waitForIdleSync()
        SystemClock.sleep(settleMillis)
        val bitmap = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
        try {
            File(requireNotNull(app.getExternalFilesDir(null)), name).outputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally { bitmap.recycle() }
    }

    /** 合成拍摄样图，用于说明轮廓与对比界面。 */
    private fun writeIllustration(directory: File, name: String, shift: Int): File {
        check(directory.isDirectory || directory.mkdirs())
        val file = File(directory, name).absoluteFile
        val bitmap = Bitmap.createBitmap(640, 384, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.shader = LinearGradient(0f, 0f, 640f, 384f, intArrayOf(0xFFBE8267.toInt(), 0xFFE2AA8E.toInt(), 0xFFA36E56.toInt()),
                null, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, 640f, 384f, paint)
            paint.shader = null
            paint.color = 0xFFF0D4BF.toInt()
            canvas.drawOval(169f + shift, 148f + shift, 343f - shift, 269f - shift, paint)
            val random = java.util.Random(417)
            paint.color = 0x48744931
            repeat(16000) {
                canvas.drawCircle(random.nextFloat() * 640, random.nextFloat() * 384, 1.1f, paint)
            }
            // 以 4 px/mm 按项目标定贴布局绘制；实际由 App 的 OpenCV 检测器复核。
            paint.color = Color.WHITE
            canvas.drawRect(400f, 40f, 616f, 152f, paint)
            val marker = Mat()
            val markerImage = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888)
            try {
                Objdetect.generateImageMarker(Objdetect.getPredefinedDictionary(Objdetect.DICT_4X4_50), 0, 80, marker, 1)
                Utils.matToBitmap(marker, markerImage)
                canvas.drawBitmap(markerImage, null, RectF(408f, 56f, 488f, 136f), null)
            } finally { marker.release(); markerImage.recycle() }
            listOf(16, 128, 240).forEachIndexed { index, gray ->
                paint.color = Color.rgb(gray, gray, gray)
                val left = 496f + index * 40f
                canvas.drawRect(left, 56f, left + 32f, 136f, paint)
            }
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }
        return file
    }

    /** 生成独立 PNG 原图，确保草稿可以通过工作区文件校验。 */
    private fun writePhoto(directory: File, name: String, color: Int): File {
        check(directory.isDirectory || directory.mkdirs())
        val image = File(directory, name).absoluteFile
        val bitmap = Bitmap.createBitmap(128, 96, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(color)
            image.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            bitmap.recycle()
        }
        return image
    }

    /** 等待 Compose 语义节点，需要时点击可用的祖先或向下滚动。 */
    private fun awaitText(text: String, click: Boolean = false, scroll: Boolean = false, exact: Boolean = true,
        ready: Boolean = false, overflow: Boolean = false, scrollBack: Boolean = false) {
        if (overflow) awaitText("更多操作", click = true)
        val automation = instrumentation.uiAutomation
        val deadline = SystemClock.uptimeMillis() + 25_000
        var nextScroll = SystemClock.uptimeMillis() + 1_000
        var visible = ""
        while (SystemClock.uptimeMillis() < deadline) {
            val root = automation.rootInActiveWindow
            val node = root?.let { findVisible(it) { candidate ->
                val label = candidate.text?.toString() ?: candidate.contentDescription?.toString()
                (if (exact) label == text else label?.contains(text) == true) &&
                    (!(click || ready) || clickableTarget(candidate) != null)
            } }
            if (node != null) {
                if (!click) return
                if (clickableTarget(node)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return
            }
            if (SystemClock.uptimeMillis() >= nextScroll) {
                visible = root?.let { window ->
                    val labels = mutableListOf<String>()
                    findVisible(window) { candidate ->
                        candidate.text?.let { labels += it.toString() }
                        false
                    }
                    "${window.packageName}：${labels.joinToString(" / ")}"
                }.orEmpty()
                if (scroll || scrollBack) root?.let { scrollWindow(it, scrollBack) }
                nextScroll = SystemClock.uptimeMillis() + 750
            }
            SystemClock.sleep(100)
        }
        throw AssertionError("${if (click) "无法点击" else "未找到"}界面文字：$text；当前可见：$visible")
    }

    private fun back() { assertTrue(instrumentation.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)) }

    /** 点击 Compose 语义所在节点或最近的可操作父节点。 */
    private fun clickableTarget(node: AccessibilityNodeInfo): AccessibilityNodeInfo? =
        generateSequence(node) { it.parent }.firstOrNull { it.isClickable && it.isEnabled }

    /** 尝试所有可见的滚动容器，跳过不能继续滚动的子节点。 */
    private fun scrollWindow(root: AccessibilityNodeInfo, backwards: Boolean) {
        val action = if (backwards) AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD
            else AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD
        findVisible(root) { node -> action in node.actionList && node.performAction(action.id) }
    }

    /** 遍历公开无障碍树，定位符合条件的可见节点。 */
    private fun findVisible(node: AccessibilityNodeInfo, matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (node.isVisibleToUser && matches(node)) return node
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            findVisible(child, matches)?.let { return it }
        }
        return null
    }

    /** 仅在设备回环地址处理医生登录、主治列表和退出。 */
    private fun serveDoctorApi(server: ServerSocket, doctorId: String) {
        while (!server.isClosed) {
            val client = try {
                server.accept()
            } catch (error: SocketException) {
                if (server.isClosed) return
                throw error
            }
            client.use { socket ->
                socket.soTimeout = 5_000
                val request = readRequestLine(socket)
                val (status, json) = when {
                    request == "POST /api/v1/auth/login HTTP/1.1" -> "200 OK" to """
                        {"accessToken":"doctor-access","refreshToken":"doctor-refresh",
                         "expiresAt":${System.currentTimeMillis() + 3_600_000L},
                         "profile":{"id":"$doctorId","account":"doctor-test","displayName":"设备测试医生",
                                    "role":"HOSPITAL_STAFF","organizationId":null,"permissions":[]}}
                    """.trimIndent()
                    request.startsWith("GET /api/v1/patients?") &&
                        "scope=mine" in request.substringAfter('?').substringBefore(' ').split('&') ->
                        "200 OK" to """{"items":[],"nextPageToken":null}"""
                    request == "POST /api/v1/auth/logout HTTP/1.1" -> "204 No Content" to ""
                    else -> "404 Not Found" to """{"code":"NOT_FOUND"}"""
                }
                val body = json.toByteArray(Charsets.UTF_8)
                socket.getOutputStream().apply {
                    write(("HTTP/1.1 $status\r\nContent-Type: application/json\r\n" +
                        "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n").toByteArray(Charsets.US_ASCII))
                    write(body)
                    flush()
                }
            }
        }
    }

    /** 按字节分隔 HTTP 头并读完定长正文，避免提前关闭有未读数据的套接字。 */
    private fun readRequestLine(socket: Socket): String {
        val input = DataInputStream(socket.getInputStream().buffered())
        val header = ByteArrayOutputStream()
        var tail = 0
        while (tail != 0x0d0a0d0a) {
            val byte = input.readUnsignedByte()
            header.write(byte)
            check(header.size() <= 16_384)
            tail = (tail shl 8) or byte
        }
        val lines = header.toString(Charsets.US_ASCII.name()).split("\r\n")
        val length = lines.firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }
            ?.substringAfter(':')?.trim()?.toInt() ?: 0
        check(length in 0..1_048_576)
        input.readFully(ByteArray(length))
        return lines.first()
    }
}

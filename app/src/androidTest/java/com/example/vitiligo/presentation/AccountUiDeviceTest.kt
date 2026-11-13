package com.example.vitiligo.presentation

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.example.vitiligo.BuildConfig
import com.example.vitiligo.MainActivity
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.data.local.SyncValueEntity
import com.example.vitiligo.data.remote.BackendException
import com.example.vitiligo.data.remote.EncryptedCredentialStore
import com.example.vitiligo.data.remote.RemoteCredentials
import com.example.vitiligo.data.sync.PatientWorkspace
import com.example.vitiligo.domain.auth.*
import com.example.vitiligo.domain.model.CaptureRecord
import com.example.vitiligo.domain.model.Lesion
import com.example.vitiligo.domain.model.Patient
import com.example.vitiligo.presentation.auth.AccountScreen
import com.example.vitiligo.presentation.auth.LoginScreen
import com.example.vitiligo.presentation.auth.PasswordInput
import com.example.vitiligo.presentation.theme.VitiligoTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.util.UUID

/** 通过公开无障碍接口验证真实 Compose 交互，避免旧 Espresso 的隐藏输入 API 与新系统不兼容。 */
class AccountUiDeviceTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val automation get() = instrumentation.uiAutomation

    /** 验证密码显示、编辑与重新隐藏后输入内容不丢失。 */
    @Test fun loginPasswordCanBeRevealedEditedAndHiddenWithoutLosingInput() = withContent({ LoginScreen() }) {
        waitUntil { editables().size == 2 }
        setText(1, "Example-Pass123")
        waitUntil { editable(1).isPassword }
        clickDescription("显示密码")
        waitUntil { !editable(1).isPassword && editable(1).text.toString().contains("Example-Pass123") }
        setText(1, "Example-Pass1234")
        clickDescription("隐藏密码")
        waitUntil { editable(1).isPassword }
        clickDescription("显示密码")
        waitUntil { !editable(1).isPassword && editable(1).text.toString().contains("Example-Pass1234") }
        clickDescription("隐藏密码")
        waitUntil { editable(1).isPassword }
        screenshot("qa-login-ui.png")
    }

    /** 验证服务器地址只在显式打开联调弹窗后出现。 */
    @Test fun serverSetupIsHiddenUntilLongPressInDebug() {
        assumeTrue(BuildConfig.DEBUG)
        withContent({ LoginScreen() }) {
            waitUntil { editables().size == 2 }
            assertNull(findText("服务器 API 地址"))
            longPressText("欢迎使用")
            waitUntil { findText("联调设置") != null && editables().size == 1 }
            setText(0, "invalid")
            clickText("保存")
            waitUntil { nodes().any { it.text?.contains("服务器地址必须使用 HTTPS") == true } }
            clickText("取消")
            waitUntil { editables().size == 2 }
            assertNull(findText("服务器 API 地址"))
        }
    }

    /** 验证多个密码框独立控制可见性，重开后恢复隐藏状态。 */
    @Test fun passwordFieldsAreIndependentAndReopeningStartsHidden() {
        var open by mutableStateOf(true)
        withContent({ if (open) Column {
            PasswordInput("Current-Pass123", {}, "当前密码")
            PasswordInput("Next-Pass123456", {}, "新密码")
        } }) { scenario ->
            waitUntil { editables().size == 2 }
            assertTrue(editable(0).isPassword); assertTrue(editable(1).isPassword)
            clickDescription("显示当前密码")
            waitUntil { !editable(0).isPassword }
            assertTrue(editable(0).text.toString().contains("Current-Pass123")); assertTrue(editable(1).isPassword)
            clickDescription("显示新密码")
            waitUntil { !editable(1).isPassword }
            assertTrue(editable(1).text.toString().contains("Next-Pass123456"))
            clickDescription("隐藏当前密码")
            waitUntil { editable(0).isPassword }
            assertFalse(editable(1).isPassword)
            scenario.onActivity { open = false }
            waitUntil { editables().isEmpty() }
            scenario.onActivity { open = true }
            waitUntil { editables().size == 2 }
            assertTrue(editable(0).isPassword); assertTrue(editable(1).isPassword)
        }
    }

    /** 验证离线账号页分区及退出确认交互符合预期。 */
    @Test fun offlineAccountShowsOrganizedSectionsAndLogoutConfirmation() {
        val session = AuthSession("ui-offline", AccountProfile("guest", "", "未验证的医生", AccountRole.HOSPITAL_STAFF), true, 0)
        withContent({ Surface(Modifier.fillMaxSize()) { AccountScreen(session) } }) {
            waitUntil { findText("本机数据") != null }
            assertNotNull(findText("离线访客")); assertNotNull(findText("数据与记录"))
            assertNotNull(findText("未登录线上账号"))
            assertNull(findText("未验证的医生"))
            assertNull(findText("医生"))
            assertNull(findText("修改密码"))
            screenshot("qa-account-ui.png")
            scrollToText("返回登录页")
            clickText("返回登录页")
            waitUntil { findText("离开离线模式？") != null }
            assertNotNull(findText("患者资料、照片、草稿和随访记录将保留在本机。"))
            assertFalse(nodes().any { it.text?.contains("待同步采集记录") == true })
            clickText("取消")
            waitUntil { findText("离开离线模式？") == null }
        }
    }

    /** 验证初始账号仍显示服务器角色，并隐藏占位名称。 */
    @Test fun bootstrapAccountShowsPatientRoleWithoutPlaceholder() {
        val session = AuthSession("ui-patient", AccountProfile("patient-id", "local-owner", "local-owner", AccountRole.PATIENT), false, 0)
        withContent({ Surface(Modifier.fillMaxSize()) { AccountScreen(session) } }) {
            waitUntil { findText("患者") != null }
            assertNotNull(findText("患者账号"))
            assertNull(findText("医生"))
            assertNull(findText("local-owner"))
            scrollToText("修改显示名")
            assertNull(findText("local-owner"))
            scrollToText("退出登录")
            assertNull(findText("服务器地址"))
            clickText("退出登录")
            waitUntil { findText("退出登录？") != null }
            clickText("取消")
            waitUntil { findText("退出登录？") == null }
            scrollToText("切换账号")
            clickText("切换账号")
            waitUntil { findText("切换账号？") != null }
            assertNotNull(findText("使用同一账号登录后，可在“今日”打开“同步详情”继续处理。"))
        }
    }

    /** 从真实登录页走回环认证：角色只由后端返回，不需要修改真实服务器。 */
    @Test fun doctorAccountUsesRoleReturnedByLoopbackBackend(): Unit = runBlocking {
        assumeTrue(BuildConfig.DEBUG)
        val app = instrumentation.targetContext.applicationContext as VitiligoApplication
        val previousSession = app.auth.session.value
        assumeTrue(previousSession == null || previousSession.offline)
        val originalAddress = app.backendSettings.baseUrl
        val doctorId = UUID.randomUUID().toString()
        var workspace: PatientWorkspace? = null
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            launch(Dispatchers.IO) { serveStaffDemo(server, doctorId) }
            try {
                if (previousSession != null) app.auth.logout()
                app.backendSettings.baseUrl = "http://127.0.0.1:${server.localPort}/api/v1"
                ActivityScenario.launch(MainActivity::class.java).use {
                    waitUntil { editables().size == 2 }
                    setText(0, "staff-demo")
                    setText(1, "Loopback-Pass123")
                    scrollToText("登录")
                    clickText("登录")
                    waitUntil { app.auth.session.value?.profile?.id == doctorId }
                    assertEquals(AccountRole.HOSPITAL_STAFF, app.auth.session.value?.profile?.role)
                    workspace = app.workspace
                    clickText("我的")
                    waitUntil { findText("医生") != null }
                    assertNotNull(findText("林医生"))
                    assertNotNull(findText("账号角色由服务器确认"))
                    scrollToText("请联系医院管理员补充医院、科室及职称。")
                    assertNull(findText("staff-demo"))
                    scrollToText("审计记录")
                    clickText("审计记录")
                    waitUntil { findText("操作记录") != null }
                    click { it.contentDescription?.toString() == "返回" }
                    waitUntil { findText("数据与记录") != null }
                    scrollToText("修改密码")
                    assertNull(findText("修改显示名"))
                }
            } finally {
                if (app.auth.session.value?.profile?.id == doctorId) app.auth.logout()
                waitUntil { app.backendSettings.baseUrl = originalAddress; true }
                workspace?.let {
                    it.database.close()
                    app.deleteDatabase("vitiligo-${it.id}.db")
                }
                if (previousSession?.offline == true) app.auth.continueOffline()
                server.close()
            }
        }
    }

    /** 验证恢复标记触发重新登录，并先清除当前会话的持久化凭据。 */
    @Test fun expiredSessionShowsTodayStatusAndClearsCredentialsFromSyncDetails(): Unit = runBlocking {
        assumeTrue(BuildConfig.DEBUG)
        val app = instrumentation.targetContext.applicationContext as VitiligoApplication
        val previousSession = app.auth.session.value
        assumeTrue(previousSession == null || previousSession.offline)
        val originalAddress = app.backendSettings.baseUrl
        val id = UUID.randomUUID().toString()
        val address = "http://127.0.0.1:1/api/v1/$id"
        val store = EncryptedCredentialStore(app, address)
        val profile = AccountProfile(id, "expired-test", "过期会话测试", AccountRole.PATIENT)
        val session = AuthSession(id, profile, false, 0)
        var workspace: PatientWorkspace? = null
        try {
            if (previousSession != null) app.auth.logout()
            app.backendSettings.baseUrl = address
            store.save(RemoteCredentials("test-access", "test-refresh", 0, session, refreshUncertain = true))
            val failure = runCatching { app.auth.refreshSession() }.exceptionOrNull() as? BackendException
            assertEquals("SESSION_EXPIRED", failure?.code)
            assertEquals(id, app.auth.session.value?.sessionId)
            assertEquals(id, app.auth.reauthenticationSessionId.value)
            val testWorkspace = app.workspace.also { workspace = it }
            val now = System.currentTimeMillis()
            testWorkspace.patients.save(Patient("pending-patient", "本机测试患者", createdAt = now))
            testWorkspace.lesions.save(Lesion("pending-lesion", "pending-patient", "手背", createdAt = now))
            testWorkspace.captures.save(CaptureRecord("pending-capture", "pending-lesion", "", now,
                deviceModel = "device-test"))
            testWorkspace.database.sync().saveValue(SyncValueEntity("sync-attention", "SIGN_IN"))
            ActivityScenario.launch(MainActivity::class.java).use {
                clickText("我的")
                waitUntil { findText("登录已过期") != null }
                scrollToText("重新登录")
                clickText("重新登录")
                waitUntil { findText("待同步采集记录：1 条") != null }
                clickText("取消")
                scrollToText("退出登录")
                clickText("退出登录")
                waitUntil { findText("退出登录？") != null && findText("待同步采集记录：1 条") != null }
                screenshot("qa-account-pending-logout.png")
                clickText("取消")
                clickText("今日")
                waitUntil {
                    nodes().any { it.text?.contains("登录已过期") == true } &&
                        nodes().none { it.text?.contains("项需处理") == true }
                }
                click { it.text?.contains("同步状态") == true }
                waitUntil { findText("同步详情") != null && findText("登录已过期") != null }
                assertNotNull(findText("同步已暂停，记录仍保存在此设备上。请使用原账号重新登录以继续同步。"))
                assertNull(findText("重试同步"))
                clickText("重新登录")
                waitUntil { findText("待同步采集记录：1 条") != null }
                clickText("前往登录")
                waitUntil { findText("欢迎使用") != null }
            }
            assertNull(app.auth.session.value)
            assertNull(store.load())
            assertEquals(listOf("pending-capture"), testWorkspace.database.sync().observeUploadQueue().first().map { it.captureId })
        } finally {
            if (app.auth.session.value?.sessionId == id) app.auth.logout()
            store.save(null)
            waitUntil { app.backendSettings.baseUrl = originalAddress; true }
            workspace?.let {
                it.database.close()
                app.deleteDatabase("vitiligo-${it.id}.db")
            }
            if (previousSession?.offline == true) app.auth.continueOffline()
        }
    }

    /** 回环服务只为测试会话提供登录、读取资料和退出响应。 */
    private fun serveStaffDemo(server: ServerSocket, doctorId: String) {
        val profile = """{"id":"$doctorId","account":"staff-demo","displayName":"林医生","role":"HOSPITAL_STAFF","organizationId":null,"permissions":[]}"""
        while (!server.isClosed) {
            val client = try { server.accept() } catch (error: SocketException) {
                if (server.isClosed) return
                throw error
            }
            client.use { socket ->
                socket.soTimeout = 5_000
                val input = BufferedInputStream(socket.getInputStream())
                fun readLine(): String = buildString {
                    while (true) {
                        val byte = input.read()
                        check(byte >= 0 && length < 16_384)
                        if (byte == '\n'.code) break
                        if (byte != '\r'.code) append(byte.toChar())
                    }
                }
                val request = readLine()
                var length = 0
                while (true) {
                    val header = readLine()
                    if (header.isEmpty()) break
                    if (header.startsWith("Content-Length:", ignoreCase = true)) length = header.substringAfter(':').trim().toInt()
                }
                check(length in 0..16_384)
                repeat(length) { check(input.read() >= 0) }
                val (status, json) = when (request) {
                    "POST /api/v1/auth/login HTTP/1.1" -> "200 OK" to
                        """{"accessToken":"staff-access","refreshToken":"staff-refresh","expiresAt":${System.currentTimeMillis() + 3_600_000},"profile":$profile}"""
                    "GET /api/v1/auth/me HTTP/1.1" -> "200 OK" to profile
                    "POST /api/v1/auth/logout HTTP/1.1" -> "204 No Content" to ""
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

    /** 启动真实活动并装载指定 Compose 内容，结束后自动释放场景。 */
    private fun withContent(content: @Composable () -> Unit, check: (ActivityScenario<MainActivity>) -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { it.setContent { VitiligoTheme(content) } }
            check(scenario)
        }
    }
    /** 收集当前窗口的可见无障碍节点，供界面断言和操作共用。 */
    private fun nodes(): List<AccessibilityNodeInfo> {
        val found = mutableListOf<AccessibilityNodeInfo>()
        /** 递归遍历节点树，只收集可见节点用于查找。 */
        fun visit(node: AccessibilityNodeInfo) {
            if (node.isVisibleToUser) found.add(node)
            repeat(node.childCount) { node.getChild(it)?.let(::visit) }
        }
        automation.rootInActiveWindow?.let(::visit)
        return found
    }
    /** 筛选可编辑节点，供密码框及输入操作定位。 */
    private fun editables() = nodes().filter { it.isEditable }
    /** 按界面顺序定位输入框，保持测试操作目标明确。 */
    private fun editable(index: Int) = editables()[index]
    /** 通过公开无障碍动作填写输入框，并等待界面处理。 */
    private fun setText(index: Int, value: String) {
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
        assertTrue(editable(index).performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
        SystemClock.sleep(150)
    }
    /** 按完整文本定位可见节点，供存在性断言使用。 */
    private fun findText(text: String) = nodes().firstOrNull { it.text?.toString() == text }
    /** 按显示文本触发点击，复用可点击父节点查找。 */
    private fun clickText(text: String) = click { it.text?.toString() == text }
    /** 使用真实触摸打开没有可见操作提示的联调入口。 */
    private fun longPressText(text: String) {
        val bounds = Rect()
        requireNotNull(findText(text)).getBoundsInScreen(bounds)
        val downAt = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            if (action == MotionEvent.ACTION_UP) SystemClock.sleep(ViewConfiguration.getLongPressTimeout() + 200L)
            val event = MotionEvent.obtain(downAt, SystemClock.uptimeMillis(), action,
                bounds.exactCenterX(), bounds.exactCenterY(), 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try { assertTrue(automation.injectInputEvent(event, true)) } finally { event.recycle() }
        }
    }
    /** 按内容描述点击图标，覆盖无文本的密码显隐按钮。 */
    private fun clickDescription(text: String) = click { it.contentDescription?.toString() == text }
    /** 等待匹配节点并向上寻找可点击父节点，适配 Compose 语义树。 */
    private fun click(match: (AccessibilityNodeInfo) -> Boolean) {
        waitUntil {
            var target = nodes().firstOrNull(match)
            while (target != null && !target.isClickable) target = target.parent
            target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        }
    }
    /** 逐次滚动直到目标文本出现，失败时给出明确断言。 */
    private fun scrollToText(text: String) {
        repeat(8) {
            if (findText(text) != null) return
            nodes().firstOrNull { it.isScrollable }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            SystemClock.sleep(150)
        }
        assertNotNull("滚动后仍找不到 $text", findText(text))
    }
    /** 在超时内重试界面条件，失败时输出节点信息辅助定位。 */
    private fun waitUntil(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 15_000
        while (SystemClock.uptimeMillis() < deadline) {
            if (runCatching(condition).getOrDefault(false)) return
            SystemClock.sleep(100)
        }
        error("等待 UI 条件失败：" + nodes().joinToString { "${it.text}/${it.contentDescription}/password=${it.isPassword}" })
    }
    /** 截图仅保存到测试设备缓存，不进入发布 APK。 */
    private fun screenshot(name: String) {
        instrumentation.waitForIdleSync()
        SystemClock.sleep(200)
        val bitmap = requireNotNull(automation.takeScreenshot())
        try { File(instrumentation.targetContext.cacheDir, name).outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        } } finally { bitmap.recycle() }
    }
}

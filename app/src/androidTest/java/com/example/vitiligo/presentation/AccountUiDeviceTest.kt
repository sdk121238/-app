package com.example.vitiligo.presentation

import android.graphics.Bitmap
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.example.vitiligo.MainActivity
import com.example.vitiligo.domain.auth.*
import com.example.vitiligo.presentation.auth.AccountScreen
import com.example.vitiligo.presentation.auth.LoginScreen
import com.example.vitiligo.presentation.auth.PasswordInput
import com.example.vitiligo.presentation.theme.VitiligoTheme
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** 通过公开无障碍接口验证真实 Compose 交互，避免旧 Espresso 的隐藏输入 API 与新系统不兼容。 */
class AccountUiDeviceTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val automation get() = instrumentation.uiAutomation

    /** 验证密码显示、编辑与重新隐藏后输入内容不丢失。 */
    @Test fun loginPasswordCanBeRevealedEditedAndHiddenWithoutLosingInput() = withContent({ LoginScreen() }) {
        waitUntil { editables().size == 3 }
        setText(2, "Example-Pass123")
        waitUntil { editable(2).isPassword }
        clickDescription("显示密码")
        waitUntil { !editable(2).isPassword && editable(2).text.toString().contains("Example-Pass123") }
        setText(2, "Example-Pass1234")
        clickDescription("隐藏密码")
        waitUntil { editable(2).isPassword }
        clickDescription("显示密码")
        waitUntil { !editable(2).isPassword && editable(2).text.toString().contains("Example-Pass1234") }
        clickDescription("隐藏密码")
        waitUntil { editable(2).isPassword }
        screenshot("qa-login-ui.png")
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
        val session = AuthSession("ui-offline", AccountProfile("guest", "", "离线访客", AccountRole.GUEST), true, 0)
        withContent({ Surface(Modifier.fillMaxSize()) { AccountScreen(session) } }) {
            waitUntil { findText("本机离线工作区") != null }
            assertNotNull(findText("离线访客")); assertNotNull(findText("当前工作区"))
            assertNull(findText("修改密码"))
            screenshot("qa-account-ui.png")
            scrollToText("离开离线工作区 / 登录账号")
            clickText("离开离线工作区 / 登录账号")
            waitUntil { findText("离开离线工作区？") != null }
            clickText("取消")
            waitUntil { findText("离开离线工作区？") == null }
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

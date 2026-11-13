package com.example.vitiligo.camera

import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.example.vitiligo.MainActivity
import com.example.vitiligo.presentation.theme.VitiligoTheme
import kotlin.math.roundToInt
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveCaptureControlsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation get() = instrumentation.uiAutomation
    private val systemNumber = "SYS-000000000000000000016"

    @Test fun headerActionsHaveVisibleLabelsAndMinimumTouchTargets() {
        withContent({ LiveCaptureHeader(identity(), true, {}, {}, {}, {}) }) {
            val minimum = (48 * instrumentation.targetContext.resources.displayMetrics.density).roundToInt()
            for (label in listOf("构图", "相册", "帮助")) {
                val target = requireNotNull(clickable(await(label)))
                val bounds = Rect().also(target::getBoundsInScreen)
                assertTrue("$label 的触控区域为 $bounds", bounds.width() >= minimum && bounds.height() >= minimum)
            }
        }
    }

    @Test fun systemNumberOpensFromInfoWhenChartNumberIsAvailable() {
        withContent({ LiveCaptureHeader(identity(), true, {}, null, null, {}) }) {
            await("医院病历号 MZ-16")
            assertNull(find("系统编号 $systemNumber"))
            click("信息")
            await("系统编号 $systemNumber")
        }
    }

    @Test fun systemNumberAppearsAsFallbackWithoutChartNumberOrPhoneTail() {
        withContent({ LiveCaptureHeader(identity().copy(hospitalChartNumber = null), true, {}, null, null, {}) }) {
            await("系统编号 $systemNumber")
            assertNull(find("信息"))
        }
    }

    @Test fun compactRowOpensSheetWithAllSixChecksAndDismisses() {
        withContent({
            var showDetails by remember { mutableStateOf(false) }
            val quality = liveCaptureQuality(null, false, LiveStatus("待目视确认", LiveStatusTone.Adjust), true, false)
            Column {
                LiveCaptureStatusRow(quality, enabled = true, onDetails = { showDetails = true })
                if (showDetails) LiveCaptureQualitySheet(quality) { showDetails = false }
            }
        }) {
            await("质控详情")
            assertNull(find("距离"))
            click("质控详情")
            listOf("标定贴", "距离", "角度", "曝光", "对齐", "稳定").forEach { await(it) }
            assertNull(find("清晰度"))
            click("返回取景")
            waitFor { find("距离") == null }
        }
    }

    private fun identity() = CaptureIdentity("李小文", systemNumber, "MZ-16", null, 2, "左前臂")

    private fun withContent(content: @Composable () -> Unit, check: () -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent { VitiligoTheme { Surface(Modifier.fillMaxSize()) { content() } } }
            }
            check()
        }
    }

    private fun find(label: String): AccessibilityNodeInfo? {
        fun visit(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.isVisibleToUser && (node.text?.toString() == label || node.contentDescription?.toString() == label)) return node
            repeat(node.childCount) { index -> node.getChild(index)?.let(::visit)?.let { return it } }
            return null
        }
        return automation.rootInActiveWindow?.let(::visit)
    }

    private fun await(label: String): AccessibilityNodeInfo {
        waitFor { find(label) != null }
        return requireNotNull(find(label))
    }

    private fun clickable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? =
        generateSequence(node) { it.parent }.firstOrNull { it.isClickable && it.isEnabled }

    private fun click(label: String) = waitFor {
        find(label)?.let(::clickable)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }

    private fun waitFor(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 15_000
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return
            SystemClock.sleep(100)
        }
        error("等待相机界面语义节点超时")
    }
}

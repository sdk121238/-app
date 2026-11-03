package com.example.vitiligo.presentation

import android.graphics.Bitmap
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.MainActivity
import com.example.vitiligo.domain.model.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import java.io.File
import java.util.UUID

/** 真实导航/Room 回归：通过公开无障碍接口点击，兼容新系统，避免 Espresso 旧版隐藏输入 API 干扰崩溃复现。 */
class CaptureHistoryScreenDeviceTest {
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as VitiligoApplication
    private val patientId = "history-test-${UUID.randomUUID()}"
    private val lesionId = "$patientId-lesion"
    private val patientName = "历史回归-${patientId.takeLast(6)}"
    private var photo: File? = null

    @After fun cleanUp(): Unit = runBlocking {
        app.patientDeletion.delete(patientId)
        photo?.delete()
    }

    private fun seed(recordCount: Int) {
        runBlocking {
            app.auth.continueOffline() // 历史回归明确通过离线入口准备会话。
            app.patients.save(Patient(patientId, patientName, createdAt = System.currentTimeMillis()))
            app.lesions.save(Lesion(lesionId, patientId, "左手背", createdAt = 1))
            val image = File.createTempFile("history-test", ".png", app.cacheDir).also { photo = it }
            val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
            try { image.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
            finally { bitmap.recycle() }
            repeat(recordCount) { index ->
                app.captures.save(CaptureRecord("$lesionId-$index", lesionId, image.absolutePath, index.toLong(),
                    analysis = AnalysisResult(areaMm2 = 12.0 + index, colorDifference = 3.0 + index), deviceModel = "test"))
            }
        }
    }
    private fun openHistory() {
        clickText("患者")
        waitForText(patientName)
        clickText("查看病灶与随访记录")
        clickText("查看历史与趋势")
        waitForText("历史与趋势")
    }

    @Test fun twoSavedRecordsOpenHistoryAndComparisonWithoutCrashing() {
        seed(2)
        ActivityScenario.launch(MainActivity::class.java).use {
            openHistory()
            waitForText("所选两次对比")
        }
    }

    @Test fun emptyHistoryShowsEmptyState() {
        seed(0)
        ActivityScenario.launch(MainActivity::class.java).use {
            openHistory()
            waitForText("等待第一份采集记录")
        }
    }

    @Test fun singleRecordShowsSummaryAndTrend() {
        seed(1)
        ActivityScenario.launch(MainActivity::class.java).use {
            openHistory()
            waitForText("最近面积")
            waitForText("随访变化")
        }
    }

    @Test fun liveHistoryClearAndReloadUsesOneSnapshot() {
        seed(3)
        ActivityScenario.launch(MainActivity::class.java).use {
            openHistory()
            waitForText("所选两次对比")
            runBlocking { app.database.patients().deletePatientCaptures(patientId) }
            waitForText("等待第一份采集记录")
            runBlocking {
                repeat(2) { index ->
                    app.captures.save(CaptureRecord("$lesionId-new-$index", lesionId, requireNotNull(photo).absolutePath,
                        index.toLong(), deviceModel = "test"))
                }
            }
            waitForText("所选两次对比")
        }
    }

    private fun waitForText(text: String): AccessibilityNodeInfo {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val deadline = SystemClock.uptimeMillis() + 15_000
        var window = "none"
        while (SystemClock.uptimeMillis() < deadline) {
            val root = automation.rootInActiveWindow
            window = root?.toString() ?: "none"
            root?.let { findText(it, text) }?.let { return it }
            SystemClock.sleep(100)
        }
        val main = Thread.getAllStackTraces().entries.find { it.key.name == "main" }?.value?.joinToString("\n")
        throw AssertionError("等待界面文字失败：$text；窗口：$window；主线程：\n$main")
    }
    private fun findText(node: AccessibilityNodeInfo, text: String): AccessibilityNodeInfo? {
        if (node.isVisibleToUser && node.text?.toString()?.contains(text) == true) return node
        for (index in 0 until node.childCount) {
            node.getChild(index)?.let { findText(it, text) }?.let { return it }
        }
        return null
    }
    private fun clickText(text: String) {
        var node: AccessibilityNodeInfo? = waitForText(text)
        while (node != null && !node.isClickable) node = node.parent
        check(node?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) { "无法点击：$text" }
    }
}

package com.example.vitiligo.presentation

import android.graphics.Bitmap
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.MainActivity
import com.example.vitiligo.data.repository.clinicReviewBasis
import com.example.vitiligo.data.repository.decodeClinicReviewNote
import com.example.vitiligo.domain.model.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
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

    /** 删除本测试创建的患者及关联数据，避免影响后续用例。 */
    @After fun cleanUp(): Unit = runBlocking {
        app.patientDeletion.delete(patientId)
        photo?.delete()
    }

    /** 创建指定数量的采集记录，覆盖空、单条及多条历史。 */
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
    /** 打开测试患者的历史界面，统一各用例的导航入口。 */
    private fun openHistory() {
        clickText("患者")
        waitForText(patientName)
        clickText(patientName)
        clickText("查看历史与趋势")
        waitForText("历史与趋势")
    }

    /** 验证两条记录可打开历史及对比界面且不崩溃。 */
    @Test fun twoSavedRecordsOpenHistoryAndComparisonWithoutCrashing() {
        seed(2)
        ActivityScenario.launch(MainActivity::class.java).use {
            openHistory()
            waitForText("所选两次对比")
        }
    }

    /** 验证没有历史记录时显示空状态。 */
    @Test fun emptyHistoryShowsEmptyState() {
        seed(0)
        ActivityScenario.launch(MainActivity::class.java).use {
            openHistory()
            waitForText("暂无拍摄记录")
        }
    }

    /** 验证单条历史展示摘要与趋势信息。 */
    @Test fun singleRecordShowsSummaryAndTrend() {
        seed(1)
        ActivityScenario.launch(MainActivity::class.java).use {
            openHistory()
            waitForText("暂无两次记录可比较")
            waitForText("随访变化")
        }
    }

    /** 验证实时清空并重载历史时使用一致快照，避免索引错位。 */
    @Test fun liveHistoryClearAndReloadUsesOneSnapshot() {
        seed(3)
        ActivityScenario.launch(MainActivity::class.java).use {
            openHistory()
            waitForText("所选两次对比")
            runBlocking { app.database.patients().deletePatientCaptures(patientId) }
            waitForText("暂无拍摄记录")
            runBlocking {
                repeat(2) { index ->
                    app.captures.save(CaptureRecord("$lesionId-new-$index", lesionId, requireNotNull(photo).absolutePath,
                        index.toLong(), deviceModel = "test"))
                }
            }
            waitForText("所选两次对比")
        }
    }

    @Test fun savesFirstConclusionAndAuditsDoctorOverrideOfAreaSuggestion() {
        seed(0)
        runBlocking {
            val clinic = app.workspace.clinic
            val earlier = reviewCapture("earlier", 1, 100.0)
            val current = reviewCapture("current", 2, 130.0)
            app.captures.save(earlier)
            app.captures.save(current)

            clinic.submitConclusion(earlier.id, "FIRST_RECORD", "", "", clinicReviewBasis(earlier, listOf(current)))
            assertEquals("FIRST_RECORD", clinic.observeConclusion(earlier.id).first()?.assessment)

            val review = clinicReviewBasis(current, listOf(earlier))
            assertEquals("ENLARGED", review.prefillAssessment)
            val rejected = runCatching { clinic.submitConclusion(current.id, "STABLE", "", "", review) }
            assertTrue(rejected.exceptionOrNull() is IllegalArgumentException)
            assertNull(clinic.observeConclusion(current.id).first())
            assertFalse(clinic.observeAudit().first().any { it.targetId == current.id && it.action == "CONCLUSION_OVERRIDE" })

            clinic.submitConclusion(current.id, "STABLE", "补充说明", "医生复核轮廓", review)
            val conclusion = requireNotNull(clinic.observeConclusion(current.id).first())
            val note = decodeClinicReviewNote(conclusion.note)
            assertEquals("STABLE", conclusion.assessment)
            assertEquals("补充说明", note.note)
            assertEquals("医生复核轮廓", note.discrepancyReason)
            val audit = clinic.observeAudit().first().filter { it.targetId == current.id }
            assertTrue(audit.any { it.action == "CONCLUSION_SUBMITTED" })
            assertTrue(audit.any { it.action == "CONCLUSION_OVERRIDE" })
        }
    }

    private fun reviewCapture(suffix: String, time: Long, areaMm2: Double) = CaptureRecord(
        "$lesionId-$suffix", lesionId, requireNotNull(photo).absolutePath, time,
        calibration = CalibrationInfo(CLINIC_STICKER_ID, 20.0, 2.0, qualityScore = 1.0),
        analysis = AnalysisResult(areaMm2 = areaMm2), deviceModel = "test", source = "CAMERA",
        metadataJson = """{"clinicCaptureKind":"STANDARD"}""",
    )

    /** 等待目标文本出现，超时后报告界面查找失败。 */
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
    /** 递归按文本查找节点，覆盖嵌套的 Compose 语义树。 */
    private fun findText(node: AccessibilityNodeInfo, text: String): AccessibilityNodeInfo? {
        if (node.isVisibleToUser && node.text?.toString()?.contains(text) == true) return node
        for (index in 0 until node.childCount) {
            node.getChild(index)?.let { findText(it, text) }?.let { return it }
        }
        return null
    }
    /** 重试查找可点击文本节点，避免首次布局替换节点导致误点。 */
    private fun clickText(text: String) {
        // Compose 首次布局期间节点可能被替换；只选择可点击的文字，不能把包含“患者”的说明文本当导航。
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val deadline = SystemClock.uptimeMillis() + 15_000
        while (SystemClock.uptimeMillis() < deadline) {
            val root = automation.rootInActiveWindow
            val target = root?.let { clickTarget(it, text, exact = true) }
                ?: root?.let { clickTarget(it, text, exact = false) }
            if(target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return
            SystemClock.sleep(100)
        }
        throw AssertionError("无法点击界面文字：$text")
    }
    /** 递归选择匹配且可点击的节点，支持精确或包含文本匹配。 */
    private fun clickTarget(node: AccessibilityNodeInfo, text: String, exact: Boolean): AccessibilityNodeInfo? {
        val value = node.text?.toString()
        if(node.isVisibleToUser && (if(exact) value == text else value?.contains(text) == true)) {
            var candidate: AccessibilityNodeInfo? = node
            while(candidate != null && !candidate.isClickable) candidate = candidate.parent
            if(candidate?.isEnabled == true) return candidate
        }
        for(index in 0 until node.childCount) {
            node.getChild(index)?.let { clickTarget(it, text, exact) }?.let { return it }
        }
        return null
    }
}

package com.example.vitiligo.presentation

import android.os.Bundle
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.example.vitiligo.MainActivity
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.domain.model.CaptureRecord
import com.example.vitiligo.domain.model.Lesion
import com.example.vitiligo.domain.model.Patient
import com.example.vitiligo.presentation.theme.VitiligoTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.After
import org.junit.Test
import java.util.UUID
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** 验证患者更多菜单的真实编辑写入及病灶预设→自定义→保存全流程。 */
class PatientFlowDeviceTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as VitiligoApplication
    private val id = UUID.randomUUID().toString()
    private val otherId = UUID.randomUUID().toString()
    private val name = "界面测试-${id.take(6)}"
    /** 进入离线工作区并创建独立患者，供真实界面编辑。 */
    private fun seed() = runBlocking { app.auth.continueOffline(); app.patients.save(Patient(id, name, createdAt = 1)) }
    /** 删除测试患者及关联数据，防止设备用例互相污染。 */
    @After fun cleanup() = runBlocking<Unit> {
        app.patientDeletion.delete(id)
        if (app.patients.get(otherId) != null) app.patientDeletion.delete(otherId)
    }

    /** 验证编辑、归档和恢复使用同一份原始病例。 */
    @Test fun compactPatientMenuEditsArchivesAndRestoresTheSameRecord() {
        seed()
        val lesionId = UUID.randomUUID().toString()
        val openedCapture = AtomicReference<String>()
        runBlocking { app.lesions.save(Lesion(lesionId, id, "手背", createdAt = 2)) }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { it.setContent { VitiligoTheme { PatientScreen({}, onQuickCapture = { openedCapture.set(it) }) } } }
            val systemNumber = runBlocking { requireNotNull(app.patients.get(id)).systemNumber }
            waitUntil { text(name) != null && text("系统编号 $systemNumber") != null && text("1 处病灶") != null }
            click { it.contentDescription?.toString() == "$name · 拍摄" }
            waitUntil { openedCapture.get() == lesionId }
            screenshot("qa-patients-compact.png")
            click { it.contentDescription?.toString() == "${name}的更多操作" }
            clickText("编辑患者")
            waitUntil { nodes().count { it.isEditable } == 3 }
            setEditable(0, "$name-已修改")
            setEditable(1, "OPD-7318")
            setEditable(2, "123")
            clickText("保存修改")
            waitUntil { nodes().any { it.text?.contains("电话应为可选+号及7至15位数字") == true } }
            assertEquals(name, runBlocking { app.patients.get(id) }!!.name)
            setEditable(2, "+8613800000000")
            clickText("选择出生年月")
            waitUntil { text("出生年份") != null && nodes().count { it.isEditable } == 1 }
            setEditable(0, "1990")
            clickText("6月")
            waitUntil {
                generateSequence(text("6月")) { it.parent }.any { it.isSelected || (it.isCheckable && it.isChecked) }
            }
            clickText("确定")
            waitUntil { text("1990-06") != null }
            clickText("保存修改")
            waitUntil { text("$name-已修改") != null }
            val record = runBlocking { app.patients.get(id) }!!
            assertEquals("+8613800000000", record.phoneNumber)
            assertEquals("1990-06", record.birthYearMonth)
            assertEquals("OPD-7318", record.hospitalChartNumber)
            assertEquals(1L, record.createdAt)
            waitUntil { text("医院病历号 OPD-7318") != null && text("系统编号 $systemNumber") == null }
            waitUntil { nodes().any { it.text?.contains("电话尾号 0000") == true } }
            assertFalse(nodes().any { it.text?.contains("+8613800000000") == true })
            click { it.contentDescription?.toString() == "$name-已修改的更多操作" }
            clickText("归档患者")
            waitUntil { text("$name-已修改") == null }
            assertNotNull(runBlocking { app.patients.get(id) })
            assertNotNull(runBlocking { app.lesions.get(lesionId) })
            openArchiveMenu()
            clickText("查看已归档患者")
            waitUntil { text("$name-已修改") != null }
            click { it.contentDescription?.toString() == "$name-已修改的更多操作" }
            clickText("恢复患者")
            waitUntil { text("$name-已修改") == null }
            openArchiveMenu()
            clickText("返回患者列表")
            waitUntil { text("$name-已修改") != null }
        }
    }

    @Test fun sameNamePatientsShowSeparateNumbersAndOverdueFirst() {
        seed()
        val zone = ZoneId.of("Asia/Shanghai")
        val today = LocalDate.now(zone)
        val yesterday = today.minusDays(1)
        val scanned = AtomicBoolean(false)
        runBlocking {
            app.patients.save(requireNotNull(app.patients.get(id)).copy(
                hospitalChartNumber = "OPD-OVERDUE", phoneNumber = "+8613800003487", gender = "FEMALE",
                birthYearMonth = "1990-01",
            ))
            app.patients.save(Patient(otherId, name, createdAt = 2, hospitalChartNumber = "OPD-OLDER"))
            val workspace = app.workspace
            workspace.clinic.schedule(id, yesterday.atStartOfDay(zone).toInstant().toEpochMilli())
            listOf(id to today, otherId to today.minusDays(20)).forEach { (patientId, shot) ->
                val lesionId = UUID.randomUUID().toString()
                app.lesions.save(Lesion(lesionId, patientId, "左手背", createdAt = 2))
                app.captures.save(CaptureRecord(UUID.randomUUID().toString(), lesionId,
                    File(workspace.directory, "$lesionId.jpg").path,
                    shot.atStartOfDay(zone).toInstant().toEpochMilli(), deviceModel = "test"))
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent { VitiligoTheme { PatientScreen({}, onScanPatient = { scanned.set(true) }) } }
            }
            waitUntil { text("医院病历号 OPD-OVERDUE") != null && text("医院病历号 OPD-OLDER") != null }
            assertTrue(topOf("医院病历号 OPD-OVERDUE") < topOf("医院病历号 OPD-OLDER"))
            assertNotNull(text("复诊日期 · $yesterday"))
            assertNotNull(text("逾期 1 天"))
            assertNotNull(text("上次拍摄 · 今天"))
            assertNotNull(text("上次拍摄 · ${patientLastShotLabel(today.minusDays(20).atStartOfDay(zone).toInstant().toEpochMilli(), today)}"))
            assertTrue(nodes().any { it.text?.contains("1990年出生") == true && it.text?.contains(" 岁") == true })
            assertFalse(nodes().any { it.text?.contains("出生年份未知") == true })
            assertFalse(nodes().any { it.contentDescription?.toString() == "返回" })
            screenshot("qa-patients-identity-overdue.png")
            clickText("扫码")
            assertTrue(scanned.get())
            setEditable(0, "OPD-OLDER")
            waitUntil { text("医院病历号 OPD-OLDER") != null && text("医院病历号 OPD-OVERDUE") == null }
            val systemNumber = runBlocking { requireNotNull(app.patients.get(id)).systemNumber }
            setEditable(0, systemNumber)
            waitUntil { text("医院病历号 OPD-OVERDUE") != null && text("医院病历号 OPD-OLDER") == null }
        }
    }

    @Test fun offlineCaseCanJoinTodayAndResumeItsOwnDraft() {
        seed()
        val lesionId = UUID.randomUUID().toString()
        val photo = File(app.capturesDirectory, "$lesionId.jpg")
        val zone = ZoneId.of("Asia/Shanghai")
        val tomorrow = LocalDate.now(zone).plusDays(1).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        val draft = runBlocking {
            app.lesions.save(Lesion(lesionId, id, "手背", createdAt = 2))
            app.workspace.clinic.schedule(id, tomorrow)
            photo.parentFile?.mkdirs()
            photo.writeBytes(byteArrayOf(1))
            app.drafts.create(lesionId, photo.path, "设备测试", referenceOnly = true)
        }
        val resumed = AtomicBoolean(false)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity {
                    it.setContent {
                        VitiligoTheme {
                            PatientDetailScreen(id, {}, {}, onResumeDraft = { lesion, capture ->
                                resumed.set(lesion == lesionId && capture == draft.captureId)
                            })
                        }
                    }
                }
                clickText("加入今日随访")
                waitUntil { text("改为今日随访？") != null }
                assertEquals(tomorrow, runBlocking { app.workspace.clinic.observePlans().first().single { it.patientId == id }.dueAt })
                clickText("确认改为今天")
                waitUntil { text("已在今日随访") != null }
                val plan = runBlocking { app.workspace.clinic.observePlans().first().single { it.patientId == id } }
                assertEquals(LocalDate.now(zone), java.time.Instant.ofEpochMilli(plan.dueAt).atZone(zone).toLocalDate())
                assertFalse(nodes().any { it.text?.toString() == "登记签署证据" })
                reveal("未完成拍摄 · 1 份")
                reveal("继续拍摄")
                clickText("继续拍摄")
                assertTrue(resumed.get())
            }
            ActivityScenario.launch(MainActivity::class.java).use {
                clickText("查看草稿")
                waitUntil { text("未完成拍摄") != null && nodes().any { node -> node.text?.contains(name) == true } }
            }
        } finally {
            runBlocking { app.drafts.discard(draft.captureId) }
            photo.delete()
        }
    }

    /** 验证选择部位预设后可细化为自定义文本并持久化。 */
    @Test fun bodySitePresetCanBeRefinedAndStored() {
        seed()
        runBlocking { app.patients.save(requireNotNull(app.patients.get(id)).copy(hospitalChartNumber = "OPD-7318")) }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { it.setContent { VitiligoTheme { PatientDetailScreen(id, {}, {}) } } }
            clickText("添加病灶")
            clickText("大腿")
            waitUntil { nodes().any { it.isEditable && it.text.toString().contains("大腿") } }
            screenshot("qa-body-site-options.png")
            setEditable(0, "左大腿外侧")
            clickText("创建病灶")
            waitUntil { text("左大腿外侧") != null && text("创建病灶") == null }
            waitUntil { text("病灶 1") != null && nodes().any { it.text?.contains("医院病历号 OPD-7318") == true } }
            screenshot("qa-patient-detail-identity.png")
            val lesions = runBlocking { app.lesions.observeForPatient(id).first() }
            assertEquals("左大腿外侧", lesions.single().bodySite)
        }
    }

    /** 验证活动重建后编辑弹窗与未提交姓名仍能恢复。 */
    @Test fun rotatingRealPatientPageRetainsEditDialogAndUnsavedName() {
        seed()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            waitUntil { text("今日暂无计划随访") != null }
            clickText("患者")
            waitUntil { text(name) != null }
            click { it.contentDescription?.toString() == "${name}的更多操作" }
            clickText("编辑患者")
            waitUntil { nodes().count { it.isEditable } >= 3 }
            setEditable(0, "$name-未提交")
            scenario.recreate()
            waitUntil { text("编辑患者档案") != null && nodes().any { it.isEditable && it.text.toString().contains("$name-未提交") } }
            clickText("取消")
            assertEquals(name, runBlocking { app.patients.get(id) }!!.name)
        }
    }

    /** 收集可见无障碍节点，统一患者界面的查找入口。 */
    private fun nodes(): List<AccessibilityNodeInfo> {
        val items = mutableListOf<AccessibilityNodeInfo>()
        /** 递归遍历语义树，跳过不可见节点的收集。 */
        fun visit(node: AccessibilityNodeInfo) { if (node.isVisibleToUser) items += node; repeat(node.childCount) { node.getChild(it)?.let(::visit) } }
        instrumentation.uiAutomation.rootInActiveWindow?.let(::visit)
        return items
    }
    /** 将当前界面截图写入设备缓存，供交互结果复核。 */
    private fun screenshot(name: String) {
        instrumentation.waitForIdleSync()
        SystemClock.sleep(150)
        val bitmap = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
        try { File(instrumentation.targetContext.cacheDir, name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        finally { bitmap.recycle() }
    }
    /** 按完整文本定位可见节点，供状态等待和断言使用。 */
    private fun text(value: String) = nodes().firstOrNull { it.text?.toString() == value }
    /** 按文本复用点击逻辑，操作菜单与对话框按钮。 */
    private fun clickText(value: String) = click { it.text?.toString() == value }
    private fun reveal(value: String) {
        waitUntil {
            if (text(value) != null) true
            else {
                nodes().firstOrNull { node ->
                    node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD }
                }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                false
            }
        }
    }
    private fun openArchiveMenu() = click { it.contentDescription?.toString() == "档案列表更多操作" }
    private fun topOf(value: String): Int = Rect().also { requireNotNull(text(value)).getBoundsInScreen(it) }.top
    /** 等待匹配节点并点击其可点击祖先，适配 Compose 节点结构。 */
    private fun click(predicate: (AccessibilityNodeInfo) -> Boolean) = waitUntil {
        var node = nodes().firstOrNull(predicate)
        while (node != null && !node.isClickable) node = node.parent
        node?.takeIf { it.isEnabled }?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }
    /** 用公开无障碍动作修改指定输入框，等待编辑状态更新。 */
    private fun setEditable(index: Int, value: String) {
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
        assertTrue(nodes().filter { it.isEditable }[index].performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
        SystemClock.sleep(150)
    }
    /** 在超时内等待界面条件，失败时输出可见文本定位问题。 */
    private fun waitUntil(condition: () -> Boolean) {
        val until = SystemClock.uptimeMillis() + 15_000
        while (SystemClock.uptimeMillis() < until) { if (runCatching(condition).getOrDefault(false)) return; SystemClock.sleep(100) }
        error("等待患者界面失败：${nodes().joinToString { it.text?.toString().orEmpty() }}")
    }
}

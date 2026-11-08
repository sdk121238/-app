package com.example.vitiligo.presentation

import android.os.Bundle
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.example.vitiligo.MainActivity
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.domain.model.Patient
import com.example.vitiligo.presentation.theme.VitiligoTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.After
import org.junit.Test
import java.util.UUID
import java.io.File

/** 验证患者更多菜单的真实编辑写入及病灶预设→自定义→保存全流程。 */
class PatientFlowDeviceTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as VitiligoApplication
    private val id = UUID.randomUUID().toString()
    private val name = "界面测试-${id.take(6)}"
    /** 进入离线工作区并创建独立患者，供真实界面编辑。 */
    private fun seed() = runBlocking { app.auth.continueOffline(); app.patients.save(Patient(id, name, createdAt = 1)) }
    /** 删除测试患者及关联数据，防止设备用例互相污染。 */
    @After fun cleanup() = runBlocking { app.patientDeletion.delete(id); Unit }

    /** 验证紧凑菜单编辑原记录，并保留删除确认及取消行为。 */
    @Test fun compactPatientMenuEditsSameRecordAndKeepsDeleteConfirmation() {
        seed()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { it.setContent { VitiligoTheme { PatientScreen({}) } } }
            waitUntil { text(name) != null }
            screenshot("qa-patients-compact.png")
            click { it.contentDescription?.toString() == "${name}的更多操作" }
            clickText("编辑患者")
            waitUntil { nodes().count { it.isEditable } >= 3 }
            setEditable(0, "$name-已修改")
            setEditable(1, "+8613800000000")
            setEditable(2, "1990-06")
            clickText("保存修改")
            waitUntil { text("$name-已修改") != null }
            val record = runBlocking { app.patients.get(id) }!!
            assertEquals("+8613800000000", record.phoneNumber)
            assertEquals("1990-06", record.birthYearMonth)
            assertEquals(1L, record.createdAt)
            click { it.contentDescription?.toString() == "$name-已修改的更多操作" }
            clickText("删除患者")
            waitUntil { text("删除患者 $name-已修改？") != null }
            clickText("取消")
            assertNotNull(runBlocking { app.patients.get(id) })
        }
    }

    /** 验证选择部位预设后可细化为自定义文本并持久化。 */
    @Test fun bodySitePresetCanBeRefinedAndStored() {
        seed()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { it.setContent { VitiligoTheme { PatientDetailScreen(id, {}, {}) } } }
            clickText("添加病灶")
            clickText("大腿")
            waitUntil { nodes().any { it.isEditable && it.text.toString().contains("大腿") } }
            screenshot("qa-body-site-options.png")
            setEditable(0, "左大腿外侧")
            clickText("创建病灶")
            waitUntil { text("左大腿外侧") != null && text("创建病灶") == null }
            val lesions = runBlocking { app.lesions.observeForPatient(id).first() }
            assertEquals("左大腿外侧", lesions.single().bodySite)
        }
    }

    /** 验证活动重建后编辑弹窗与未提交姓名仍能恢复。 */
    @Test fun rotatingRealPatientPageRetainsEditDialogAndUnsavedName() {
        seed()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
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
    /** 等待匹配节点并点击其可点击祖先，适配 Compose 节点结构。 */
    private fun click(predicate: (AccessibilityNodeInfo) -> Boolean) = waitUntil {
        var node = nodes().firstOrNull(predicate)
        while (node != null && !node.isClickable) node = node.parent
        node?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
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

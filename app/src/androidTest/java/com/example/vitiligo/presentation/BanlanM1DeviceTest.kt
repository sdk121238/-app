package com.example.vitiligo.presentation

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.os.Build
import android.os.SystemClock
import android.view.KeyEvent
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.vitiligo.BuildConfig
import com.example.vitiligo.MainActivity
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.data.local.toDomain
import com.example.vitiligo.camera.EditorDraftSnapshot
import com.example.vitiligo.camera.banlanReviewMode
import com.example.vitiligo.domain.model.CaptureRecord
import com.example.vitiligo.domain.model.ImagePoint
import com.example.vitiligo.domain.model.Lesion
import com.example.vitiligo.domain.model.Patient
import com.example.vitiligo.domain.model.SyncStatus
import com.example.vitiligo.presentation.banlan.BANLAN_REMINDER_CHANNEL
import com.example.vitiligo.presentation.banlan.BanlanReminderReceiver
import com.example.vitiligo.presentation.banlan.BanlanReminderStore
import com.example.vitiligo.presentation.banlan.banlanDate
import com.example.vitiligo.presentation.banlan.BanlanSpotNotes
import com.example.vitiligo.presentation.banlan.exportBanlanArchive
import java.io.File
import java.util.UUID
import kotlin.random.Random
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.objdetect.Objdetect

/** 用真实入口验证相机外观记录和合成标准照片都能完成本机归档。 */
@RunWith(AndroidJUnit4::class)
class BanlanM1DeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as VitiligoApplication

    /** 导出内容可独立读取，删除先确认再连同原图清除。 */
    @Test fun privacyExportsOriginalsAndRequiresDeleteConfirmation() = runBlocking {
        assumeTrue(BuildConfig.BANLAN)
        val workspace = app.banlanWorkspace
        val owner = "banlan-local-owner"
        val now = System.currentTimeMillis()
        val id = java.util.UUID.randomUUID().toString()
        if (workspace.patients.get(owner) == null) workspace.patients.save(Patient(owner, "斑斓", createdAt = now))
        workspace.lesions.save(Lesion(id, owner, "手背", "导出测试", now))
        check(workspace.directory.isDirectory || workspace.directory.mkdirs())
        val photo = writeStickerPhoto(workspace.directory, "$id.png")
        workspace.captures.save(CaptureRecord(id, id, photo.path, now, deviceModel = "设备测试", referenceOnly = true))
        val faceId = "$id-face"
        workspace.lesions.save(Lesion(faceId, owner, "面部", "面部导出保护", now))
        val facePhoto = writeStickerPhoto(workspace.directory, "$faceId.png")
        workspace.captures.save(CaptureRecord(faceId, faceId, facePhoto.path, now, deviceModel = "设备测试", referenceOnly = true))
        val notes = BanlanSpotNotes(app)
        notes.save(id, "需要保留的备注")
        val output = java.io.ByteArrayOutputStream()
        exportBanlanArchive(app, notes, BanlanReminderStore(app), output)
        val entries = linkedMapOf<String, ByteArray>()
        java.util.zip.ZipInputStream(output.toByteArray().inputStream()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) { entries[entry.name] = zip.readBytes(); entry = zip.nextEntry }
        }
        val json = requireNotNull(entries["records.json"]).toString(Charsets.UTF_8)
        assertTrue(json.contains("需要保留的备注"))
        assertFalse(json.contains(workspace.directory.path))
        assertTrue(entries.any { (name, bytes) ->
            name == "photos/capture-$id.png" && android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                ?.let { it.recycle(); true } == true
        })
        assertFalse(json.contains("设备测试"))
        assertTrue(json.contains("面部导出保护"))
        assertFalse(entries.containsKey("photos/capture-$faceId.png"))
        app.getSharedPreferences("banlan_onboarding", Context.MODE_PRIVATE).edit()
            .putBoolean("boundaries_v1_accepted", true).putBoolean("onboarding_finished", true).commit()
        ActivityScenario.launch(MainActivity::class.java).use {
            reveal("放上小贴再拍一次，就能记录大小")
            screenshot("banlan-home-contrast.png")
            click("查看足迹 ›")
            reveal("导出测试")
            back()
            click("我的")
            reveal("记录只保存在这台手机上")
            screenshot("banlan-me-preview.png")
            click("查看隐私详情", scroll = true)
            click("数据用途授权开关")
            click("记录授权选择")
            reveal("现在：开启")
            assertTrue(app.getSharedPreferences("banlan_consents", Context.MODE_PRIVATE).getBoolean("algorithm_improvement", false))
            click("数据用途授权开关")
            reveal("现在：关闭")
            assertFalse(app.getSharedPreferences("banlan_consents", Context.MODE_PRIVATE).getBoolean("algorithm_improvement", true))
            click("删除全部本机记录", scroll = true)
            click("取消")
            assertNotNull(workspace.captures.get(id))
            click("删除全部本机记录", scroll = true)
            click("确认删除")
            reveal("本机记录与照片已删除")
        }
        assertNull(workspace.captures.get(id))
        assertFalse(photo.exists())
        assertTrue(BanlanSpotNotes(app).values.value.isEmpty())
    }

    /** 模拟一周内的三次外观记录，校验入口、备注恢复以及照片比较。 */
    @Test fun reopensAWeekOfRecordsAndPersistsTheNote() = runBlocking {
        assumeTrue(BuildConfig.BANLAN)
        val workspace = app.banlanWorkspace
        val owner = "banlan-local-owner"
        val now = System.currentTimeMillis()
        val spotId = UUID.randomUUID().toString()
        val name = "小星星${spotId.take(4)}"
        val otherId = java.util.UUID.randomUUID().toString()
        val day = 86_400_000L
        if (workspace.patients.get(owner) == null) workspace.patients.save(Patient(owner, "斑斓", createdAt = now))
        workspace.lesions.save(Lesion(spotId, owner, "手臂", name, now - 6 * day))
        workspace.lesions.save(Lesion(otherId, owner, "其他 · 名额", "另一个小斑点", now - 5 * day))
        BanlanSpotNotes(app).save(otherId, "个人备注\n部位补充：名额")
        check(workspace.directory.isDirectory || workspace.directory.mkdirs())
        for (index in 0..2) {
            val photo = writeStickerPhoto(workspace.directory, "$spotId-$index.png", lightOffset = index * 12)
            workspace.captures.save(CaptureRecord(
                id = "$spotId-$index", lesionId = spotId, imagePath = photo.path, capturedAt = now - (2L - index) * 3 * day,
                deviceModel = "测试相机", syncStatus = SyncStatus.LOCAL_ONLY, source = "CAMERA", referenceOnly = true,
                metadataJson = """{"banlanCaptureType":"APPEARANCE_ONLY","banlanTag":"第${index + 1}张"}""",
            ))
        }
        val prefs = app.getSharedPreferences("banlan_onboarding", Context.MODE_PRIVATE)
        assertTrue(prefs.edit().putBoolean("boundaries_v1_accepted", true).putBoolean("onboarding_finished", true).commit())
        if (Build.VERSION.SDK_INT >= 33) {
            instrumentation.uiAutomation.grantRuntimePermission(app.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }

        ActivityScenario.launch(MainActivity::class.java).use {
            reveal("拍拍")
            assertFalse(nodes().any { it.text?.toString() == "小斑点" })
            click("全部 ›", scroll = true)
            reveal("新建小斑点")
            click("返回")
            reveal("全部 ›")
            click("全部 ›", scroll = true)
            screenshot("banlan-grid-preview.png")
            click(name, scroll = true)
            click("备注", scroll = true)
            fill(0, "本周在同一光线下记录")
            click("保存备注")
            reveal("本周在同一光线下记录")
        }
        assertEquals("其他", workspace.lesions.get(spotId)?.bodySite)
        assertEquals("其他", workspace.lesions.get(otherId)?.bodySite)
        assertEquals("名额", BanlanSpotNotes(app).bodySites.value[otherId])
        assertEquals("个人备注", BanlanSpotNotes(app).values.value[otherId])
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            repeat(3) {
                scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
                scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
            }
            click("全部 ›", scroll = true)
            click(name, scroll = true)
            reveal("最近一次拍摄的照片")
            click("足迹", scroll = true)
            click("已测量")
            reveal("这里还没有已测量的照片")
            click("全部")
            reveal("第3张")
            screenshot("banlan-footprints-preview.png")
            back()
            click("对一对", scroll = true)
            reveal("收下两张已测量照片后，就可以对一对")
            assertFalse(nodes().any { it.text?.contains("cm²") == true })
            back()
            click("变化曲线", scroll = true)
            reveal("这个时间段还没有可测量的记录")
            back()
            reveal("本周在同一光线下记录")
            click("提醒", scroll = true)
            click("单独设置")
            click("每两周", scroll = true)
            click("保存提醒", scroll = true)
            reveal("提醒已保存")
        }

        val reminders = BanlanReminderStore(app)
        assertTrue(reminders.settings.value.summary(spotId)?.contains("每两周") == true)
        val alarm = Intent(app, BanlanReminderReceiver::class.java).setAction("com.example.vitiligo.banlan.REMINDER_ALARM")
        val operation = requireNotNull(PendingIntent.getBroadcast(app, 0, alarm, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE))
        // Move just the reminder's anchor back in time, then deliver the real explicit alarm Intent.
        reminders.updateLastCapture(spotId, now - 16 * day)
        val manager = app.getSystemService(NotificationManager::class.java)
        operation.send()
        await("本机提醒通知") { manager.activeNotifications.any { it.notification.channelId == BANLAN_REMINDER_CHANNEL } }
        reminders.pause(spotId)
        assertFalse(spotId in reminders.settings.value.activeIds())
        manager.cancelAll()
    }

    @Test fun retakesAnAppearancePhotoWithoutAddingAnotherRecord() = runBlocking {
        assumeTrue(BuildConfig.BANLAN)
        val workspace = app.banlanWorkspace
        val db = workspace.database
        val spotName = "测试${UUID.randomUUID().toString().take(6)}"
        val preferences = app.getSharedPreferences("banlan_onboarding", Context.MODE_PRIVATE)
        assertTrue(preferences.edit().clear().commit())
        instrumentation.uiAutomation.grantRuntimePermission(app.packageName, Manifest.permission.CAMERA)

        ActivityScenario.launch(MainActivity::class.java).use {
            click("开始使用")
            reveal("急性或拿不准的情况，先问医生")
            click("我已了解，继续")
            click("跳过")
            click("拍一拍")
            click("关闭拍照提示")
            click("新建小斑点")
            fill(0, spotName)
            click("身体图选部位", scroll = true)
            click("背面")
            click("在身体图选择后背")
            screenshot("banlan-body-map-preview.png")
            click("完成部位选择", scroll = true)
            reveal("已选部位：后背")
            click("保存并拍一拍", scroll = true)
            await("六项拍照状态") {
                listOf("小贴", "距离", "角度", "光线", "稳定", "对齐").all { label ->
                    nodes().any { it.text?.toString()?.endsWith(" $label") == true }
                }
            }
            screenshot("banlan-camera-preview.png")
            click("只记录外观")
            click("拍下来")
            click("日晒")
            click("疼痛")
            click("了解怎么去看")
            reveal("预约皮肤科")
            click("知道了")
            click("完成")
            reveal("只记下样子")
            reveal("$spotName · 后背")
            reveal("生成给医生看的手账")
            val firstSpot = db.lesions().all().single { it.note == spotName }
            val first = db.captures().all().single { it.lesionId == firstSpot.id }
            click("重拍这张")
            reveal("只记录外观")
            back()
            reveal("重拍这张")
            assertEquals(first, db.captures().get(first.id))
            click("重拍这张")
            click("只记录外观")
            click("拍下来")
            reveal("这些感受值得找医生看看")
            val draft = requireNotNull(db.drafts().getReplacement(first.id))
            click("重拍")
            reveal("只记录外观")
            back()
            reveal("重拍这张")
            assertEquals(draft.imagePath, db.drafts().getReplacement(first.id)?.imagePath)
            assertEquals(first, db.captures().get(first.id))
            click("重拍这张")
            reveal("这些感受值得找医生看看")
            click("完成")
            reveal("重拍这张")
            val replacement = db.captures().all().single { it.lesionId == firstSpot.id }
            assertEquals(first.id, replacement.id)
            assertNotEquals(first.imagePath, replacement.imagePath)
            assertFalse(File(first.imagePath).exists())
        }

        val spot = db.lesions().all().single { it.note == spotName }
        val appearance = db.captures().all().single { it.lesionId == spot.id }
        assertEquals("后背", spot.bodySite)
        assertEquals(true, appearance.referenceOnly)
        assertNull(appearance.areaMm2)
        assertNull(appearance.colorDifference)
        assertEquals("LOCAL_ONLY", appearance.syncStatus)
        assertTrue(appearance.metadataJson.contains("日晒"))
        assertTrue(appearance.metadataJson.contains("疼痛"))
        assertTrue(appearance.metadataJson.contains("banlanAppearanceReason"))
        assertTrue(File(appearance.imagePath).length() > 0)

        val alternateName = "备用${spotName}"
        workspace.lesions.save(Lesion(UUID.randomUUID().toString(), spot.patientId, "前臂", alternateName, System.currentTimeMillis()))
        ActivityScenario.launch(MainActivity::class.java).use {
            click("拍拍")
            reveal("选择与草稿")
            reveal(spotName)
            reveal("后背")
            assertFalse(nodes().any { it.text?.toString() == "选择小斑点" })
            click(alternateName)
            reveal("前臂")
        }

        assertTrue(db.uploads().observePending().first().isEmpty())
        val report = File(app.cacheDir, "banlan-integrated-report.pdf")
        com.example.vitiligo.presentation.writeDoctorCasePdf(app.contentResolver, android.net.Uri.fromFile(report),
            spotName, spot.bodySite, listOf(appearance.toDomain()), true)
        android.os.ParcelFileDescriptor.open(report, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            android.graphics.pdf.PdfRenderer(descriptor).use { renderer -> assertEquals(2, renderer.pageCount) }
        }
        assertTrue(report.delete())
    }

    @Test fun syntheticGeometryMatchesGroundTruthAndRejectsClippedTargets() = runBlocking {
        assumeTrue(BuildConfig.BANLAN)
        val workspace = app.banlanWorkspace
        check(workspace.directory.isDirectory || workspace.directory.mkdirs())
        // 合成图只在内存中调用实际标记检测和分割，不伪造相机质检或写入用户图库。
        assertTrue(app.openCvReady)
        val reportLines = mutableListOf("shape,expected_mm2,box_a_mm2,box_b_mm2,auto_box_mm2,repeat_range_mm2,clipped")
        for (irregular in listOf(false, true)) {
            val fixture = writeStickerPhoto(workspace.directory, "validation-$irregular.png", irregular = irregular)
            val image = requireNotNull(android.graphics.BitmapFactory.decodeFile(fixture.path))
            try {
                val verified = com.example.vitiligo.camera.inspectBanlanPhoto(image, app.algorithms) as
                    com.example.vitiligo.camera.BanlanInspection.Verified
                val fullA = com.example.vitiligo.camera.BanlanRoi(140f, 117f, 373f, 296f)
                val fullB = com.example.vitiligo.camera.BanlanRoi(112f, 103f, 388f, 317f)
                val partial = com.example.vitiligo.camera.BanlanRoi(220f, 143f, 333f, 258f)
                suspend fun measured(roi: com.example.vitiligo.camera.BanlanRoi): Double {
                    val outcome = com.example.vitiligo.camera.measureBanlanRoi(image, roi, null, verified, app.algorithms)
                    val result = checkNotNull(outcome as? com.example.vitiligo.camera.BanlanMeasurement.Valid) {
                        "shape=$irregular box=$roi outcome=$outcome"
                    }
                    assertNull(result.analysis.colorDifference)
                    return requireNotNull(result.analysis.areaMm2)
                }
                val repeated = List(3) { measured(fullA) }
                val alternate = measured(fullB)
                val automatic = measured(checkNotNull(com.example.vitiligo.camera.suggestBanlanRoi(image, verified, app.algorithms)))
                val expected = if (irregular) 17293.5 / 16 else kotlin.math.PI * 96.5 * 73.5 / 16.0
                val range = repeated.max() - repeated.min()
                assertTrue(kotlin.math.abs(repeated.first() - expected) / expected < 0.10)
                assertTrue(kotlin.math.abs(alternate - expected) / expected < 0.10)
                assertTrue("auto=$automatic expected=$expected", kotlin.math.abs(automatic - expected) / expected < 0.10)
                assertTrue(kotlin.math.abs(alternate - repeated.first()) / expected < 0.05)
                assertTrue(range / repeated.average() < 0.02)
                assertFalse(com.example.vitiligo.camera.measureBanlanRoi(image, partial, null, verified, app.algorithms)
                    is com.example.vitiligo.camera.BanlanMeasurement.Valid)
                val row = "${if (irregular) "polygon" else "ellipse"},$expected,${repeated.first()},$alternate,$automatic,$range,rejected"
                reportLines.add(row)
                android.util.Log.i("BanlanValidation", row)
            } finally {
                image.recycle()
                fixture.delete()
            }
        }
        File(app.cacheDir, "banlan-synthetic-area.csv").writeText(reportLines.joinToString("\n") + "\n")
    }

    /** 用 4 px/mm 绘制小贴，片内灰阶和背景纹理可重复。 */
    private fun writeStickerPhoto(directory: File, name: String, lightOffset: Int = 0, irregular: Boolean = false): File {
        val bitmap = Bitmap.createBitmap(640, 384, Bitmap.Config.ARGB_8888)
        val tile = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888)
        val marker = Mat()
        try {
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            canvas.drawColor(Color.rgb(188 + lightOffset, 130 + lightOffset, 103 + lightOffset))
            paint.color = Color.rgb(234, 198, 166)
            if (irregular) {
                val polygon = android.graphics.Path().apply {
                    moveTo(157f, 172f); lineTo(224f, 134f); lineTo(347f, 164f)
                    lineTo(323f, 235f); lineTo(276f, 223f); lineTo(241f, 281f); lineTo(164f, 240f)
                    close()
                }
                canvas.drawPath(polygon, paint)
            } else canvas.drawOval(157f, 134f, 350f, 281f, paint)
            val random = Random(417)
            paint.color = 0x52744931
            repeat(16_000) { canvas.drawCircle(random.nextFloat() * 640, random.nextFloat() * 384, 1.2f, paint) }
            paint.color = Color.WHITE
            canvas.drawRect(400f, 40f, 616f, 152f, paint)
            Objdetect.generateImageMarker(Objdetect.getPredefinedDictionary(Objdetect.DICT_4X4_50), 0, 80, marker, 1)
            Utils.matToBitmap(marker, tile)
            canvas.drawBitmap(tile, null, RectF(408f, 56f, 488f, 136f), null)
            listOf(16, 128, 240).forEachIndexed { index, gray ->
                paint.color = Color.rgb(gray, gray, gray)
                val left = 496f + index * 40f
                canvas.drawRect(left, 56f, left + 32f, 136f, paint)
            }
            return File(directory, name).absoluteFile.also { file ->
                file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            }
        } finally {
            marker.release()
            tile.recycle()
            bitmap.recycle()
        }
    }

    private fun nodes(): List<AccessibilityNodeInfo> = buildList {
        // 滚动或导航后刷新系统缓存，避免用旧节点坐标点击到其他控件。
        if (Build.VERSION.SDK_INT >= 33) instrumentation.uiAutomation.clearCache()
        fun visit(node: AccessibilityNodeInfo) {
            if (node.isVisibleToUser) add(node)
            repeat(node.childCount) { node.getChild(it)?.let(::visit) }
        }
        instrumentation.uiAutomation.rootInActiveWindow?.let(::visit)
    }

    private fun back() {
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        instrumentation.waitForIdleSync()
        SystemClock.sleep(850)
    }

    private fun screenshot(name: String) {
        instrumentation.waitForIdleSync()
        val bitmap = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
        try {
            File(app.cacheDir, name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally { bitmap.recycle() }
    }

    private fun clickCompareCandidate(captureId: String, fallback: String) {
        val candidate = nodes().firstOrNull { it.viewIdResourceName?.endsWith(captureId) == true && it.isEnabled && it.isClickable }
        if (candidate != null) {
            assertTrue(candidate.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            instrumentation.waitForIdleSync()
            SystemClock.sleep(850)
        } else click(fallback)
    }

    private fun click(label: String, prefix: Boolean = false, scroll: Boolean = false) = await(label) {
        val node = nodes().firstOrNull {
            val text = it.text?.toString()
            if (prefix) text?.startsWith("$label ·") == true else text == label || it.contentDescription?.toString() == label
        }
        if (node == null && scroll) scrollForward()
        if (node == null || !node.isEnabled) return@await false
        var parent = node.parent
        while (parent != null) {
            if (!parent.isEnabled) return@await false
            parent = parent.parent
        }
        val bounds = Rect().also(node::getBoundsInScreen)
        if (bounds.isEmpty) return@await false
        val window = Rect().also { instrumentation.uiAutomation.rootInActiveWindow?.getBoundsInScreen(it) }
        if (!window.contains(bounds)) {
            if (scroll) scrollForward()
            return@await false
        }
        val command = "input touchscreen tap ${bounds.centerX()} ${bounds.centerY()}"
        android.os.ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .use { it.readBytes() }
        instrumentation.waitForIdleSync()
        SystemClock.sleep(850)
        true
    }

    private fun reveal(label: String) = await(label) {
        val found = nodes().any { it.text?.contains(label) == true || it.contentDescription?.contains(label) == true }
        if (!found) scrollForward()
        found
    }

    /** 真实双击图像，确认缩放与复位会改变可见百分比。 */
    private fun doubleTap(description: String) {
        val node = nodes().first { it.contentDescription?.toString() == description }
        val bounds = Rect().also(node::getBoundsInScreen)
        repeat(2) {
            val now = SystemClock.uptimeMillis()
            listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP).forEach { action ->
                val event = android.view.MotionEvent.obtain(now, SystemClock.uptimeMillis(), action, bounds.centerX().toFloat(), bounds.centerY().toFloat(), 0)
                event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                instrumentation.uiAutomation.injectInputEvent(event, true)
                event.recycle()
            }
            SystemClock.sleep(60)
        }
        instrumentation.waitForIdleSync()
        SystemClock.sleep(850)
    }

    private fun scrollForward() {
        nodes().firstOrNull { node -> node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD } }
            ?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
        instrumentation.waitForIdleSync()
        SystemClock.sleep(850)
    }

    private fun fill(index: Int, value: String) = await("输入 $value") {
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
        nodes().filter { it.isEditable }.getOrNull(index)?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) == true
    }

    private fun await(label: String, condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 25_000
        while (SystemClock.uptimeMillis() < end) {
            if (condition()) return
            SystemClock.sleep(120)
        }
        error("等待 $label 超时，当前界面：${nodes().mapNotNull { it.text }.joinToString()}")
    }
}

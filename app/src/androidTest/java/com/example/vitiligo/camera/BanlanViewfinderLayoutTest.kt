package com.example.vitiligo.camera

import androidx.activity.compose.setContent
import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.vitiligo.MainActivity
import com.example.vitiligo.presentation.banlan.BanlanTheme
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BanlanViewfinderLayoutTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun theViewfinderKeepsItsBoundsWhenTheChecksChange() {
        val ready = mutableStateOf(false)
        lateinit var viewfinder: View
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    BanlanTheme {
                        Column(Modifier.fillMaxSize()) {
                            LiveCaptureStatusRow(
                                decision = status(ready.value), enabled = true, onDetails = {},
                                banlanMode = true, showStickerLegend = ready.value,
                            )
                            AndroidView({ View(it).also { viewfinder = it } }, Modifier.weight(1f).fillMaxWidth())
                        }
                    }
                }
            }
            awaitText("× 小贴")
            val initial = bounds(viewfinder)
            instrumentation.runOnMainSync { ready.value = true }
            awaitText("✓ 小贴")
            assertEquals(initial, bounds(viewfinder))
        }
    }

    @Test fun shutterFeedbackStaysVisibleWithoutResizingTheViewfinder() {
        val decision = mutableStateOf(status(ready = true))
        val feedback = mutableStateOf<String?>(null)
        lateinit var viewfinder: View
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    BanlanTheme {
                        Column(Modifier.fillMaxSize()) {
                            AndroidView({ View(it).also { viewfinder = it } }, Modifier.weight(1f).fillMaxWidth())
                            BanlanShutterHint(decision.value, feedback.value)
                        }
                    }
                }
            }
            awaitText("对准啦，可以拍下来")
            val initial = bounds(viewfinder)
            instrumentation.runOnMainSync {
                decision.value = status(ready = true).copy(stage = LiveCaptureStage.Busy, guidance = "稳住手机，正在拍照…")
            }
            awaitText("稳住手机，正在拍照…")
            assertEquals(initial, bounds(viewfinder))
            instrumentation.runOnMainSync {
                decision.value = status(ready = false)
                feedback.value = BANLAN_FRAMING_RETRY
            }
            awaitText(BANLAN_FRAMING_RETRY)
            assertEquals(initial, bounds(viewfinder))
        }
    }

    private fun bounds(view: View): Rect {
        val result = Rect()
        instrumentation.runOnMainSync { check(view.getGlobalVisibleRect(result)) }
        return result
    }

    private fun awaitText(text: String) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline) {
            if (instrumentation.uiAutomation.rootInActiveWindow?.hasText(text) == true) return
            SystemClock.sleep(100)
        }
        error("等待界面文字超时：$text")
    }

    private fun AccessibilityNodeInfo.hasText(expected: String): Boolean =
        text?.toString() == expected || (0 until childCount).any { getChild(it)?.hasText(expected) == true }

    private fun status(ready: Boolean): LiveCaptureQuality = LiveCaptureQuality(
        stage = if (ready) LiveCaptureStage.ManualReady else LiveCaptureStage.Recognition,
        guidance = if (ready) "对准啦，可以拍下来" else "等待识别小贴",
        tone = if (ready) LiveStatusTone.Good else LiveStatusTone.Adjust,
        checks = listOf("小贴", "距离", "角度", "光线", "稳定", "对齐").map { name ->
            LiveQualityCheck(name, if (ready) LiveStatus("已通过", LiveStatusTone.Good)
            else LiveStatus("小贴没有完整进入画面", LiveStatusTone.Fail))
        },
    )
}

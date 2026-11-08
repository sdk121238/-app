package com.example.vitiligo.presentation

import com.example.vitiligo.data.remote.ApiExecutor
import com.example.vitiligo.data.remote.ApiResponse
import com.example.vitiligo.data.remote.BackendException
import com.example.vitiligo.data.sync.P0Service
import com.google.gson.JsonElement
import com.google.gson.JsonParser
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

/** 检查实际发出的筛选、游标与旧响应隔离；不访问 Room 或真实服务器。 */
@OptIn(ExperimentalCoroutinesApi::class)
class DoctorPatientBrowserStateTest {
    private class Api : ApiExecutor {
        val paths = mutableListOf<String>()
        var reply: suspend (String) -> String = { """{"items":[],"nextPageToken":null}""" }
        /** 记录列表请求并返回预设响应，控制分页与竞态场景。 */
        override suspend fun request(method: String, path: String, body: JsonElement?,
            idempotencyKey: String?, etag: String?, authorized: Boolean): ApiResponse {
            assertEquals("GET", method)
            assertTrue(authorized)
            paths += path
            return ApiResponse(JsonParser.parseString(reply(path)))
        }
        /** 拒绝列表测试中的意外上传，及时暴露调用越界。 */
        override suspend fun putSigned(url: String, headers: Map<String, String>, file: File) = error("禁止上传")
        /** 拒绝列表测试中的意外图片下载，隔离目录分页逻辑。 */
        override suspend fun downloadSigned(url: String, destination: File) = error("列表不下载图片")
    }

    /** 验证翻页保留搜索与范围，切换筛选后不沿用旧游标。 */
    @Test fun paginationKeepsSearchAndScopeAndSwitchStartsWithoutCursor() = runTest {
        val api = Api().apply { reply = { """{"items":[{"id":"p","name":"张三"}],"nextPageToken":"a+b/="}""" } }
        val browser = DoctorBrowserController(P0Service(api), backgroundScope, StandardTestDispatcher(testScheduler)) { true }
        browser.search("张 三", "mine"); runCurrent()
        browser.more(); runCurrent()
        assertEquals("/patients?q=%E5%BC%A0%20%E4%B8%89&limit=30&scope=mine", api.paths[0])
        assertEquals("/patients?q=%E5%BC%A0%20%E4%B8%89&limit=30&pageToken=a%2Bb%2F%3D&scope=mine", api.paths[1])
        assertEquals(1, browser.state.value.rows.size)
        browser.search("张 三", "all")
        assertTrue(browser.state.value.rows.isEmpty())
        runCurrent()
        assertEquals("/patients?q=%E5%BC%A0%20%E4%B8%89&limit=30&scope=all", api.paths.last())
        browser.close()
    }

    /** 验证被取消的旧请求响应不能覆盖新筛选结果。 */
    @Test fun cancelledOldResponseCannotReplaceNewFilter() = runTest {
        val old = CompletableDeferred<String>()
        val api = Api().apply { reply = { path ->
            if (path.contains("q=old")) withContext(NonCancellable) { old.await() }
            else """{"items":[{"id":"new","name":"新患者"}],"nextPageToken":null}"""
        } }
        val browser = DoctorBrowserController(P0Service(api), backgroundScope, StandardTestDispatcher(testScheduler)) { true }
        browser.search("old", "all"); runCurrent()
        browser.search("new", "mine"); runCurrent()
        old.complete("""{"items":[{"id":"old","name":"旧患者"}],"nextPageToken":null}""")
        runCurrent()
        assertEquals(listOf("new"), browser.state.value.rows.map { it.id })
        browser.close()
    }

    /** 验证层级导航清空旧行，返回时保留患者筛选条件。 */
    @Test fun navigationClearsRowsAndBackPreservesPatientFilters() = runTest {
        val api = Api().apply { reply = { """{"items":[{"id":"p","name":"患者"}],"nextPageToken":null}""" } }
        val browser = DoctorBrowserController(P0Service(api), backgroundScope, StandardTestDispatcher(testScheduler)) { true }
        browser.search("王", "mine"); runCurrent()
        browser.open(browser.state.value.rows.single())
        assertTrue(browser.state.value.rows.isEmpty()); runCurrent()
        assertEquals("/patients/p/lesions?limit=30", api.paths.last())
        browser.back(); runCurrent()
        assertEquals("/patients?q=%E7%8E%8B&limit=30&scope=mine", api.paths.last())
        browser.close()
    }

    /** 验证失败重试沿用原游标，会话切换后丢弃旧结果。 */
    @Test fun failureRetriesSameCursorAndSessionChangeDiscardsResult() = runTest {
        var allowed = true
        var fail = false
        val api = Api().apply { reply = {
            if (fail) throw BackendException(503, "SERVER_ERROR")
            """{"items":[{"id":"p","name":"患者"}],"nextPageToken":"next"}"""
        } }
        val browser = DoctorBrowserController(P0Service(api), backgroundScope, StandardTestDispatcher(testScheduler)) { allowed }
        browser.search("", "mine"); runCurrent()
        fail = true; browser.more(); runCurrent()
        assertNotNull(browser.state.value.error)
        fail = false; browser.retry(); runCurrent()
        assertEquals("/patients?limit=30&pageToken=next&scope=mine", api.paths.last())
        assertNull(browser.state.value.error)
        assertFalse(browser.state.value.loading)
        allowed = false; browser.search("", "all"); runCurrent()
        assertTrue(browser.state.value.rows.isEmpty())
        assertNotNull(browser.state.value.error)
        browser.close()
    }

    /** 验证空页结束加载，且不会继续发起多余请求。 */
    @Test fun emptyPageFinishesLoadingAndDoesNotRequestMore() = runTest {
        val api = Api()
        val browser = DoctorBrowserController(P0Service(api), backgroundScope, StandardTestDispatcher(testScheduler)) { true }
        browser.search("无结果", "all"); runCurrent()
        assertTrue(browser.state.value.rows.isEmpty())
        assertFalse(browser.state.value.loading)
        assertNull(browser.state.value.error)
        assertNull(browser.state.value.next)
        browser.more(); runCurrent()
        assertEquals(1, api.paths.size)
        browser.close()
    }

    /** 验证首次加载失败可重试，游标过期后可重新开始。 */
    @Test fun initialFailureCanRetryAndExpiredCursorCanRestart() = runTest {
        val api = Api().apply { reply = { throw BackendException(503, "SERVER_ERROR") } }
        val browser = DoctorBrowserController(P0Service(api), backgroundScope, StandardTestDispatcher(testScheduler)) { true }
        browser.search("李", "mine"); runCurrent()
        assertFalse(browser.state.value.loading)
        assertNotNull(browser.state.value.error)
        assertTrue(browser.state.value.rows.isEmpty())
        api.reply = { """{"items":[{"id":"p","name":"患者"}],"nextPageToken":"expired"}""" }
        browser.retry(); runCurrent()
        assertNull(browser.state.value.error)
        assertEquals("/patients?q=%E6%9D%8E&limit=30&scope=mine", api.paths.last())
        api.reply = { throw BackendException(410, "PAGE_TOKEN_EXPIRED") }
        browser.more(); runCurrent()
        assertTrue(browser.state.value.cursorExpired)
        assertEquals(1, browser.state.value.rows.size)
        api.reply = { """{"items":[],"nextPageToken":null}""" }
        browser.refresh(); runCurrent()
        assertEquals("/patients?q=%E6%9D%8E&limit=30&scope=mine", api.paths.last())
        assertTrue(browser.state.value.rows.isEmpty())
        assertNull(browser.state.value.error)
        assertFalse(browser.state.value.cursorExpired)
        browser.close()
    }

    /** 验证采集分页始终属于选中病灶，返回上级后清空采集行。 */
    @Test fun capturePaginationStaysUnderSelectedLesionAndBackClearsIt() = runTest {
        val api = Api().apply { reply = { path -> when {
            path.startsWith("/patients?") -> """{"items":[{"id":"p","name":"患者"}],"nextPageToken":null}"""
            path.startsWith("/patients/p/lesions") -> """{"items":[{"id":"l","patientId":"p","bodySite":"手臂","note":""}],"nextPageToken":null}"""
            else -> """{"items":[{"id":"c","lesionId":"l","imageFileId":"f","capturedAt":1700000000000,"deviceModel":"test","source":"CAMERA","referenceOnly":null}],"nextPageToken":"c+="}"""
        } } }
        val browser = DoctorBrowserController(P0Service(api), backgroundScope, StandardTestDispatcher(testScheduler)) { true }
        browser.search("", "all"); runCurrent()
        browser.open(browser.state.value.rows.single()); runCurrent()
        browser.open(browser.state.value.rows.single())
        assertTrue(browser.state.value.rows.isEmpty()); runCurrent()
        assertEquals("f", browser.state.value.rows.single().fileId)
        browser.more(); runCurrent()
        assertEquals("/lesions/l/captures?limit=30&pageToken=c%2B%3D", api.paths.last())
        browser.back()
        assertTrue(browser.state.value.rows.isEmpty()); runCurrent()
        assertNull(browser.state.value.lesion)
        assertEquals("/patients/p/lesions?limit=30", api.paths.last())
        browser.close()
    }

    /** 验证图片采样同时约束宽高，避免单边超限。 */
    @Test fun imageSamplingBoundsBothEdges() {
        assertEquals(1, doctorPreviewSample(1024, 768))
        assertEquals(8, doctorPreviewSample(12000, 8000))
        assertEquals(16, doctorPreviewSample(1, 20000))
    }
}

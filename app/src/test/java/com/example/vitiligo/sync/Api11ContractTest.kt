package com.example.vitiligo.sync

import com.example.vitiligo.data.remote.*
import com.example.vitiligo.data.sync.P0Service
import com.google.gson.JsonElement
import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class Api11ContractTest {
    private class RecordingApi : ApiExecutor {
        val paths = mutableListOf<String>()
        var response = ApiResponse(JsonParser.parseString("""{"items":[{"id":"doctor-1","displayName":"医生"}],"nextPageToken":"a+b/= &中?%"}"""))
        var failure: BackendException? = null
        /** 记录请求参数并返回预设页，检查 API 分页契约。 */
        override suspend fun request(method: String, path: String, body: JsonElement?, idempotencyKey: String?, etag: String?, authorized: Boolean): ApiResponse {
            assertEquals("GET", method)
            assertTrue(authorized)
            assertNull(body)
            assertNull(idempotencyKey)
            assertNull(etag)
            paths += path
            failure?.let { throw it }
            return response
        }
        /** 拒绝目录契约测试中的意外上传。 */
        override suspend fun putSigned(url: String, headers: Map<String, String>, file: File) = error("Unexpected upload")
        /** 拒绝目录契约测试中的意外下载。 */
        override suspend fun downloadSigned(url: String, destination: File) = error("Unexpected download")
    }

    /** 验证医生分页保留搜索与页大小，且不透明游标只编码一次。 */
    @Test fun doctorsKeepsSearchAndLimitWhileEncodingOpaquePageTokenOnce() = runBlocking {
        val api = RecordingApi()
        val service = P0Service(api)
        assertSame(api.response.body, service.doctors())
        assertEquals("/doctors", api.paths.last())
        val page = service.doctors("张 三+", 25)
        assertEquals("/doctors?q=%E5%BC%A0%20%E4%B8%89%2B&limit=25", api.paths.last())
        assertEquals("doctor-1", page.getAsJsonArray("items")[0].asJsonObject["id"].asString)
        service.doctors("张 三+", 25, page["nextPageToken"].asString)
        assertEquals("/doctors?q=%E5%BC%A0%20%E4%B8%89%2B&limit=25&pageToken=a%2Bb%2F%3D%20%26%E4%B8%AD%3F%25", api.paths.last())
        assertEquals(3, api.paths.size)
    }

    /** 验证患者范围参数的新增不改变已有位置参数含义。 */
    @Test fun patientsAppendsScopeWithoutChangingExistingPositionalArguments() = runBlocking {
        val api = RecordingApi()
        val service = P0Service(api)
        service.patients()
        assertEquals("/patients", api.paths.last())
        service.patients("张 三", 25, "a+b/=")
        assertEquals("/patients?q=%E5%BC%A0%20%E4%B8%89&limit=25&pageToken=a%2Bb%2F%3D", api.paths.last())
        for (scope in listOf("all", "mine")) {
            service.patients("张 三", 25, "a+b/=", scope)
            assertEquals("/patients?q=%E5%BC%A0%20%E4%B8%89&limit=25&pageToken=a%2Bb%2F%3D&scope=$scope", api.paths.last())
            service.patients(scope = scope)
            assertEquals("/patients?scope=$scope", api.paths.last())
        }
    }

    /** 验证患者翻页保留范围和筛选，游标过期错误原样上抛。 */
    @Test fun patientPagingRetainsScopeAndFiltersAndPropagatesExpiredCursor() = runBlocking {
        val api = RecordingApi()
        val service = P0Service(api)
        val first = service.patients("query", 10, scope = "mine")
        service.patients("query", 10, first["nextPageToken"].asString, "mine")
        assertEquals("/patients?q=query&limit=10&pageToken=a%2Bb%2F%3D%20%26%E4%B8%AD%3F%25&scope=mine", api.paths.last())
        val failure = BackendException(410, "PAGE_TOKEN_EXPIRED")
        api.failure = failure
        try { service.patients("query", 10, "old-cursor", "mine"); fail("Cursor errors must reach caller") }
        catch (e: BackendException) { assertSame(failure, e) }
        assertEquals(3, api.paths.size)
    }

    /** 验证个人同步不附加目录范围，也不会下载全部患者。 */
    @Test fun personalSyncDoesNotAddDirectoryScopeOrDownloadAllPatients() = runBlocking {
        val api = RecordingApi()
        val service = P0Service(api)
        service.snapshot("snapshot", "a+b/=")
        service.changes("a+b/=")
        assertEquals(listOf("/sync/snapshots/snapshot?pageToken=a%2Bb%2F%3D", "/sync/changes?cursor=a%2Bb%2F%3D"), api.paths)
    }
}

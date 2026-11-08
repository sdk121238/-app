package com.example.vitiligo.sync

import com.example.vitiligo.data.remote.ApiExecutor
import com.example.vitiligo.data.remote.ApiResponse
import com.example.vitiligo.data.remote.BackendException
import com.example.vitiligo.data.sync.P0Service
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

/** 记录服务真正发出的请求，防止路由、空正文及并发控制信息偏离合同。 */
class P0ServiceTest {
    private data class Call(val method: String, val path: String, val body: JsonElement?,
        val key: String?, val etag: String?, val authorized: Boolean)

    private class RecordingExecutor : ApiExecutor {
        val calls = mutableListOf<Call>()
        var response = ApiResponse(JsonParser.parseString("""{"items":[],"nextPageToken":null}"""), "\"9\"")
        var failure: BackendException? = null
        /** 记录方法、路径及条件头，返回可配置响应以核对业务接口。 */
        override suspend fun request(method: String, path: String, body: JsonElement?,
            idempotencyKey: String?, etag: String?, authorized: Boolean): ApiResponse {
            calls += Call(method, path, body?.deepCopy(), idempotencyKey, etag, authorized)
            failure?.let { throw it }
            return response
        }
        /** 拒绝业务路由测试中的签名上传，防止混入对象传输。 */
        override suspend fun putSigned(url: String, headers: Map<String, String>, file: File) = error("非业务路由")
        /** 拒绝业务路由测试中的签名下载，防止混入对象传输。 */
        override suspend fun downloadSigned(url: String, destination: File) = error("非业务路由")
    }

    /** 验证文档定义的全部三十五条路由发出约定请求。 */
    @Test fun all35DocumentedRoutesEmitCorrectRequests() = runTest {
        val api = RecordingExecutor()
        val service = P0Service(api)
        val body = JsonParser.parseString("""{"name":"测试","birthDate":null}""").asJsonObject
        // 固定期望不从服务实现推导；PATCH 保留 null，不扩成完整资源。
        /** 逐次断言请求方法、路径、正文和条件信息，使用独立预期核对路由。 */
        suspend fun expect(method: String, path: String, sent: JsonObject? = null,
            key: String? = null, etag: String? = null, authorized: Boolean = true,
            action: suspend () -> Any?) {
            val before = api.calls.size
            action()
            assertEquals(before + 1, api.calls.size)
            assertEquals(Call(method, path, sent, key, etag, authorized), api.calls.last())
        }
        expect("POST", "/auth/login", body, authorized = false) { service.login(body) }
        expect("POST", "/auth/refresh", body, authorized = false) { service.refresh(body) }
        expect("POST", "/auth/logout", body) { service.logout(body) }
        expect("GET", "/auth/me") { service.me() }
        expect("PATCH", "/users/me", body, etag = "\"9\"") { service.updateProfile(body, "\"9\"") }
        expect("POST", "/users/me/password", body, key = "k") { service.changePassword(body, "k") }
        expect("GET", "/patients") { service.patients() }
        expect("POST", "/patients", body, "k") { service.createPatient(body, "k") }
        expect("GET", "/patients/p") { service.patient("p") }
        expect("PATCH", "/patients/p", body, etag = "\"9\"") { service.updatePatient("p", body, "\"9\"") }
        expect("DELETE", "/patients/p", etag = "\"9\"") { service.deletePatient("p", "\"9\"") }
        expect("GET", "/patients/p/lesions") { service.lesions("p") }
        expect("POST", "/lesions", body, "k") { service.createLesion(body, "k") }
        expect("GET", "/lesions/l") { service.lesion("l") }
        expect("PATCH", "/lesions/l", body, etag = "\"9\"") { service.updateLesion("l", body, "\"9\"") }
        expect("DELETE", "/lesions/l", etag = "\"9\"") { service.deleteLesion("l", "\"9\"") }
        expect("GET", "/lesions/l/captures") { service.captures("l") }
        expect("POST", "/captures", body, "k") { service.createCapture(body, "k") }
        expect("GET", "/captures/c") { service.capture("c") }
        expect("PATCH", "/captures/c", body, etag = "\"9\"") { service.updateCapture("c", body, "\"9\"") }
        expect("DELETE", "/captures/c", etag = "\"9\"") { service.deleteCapture("c", "\"9\"") }
        expect("POST", "/file-uploads", body, "k") { service.createUpload(body, "k") }
        expect("GET", "/file-uploads/u") { service.upload("u") }
        expect("POST", "/file-uploads/u/sign-single", key = "k") { service.renewUpload("u", "k") }
        expect("POST", "/file-uploads/u/complete", JsonObject(), "k") { service.completeUpload("u", "k") }
        expect("DELETE", "/file-uploads/u") { service.abortUpload("u") }
        expect("GET", "/files/f") { service.file("f") }
        expect("POST", "/files/f/download-url") { service.downloadUrl("f") }
        expect("POST", "/offline-imports", body, "k") { service.createImport(body, "k") }
        expect("POST", "/sync/snapshots", key = "k") { service.createSnapshot("k") }
        expect("GET", "/sync/snapshots/s") { service.snapshot("s") }
        expect("GET", "/sync/changes?cursor=cursor") { service.changes("cursor") }
        expect("GET", "/system/capabilities") { service.capabilities() }
        expect("GET", "/system/health", authorized = false) { service.health() }
        expect("GET", "/jobs/j") { service.job("j") }
        assertEquals(35, api.calls.size)
    }

    /** 验证不透明游标安全编码，可空查询参数不进入请求。 */
    @Test fun queryEncodingPreservesOpaqueCursorAndOmitsNulls() = runTest {
        val api = RecordingExecutor()
        val service = P0Service(api)
        service.changes("a+b/c== &中?#%")
        assertEquals("/sync/changes?cursor=a%2Bb%2Fc%3D%3D%20%26%E4%B8%AD%3F%23%25", api.calls.last().path)
        service.patients(q = "张 三", limit = 25, pageToken = "a+b/=")
        assertEquals("/patients?q=%E5%BC%A0%20%E4%B8%89&limit=25&pageToken=a%2Bb%2F%3D", api.calls.last().path)
        service.snapshot("s", "a+b/=")
        assertEquals("/sync/snapshots/s?pageToken=a%2Bb%2F%3D", api.calls.last().path)
        service.captures("l", fromAt = 123, toAt = 456, limit = 10, pageToken = "a+b/=")
        assertEquals("/lesions/l/captures?fromAt=123&toAt=456&limit=10&pageToken=a%2Bb%2F%3D", api.calls.last().path)
        service.lesions("p", limit = 10, pageToken = "a+b/=")
        assertEquals("/patients/p/lesions?limit=10&pageToken=a%2Bb%2F%3D", api.calls.last().path)
    }

    /** 验证原始响应保留实体标签，无正文成功响应保持空正文。 */
    @Test fun rawResponsesAnd204KeepEtagAndNullableBody() = runTest {
        val api = RecordingExecutor()
        val service = P0Service(api)
        assertSame(api.response.body, service.get("/patients"))
        assertSame(api.response, service.me())
        val patch = JsonParser.parseString("""{"analysis":null,"annotation":{"edited":true}}""").asJsonObject
        assertSame(api.response, service.command("PATCH", "/captures/c", patch, "retry-key", "\"9\""))
        assertEquals(Call("PATCH", "/captures/c", patch, "retry-key", "\"9\"", true), api.calls.last())
        assertSame(api.response, service.updateCapture("c", patch, "\"9\""))
        api.response = ApiResponse(null)
        assertNull(service.deleteCapture("c", "\"9\"").body)
        assertNull(service.logout(JsonObject()).body)
        assertNull(service.changePassword(JsonObject(), "key").body)
        assertNull(service.abortUpload("u").body)
    }

    /** 验证服务端失败传递给调用方，不伪造业务成功。 */
    @Test fun backendFailuresReachCallerWithoutFabricatedSuccess() = runTest {
        val api = RecordingExecutor()
        val failure = BackendException(404, "NOT_FOUND", "request-id")
        api.failure = failure
        try {
            P0Service(api).job("j")
            fail("任务不存在必须传播 404")
        } catch (actual: BackendException) {
            assertSame(failure, actual)
        }
    }
}

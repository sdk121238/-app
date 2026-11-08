package com.example.vitiligo.remote

import com.example.vitiligo.data.remote.*
import com.example.vitiligo.domain.auth.*
import com.google.gson.JsonParser
import com.google.gson.Gson
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test

/** 通过真实 HTTP、资料解析和持久化发布流程验证 API 1.1 身份契约。 */
class Api11ContractTest {
    private class Store(var value: RemoteCredentials? = null) : RemoteCredentialStore {
        /** 读取内存凭据，使角色恢复测试不依赖磁盘。 */
        override fun load() = value
        /** 保存内存凭据，供登录与刷新后的持久化断言。 */
        override fun save(credentials: RemoteCredentials?) { value = credentials }
    }
    private class Offline : AuthRepository {
        override val session = MutableStateFlow<AuthSession?>(null)
        override val offlineMode = true
        /** 拒绝调用离线登录替身，确保测试走在线鉴权路径。 */
        override suspend fun login(request: LoginRequest) = error("online only")
        /** 将离线切换设为空操作，隔离在线角色契约。 */
        override suspend fun continueOffline() = Unit
        /** 清空替身会话，模拟退出后的身份状态。 */
        override suspend fun logout() { session.value = null }
        /** 忽略离线刷新，隔离在线令牌刷新行为。 */
        override suspend fun refreshSession() = Unit
    }
    /** 构造指定服务端角色的用户资料响应。 */
    private fun profile(role: String) =
        """{"id":"user-1","account":"fixture","displayName":"Doctor","role":"$role","organizationId":null,"permissions":["patient:read:all"]}"""
    /** 构造带角色和过期时间的令牌响应，覆盖刷新边界。 */
    private fun tokens(role: String, expires: Long = Long.MAX_VALUE) =
        """{"profile":${profile(role)},"accessToken":"access-$role","refreshToken":"refresh-$role","expiresAt":$expires}"""
    /** 发送 JSON 成功响应并关闭响应流，完成本机 HTTP 交互。 */
    private fun LoopbackExchange.reply(body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        sendResponseHeaders(200, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }
    /** 启动临时本机服务并在测试结束时释放，汇总服务端线程异常。 */
    private fun server(block: suspend (LoopbackServer, String) -> Unit) = runBlocking {
        LoopbackServer().use { server ->
            block(server, "http://127.0.0.1:${server.port}/api/v1")
            assertTrue(server.failures.toString(), server.failures.isEmpty())
        }
    }

    /** 验证登录始终采用服务端角色，不受请求角色提示影响。 */
    @Test fun loginUsesServerRoleForBothRolesRegardlessOfRequestedRole() = server { s, base ->
        for ((role, requested) in listOf("HOSPITAL_STAFF" to AccountRole.PATIENT, "PATIENT" to AccountRole.HOSPITAL_STAFF)) {
            s.createContext("/api/v1/auth/login") { e ->
                val body = JsonParser.parseString(e.requestBody.reader().readText()).asJsonObject
                assertEquals("fixture", body["account"].asString)
                assertEquals("real-password", body["password"].asString)
                // 角色提示可省略；若发送，应来自调用方，不能写死为某种授权角色。
                if (body.has("requestedRole")) assertEquals(requested.name, body["requestedRole"].asString)
                e.reply(tokens(role))
            }
            val store = Store()
            val auth = RemoteAuthCore(HttpApiTransport(base), store, Offline())
            auth.login(LoginRequest(" fixture ", "real-password", requested))
            assertEquals(AccountRole.valueOf(role), auth.session.value!!.profile.role)
            assertEquals(setOf("patient:read:all"), auth.session.value!!.profile.permissions)
            assertNull(auth.session.value!!.profile.organizationId)
            assertSame(store.value!!.session, auth.session.value)
        }
    }

    /** 验证刷新接受两种服务端角色，且保留会话身份。 */
    @Test fun refreshAcceptsBothServerRolesAndKeepsSessionIdentity() = server { s, base ->
        for ((before, after) in listOf("PATIENT" to "HOSPITAL_STAFF", "HOSPITAL_STAFF" to "PATIENT")) {
            s.createContext("/api/v1/auth/login") { it.reply(tokens(before, 0)) }
            s.createContext("/api/v1/auth/refresh") { e ->
                assertEquals("refresh-$before", JsonParser.parseString(e.requestBody.reader().readText()).asJsonObject["refreshToken"].asString)
                e.reply(tokens(after))
            }
            s.createContext("/api/v1/auth/me") { e ->
                assertEquals("Bearer access-$after", e.requestHeaders.getFirst("Authorization"))
                e.reply(profile(after))
            }
            val store = Store()
            val auth = RemoteAuthCore(HttpApiTransport(base), store, Offline())
            auth.login(LoginRequest("fixture", "password"))
            val old = auth.session.value!!
            auth.refreshSession()
            assertEquals(AccountRole.valueOf(after), auth.session.value!!.profile.role)
            assertEquals(old.sessionId, auth.session.value!!.sessionId)
            assertEquals(old.createdAt, auth.session.value!!.createdAt)
            assertEquals("refresh-$after", store.value!!.refreshToken)
            assertFalse(auth.requiresLogin)
        }
    }

    /** 验证读取资料可更新服务端角色，而不轮换令牌。 */
    @Test fun meAcceptsServerRoleChangesWithoutRotatingTokens() = server { s, base ->
        s.createContext("/api/v1/auth/login") { it.reply(tokens("PATIENT")) }
        val store = Store()
        val auth = RemoteAuthCore(HttpApiTransport(base), store, Offline())
        auth.login(LoginRequest("fixture", "password"))
        val id = auth.session.value!!.sessionId
        for (role in listOf("HOSPITAL_STAFF", "PATIENT")) {
            s.createContext("/api/v1/auth/me") { it.reply(profile(role)) }
            auth.refreshSession()
            assertEquals(AccountRole.valueOf(role), auth.session.value!!.profile.role)
            assertEquals(id, auth.session.value!!.sessionId)
            assertEquals("refresh-PATIENT", store.value!!.refreshToken)
        }
    }

    /** 验证登录、资料及刷新均拒绝未知或访客角色。 */
    @Test fun unknownAndGuestRolesFailClosedOnLoginMeAndRefresh() = server { s, base ->
        for (role in listOf("ADMIN", "GUEST", "hospital_staff")) {
            s.createContext("/api/v1/auth/login") { it.reply(tokens(role)) }
            val rejected = Store()
            val auth = RemoteAuthCore(HttpApiTransport(base), rejected, Offline())
            expectInvalid { auth.login(LoginRequest("fixture", "password")) }
            assertNull(auth.session.value)
            assertNull(rejected.value)

            s.createContext("/api/v1/auth/login") { it.reply(tokens("PATIENT")) }
            auth.login(LoginRequest("fixture", "password"))
            s.createContext("/api/v1/auth/me") { it.reply(profile(role)) }
            expectInvalid { auth.refreshSession() }
            assertEquals(AccountRole.PATIENT, auth.session.value!!.profile.role)

            val expired = Store(rejected.value!!.let { RemoteCredentials(it.accessToken, it.refreshToken, 0, it.session) })
            val rotating = RemoteAuthCore(HttpApiTransport(base), expired, Offline())
            s.createContext("/api/v1/auth/refresh") { it.reply(tokens(role)) }
            expectInvalid { rotating.refreshSession() }
            assertTrue(rotating.requiresLogin)
            assertTrue(expired.value!!.refreshUncertain)
            assertEquals(AccountRole.PATIENT, rotating.session.value!!.profile.role)
        }
    }

    /** 断言鉴权操作因无效响应失败，避免意外放行身份。 */
    private suspend fun expectInvalid(action: suspend () -> Unit) {
        try { action(); fail("Invalid profiles must not be published") }
        catch (e: BackendException) { assertEquals("INVALID_RESPONSE", e.code) }
    }

    /** 验证解密后的两种合法角色及刷新不确定标记均可恢复。 */
    @Test fun decryptedCredentialsRestoreBothRolesIncludingUncertainRefreshMarker() {
        for (role in listOf(AccountRole.PATIENT, AccountRole.HOSPITAL_STAFF)) {
            for (uncertain in listOf(false, true)) {
                val session = AuthSession("stable-session", AccountProfile("user-1", "fixture", "Doctor", role,
                    permissions = setOf("patient:read:all")), false, 1234)
                val original = RemoteCredentials("access", "refresh", 5678, session, uncertain)
                // 使用加密凭据存储实际读写的明文结构，在 JVM 中验证解析而不调用 Android Keystore。
                val restored = decodeCredentialRecord(Gson().toJson(original))
                val auth = RemoteAuthCore(HttpApiTransport("http://127.0.0.1:1/api/v1"), Store(restored), Offline())
                assertEquals(session, auth.session.value)
                assertEquals(uncertain, auth.requiresLogin)
                assertEquals("access", restored.accessToken)
                assertEquals("refresh", restored.refreshToken)
                assertEquals(5678, restored.expiresAt)
            }
        }
    }

    /** 验证解密凭据中的未知、访客、缺失或空角色均被拒绝。 */
    @Test fun decryptedUnknownGuestMissingAndNullRolesFailClosed() {
        val original = RemoteCredentials("access", "refresh", 5678,
            AuthSession("session", AccountProfile("id", "fixture", "Name", AccountRole.PATIENT), false, 1234))
        for (invalid in listOf("\"ADMIN\"", "\"GUEST\"", "\"hospital_staff\"", "null", "MISSING")) {
            val json = JsonParser.parseString(Gson().toJson(original)).asJsonObject
            val profile = json.getAsJsonObject("session").getAsJsonObject("profile")
            if (invalid == "MISSING") profile.remove("role") else profile.add("role", JsonParser.parseString(invalid))
            try { decodeCredentialRecord(json.toString()); fail("Invalid persisted role: $invalid") }
            catch (_: IllegalArgumentException) { }
        }
    }
}

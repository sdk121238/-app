package com.example.vitiligo.remote

import com.example.vitiligo.data.remote.*
import com.example.vitiligo.domain.auth.*
import com.google.gson.JsonObject
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import org.junit.Ignore
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** 仅访问随机端口的本机假服务，覆盖真实字节传输及令牌轮换竞争。 */
class RemoteIntegrationTest {
    /** 为用例启动本机服务，结束时释放资源并检查处理线程异常。 */
    private fun server(block: suspend (LoopbackServer, String) -> Unit): Unit = runBlocking {
        val s = LoopbackServer()
        try { block(s, "http://127.0.0.1:${s.port}/api/v1") }
        finally { s.close() }
        s.failures.firstOrNull()?.let { throw AssertionError("本机 HTTP 服务断言失败", it) }
    }
    /** 发送指定状态和正文，构造可控的真实 HTTP 响应。 */
    private fun LoopbackExchange.reply(status: Int, text: String = "") {
        val bytes = text.toByteArray()
        sendResponseHeaders(status, if (status == 204) -1 else bytes.size.toLong())
        responseBody.use { if (status != 204) it.write(bytes) }
    }
    /** 生成可区分的令牌对及过期时间，验证轮换与恢复行为。 */
    private fun tokens(access: String, refresh: String, expires: Long = Long.MAX_VALUE) =
        """{"profile":{"id":"test-user","account":"fixture","displayName":"测试","role":"PATIENT","organizationId":null,"permissions":[]},"accessToken":"$access","refreshToken":"$refresh","expiresAt":$expires}"""

    /** 验证 JSON 请求头、无正文成功响应及错误信息脱敏。 */
    @Test fun jsonHeaders204AndSafeErrors() = server { s, base ->
        s.createContext("/api/v1/create") { e ->
            assertEquals("POST", e.requestMethod)
            assertEquals("application/json", e.requestHeaders.getFirst("Content-Type"))
            assertEquals("stable-key", e.requestHeaders.getFirst("Idempotency-Key"))
            assertEquals("\"4\"", e.requestHeaders.getFirst("If-Match"))
            assertEquals("Bearer fixture-token", e.requestHeaders.getFirst("Authorization"))
            assertEquals("{\"name\":\"患者\"}", e.requestBody.reader(Charsets.UTF_8).readText())
            e.responseHeaders.add("ETag", "\"5\""); e.reply(201, "{\"id\":\"p\"}")
        }
        s.createContext("/api/v1/empty") { it.reply(204) }
        s.createContext("/api/v1/fail") {
            it.responseHeaders.add("X-Request-Id", "request-123")
            it.reply(412, """{"code":"REVISION_CONFLICT","message":"SECRET server trace"}""")
        }
        val http = HttpApiTransport(base)
        val response = http.request("POST", "/create", JsonObject().apply { addProperty("name", "患者") }, "stable-key", "\"4\"", "fixture-token")
        assertEquals("\"5\"", response.etag)
        assertEquals("p", response.body!!.asJsonObject["id"].asString)
        assertNull(http.request("DELETE", "/empty").body)
        val failure = try { http.request("GET", "/fail"); error("Expected failure") } catch (e: BackendException) { e }
        assertEquals(412, failure.status); assertEquals("REVISION_CONFLICT", failure.code)
        assertEquals("request-123", failure.requestId); assertFalse(failure.toString().contains("SECRET"))
    }

    /** 验证重定向与越界路径均不会使请求逃离原服务来源。 */
    @Test fun redirectsAndEscapingPathsNeverReachAnotherOrigin() = server { s, base ->
        val hits = AtomicInteger()
        s.createContext("/target") { hits.incrementAndGet(); it.reply(200, "{}") }
        s.createContext("/api/v1/redirect") { it.responseHeaders.add("Location", "/target"); it.reply(302) }
        val http = HttpApiTransport(base)
        try { http.request("GET", "/redirect"); fail() } catch (e: BackendException) { assertEquals(302, e.status) }
        for (path in listOf("//evil.invalid/", "https://evil.invalid/", "/../target", "/%2e%2e/target")) {
            try { http.request("GET", path); fail(path) } catch (_: IllegalArgumentException) { }
        }
        assertEquals(0, hits.get())
    }

    /** 验证签名对象传输原始字节且不带认证头，下载失败保留旧文件。 */
    @Test fun signedObjectsSendRawBytesWithoutBearerAndKeepOldFileOnFailure() = server { s, base ->
        val bytes = byteArrayOf(0, 1, -1, 42)
        s.createContext("/objects/put") {
            assertEquals("PUT", it.requestMethod); assertNull(it.requestHeaders.getFirst("Authorization"))
            assertArrayEquals(bytes, it.requestBody.readBytes()); it.reply(204)
        }
        s.createContext("/objects/get") {
            assertNull(it.requestHeaders.getFirst("Authorization"))
            it.sendResponseHeaders(200, bytes.size.toLong()); it.responseBody.use { out -> out.write(bytes) }
        }
        s.createContext("/objects/large") { it.reply(200, "too large") }
        val dir = java.nio.file.Files.createTempDirectory("signed-http").toFile()
        try {
            val source = File(dir, "source").apply { writeBytes(bytes) }
            val dest = File(dir, "dest").apply { writeText("old") }
            val http = HttpApiTransport(base, maxDownloadBytes = 4)
            http.putSigned(base.substringBefore("/api/v1") + "/objects/put?ticket=fake", mapOf("Content-Type" to "image/png"), source)
            http.downloadSigned(base.substringBefore("/api/v1") + "/objects/get", dest)
            assertArrayEquals(bytes, dest.readBytes())
            try { http.downloadSigned(base.substringBefore("/api/v1") + "/objects/large", dest); fail() } catch (_: BackendException) { }
            assertArrayEquals(bytes, dest.readBytes()); assertEquals(2, dir.listFiles()!!.size)
            try { http.putSigned(base + "/bad", mapOf("Authorization" to "Bearer secret"), source); fail() } catch (_: IllegalArgumentException) { }
        } finally { dir.deleteRecursively() }
    }

    /** 验证并发过期请求共享一次轮换刷新，避免重复消耗令牌。 */
    @Test fun simultaneousExpiredRequestsShareOneRotatingRefresh() = server { s, base ->
        val refreshes = AtomicInteger()
        val oldCalls = CountDownLatch(6)
        s.createContext("/api/v1/auth/login") { it.reply(200, tokens("old", "refresh-1")) }
        s.createContext("/api/v1/auth/refresh") {
            assertTrue(it.requestBody.reader().readText().contains("refresh-1"))
            refreshes.incrementAndGet(); it.reply(200, tokens("new", "refresh-2"))
        }
        s.createContext("/api/v1/resource") {
            if (it.requestHeaders.getFirst("Authorization") == "Bearer old") {
                oldCalls.countDown(); oldCalls.await(5, TimeUnit.SECONDS)
                it.reply(401, """{"code":"SESSION_EXPIRED"}""")
            } else it.reply(200, "{\"ok\":true}")
        }
        val store = MemoryStore()
        val auth = RemoteAuthCore(HttpApiTransport(base), store, Offline())
        auth.login(LoginRequest("fixture", "fake-password"))
        coroutineScope { (1..6).map { async(Dispatchers.Default) { auth.request("GET", "/resource") } }.awaitAll() }
        assertEquals(1, refreshes.get()); assertEquals("refresh-2", store.value!!.refreshToken)
        assertFalse(auth.session.value!!.offline)
    }

    /** 验证刷新期间退出后，迟到响应不能恢复已退出会话。 */
    @Test fun logoutDuringRefreshCannotResurrectSession() = server { s, base ->
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        s.createContext("/api/v1/auth/login") { it.reply(200, tokens("old", "r1", 0)) }
        s.createContext("/api/v1/auth/refresh") { entered.countDown(); release.await(5, TimeUnit.SECONDS); it.reply(200, tokens("new", "r2")) }
        s.createContext("/api/v1/auth/logout") { it.reply(503, "{}") }
        val store = MemoryStore(); val auth = RemoteAuthCore(HttpApiTransport(base), store, Offline())
        auth.login(LoginRequest("fixture", "fake-password"))
        val pending = CoroutineScope(currentCoroutineContext()).async { runCatching { auth.refreshSession() } }
        withContext(Dispatchers.IO) { assertTrue(entered.await(5, TimeUnit.SECONDS)) }
        auth.logout(); release.countDown(); pending.await()
        assertNull(auth.session.value); assertNull(store.value)
    }

    /** 验证临时刷新故障保留凭据，而失效刷新凭据会被清理。 */
    @Test fun transientRefreshKeepsCredentialsButInvalidRefreshClearsThem() = server { s, base ->
        val status = AtomicInteger(503)
        s.createContext("/api/v1/auth/login") { it.reply(200, tokens("old", "r1", 0)) }
        s.createContext("/api/v1/auth/refresh") { it.reply(status.get(), """{"code":"SESSION_EXPIRED"}""") }
        val store = MemoryStore(); val auth = RemoteAuthCore(HttpApiTransport(base), store, Offline())
        auth.login(LoginRequest("fixture", "fake-password"))
        try { auth.refreshSession(); fail() } catch (e: BackendException) { assertEquals(503, e.status) }
        assertNotNull(auth.session.value); assertNotNull(store.value)
        assertTrue(auth.requiresLogin)
        // 5xx 可能来自服务端轮换后的网关失败；保留采集身份，重登后才验证新的失效凭据。
        auth.login(LoginRequest("fixture", "fake-password"))
        status.set(401)
        try { auth.refreshSession(); fail() } catch (e: BackendException) { assertEquals(401, e.status) }
        assertNull(auth.session.value); assertNull(store.value)
    }

    /** 验证离线身份无法发出任何远端请求。 */
    @Test fun offlineSessionCannotSendAnyRequest() = server { _, base ->
        val auth = RemoteAuthCore(HttpApiTransport(base), MemoryStore(), Offline())
        auth.continueOffline()
        try { auth.request("GET", "/system/health", authorized = false); fail() }
        catch (e: BackendException) { assertEquals("OFFLINE_SESSION", e.code) }
        try { auth.login(LoginRequest("fixture", "")); fail() } catch (_: AuthException) { }
        assertTrue(auth.session.value!!.offline)
    }

    /** 验证服务地址拒绝内嵌秘密信息及发布环境的明文 HTTP。 */
    @Test fun addressValidationRejectsSecretsAndReleaseHttp() {
        assertEquals("https://example.invalid/api/v1", BackendAddress.normalize(" HTTPS://EXAMPLE.INVALID/api/v1/ ", false))
        for (value in listOf("http://example.invalid/api/v1", "https://user:pass@example.invalid/api", "https://example.invalid/api?q=1", "https://example.invalid/api#x", "file:///tmp/x", "https://example.invalid/a/../b")) {
            try { BackendAddress.normalize(value, false); fail(value) } catch (_: IllegalArgumentException) { }
        }
    }

    /** 验证设备专用场景使用真实 PATCH 方法及合并补丁媒体类型。 */
    @Ignore("仅 Android 设备：libcore 原生支持 PATCH，桌面 JDK HttpURLConnection 不支持；父任务可迁移此用例及 ServerSocket fixture 到 androidTest")
    @Test fun deviceOnlyPatchUsesActualPatchMethodAndMergePatchContentType() = server { s, base ->
        s.createContext("/api/v1/profile") {
            assertEquals("PATCH", it.requestMethod)
            assertEquals("application/merge-patch+json", it.requestHeaders.getFirst("Content-Type"))
            assertEquals("\"8\"", it.requestHeaders.getFirst("If-Match"))
            assertEquals("{\"displayName\":\"新名字\"}", it.requestBody.reader(Charsets.UTF_8).readText())
            it.reply(200, "{}")
        }
        // 真正的设备用例必须去掉 Ignore，在 Android libcore 上发送实际 PATCH。
        // 不通过反射修改 JDK 白名单，也不以 POST 覆盖方法冒充设备验证。
        HttpApiTransport(base).request("PATCH", "/profile", JsonObject().apply { addProperty("displayName", "新名字") }, etag = "\"8\"")
    }

    /** 验证无关鉴权错误不触发刷新，会话过期请求只重试一次。 */
    @Test fun unrelated401DoesNotRefreshAndSessionExpiredRetriesOnlyOnce() = server { s, base ->
        val refreshes = AtomicInteger(); val calls = AtomicInteger(); val code = java.util.concurrent.atomic.AtomicReference("INVALID_CREDENTIALS")
        s.createContext("/api/v1/auth/login") { it.reply(200, tokens("old", "r1")) }
        s.createContext("/api/v1/auth/refresh") { refreshes.incrementAndGet(); it.reply(200, tokens("new", "r2")) }
        s.createContext("/api/v1/protected") { calls.incrementAndGet(); it.reply(401, """{"code":"${code.get()}"}""") }
        val auth = RemoteAuthCore(HttpApiTransport(base), MemoryStore(), Offline())
        auth.login(LoginRequest("fixture", "fake-password"))
        try { auth.request("GET", "/protected"); fail() } catch (e: BackendException) { assertEquals("INVALID_CREDENTIALS", e.code) }
        assertEquals(0, refreshes.get()); assertEquals(1, calls.get())
        code.set("SESSION_EXPIRED")
        try { auth.request("GET", "/protected"); fail() } catch (e: BackendException) { assertEquals("SESSION_EXPIRED", e.code) }
        assertEquals(1, refreshes.get()); assertEquals(3, calls.get())
    }

    /** 验证启动先离线恢复在线资料，受保护请求前才刷新令牌。 */
    @Test fun startupRestoresOnlineProfileWithoutNetworkThenRefreshesBeforeProtectedCall() = server { s, base ->
        val refreshes = AtomicInteger()
        s.createContext("/api/v1/auth/login") { it.reply(200, tokens("old", "r1", 0)) }
        s.createContext("/api/v1/auth/refresh") { refreshes.incrementAndGet(); it.reply(200, tokens("new", "r2")) }
        s.createContext("/api/v1/protected") { assertEquals("Bearer new", it.requestHeaders.getFirst("Authorization")); it.reply(200, "{}") }
        val store = MemoryStore()
        RemoteAuthCore(HttpApiTransport(base), store, Offline()).login(LoginRequest("fixture", "fake-password"))
        val restored = RemoteAuthCore(HttpApiTransport(base), store, Offline())
        assertEquals("test-user", restored.session.value!!.profile.id); assertEquals(0, refreshes.get())
        restored.request("GET", "/protected"); assertEquals(1, refreshes.get())
        val offline = Offline().apply { continueOffline() }
        assertTrue(RemoteAuthCore(HttpApiTransport(base), MemoryStore(), offline).session.value!!.offline)
    }

    /** 验证凭据持久化失败时不会发布在线会话。 */
    @Test fun failedDurableSaveNeverPublishesOnlineSession() = server { s, base ->
        s.createContext("/api/v1/auth/login") { it.reply(200, tokens("a", "r")) }
        val store = object : RemoteCredentialStore {
            /** 返回空凭据，模拟从未持久化过的登录环境。 */
            override fun load(): RemoteCredentials? = null
            /** 模拟磁盘写入失败，检查登录状态不会抢先发布。 */
            override fun save(credentials: RemoteCredentials?) { throw java.io.IOException("disk failure") }
        }
        val auth = RemoteAuthCore(HttpApiTransport(base), store, Offline())
        try { auth.login(LoginRequest("fixture", "fake-password")); fail() } catch (_: java.io.IOException) { }
        assertNull(auth.session.value)
    }

    /** 验证轮换刷新途中被取消后仍可靠保存新令牌对。 */
    @Test fun cancellationDuringRotatingRefreshStillDurablyStoresNewPair() = server { s, base ->
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        s.createContext("/api/v1/auth/login") { it.reply(200, tokens("old", "r1", 0)) }
        s.createContext("/api/v1/auth/refresh") { entered.countDown(); release.await(5, TimeUnit.SECONDS); it.reply(200, tokens("new", "r2")) }
        val store = MemoryStore(); val auth = RemoteAuthCore(HttpApiTransport(base), store, Offline())
        auth.login(LoginRequest("fixture", "fake-password"))
        val pending = CoroutineScope(currentCoroutineContext()).launch { auth.refreshSession() }
        withContext(Dispatchers.IO) { assertTrue(entered.await(5, TimeUnit.SECONDS)) }
        pending.cancel(); release.countDown(); pending.join()
        assertEquals("new", store.value!!.accessToken); assertEquals("r2", store.value!!.refreshToken)
        assertNotNull(auth.session.value)
    }

    /** 验证重载资料与刷新会话读取当前资料，保留会话标识及有效令牌。 */
    @Test fun reloadProfileAndRefreshSessionReadMeWithoutChangingSessionIdOrRotatingValidTokens() = server { s, base ->
        val refreshes = AtomicInteger()
        s.createContext("/api/v1/auth/login") { it.reply(200, tokens("access", "refresh")) }
        s.createContext("/api/v1/auth/refresh") { refreshes.incrementAndGet(); it.reply(200, tokens("rotated", "rotated-refresh")) }
        s.createContext("/api/v1/auth/me") {
            assertEquals("GET", it.requestMethod)
            assertEquals("Bearer access", it.requestHeaders.getFirst("Authorization"))
            it.reply(200, """{"id":"test-user","account":"fixture","displayName":"更新后的名字","role":"PATIENT","organizationId":null,"permissions":["capture:read"]}""")
        }
        val store = MemoryStore(); val auth = RemoteAuthCore(HttpApiTransport(base), store, Offline())
        auth.login(LoginRequest("fixture", "fake-password"))
        val before = auth.session.value!!
        auth.reloadProfile()
        assertEquals("更新后的名字", auth.session.value!!.profile.displayName)
        assertEquals(setOf("capture:read"), auth.session.value!!.profile.permissions)
        assertEquals(before.sessionId, auth.session.value!!.sessionId)
        assertEquals(before.createdAt, auth.session.value!!.createdAt)
        assertEquals("更新后的名字", store.value!!.session.profile.displayName)
        auth.refreshSession()
        assertEquals(before.sessionId, auth.session.value!!.sessionId)
        assertEquals(0, refreshes.get())
    }

    /** 验证资料响应属于其他用户时被拒绝，并保留当前身份。 */
    @Test fun reloadProfileRejectsAnotherUserProfileAndRetainsCurrentIdentity() = server { s, base ->
        s.createContext("/api/v1/auth/login") { it.reply(200, tokens("access", "refresh")) }
        s.createContext("/api/v1/auth/me") { it.reply(200, """{"id":"other-user","account":"other","displayName":"其他人","role":"PATIENT","organizationId":null,"permissions":[]}""") }
        val store = MemoryStore(); val auth = RemoteAuthCore(HttpApiTransport(base), store, Offline())
        auth.login(LoginRequest("fixture", "fake-password"))
        try { auth.reloadProfile(); fail() } catch (e: BackendException) { assertEquals("INVALID_RESPONSE", e.code) }
        assertEquals("test-user", auth.session.value!!.profile.id)
        assertEquals("测试", store.value!!.session.profile.displayName)
    }

    /** 验证资料读取临时失败不会丢失持久化身份和凭据。 */
    @Test fun transientMeFailureRetainsDurableProfileAndCredentials() = server { s, base ->
        s.createContext("/api/v1/auth/login") { it.reply(200, tokens("access", "refresh")) }
        s.createContext("/api/v1/auth/me") { it.reply(503, """{"code":"SERVER_ERROR"}""") }
        val store = MemoryStore(); val auth = RemoteAuthCore(HttpApiTransport(base), store, Offline())
        auth.login(LoginRequest("fixture", "fake-password"))
        val before = auth.session.value
        try { auth.reloadProfile(); fail() } catch (e: BackendException) { assertEquals(503, e.status) }
        assertEquals(before, auth.session.value); assertEquals("refresh", store.value!!.refreshToken)
    }

    /** 验证并发发布用户资料不会覆盖已成功轮换的令牌。 */
    @Test fun concurrentProfilePublicationDoesNotDiscardSuccessfullyRotatedCredentials() = server { s, base ->
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        s.createContext("/api/v1/auth/login") { it.reply(200, tokens("old", "r1")) }
        s.createContext("/api/v1/auth/me") { it.reply(200, """{"id":"test-user","account":"fixture","displayName":"已更新","role":"PATIENT","organizationId":null,"permissions":[]}""") }
        s.createContext("/api/v1/protected") {
            if (it.requestHeaders.getFirst("Authorization") == "Bearer old") it.reply(401, """{"code":"SESSION_EXPIRED"}""")
            else it.reply(200, "{}")
        }
        s.createContext("/api/v1/auth/refresh") { entered.countDown(); release.await(5, TimeUnit.SECONDS); it.reply(200, tokens("new", "r2")) }
        val store = MemoryStore(); val auth = RemoteAuthCore(HttpApiTransport(base), store, Offline())
        auth.login(LoginRequest("fixture", "fake-password"))
        val pending = CoroutineScope(currentCoroutineContext()).async { auth.request("GET", "/protected") }
        withContext(Dispatchers.IO) { assertTrue(entered.await(5, TimeUnit.SECONDS)) }
        auth.reloadProfile(); release.countDown(); pending.await()
        assertEquals("new", store.value!!.accessToken); assertEquals("r2", store.value!!.refreshToken)
        assertNotNull(auth.session.value)
    }

    /** 验证资料读取期间退出后，旧资料不能写入新会话。 */
    @Test fun logoutDuringMeCannotPublishOldProfileIntoNewSession() = server { s, base ->
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        s.createContext("/api/v1/auth/login") { it.reply(200, tokens("access", "refresh")) }
        s.createContext("/api/v1/auth/logout") { it.reply(204) }
        s.createContext("/api/v1/auth/me") {
            entered.countDown(); release.await(5, TimeUnit.SECONDS)
            it.reply(200, """{"id":"test-user","account":"fixture","displayName":"旧请求名字","role":"PATIENT","organizationId":null,"permissions":[]}""")
        }
        val store = MemoryStore(); val auth = RemoteAuthCore(HttpApiTransport(base), store, Offline())
        auth.login(LoginRequest("fixture", "fake-password"))
        val oldId = auth.session.value!!.sessionId
        val pending = CoroutineScope(currentCoroutineContext()).async { runCatching { auth.reloadProfile() } }
        withContext(Dispatchers.IO) { assertTrue(entered.await(5, TimeUnit.SECONDS)) }
        auth.logout(); auth.login(LoginRequest("fixture", "fake-password")); release.countDown()
        assertTrue(pending.await().isFailure)
        assertNotEquals(oldId, auth.session.value!!.sessionId)
        assertEquals("测试", store.value!!.session.profile.displayName)
    }

    /** 验证重试等待受上限约束，登录错误保留可安全展示的诊断信息。 */
    @Test fun retryAfterIsBoundedAndLoginPreservesSafeDiagnostics() = server { s, base ->
        s.createContext("/api/v1/auth/login") {
            it.responseHeaders.add("Retry-After", "120")
            it.responseHeaders.add("X-Request-Id", "login-rate-request")
            it.reply(429, """{"code":"RATE_LIMITED","message":"SECRET backend details"}""")
        }
        val auth = RemoteAuthCore(HttpApiTransport(base), MemoryStore(), Offline())
        try { auth.login(LoginRequest("fixture", "fake-password")); fail() }
        catch (e: AuthException) {
            assertEquals(429, e.status); assertEquals("login-rate-request", e.requestId)
            assertEquals(120L, e.retryAfterSeconds); assertFalse(e.toString().contains("SECRET"))
        }
        val values = listOf("0" to 0L, "999999999" to 86400L, "-1" to null, "1.5" to null, "later" to null, "999999999999999999999999" to null)
        for ((header, expected) in values) {
            s.createContext("/api/v1/rate") { it.responseHeaders.add("Retry-After", header); it.reply(429, "{\"code\":\"RATE_LIMITED\"}") }
            try { HttpApiTransport(base).request("GET", "/rate"); fail() }
            catch (e: BackendException) { assertEquals(expected, e.retryAfterSeconds) }
        }
    }

    /** 验证无可读正文的登录鉴权失败仍映射为凭据错误并保留请求标识。 */
    @Test fun login401WithoutReadableBodyStillMapsInvalidCredentialsWithRequestId() = server { s, base ->
        s.createContext("/api/v1/auth/login") {
            it.responseHeaders.add("X-Request-Id", "invalid-login-request")
            it.reply(401)
        }
        val auth = RemoteAuthCore(HttpApiTransport(base), MemoryStore(), Offline())
        try { auth.login(LoginRequest("fixture", "fake-password")); fail() }
        catch (e: AuthException) {
            assertEquals(AuthErrorCode.INVALID_CREDENTIALS, e.code)
            assertEquals(401, e.status); assertEquals("invalid-login-request", e.requestId)
        }
    }

    /** 验证刷新响应丢失后要求重新登录，保留采集会话且不重放旧令牌。 */
    @Test fun lostRefreshResponseRequiresLoginWithoutLosingCaptureSessionOrReplayingOldToken() = server { s, base ->
        val refreshes = AtomicInteger()
        val store = MemoryStore()
        s.createContext("/api/v1/auth/login") { it.reply(200, tokens("old", "r1", 0)) }
        s.createContext("/api/v1/auth/refresh") {
            assertTrue("发送轮换前必须落盘不确定标记，防止进程中断后重放", store.value!!.refreshUncertain)
            refreshes.incrementAndGet()
            // 模拟服务端已消费刷新令牌，但响应在网络中断时丢失。
            it.responseBody.close()
        }
        val offline = Offline(); val auth = RemoteAuthCore(HttpApiTransport(base), store, offline)
        auth.login(LoginRequest("fixture", "fake-password"))
        val before = auth.session.value
        try { auth.refreshSession(); fail() } catch (e: BackendException) { assertEquals("NETWORK_UNAVAILABLE", e.code) }
        assertEquals(before, auth.session.value); assertTrue(auth.requiresLogin)
        assertTrue(store.value!!.refreshUncertain)
        val restored = RemoteAuthCore(HttpApiTransport(base), store, offline)
        assertEquals(before, restored.session.value); assertTrue(restored.requiresLogin)
        repeat(3) {
            try { restored.request("GET", "/protected"); fail() } catch (e: BackendException) { assertEquals("SESSION_EXPIRED", e.code) }
        }
        assertEquals(1, refreshes.get())
        restored.login(LoginRequest("fixture", "fake-password"))
        assertFalse(restored.requiresLogin)
    }

    /** 验证绑定旧会话的执行器不能借用替换会话访问接口或签名对象。 */
    @Test fun sessionBoundExecutorCannotBorrowReplacementSessionForApiOrSignedObjects() = server { s, base ->
        val writes = AtomicInteger()
        s.createContext("/api/v1/auth/login") { it.reply(200, tokens("access", "refresh")) }
        s.createContext("/api/v1/auth/logout") { it.reply(204) }
        s.createContext("/api/v1/write") { writes.incrementAndGet(); it.reply(204) }
        s.createContext("/objects/write") { writes.incrementAndGet(); it.reply(204) }
        val auth = RemoteAuthCore(HttpApiTransport(base), MemoryStore(), Offline())
        auth.login(LoginRequest("fixture", "fake-password"))
        val bound = auth.boundToSession(auth.session.value!!.sessionId)
        auth.logout(); auth.login(LoginRequest("fixture", "fake-password"))
        val source = File.createTempFile("bound-session", ".bin").apply { writeBytes(byteArrayOf(1)) }
        val target = File(source.parentFile, "${source.name}.download")
        try {
            for (authorized in listOf(true, false)) {
                try { bound.request("POST", "/write", authorized = authorized); fail() }
                catch (e: BackendException) { assertEquals("SESSION_EXPIRED", e.code) }
            }
            try { bound.putSigned(base.substringBefore("/api/v1") + "/objects/write", emptyMap(), source); fail() }
            catch (e: BackendException) { assertEquals("SESSION_EXPIRED", e.code) }
            try { bound.downloadSigned(base.substringBefore("/api/v1") + "/objects/write", target); fail() }
            catch (e: BackendException) { assertEquals("SESSION_EXPIRED", e.code) }
            assertEquals(0, writes.get()); assertFalse(target.exists())
        } finally { source.delete(); target.delete() }
    }

    /** 验证轮换令牌落盘失败后保留日志，且不再次使用已消耗刷新令牌。 */
    @Test fun rotatedPairSaveFailureRetainsJournalAndNeverReplaysConsumedRefreshToken() = server { s, base ->
        val refreshes = AtomicInteger()
        val backing = MemoryStore()
        val store = object : RemoteCredentialStore {
            /** 读取底层凭据，保持故障注入前后的真实恢复状态。 */
            override fun load() = backing.load()
            /** 对轮换后的保存注入故障，检验持久化日志保护机制。 */
            override fun save(credentials: RemoteCredentials?) {
                if (credentials?.accessToken == "new") throw java.io.IOException("disk failure")
                backing.save(credentials)
            }
        }
        s.createContext("/api/v1/auth/login") { it.reply(200, tokens("old", "r1", 0)) }
        s.createContext("/api/v1/auth/refresh") { refreshes.incrementAndGet(); it.reply(200, tokens("new", "r2")) }
        val auth = RemoteAuthCore(HttpApiTransport(base), store, Offline())
        auth.login(LoginRequest("fixture", "fake-password"))
        val before = auth.session.value
        try { auth.refreshSession(); fail() } catch (_: java.io.IOException) { }
        assertEquals(before, auth.session.value); assertTrue(auth.requiresLogin); assertTrue(backing.value!!.refreshUncertain)
        val restored = RemoteAuthCore(HttpApiTransport(base), store, Offline())
        try { restored.refreshSession(); fail() } catch (e: BackendException) { assertEquals("SESSION_EXPIRED", e.code) }
        assertEquals(1, refreshes.get()); assertEquals(before, restored.session.value)
    }

    private class MemoryStore : RemoteCredentialStore {
        @Volatile var value: RemoteCredentials? = null
        /** 读取内存凭据，为网络集成测试提供最小存储替身。 */
        override fun load() = value
        /** 更新内存凭据，供令牌轮换和退出断言使用。 */
        override fun save(credentials: RemoteCredentials?) { value = credentials }
    }
    private class Offline : AuthRepository {
        override val offlineMode = true
        override val session = MutableStateFlow<AuthSession?>(null)
        /** 将替身登录导向离线访客，构造禁止联网的会话。 */
        override suspend fun login(request: LoginRequest) = continueOffline()
        /** 发布离线访客会话，验证远端访问受身份边界约束。 */
        override suspend fun continueOffline() { session.value = AuthSession("offline", AccountProfile("offline", "guest", "访客", AccountRole.GUEST), true, 0) }
        /** 清空替身会话，模拟退出后无可用身份。 */
        override suspend fun logout() { session.value = null }
        /** 将离线刷新设为空操作，避免替身引入网络行为。 */
        override suspend fun refreshSession() = Unit
    }
}

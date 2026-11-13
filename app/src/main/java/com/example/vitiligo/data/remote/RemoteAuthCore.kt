package com.example.vitiligo.data.remote

import com.example.vitiligo.domain.auth.*
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.UUID

/** 令牌及资料作为一个加密记录保存；禁止输出秘密字段。 */
class RemoteCredentials(val accessToken: String, val refreshToken: String, val expiresAt: Long, val session: AuthSession,
    val refreshUncertain: Boolean = false) {
    /** 提供隐藏令牌的诊断文本，避免日志泄露凭据。 */
    override fun toString() = "RemoteCredentials(<redacted>)"
}

/** Android 端实现加密存储，JVM 测试使用内存存储，不依赖平台桩。 */
interface RemoteCredentialStore {
    /** 恢复此服务器已保存的加密凭据，无记录时返回空值。 */
    fun load(): RemoteCredentials?
    /** 整体保存或清除令牌与会话资料，保持凭据记录一致。 */
    fun save(credentials: RemoteCredentials?)
}

/** 会话核心：刷新单飞、轮换比较、会话代际隔离以及落盘后发布。 */
class RemoteAuthCore(private val transport: HttpApiTransport,
    private val store: RemoteCredentialStore, private val offline: AuthRepository,
    private val onPublished: (AuthSession?) -> Unit = {}) : AuthRepository, ApiExecutor {
    private val stateLock = Mutex()
    private val refreshLock = Mutex()
    private var generation = 0L
    private var refreshJournal: Pair<Long, String>? = null
    @Volatile private var credentials = store.load()
    private val mutable = MutableStateFlow(credentials?.session ?: offline.session.value?.takeIf { it.offline })
    override val session = mutable.asStateFlow()
    override val offlineMode = false
    /** 轮换响应丢失后保留采集工作区，但必须重新登录，禁止重放旧刷新令牌。 */
    val requiresLogin: Boolean get() = credentials?.refreshUncertain == true

    /** 将工作区身份校验与凭据/代际快照合并，旧工作区永远不能借用新账号令牌。 */
    fun boundToSession(expectedSessionId: String): ApiExecutor {
        require(expectedSessionId.isNotBlank()) { "工作区会话无效" }
        return object : ApiExecutor {
            /** 执行业务请求，并通过会话检查隔离不同身份。 */
            override suspend fun request(method: String, path: String, body: JsonElement?, idempotencyKey: String?, etag: String?, authorized: Boolean) =
                requestForSession(method, path, body, idempotencyKey, etag, authorized, expectedSessionId)
            /** 在上传前后检查会话代际，拒绝已切换身份的操作结果。 */
            override suspend fun putSigned(url: String, headers: Map<String, String>, file: File) {
                val (_, ticket) = snapshot(expectedSessionId); transport.putSigned(url, headers, file); verify(ticket)
            }
            /** 在下载前后检查会话代际，拒绝已切换身份的操作结果。 */
            override suspend fun downloadSigned(url: String, destination: File) {
                val (_, ticket) = snapshot(expectedSessionId); transport.downloadSigned(url, destination); verify(ticket)
            }
        }
    }

    /** 验证输入并请求真实认证，将凭据落盘后发布会话。 */
    override suspend fun login(request: LoginRequest) {
        if (request.account.trim().isEmpty() || request.account.trim().length > 128 || request.password.isBlank())
            throw AuthException(AuthErrorCode.INVALID_CREDENTIALS, "请输入账号和真实登录密码")
        val ticket = stateLock.withLock {
            check(credentials == null || requiresLogin) { "请先退出当前线上账号" }
            ++generation
        }
        val body = JsonObject().apply {
            addProperty("account", request.account.trim()); addProperty("password", request.password)
            // requestedRole 为可选提示；认证身份和权限均以服务端返回的资料为准。
        }
        val response = try { transport.request("POST", "/auth/login", body) }
        catch (e: BackendException) { throw authError(e) }
        val next = parseTokens(response.body)
        stateLock.withLock {
            if (ticket != generation) throw BackendException(401, "SESSION_EXPIRED")
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable + Dispatchers.IO) {
                // 离线摘要不含在线凭据；后续启动优先读取已持久化的在线记录。
                offline.logout()
                persist(next)
            }
        }
    }

    /** 清除线上凭据并发布本机离线会话。 */
    override suspend fun continueOffline() {
        stateLock.withLock {
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable + Dispatchers.IO) {
                persist(null); generation++
                offline.continueOffline(); mutable.value = offline.session.value; onPublished(mutable.value)
            }
        }
    }

    /** 先清除本机身份和凭据，再尽力通知服务端退出。 */
    override suspend fun logout() {
        val previous = stateLock.withLock {
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable + Dispatchers.IO) {
                val old = credentials
                persist(null); generation++; offline.logout()
                old
            }
        }
        // 先完成本机退出；后端不可达时仍保证身份与凭据已清除。
        if (previous != null) try {
            transport.request("POST", "/auth/logout", JsonObject().apply { addProperty("refreshToken", previous.refreshToken) }, accessToken = previous.accessToken)
        } catch (e: CancellationException) { throw e }
        catch (_: BackendException) { }
    }

    /** 重读服务端账号资料，保持当前会话身份。 */
    override suspend fun refreshSession() = reloadProfile()

    /** 从服务端重读资料；有效令牌不会强制轮换，不更换会话 ID 或代际。 */
    suspend fun reloadProfile() {
        val (original, ticket) = snapshot()
        // 资料更新后显式刷新 /auth/me；令牌仅在到期或收到会话过期时轮换。
        val response = authenticatedRequest("GET", "/auth/me", null, null, null, original, ticket)
        val profile = parseProfile(response.body)
        stateLock.withLock {
            val latest = credentials
            if (generation != ticket || latest == null || latest.refreshUncertain) throw BackendException(401, "SESSION_EXPIRED")
            if (profile.id != original.session.profile.id || profile.id != latest.session.profile.id)
                throw BackendException(200, "INVALID_RESPONSE")
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable + Dispatchers.IO) {
                // 保留同时完成轮换的最新双令牌及会话 ID；落盘成功后才发布新资料。
                persist(RemoteCredentials(latest.accessToken, latest.refreshToken, latest.expiresAt, latest.session.copy(profile = profile)))
            }
        }
    }

    /** 执行业务请求，并通过会话检查隔离不同身份。 */
    override suspend fun request(method: String, path: String, body: JsonElement?, idempotencyKey: String?, etag: String?, authorized: Boolean): ApiResponse =
        requestForSession(method, path, body, idempotencyKey, etag, authorized, null)

    /** 复制请求正文并核对工作区身份，再选择认证或公开请求流程。 */
    private suspend fun requestForSession(method: String, path: String, body: JsonElement?, idempotencyKey: String?,
        etag: String?, authorized: Boolean, expectedSessionId: String?): ApiResponse {
        val payload: JsonElement? = body?.deepCopy()
        if (mutable.value?.offline == true) throw BackendException(0, "OFFLINE_SESSION")
        if (!authorized) {
            val ticket = expectedSessionId?.let { snapshot(it).second }
            val response = transport.request(method, path, payload, idempotencyKey, etag)
            if (ticket != null) verify(ticket)
            return response
        }
        val (original, ticket) = snapshot(expectedSessionId)
        return authenticatedRequest(method, path, payload, idempotencyKey, etag, original, ticket)
    }

    /** 按需轮换令牌，仅在会话过期时用相同请求重试一次。 */
    private suspend fun authenticatedRequest(method: String, path: String, payload: JsonElement?,
        idempotencyKey: String?, etag: String?, original: RemoteCredentials, ticket: Long): ApiResponse {
        val active = if (original.expiresAt <= System.currentTimeMillis() + 30_000) rotate(original, ticket) else original
        verify(ticket)
        try {
            val result = transport.request(method, path, payload, idempotencyKey, etag, active.accessToken)
            verify(ticket)
            return result
        } catch (e: BackendException) {
            if (e.status != 401 || e.code != "SESSION_EXPIRED") throw e
        }
        val refreshed = rotate(active, ticket)
        verify(ticket)
        // 只有 SESSION_EXPIRED 允许重试一次，正文、幂等键及 ETag 保持不变。
        val result = transport.request(method, path, payload, idempotencyKey, etag, refreshed.accessToken)
        verify(ticket)
        return result
    }

    /** 在上传前后检查会话代际，拒绝已切换身份的操作结果。 */
    override suspend fun putSigned(url: String, headers: Map<String, String>, file: File) {
        val (_, ticket) = snapshot(); transport.putSigned(url, headers, file); verify(ticket)
    }
    /** 在下载前后检查会话代际，拒绝已切换身份的操作结果。 */
    override suspend fun downloadSigned(url: String, destination: File) {
        val (_, ticket) = snapshot(); transport.downloadSigned(url, destination); verify(ticket)
    }

    /** 在锁内取得有效凭据与代际，拒绝离线或不确定的认证状态。 */
    private suspend fun snapshot(expectedSessionId: String? = null): Pair<RemoteCredentials, Long> = stateLock.withLock {
        if (mutable.value?.offline == true) throw BackendException(0, "OFFLINE_SESSION")
        val active = credentials ?: throw BackendException(401, "SESSION_EXPIRED")
        if (expectedSessionId != null && active.session.sessionId != expectedSessionId) throw BackendException(401, "SESSION_EXPIRED")
        if (active.refreshUncertain) throw BackendException(401, "SESSION_EXPIRED")
        Pair(active, generation)
    }
    /** 核对操作所属代际，阻止旧会话结果进入当前身份。 */
    private suspend fun verify(ticket: Long) = stateLock.withLock {
        if (ticket != generation || credentials == null || requiresLogin) throw BackendException(401, "SESSION_EXPIRED")
    }
    /** 串行轮换刷新令牌，并用持久化恢复标记避免重放旧令牌。 */
    private suspend fun rotate(failed: RemoteCredentials, ticket: Long): RemoteCredentials = refreshLock.withLock {
        val current = stateLock.withLock {
            if (ticket != generation) throw BackendException(401, "SESSION_EXPIRED")
            (credentials ?: throw BackendException(401, "SESSION_EXPIRED")).also {
                if (it.refreshUncertain) throw BackendException(401, "SESSION_EXPIRED")
            }
        }
        // 并发失败请求发现令牌已换新时，直接复用，不能重放旧刷新令牌。
        if (current.accessToken != failed.accessToken) return@withLock current
        // 从发出轮换到持久化是不可拆分步骤；取消调用者不能遗失已轮换凭据。
        withContext(NonCancellable + Dispatchers.IO) {
            stateLock.withLock {
                if (generation != ticket || credentials?.refreshToken != current.refreshToken) throw BackendException(401, "SESSION_EXPIRED")
                // 先写恢复标记：即使进程在服务端轮换后被终止，启动也不会重放旧令牌。
                store.save(uncertain(credentials!!))
                refreshJournal = ticket to current.refreshToken
            }
            val next = try {
                parseTokens(transport.request("POST", "/auth/refresh", JsonObject().apply { addProperty("refreshToken", current.refreshToken) }).body, current.session)
            } catch (e: BackendException) {
                // 刷新入口的 401 已明确拒绝凭据；桌面 JDK 流式 POST 可能不提供错误正文。
                if (e.status == 401 || e.status == 403 && e.code == "ACCOUNT_DISABLED") {
                    stateLock.withLock {
                        if (generation == ticket && credentials?.refreshToken == current.refreshToken) { finishRotation(null, ticket); generation++ }
                    }
                } else if (e.status <= 0 || e.status in 200..299 || e.status >= 500) {
                    // 不知道服务端是否已轮换，不能再次提交旧令牌。状态与资料一起加密持久化。
                    stateLock.withLock {
                        val latest = credentials
                        if (generation == ticket && latest?.refreshToken == current.refreshToken) {
                            finishRotation(uncertain(latest), ticket)
                        }
                    }
                } else {
                    // 收到确定拒绝请求的响应（例如 429）才恢复可重试凭据。
                    stateLock.withLock {
                        if (generation == ticket && credentials?.refreshToken == current.refreshToken) finishRotation(credentials, ticket)
                    }
                }
                throw e
            }
            stateLock.withLock {
                if (generation != ticket || credentials?.refreshToken != current.refreshToken) throw BackendException(401, "SESSION_EXPIRED")
                finishRotation(next, ticket)
                next
            }
        }
    }

    /** 先保存凭据及必要的恢复标记，再发布内存会话。 */
    private fun persist(next: RemoteCredentials?) {
        val journal = refreshJournal
        // 并发资料落盘不能擦除正在进行的轮换恢复标记。
        val durable = if (next != null && journal?.first == generation && journal.second == next.refreshToken) uncertain(next) else next
        store.save(durable)
        credentials = next
        mutable.value = next?.session
        onPublished(mutable.value)
    }

    /** 复制凭据并标记刷新结果未知，阻止再次使用旧刷新令牌。 */
    private fun uncertain(value: RemoteCredentials) = RemoteCredentials(value.accessToken, value.refreshToken,
        value.expiresAt, value.session, refreshUncertain = true)

    /** 已有恢复标记保障磁盘状态；后续写盘失败时内存也必须禁止重放旧令牌。 */
    private fun finishRotation(next: RemoteCredentials?, ticket: Long) {
        if (refreshJournal?.first == ticket) refreshJournal = null
        try { persist(next) }
        catch (e: java.io.IOException) {
            credentials = credentials?.let { uncertain(it) }
            onPublished(mutable.value)
            throw e
        }
    }

    /** 校验令牌响应及身份一致性，保留既有会话的稳定标识。 */
    private fun parseTokens(element: JsonElement?, previous: AuthSession? = null): RemoteCredentials = try {
        val json = element!!.asJsonObject
        val profile = parseProfile(json["profile"])
        require(previous == null || previous.profile.id == profile.id)
        val session = AuthSession(previous?.sessionId ?: UUID.randomUUID().toString(), profile, false, previous?.createdAt ?: System.currentTimeMillis())
        val expires = json["expiresAt"].asLong.also { require(it >= 0) }
        RemoteCredentials(string(json, "accessToken"), string(json, "refreshToken"), expires, session)
    } catch (_: RuntimeException) { throw BackendException(200, "INVALID_RESPONSE") }

    /** /auth/me 与令牌响应复用同一资料白名单，避免服务端异常角色改变本机权限。 */
    private fun parseProfile(element: JsonElement?): AccountProfile = try {
        val p = element!!.asJsonObject
        val role = when (string(p, "role")) {
            "PATIENT" -> AccountRole.PATIENT
            "HOSPITAL_STAFF" -> AccountRole.HOSPITAL_STAFF
            else -> throw IllegalArgumentException("Unsupported online role")
        }
        require(p.has("organizationId") && p["organizationId"].isJsonNull)
        AccountProfile(string(p, "id"), string(p, "account"), string(p, "displayName"), role,
            permissions = p.getAsJsonArray("permissions").map { require(it.isJsonPrimitive && it.asJsonPrimitive.isString); it.asString }.toSet())
    } catch (_: RuntimeException) { throw BackendException(200, "INVALID_RESPONSE") }

    /** 提取必填非空字符串，拒绝类型错误或缺失的响应字段。 */
    private fun string(obj: JsonObject, key: String): String {
        val value = obj[key]
        require(value != null && value.isJsonPrimitive && value.asJsonPrimitive.isString && value.asString.isNotBlank())
        return value.asString
    }

    /** 把后端认证故障转换为界面可用的稳定错误码和安全提示。 */
    private fun authError(e: BackendException): AuthException {
        val code = when {
            e.code == "ACCOUNT_DISABLED" -> AuthErrorCode.ACCOUNT_DISABLED
            e.code == "SESSION_EXPIRED" -> AuthErrorCode.SESSION_EXPIRED
            e.code == "INVALID_CREDENTIALS" || e.status == 401 -> AuthErrorCode.INVALID_CREDENTIALS
            e.code == "NETWORK_UNAVAILABLE" -> AuthErrorCode.NETWORK_UNAVAILABLE
            else -> AuthErrorCode.SERVER_ERROR
        }
        val message = if (code == AuthErrorCode.INVALID_CREDENTIALS) "账号或密码错误" else e.message ?: "登录失败，请重试"
        return AuthException(code, message, requestId = e.requestId,
            status = e.status, retryAfterSeconds = e.retryAfterSeconds)
    }
}

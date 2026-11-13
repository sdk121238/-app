package com.example.vitiligo.data.remote

import android.content.Context
import com.example.vitiligo.BuildConfig
import com.example.vitiligo.domain.auth.*
import com.google.gson.JsonElement
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/** 在线认证与离线采集入口；只公开无秘密会话，工作区由上层按身份及服务器选择。 */
class ConnectedAuthRepository(context: Context, private val offline: AuthRepository,
    private val settings: BackendSettings) : AuthRepository, ApiExecutor {
    private val applicationContext = context.applicationContext
    private val mutable = MutableStateFlow<AuthSession?>(null)
    private val reauthentication = MutableStateFlow<String?>(null)
    override val session = mutable.asStateFlow()
    internal val reauthenticationSessionId = reauthentication.asStateFlow()
    override val offlineMode = false
    private var coreBase = settings.baseUrl
    private var core: RemoteAuthCore = create(coreBase).also { publish(it.session.value, it.requiresLogin) }
    init { settings.registerGuard { mutable.value != null } }
    /** 网络轮换结果不明时提示重新登录，原采集会话仍可供本地工作区使用。 */
    val requiresLogin: Boolean get() = core.requiresLogin
    /** 工作区直接使用此执行器，不再依赖调用前后分离的身份检查。 */
    fun boundToSession(expectedSessionId: String): ApiExecutor = object : ApiExecutor {
        /** 通过当前服务器的认证核心执行请求，保留调用方的版本和幂等条件。 */
        override suspend fun request(method: String, path: String, body: JsonElement?, idempotencyKey: String?, etag: String?, authorized: Boolean) =
            operation { it.boundToSession(expectedSessionId).request(method, path, body, idempotencyKey, etag, authorized) }
        /** 通过选定的认证核心执行签名文件上传。 */
        override suspend fun putSigned(url: String, headers: Map<String, String>, file: File) =
            operation { it.boundToSession(expectedSessionId).putSigned(url, headers, file) }
        /** 通过选定的认证核心执行签名文件下载。 */
        override suspend fun downloadSigned(url: String, destination: File) =
            operation { it.boundToSession(expectedSessionId).downloadSigned(url, destination) }
    }
    /** 为指定服务器组合传输层、加密凭据和会话发布回调。 */
    private fun create(base: String): RemoteAuthCore = RemoteAuthCore(HttpApiTransport(base, allowHttp = BuildConfig.DEBUG),
        EncryptedCredentialStore(applicationContext, base), offline) { publish(it, core.requiresLogin) }

    private fun publish(session: AuthSession?, requiresLogin: Boolean) {
        reauthentication.value = session?.sessionId?.takeIf { requiresLogin }
        mutable.value = session
    }
    /** 固定操作期间的服务器与认证核心，并在结束时释放切换限制。 */
    private suspend fun <T> operation(block: suspend (RemoteAuthCore) -> T): T {
        val base = settings.begin()
        try {
            val selected = synchronized(settings.lock) {
                if (base != coreBase) {
                    core = create(base)
                    coreBase = base
                    publish(core.session.value, core.requiresLogin)
                }
                core
            }
            return block(selected)
        } finally { settings.end() }
    }
    /** 使用当前服务器的认证核心完成账号登录。 */
    override suspend fun login(request: LoginRequest) = operation { it.login(request) }
    /** 通过认证核心切换为本机离线身份。 */
    override suspend fun continueOffline() = operation { it.continueOffline() }
    /** 通过认证核心清除会话并执行退出流程。 */
    override suspend fun logout() = operation { it.logout() }
    /** 通过认证核心更新当前账号的会话资料。 */
    override suspend fun refreshSession() = operation { it.refreshSession() }
    /** 资料 PATCH 成功后刷新加密摘要；保持当前工作区使用的会话 ID。 */
    suspend fun reloadProfile() = operation { it.reloadProfile() }
    /** 通过当前服务器的认证核心执行请求，保留调用方的版本和幂等条件。 */
    override suspend fun request(method: String, path: String, body: JsonElement?, idempotencyKey: String?, etag: String?, authorized: Boolean) =
        operation { it.request(method, path, body, idempotencyKey, etag, authorized) }
    /** 通过选定的认证核心执行签名文件上传。 */
    override suspend fun putSigned(url: String, headers: Map<String, String>, file: File) = operation { it.putSigned(url, headers, file) }
    /** 通过选定的认证核心执行签名文件下载。 */
    override suspend fun downloadSigned(url: String, destination: File) = operation { it.downloadSigned(url, destination) }
}

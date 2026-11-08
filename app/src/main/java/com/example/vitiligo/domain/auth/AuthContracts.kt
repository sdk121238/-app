package com.example.vitiligo.domain.auth

import kotlinx.coroutines.flow.StateFlow

/** 客户端共用身份枚举；离线选择为展示提示，线上必须以服务端返回值为准。 */
enum class AccountRole { PATIENT, HOSPITAL_STAFF, GUEST }
data class AccountProfile(val id: String, val account: String, val displayName: String,
    val role: AccountRole, val organizationId: String? = null, val permissions: Set<String> = emptySet())
/** 可供 UI 展示的会话，不包含密码或令牌；离线身份不代表认证成功。 */
data class AuthSession(val sessionId: String, val profile: AccountProfile, val offline: Boolean, val createdAt: Long)

/** 密码仅存在于本次调用内存中，诊断输出必须隐藏；请求角色只作提示，不能授予权限。 */
class LoginRequest(val account: String, val password: String = "", val requestedRole: AccountRole = AccountRole.PATIENT) {
    /** 生成隐藏账号秘密或令牌的诊断文本。 */
    override fun toString() = "LoginRequest(account=<hidden>, password=<redacted>, requestedRole=$requestedRole)"
}

/** UI 唯一依赖的认证入口；后端接入时替换实现，不修改患者/采集数据库模型。 */
interface AuthRepository {
    val offlineMode: Boolean
    val session: StateFlow<AuthSession?>
    /** 根据输入建立会话，身份验证方式由具体仓库实现决定。 */
    suspend fun login(request: LoginRequest)
    /** 进入本机离线会话，不授予线上认证权限。 */
    suspend fun continueOffline()
    /** 结束当前会话并清除对应的本地身份摘要。 */
    suspend fun logout()
    /** 更新当前会话信息，具体刷新方式由实现负责。 */
    suspend fun refreshSession()
}

/** 仅存当前离线会话摘要。线上令牌不得写入这个存储。 */
interface OfflineSessionStore {
    /** 读取本机离线会话摘要，无有效记录时返回空值。 */
    fun load(): AuthSession?
    /** 保存离线会话摘要，传入空值时清除记录。 */
    suspend fun save(session: AuthSession?)
}

/** 后端 HTTPS 适配器需要实现的协议，当前没有网络请求或虚构服务器。 */
interface AuthenticationApi {
    /** 向认证服务提交登录请求，取得资料与双令牌。 */
    suspend fun login(request: LoginRequest): AuthenticationResponse
    /** 用刷新令牌换取新的认证响应。 */
    suspend fun refresh(refreshToken: String): AuthenticationResponse
    /** 使用访问与刷新令牌通知服务端结束会话。 */
    suspend fun logout(accessToken: String, refreshToken: String)
    /** 用访问令牌读取当前账号的服务端资料。 */
    suspend fun me(accessToken: String): AccountProfile
}
class AuthenticationResponse(val profile: AccountProfile, val accessToken: String,
    val refreshToken: String, val expiresAt: Long) {
    /** 生成隐藏账号秘密或令牌的诊断文本。 */
    override fun toString() = "AuthenticationResponse(tokens=<redacted>, expiresAt=$expiresAt)"
}
/** 实现端把 HTTP/网络错误映射为稳定业务码；不要将响应原文或秘密暴露到 UI。 */
enum class AuthErrorCode { INVALID_CREDENTIALS, ACCOUNT_DISABLED, SESSION_EXPIRED, NETWORK_UNAVAILABLE, SERVER_ERROR }
class AuthException(val code: AuthErrorCode, message: String, val requestId: String? = null,
    val status: Int? = null, val retryAfterSeconds: Long? = null) : Exception(message)

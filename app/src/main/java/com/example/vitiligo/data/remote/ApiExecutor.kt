package com.example.vitiligo.data.remote

import com.google.gson.JsonElement
import java.io.File

/** 直接返回后端资源；204 的正文为空，资源版本保留服务端引号。 */
data class ApiResponse(val body: JsonElement?, val etag: String? = null)

/** 仅公开稳定错误码及追踪号，绝不把服务端正文拼入异常。 */
class BackendException(val status: Int, val code: String, val requestId: String? = null,
    val retryAfterSeconds: Long? = null) : Exception(
    when (code) {
        "INVALID_CREDENTIALS" -> "账号或密码错误"
        "ACCOUNT_DISABLED" -> "账号已停用"
        "SESSION_EXPIRED" -> "登录已过期，请重新登录"
        "OFFLINE_SESSION" -> "离线身份无法访问服务器"
        "NETWORK_UNAVAILABLE" -> "网络暂不可用，请稍后重试"
        "REVISION_CONFLICT" -> "资料已更新，请刷新后重试"
        "FORBIDDEN" -> "无法执行此操作"
        "NOT_FOUND" -> "记录不存在或无法访问"
        "FILE_TOO_LARGE" -> "文件超过允许大小"
        "VALIDATION_ERROR" -> "请检查填写的内容"
        "RATE_LIMITED" -> "操作频繁，请稍后重试"
        else -> "请求未完成，请稍后重试"
    }
)

/** 业务路由与签名对象传输的共用入口；具体 DTO 白名单由业务服务负责。 */
interface ApiExecutor {
    /** 发送业务 API 请求，可附带认证、幂等键和资源版本条件。 */
    suspend fun request(method: String, path: String, body: JsonElement? = null,
        idempotencyKey: String? = null, etag: String? = null, authorized: Boolean = true): ApiResponse
    /** 按签名地址和指定请求头上传文件字节。 */
    suspend fun putSigned(url: String, headers: Map<String, String>, file: File)
    /** 按签名地址将文件下载到指定本地位置。 */
    suspend fun downloadSigned(url: String, destination: File)
}

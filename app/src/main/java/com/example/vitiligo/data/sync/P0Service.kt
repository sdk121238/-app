package com.example.vitiligo.data.sync

import com.example.vitiligo.data.remote.ApiExecutor
import com.example.vitiligo.data.remote.ApiResponse
import com.google.gson.JsonObject
import java.net.URLEncoder

/** P0 路由及 API 1.1 医生目录。路径相对 /api/v1；传输层负责 PATCH 媒体类型。 */
class P0Service(private val api: ApiExecutor) {
    /** 读取业务资源并要求响应正文为 JSON 对象。 */
    suspend fun get(path: String): JsonObject = objectBody(api.request("GET", path))

    /** 原样保留响应 ETag 和 204 空正文，供同步层持久化版本与幂等请求。 */
    suspend fun command(method: String, path: String, body: JsonObject? = null,
        key: String? = null, etag: String? = null): ApiResponse =
        api.request(method, path, body, key, etag)

    /** 向公开登录入口提交凭据并读取认证结果。 */
    suspend fun login(body: JsonObject): JsonObject =
        objectBody(api.request("POST", "/auth/login", body, authorized = false))
    /** 向公开刷新入口提交刷新凭据并读取新令牌。 */
    suspend fun refresh(body: JsonObject): JsonObject =
        objectBody(api.request("POST", "/auth/refresh", body, authorized = false))
    /** 通知服务端结束刷新凭据对应的会话。 */
    suspend fun logout(body: JsonObject): ApiResponse = command("POST", "/auth/logout", body)
    /** 获取当前登录账号资料及响应版本信息。 */
    suspend fun me(): ApiResponse = api.request("GET", "/auth/me")
    /** 携带资源版本条件修改当前账号资料。 */
    suspend fun updateProfile(body: JsonObject, etag: String): ApiResponse =
        command("PATCH", "/users/me", body, etag = etag)
    /** 携带幂等键提交密码修改请求，便于安全重试。 */
    suspend fun changePassword(body: JsonObject, key: String): ApiResponse =
        command("POST", "/users/me/password", body, key)

    /** 查询有效医生目录；翻页时应保留搜索词和每页数量，游标按不透明字符串传递。 */
    suspend fun doctors(q: String? = null, limit: Int? = null, pageToken: String? = null): JsonObject =
        get(query("/doctors", "q" to q, "limit" to limit, "pageToken" to pageToken))

    /** scope=all/mine 仅筛选在线列表；个人快照与增量同步仍限定本人拥有的数据。 */
    suspend fun patients(q: String? = null, limit: Int? = null, pageToken: String? = null,
        scope: String? = null): JsonObject =
        get(query("/patients", "q" to q, "limit" to limit, "pageToken" to pageToken, "scope" to scope))
    /** 携带幂等键创建患者，避免重试产生重复档案。 */
    suspend fun createPatient(body: JsonObject, key: String): JsonObject =
        objectBody(command("POST", "/patients", body, key))
    /** 编码患者标识后读取单份远端档案。 */
    suspend fun patient(id: String): JsonObject = get("/patients/${encode(id)}")
    /** 携带资源版本条件提交患者字段补丁。 */
    suspend fun updatePatient(id: String, body: JsonObject, etag: String): ApiResponse =
        command("PATCH", "/patients/${encode(id)}", body, etag = etag)
    /** 仅在资源版本匹配时删除远端患者。 */
    suspend fun deletePatient(id: String, etag: String): ApiResponse =
        command("DELETE", "/patients/${encode(id)}", etag = etag)

    /** 分页读取指定患者的病灶列表。 */
    suspend fun lesions(patientId: String, limit: Int? = null, pageToken: String? = null): JsonObject =
        get(query("/patients/${encode(patientId)}/lesions", "limit" to limit, "pageToken" to pageToken))
    /** 携带幂等键创建归属于患者的病灶。 */
    suspend fun createLesion(body: JsonObject, key: String): JsonObject =
        objectBody(command("POST", "/lesions", body, key))
    /** 编码病灶标识后读取远端病灶详情。 */
    suspend fun lesion(id: String): JsonObject = get("/lesions/${encode(id)}")
    /** 携带资源版本条件修改远端病灶。 */
    suspend fun updateLesion(id: String, body: JsonObject, etag: String): ApiResponse =
        command("PATCH", "/lesions/${encode(id)}", body, etag = etag)
    /** 仅在资源版本匹配时删除远端病灶。 */
    suspend fun deleteLesion(id: String, etag: String): ApiResponse =
        command("DELETE", "/lesions/${encode(id)}", etag = etag)

    /** 按病灶和可选时间范围分页查询采集历史。 */
    suspend fun captures(lesionId: String, fromAt: Long? = null, toAt: Long? = null,
        limit: Int? = null, pageToken: String? = null): JsonObject =
        get(query("/lesions/${encode(lesionId)}/captures", "fromAt" to fromAt, "toAt" to toAt,
            "limit" to limit, "pageToken" to pageToken))
    /** 携带幂等键创建引用已上传图片的采集记录。 */
    suspend fun createCapture(body: JsonObject, key: String): JsonObject =
        objectBody(command("POST", "/captures", body, key))
    /** 编码采集标识后读取归档详情。 */
    suspend fun capture(id: String): JsonObject = get("/captures/${encode(id)}")
    /** 携带资源版本条件提交采集分析等字段补丁。 */
    suspend fun updateCapture(id: String, body: JsonObject, etag: String): ApiResponse =
        command("PATCH", "/captures/${encode(id)}", body, etag = etag)
    /** 仅在资源版本匹配时删除归档采集。 */
    suspend fun deleteCapture(id: String, etag: String): ApiResponse =
        command("DELETE", "/captures/${encode(id)}", etag = etag)

    /** 携带幂等键申请图片上传会话。 */
    suspend fun createUpload(body: JsonObject, key: String): JsonObject =
        objectBody(command("POST", "/file-uploads", body, key))
    /** 查询上传会话状态，支持中断后继续处理。 */
    suspend fun upload(id: String): JsonObject = get("/file-uploads/${encode(id)}")
    /** 为已有上传会话申请新的单文件上传签名。 */
    suspend fun renewUpload(id: String, key: String): JsonObject =
        objectBody(command("POST", "/file-uploads/${encode(id)}/sign-single", key = key))
    /** 携带幂等键确认文件上传完成并读取归档结果。 */
    suspend fun completeUpload(id: String, key: String): JsonObject =
        objectBody(command("POST", "/file-uploads/${encode(id)}/complete", JsonObject(), key))
    /** 通知服务器中止不再需要的上传会话。 */
    suspend fun abortUpload(id: String): ApiResponse = command("DELETE", "/file-uploads/${encode(id)}")
    /** 查询远端文件的归档状态和元信息。 */
    suspend fun file(id: String): JsonObject = get("/files/${encode(id)}")
    /** 为指定文件申请临时签名下载地址。 */
    suspend fun downloadUrl(fileId: String): JsonObject =
        objectBody(command("POST", "/files/${encode(fileId)}/download-url"))

    /** 携带幂等键提交离线数据导入请求。 */
    suspend fun createImport(body: JsonObject, key: String): JsonObject =
        objectBody(command("POST", "/offline-imports", body, key))
    /** 申请工作区完整同步快照，沿用幂等键避免重复创建。 */
    suspend fun createSnapshot(key: String): JsonObject =
        objectBody(command("POST", "/sync/snapshots", key = key))
    /** 按不透明分页标记读取快照内容。 */
    suspend fun snapshot(id: String, pageToken: String? = null): JsonObject =
        get(query("/sync/snapshots/${encode(id)}", "pageToken" to pageToken))
    /** 从已确认游标继续读取增量变更。 */
    suspend fun changes(cursor: String): JsonObject = get(query("/sync/changes", "cursor" to cursor))

    /** 查询服务器能力，供同步前检查图片等支持情况。 */
    suspend fun capabilities(): JsonObject = get("/system/capabilities")
    /** 通过公开健康入口检查服务器可用状态。 */
    suspend fun health(): JsonObject = objectBody(api.request("GET", "/system/health", authorized = false))
    /** 读取异步任务的执行状态。 */
    suspend fun job(id: String): JsonObject = get("/jobs/${encode(id)}")

    /** 确认响应包含 JSON 对象，避免业务层继续使用异常正文。 */
    private fun objectBody(response: ApiResponse): JsonObject {
        val body = response.body
        check(body != null && body.isJsonObject) { "后端响应应为 JSON 对象" }
        return body.asJsonObject
    }

    // 游标是不可解释的字符串：逐值编码一次，空格用 %20，不能把 + 当空格。
    /** 对路径或查询值编码一次，保留游标中的加号语义。 */
    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    /** 过滤空参数并逐项编码，生成分页和搜索请求地址。 */
    private fun query(path: String, vararg parameters: Pair<String, Any?>): String {
        val query = parameters.filter { it.second != null }
            .joinToString("&") { (name, value) -> "${encode(name)}=${encode(value.toString())}" }
        return if (query.isEmpty()) path else "$path?$query"
    }
}

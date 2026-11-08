package com.example.vitiligo.data.remote

import com.google.gson.JsonElement
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** 地址规范化独立于 Android，便于在本地 JVM 验证来源边界。 */
object BackendAddress {
    /** 校验协议、主机和路径边界，并生成可比较的服务器地址。 */
    fun normalize(value: String, allowHttp: Boolean): String {
        val uri = parse(value.trim())
        require(uri.scheme.equals("https", true) || allowHttp && uri.scheme.equals("http", true)) { "服务器地址必须使用 HTTPS（调试版本允许 HTTP）" }
        require(uri.host != null && uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null) { "服务器地址格式无效" }
        require(uri.port == -1 || uri.port in 1..65535) { "服务器端口无效" }
        require(!uri.rawPath.orEmpty().contains('%') && !uri.rawPath.orEmpty().contains('\\')) { "服务器路径无效" }
        require(uri.path.split('/').none { it == "." || it == ".." }) { "服务器路径无效" }
        return URI(uri.scheme.lowercase(), null, uri.host.lowercase(), uri.port, uri.path.trimEnd('/'), null, null).toASCIIString()
    }
    /** 解析 URI，将格式异常转换为可展示的地址错误。 */
    internal fun parse(value: String): URI = try { URI(value) } catch (_: Exception) { throw IllegalArgumentException("地址格式无效") }
}

/** 使用 Android 自带 HttpURLConnection；全部阻塞 I/O 放在 IO 调度器，禁止重定向。 */
class HttpApiTransport(
    baseUrl: String,
    private val allowHttp: Boolean = true,
    private val connectTimeoutMillis: Int = 15_000,
    private val readTimeoutMillis: Int = 30_000,
    private val maxDownloadBytes: Long = 104_857_600,
) {
    // 默认调试地址可以随离线启动恢复；真正发请求时仍按发布策略校验协议。
    val baseUrl: String = BackendAddress.normalize(baseUrl, allowHttp = true)

    /** 校验相对路径与请求头，发送 JSON 请求并限制响应大小。 */
    suspend fun request(method: String, path: String, body: JsonElement? = null,
        idempotencyKey: String? = null, etag: String? = null, accessToken: String? = null): ApiResponse = io {
        require(method in setOf("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD")) { "不支持的请求方法" }
        require(path.startsWith('/') && !path.startsWith("//") && !path.contains('\\')) { "必须使用 API 相对路径" }
        val relative = BackendAddress.parse(path)
        require(relative.scheme == null && relative.rawAuthority == null && relative.rawFragment == null) { "API 路径无效" }
        // 拒绝编码路径分隔符与目录穿越；查询参数可以使用正常 URL 编码。
        val decoded = relative.path
        require(decoded.split('/').none { it == "." || it == ".." } && !decoded.contains('\\') && !relative.rawPath.contains(Regex("%2f|%5c|%25", RegexOption.IGNORE_CASE))) { "API 路径无效" }
        idempotencyKey?.let { require(it.length in 1..128 && safeHeader(it)) { "幂等键无效" } }
        etag?.let { require(it.matches(Regex("\"[0-9]+\""))) { "资源版本必须保留双引号" } }
        accessToken?.let { require(safeHeader(it)) { "凭证无效" } }
        val connection = open(this.baseUrl + path)
        try {
            // Android libcore 原生支持 PATCH；不使用 POST 方法覆盖，也不反射私有字段。
            connection.requestMethod = method
            connection.setRequestProperty("Accept", "application/json")
            accessToken?.let { connection.setRequestProperty("Authorization", "Bearer $it") }
            idempotencyKey?.let { connection.setRequestProperty("Idempotency-Key", it) }
            etag?.let { connection.setRequestProperty("If-Match", it) }
            if (body != null) {
                val bytes = body.toString().toByteArray(Charsets.UTF_8)
                require(bytes.size <= 1_048_576) { "请求内容过大" }
                connection.setRequestProperty("Content-Type", if (method == "PATCH") "application/merge-patch+json" else "application/json")
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { it.write(bytes) }
            }
            currentCoroutineContext().ensureActive()
            val status = connection.responseCode
            if (status !in 200..299) throw error(connection, status)
            if (status == 204 || method == "HEAD") ApiResponse(null, connection.getHeaderField("ETag"))
            else {
                val bytes = connection.inputStream.use { readLimited(it, 8_388_608) }
                val json = if (bytes.isEmpty()) null else try { JsonParser.parseString(bytes.toString(Charsets.UTF_8)) }
                    catch (_: RuntimeException) { throw BackendException(status, "INVALID_RESPONSE", requestId(connection)) }
                ApiResponse(json, connection.getHeaderField("ETag"))
            }
        } finally { connection.disconnect() }
    }

    /** 校验签名请求头并流式上传文件，要求服务器返回成功状态。 */
    suspend fun putSigned(url: String, headers: Map<String, String>, file: File) = io {
        require(file.isFile && file.length() in 1..maxDownloadBytes) { "上传文件无效或过大" }
        headers.forEach { (name, value) ->
            require(name.matches(Regex("[A-Za-z0-9-]+")) && safeHeader(value)) { "签名请求头无效" }
            require(name.lowercase() !in setOf("authorization", "proxy-authorization", "cookie", "host", "content-length", "transfer-encoding", "connection")) { "签名请求不得携带认证或连接控制头" }
        }
        val c = open(url)
        try {
            c.requestMethod = "PUT"; c.doOutput = true
            headers.forEach { (key, value) -> c.setRequestProperty(key, value) }
            c.setFixedLengthStreamingMode(file.length())
            file.inputStream().use { source -> c.outputStream.use { out ->
                val buffer = ByteArray(64 * 1024)
                while (true) { currentCoroutineContext().ensureActive(); val n = source.read(buffer); if (n < 0) break; out.write(buffer, 0, n) }
            } }
            if (c.responseCode != 204) throw error(c, c.responseCode)
        } finally { c.disconnect() }
    }

    /** 限制下载大小并核对长度，完成后原子替换目标文件。 */
    suspend fun downloadSigned(url: String, destination: File) = io {
        val c = open(url)
        var temporary: File? = null
        try {
            c.requestMethod = "GET"
            if (c.responseCode != 200) throw error(c, c.responseCode)
            val length = c.getHeaderFieldLong("Content-Length", -1)
            if (length > maxDownloadBytes) throw BackendException(413, "FILE_TOO_LARGE")
            val parent = destination.absoluteFile.parentFile
            require(parent.isDirectory) { "下载目录不存在" }
            val temp = File.createTempFile("object-", ".part", parent); temporary = temp
            var size = 0L
            c.inputStream.use { input -> temp.outputStream().use { out ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buffer); if (n < 0) break
                    size += n
                    if (size > maxDownloadBytes) throw BackendException(413, "FILE_TOO_LARGE")
                    out.write(buffer, 0, n)
                }
            } }
            if (length >= 0 && size != length) throw BackendException(0, "NETWORK_UNAVAILABLE")
            currentCoroutineContext().ensureActive()
            Files.move(temp.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { temporary?.delete(); c.disconnect() }
    }

    /** 校验目标地址并创建禁用重定向、带超时的连接。 */
    private fun open(url: String): HttpURLConnection {
        val uri = BackendAddress.parse(url)
        require(uri.scheme.equals("https", true) || allowHttp && uri.scheme.equals("http", true)) { "签名地址协议无效" }
        require(uri.host != null && uri.rawUserInfo == null && uri.rawFragment == null) { "请求地址无效" }
        return (uri.toURL().openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false; useCaches = false
            connectTimeout = connectTimeoutMillis; readTimeout = readTimeoutMillis
        }
    }
    /** 拒绝空值和控制字符，防止不安全内容进入请求头。 */
    private fun safeHeader(value: String) = value.isNotEmpty() && value.all { it.code in 32..126 }
    /** 只提取长度和字符均合规的服务端追踪号。 */
    private fun requestId(c: HttpURLConnection): String? = c.getHeaderField("X-Request-Id")?.takeIf { it.length <= 128 && safeHeader(it) }
    /** 将错误响应转换为稳定业务异常，并提取安全的重试提示。 */
    private suspend fun error(c: HttpURLConnection, status: Int): BackendException {
        var code = if (status in 300..399) "REDIRECT_REJECTED" else "SERVER_ERROR"
        var id = requestId(c)
        try {
            val stream = c.errorStream
            if (stream != null) {
                val json = stream.use { JsonParser.parseString(readLimited(it, 65_536).toString(Charsets.UTF_8)) }.asJsonObject
                json["code"]?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
                    ?.takeIf { it.matches(Regex("[A-Z][A-Z0-9_]{0,63}")) }?.let { code = it }
                if (id == null) id = json["requestId"]?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString?.takeIf { it.length <= 128 && safeHeader(it) }
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { /* 损坏错误正文仍映射为安全错误。 */ }
        val retryAfter = c.getHeaderField("Retry-After")?.trim()
            ?.takeIf { it.matches(Regex("[0-9]{1,19}")) }?.toLongOrNull()?.coerceIn(0L, 86_400L)
        return BackendException(status, code, id, retryAfter)
    }
    /** 可取消地读取输入流，超过正文上限立即失败。 */
    private suspend fun readLimited(input: InputStream, limit: Int): ByteArray {
        val out = ByteArrayOutputStream(); val buffer = ByteArray(8192)
        while (true) {
            currentCoroutineContext().ensureActive()
            val n = input.read(buffer); if (n < 0) break
            if (out.size().toLong() + n > limit) throw BackendException(0, "INVALID_RESPONSE")
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }
    /** 在后台执行网络读写，将 I/O 故障转换为网络业务错误。 */
    private suspend fun <T> io(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        try { block() }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: IOException) { currentCoroutineContext().ensureActive(); throw BackendException(0, "NETWORK_UNAVAILABLE") }
    }
}

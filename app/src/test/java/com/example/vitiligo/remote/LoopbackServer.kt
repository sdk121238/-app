package com.example.vitiligo.remote

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors

/** 最小本机 HTTP/1.1 假服务，不依赖 Android 或 JDK httpserver 模块。 */
internal class LoopbackServer : AutoCloseable {
    private val socket = ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
    private val workers = Executors.newCachedThreadPool()
    private val handlers = ConcurrentHashMap<String, (LoopbackExchange) -> Unit>()
    val failures = ConcurrentLinkedQueue<Throwable>()
    val port get() = socket.localPort
    init {
        workers.execute {
            while (!socket.isClosed) {
                val client = try { socket.accept() } catch (_: java.io.IOException) { break }
                workers.execute {
                    client.use {
                        try {
                            val exchange = LoopbackExchange(client)
                            val handler = handlers[exchange.path]
                            if (handler == null) { exchange.sendResponseHeaders(404, -1); exchange.responseBody.close() }
                            else handler(exchange)
                        } catch (e: Throwable) { failures.add(e) }
                    }
                }
            }
        }
    }
    /** 注册路径处理器，让测试精确控制本机服务响应。 */
    fun createContext(path: String, handler: (LoopbackExchange) -> Unit) { handlers[path] = handler }
    /** 关闭监听及工作线程，避免本机服务泄露端口和线程。 */
    override fun close() { socket.close(); workers.shutdownNow(); workers.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS) }
}

/** 请求按真实 Content-Length 解帧，响应头保持大小写不敏感。 */
internal class LoopbackExchange(private val client: Socket) {
    class Headers {
        private val map = java.util.TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER)
        /** 按大小写不敏感的键保存请求或响应头。 */
        fun add(key: String, value: String) { map[key] = value }
        /** 按头名称查询值，兼容不同大小写的 HTTP 头。 */
        fun getFirst(key: String): String? = map[key]
        /** 提供已登记头部，供响应序列化输出。 */
        fun entries() = map.entries
    }
    val requestHeaders = Headers()
    val responseHeaders = Headers()
    val requestMethod: String
    val path: String
    val requestBody: ByteArrayInputStream
    val responseBody get() = client.getOutputStream()
    init {
        client.soTimeout = 10_000
        val input = client.getInputStream()
        /** 逐字节读取有长度上限的 HTTP 行，避免缓冲器吞掉正文。 */
        fun line(): String {
            val out = ByteArrayOutputStream()
            while (true) { val b = input.read(); check(b >= 0); if (b == 10) break; if (b != 13) out.write(b); check(out.size() < 16_384) }
            return out.toString("ISO-8859-1")
        }
        val first = line().split(' '); requestMethod = first[0]; path = first[1].substringBefore('?')
        while (true) { val header = line(); if (header.isEmpty()) break; requestHeaders.add(header.substringBefore(':'), header.substringAfter(':').trim()) }
        val length = requestHeaders.getFirst("Content-Length")?.toInt() ?: 0
        require(length in 0..1_048_576)
        val bytes = ByteArray(length)
        var offset = 0
        while (offset < length) { val n = input.read(bytes, offset, length - offset); check(n > 0); offset += n }
        requestBody = ByteArrayInputStream(bytes)
    }
    /** 写出状态行、长度及响应头，供客户端解析真实 HTTP 响应。 */
    fun sendResponseHeaders(status: Int, length: Long) {
        val text = buildString {
            append("HTTP/1.1 $status Test\r\nConnection: close\r\nContent-Length: ${length.coerceAtLeast(0)}\r\n")
            responseHeaders.entries().forEach { append("${it.key}: ${it.value}\r\n") }
            append("\r\n")
        }
        responseBody.write(text.toByteArray(Charsets.ISO_8859_1))
    }
}

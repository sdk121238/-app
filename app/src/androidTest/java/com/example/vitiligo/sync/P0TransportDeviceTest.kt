package com.example.vitiligo.sync

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.vitiligo.data.remote.HttpApiTransport
import com.google.gson.JsonParser
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** 在设备 loopback 上接收真实 HTTP，验证 Android libcore 的 PATCH，完全不接触外部账号。 */
@RunWith(AndroidJUnit4::class)
class P0TransportDeviceTest {
    /** 验证设备 PATCH 保留显式空值、带引号实体标签及幂等键。 */
    @Test fun androidPatchSendsMergePatchNullQuotedEtagAndIdempotencyKey() = runBlocking {
        coroutineScope {
            ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
                server.soTimeout = 5_000
                val received = async(Dispatchers.IO) {
                    server.accept().use { socket ->
                        socket.soTimeout = 5_000
                        val request = readRequest(socket)
                        val body = """{"id":"patient","birthDate":null,"revision":8}""".toByteArray(Charsets.UTF_8)
                        socket.getOutputStream().apply {
                            write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n" +
                                "Content-Length: ${body.size}\r\nETag: \"8\"\r\nConnection: close\r\n\r\n").toByteArray(Charsets.US_ASCII))
                            write(body); flush()
                        }
                        request
                    }
                }
                val transport = HttpApiTransport("http://127.0.0.1:${server.localPort}/api/v1",
                    allowHttp = true, connectTimeoutMillis = 2_000, readTimeoutMillis = 5_000)
                val patch = JsonParser.parseString("""{"birthDate":null,"name":"设备测试"}""")
                val response = transport.request("PATCH", "/patients/patient", patch,
                    idempotencyKey = "device-patch-key", etag = "\"7\"", accessToken = "device-test-token")
                val request = received.await()
                assertEquals("PATCH /api/v1/patients/patient HTTP/1.1", request.line)
                assertEquals("application/merge-patch+json", request.headers["content-type"])
                assertEquals("\"7\"", request.headers["if-match"])
                assertEquals("device-patch-key", request.headers["idempotency-key"])
                assertEquals("Bearer device-test-token", request.headers["authorization"])
                assertArrayEquals(patch.toString().toByteArray(Charsets.UTF_8), request.body)
                assertEquals(patch, JsonParser.parseString(String(request.body, Charsets.UTF_8)))
                assertEquals("\"8\"", response.etag)
                assertTrue(response.body!!.asJsonObject["birthDate"].isJsonNull)
                assertEquals(8L, response.body!!.asJsonObject["revision"].asLong)
            }
        }
    }

    /** 验证设备 DELETE 的无正文成功响应不触发 JSON 解析，也不发送请求正文。 */
    @Test fun androidDelete204ReturnsNullWithoutJsonParsingOrRequestBody() = runBlocking {
        coroutineScope {
            ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
                server.soTimeout = 5_000
                val received = async(Dispatchers.IO) {
                    server.accept().use { socket ->
                        socket.soTimeout = 5_000
                        val request = readRequest(socket)
                        socket.getOutputStream().apply {
                            write("HTTP/1.1 204 No Content\r\nETag: \"9\"\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
                            flush()
                        }
                        request
                    }
                }
                val transport = HttpApiTransport("http://127.0.0.1:${server.localPort}/api/v1",
                    allowHttp = true, connectTimeoutMillis = 2_000, readTimeoutMillis = 5_000)
                val response = transport.request("DELETE", "/patients/patient", etag = "\"8\"")
                val request = received.await()
                assertEquals("DELETE /api/v1/patients/patient HTTP/1.1", request.line)
                assertEquals("\"8\"", request.headers["if-match"])
                assertEquals(0, request.body.size)
                assertNull(request.headers["authorization"])
                assertNull(response.body)
                assertEquals("\"9\"", response.etag)
            }
        }
    }

    private data class Request(val line: String, val headers: Map<String, String>, val body: ByteArray)

    /** 按字节读头，避免 BufferedReader 预读并吞掉 UTF-8 正文；固定长度有上限。 */
    private fun readRequest(socket: Socket): Request {
        val input = socket.getInputStream()
        val header = ByteArrayOutputStream()
        var tail = 0
        while (true) {
            val byte = input.read()
            check(byte >= 0) { "HTTP 头提前结束" }
            header.write(byte)
            check(header.size() <= 16_384) { "HTTP 头超限" }
            tail = (tail shl 8) or byte
            if (tail == 0x0d0a0d0a) break
        }
        val lines = String(header.toByteArray(), Charsets.US_ASCII).split("\r\n")
        val headers = lines.drop(1).filter { it.contains(':') }.associate {
            it.substringBefore(':').lowercase(Locale.ROOT) to it.substringAfter(':').trim()
        }
        check(headers["transfer-encoding"] == null) { "测试预期定长请求" }
        val size = headers["content-length"]?.toInt() ?: 0
        check(size in 0..1_048_576)
        val body = ByteArray(size)
        DataInputStream(input).readFully(body)
        return Request(lines.first(), headers, body)
    }
}

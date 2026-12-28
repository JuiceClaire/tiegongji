package com.tiegongji88.autobook

import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * 极简 HTTP/1.1 测试服务器，只给 RemoteBillParserTest 用。
 * 为什么不用 com.sun.net.httpserver：Android 单测的编译类路径里没有 JDK 的 com.sun.* 包，
 * 而 java.net.ServerSocket 到处都有，几十行就能验证请求行/头/体。
 */
class TestHttpServer : AutoCloseable {

    private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val port: Int get() = server.localPort
    val baseUrl: String get() = "http://127.0.0.1:$port"

    @Volatile var statusCode: Int = 200
    @Volatile var responseBody: String = "{}"
    @Volatile var delayMs: Long = 0

    @Volatile var lastMethod: String? = null
    @Volatile var lastPath: String? = null
    @Volatile var lastAuth: String? = null
    @Volatile var lastContentType: String? = null
    @Volatile var lastBody: String? = null

    init {
        thread(isDaemon = true, name = "test-http-accept") {
            while (!server.isClosed) {
                val socket = try {
                    server.accept()
                } catch (_: Exception) {
                    break
                }
                thread(isDaemon = true) { handle(socket) }
            }
        }
    }

    private fun handle(socket: Socket) {
        socket.use { s ->
            try {
                s.soTimeout = 8000
                val input = s.getInputStream()
                val requestLine = readLine(input) ?: return
                val parts = requestLine.split(" ")
                lastMethod = parts.getOrNull(0)
                lastPath = parts.getOrNull(1)
                val headers = HashMap<String, String>()
                while (true) {
                    val line = readLine(input) ?: break
                    if (line.isEmpty()) break
                    val idx = line.indexOf(':')
                    if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                }
                lastAuth = headers["authorization"]
                lastContentType = headers["content-type"]
                val length = headers["content-length"]?.toIntOrNull() ?: 0
                val bodyBytes = ByteArray(length)
                var off = 0
                while (off < length) {
                    val n = input.read(bodyBytes, off, length - off)
                    if (n < 0) break
                    off += n
                }
                lastBody = String(bodyBytes, 0, off, Charsets.UTF_8)
                if (delayMs > 0) Thread.sleep(delayMs)
                val bytes = responseBody.toByteArray(Charsets.UTF_8)
                val out = s.getOutputStream()
                val header = "HTTP/1.1 $statusCode X\r\n" +
                    "Content-Type: application/json; charset=utf-8\r\n" +
                    "Content-Length: ${bytes.size}\r\n" +
                    "Connection: close\r\n\r\n"
                out.write(header.toByteArray(Charsets.US_ASCII))
                out.write(bytes)
                out.flush()
            } catch (_: Exception) {
                // 测试里只看结果断言，连接被断开不用再抛
            }
        }
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(b.toChar())
        }
    }

    override fun close() {
        runCatching { server.close() }
    }
}
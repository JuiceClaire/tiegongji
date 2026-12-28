package com.tiegongji88.autobook

import com.tiegongji88.autobook.model.ParseMode
import com.tiegongji88.autobook.model.ParseRequest
import com.tiegongji88.autobook.model.Platform
import com.tiegongji88.autobook.model.SceneType
import com.tiegongji88.autobook.parse.BillParseException
import com.tiegongji88.autobook.parse.RemoteBillParser
import com.tiegongji88.data.model.TxnKind
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets

/**
 * AC-21：远程解析 HTTP 契约。
 * 为什么不用 com.sun.net.httpserver.HttpServer：AGP 单测编译类路径看不到它
 * （Unresolved reference 'sun'），所以用纯 java.net.ServerSocket 手写了个
 * 只够本测试用的迷你 HTTP 服务器——不引任何新依赖。
 */
class RemoteBillParserTest {



    private class MiniHttpServer(
        @Volatile var statusCode: Int = 200,
        @Volatile var responseBody: String = "{}",
        @Volatile var responseDelayMs: Long = 0,
    ) {
        val capturedRequests = mutableListOf<CapturedRequest>()
        private var serverSocket: ServerSocket? = null
        @Volatile private var running = false
        val port: Int get() = serverSocket!!.localPort

        fun start() {
            val ss = ServerSocket(0)
            serverSocket = ss
            running = true
            Thread {
                while (running && !ss.isClosed) {
                    val client = try { ss.accept() } catch (_: Exception) { break }
                    Thread { handleClient(client) }.start()
                }
            }.apply { isDaemon = true; start() }
        }

        fun stop() {
            running = false
            runCatching { serverSocket?.close() }
        }

        private fun handleClient(client: Socket) {
            try {
                client.use { socket ->
                    val input = BufferedInputStream(socket.getInputStream())
                    val requestLine = readAsciiLine(input) ?: return@use
                    val parts = requestLine.split(" ")
                    if (parts.size < 2) return@use
                    val headers = mutableMapOf<String, String>()
                    while (true) {
                        val line = readAsciiLine(input) ?: break
                        if (line.isEmpty()) break
                        val idx = line.indexOf(':')
                        if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                    }
                    val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
                    val bodyBytes = ByteArray(contentLength)
                    var filled = 0
                    while (filled < contentLength) {
                        val n = input.read(bodyBytes, filled, contentLength - filled)
                        if (n < 0) break
                        filled += n
                    }
                    synchronized(capturedRequests) {
                        capturedRequests += CapturedRequest(
                            method = parts[0],
                            path = parts[1],
                            headers = headers,
                            body = String(bodyBytes, 0, filled, StandardCharsets.UTF_8),
                        )
                    }

                    if (responseDelayMs > 0) Thread.sleep(responseDelayMs)
                    val bytes = responseBody.toByteArray(StandardCharsets.UTF_8)
                    val statusText = if (statusCode in 200..299) "OK" else "ERR"
                    val out = BufferedOutputStream(socket.getOutputStream())
                    out.write("HTTP/1.1 $statusCode $statusText\r\n".toByteArray(StandardCharsets.US_ASCII))
                    out.write("Content-Type: application/json; charset=utf-8\r\n".toByteArray(StandardCharsets.US_ASCII))
                    out.write("Content-Length: ${bytes.size}\r\n".toByteArray(StandardCharsets.US_ASCII))
                    out.write("Connection: close\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
                    out.write(bytes)
                    out.flush()
                }
            } catch (_: Exception) {
                // 客户端超时断开等场景直接忽略
            }
        }
    }

    private lateinit var server: MiniHttpServer

    @Before
    fun setUp() {
        server = MiniHttpServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.stop()
    }

    private fun respond(status: Int = 200, body: String = "{}", delayMs: Long = 0) {
        server.statusCode = status
        server.responseBody = body
        server.responseDelayMs = delayMs
    }

    private fun lastRequest(): CapturedRequest = synchronized(server.capturedRequests) {
        server.capturedRequests.last()
    }

    private fun baseUrl() = "http://127.0.0.1:${server.port}"

    private fun request() = ParseRequest(
        requestId = "req-abc",
        platform = Platform.WECHAT,
        scene = SceneType.WECHAT_TRANSFER_OUT,
        text = "支付成功\n¥25.80\n收款方 星巴克",
        capturedAt = 1_760_000_000_000L,
        appVersion = "0.7.0-test",
    )

    private fun parser(token: String? = "demo-token", readTimeoutMs: Int = 4000) =
        RemoteBillParser(baseUrl(), { token }, connectTimeoutMs = 1000, readTimeoutMs = readTimeoutMs)

    @Test
    fun `请求方法 路径 Header 与 JSON 字段正确`() = runTest {
        respond(body = """{"requestId":"req-abc","drafts":[]}""")
        val result = parser().parse(request())
        val captured = lastRequest()
        assertEquals("POST", captured.method)
        assertEquals("/api/voice/parse", captured.path)
        assertEquals("Bearer demo-token", captured.headers["authorization"])
        assertTrue(captured.headers["content-type"]!!.contains("application/json"))
        val sent = org.json.JSONObject(captured.body)
        assertEquals("req-abc", sent.getString("requestId"))
        assertEquals("accessibility", sent.getString("source"))
        assertEquals("WECHAT", sent.getString("platform"))
        assertEquals("WECHAT_TRANSFER_OUT", sent.getString("scene"))
        assertTrue(sent.getString("text").contains("25.80"))
        assertEquals(1_760_000_000_000L, sent.getLong("capturedAt"))
        assertEquals("0.7.0-test", sent.getString("appVersion"))
        assertEquals(0, result.drafts.size)
        assertEquals(ParseMode.REMOTE, result.mode)
    }

    @Test
    fun `无token时不带Authorization头`() = runTest {
        respond(body = """{"drafts":[]}""")
        parser(token = null).parse(request())
        assertNull(lastRequest().headers["authorization"])
    }

    @Test
    fun `响应草稿字段正确映射`() = runTest {
        respond(body = """
            {"drafts":[{
              "amount":25.80,"direction":"INCOME","category":"餐饮","merchant":"星巴克",
              "accountHint":"零钱","occurredAt":1700000000000,"note":"备注","confidence":0.92
            }]}
        """.trimIndent())
        val draft = parser().parse(request()).drafts.single()
        assertEquals(2580L, draft.amountCents)
        assertEquals(TxnKind.INCOME, draft.kind)
        assertEquals("餐饮", draft.categoryName)
        assertEquals("星巴克", draft.merchant)
        assertEquals("零钱", draft.accountHint)
        assertEquals(1_700_000_000_000L, draft.occurredAt)
        assertEquals("备注", draft.note)
        assertEquals(0.92, draft.confidence, 1e-9)
        assertEquals(ParseMode.REMOTE, draft.parseMode)
    }

    @Test
    fun `金额可以是字符串`() = runTest {
        respond(body = """{"drafts":[{"amount":"25.80"}]}""")
        val draft = parser().parse(request()).drafts.single()
        assertEquals(2580L, draft.amountCents)
    }

    @Test
    fun `12条草稿只保留10条`() = runTest {
        val drafts = (1..12).joinToString(",") { """{"amount":${it}.00}""" }
        respond(body = """{"drafts":[$drafts]}""")
        val result = parser().parse(request())
        assertEquals(10, result.drafts.size)
        assertEquals(100L, result.drafts.first().amountCents)
    }

    @Test
    fun `非法金额草稿被丢弃`() = runTest {
        respond(body = """{"drafts":[
            {"amount":0},
            {"amount":-5},
            {"amount":2000000000},
            {"amount":"abc"},
            {"amount":null},
            {"amount":25.80}
        ]}""")
        val result = parser().parse(request())
        assertEquals(1, result.drafts.size)
        assertEquals(2580L, result.drafts[0].amountCents)
    }

    @Test
    fun `direction缺失或非法时用场景方向`() = runTest {
        respond(body = """{"drafts":[{"amount":1.00},{"amount":2.00,"direction":"LATER"},{"amount":3.00,"direction":"INCOME"}]}""")
        val drafts = parser().parse(request()).drafts
        // 场景是 WECHAT_TRANSFER_OUT（EXPENSE），缺失/非法都回落场景方向
        assertEquals(TxnKind.EXPENSE, drafts[0].kind)
        assertEquals(TxnKind.EXPENSE, drafts[1].kind)
        assertEquals(TxnKind.INCOME, drafts[2].kind)
    }

    @Test
    fun `occurredAt缺失用capturedAt confidence夹到0到1 空category为null`() = runTest {
        respond(body = """{"drafts":[
            {"amount":1.00},
            {"amount":2.00,"confidence":1.7},
            {"amount":3.00,"confidence":-0.2,"category":""}
        ]}""")
        val drafts = parser().parse(request()).drafts
        assertEquals(1_760_000_000_000L, drafts[0].occurredAt)
        assertNull(drafts[0].categoryName)
        assertEquals(1.0, drafts[1].confidence, 1e-9)
        assertEquals(0.0, drafts[2].confidence, 1e-9)
    }

    @Test
    fun `HTTP500抛BillParseException`() = runTest {
        respond(status = 500, body = "server error")
        expectBillParseFailure { parser().parse(request()) }
    }

    @Test
    fun `响应不是合法JSON抛BillParseException`() = runTest {
        respond(body = "not-json")
        expectBillParseFailure { parser().parse(request()) }
    }

    @Test
    fun `读超时抛BillParseException`() = runTest {
        respond(body = """{"drafts":[]}""", delayMs = 600)
        expectBillParseFailure { parser(readTimeoutMs = 150).parse(request()) }
    }

    @Test
    fun `小数超过两位的金额被丢弃`() = runTest {
        respond(body = """{"drafts":[{"amount":"25.801"},{"amount":25.80}]}""")
        val result = parser().parse(request())
        assertEquals(1, result.drafts.size)
        assertEquals(2580L, result.drafts[0].amountCents)
    }
}
/** 收到的一次请求（头名统一小写）。放文件级：MiniHttpServer 嵌套类也够得着。 */
private data class CapturedRequest(
    val method: String,
    val path: String,
    val headers: Map<String, String>,
    val body: String,
)

/** 用同一个 BufferedInputStream 逐字节读 ASCII 行，避免 BufferedReader 预读吞掉请求体。放文件级：嵌套的 MiniHttpServer 也够得着。 */
private fun readAsciiLine(input: BufferedInputStream): String? {
    val sb = StringBuilder()
    while (true) {
        val b = input.read()
        if (b < 0) return if (sb.isEmpty()) null else sb.toString()
        if (b == 10) break // LF
        if (b != 13) sb.append(b.toChar()) // 跳过 CR
    }
    return sb.toString()
}

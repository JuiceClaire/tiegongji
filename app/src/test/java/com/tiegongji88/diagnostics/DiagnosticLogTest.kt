package com.tiegongji88.diagnostics

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class DiagnosticLogTest {

    private lateinit var tempRoot: File
    private lateinit var logFile: File

    @Before
    fun setUp() {
        tempRoot = Files.createTempDirectory("tiegongji-diagnostic-log-").toFile()
        logFile = File(File(tempRoot, "diagnostics"), "events.jsonl")
    }

    @After
    fun tearDown() {
        try {
            DiagnosticLog.clear()
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `默认容量为256KB且安全元数据保持可读`() {
        assertEquals(256L * 1024L, DiagnosticLog.DEFAULT_MAX_BYTES)
        DiagnosticLog.initForTest(logFile)

        DiagnosticLog.append(
            "screenshot",
            "parse_done",
            linkedMapOf(
                "stage" to "llm_parse",
                "durationMs" to 1234L,
                "count" to 3,
                "package" to "com.tencent.mm",
                "code" to "OK",
                "backend" to "CPU",
                "ok" to true,
            ),
        )

        val lines = DiagnosticLog.readAll()
        assertEquals(1, lines.size)
        val entry = JSONObject(lines.single())
        assertTrue(entry.getLong("ts") > 0L)
        assertEquals("screenshot", entry.getString("component"))
        assertEquals("parse_done", entry.getString("event"))

        val details = entry.getJSONObject("details")
        assertEquals("llm_parse", details.getString("stage"))
        assertEquals(1234L, details.getLong("durationMs"))
        assertEquals(3, details.getInt("count"))
        assertEquals("com.tencent.mm", details.getString("package"))
        assertEquals("OK", details.getString("code"))
        assertEquals("CPU", details.getString("backend"))
        assertTrue(details.getBoolean("ok"))
        assertTrue(DiagnosticLog.sizeBytes() > 0L)
        assertTrue(DiagnosticLog.sizeBytes() <= DiagnosticLog.DEFAULT_MAX_BYTES)
    }

    @Test
    fun `DiagLog别名共享同一份日志`() {
        DiagLog.initForTest(logFile)
        DiagLog.log("alias", "delegated", linkedMapOf("stage" to "ok"))

        val lines = DiagnosticLog.readAll()
        assertEquals(1, lines.size)
        val entry = JSONObject(lines.single())
        assertEquals("alias", entry.getString("component"))
        assertEquals("delegated", entry.getString("event"))
        assertEquals("ok", entry.getJSONObject("details").getString("stage"))
    }

    @Test
    fun `敏感键绝不记录原文只留SHA256前8位和长度`() {
        val secret = "示例生活超市 实付19.38"
        val sensitiveValues = linkedMapOf<String, Any?>(
            "raw" to secret,
            "text" to "123456789012345678",
            "merchant" to "示例生活超市",
            "merchant_name" to "示例生活超市",
            "amount" to 19.38,
            "amountCents" to 1938L,
            "content" to "通知正文里的敏感内容",
            "title" to "微信支付",
            "body" to "支付成功 ¥19.38",
            "output" to "{\"amount\":\"19.38\"}",
            "prompt" to "请从 OCR 提取金额",
            "rawOutput" to "多行\n原文",
        )

        DiagnosticLog.initForTest(logFile)
        DiagnosticLog.append("ocr", "privacy_check", sensitiveValues)

        val lines = DiagnosticLog.readAll()
        assertEquals(1, lines.size)
        val line = lines.single()
        assertFalse(line.contains("示例生活超市"))
        assertFalse(line.contains("19.38"))
        assertFalse(line.contains("123456789012345678"))
        assertFalse(line.contains("通知正文里的敏感内容"))
        assertFalse(line.contains("微信支付"))
        assertFalse(line.contains("支付成功"))
        assertFalse(line.contains("请从 OCR 提取金额"))
        assertFalse(line.contains("\n"))

        val details = JSONObject(line).getJSONObject("details")
        assertEquals("dedf724e", details.getJSONObject("raw").getString("sha256"))
        assertEquals(secret.length, details.getJSONObject("raw").getInt("length"))
        for (key in sensitiveValues.keys) {
            val summary = details.getJSONObject(key)
            assertEquals("键 $key 必须输出8位SHA-256前缀", 8, summary.getString("sha256").length)
            assertTrue("键 $key 必须保留长度", summary.getInt("length") >= 0)
        }
    }

    @Test
    fun `换行控制字符和超长字符串只存摘要`() {
        val multiline = "第一行\n第二行"
        val withTab = "a\tb"
        val longValue = "长".repeat(81)
        val boundaryValue = "x".repeat(80)

        DiagnosticLog.initForTest(logFile)
        DiagnosticLog.append(
            "ocr",
            "shape_check",
            linkedMapOf(
                "extra" to multiline,
                "traceLabel" to longValue,
                "tabbed" to withTab,
                "withinLimit" to boundaryValue,
                "shortField" to "E12345",
            ),
        )

        val line = DiagnosticLog.readAll().single()
        assertFalse(line.contains("第一行"))
        assertFalse(line.contains("长".repeat(81)))
        assertFalse(line.contains("a\\tb"))
        assertFalse(line.contains("a\tb"))

        val details = JSONObject(line).getJSONObject("details")
        assertEquals(sha256Prefix(multiline), details.getJSONObject("extra").getString("sha256"))
        assertEquals(multiline.length, details.getJSONObject("extra").getInt("length"))
        assertEquals(sha256Prefix(longValue), details.getJSONObject("traceLabel").getString("sha256"))
        assertEquals(81, details.getJSONObject("traceLabel").getInt("length"))
        assertEquals(sha256Prefix(withTab), details.getJSONObject("tabbed").getString("sha256"))
        assertEquals(boundaryValue, details.getString("withinLimit"))
        assertEquals("E12345", details.getString("shortField"))
    }

    @Test
    fun `长数字串做掩码而短数字与白名单耗时字段保留`() {
        DiagnosticLog.initForTest(logFile)
        DiagnosticLog.append(
            "auto",
            "digit_mask",
            linkedMapOf(
                "requestRef" to "req-1234567890-end",
                "digitsOnly" to "123456",
                "shortDigits" to "code-12345",
                "opaqueNumber" to 987654321L,
                "durationMs" to 123456L,
            ),
        )

        val line = DiagnosticLog.readAll().single()
        assertFalse(line.contains("1234567890"))
        assertFalse(line.contains("987654321"))

        val details = JSONObject(line).getJSONObject("details")
        assertEquals("req-**********-end", details.getString("requestRef"))
        assertEquals("******", details.getString("digitsOnly"))
        assertEquals("code-12345", details.getString("shortDigits"))
        assertEquals("*********", details.getString("opaqueNumber"))
        assertEquals(123456L, details.getLong("durationMs"))
    }

    @Test
    fun `非法键名和异常形状也不会泄露内容`() {
        DiagnosticLog.initForTest(logFile)
        DiagnosticLog.append(
            "ocr",
            "bad key",
            linkedMapOf(
                "坏键\n带换行" to "私密内容",
                "bad-key space" to listOf("私密一", "私密二"),
                "field123456" to "订单号不能藏在键名里",
                "stage" to "safe_stage",
            ),
        )

        val lines = DiagnosticLog.readAll()
        assertEquals(1, lines.size)
        val line = lines.single()
        assertFalse(line.contains("私密内容"))
        assertFalse(line.contains("私密一"))
        assertFalse(line.contains("私密二"))
        assertFalse(line.contains("坏键"))
        assertFalse(line.contains("订单号不能藏在键名里"))

        val entry = JSONObject(line)
        assertTrue(entry.getString("event").startsWith("redacted_"))
        val details = entry.getJSONObject("details")
        assertEquals("safe_stage", details.getString("stage"))
        assertFalse(details.has("field123456"))
        val redactedKeys = details.keys().asSequence().filter { it.startsWith("redacted_key_") }.toList()
        assertEquals(3, redactedKeys.size)
        redactedKeys.forEach { key ->
            assertNotNull(details.getJSONObject(key).getString("sha256"))
        }
    }

    @Test
    fun `超过容量后淘汰旧行且文件大小始终不越界`() {
        val maxBytes = 900L
        DiagnosticLog.initForTest(logFile, maxBytes)

        repeat(40) { seq ->
            DiagnosticLog.append(
                "capacity",
                "tick",
                linkedMapOf("stage" to "ring", "seq" to seq),
            )
            assertTrue(
                "第 $seq 次写入后 sizeBytes=${DiagnosticLog.sizeBytes()} 超过 $maxBytes",
                DiagnosticLog.sizeBytes() <= maxBytes,
            )
            assertTrue(logFile.length() <= maxBytes)
        }

        val lines = DiagnosticLog.readAll()
        assertTrue(lines.isNotEmpty())
        assertTrue("容量清理没有生效，行数=${lines.size}", lines.size < 40)
        val entries = lines.map { JSONObject(it) }
        assertTrue(entries.all { it.getString("event") == "tick" })
        val seqs = entries.map { it.getJSONObject("details").getInt("seq") }
        assertTrue(seqs.first() > 0)
        assertEquals(39, seqs.last())
        assertEquals((seqs.first()..seqs.last()).toList(), seqs)
        assertTrue(DiagnosticLog.sizeBytes() <= maxBytes)
    }

    @Test
    fun `recentLines返回末尾指定条数并处理非法limit`() {
        DiagnosticLog.initForTest(logFile)
        repeat(5) { seq ->
            DiagnosticLog.append(
                "recent",
                "sample",
                linkedMapOf("stage" to "read", "seq" to seq),
            )
        }

        val lastTwo = DiagnosticLog.recentLines(2)
            .map { JSONObject(it).getJSONObject("details").getInt("seq") }
        assertEquals(listOf(3, 4), lastTwo)
        assertTrue(DiagnosticLog.recentLines(0).isEmpty())
        assertTrue(DiagnosticLog.recentLines(-3).isEmpty())
        assertEquals(5, DiagnosticLog.recentLines(99).size)
        assertEquals(DiagnosticLog.readAll(), DiagnosticLog.recentLines(99))
    }

    @Test
    fun `clear清空日志并允许继续写入`() {
        DiagnosticLog.initForTest(logFile)
        DiagnosticLog.append("clear", "before", linkedMapOf("stage" to "write"))
        DiagnosticLog.append("clear", "before2", linkedMapOf("stage" to "write"))
        assertTrue(DiagnosticLog.sizeBytes() > 0L)
        assertEquals(2, DiagnosticLog.readAll().size)

        DiagnosticLog.clear()

        assertEquals(0L, DiagnosticLog.sizeBytes())
        assertTrue(DiagnosticLog.readAll().isEmpty())
        assertTrue(DiagnosticLog.recentLines(10).isEmpty())

        DiagnosticLog.append("clear", "after", linkedMapOf("stage" to "write"))
        val lines = DiagnosticLog.readAll()
        assertEquals(1, lines.size)
        assertEquals("after", JSONObject(lines.single()).getString("event"))
    }

    @Test
    fun `线程并发追加不会破坏JSON行且不丢记录`() {
        DiagnosticLog.initForTest(logFile, DiagnosticLog.DEFAULT_MAX_BYTES)
        val threads = 4
        val perThread = 25
        val pool = Executors.newFixedThreadPool(threads)
        val ready = CountDownLatch(threads)
        val start = CountDownLatch(1)
        try {
            val futures = (0 until threads).map { worker ->
                pool.submit {
                    ready.countDown()
                    start.await(5, TimeUnit.SECONDS)
                    repeat(perThread) { index ->
                        DiagnosticLog.append(
                            "concurrency",
                            "write",
                            linkedMapOf(
                                "stage" to "worker",
                                "count" to (worker * perThread + index),
                            ),
                        )
                    }
                }
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS))
            start.countDown()
            futures.forEach { it.get(15, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }

        val entries = DiagnosticLog.readAll().map { JSONObject(it) }
        assertEquals(threads * perThread, entries.size)
        val counts = entries.map { it.getJSONObject("details").getInt("count") }.toSet()
        assertEquals((0 until threads * perThread).toSet(), counts)
        assertTrue(entries.all { it.getString("component") == "concurrency" })
    }

    @Test
    fun `目标和读写异常全部静默降级`() {
        // 故意把目标路径设成目录，模拟异常文件系统；所有 API 都不能抛出。
        val blocked = File(tempRoot, "diagnostics-as-directory")
        assertTrue(blocked.mkdirs())
        DiagnosticLog.initForTest(blocked, 1024L)

        DiagnosticLog.append("degrade", "append", linkedMapOf("stage" to "blocked"))
        DiagnosticLog.log("degrade", "log", linkedMapOf("stage" to "blocked"))
        assertTrue(DiagnosticLog.readAll().isEmpty())
        assertTrue(DiagnosticLog.recentLines(5).isEmpty())
        assertEquals(0L, DiagnosticLog.sizeBytes())
        DiagnosticLog.clear()
    }

    private fun sha256Prefix(raw: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(8)
        for (i in 0 until 4) {
            val value = digest[i].toInt() and 0xff
            sb.append("%02x".format(value))
        }
        return sb.toString()
    }
}
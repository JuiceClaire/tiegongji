package com.tiegongji88.autobook.parse

import com.tiegongji88.autobook.model.BillDraft
import com.tiegongji88.autobook.model.ParseMode
import com.tiegongji88.autobook.model.ParseRequest
import com.tiegongji88.autobook.model.ParseResult
import com.tiegongji88.data.model.TxnKind
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

/**
 * 远程解析（文档 6.6）。为什么用 HttpURLConnection 而不是 OkHttp：
 * 本仓库离线构建不允许新增依赖，JDK/Android 自带的这条链路足够发一个 JSON POST。
 * 不自动重试：同一笔支付重复请求远程解析没有意义，失败交给上层冷却。
 */
class RemoteBillParser(
    private val baseUrl: String,
    private val tokenProvider: () -> String? = { null },
    private val connectTimeoutMs: Int = 2000,
    private val readTimeoutMs: Int = 4000,
) : BillParser {

    override suspend fun parse(request: ParseRequest): ParseResult {
        val url = "${baseUrl.trimEnd('/')}/api/voice/parse"
        val bodyJson = buildRequestBody(request).toString()
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                // 只有拿到非空 token 才带 Authorization，避免发一个空 Bearer
                val token = tokenProvider()
                if (!token.isNullOrBlank()) setRequestProperty("Authorization", "Bearer $token")
            }
            conn.outputStream.use { it.write(bodyJson.toByteArray(StandardCharsets.UTF_8)) }
            val code = conn.responseCode
            if (code < 200 || code >= 300) {
                throw BillParseException("远程解析返回 HTTP $code")
            }
            val body = conn.inputStream.use { it.readBytes().toString(StandardCharsets.UTF_8) }
            return parseResponse(request, body)
        } catch (e: BillParseException) {
            throw e
        } catch (e: Exception) {
            // 超时/IO/JSON 非法统一包成 BillParseException，流水线据此记 PARSE_FAILED
            throw BillParseException("远程解析失败：${e.message}", e)
        } finally {
            conn?.disconnect()
        }
    }

    private fun buildRequestBody(request: ParseRequest): JSONObject = JSONObject()
        .put("requestId", request.requestId)
        .put("source", "accessibility")
        .put("platform", request.platform.name)
        .put("scene", request.scene.name)
        .put("text", request.text)
        .put("capturedAt", request.capturedAt)
        .put("appVersion", request.appVersion)

    private fun parseResponse(request: ParseRequest, body: String): ParseResult {
        val root = try {
            JSONObject(body)
        } catch (e: Exception) {
            throw BillParseException("远程解析响应不是合法 JSON：${e.message}", e)
        }
        val arr: JSONArray = root.optJSONArray("drafts") ?: JSONArray()
        val drafts = mutableListOf<BillDraft>()
        // 一次响应最多 10 条，多余的直接不看（客户端兜底，防服务端抽风）
        val count = minOf(arr.length(), MAX_DRAFTS)
        for (i in 0 until count) {
            val obj = arr.optJSONObject(i) ?: continue
            val amountCents = parseAmountCents(obj.opt("amount")) ?: continue
            val direction = when (obj.optString("direction")) {
                "EXPENSE" -> TxnKind.EXPENSE
                "INCOME" -> TxnKind.INCOME
                // 缺失或非法值一律按场景方向，远程不许擅自改方向
                else -> request.scene.direction
            }
            val occurredAtRaw = obj.optLong("occurredAt", request.capturedAt)
            val occurredAt = if (occurredAtRaw > 0) occurredAtRaw else request.capturedAt
            val category = obj.optString("category", "").ifBlank { null }
            val confidenceRaw = obj.optDouble("confidence", 0.0)
            val confidence = if (confidenceRaw.isNaN()) 0.0 else confidenceRaw.coerceIn(0.0, 1.0)
            drafts += BillDraft(
                amountCents = amountCents,
                kind = direction,
                categoryName = category,
                merchant = obj.optString("merchant", ""),
                accountHint = obj.optString("accountHint", ""),
                occurredAt = occurredAt,
                note = obj.optString("note", ""),
                confidence = confidence,
                parseMode = ParseMode.REMOTE,
                sourceText = "",
            )
        }
        return ParseResult(drafts, ParseMode.REMOTE)
    }

    /**
     * amount 可能是数字或字符串；用 BigDecimal 精确转分，避免 Double 精度误差。
     * 非法（非正、>1e9 元、小数超过两位、无法解析）一律返回 null 由调用方丢弃。
     */
    private fun parseAmountCents(value: Any?): Long? {
        val decimal = when (value) {
            is Number -> runCatching { BigDecimal(value.toString()) }.getOrNull()
            is String -> runCatching { BigDecimal(value.trim()) }.getOrNull()
            else -> null
        } ?: return null
        if (decimal.signum() <= 0) return null
        if (decimal.compareTo(BigDecimal(1_000_000_000)) > 0) return null
        return runCatching {
            decimal.movePointRight(2).setScale(0, RoundingMode.UNNECESSARY).longValueExact()
        }.getOrNull()
    }

    private companion object {
        const val MAX_DRAFTS = 10
    }
}
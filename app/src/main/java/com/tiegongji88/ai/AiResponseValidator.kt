package com.tiegongji88.ai

import com.tiegongji88.core.Money
import com.tiegongji88.data.model.TxnKind
import java.time.LocalDate
import java.time.Year
import java.util.Locale
import org.json.JSONException
import org.json.JSONObject

/**
 * 机械验收层：模型只做“选哪些字段”，这里把模型输出绑定回 OCR 原文。
 *
 * 不靠关键词决定金额/日期/商户，只用 OCR 原文验证模型的选择是否真实存在：
 * - 金额必须在同一视觉块里有数字证据，且金额行本身不能是长句统计；
 * - 商户必须能在块里找到 OCR 行（允许小模型漏掉末尾 1 个字符，再还原完整行）；
 * - 日期优先取块里唯一一条日期行；没有才留空待核对；
 * - 方向若金额行带 +/- 号则以符号为准（+ 收入 / - 支出）。
 */
object AiResponseValidator {
    private const val MAX_AMOUNT_CENTS = 100_000_000L

    private val CURRENCY_AMOUNT = Regex("""([+-]?)\s*[¥￥]\s*([+-]?[0-9][0-9,]*(?:\.[0-9]{1,2})?)""")
    private val DECIMAL_AMOUNT = Regex("""(?<![0-9A-Za-z.])([+-]?)([0-9][0-9,]*\.[0-9]{1,2})(?![0-9A-Za-z%])""")
    private val FULL_DATE = Regex("""(20\d{2})[-/.年](\d{1,2})[-/.月](\d{1,2})日?""")
    private val CN_MONTH_DAY = Regex("""(?<!\d)(\d{1,2})月(\d{1,2})日""")
    private val SHORT_MONTH_DAY = Regex("""(?<![0-9A-Za-z.])(\d{1,2})[-/.](\d{1,2})(?![0-9A-Za-z%])""")
    private val MODEL_AMOUNT = Regex("""[+-]?\d+(?:\.\d{1,2})?""")

    data class AmountToken(
        val signedCents: Long,
        val hasSign: Boolean,
        val raw: String,
    )

    data class BlockExtraction(
        val amountCents: Long,
        val amountLineId: Int,
        val merchantLineId: Int,
        val merchant: String,
        val dateIso: String?,
        val kind: TxnKind,
        val reviewReasons: List<String>,
    )

    /** 一行是否带“可当金额证据”的短金额；长句统计（本月支出￥139.92，较上月降低）会被排除。 */
    fun hasAmountCandidate(text: String): Boolean =
        amountTokens(text).any { token ->
            kotlin.math.abs(token.signedCents) in 1..MAX_AMOUNT_CENTS && isAmountDominant(text)
        }

    /**
     * 校验一个视觉块的模型输出。返回 null 表示模型没找到可绑定 OCR 证据的订单
     * （例如页眉/统计/营销块，或模型抄了示例值但原文里不存在）。
     */
    fun parseBlock(
        raw: String,
        block: List<AiOcrLine>,
        contextYear: Int = Year.now().value,
    ): BlockExtraction? {
        val root = parseRoot(raw)
        val rawAmount = readString(root, "amount").trim()
        val rawMerchant = readString(root, "merchant").trim()
        if (rawAmount.isBlank() && rawMerchant.isBlank()) return null

        val modelAmountCents = parseModelAmount(rawAmount) ?: return null
        val modelMerchant = normalize(rawMerchant)
        if (modelMerchant.length < 2) return null

        val amountLine = block
            .filter { line ->
                amountTokens(line.text).any { kotlin.math.abs(it.signedCents) == kotlin.math.abs(modelAmountCents) } &&
                    isAmountDominant(line.text)
            }
            .minWithOrNull(
                compareBy<AiOcrLine> { amountResidualLength(it.text) }
                    .thenBy { it.text.length }
                    .thenBy { it.id },
            ) ?: return null

        val merchantMatches = block.mapNotNull { line ->
            if (line.id == amountLine.id) return@mapNotNull null
            val candidate = normalize(line.text)
            if (candidate.length < 2 || candidate.length > 40) return@mapNotNull null
            if (candidate == modelMerchant ||
                candidate.contains(modelMerchant) ||
                (modelMerchant.length >= 2 && modelMerchant.contains(candidate))
            ) {
                line
            } else null
        }
        val longestMerchantLength = merchantMatches.maxOfOrNull { normalize(it.text).length } ?: return null
        val bestMerchants = merchantMatches.filter { normalize(it.text).length == longestMerchantLength }
        val merchantLine = bestMerchants.minByOrNull { it.id } ?: return null
        val merchant = resolveMerchantText(merchantLine.text) ?: return null

        val dateLines = block.mapNotNull { line ->
            parseDateLine(line.text, contextYear)?.let { line to it }
        }.distinctBy { it.second }
        val dateIso = when {
            dateLines.size == 1 -> dateLines[0].second.toString()
            else -> null
        }

        val reasons = ArrayList<String>()
        if (dateIso == null) reasons += "date_missing"
        if (bestMerchants.size > 1) reasons += "merchant_ambiguous"

        val token = amountTokens(amountLine.text)
            .firstOrNull { kotlin.math.abs(it.signedCents) == kotlin.math.abs(modelAmountCents) }
        val modelKind = parseKind(readString(root, "kind"))
        val kind = when {
            token != null && token.hasSign && token.signedCents > 0 -> TxnKind.INCOME
            token != null && token.hasSign && token.signedCents < 0 -> TxnKind.EXPENSE
            modelKind != null -> modelKind
            else -> {
                reasons += "kind_missing"
                TxnKind.EXPENSE
            }
        }

        return BlockExtraction(
            amountCents = kotlin.math.abs(modelAmountCents),
            amountLineId = amountLine.id,
            merchantLineId = merchantLine.id,
            merchant = merchant,
            dateIso = dateIso,
            kind = kind,
            reviewReasons = reasons,
        )
    }

    /** 全页唯一日期兜底：只在整页恰好只有一个合法日期时使用，避免把状态栏时间/别的订单日期拿来填。 */
    fun uniqueDate(lines: List<AiOcrLine>, contextYear: Int = Year.now().value): String? {
        val dates = lines.mapNotNull { parseDateLine(it.text, contextYear) }.distinct()
        return if (dates.size == 1) dates[0].toString() else null
    }

    /** 从“全称”标签附近上下文里校验模型抄回的官方全称。 */
    fun parseLegal(raw: String, contextLines: List<AiOcrLine>): String? {
        val root = parseRoot(raw)
        val modelValue = normalize(readString(root, "legalMerchant"))
        if (modelValue.length < 2) return null

        val candidates = contextLines.mapNotNull { line ->
            val rawText = line.text.trim()
            if (rawText.isBlank()) return@mapNotNull null
            val normalizedLine = normalize(rawText)
            val afterLabel = extractAfterFullNameLabel(rawText)
            val afterNormalized = afterLabel?.let { normalize(it) }
            when {
                afterNormalized != null &&
                    (afterNormalized == modelValue ||
                        (modelValue.length >= 2 && (afterNormalized.contains(modelValue) || modelValue.contains(afterNormalized)))) ->
                    resolveMerchantText(afterLabel)
                normalizedLine == modelValue -> resolveMerchantText(rawText)
                modelValue.length >= 2 && normalizedLine.contains(modelValue) -> resolveMerchantText(rawText)
                else -> null
            }
        }.filterNotNull().filter { it.length in 2..60 }
        return candidates.maxByOrNull { normalize(it).length }
    }

    /** 只用于调试/测试：从一行 OCR 文本里解析绝对值金额（分）。 */
    fun extractAmountCents(text: String): Long? =
        amountTokens(text)
            .map { kotlin.math.abs(it.signedCents) }
            .firstOrNull { it in 1..MAX_AMOUNT_CENTS }

    fun amountTokens(text: String): List<AmountToken> {
        val normalized = normalizeText(text)
        val currencyMatches = CURRENCY_AMOUNT.findAll(normalized).mapNotNull { m ->
            val inner = m.groupValues[2].trim()
            val outerSign = m.groupValues[1]
            val sign = when {
                inner.startsWith("-") -> "-"
                inner.startsWith("+") -> "+"
                outerSign == "-" -> "-"
                outerSign == "+" -> "+"
                else -> ""
            }
            val digits = inner.trimStart('+', '-')
            val cents = Money.parseYuanToCents(sign + digits) ?: return@mapNotNull null
            AmountToken(cents, sign.isNotEmpty(), m.value.trim())
        }.toList()
        if (currencyMatches.isNotEmpty()) return currencyMatches

        return DECIMAL_AMOUNT.findAll(normalized).mapNotNull { m ->
            val sign = m.groupValues[1]
            val cents = Money.parseYuanToCents(sign + m.groupValues[2]) ?: return@mapNotNull null
            AmountToken(cents, sign.isNotEmpty(), m.value.trim())
        }.toList()
    }

    fun parseDateLine(text: String, contextYear: Int): LocalDate? {
        val normalized = normalizeText(text)
        FULL_DATE.find(normalized)?.let { m ->
            return runCatching {
                LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
            }.getOrNull()
        }
        CN_MONTH_DAY.find(normalized)?.let { m ->
            return runCatching {
                LocalDate.of(contextYear, m.groupValues[1].toInt(), m.groupValues[2].toInt())
            }.getOrNull()
        }
        SHORT_MONTH_DAY.find(normalized)?.let { m ->
            val month = m.groupValues[1].toInt()
            val day = m.groupValues[2].toInt()
            if (month !in 1..12 || day !in 1..31) return null
            return runCatching { LocalDate.of(contextYear, month, day) }.getOrNull()
        }
        return null
    }

    private fun parseModelAmount(raw: String): Long? {
        val normalized = normalizeText(raw)
        val m = MODEL_AMOUNT.find(normalized) ?: return null
        return Money.parseYuanToCents(m.value)
    }

    private fun isAmountDominant(text: String): Boolean {
        val normalized = normalizeText(text)
        if (normalized.length > 18) return false
        return amountResidualLength(normalized) <= 4
    }

    private fun amountResidualLength(text: String): Int =
        normalizeText(text).replace(Regex("""[0-9,+\-.\s¥￥元:]"""), "").length

    private fun extractAfterFullNameLabel(raw: String): String? {
        val label = listOf("商户全称", "收款方全称", "商户名称").firstOrNull { raw.contains(it) } ?: return null
        val colon = maxOf(raw.lastIndexOf('：'), raw.lastIndexOf(':'))
        if (colon >= 0) return raw.substring(colon + 1).trim().takeIf { it.isNotBlank() }
        val afterLabel = raw.substringAfter(label).trim()
        return afterLabel.takeIf { it.isNotBlank() }
    }

    private fun resolveMerchantText(raw: String): String? {
        var s = raw.trim().trimEnd('>', '》', '＞')
        val colon = maxOf(s.lastIndexOf('：'), s.lastIndexOf(':'))
        if (colon >= 0) s = s.substring(colon + 1).trim()
        s = s.replace(Regex("""^(商户全称|收款方全称|商户名称)[\s：:]*"""), "").trim()
        if (s.isEmpty() || s in setOf("商户全称", "收款方全称", "商户名称")) return null
        return if (s.length <= 60) s else null
    }

    private fun parseKind(raw: String): TxnKind? = when (raw.trim().lowercase(Locale.ROOT)) {
        "expense", "支出" -> TxnKind.EXPENSE
        "income", "收入" -> TxnKind.INCOME
        else -> null
    }

    private fun normalize(raw: String): String = normalizeText(raw).replace(Regex("""\s+"""), "")

    private fun normalizeText(text: String): String = buildString(text.length) {
        for (ch in text) {
            when (ch) {
                in '０'..'９' -> append('0' + (ch - '０'))
                '－', '−' -> append('-')
                '＋' -> append('+')
                '，' -> append(',')
                '　' -> append(' ')
                else -> append(ch)
            }
        }
    }

    private fun readString(obj: JSONObject, key: String): String = when (val v = obj.opt(key)) {
        is String -> v
        is Number, is Boolean -> v.toString()
        else -> ""
    }

    /** 模型输出是否至少是一个可解析的 JSON 对象（用来发现 GPU 输出损坏、触发 CPU 重试）。 */
    fun isJsonObject(raw: String): Boolean = try {
        parseRoot(raw)
        true
    } catch (_: AiParseException) {
        false
    }

    private fun parseRoot(raw: String): JSONObject {
        val cleaned = stripWrappers(raw)
        if (cleaned.isEmpty()) throw AiParseException("模型返回为空，无法解析为 JSON")
        return try {
            JSONObject(cleaned)
        } catch (e: JSONException) {
            throw AiParseException("模型返回的顶层内容不是合法 JSON 对象", e)
        }
    }

    private fun stripWrappers(raw: String): String {
        var text = raw.removePrefix("\uFEFF").trim()
        text = Regex("""(?s)<think>.*?</think>""").replace(text, "").trim()
        text = text.replace("<think>", "").replace("</think>", "").trim()
        text = Regex("""^```(?:json)?\s*""", RegexOption.IGNORE_CASE).replaceFirst(text, "")
        text = Regex("""\s*```$""").replaceFirst(text, "").trim()
        val first = text.indexOf('{')
        val last = text.lastIndexOf('}')
        if (first >= 0 && last > first) text = text.substring(first, last + 1)
        return text.trim()
    }
}

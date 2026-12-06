package com.tiegongji.capture.importbill

import com.tiegongji.core.Hashing
import com.tiegongji.core.money.Money
import com.tiegongji.core.time.Time
import com.tiegongji.domain.model.Direction
import com.tiegongji.domain.parse.RuleSet

enum class BillFormat(val cn: String) {
    WECHAT("微信支付账单"),
    ALIPAY("支付宝账单"),
    UNKNOWN("未知格式"),
}

data class ImportRow(
    val occurredAt: Long,
    val amountCents: Long,
    val direction: Direction,
    val merchant: String?,
    val category: String?,
    val account: String?,
    val note: String?,
    val dedupeKey: String,
)

data class ImportFailure(val line: Int, val reason: String)

data class ImportResult(
    val format: BillFormat,
    val rows: List<ImportRow>,
    val failures: List<ImportFailure>,
    val skipped: Int,
)

/**
 * 微信 / 支付宝 账单 CSV 解析（技术方案 5.3）。
 * 表头按关键字定位而不是固定行号——官方导出格式每次改版会挪行。
 */
class BillImporter(private val rules: RuleSet) {

    fun parse(bytes: ByteArray): ImportResult {
        val csvBytes = BillFileReader.extractCsvBytes(bytes)
        val text = BillFileReader.decode(csvBytes)
        val lines = text.split('\n').map { it.trimEnd('\r') }

        val headerIndex = lines.indexOfFirst {
            it.contains("交易时间") && (it.contains("金额") || it.contains("收/支"))
        }
        if (headerIndex < 0) {
            return ImportResult(
                format = BillFormat.UNKNOWN,
                rows = emptyList(),
                failures = listOf(ImportFailure(0, "找不到表头（需要包含“交易时间”和“金额”列）")),
                skipped = 0,
            )
        }

        val header = Csv.parseLine(lines[headerIndex]).map { it.trim().trim('"') }
        val columns = HeaderColumns(header)
        val format = detectFormat(text, header)

        val rows = ArrayList<ImportRow>(256)
        val failures = ArrayList<ImportFailure>()
        var skipped = 0

        for (i in headerIndex + 1 until lines.size) {
            val line = lines[i]
            if (line.isBlank()) continue
            val cells = Csv.parseLine(line)
            if (cells.size < 3) continue

            val timeRaw = columns.cell(cells, columns.time)
            if (timeRaw.isBlank() || timeRaw.startsWith("---")) continue

            val localDateTime = Time.parseDateTime(timeRaw)
            if (localDateTime == null) {
                // 分隔行/说明行不记失败；数据行才记
                if (timeRaw.any { it.isDigit() }) {
                    failures += ImportFailure(i + 1, "时间无法解析: $timeRaw")
                }
                continue
            }

            val amountRaw = columns.cell(cells, columns.amount)
            val amountCents = Money.parseToCents(amountRaw)
            if (amountCents == null) {
                failures += ImportFailure(i + 1, "金额无法解析: $amountRaw")
                continue
            }

            val directionRaw = columns.cell(cells, columns.direction)
            val direction = when {
                directionRaw.contains("收入") -> Direction.INCOME
                directionRaw.contains("支出") -> Direction.EXPENSE
                else -> {
                    skipped++
                    continue
                }
            }

            val status = columns.cell(cells, columns.status)
            if (status.contains("已全额退款") || status.contains("交易关闭") || status.contains("已关闭")) {
                skipped++
                continue
            }

            val counterparty = columns.cell(cells, columns.counterparty).ifBlank { null }
            val note = columns.cell(cells, columns.note).ifBlank { null }
            val account = normalizeAccount(columns.cell(cells, columns.account))
            val category = resolveCategory(counterparty.orEmpty() + " " + note.orEmpty())
            val signed = if (direction == Direction.INCOME) amountCents else -amountCents

            val dedupeKey = Hashing.short(
                "$timeRaw|$amountRaw|${counterparty.orEmpty()}|${direction.name}",
            )

            rows += ImportRow(
                occurredAt = Time.toMillis(localDateTime, java.time.ZoneId.systemDefault()),
                amountCents = signed,
                direction = direction,
                merchant = counterparty,
                category = category,
                account = account,
                note = note,
                dedupeKey = dedupeKey,
            )
        }

        return ImportResult(format, rows, failures, skipped)
    }

    private fun detectFormat(text: String, header: List<String>): BillFormat = when {
        text.contains("微信支付账单") || header.any { it.contains("交易单号") } -> BillFormat.WECHAT
        text.contains("支付宝") || header.any { it.contains("交易订单号") } -> BillFormat.ALIPAY
        else -> BillFormat.UNKNOWN
    }

    private fun normalizeAccount(raw: String): String? {
        if (raw.isBlank()) return null
        return when {
            raw.contains("零钱") -> "微信零钱"
            raw.contains("花呗") || raw.contains("余额宝") || raw.contains("支付宝") -> "支付宝"
            raw.contains("余额") -> "支付宝"
            raw.contains("银行") || raw.contains("卡") -> "银行卡"
            else -> null
        }
    }

    /** 用规则里的分类关键词对"交易对方 + 商品"做最长匹配，命中不了就留空 */
    private fun resolveCategory(haystack: String): String? {
        if (haystack.isBlank()) return null
        var best: String? = null
        var bestLen = 0
        for ((category, keywords) in rules.categoryKeywords) {
            for (keyword in keywords) {
                if (keyword.length > bestLen && haystack.contains(keyword)) {
                    best = category
                    bestLen = keyword.length
                }
            }
        }
        return best
    }

    private class HeaderColumns(header: List<String>) {
        val time = header.indexOfFirst { it.contains("交易时间") }
        val amount = header.indexOfFirst { it.contains("金额") }
        val direction = header.indexOfFirst { it.contains("收/支") || it.contains("收支") }
        val counterparty = header.indexOfFirst { it.contains("交易对方") || it.contains("对方") }
        val category = header.indexOfFirst { it.contains("交易分类") }
        val account = header.indexOfFirst { it.contains("支付方式") || it.contains("付款方式") }
        val note = header.indexOfFirst { it.contains("备注") || it.contains("商品") }
        val status = header.indexOfFirst { it.contains("状态") }

        fun cell(cells: List<String>, index: Int): String {
            if (index < 0 || index >= cells.size) return ""
            return cells[index].trim().trim('"').trim()
        }
    }
}

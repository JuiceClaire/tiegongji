package com.tiegongji88.data.importer

import com.tiegongji88.core.Money
import com.tiegongji88.data.model.TxnKind
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * 账单表格解析器：微信/支付宝官方导出的 xlsx、本 App 自己导出的 CSV，
 * 统一解析成「一笔笔待导入的账」。
 *
 * 设计原则（跟 BillParser 一脉相承）：
 * - 表头行自动定位（找含时间列+金额列+收支/类型列的行），不写死行号
 * - 列名模糊映射，微信/支付宝/本 App 三种表头都认
 * - 认不出来的行进 failed 并带原因，绝不瞎猜金额方向
 * - 抬头里的「收入：X笔 Y元」拿来做对账校验，不一致只提示不阻断
 */
object BillTableParser {

    /** 表头前的说明行最多往下找这么多行，再找不到就当不是账单文件。 */
    private const val MAX_HEADER_SCAN = 100

    /** 一行的解析结果。成功时 txn 有值；中性交易单独计数；失败带原因。 */
    sealed interface RowOutcome {
        data class Ok(val txn: ImportedTxn) : RowOutcome
        data class Neutral(val reason: String) : RowOutcome
        data class Failed(val rowIndex: Int, val reason: String) : RowOutcome
    }

    /** 解析出来的一笔账（还没入库，categoryId 之类由合并器决定）。 */
    data class ImportedTxn(
        val kind: TxnKind,
        val amountCents: Long,
        /** 发生时间，精确到秒（Excel 序列号转的也到秒）。 */
        val occurredAt: LocalDateTime,
        val merchant: String,
        val note: String,
        /** 微信「交易类型」/支付宝「交易分类」原文，分类映射用。 */
        val typeText: String,
        /** 商品/商品说明，进备注帮用户回忆这笔是啥。 */
        val goods: String,
        /** 交易单号/交易订单号。有它就用它去重，没有才退指纹。 */
        val orderNo: String,
        /** 分类列原文（本 App CSV 才有）。 */
        val categoryName: String,
        val rowIndex: Int,
    )

    /** 抬头声明的汇总（微信：收入：3笔 2410.00元）。 */
    data class HeaderStat(val count: Int, val cents: Long)

    data class Result(
        val headerRowIndex: Int,
        val columnMapping: Map<String, Int>,
        val outcomes: List<RowOutcome>,
        val declaredIncome: HeaderStat?,
        val declaredExpense: HeaderStat?,
        val declaredTotalCount: Int?,
        /** 非致命的格式提醒（比如金额小数位超过两位做了四舍五入）。 */
        val warnings: List<String>,
    ) {
        val okTxns: List<ImportedTxn> get() = outcomes.filterIsInstance<RowOutcome.Ok>().map { it.txn }
        val neutralCount: Int get() = outcomes.count { it is RowOutcome.Neutral }
        val failures: List<RowOutcome.Failed> get() = outcomes.filterIsInstance<RowOutcome.Failed>()
    }

    /** 逻辑列 → 认得的表头名（精确匹配，先去掉空白和括号注释）。 */
    private val columnAliases: Map<String, List<String>> = mapOf(
        "time" to listOf("交易时间", "交易创建时间", "创建时间", "日期", "时间"),
        "type" to listOf("交易类型", "交易分类", "类型", "收支类型"),
        "counterparty" to listOf("交易对方", "对方"),
        "goods" to listOf("商品", "商品说明", "商品名称"),
        "direction" to listOf("收/支", "收支"),
        "amount" to listOf("金额", "交易金额", "订单金额"),
        "payMethod" to listOf("支付方式", "收/付款方式", "付款方式", "收付款方式"),
        "status" to listOf("当前状态", "交易状态", "状态"),
        "orderNo" to listOf("交易单号", "交易订单号", "交易号", "订单号", "订单编号"),
        "merchantOrderNo" to listOf("商户单号", "商家订单号"),
        "note" to listOf("备注"),
        "category" to listOf("分类"),
        "merchant" to listOf("商家", "商户"),
    )

    /** 表头归一化：去空白、去全/半角括号里的注释（"金额(元)"→"金额"）。 */
    internal fun normalizeHeader(raw: String): String = raw
        .replace(Regex("""\s+"""), "")
        .replace(Regex("""[（(][^（）()]*[）)]"""), "")
        .trim()

    /**
     * 入口：读表格 → 定位表头 → 逐行解析。
     * 文件不是账单格式时抛 IllegalArgumentException（带人话原因）。
     */
    fun parse(rows: List<BillTableReader.Row>): Result {
        require(rows.isNotEmpty()) { "文件是空的" }
        val headerIndex = findHeaderRow(rows)
            ?: throw IllegalArgumentException("找不到账单表头行（要有「交易时间/日期」「金额」「收/支或类型」列），这不是账单文件？")
        val headerRow = rows.first { it.index == headerIndex }
        val mapping = mapColumns(headerRow)
        val warnings = mutableListOf<String>()
        val outcomes = mutableListOf<RowOutcome>()

        for (row in rows) {
            if (row.index <= headerIndex) continue
            if (row.cells.isEmpty()) continue
            // 表尾的合计行/说明行不当账单
            val joined = row.cells.values.joinToString("")
            if (joined.contains("合计") || joined.contains("总计")) continue
            outcomes.add(parseRow(row, mapping, warnings))
        }

        val preamble = rows.filter { it.index < headerIndex }
        return Result(
            headerRowIndex = headerIndex,
            columnMapping = mapping,
            outcomes = outcomes,
            declaredIncome = parseHeaderStat(preamble, "收入"),
            declaredExpense = parseHeaderStat(preamble, "支出"),
            declaredTotalCount = parseTotalCount(preamble),
            warnings = warnings,
        )
    }

    /** 找表头行：归一化后同时有 时间列 + 金额列 + (收支列或类型列)。 */
    private fun findHeaderRow(rows: List<BillTableReader.Row>): Int? {
        for (row in rows.take(MAX_HEADER_SCAN)) {
            val names = row.cells.values.map { normalizeHeader(it) }.toSet()
            val hasTime = columnAliases.getValue("time").any { it in names }
            val hasAmount = columnAliases.getValue("amount").any { it in names }
            val hasKind = columnAliases.getValue("direction").any { it in names } ||
                columnAliases.getValue("type").any { it in names }
            if (hasTime && hasAmount && hasKind) return row.index
        }
        return null
    }

    /** 表头 → 逻辑列号。先精确匹配别名，剩下的列再做包含式兜底。 */
    private fun mapColumns(header: BillTableReader.Row): Map<String, Int> {
        val normalized = header.cells.mapValues { normalizeHeader(it.value) }
        val mapping = mutableMapOf<String, Int>()
        for ((field, aliases) in columnAliases) {
            val hit = normalized.entries.firstOrNull { it.value in aliases }
            if (hit != null) mapping[field] = hit.key
        }
        // 兜底：没匹配上的逻辑列，找包含关键词的表头（跳过已占用的列）
        for ((field, keywords) in fallbackKeywords) {
            if (field in mapping) continue
            val hit = normalized.entries.firstOrNull { (col, name) ->
                col !in mapping.values && keywords.any { name.contains(it) }
            }
            if (hit != null) mapping[field] = hit.key
        }
        return mapping
    }

    private val fallbackKeywords = mapOf(
        "time" to listOf("时间", "日期"),
        "amount" to listOf("金额"),
        "direction" to listOf("收/支"),
        "orderNo" to listOf("单号", "订单号"),
        "counterparty" to listOf("对方"),
        "goods" to listOf("商品"),
        "status" to listOf("状态"),
        "note" to listOf("备注"),
    )

    private fun parseRow(
        row: BillTableReader.Row,
        mapping: Map<String, Int>,
        warnings: MutableList<String>,
    ): RowOutcome {
        fun cell(field: String): String = row.text(mapping[field]).trim()

        // 中性交易（充值/提现/理财等，微信标"中性交易"或"/"）跳过并计数
        val direction = cell("direction")
        if (direction.isNotEmpty() && direction !in setOf("支出", "收入", "收", "支")) {
            return RowOutcome.Neutral(if (direction == "/" || direction == "中性交易") "中性交易" else direction)
        }

        val kind = resolveKind(direction, cell("type"))
            ?: return RowOutcome.Failed(row.index, "认不出收支方向（收/支=「$direction」，类型=「${cell("type")}」）")

        val amountRaw = cell("amount")
        val amount = parseAmount(amountRaw)
            ?: return RowOutcome.Failed(row.index, "金额认不出来：「$amountRaw」")
        if (amount <= 0) return RowOutcome.Failed(row.index, "金额不是正数：「$amountRaw」")
        if (hasMoreThanTwoDecimals(amountRaw)) {
            warnings.add("第${row.index + 1}行金额「$amountRaw」小数超过两位，已四舍五入到分")
        }

        val timeRaw = cell("time")
        val occurredAt = parseTime(timeRaw, isDateSerial = mapping["time"] in row.dateSerials)
            ?: return RowOutcome.Failed(row.index, "时间认不出来：「$timeRaw」")

        val orderNo = cell("orderNo").takeIf { it.isNotEmpty() && it != "/" } ?: ""
        val counterparty = cell("counterparty").takeIf { it != "/" } ?: ""
        val merchant = counterparty.ifEmpty { cell("merchant").takeIf { it != "/" } ?: "" }
        val goods = cell("goods").takeIf { it != "/" } ?: ""
        val note = cell("note").takeIf { it != "/" } ?: ""

        return RowOutcome.Ok(
            ImportedTxn(
                kind = kind,
                amountCents = amount,
                occurredAt = occurredAt,
                merchant = merchant,
                note = note,
                typeText = cell("type"),
                goods = goods,
                orderNo = orderNo,
                categoryName = cell("category"),
                rowIndex = row.index,
            )
        )
    }

    /** 方向：优先收/支列；没有就按类型列猜（本 App CSV 的"类型"直接是支出/收入）。 */
    private fun resolveKind(direction: String, typeText: String): TxnKind? {
        return when (direction) {
            "支出", "支" -> TxnKind.EXPENSE
            "收入", "收" -> TxnKind.INCOME
            else -> when (typeText) {
                "支出", "支" -> TxnKind.EXPENSE
                "收入", "收" -> TxnKind.INCOME
                else -> null
            }
        }
    }

    /**
     * 金额文本 → 分。先走 Money 的标准解析；超过两位小数的（个别导出会有
     * 三位小数）四舍五入到分并记 warning——账单金额宁可提示也不静默丢行。
     */
    internal fun parseAmount(raw: String): Long? {
        if (raw.isBlank()) return null
        Money.parseYuanToCents(raw)?.let { return it }
        val cleaned = raw.trim()
            .replace("¥", "").replace("￥", "").replace("元", "")
            .replace(",", "").replace(" ", "").replace("\u00A0", "")
        if (!Regex("""^[+-]?\d+(\.\d+)?$""").matches(cleaned)) return null
        return try {
            BigDecimal(cleaned).movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact()
        } catch (_: ArithmeticException) {
            null
        } catch (_: NumberFormatException) {
            null
        }
    }

    private fun hasMoreThanTwoDecimals(raw: String): Boolean {
        val cleaned = raw.replace(",", "").replace("¥", "").replace("￥", "").replace("元", "").trim()
        val dot = cleaned.indexOf('.')
        return dot >= 0 && cleaned.length - dot - 1 > 2
    }

    private val dateTimeFormatters = listOf(
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
        DateTimeFormatter.ofPattern("yyyy-M-d H:mm:ss"),
        DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss"),
        DateTimeFormatter.ofPattern("yyyy/M/d H:mm:ss"),
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"),
        DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm"),
    )

    private val dateOnlyFormatters = listOf(
        DateTimeFormatter.ofPattern("yyyy-MM-dd"),
        DateTimeFormatter.ofPattern("yyyy-M-d"),
        DateTimeFormatter.ofPattern("yyyy/MM/dd"),
        DateTimeFormatter.ofPattern("yyyy/M/d"),
    )

    /**
     * 时间解析：文本日期（到秒/到分/只有日期）或 Excel 日期序列号。
     * isDateSerial=true 表示这格在 xlsx 里带日期样式，纯数字才当序列号转，
     * 免得把订单号之类的长数字误当日期。
     */
    internal fun parseTime(raw: String, isDateSerial: Boolean = false): LocalDateTime? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        for (fmt in dateTimeFormatters) {
            runCatching { return LocalDateTime.parse(text, fmt) }
        }
        for (fmt in dateOnlyFormatters) {
            runCatching { return LocalDate.parse(text, fmt).atStartOfDay() }
        }
        // Excel 序列号：从 1899-12-30 起算的天数（含小数部分=当天时刻）
        val serial = text.toDoubleOrNull() ?: return null
        if (serial < 1 || serial > 2_958_465) return null // 1900-01-01 ~ 9999-12-31 之外不认
        if (!isDateSerial && serial < 20_000) return null // 没日期样式的小数字不猜（1954 年以前）
        return excelSerialToDateTime(serial)
    }

    /** Excel 序列号 → 日期时间。1899-12-30 为第 0 天（兼容 Excel 的 1900 闰年 bug）。 */
    internal fun excelSerialToDateTime(serial: Double): LocalDateTime {
        val days = Math.floor(serial).toLong()
        val fraction = serial - days
        // 一天的毫秒数四舍五入到秒，避免浮点尾巴差出 1 秒
        val millisOfDay = Math.round(fraction * 86_400_000.0)
        val base = LocalDate.of(1899, 12, 30).plusDays(days)
        return base.atStartOfDay().plusNanos(millisOfDay * 1_000_000L)
    }

    // ---------- 抬头对账信息 ----------

    private val statRegex = Regex("""(收入|支出)[：:]\s*(\d+)\s*笔\s*([0-9]+(?:\.[0-9]+)?)\s*元""")
    private val totalRegex = Regex("""共\s*(\d+)\s*笔""")

    private fun parseHeaderStat(preamble: List<BillTableReader.Row>, label: String): HeaderStat? {
        for (row in preamble) {
            for (text in row.cells.values) {
                val match = statRegex.find(text) ?: continue
                if (match.groupValues[1] != label) continue
                val count = match.groupValues[2].toIntOrNull() ?: continue
                val cents = Money.parseYuanToCents(match.groupValues[3]) ?: continue
                return HeaderStat(count, cents)
            }
        }
        return null
    }

    private fun parseTotalCount(preamble: List<BillTableReader.Row>): Int? {
        for (row in preamble) {
            for (text in row.cells.values) {
                totalRegex.find(text)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
            }
        }
        return null
    }

    /**
     * 对账校验：解析出的收支笔数/金额 vs 抬头声明。只生成提示文本，不阻断导入。
     * 抬头没写（支付宝/本 App CSV）就不校验。
     */
    fun reconciliationNotes(result: Result): List<String> {
        val notes = mutableListOf<String>()
        val txns = result.okTxns
        val income = txns.filter { it.kind == TxnKind.INCOME }
        val expense = txns.filter { it.kind == TxnKind.EXPENSE }
        result.declaredIncome?.let { declared ->
            val sum = income.sumOf { it.amountCents }
            if (income.size != declared.count || sum != declared.cents) {
                notes.add(
                    "对账提示：文件抬头写收入 ${declared.count} 笔 ${Money.formatCents(declared.cents)} 元，" +
                        "实际解析到 ${income.size} 笔 ${Money.formatCents(sum)} 元，请核对"
                )
            }
        }
        result.declaredExpense?.let { declared ->
            val sum = expense.sumOf { it.amountCents }
            if (expense.size != declared.count || sum != declared.cents) {
                notes.add(
                    "对账提示：文件抬头写支出 ${declared.count} 笔 ${Money.formatCents(declared.cents)} 元，" +
                        "实际解析到 ${expense.size} 笔 ${Money.formatCents(sum)} 元，请核对"
                )
            }
        }
        result.declaredTotalCount?.let { total ->
            val parsed = result.outcomes.size
            if (parsed != total) {
                notes.add("对账提示：文件抬头写共 $total 笔记录，实际解析到 $parsed 行，请核对")
            }
        }
        return notes
    }
}
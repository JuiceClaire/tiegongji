package com.tiegongji88.data.export

import com.tiegongji88.core.Dates
import com.tiegongji88.core.Money
import com.tiegongji88.data.db.CategoryEntity
import com.tiegongji88.data.db.TxnEntity
import com.tiegongji88.data.model.TxnKind

/**
 * CSV 导出。目标是「Excel / WPS 双击就能正常打开」：
 * - 写 UTF-8 BOM，否则 Excel 认不出中文会乱码
 * - 字段里的逗号、引号、换行按 RFC4180 转义
 * - 金额写成两位小数的元，方便直接求和
 */
object CsvExporter {

    private const val BOM = "\uFEFF"

    private val header = listOf(
        "日期", "类型", "分类", "金额(元)", "商家", "备注", "来源",
    )

    fun export(txns: List<TxnEntity>, categories: List<CategoryEntity>): String {
        val nameById = categories.associate { it.id to it.name }
        val sb = StringBuilder(BOM)
        sb.append(header.joinToString(",")).append("\r\n")
        txns.forEach { txn ->
            val row = listOf(
                Dates.fromEpochMillis(txn.occurredAt).toString(),
                if (txn.kind == TxnKind.EXPENSE) "支出" else "收入",
                nameById[txn.categoryId] ?: "未分类",
                Money.formatCents(txn.amountCents),
                txn.merchant,
                txn.note,
                sourceLabel(txn),
            )
            sb.append(row.joinToString(",") { escape(it) }).append("\r\n")
        }
        return sb.toString()
    }

    private fun sourceLabel(txn: TxnEntity): String = when (txn.source.name) {
        "MANUAL" -> "手动"
        "ACCESSIBILITY" -> "读屏自动"
        "NOTIFICATION" -> "通知自动"
        "OCR" -> "截图识别"
        "IMPORT" -> "导入"
        else -> txn.source.name
    }

    /** RFC4180：含逗号/引号/换行就用引号包起来，内部引号翻倍。 */
    private fun escape(field: String): String {
        val needsQuote = field.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        return if (needsQuote) "\"" + field.replace("\"", "\"\"") + "\"" else field
    }

    fun fileName(now: Long = System.currentTimeMillis()): String {
        val date = Dates.fromEpochMillis(now)
        return "88铁公鸡账单-$date.csv"
    }
}
package com.tiegongji.data.io

import com.tiegongji.capture.importbill.Csv
import com.tiegongji.core.time.Time
import com.tiegongji.domain.model.Txn
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.time.ZoneId

/** CSV 导出：UTF-8 带 BOM，Excel 直接打开不乱码 */
object TxnCsvExporter {

    private val HEADER = listOf("日期", "时间", "收支", "金额", "分类", "账户", "商户", "备注", "来源", "场景")

    fun write(output: OutputStream, txns: List<Txn>, zone: ZoneId) {
        output.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
        val writer = OutputStreamWriter(output, Charsets.UTF_8)
        writer.write(Csv.join(HEADER))
        writer.write("\r\n")
        for (txn in txns) {
            val row = listOf(
                Time.formatDate(txn.occurredAt, zone),
                Time.formatTime(txn.occurredAt, zone),
                txn.direction.cn,
                com.tiegongji.core.money.Money.formatPlain(kotlin.math.abs(txn.amountCents)),
                txn.category.orEmpty(),
                txn.account.orEmpty(),
                txn.merchant.orEmpty(),
                txn.note.orEmpty(),
                txn.source.cn,
                txn.scene.cn,
            )
            writer.write(Csv.join(row))
            writer.write("\r\n")
        }
        writer.flush()
    }
}

package com.tiegongji88.data.importer

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.LocalDateTime
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 账单表格解析器测试：表头定位、微信/支付宝/本App CSV 三种格式、
 * 日期序列号、金额、中性交易、对账校验。
 */
class BillTableParserTest {

    // ---------- 测试用表格构造 ----------

    private fun row(index: Int, vararg cells: String): BillTableReader.Row =
        BillTableReader.Row(index, cells.withIndex().filter { it.value.isNotEmpty() }.associate { it.index to it.value })

    private val wechatHeader = listOf(
        "交易时间", "交易类型", "交易对方", "商品", "收/支", "金额(元)",
        "支付方式", "当前状态", "交易单号", "商户单号", "备注",
    )

    private fun wechatRows(vararg data: List<String>): List<BillTableReader.Row> =
        listOf(row(17, *wechatHeader.toTypedArray())) + data.mapIndexed { i, d -> row(18 + i, *d.toTypedArray()) }

    private fun wechatTxnRow(
        time: String = "2026-11-30 09:59:53",
        type: String = "商户消费",
        party: String = "测试商家",
        goods: String = "测试商品",
        direction: String = "支出",
        amount: String = "16.09",
        orderNo: String = "4500000000202611280000000001",
        note: String = "/",
    ) = listOf(time, type, party, goods, direction, amount, "零钱", "支付成功", orderNo, "/", note)

    // ---------- 表头定位与列映射 ----------

    @Test
    fun `微信表头在第18行也能自动定位不写死行号`() {
        val rows = listOf(row(0, "微信支付账单明细"), row(5, "共1笔记录")) +
            wechatRows(wechatTxnRow())
        val result = BillTableParser.parse(rows)
        assertEquals(17, result.headerRowIndex)
        assertEquals(1, result.okTxns.size)
    }

    @Test
    fun `微信11列全部映射正确`() {
        val result = BillTableParser.parse(wechatRows(wechatTxnRow()))
        val m = result.columnMapping
        assertEquals(0, m["time"])
        assertEquals(1, m["type"])
        assertEquals(2, m["counterparty"])
        assertEquals(3, m["goods"])
        assertEquals(4, m["direction"])
        assertEquals(5, m["amount"])
        assertEquals(6, m["payMethod"])
        assertEquals(7, m["status"])
        assertEquals(8, m["orderNo"])
        assertEquals(9, m["merchantOrderNo"])
        assertEquals(10, m["note"])
    }

    @Test
    fun `支付宝表头模糊映射`() {
        val header = listOf(
            "交易时间", "交易分类", "交易对方", "商品说明", "收/支", "金额",
            "收/付款方式", "交易状态", "交易订单号", "商家订单号", "备注",
        )
        val data = listOf(
            "2026-11-28 12:30:00", "餐饮美食", "肯德基", "午餐套餐", "支出", "39.50",
            "余额宝", "交易成功", "2026112822001400001", "M20261128", "/",
        )
        val rows = listOf(row(4, *header.toTypedArray()), row(5, *data.toTypedArray()))
        val result = BillTableParser.parse(rows)
        assertEquals(4, result.headerRowIndex)
        val txn = result.okTxns.single()
        assertEquals(3950L, txn.amountCents)
        assertEquals("肯德基", txn.merchant)
        assertEquals("午餐套餐", txn.goods)
        assertEquals("2026112822001400001", txn.orderNo)
        assertEquals("餐饮美食", txn.typeText)
        assertEquals(LocalDateTime.of(2026, 11, 28, 12, 30, 0), txn.occurredAt)
    }

    @Test
    fun `本App的CSV导出能读回来`() {
        val csv = "\uFEFF日期,类型,分类,金额(元),商家,备注,来源\r\n" +
            "2026-12-13,支出,餐饮,32.50,测试餐厅,午饭,手动\r\n" +
            "2026-12-14,收入,工资,8000.00,公司,12月工资,手动\r\n"
        val rows = CsvTableReader.read(csv)
        val result = BillTableParser.parse(rows)
        assertEquals(0, result.headerRowIndex)
        assertEquals(2, result.okTxns.size)
        val expense = result.okTxns[0]
        assertEquals(3250L, expense.amountCents)
        assertEquals("餐饮", expense.categoryName)
        assertEquals("测试餐厅", expense.merchant)
        assertEquals("午饭", expense.note)
        assertEquals(LocalDateTime.of(2026, 12, 13, 0, 0), expense.occurredAt)
        val income = result.okTxns[1]
        assertEquals(com.tiegongji88.data.model.TxnKind.INCOME, income.kind)
        assertEquals(800000L, income.amountCents)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `没有表头的文件要拒绝`() {
        BillTableParser.parse(listOf(row(0, "随便", "什么"), row(1, "1", "2")))
    }

    // ---------- 单元格语义 ----------

    @Test
    fun `中性交易和斜杠跳过并计数`() {
        val rows = wechatRows(
            wechatTxnRow(direction = "中性交易", type = "零钱提现", orderNo = "n1"),
            wechatTxnRow(direction = "/", type = "理财通购买", orderNo = "n2"),
            wechatTxnRow(orderNo = "ok1"),
        )
        val result = BillTableParser.parse(rows)
        assertEquals(2, result.neutralCount)
        assertEquals(1, result.okTxns.size)
    }

    @Test
    fun `Excel日期序列号转到秒`() {
        val timeRow = BillTableReader.Row(18, mapOf(0 to "46356.41658564815", 4 to "支出", 5 to "50", 8 to "x1"))
        timeRow.dateSerials = setOf(0)
        val rows = listOf(row(17, *wechatHeader.toTypedArray()), timeRow)
        val txn = BillTableParser.parse(rows).okTxns.single()
        assertEquals(LocalDateTime.of(2026, 11, 30, 9, 59, 53), txn.occurredAt)
    }

    @Test
    fun `文本日期带斜杠格式也认`() {
        val txn = BillTableParser.parse(wechatRows(wechatTxnRow(time = "2026/11/30 9:59:53"))).okTxns.single()
        assertEquals(LocalDateTime.of(2026, 11, 30, 9, 59, 53), txn.occurredAt)
    }

    @Test
    fun `只有日期没有时刻按当天零点`() {
        val txn = BillTableParser.parse(wechatRows(wechatTxnRow(time = "2026-11-30"))).okTxns.single()
        assertEquals(LocalDateTime.of(2026, 11, 30, 0, 0), txn.occurredAt)
    }

    @Test
    fun `金额字符串元转分`() {
        val rows = wechatRows(
            wechatTxnRow(amount = "50", orderNo = "a"),
            wechatTxnRow(amount = "16.09", orderNo = "b"),
            wechatTxnRow(amount = "¥1,234.56", orderNo = "c"),
        )
        val txns = BillTableParser.parse(rows).okTxns
        assertEquals(listOf(5000L, 1609L, 123456L), txns.map { it.amountCents })
    }

    @Test
    fun `三位小数金额四舍五入到分并给警告`() {
        val result = BillTableParser.parse(wechatRows(wechatTxnRow(amount = "1.005")))
        assertEquals(101L, result.okTxns.single().amountCents)
        assertEquals(1, result.warnings.size)
    }

    @Test
    fun `坏金额坏时间进失败带原因`() {
        val rows = wechatRows(
            wechatTxnRow(amount = "abc", orderNo = "bad1"),
            wechatTxnRow(time = "不是时间", orderNo = "bad2"),
            wechatTxnRow(amount = "0", orderNo = "bad3"),
        )
        val result = BillTableParser.parse(rows)
        assertEquals(3, result.failures.size)
        assertEquals(0, result.okTxns.size)
        assertTrue(result.failures[0].reason.contains("金额"))
        assertTrue(result.failures[1].reason.contains("时间"))
    }

    @Test
    fun `备注斜杠当空_商品和对方落位`() {
        val txn = BillTableParser.parse(
            wechatRows(wechatTxnRow(party = "示例联系人A (~示~)", goods = "转账备注:示例保险备注", note = "/"))
        ).okTxns.single()
        assertEquals("示例联系人A (~示~)", txn.merchant)
        assertEquals("转账备注:示例保险备注", txn.goods)
        assertEquals("", txn.note)
    }

    @Test
    fun `表尾合计行不当账单`() {
        val rows = wechatRows(wechatTxnRow()) + listOf(row(19, "合计", "", "", "", "", "16.09"))
        val result = BillTableParser.parse(rows)
        assertEquals(1, result.outcomes.size)
    }

    // ---------- 对账 ----------

    @Test
    fun `抬头声明解析正确`() {
        val preamble = listOf(
            row(0, "微信支付账单明细"),
            row(6, "共30笔记录"),
            row(7, "收入：3笔 2410.00元"),
            row(8, "支出：27笔 1558.13元"),
        )
        val result = BillTableParser.parse(preamble + wechatRows(wechatTxnRow()))
        assertEquals(3, result.declaredIncome?.count)
        assertEquals(241000L, result.declaredIncome?.cents)
        assertEquals(27, result.declaredExpense?.count)
        assertEquals(155813L, result.declaredExpense?.cents)
        assertEquals(30, result.declaredTotalCount)
    }

    @Test
    fun `对账不一致给提示但不阻断`() {
        val preamble = listOf(row(7, "收入：3笔 2410.00元"), row(8, "支出：27笔 1558.13元"))
        val result = BillTableParser.parse(preamble + wechatRows(wechatTxnRow(amount = "16.09")))
        val notes = BillTableParser.reconciliationNotes(result)
        assertTrue(notes.any { it.contains("支出") && it.contains("请核对") })
        // 不一致不影响解析结果
        assertEquals(1, result.okTxns.size)
    }

    @Test
    fun `对账一致没提示`() {
        val preamble = listOf(row(8, "支出：1笔 16.09元"))
        val result = BillTableParser.parse(preamble + wechatRows(wechatTxnRow(amount = "16.09")))
        assertTrue(BillTableParser.reconciliationNotes(result).isEmpty())
    }

    // ---------- CSV 细节 ----------

    @Test
    fun `CSV引号里的逗号和换行不拆行`() {
        val csv = "日期,类型,分类,金额(元),商家,备注,来源\r\n" +
            "2026-12-13,支出,餐饮,32.50,\"餐厅,分店\",\"第一行\n第二行\",手动\r\n"
        val rows = CsvTableReader.read(csv)
        assertEquals(2, rows.size)
        assertEquals("餐厅,分店", rows[1].text(4))
        assertEquals("第一行\n第二行", rows[1].text(5))
    }

    @Test
    fun `CSV双写引号还原`() {
        val rows = CsvTableReader.read("a,b\r\n\"他说\"\"好\"\"\",x\r\n")
        assertEquals("他说\"好\"", rows[1].text(0))
    }

    // ---------- 日期工具边界 ----------

    @Test
    fun `序列号边界_1900年附近`() {
        // Excel 的 1900 闰年 bug：第 60 天对应不存在的 1900-02-29，统一按 1899-12-30 起算
        assertEquals(LocalDateTime.of(1900, 1, 1, 0, 0), BillTableParser.excelSerialToDateTime(2.0))
        assertEquals(LocalDateTime.of(2026, 11, 30, 0, 0), BillTableParser.excelSerialToDateTime(46356.0))
    }

    @Test
    fun `没日期样式的裸数字不瞎当日期`() {
        assertEquals(null, BillTableParser.parseTime("123", isDateSerial = false))
        assertEquals(null, BillTableParser.parseTime("", isDateSerial = true))
    }
}
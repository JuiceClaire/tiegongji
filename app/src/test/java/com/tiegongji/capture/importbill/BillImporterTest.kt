package com.tiegongji.capture.importbill

import com.tiegongji.domain.model.Direction
import com.tiegongji.domain.parse.RuleSet
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BillImporterTest {

    private val rules: RuleSet = run {
        val stream = javaClass.classLoader!!.getResourceAsStream("rules/rules.json")!!
        RuleSet.fromJson(JSONObject(stream.bufferedReader(Charsets.UTF_8).use { it.readText() }))
    }

    private val importer = BillImporter(rules)

    @Test
    fun parsesWechatBillWithPreamble() {
        val csv = buildString {
            appendLine("微信支付账单明细,,,,,,,,,,")
            appendLine("微信昵称：[测试],,,,,,,,,,")
            appendLine("起始时间：[2026-11-01 00:00:00],,,,,,,,,,")
            appendLine(",,,,,,,,,,")
            appendLine("交易时间,交易类型,交易对方,商品,收/支,金额(元),支付方式,当前状态,交易单号,商户单号,备注")
            appendLine("2026-11-02 12:30:00,商户消费,星巴克,咖啡,支出,¥23.50,零钱,支付成功,1001,2001,")
            appendLine("2026-11-03 08:00:00,转账,张三,转账,收入,¥100.00,零钱,已存入零钱,1002,2002,")
            appendLine("2026-11-04 09:00:00,商户消费,美团,外卖,支出,¥30.00,零钱,已全额退款,1003,2003,")
            appendLine("----------------------微信支付账单明细列表--------------------")
        }

        val result = importer.parse(csv.toByteArray(Charsets.UTF_8))

        assertEquals(BillFormat.WECHAT, result.format)
        assertEquals("只应解析 2 条有效账单", 2, result.rows.size)
        assertTrue("全额退款行应被跳过", result.skipped == 1)

        val first = result.rows[0]
        assertEquals(-2350L, first.amountCents)
        assertEquals(Direction.EXPENSE, first.direction)
        assertEquals("星巴克", first.merchant)
        assertEquals("餐饮", first.category)
        assertEquals("微信零钱", first.account)

        val second = result.rows[1]
        assertEquals(10000L, second.amountCents)
        assertEquals(Direction.INCOME, second.direction)
    }

    @Test
    fun parsesAlipayBillInGb18030() {
        val csv = buildString {
            appendLine("支付宝交易记录明细查询")
            appendLine("账号:[test@example.com]")
            appendLine("---------------------------------交易记录明细列表------------------------------------")
            appendLine("交易时间,交易分类,交易对方,对方账号,商品说明,收/支,金额,收/付款方式,交易状态,交易订单号,商家订单号,备注")
            appendLine("2026-11-05 18:00:00,餐饮美食,肯德基,abc,套餐,支出,35.00,余额宝,交易成功,3001,4001,")
            appendLine("2026-11-06 10:00:00,转账红包,李四,def,转账,收入,50.00,余额,交易成功,3002,4002,")
        }
        val bytes = csv.toByteArray(charset("GB18030"))

        val result = importer.parse(bytes)

        assertEquals(BillFormat.ALIPAY, result.format)
        assertEquals(2, result.rows.size)
        assertEquals(-3500L, result.rows[0].amountCents)
        assertEquals(Direction.INCOME, result.rows[1].direction)
        assertEquals("支付宝", result.rows[1].account)
    }

    @Test
    fun unknownFileReturnsFailure() {
        val result = importer.parse("hello world".toByteArray())
        assertEquals(BillFormat.UNKNOWN, result.format)
        assertTrue(result.failures.isNotEmpty())
    }

    @Test
    fun dedupeKeyIsStableAcrossParses() {
        val csv = buildString {
            appendLine("交易时间,交易对方,收/支,金额(元),支付方式,当前状态")
            appendLine("2026-11-02 12:30:00,星巴克,支出,¥23.50,零钱,支付成功")
        }
        val first = importer.parse(csv.toByteArray())
        val second = importer.parse(csv.toByteArray())
        assertEquals(first.rows[0].dedupeKey, second.rows[0].dedupeKey)
    }
}

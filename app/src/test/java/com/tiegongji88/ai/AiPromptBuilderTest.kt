package com.tiegongji88.ai

import com.tiegongji88.data.model.TxnKind
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiPromptBuilderTest {
    private val block = listOf(
        AiOcrLine(0, "示例商店", 0.97f, 10f, 10f, 400f, 40f),
        AiOcrLine(1, "12月12日下午4:01", 0.96f, 10f, 50f, 400f, 80f),
        AiOcrLine(2, "付款成功", 0.96f, 10f, 90f, 400f, 120f),
        AiOcrLine(3, "￥19.38", 0.98f, 10f, 130f, 400f, 180f),
    )

    @Test
    fun `视觉块提示词一次只问一笔订单并带示例`() {
        val prompt = AiPromptBuilder.buildBlockPrompt(block)
        assertTrue(prompt.contains("提取一笔订单"))
        assertTrue(prompt.contains("如果这段不是订单"))
        assertTrue(prompt.contains("示例答案"))
        assertTrue(prompt.contains("不要选订单金额、原价、立减、优惠、红包、积分"))
        assertTrue(prompt.contains("示例商店"))
        assertTrue(prompt.contains("￥19.38"))
        assertFalse(prompt.contains("amountPaid"))
        assertFalse(prompt.contains("PAYMENT_ANCHOR"))
    }

    @Test
    fun `视觉块 Schema 只有四个基础字段且不含数组`() {
        val schema = JSONObject(AiPromptBuilder.buildBlockSchema())
        assertFalse(schema.getBoolean("additionalProperties"))
        assertEquals(
            setOf("amount", "merchant", "date", "kind"),
            schema.getJSONObject("properties").keys().asSequence().toSet(),
        )
        val kindEnum = schema.getJSONObject("properties").getJSONObject("kind").getJSONArray("enum")
        assertEquals(listOf("expense", "income"), (0 until kindEnum.length()).map { kindEnum.getString(it) })
        assertFalse(schema.toString().contains("array"))
    }

    @Test
    fun `全称提示只提供标签附近的小上下文`() {
        val context = listOf(
            AiOcrLine(23, "收款方全称", 0.99f, 70f, 1659f, 250f, 1700f),
            AiOcrLine(24, "示例市示例食品超市", 0.99f, 340f, 1661f, 760f, 1702f),
            AiOcrLine(25, "更多", 0.90f, 480f, 1734f, 560f, 1770f),
        )
        val prompt = AiPromptBuilder.buildLegalPrompt(context)
        assertTrue(prompt.contains("原样抄写"))
        assertTrue(prompt.contains("收款方全称"))
        assertTrue(prompt.contains("示例市示例食品超市"))
        val schema = JSONObject(AiPromptBuilder.buildLegalSchema())
        assertEquals(
            setOf("legalMerchant"),
            schema.getJSONObject("properties").keys().asSequence().toSet(),
        )
    }

    @Test
    fun `分类候选仍按支出在前并去重`() {
        val choices = AiPromptBuilder.categoryChoices(
            listOf(
                AiCategoryOption("工资", TxnKind.INCOME),
                AiCategoryOption("购物", TxnKind.EXPENSE),
                AiCategoryOption("购物", TxnKind.EXPENSE),
                AiCategoryOption("其他", TxnKind.EXPENSE),
            ),
        )
        assertEquals(listOf("其他", "购物", "工资"), choices.map { it.name })
    }
}

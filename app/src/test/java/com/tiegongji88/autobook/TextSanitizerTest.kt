package com.tiegongji88.autobook

import com.tiegongji88.autobook.core.TextSanitizer
import com.tiegongji88.autobook.model.RuleConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** AC-08：导航词移除；重复行去重；密码节点不采集；空白规范化；截断；过短忽略。 */
class TextSanitizerTest {

    @Test
    fun `导航词整行精确匹配被移除`() {
        val nodes = linesToNodes(listOf("返回", "支付成功", "¥25.80", "详情"))
        val text = TextSanitizer.sanitize(nodes)
        assertFalse(text.contains("返回"))
        assertFalse(text.lines().contains("详情"))
        assertTrue(text.contains("支付成功"))
    }

    @Test
    fun `导航词只在整行精确匹配时移除 不影响含词长句`() {
        val nodes = linesToNodes(listOf("返回键说明文字整行"))
        assertTrue(TextSanitizer.sanitize(nodes).contains("返回键说明文字整行"))
    }

    @Test
    fun `重复行保序去重只保留第一次`() {
        val nodes = linesToNodes(listOf("支付成功", "¥25.80", "支付成功"))
        val text = TextSanitizer.sanitize(nodes)
        assertEquals(listOf("支付成功", "¥25.80"), text.lines())
    }

    @Test
    fun `密码节点及其子树整棵跳过`() {
        val nodes = listOf(
            node(text = "支付成功"),
            node(text = "密码输入框", isPassword = true, children = listOf(node(text = "密码内容泄露测试"))),
        )
        val text = TextSanitizer.sanitize(nodes)
        assertFalse(text.contains("密码"))
        assertTrue(text.contains("支付成功"))
    }

    @Test
    fun `contentDescription 也会被采集`() {
        val nodes = listOf(node(text = null, desc = "收款成功 金额一百元"))
        assertTrue(TextSanitizer.sanitize(nodes).contains("收款成功"))
    }

    @Test
    fun `空白规范化 NFKC 全角转半角并折叠空格`() {
        // 文档 6.3：连续空白折叠为单空格，所以 ￥ 与数字之间保留一个空格（正则两种都认）`r`n        assertEquals("¥ 25.80", TextSanitizer.normalizeLine("  ￥  25．80  "))
        val nodes = linesToNodes(listOf("支付    成功"))
        assertEquals("支付 成功", TextSanitizer.sanitize(nodes))
    }

    @Test
    fun `超过2000字按行截断不腰斩金额`() {
        val rules = RuleConfig()
        // 每行 12 字符，220 行 = 2640 字符 + 换行，必须截到 ≤2000 且以完整行结尾
        val longLine = "这是一行足够长的测试文本内容"
        val lines = (1..220).map { "$longLine 第${it}行" }
        val text = TextSanitizer.sanitize(linesToNodes(lines), rules)
        assertTrue(text.length <= rules.maxTextChars)
        // 截断处一定是整行：按行截断保证每行都以「行」结尾，不会出现半截行
        assertTrue(text.lines().all { it.endsWith("行") })
    }

    @Test
    fun `单行超长才硬截`() {
        val rules = RuleConfig(maxTextChars = 100)
        val text = TextSanitizer.sanitize(linesToNodes(listOf("字".repeat(300))), rules)
        assertEquals(100, text.length)
    }

    @Test
    fun `少于4个字符返回空串`() {
        assertEquals("", TextSanitizer.sanitize(linesToNodes(listOf("好"))))
        // 全是导航词 → 清洗后为空 → 同样返回空串
        assertEquals("", TextSanitizer.sanitize(linesToNodes(listOf("返回", "关闭"))))
    }

    @Test
    fun `空白与全空节点不采集`() {
        val nodes = listOf(node(text = "   ", desc = " "), node(text = null))
        assertEquals("", TextSanitizer.sanitize(nodes))
        assertTrue(TextSanitizer.collectLines(nodes).isEmpty())
    }
}
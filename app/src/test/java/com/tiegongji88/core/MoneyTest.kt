package com.tiegongji88.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MoneyTest {

    @Test
    fun `整数元`() {
        assertEquals(3200L, Money.parseYuanToCents("32"))
    }

    @Test
    fun `一位小数补零`() {
        assertEquals(3250L, Money.parseYuanToCents("32.5"))
    }

    @Test
    fun `两位小数`() {
        assertEquals(3250L, Money.parseYuanToCents("32.50"))
    }

    @Test
    fun `带货币符号和元字`() {
        assertEquals(3250L, Money.parseYuanToCents("¥32.50"))
        assertEquals(3250L, Money.parseYuanToCents("￥32.50"))
        assertEquals(3250L, Money.parseYuanToCents("32.50元"))
    }

    @Test
    fun `带千分位逗号`() {
        assertEquals(123456L, Money.parseYuanToCents("1,234.56"))
    }

    @Test
    fun `前后空格和全角空格`() {
        assertEquals(100L, Money.parseYuanToCents("  1.00  "))
        assertEquals(100L, Money.parseYuanToCents(" 1.00"))
    }

    @Test
    fun `零`() {
        assertEquals(0L, Money.parseYuanToCents("0"))
        assertEquals(0L, Money.parseYuanToCents("0.00"))
    }

    @Test
    fun `负数能解析`() {
        assertEquals(-1230L, Money.parseYuanToCents("-12.3"))
    }

    @Test
    fun `超过两位小数拒绝`() {
        assertNull(Money.parseYuanToCents("32.505"))
    }

    @Test
    fun `空白和乱码拒绝`() {
        assertNull(Money.parseYuanToCents(null))
        assertNull(Money.parseYuanToCents(""))
        assertNull(Money.parseYuanToCents("   "))
        assertNull(Money.parseYuanToCents("abc"))
        assertNull(Money.parseYuanToCents("¥"))
        assertNull(Money.parseYuanToCents("支付成功"))
    }

    @Test
    fun `多个小数点拒绝`() {
        assertNull(Money.parseYuanToCents("1.2.3"))
    }

    @Test
    fun `只有小数点拒绝`() {
        assertNull(Money.parseYuanToCents("."))
        assertNull(Money.parseYuanToCents(".5"))
    }

    @Test
    fun `科学计数法拒绝`() {
        assertNull(Money.parseYuanToCents("1e3"))
    }

    @Test
    fun `超大金额不溢出`() {
        // 一亿元 = 100亿分，Long 装得下
        assertEquals(10_000_000_000L, Money.parseYuanToCents("100000000.00"))
    }

    @Test
    fun `格式化固定两位`() {
        assertEquals("32.50", Money.formatCents(3250))
        assertEquals("0.05", Money.formatCents(5))
        assertEquals("0.00", Money.formatCents(0))
        assertEquals("100.00", Money.formatCents(10000))
    }

    @Test
    fun `格式化负数`() {
        assertEquals("-12.30", Money.formatCents(-1230))
    }

    @Test
    fun `显示带符号`() {
        assertEquals("¥32.50", Money.display(3250))
    }

    @Test
    fun `解析和格式化互为逆运算`() {
        listOf(0L, 1L, 99L, 100L, 3250L, 123456L, 999999999L).forEach { cents ->
            assertEquals(cents, Money.parseYuanToCents(Money.formatCents(cents)))
        }
    }
}
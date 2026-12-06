package com.tiegongji.core.money

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MoneyTest {

    @Test
    fun parseHandlesSymbolsAndThousandsSeparators() {
        assertEquals(123456L, Money.parseToCents("¥1,234.56"))
        assertEquals(123456L, Money.parseToCents("1,234.56"))
        assertEquals(120000L, Money.parseToCents("1200元"))
        assertEquals(2300L, Money.parseToCents("23"))
        assertEquals(50L, Money.parseToCents("0.5"))
        assertEquals(1L, Money.parseToCents("0.01"))
    }

    @Test
    fun parseRejectsGarbage() {
        assertNull(Money.parseToCents("abc"))
        assertNull(Money.parseToCents(""))
        assertNull(Money.parseToCents("1.234"))
    }

    @Test
    fun formatUsesCentsAndSign() {
        assertEquals("¥23.50", Money.format(2350))
        assertEquals("-¥23.50", Money.format(-2350))
        assertEquals("¥0.01", Money.format(1))
        assertEquals("1,234.56", Money.formatPlain(123456))
    }
}

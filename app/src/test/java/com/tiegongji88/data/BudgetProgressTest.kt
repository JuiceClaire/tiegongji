package com.tiegongji88.data

import com.tiegongji88.data.db.BudgetEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BudgetProgressTest {

    private fun progress(limit: Long, spent: Long, categoryId: Long? = null) = BudgetProgress(
        budget = BudgetEntity(monthKey = "2026-12", categoryId = categoryId, limitCents = limit),
        categoryName = null,
        spentCents = spent,
    )

    @Test
    fun `一半进度`() {
        val p = progress(10000, 5000)
        assertEquals(0.5f, p.ratio, 0.0001f)
        assertFalse(p.overBudget)
        assertEquals(5000L, p.remainingCents)
    }

    @Test
    fun `八成阈值`() {
        val p = progress(10000, 8000)
        assertEquals(0.8f, p.ratio, 0.0001f)
        assertFalse(p.overBudget)
    }

    @Test
    fun `刚好花完不算超支`() {
        val p = progress(10000, 10000)
        assertEquals(1.0f, p.ratio, 0.0001f)
        assertFalse(p.overBudget)
        assertEquals(0L, p.remainingCents)
    }

    @Test
    fun `超支`() {
        val p = progress(10000, 12000)
        assertTrue(p.overBudget)
        assertEquals(-2000L, p.remainingCents)
    }

    @Test
    fun `超支时进度条封顶不溢出`() {
        val p = progress(10000, 50000)
        assertEquals(1.0f, p.ratio, 0.0001f)
    }

    @Test
    fun `零额度不除零`() {
        val p = progress(0, 500)
        assertEquals(0f, p.ratio, 0.0001f)
        assertTrue(p.overBudget)
    }

    @Test
    fun `没花钱`() {
        val p = progress(10000, 0)
        assertEquals(0f, p.ratio, 0.0001f)
        assertEquals(10000L, p.remainingCents)
    }

    @Test
    fun `月份键补零`() {
        assertEquals("2026-01", LedgerRepository.monthKey(java.time.YearMonth.of(2026, 1)))
        assertEquals("2026-12", LedgerRepository.monthKey(java.time.YearMonth.of(2026, 12)))
    }
}
package com.tiegongji88.data.importer

import com.tiegongji88.data.db.CategoryEntity
import com.tiegongji88.data.model.DefaultCategories
import com.tiegongji88.data.model.TxnKind
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 真实微信官方导出账单的集成测试。
 * 样本：research/inbox_wechat_xlsx/wechat_bill_202611.xlsx 的副本
 * （2026年11月，30笔：收入3笔2410.00元，支出27笔1558.13元）。
 * 放在 test/resources 里，./gradlew test 离线可跑。
 */
class WechatXlsxSampleTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    private fun loadSample(): List<BillTableReader.Row> {
        val stream = javaClass.classLoader.getResourceAsStream("wechat_bill_202611.xlsx")
            ?: error("测试资源 wechat_bill_202611.xlsx 不在 classpath")
        return stream.use { BillTableReader.read(it) }
    }

    private fun parseSample() = BillTableParser.parse(loadSample())

    private val categories: List<CategoryEntity> = buildList {
        DefaultCategories.expense.forEachIndexed { i, (name, icon) ->
            add(CategoryEntity(id = i + 1L, name = name, kind = TxnKind.EXPENSE, iconName = icon, sortOrder = i, builtIn = true))
        }
        DefaultCategories.income.forEachIndexed { i, (name, icon) ->
            add(CategoryEntity(id = 100L + i, name = name, kind = TxnKind.INCOME, iconName = icon, sortOrder = i, builtIn = true))
        }
    }

    @Test
    fun `真实样本表头在第18行_11列全映射`() {
        val result = parseSample()
        assertEquals(17, result.headerRowIndex)
        assertEquals(11, result.columnMapping.size)
    }

    @Test
    fun `真实样本30笔全解析_27支出3收入`() {
        val result = parseSample()
        assertEquals(30, result.okTxns.size)
        assertEquals(0, result.failures.size)
        assertEquals(0, result.neutralCount)
        assertEquals(27, result.okTxns.count { it.kind == TxnKind.EXPENSE })
        assertEquals(3, result.okTxns.count { it.kind == TxnKind.INCOME })
    }

    @Test
    fun `真实样本金额合计与抬头一致_对账无提示`() {
        val result = parseSample()
        assertEquals(155813L, result.okTxns.filter { it.kind == TxnKind.EXPENSE }.sumOf { it.amountCents })
        assertEquals(241000L, result.okTxns.filter { it.kind == TxnKind.INCOME }.sumOf { it.amountCents })
        assertTrue(BillTableParser.reconciliationNotes(result).isEmpty())
    }

    @Test
    fun `第一行转账的时间金额对方单号都对`() {
        val first = parseSample().okTxns.first()
        assertEquals(LocalDateTime.of(2026, 11, 30, 9, 59, 53), first.occurredAt)
        assertEquals(5000L, first.amountCents)
        assertEquals(TxnKind.EXPENSE, first.kind)
        assertEquals("示例联系人A (~示~)", first.merchant)
        assertEquals("转账备注:示例保险备注", first.goods)
        assertEquals("53010000000000002026113000000001", first.orderNo)
        assertEquals("转账", first.typeText)
    }

    @Test
    fun `带emoji的对方名不丢`() {
        val result = parseSample()
        assertTrue(result.okTxns.any { it.merchant == "示例好友 (示例昵称🍩)" })
    }

    @Test
    fun `真实样本合并_30笔全新入库_指纹都是单号键`() {
        val plan = BillImportMerger.plan(parseSample(), categories, emptyList(), zone = zone)
        assertEquals(30, plan.newTxns.size)
        assertEquals(0, plan.skippedDuplicates)
        assertEquals(0, plan.skippedNeutral)
        assertTrue(plan.newTxns.all { it.fingerprint?.startsWith("imp:ord:") == true })
        assertTrue(plan.reconciliationNotes.isEmpty())
    }

    @Test
    fun `真实样本导两遍_第二遍全跳过`() {
        val first = BillImportMerger.plan(parseSample(), categories, emptyList(), zone = zone)
        val second = BillImportMerger.plan(parseSample(), categories, first.newTxns, zone = zone)
        assertEquals(0, second.newTxns.size)
        assertEquals(30, second.skippedDuplicates)
    }

    @Test
    fun `真实样本分类映射抽查`() {
        val plan = BillImportMerger.plan(parseSample(), categories, emptyList(), zone = zone)
        val nameById = categories.associate { it.id to it.name }
        fun categoryOf(merchant: String) =
            nameById[plan.newTxns.first { it.merchant == merchant }.categoryId]
        assertEquals("交通", categoryOf("示例市示例加油站"))
        assertEquals("购物", categoryOf("示例市示例连锁超市"))
        assertEquals("餐饮", categoryOf("示例市示例生鲜"))
        assertEquals("通讯", categoryOf("中国电信"))
        assertEquals("娱乐", categoryOf("抖音"))
        assertEquals("人情", categoryOf("示例联系人A (~示~)"))
        // 示例财政有多笔支出+一笔退款收入，按方向分开看
        val refund = plan.newTxns.first { it.merchant == "示例财政" && it.kind == TxnKind.INCOME }
        assertEquals("退款", nameById[refund.categoryId])
    }

    @Test
    fun `真实样本预览10笔_最新在前`() {
        val plan = BillImportMerger.plan(parseSample(), categories, emptyList(), zone = zone)
        assertEquals(10, plan.preview.size)
        assertEquals(5000L, plan.preview.first().amountCents) // 11-30 的转账最新
        assertEquals("示例联系人A (~示~)", plan.preview.first().merchant)
    }
}
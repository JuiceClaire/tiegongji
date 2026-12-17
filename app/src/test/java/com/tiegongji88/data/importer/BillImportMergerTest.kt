package com.tiegongji88.data.importer

import com.tiegongji88.data.db.CategoryEntity
import com.tiegongji88.data.db.TxnEntity
import com.tiegongji88.data.model.DefaultCategories
import com.tiegongji88.data.model.TxnKind
import com.tiegongji88.data.model.TxnSource
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 导入合并器测试：去重（单号优先/秒级指纹）、分类映射、中性跳过、摘要。
 */
class BillImportMergerTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    private val categories: List<CategoryEntity> = buildList {
        DefaultCategories.expense.forEachIndexed { i, (name, icon) ->
            add(CategoryEntity(id = i + 1L, name = name, kind = TxnKind.EXPENSE, iconName = icon, sortOrder = i, builtIn = true))
        }
        DefaultCategories.income.forEachIndexed { i, (name, icon) ->
            add(CategoryEntity(id = 100L + i, name = name, kind = TxnKind.INCOME, iconName = icon, sortOrder = i, builtIn = true))
        }
    }

    private fun imported(
        kind: TxnKind = TxnKind.EXPENSE,
        amount: Long = 1609,
        time: LocalDateTime = LocalDateTime.of(2026, 11, 28, 16, 24, 2),
        merchant: String = "测试商家",
        goods: String = "",
        note: String = "",
        typeText: String = "商户消费",
        orderNo: String = "",
        categoryName: String = "",
        rowIndex: Int = 18,
    ) = BillTableParser.ImportedTxn(
        kind = kind, amountCents = amount, occurredAt = time, merchant = merchant,
        note = note, typeText = typeText, goods = goods, orderNo = orderNo,
        categoryName = categoryName, rowIndex = rowIndex,
    )

    private fun parsed(vararg txns: BillTableParser.ImportedTxn, neutral: Int = 0, failed: Int = 0) =
        BillTableParser.Result(
            headerRowIndex = 17,
            columnMapping = emptyMap(),
            outcomes = txns.map { BillTableParser.RowOutcome.Ok(it) } +
                List(neutral) { BillTableParser.RowOutcome.Neutral("中性交易") } +
                List(failed) { BillTableParser.RowOutcome.Failed(99, "金额认不出来") },
            declaredIncome = null,
            declaredExpense = null,
            declaredTotalCount = null,
            warnings = emptyList(),
        )

    private fun plan(
        parsed: BillTableParser.Result,
        existingTxns: List<TxnEntity> = emptyList(),
        existingCategories: List<CategoryEntity> = categories,
    ) = BillImportMerger.plan(parsed, existingCategories, existingTxns, now = 1_765_000_000_000L, zone = zone)

    private fun categoryName(id: Long) = categories.first { it.id == id }.name

    // ---------- 去重 ----------

    @Test
    fun `交易单号做去重键`() {
        val key = BillImportMerger.dedupKey(imported(orderNo = "4500000000202611280000000001"))
        assertEquals("imp:ord:4500000000202611280000000001", key)
    }

    @Test
    fun `同单号已入账的跳过`() {
        val txn = imported(orderNo = "order-1")
        val existing = TxnEntity(
            kind = TxnKind.EXPENSE, amountCents = 1609, categoryId = 3,
            occurredAt = 0, createdAt = 0, source = TxnSource.IMPORT,
            fingerprint = "imp:ord:order-1",
        )
        val p = plan(parsed(txn), existingTxns = listOf(existing))
        assertEquals(0, p.newTxns.size)
        assertEquals(1, p.skippedDuplicates)
    }

    @Test
    fun `文件内部同单号只入一笔`() {
        val p = plan(parsed(imported(orderNo = "dup"), imported(orderNo = "dup", rowIndex = 19)))
        assertEquals(1, p.newTxns.size)
        assertEquals(1, p.skippedDuplicates)
    }

    @Test
    fun `没单号用秒级指纹_同秒同金额同对方算重复`() {
        val a = imported(orderNo = "")
        val b = imported(orderNo = "")
        assertEquals(BillImportMerger.dedupKey(a), BillImportMerger.dedupKey(b))
        val p = plan(parsed(a, b))
        assertEquals(1, p.newTxns.size)
        assertEquals(1, p.skippedDuplicates)
    }

    @Test
    fun `差一秒不算重复_不用5分钟桶`() {
        val a = imported(time = LocalDateTime.of(2026, 11, 28, 16, 24, 2))
        val b = imported(time = LocalDateTime.of(2026, 11, 28, 16, 24, 3))
        assertTrue(BillImportMerger.dedupKey(a) != BillImportMerger.dedupKey(b))
        val p = plan(parsed(a, b))
        assertEquals(2, p.newTxns.size)
        assertEquals(0, p.skippedDuplicates)
    }

    @Test
    fun `同秒不同金额不算重复`() {
        val p = plan(parsed(imported(amount = 1609), imported(amount = 1610)))
        assertEquals(2, p.newTxns.size)
    }

    @Test
    fun `已入账的秒级指纹也跳过`() {
        val txn = imported()
        val key = BillImportMerger.dedupKey(txn)
        val existing = TxnEntity(
            kind = TxnKind.EXPENSE, amountCents = 1609, categoryId = 3,
            occurredAt = 0, createdAt = 0, fingerprint = key,
        )
        val p = plan(parsed(txn), existingTxns = listOf(existing))
        assertEquals(1, p.skippedDuplicates)
        assertEquals(0, p.newTxns.size)
    }

    // ---------- 分类映射 ----------

    @Test
    fun `加油站归交通`() {
        val p = plan(parsed(imported(merchant = "示例市示例加油站", goods = "92#车用汽油")))
        assertEquals("交通", categoryName(p.newTxns.single().categoryId))
    }

    @Test
    fun `超市归购物`() {
        val p = plan(parsed(imported(merchant = "示例市示例连锁超市")))
        assertEquals("购物", categoryName(p.newTxns.single().categoryId))
    }

    @Test
    fun `生鲜烧腊归餐饮`() {
        val p = plan(parsed(imported(merchant = "示例市示例生鲜"), imported(merchant = "示例烧腊店", rowIndex = 19)))
        assertEquals(listOf("餐饮", "餐饮"), p.newTxns.map { categoryName(it.categoryId) })
    }

    @Test
    fun `电信充值归通讯`() {
        val p = plan(parsed(imported(merchant = "中国电信", goods = "为189****0000充值55.0元")))
        assertEquals("通讯", categoryName(p.newTxns.single().categoryId))
    }

    @Test
    fun `抖音钻石充值归娱乐_不被充值抢走`() {
        val p = plan(parsed(imported(merchant = "抖音", goods = "钻石充值")))
        assertEquals("娱乐", categoryName(p.newTxns.single().categoryId))
    }

    @Test
    fun `转账归人情`() {
        val p = plan(parsed(imported(typeText = "转账", merchant = "示例联系人A (~示~)", goods = "转账备注:示例保险备注")))
        assertEquals("人情", categoryName(p.newTxns.single().categoryId))
    }

    @Test
    fun `收入转账猜不中落其他`() {
        val p = plan(parsed(imported(kind = TxnKind.INCOME, typeText = "转账", merchant = "示例亲属 (示)", amount = 165000)))
        assertEquals("其他", categoryName(p.newTxns.single().categoryId))
    }

    @Test
    fun `退款收入归退款`() {
        val p = plan(parsed(imported(kind = TxnKind.INCOME, typeText = "示例财政-退款", merchant = "示例财政", amount = 1100)))
        assertEquals("退款", categoryName(p.newTxns.single().categoryId))
    }

    @Test
    fun `CSV分类列同名优先`() {
        val p = plan(parsed(imported(typeText = "支出", categoryName = "餐饮", merchant = "任意")))
        assertEquals("餐饮", categoryName(p.newTxns.single().categoryId))
    }

    @Test
    fun `认不出的落其他不新建分类`() {
        val p = plan(parsed(imported(merchant = "完全陌生的名字", goods = "神秘物品", typeText = "商户消费")))
        val txn = p.newTxns.single()
        assertEquals("其他", categoryName(txn.categoryId))
        // 用的都是本机已有分类 id，没有新建
        assertTrue(categories.any { it.id == txn.categoryId })
    }

    // ---------- 落库字段与摘要 ----------

    @Test
    fun `入库字段_来源IMPORT_时间到秒_备注拼商品类型`() {
        val txn = imported(
            time = LocalDateTime.of(2026, 11, 30, 9, 59, 53),
            typeText = "转账", merchant = "示例联系人A", goods = "示例保险备注", note = "",
        )
        val p = plan(parsed(txn))
        val entity = p.newTxns.single()
        assertEquals(TxnSource.IMPORT, entity.source)
        assertEquals(1609L, entity.amountCents)
        val expectedMillis = txn.occurredAt.atZone(zone).toInstant().toEpochMilli()
        assertEquals(expectedMillis, entity.occurredAt)
        assertEquals("示例保险备注；转账", entity.note)
        assertEquals("示例联系人A", entity.merchant)
    }

    @Test
    fun `中性交易计数不进失败`() {
        val p = plan(parsed(imported(orderNo = "ok"), neutral = 2, failed = 1))
        assertEquals(1, p.newTxns.size)
        assertEquals(2, p.skippedNeutral)
        assertEquals(1, p.failures.size)
    }

    @Test
    fun `摘要说人话`() {
        val p = plan(parsed(imported(orderNo = "a"), imported(orderNo = "a", rowIndex = 19), neutral = 1, failed = 1))
        assertEquals("新增 1 笔，跳过重复 1 笔，跳过中性交易 1 笔，失败 1 笔", p.summary)
    }

    @Test
    fun `预览按时间倒序最多10笔`() {
        val txns = (1..12).map { i ->
            imported(orderNo = "o$i", time = LocalDateTime.of(2026, 11, i, 10, 0, 0), amount = i * 100L)
        }
        val p = plan(parsed(*txns.toTypedArray()))
        assertEquals(10, p.preview.size)
        assertEquals(1200L, p.preview.first().amountCents) // 11月12日最新
        assertTrue(p.preview.first().occurredAtMillis >= p.preview.last().occurredAtMillis)
    }

    @Test
    fun `连其他分类都没有时进失败不瞎归`() {
        val onlyFood = categories.filter { it.name == "餐饮" }
        val p = plan(parsed(imported(merchant = "陌生")), existingCategories = onlyFood)
        assertEquals(1, p.newTxns.size) // 兜底用了同方向的第一个分类
        assertEquals("餐饮", categoryName(p.newTxns.single().categoryId))
        val p2 = plan(parsed(imported(kind = TxnKind.INCOME, merchant = "陌生")), existingCategories = onlyFood)
        assertEquals(0, p2.newTxns.size)
        assertEquals(1, p2.failures.size)
    }
}
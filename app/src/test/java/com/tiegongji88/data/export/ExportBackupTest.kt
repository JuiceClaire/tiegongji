package com.tiegongji88.data.export

import com.tiegongji88.core.Dates
import com.tiegongji88.data.db.BudgetEntity
import com.tiegongji88.data.db.CategoryEntity
import com.tiegongji88.data.db.TxnEntity
import com.tiegongji88.data.model.TxnKind
import com.tiegongji88.data.model.TxnSource
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportBackupTest {

    private val food = CategoryEntity(id = 1, name = "餐饮", kind = TxnKind.EXPENSE, iconName = "restaurant", sortOrder = 0, builtIn = true)
    private val salary = CategoryEntity(id = 2, name = "工资", kind = TxnKind.INCOME, iconName = "payments", sortOrder = 0, builtIn = true)
    private val categories = listOf(food, salary)

    private fun txn(
        id: Long = 0,
        amount: Long = 3250,
        categoryId: Long = 1,
        kind: TxnKind = TxnKind.EXPENSE,
        note: String = "",
        merchant: String = "",
        fingerprint: String? = null,
        date: LocalDate = LocalDate.of(2026, 12, 13),
    ) = TxnEntity(
        id = id,
        kind = kind,
        amountCents = amount,
        categoryId = categoryId,
        occurredAt = Dates.toEpochMillis(date),
        note = note,
        merchant = merchant,
        source = TxnSource.MANUAL,
        createdAt = Dates.toEpochMillis(date),
        fingerprint = fingerprint,
    )

    // ---------- CSV ----------

    @Test
    fun `CSV带BOM防Excel乱码`() {
        val csv = CsvExporter.export(listOf(txn()), categories)
        assertTrue(csv.startsWith("\uFEFF"))
    }

    @Test
    fun `CSV表头正确`() {
        val csv = CsvExporter.export(emptyList(), categories)
        assertTrue(csv.contains("日期,类型,分类,金额(元),商家,备注,来源"))
    }

    @Test
    fun `CSV金额是两位小数的元`() {
        val csv = CsvExporter.export(listOf(txn(amount = 3250)), categories)
        assertTrue(csv.contains("32.50"))
        assertFalse(csv.contains("3250"))
    }

    @Test
    fun `CSV含逗号的备注要转义`() {
        val csv = CsvExporter.export(listOf(txn(note = "买菜,买肉")), categories)
        assertTrue(csv.contains("\"买菜,买肉\""))
    }

    @Test
    fun `CSV含引号的备注双写`() {
        val csv = CsvExporter.export(listOf(txn(note = "他说\"好\"")), categories)
        assertTrue(csv.contains("\"他说\"\"好\"\"\""))
    }

    @Test
    fun `CSV含换行的备注要包引号`() {
        val csv = CsvExporter.export(listOf(txn(note = "第一行\n第二行")), categories)
        assertTrue(csv.contains("\"第一行\n第二行\""))
    }

    @Test
    fun `CSV区分收支`() {
        val csv = CsvExporter.export(
            listOf(txn(kind = TxnKind.EXPENSE), txn(id = 2, kind = TxnKind.INCOME, categoryId = 2)),
            categories,
        )
        assertTrue(csv.contains("支出"))
        assertTrue(csv.contains("收入"))
    }

    @Test
    fun `CSV未知分类不崩`() {
        val csv = CsvExporter.export(listOf(txn(categoryId = 999)), categories)
        assertTrue(csv.contains("未分类"))
    }

    @Test
    fun `CSV用CRLF换行`() {
        val csv = CsvExporter.export(listOf(txn()), categories)
        assertTrue(csv.contains("\r\n"))
    }

    // ---------- 备份往返 ----------

    @Test
    fun `备份往返账目不丢`() {
        val original = BackupCodec.Backup(
            exportedAt = 1_765_000_000_000L,
            txns = listOf(txn(amount = 3250, note = "午饭", merchant = "测试餐厅", fingerprint = "abc123")),
            categories = categories,
            budgets = listOf(BudgetEntity(monthKey = "2026-12", categoryId = null, limitCents = 300000)),
        )
        val decoded = BackupCodec.decode(BackupCodec.encode(original))
        assertEquals(1, decoded.txns.size)
        assertEquals(3250L, decoded.txns[0].amountCents)
        assertEquals("午饭", decoded.txns[0].note)
        assertEquals("测试餐厅", decoded.txns[0].merchant)
        assertEquals("abc123", decoded.txns[0].fingerprint)
        assertEquals(2, decoded.categories.size)
        assertEquals(1, decoded.budgets.size)
        assertEquals(300000L, decoded.budgets[0].limitCents)
    }

    @Test
    fun `备份保留分类预算的null`() {
        val original = BackupCodec.Backup(0, emptyList(), categories, listOf(
            BudgetEntity(monthKey = "2026-12", categoryId = null, limitCents = 100000),
            BudgetEntity(monthKey = "2026-12", categoryId = 1, limitCents = 50000),
        ))
        val decoded = BackupCodec.decode(BackupCodec.encode(original))
        assertEquals(null, decoded.budgets[0].categoryId)
        assertEquals(1L, decoded.budgets[1].categoryId)
    }

    @Test
    fun `备份无指纹的账目往返为null`() {
        val original = BackupCodec.Backup(0, listOf(txn(fingerprint = null)), categories, emptyList())
        val decoded = BackupCodec.decode(BackupCodec.encode(original))
        assertEquals(null, decoded.txns[0].fingerprint)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `不是本App的文件要拒绝`() {
        BackupCodec.decode("""{"magic":"other-app","formatVersion":1}""")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `未来格式版本要拒绝`() {
        BackupCodec.decode("""{"magic":"tiegongji88-backup","formatVersion":99}""")
    }

    @Test(expected = Exception::class)
    fun `坏JSON要抛异常`() {
        BackupCodec.decode("这不是JSON")
    }

    // ---------- 合并去重 ----------

    @Test
    fun `合并复用同名分类不新建`() {
        val backup = BackupCodec.Backup(0, listOf(txn(categoryId = 1)), categories, emptyList())
        val plan = BackupMerger.plan(backup, existingCategories = categories, existingTxns = emptyList())
        assertTrue(plan.newCategories.isEmpty())
        assertEquals(2, plan.reusedCategories)
        assertEquals(1, plan.newTxns.size)
        assertEquals(1L, plan.newTxns[0].categoryId)
    }

    @Test
    fun `合并时新分类要建`() {
        val extra = CategoryEntity(id = 9, name = "钓鱼", kind = TxnKind.EXPENSE, iconName = "label", sortOrder = 5, builtIn = false)
        val backup = BackupCodec.Backup(0, listOf(txn(categoryId = 9)), categories + extra, emptyList())
        val plan = BackupMerger.plan(backup, existingCategories = categories, existingTxns = emptyList())
        assertEquals(1, plan.newCategories.size)
        assertEquals("钓鱼", plan.newCategories[0].name)
        assertFalse(plan.newCategories[0].builtIn)
    }

    @Test
    fun `同指纹的账跳过`() {
        val existing = listOf(txn(id = 1, fingerprint = "same"))
        val backup = BackupCodec.Backup(0, listOf(txn(fingerprint = "same")), categories, emptyList())
        val plan = BackupMerger.plan(backup, categories, existing)
        assertEquals(0, plan.newTxns.size)
        assertEquals(1, plan.skippedTxns)
    }

    @Test
    fun `无指纹但内容相同的账跳过`() {
        val existing = listOf(txn(id = 1, amount = 3250, note = "午饭"))
        val backup = BackupCodec.Backup(0, listOf(txn(amount = 3250, note = "午饭")), categories, emptyList())
        val plan = BackupMerger.plan(backup, categories, existing)
        assertEquals(0, plan.newTxns.size)
        assertEquals(1, plan.skippedTxns)
    }

    @Test
    fun `金额不同不跳过`() {
        val existing = listOf(txn(id = 1, amount = 3250))
        val backup = BackupCodec.Backup(0, listOf(txn(amount = 3251)), categories, emptyList())
        val plan = BackupMerger.plan(backup, categories, existing)
        assertEquals(1, plan.newTxns.size)
    }

    @Test
    fun `不同日期同金额不跳过`() {
        val existing = listOf(txn(id = 1, date = LocalDate.of(2026, 12, 12)))
        val backup = BackupCodec.Backup(0, listOf(txn(date = LocalDate.of(2026, 12, 13))), categories, emptyList())
        val plan = BackupMerger.plan(backup, categories, existing)
        assertEquals(1, plan.newTxns.size)
    }

    @Test
    fun `备份内部重复也要去掉`() {
        val backup = BackupCodec.Backup(
            0,
            listOf(txn(amount = 3250, note = "同"), txn(amount = 3250, note = "同")),
            categories,
            emptyList(),
        )
        val plan = BackupMerger.plan(backup, categories, emptyList())
        assertEquals(1, plan.newTxns.size)
        assertEquals(1, plan.skippedTxns)
    }

    @Test
    fun `分类找不到的账跳过不瞎归类`() {
        val backup = BackupCodec.Backup(0, listOf(txn(categoryId = 777)), categories, emptyList())
        val plan = BackupMerger.plan(backup, categories, emptyList())
        assertEquals(0, plan.newTxns.size)
        assertEquals(1, plan.skippedTxns)
    }

    @Test
    fun `合并摘要说人话`() {
        val backup = BackupCodec.Backup(0, listOf(txn()), categories, emptyList())
        val plan = BackupMerger.plan(backup, categories, emptyList())
        assertTrue(plan.summary.contains("新增 1 笔"))
    }

    @Test
    fun `空备份不崩`() {
        val backup = BackupCodec.Backup(0, emptyList(), emptyList(), emptyList())
        val plan = BackupMerger.plan(backup, categories, emptyList())
        assertEquals(0, plan.newTxns.size)
        assertEquals(0, plan.skippedTxns)
    }
}
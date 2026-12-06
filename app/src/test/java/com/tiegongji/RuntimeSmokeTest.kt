package com.tiegongji

import androidx.test.core.app.ApplicationProvider
import com.tiegongji.data.repo.CaptureResult
import com.tiegongji.domain.model.Direction
import com.tiegongji.domain.model.Source
import com.tiegongji.domain.parse.RawEvent
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.YearMonth

/**
 * 运行时冒烟测试（没有真机时的替代品）：
 * 覆盖真实 Android 环境下最容易崩的路径——建库/种子分类、规则文件读取、
 * 手动入账、解析 -> 草稿 -> 确认。
 *
 * SDK 固定 34：本机 JDK 17，Robolectric 运行 SDK 36 需要 JDK 21。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RuntimeSmokeTest {

    @Test
    fun databaseSeedAndManualEntryWork() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<TjApp>()
        val container = app.container
        val now = System.currentTimeMillis()

        // 建库 + 种子分类
        val categories = container.categories.all()
        assertTrue("种子分类应有至少 20 个，实际 ${categories.size}", categories.size >= 20)
        assertTrue("应有支出分类", categories.any { it.kind == Direction.EXPENSE })
        assertTrue("应有收入分类", categories.any { it.kind == Direction.INCOME })

        // 手动记账
        val txnId = container.txns.insertManual(
            amountCents = 2350,
            direction = Direction.EXPENSE,
            category = "餐饮",
            account = "微信零钱",
            merchant = "星巴克",
            note = null,
            occurredAt = now,
        )
        assertTrue("手动记账应返回有效 id", txnId > 0)

        val month = YearMonth.now()
        val txns = container.txns.monthTxns(month)
        assertTrue("本月应能读回刚记的账", txns.any { it.id == txnId })

        val summary = container.txns.monthSummary(month)
        assertEquals("支出应为负数累加", -2350L, summary.expense)
    }

    @Test
    fun rulesAssetLoadsAndCapturePipelineStoresDraft() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<TjApp>()
        val container = app.container

        // assets/rules/rules.json 能被真实 Resource 系统读到
        val rules = container.rulesLoader.rules()
        assertTrue("规则文件应有场景", rules.scenes.isNotEmpty())
        assertTrue("规则文件应有分类关键词", rules.categoryKeywords.isNotEmpty())

        val result = container.capture.handle(
            RawEvent(
                source = Source.NOTIFICATION,
                pkg = "com.tencent.mm",
                title = null,
                text = "微信支付\n支付成功\n¥48.00\n星巴克(国贸店)\n零钱",
                postedAt = System.currentTimeMillis(),
            ),
        )
        assertTrue("应生成草稿，实际 $result", result is CaptureResult.Drafted)

        val drafts = container.txns.drafts()
        assertEquals(1, drafts.size)
        val draft = drafts.first()
        assertEquals(-4800L, draft.amountCents)
        assertNotNull("草稿应有分类", draft.category)

        // 确认入账
        assertTrue(container.txns.confirmDraft(draft.id))
        assertEquals(0, container.txns.drafts().size)

        // 同一通知再次进入应被指纹去重
        val again = container.capture.handle(
            RawEvent(
                source = Source.NOTIFICATION,
                pkg = "com.tencent.mm",
                title = null,
                text = "微信支付\n支付成功\n¥48.00\n星巴克(国贸店)\n零钱",
                postedAt = System.currentTimeMillis(),
            ),
        )
        assertTrue("重复通知应被去重，实际 $again", again is CaptureResult.Duplicate)
    }
}

package com.tiegongji88.autobook

import com.tiegongji88.autobook.core.AutoBookPipeline
import com.tiegongji88.autobook.core.InMemoryDedupStore
import com.tiegongji88.autobook.model.AutoBookReason
import com.tiegongji88.autobook.model.BillDraft
import com.tiegongji88.autobook.model.Clock
import com.tiegongji88.autobook.model.ConfigProvider
import com.tiegongji88.autobook.model.PageSnapshot
import com.tiegongji88.autobook.model.ParseMode
import com.tiegongji88.autobook.model.ParseRequest
import com.tiegongji88.autobook.model.ParseResult
import com.tiegongji88.autobook.model.PipelineResult
import com.tiegongji88.autobook.model.RuleConfig
import com.tiegongji88.autobook.model.SessionProvider
import com.tiegongji88.autobook.model.SceneType
import com.tiegongji88.autobook.parse.AutoBillParser
import com.tiegongji88.autobook.parse.BillParseException
import com.tiegongji88.autobook.parse.BillParser
import com.tiegongji88.data.model.TxnKind
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** AC-10/AC-11/AC-12：流水线各忽略原因、解析调用次数、截断、降级与并发。 */
class AutoBookPipelineTest {

    private class FakeClock : Clock {
        override fun now(): Long = 1_000_000L
    }

    private class FixedSession(private val loggedIn: Boolean = true) : SessionProvider {
        override fun isLoggedIn() = loggedIn
    }

    private class FixedConfig(
        private val enabled: Boolean = true,
        private val ruleConfig: RuleConfig = RuleConfig(),
    ) : ConfigProvider {
        override fun isEnabled() = enabled
        override fun rules(): RuleConfig = ruleConfig
    }

    private class FakeParser(
        private val result: ParseResult,
        private val delayMs: Long = 0,
    ) : BillParser {
        var calls = 0
            private set
        override suspend fun parse(request: ParseRequest): ParseResult {
            calls++
            if (delayMs > 0) delay(delayMs)
            return result
        }
    }

    private class ThrowingParser : BillParser {
        var calls = 0
            private set
        override suspend fun parse(request: ParseRequest): ParseResult {
            calls++
            throw BillParseException("boom")
        }
    }

    private fun draft(cents: Long = 2580L) = BillDraft(
        amountCents = cents,
        kind = TxnKind.EXPENSE,
        categoryName = "转账",
        merchant = "小王",
        occurredAt = 0L,
    )

    private fun localResult(count: Int = 1, cents: Long = 2580L) = ParseResult(
        drafts = (1..count).map { draft(cents + it - 1) },
        mode = ParseMode.LOCAL,
    )

    private fun pipeline(
        enabled: Boolean = true,
        loggedIn: Boolean = true,
        dedup: InMemoryDedupStore = InMemoryDedupStore(),
        parser: BillParser = FakeParser(localResult()),
        overlayBusy: () -> Boolean = { false },
    ) = AutoBookPipeline(FakeClock(), FixedSession(loggedIn), FixedConfig(enabled), dedup, parser, overlayBusy, appVersion = "test")

    private val transferPage: PageSnapshot get() = fixturePage("wechat_transfer_out.txt", WECHAT_PKG)

    @Test
    fun `总开关关闭返回DISABLED且不调用解析`() = runTest {
        val parser = FakeParser(localResult())
        val result = pipeline(enabled = false, parser = parser).process(transferPage)
        assertEquals(PipelineResult.Ignored(AutoBookReason.DISABLED), result)
        assertEquals(0, parser.calls)
    }

    @Test
    fun `未登录返回NOT_LOGGED_IN且不调用解析`() = runTest {
        val parser = FakeParser(localResult())
        val result = pipeline(loggedIn = false, parser = parser).process(transferPage)
        assertEquals(PipelineResult.Ignored(AutoBookReason.NOT_LOGGED_IN), result)
        assertEquals(0, parser.calls)
    }

    @Test
    fun `非白名单包返回PACKAGE_NOT_ALLOWED且不调用解析`() = runTest {
        val parser = FakeParser(localResult())
        val page = PageSnapshot("com.android.settings", null, linesToNodes(listOf("转账成功", "¥25.80")), 1L)
        val result = pipeline(parser = parser).process(page)
        assertEquals(PipelineResult.Ignored(AutoBookReason.PACKAGE_NOT_ALLOWED), result)
        assertEquals(0, parser.calls)
    }

    @Test
    fun `悬浮窗忙返回OVERLAY_BUSY且不调用解析`() = runTest {
        val parser = FakeParser(localResult())
        val result = pipeline(parser = parser, overlayBusy = { true }).process(transferPage)
        assertEquals(PipelineResult.Ignored(AutoBookReason.OVERLAY_BUSY), result)
        assertEquals(0, parser.calls)
    }

    @Test
    fun `空页面返回EMPTY_TEXT`() = runTest {
        val parser = FakeParser(localResult())
        val page = PageSnapshot(WECHAT_PKG, null, emptyList(), 1L)
        val result = pipeline(parser = parser).process(page)
        assertEquals(PipelineResult.Ignored(AutoBookReason.EMPTY_TEXT), result)
        assertEquals(0, parser.calls)
    }

    @Test
    fun `只有密码节点也算EMPTY_TEXT`() = runTest {
        val parser = FakeParser(localResult())
        val page = PageSnapshot(WECHAT_PKG, null, listOf(node(text = "密码", isPassword = true)), 1L)
        val result = pipeline(parser = parser).process(page)
        assertEquals(PipelineResult.Ignored(AutoBookReason.EMPTY_TEXT), result)
        assertEquals(0, parser.calls)
    }

    @Test
    fun `有内容但清洗后过短返回TEXT_TOO_SHORT`() = runTest {
        val parser = FakeParser(localResult())
        val page = PageSnapshot(WECHAT_PKG, null, linesToNodes(listOf("好")), 1L)
        val result = pipeline(parser = parser).process(page)
        assertEquals(PipelineResult.Ignored(AutoBookReason.TEXT_TOO_SHORT), result)
        assertEquals(0, parser.calls)
    }

    @Test
    fun `非支付页返回NOT_PAYMENT_PAGE且不调用解析`() = runTest {
        val parser = FakeParser(localResult())
        val page = fixturePage("negative_chat.txt", WECHAT_PKG)
        val result = pipeline(parser = parser).process(page)
        assertEquals(PipelineResult.Ignored(AutoBookReason.NOT_PAYMENT_PAGE), result)
        assertEquals(0, parser.calls)
    }

    @Test
    fun `场景未识别返回SCENE_UNKNOWN且不调用解析`() = runTest {
        val parser = FakeParser(localResult())
        // 「转账说明」+ 金额能过页面判定（2 个弱信号），但不在任何场景规则里
        // （v0.7.2 起「交易成功」命中新增的 WECHAT_PAY 扩展场景，这里换一段仍应 SCENE_UNKNOWN 的文案）
        val page = PageSnapshot(WECHAT_PKG, null, linesToNodes(listOf("转账说明", "¥10.00", "来自 系统消息")), 1L)
        val result = pipeline(parser = parser).process(page)
        assertEquals(PipelineResult.Ignored(AutoBookReason.SCENE_UNKNOWN), result)
        assertEquals(0, parser.calls)
    }

    @Test
    fun `成功路径只调用一次解析并返回草稿`() = runTest {
        val parser = FakeParser(localResult())
        val result = pipeline(parser = parser).process(transferPage)
        assertTrue(result is PipelineResult.Success)
        val success = result as PipelineResult.Success
        assertEquals(SceneType.WECHAT_TRANSFER_OUT, success.scene)
        assertEquals(1, success.drafts.size)
        assertEquals(ParseMode.LOCAL, success.parseMode)
        assertEquals(64, success.fingerprint.length)
        assertEquals(1, parser.calls)
    }

    @Test
    fun `同一页面二次处理返回DUPLICATE`() = runTest {
        val parser = FakeParser(localResult())
        val pipe = pipeline(parser = parser)
        val first = pipe.process(transferPage)
        val second = pipe.process(transferPage)
        assertTrue(first is PipelineResult.Success)
        assertEquals(PipelineResult.Ignored(AutoBookReason.DUPLICATE), second)
        assertEquals(1, parser.calls)
    }

    @Test
    fun `不同金额页面可以再次处理`() = runTest {
        val parser = FakeParser(localResult())
        val pipe = pipeline(parser = parser)
        val first = pipe.process(transferPage)
        val other = fixturePage("wechat_red_packet_send.txt", WECHAT_PKG)
        val second = pipe.process(other)
        assertTrue(first is PipelineResult.Success)
        assertTrue(second is PipelineResult.Success)
        assertEquals(2, parser.calls)
    }

    @Test
    fun `解析返回12条草稿只保留10条`() = runTest {
        val parser = FakeParser(localResult(count = 12))
        val result = pipeline(parser = parser).process(transferPage)
        val success = result as PipelineResult.Success
        assertEquals(10, success.drafts.size)
    }

    @Test
    fun `草稿全部非法金额时返回PARSE_EMPTY不Success`() = runTest {
        val parser = FakeParser(ParseResult(listOf(draft(cents = 0), draft(cents = -100)), ParseMode.LOCAL))
        val result = pipeline(parser = parser).process(transferPage)
        assertEquals(PipelineResult.Ignored(AutoBookReason.PARSE_EMPTY), result)
        assertEquals(1, parser.calls)
    }

    @Test
    fun `解析返回空列表时PARSE_EMPTY`() = runTest {
        val parser = FakeParser(ParseResult(emptyList(), ParseMode.LOCAL))
        val result = pipeline(parser = parser).process(transferPage)
        assertEquals(PipelineResult.Ignored(AutoBookReason.PARSE_EMPTY), result)
    }

    @Test
    fun `解析抛异常返回PARSE_FAILED且不外抛`() = runTest {
        val parser = ThrowingParser()
        val result = pipeline(parser = parser).process(transferPage)
        assertEquals(PipelineResult.Ignored(AutoBookReason.PARSE_FAILED), result)
        assertEquals(1, parser.calls)
    }

    @Test
    fun `解析失败后冷却期内同页面判重`() = runTest {
        val parser = ThrowingParser()
        val pipe = pipeline(parser = parser)
        pipe.process(transferPage)
        val second = pipe.process(transferPage)
        assertEquals(PipelineResult.Ignored(AutoBookReason.DUPLICATE), second)
        assertEquals(1, parser.calls)
    }

    @Test
    fun `AUTO模式远程失败降级本地且mode为LOCAL`() = runTest {
        val remote = ThrowingParser()
        val local = FakeParser(localResult())
        val parser = AutoBillParser(remote, local, ParseMode.AUTO, "http://127.0.0.1:1")
        val result = pipeline(parser = parser).process(transferPage)
        val success = result as PipelineResult.Success
        assertEquals(ParseMode.LOCAL, success.parseMode)
        assertTrue(success.drafts.all { it.parseMode == ParseMode.LOCAL })
        assertEquals(1, remote.calls)
        assertEquals(1, local.calls)
    }

    @Test
    fun `REMOTE模式失败返回PARSE_FAILED不降级`() = runTest {
        val remote = ThrowingParser()
        val local = FakeParser(localResult())
        val parser = AutoBillParser(remote, local, ParseMode.REMOTE, "http://127.0.0.1:1")
        val result = pipeline(parser = parser).process(transferPage)
        assertEquals(PipelineResult.Ignored(AutoBookReason.PARSE_FAILED), result)
        assertEquals(0, local.calls)
    }

    @Test
    fun `并发10个同页面事件只解析一次只成功一次`() = runTest {
        val parser = FakeParser(localResult(), delayMs = 500)
        val pipe = pipeline(parser = parser)
        val results = (1..10).map { async { pipe.process(fixturePage("wechat_transfer_out.txt", WECHAT_PKG)) } }.awaitAll()
        val successes = results.count { it is PipelineResult.Success }
        val duplicates = results.count { it == PipelineResult.Ignored(AutoBookReason.DUPLICATE) }
        assertEquals(1, successes)
        assertEquals(9, duplicates)
        assertEquals(1, parser.calls)
    }

    @Test
    fun `不同金额并发事件可分别处理`() = runTest {
        val parser = FakeParser(localResult(), delayMs = 300)
        val pipe = pipeline(parser = parser)
        val pageA = fixturePage("wechat_transfer_out.txt", WECHAT_PKG)
        val pageB = fixturePage("wechat_red_packet_send.txt", WECHAT_PKG)
        val results = listOf(async { pipe.process(pageA) }, async { pipe.process(pageB) }).awaitAll()
        assertEquals(2, results.count { it is PipelineResult.Success })
        assertEquals(2, parser.calls)
    }

    @Test
    fun `清洗后的文本随Success返回`() = runTest {
        val parser = FakeParser(localResult())
        val result = pipeline(parser = parser).process(transferPage) as PipelineResult.Success
        assertTrue(result.text.contains("转账成功"))
        assertTrue(result.text.contains("¥25.80"))
    }
}
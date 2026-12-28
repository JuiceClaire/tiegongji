package com.tiegongji88.autobook

import com.tiegongji88.autobook.model.BillDraft
import com.tiegongji88.autobook.model.ParseMode
import com.tiegongji88.autobook.model.ParseRequest
import com.tiegongji88.autobook.model.ParseResult
import com.tiegongji88.autobook.model.Platform
import com.tiegongji88.autobook.model.SceneType
import com.tiegongji88.autobook.parse.AutoBillParser
import com.tiegongji88.autobook.parse.BillParseException
import com.tiegongji88.autobook.parse.BillParser
import com.tiegongji88.data.model.TxnKind
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** AutoBillParser 三种模式的路由行为。 */
class AutoBillParserTest {

    private val request = ParseRequest("req-1", Platform.WECHAT, SceneType.WECHAT_TRANSFER_OUT, "转账成功 ¥25.80", 1L, "test")

    private class CountingParser(private val mode: ParseMode) : BillParser {
        var calls = 0
            private set
        override suspend fun parse(request: ParseRequest): ParseResult {
            calls++
            return ParseResult(listOf(testDraft()), mode)
        }
    }

    private class ExplodingParser : BillParser {
        override suspend fun parse(request: ParseRequest): ParseResult = throw BillParseException("boom")
    }

    @Test
    fun `LOCAL模式永远不调用远程`() = runTest {
        val remote = CountingParser(ParseMode.REMOTE)
        val local = CountingParser(ParseMode.LOCAL)
        val result = AutoBillParser(remote, local, ParseMode.LOCAL, "http://127.0.0.1:1").parse(request)
        assertEquals(0, remote.calls)
        assertEquals(ParseMode.LOCAL, result.mode)
    }

    @Test
    fun `REMOTE模式baseUrl为空抛异常`() = runTest {
        val local = CountingParser(ParseMode.LOCAL)
        expectBillParseFailure { AutoBillParser(null, local, ParseMode.REMOTE, "").parse(request) }
    }

    @Test
    fun `REMOTE模式remote未注入抛异常`() = runTest {
        val local = CountingParser(ParseMode.LOCAL)
        expectBillParseFailure { AutoBillParser(null, local, ParseMode.REMOTE, "http://127.0.0.1:1").parse(request) }
    }

    @Test
    fun `AUTO模式baseUrl为空直接本地`() = runTest {
        val remote = CountingParser(ParseMode.REMOTE)
        val local = CountingParser(ParseMode.LOCAL)
        val result = AutoBillParser(remote, local, ParseMode.AUTO, "").parse(request)
        assertEquals(0, remote.calls)
        assertEquals(ParseMode.LOCAL, result.mode)
    }

    @Test
    fun `AUTO模式远程成功时按远程结果返回`() = runTest {
        val remote = CountingParser(ParseMode.REMOTE)
        val local = CountingParser(ParseMode.LOCAL)
        val result = AutoBillParser(remote, local, ParseMode.AUTO, "http://127.0.0.1:1").parse(request)
        assertEquals(1, remote.calls)
        assertEquals(0, local.calls)
        assertEquals(ParseMode.REMOTE, result.mode)
    }

    @Test
    fun `AUTO模式远程异常降级本地并强制标记LOCAL`() = runTest {
        val local = CountingParser(ParseMode.REMOTE) // 本地故意标 REMOTE，验证强制改写
        val result = AutoBillParser(ExplodingParser(), local, ParseMode.AUTO, "http://127.0.0.1:1").parse(request)
        assertEquals(ParseMode.LOCAL, result.mode)
        assertEquals(listOf(ParseMode.LOCAL), result.drafts.map { it.parseMode })
    }
}

/** 文件级 helper：嵌套的 CountingParser 也够得着（成员函数则够不着）。 */
private fun testDraft() = BillDraft(100L, TxnKind.EXPENSE, null, "", occurredAt = 0L)

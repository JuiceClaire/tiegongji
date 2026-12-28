package com.tiegongji88.autobook.parse

import com.tiegongji88.autobook.model.ParseMode
import com.tiegongji88.autobook.model.ParseRequest
import com.tiegongji88.autobook.model.ParseResult

/**
 * 解析器路由（文档 6.6）：
 * - LOCAL：永远本地，绝不联网；
 * - REMOTE：没配 baseUrl 或没有 remote 实现直接抛错（配置错误必须显式暴露）；
 * - AUTO：baseUrl 为空直接本地；否则先远程，任何异常降级本地。
 * 降级后的结果强制标 LOCAL：ParseResult.mode 与每条 draft.parseMode 都要改，
 * 否则统计里会分不清这笔到底是谁解析的。
 */
class AutoBillParser(
    private val remote: BillParser?,
    private val local: BillParser,
    private val mode: ParseMode,
    private val baseUrl: String,
) : BillParser {

    override suspend fun parse(request: ParseRequest): ParseResult = when (mode) {
        ParseMode.LOCAL -> forceLocal(local.parse(request))
        ParseMode.REMOTE -> {
            if (baseUrl.isBlank() || remote == null) {
                throw BillParseException("REMOTE 模式缺少可用的远程解析配置（baseUrl 为空或 remote 未注入）")
            }
            remote.parse(request)
        }
        ParseMode.AUTO -> {
            if (baseUrl.isBlank()) {
                forceLocal(local.parse(request))
            } else {
                try {
                    remote?.parse(request) ?: throw BillParseException("AUTO 模式未注入 remote 实现")
                } catch (e: Exception) {
                    // 远程任何失败都降级本地；这里不用 runCatching 是为了让
                    // suspend 调用留在协程体内，语义也更直白
                    forceLocal(local.parse(request))
                }
            }
        }
    }

    /** 把任意解析结果统一改写为 LOCAL 标记（本地解析器本来就产出 LOCAL，这里是双保险）。 */
    private fun forceLocal(result: ParseResult): ParseResult = ParseResult(
        drafts = result.drafts.map { it.copy(parseMode = ParseMode.LOCAL) },
        mode = ParseMode.LOCAL,
    )
}
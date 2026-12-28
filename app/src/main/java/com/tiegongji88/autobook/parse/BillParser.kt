package com.tiegongji88.autobook.parse

import com.tiegongji88.autobook.model.ParseRequest
import com.tiegongji88.autobook.model.ParseResult

/** 解析器契约：本地启发式与远程 HTTP 解析都实现它，流水线只认这个接口。 */
fun interface BillParser {
    suspend fun parse(request: ParseRequest): ParseResult
}

/** 解析失败统一异常。流水线捕获它并记 PARSE_FAILED，绝不外抛。 */
class BillParseException(message: String, cause: Throwable? = null) : Exception(message, cause)
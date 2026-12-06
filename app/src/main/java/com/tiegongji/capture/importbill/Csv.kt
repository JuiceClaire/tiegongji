package com.tiegongji.capture.importbill

/**
 * 极简 CSV 读取：支持双引号包裹、转义双引号、字段内逗号。
 * 不引 commons-csv（省一个依赖）。
 */
object Csv {

    fun parseLine(line: String): List<String> {
        val out = ArrayList<String>(12)
        val sb = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                inQuotes && c == '"' -> {
                    if (i + 1 < line.length && line[i + 1] == '"') {
                        sb.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                }

                !inQuotes && c == '"' -> inQuotes = true
                !inQuotes && c == ',' -> {
                    out += sb.toString()
                    sb.setLength(0)
                }

                else -> sb.append(c)
            }
            i++
        }
        out += sb.toString()
        return out
    }

    /** 写一行，字段按需加引号（含逗号/引号/换行时） */
    fun join(fields: List<String>): String = fields.joinToString(",") { escape(it) }

    private fun escape(value: String): String {
        if (value.none { it == ',' || it == '"' || it == '\n' || it == '\r' }) return value
        return "\"" + value.replace("\"", "\"\"") + "\""
    }
}

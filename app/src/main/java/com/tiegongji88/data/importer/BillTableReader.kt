package com.tiegongji88.data.importer

import java.io.InputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler

/**
 * 表格读取：xlsx 和 CSV 都读成「行号 + 每格文本」。
 *
 * 为什么不用 Apache POI：xlsx 本质就是 zip 里包几个 XML（sheet1.xml +
 * sharedStrings.xml），只读解析用安卓自带的 SAX + ZipInputStream 就够，
 * 零第三方依赖。POI 全家桶在安卓上有 xmlbeans/javax 类冲突的老坑，
 * 还要给 release 混淆写一堆 keep 规则，体积也白涨好几 MB。
 *
 * 只支持普通 xlsx（微信/支付宝官方导出、WPS/Excel 另存的都是这种），
 * 不支持老的 .xls（二进制格式），遇到会给明确报错。
 */
object BillTableReader {

    /**
     * 一行数据。cells 是「0 基列号 → 文本」，跳过的空格子不占位。
     *
     * dateSerials 记录这一行里哪些格子是「日期格式的纯数字」——Excel 把
     * 日期存成从 1899-12-30 起算的天数（如 46356.4166），必须靠单元格
     * 样式判断是不是日期，不能光看数字大小（金额也是数字）。
     */
    data class Row(val index: Int, val cells: Map<Int, String>) {
        var dateSerials: Set<Int> = emptySet()
            internal set

        fun text(col: Int?): String = if (col == null) "" else cells[col].orEmpty()
    }

    /** 单个文件解压后的大小上限：账单文件几百 KB 顶天，超了多半是坏文件或恶意文件。 */
    private const val MAX_ENTRY_BYTES = 32L * 1024 * 1024

    /** 入口：认文件头。zip（PK）走 xlsx，其它按 CSV 文本读。 */
    fun read(input: InputStream): List<Row> {
        val buffered = if (input.markSupported()) input else input.buffered()
        buffered.mark(4)
        val head = ByteArray(4)
        val n = buffered.read(head)
        buffered.reset()
        return when {
            n >= 2 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte() -> readXlsx(buffered)
            n >= 4 && head[0] == 0xD0.toByte() && head[1] == 0xCF.toByte() ->
                throw IllegalArgumentException("这是老版 .xls 文件，请先用 Excel/WPS 另存为 .xlsx 再导入")
            else -> CsvTableReader.read(buffered.readBytes().toString(Charsets.UTF_8))
        }
    }

    // ---------- xlsx：zip + XML ----------

    private fun readXlsx(input: InputStream): List<Row> {
        // 先把需要的几个成员读进内存（都不大），再解析——ZipInputStream 只能顺序读一遍
        val entries = HashMap<String, ByteArray>()
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name
                val wanted = name == "xl/workbook.xml" ||
                    name == "xl/_rels/workbook.xml.rels" ||
                    name == "xl/sharedStrings.xml" ||
                    name == "xl/styles.xml" ||
                    name.startsWith("xl/worksheets/")
                if (!entry.isDirectory && wanted) {
                    entries[name] = readBounded(zip)
                }
                zip.closeEntry()
            }
        }
        val workbook = entries["xl/workbook.xml"]
            ?: throw IllegalArgumentException("不像 xlsx 文件：zip 里没有工作簿（xl/workbook.xml）")

        val sharedStrings = entries["xl/sharedStrings.xml"]?.let { parseSharedStrings(it) } ?: emptyList()
        val dateStyles = entries["xl/styles.xml"]?.let { parseDateStyles(it) } ?: emptySet()
        val sheetPath = resolveSheetPath(workbook, entries["xl/_rels/workbook.xml.rels"])
        val sheetXml = entries[sheetPath]
            ?: throw IllegalArgumentException("xlsx 里找不到工作表：$sheetPath")
        return parseSheet(sheetXml, sharedStrings, dateStyles)
    }

    private fun readBounded(zip: ZipInputStream): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = zip.read(buf)
            if (n < 0) break
            total += n
            if (total > MAX_ENTRY_BYTES) throw IllegalArgumentException("文件内容过大，不像账单文件")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun newSaxParser() = SAXParserFactory.newInstance().apply {
        isNamespaceAware = false
        // 账单文件不该有 DTD/外部实体，关掉防注入
        runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
    }.newSAXParser()

    /**
     * 找到第一张工作表的 zip 路径。优先按 workbook.xml 里 sheet 的 r:id
     * 去 rels 里查真实路径；查不到就退回约定的 xl/worksheets/sheet1.xml。
     */
    private fun resolveSheetPath(workbook: ByteArray, rels: ByteArray?): String {
        var firstRelId: String? = null
        newSaxParser().parse(workbook.inputStream(), object : DefaultHandler() {
            override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
                if (qName == "sheet" && firstRelId == null) {
                    firstRelId = attributes.getValue("r:id") ?: attributes.getValue("id")
                }
            }
        })
        if (rels != null && firstRelId != null) {
            val id = firstRelId
            var target: String? = null
            newSaxParser().parse(rels.inputStream(), object : DefaultHandler() {
                override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
                    if (qName == "Relationship" && attributes.getValue("Id") == id) {
                        target = attributes.getValue("Target")
                    }
                }
            })
            target?.let { t ->
                val cleaned = t.removePrefix("/")
                return if (cleaned.startsWith("xl/")) cleaned else "xl/$cleaned"
            }
        }
        return "xl/worksheets/sheet1.xml"
    }

    /** sharedStrings.xml：一个 <si> 是一条字符串，富文本的多个 <t> 要拼起来。 */
    private fun parseSharedStrings(bytes: ByteArray): List<String> {
        val list = mutableListOf<String>()
        newSaxParser().parse(bytes.inputStream(), object : DefaultHandler() {
            val sb = StringBuilder()
            var inSi = false
            var inT = false

            override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
                when (qName) {
                    "si" -> { inSi = true; sb.setLength(0) }
                    "t" -> if (inSi) inT = true
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (inT) sb.appendRange(ch, start, start + length)
            }

            override fun endElement(uri: String, localName: String, qName: String) {
                when (qName) {
                    "t" -> inT = false
                    "si" -> { list.add(sb.toString()); inSi = false }
                }
            }
        })
        return list
    }

    /**
     * styles.xml：算出哪些单元格样式（s 属性）是日期格式。
     * cellXfs 里第 i 个 xf 的 numFmtId，落在内置日期格式号（14~22、45~47）
     * 或自定义格式码里含 y/m/d/h/s（去掉引号文本和颜色/条件段）就算日期。
     */
    private fun parseDateStyles(bytes: ByteArray): Set<Int> {
        val customFormats = HashMap<Int, String>()
        val xfFormats = mutableListOf<Int>()
        newSaxParser().parse(bytes.inputStream(), object : DefaultHandler() {
            var inCellXfs = false

            override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
                when (qName) {
                    "numFmt" -> {
                        val id = attributes.getValue("numFmtId")?.toIntOrNull()
                        val code = attributes.getValue("formatCode")
                        if (id != null && code != null) customFormats[id] = code
                    }
                    "cellXfs" -> inCellXfs = true
                    "xf" -> if (inCellXfs) {
                        xfFormats.add(attributes.getValue("numFmtId")?.toIntOrNull() ?: 0)
                    }
                }
            }

            override fun endElement(uri: String, localName: String, qName: String) {
                if (qName == "cellXfs") inCellXfs = false
            }
        })
        return xfFormats.withIndex()
            .filter { (_, fmtId) -> isDateFormat(fmtId, customFormats[fmtId]) }
            .map { it.index }
            .toSet()
    }

    /** 内置日期/时间格式号。0~13 是数字/文本/百分比，49 是文本，都不是日期。 */
    private val builtinDateIds = setOf(14, 15, 16, 17, 18, 19, 20, 21, 22, 45, 46, 47)

    private fun isDateFormat(numFmtId: Int, customCode: String?): Boolean {
        if (numFmtId in builtinDateIds) return true
        val code = customCode ?: return false
        // 去掉引号里的字面文本、转义字符、颜色/条件段，再看有没有日期时间占位符
        val cleaned = code
            .replace(Regex(""""[^"]*""""), "")
            .replace(Regex("""\\."""), "")
            .replace(Regex("""\[[^\]]*]"""), "")
        return cleaned.any { it in "ymdhsYMDHS" }
    }

    /**
     * sheet1.xml → 行列表。
     * - t="s"：共享字符串下标；t="inlineStr"：<is><t>；t="str"：公式结果文本
     * - t="b"：布尔转 1/0；t="e"：错误值当空
     * - 没有 t：纯数字，原样保留文本（金额 "50" 不会被写成 "50.0"）
     * - 空格子按 r="C5" 这样的引用定位列号，行里缺的列就是没有
     */
    private fun parseSheet(bytes: ByteArray, sharedStrings: List<String>, dateStyles: Set<Int>): List<Row> {
        val rows = mutableListOf<Row>()
        newSaxParser().parse(bytes.inputStream(), object : DefaultHandler() {
            var rowIndex = -1
            var cells = HashMap<Int, String>()
            var dateCols = HashSet<Int>()

            var colIndex = -1
            var cellType: String? = null
            var cellStyle = -1
            val value = StringBuilder()
            var inV = false
            var inT = false
            var inIs = false

            override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
                when (qName) {
                    "row" -> {
                        rowIndex = attributes.getValue("r")?.toIntOrNull()?.minus(1) ?: (rowIndex + 1)
                        cells = HashMap()
                        dateCols = HashSet()
                    }
                    "c" -> {
                        val ref = attributes.getValue("r")
                        colIndex = ref?.let { columnIndexOf(it) } ?: (colIndex + 1)
                        cellType = attributes.getValue("t")
                        cellStyle = attributes.getValue("s")?.toIntOrNull() ?: -1
                        value.setLength(0)
                    }
                    "v" -> inV = true
                    "is" -> inIs = true
                    "t" -> if (inIs) inT = true
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (inV || inT) value.appendRange(ch, start, start + length)
            }

            override fun endElement(uri: String, localName: String, qName: String) {
                when (qName) {
                    "v" -> inV = false
                    "t" -> inT = false
                    "is" -> inIs = false
                    "c" -> {
                        val raw = value.toString()
                        val text = when (cellType) {
                            "s" -> raw.toIntOrNull()?.let { sharedStrings.getOrNull(it) }.orEmpty()
                            "b" -> if (raw == "1") "1" else "0"
                            "e" -> ""
                            else -> raw // inlineStr / str / 数字都直接用收集到的文本
                        }
                        if (text.isNotEmpty()) {
                            cells[colIndex] = text
                            if ((cellType == null || cellType == "n") && cellStyle in dateStyles) dateCols.add(colIndex)
                        }
                    }
                    "row" -> {
                        val row = Row(rowIndex, cells)
                        row.dateSerials = dateCols
                        rows.add(row)
                    }
                }
            }
        })
        return rows
    }

    /** "AB12" → 27（A=0，Z=25，AA=26）。 */
    internal fun columnIndexOf(ref: String): Int {
        var col = 0
        for (ch in ref) {
            if (ch in 'A'..'Z') col = col * 26 + (ch - 'A' + 1)
            else if (ch in 'a'..'z') col = col * 26 + (ch - 'a' + 1)
            else break
        }
        return col - 1
    }
}

/**
 * CSV 读取：RFC4180 那套（引号包裹、内部引号翻倍、字段里可以有逗号换行）。
 * 兼容本 App 自己导出的 CSV（带 BOM、CRLF）。
 */
object CsvTableReader {

    fun read(text: String): List<BillTableReader.Row> {
        val content = text.removePrefix("\uFEFF")
        val rows = mutableListOf<BillTableReader.Row>()
        val cells = HashMap<Int, String>()
        val field = StringBuilder()
        var col = 0
        var inQuotes = false
        var rowIndex = 0
        var i = 0

        fun endField() {
            val value = field.toString()
            if (value.isNotEmpty()) cells[col] = value
            field.setLength(0)
            col++
        }

        fun endRow() {
            endField()
            if (cells.isNotEmpty()) {
                rows.add(BillTableReader.Row(rowIndex, HashMap(cells)))
                rowIndex++
            }
            cells.clear()
            col = 0
        }

        while (i < content.length) {
            val ch = content[i]
            when {
                inQuotes -> when {
                    ch == '"' && i + 1 < content.length && content[i + 1] == '"' -> { field.append('"'); i++ }
                    ch == '"' -> inQuotes = false
                    else -> field.append(ch)
                }
                ch == '"' && field.isEmpty() -> inQuotes = true
                ch == ',' -> endField()
                ch == '\r' -> {
                    if (i + 1 < content.length && content[i + 1] == '\n') i++
                    endRow()
                }
                ch == '\n' -> endRow()
                else -> field.append(ch)
            }
            i++
        }
        // 最后一行可能没有换行符
        if (field.isNotEmpty() || cells.isNotEmpty() || col > 0) endRow()
        return rows
    }
}
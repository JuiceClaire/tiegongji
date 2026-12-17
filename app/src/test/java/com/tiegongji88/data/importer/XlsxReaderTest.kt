package com.tiegongji88.data.importer

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * xlsx 读取器测试。用手工拼的最小 xlsx（zip+XML）覆盖各种单元格类型，
 * 真实微信样本的集成测试在 WechatXlsxSampleTest。
 */
class XlsxReaderTest {

    /** 拼一个最小 xlsx。sheetXml 里自行写 <row>/<c>。 */
    private fun buildXlsx(
        sheetXml: String,
        sharedStrings: String? = null,
        styles: String? = null,
        sheetPath: String = "xl/worksheets/sheet1.xml",
    ): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun put(name: String, content: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            put(
                "xl/workbook.xml",
                """<?xml version="1.0"?><workbook xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Sheet1" sheetId="1" r:id="rId1"/></sheets></workbook>"""
            )
            put(
                "xl/_rels/workbook.xml.rels",
                """<?xml version="1.0"?><Relationships><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="${sheetPath.removePrefix("xl/")}"/></Relationships>"""
            )
            if (sharedStrings != null) put("xl/sharedStrings.xml", sharedStrings)
            if (styles != null) put("xl/styles.xml", styles)
            put(sheetPath, """<?xml version="1.0"?><worksheet><sheetData>$sheetXml</sheetData></worksheet>""")
        }
        return out.toByteArray()
    }

    private fun read(bytes: ByteArray) = BillTableReader.read(ByteArrayInputStream(bytes))

    @Test
    fun `共享字符串按下标还原`() {
        val xlsx = buildXlsx(
            sheetXml = """<row r="1"><c r="A1" t="s"><v>1</v></c><c r="B1" t="s"><v>0</v></c></row>""",
            sharedStrings = """<sst><si><t>你好</t></si><si><t>世界</t></si></sst>""",
        )
        val rows = read(xlsx)
        assertEquals(1, rows.size)
        assertEquals("世界", rows[0].text(0))
        assertEquals("你好", rows[0].text(1))
    }

    @Test
    fun `富文本多个t要拼接`() {
        val xlsx = buildXlsx(
            sheetXml = """<row r="1"><c r="A1" t="s"><v>0</v></c></row>""",
            sharedStrings = """<sst><si><r><rPr><b/></rPr><t>加粗</t></r><r><t>普通</t></r></si></sst>""",
        )
        assertEquals("加粗普通", read(xlsx)[0].text(0))
    }

    @Test
    fun `inlineStr单元格直接读文本`() {
        val xlsx = buildXlsx(
            sheetXml = """<row r="1"><c r="A1" t="inlineStr"><is><t>内联文本</t></is></c></row>""",
        )
        assertEquals("内联文本", read(xlsx)[0].text(0))
    }

    @Test
    fun `纯数字保持原文不带小数尾巴`() {
        val xlsx = buildXlsx(
            sheetXml = """<row r="1"><c r="A1"><v>50</v></c><c r="B1"><v>16.09</v></c></row>""",
        )
        assertEquals("50", read(xlsx)[0].text(0))
        assertEquals("16.09", read(xlsx)[0].text(1))
    }

    @Test
    fun `空格子按引用定位列号`() {
        val xlsx = buildXlsx(
            sheetXml = """<row r="1"><c r="A1" t="inlineStr"><is><t>甲</t></is></c><c r="D1" t="inlineStr"><is><t>丁</t></is></c></row>""",
        )
        val row = read(xlsx)[0]
        assertEquals("甲", row.text(0))
        assertEquals("", row.text(1))
        assertEquals("丁", row.text(3))
    }

    @Test
    fun `多字母列号AA定位正确`() {
        val xlsx = buildXlsx(
            sheetXml = """<row r="1"><c r="AA1" t="inlineStr"><is><t>第27列</t></is></c></row>""",
        )
        assertEquals("第27列", read(xlsx)[0].text(26))
        assertEquals(26, BillTableReader.columnIndexOf("AA1"))
        assertEquals(0, BillTableReader.columnIndexOf("A1"))
        assertEquals(25, BillTableReader.columnIndexOf("Z9"))
    }

    @Test
    fun `日期样式的数字格标记为序列号`() {
        val styles = """<styleSheet><numFmts><numFmt numFmtId="164" formatCode="yyyy-mm-dd hh:mm:ss"/></numFmts><cellXfs count="2"><xf numFmtId="0"/><xf numFmtId="164"/></cellXfs></styleSheet>"""
        val xlsx = buildXlsx(
            sheetXml = """<row r="1"><c r="A1" s="1"><v>46356.41658564815</v></c><c r="B1"><v>50</v></c></row>""",
            styles = styles,
        )
        val row = read(xlsx)[0]
        assertTrue(0 in row.dateSerials)
        assertTrue(1 !in row.dateSerials)
        assertEquals("46356.41658564815", row.text(0))
    }

    @Test
    fun `内置日期格式号14也认`() {
        val styles = """<styleSheet><cellXfs count="2"><xf numFmtId="0"/><xf numFmtId="14"/></cellXfs></styleSheet>"""
        val xlsx = buildXlsx(
            sheetXml = """<row r="1"><c r="A1" s="1"><v>45000</v></c></row>""",
            styles = styles,
        )
        assertTrue(0 in read(xlsx)[0].dateSerials)
    }

    @Test
    fun `金额格式不是日期`() {
        val styles = """<styleSheet><numFmts><numFmt numFmtId="165" formatCode="¥#,##0.00"/></numFmts><cellXfs count="2"><xf numFmtId="0"/><xf numFmtId="165"/></cellXfs></styleSheet>"""
        val xlsx = buildXlsx(
            sheetXml = """<row r="1"><c r="A1" s="1"><v>1234.5</v></c></row>""",
            styles = styles,
        )
        assertTrue(read(xlsx)[0].dateSerials.isEmpty())
    }

    @Test
    fun `公式字符串和布尔错误单元格`() {
        val xlsx = buildXlsx(
            sheetXml = """<row r="1"><c r="A1" t="str"><v>公式结果</v></c><c r="B1" t="b"><v>1</v></c><c r="C1" t="e"><v>#DIV/0!</v></c></row>""",
        )
        val row = read(xlsx)[0]
        assertEquals("公式结果", row.text(0))
        assertEquals("1", row.text(1))
        assertEquals("", row.text(2))
    }

    @Test
    fun `缺行号时按顺序补`() {
        val xlsx = buildXlsx(
            sheetXml = """<row><c r="A1" t="inlineStr"><is><t>一</t></is></c></row><row><c r="A2" t="inlineStr"><is><t>二</t></is></c></row>""",
        )
        val rows = read(xlsx)
        assertEquals(0, rows[0].index)
        assertEquals(1, rows[1].index)
    }

    @Test
    fun `非默认路径的工作表也能找到`() {
        val xlsx = buildXlsx(
            sheetXml = """<row r="1"><c r="A1" t="inlineStr"><is><t>别处</t></is></c></row>""",
            sheetPath = "xl/worksheets/bill.xml",
        )
        assertEquals("别处", read(xlsx)[0].text(0))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `老xls文件给明确报错`() {
        val fakeOle = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0, 0, 0, 0)
        BillTableReader.read(ByteArrayInputStream(fakeOle))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `zip里没有工作簿要报错`() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("hello.txt"))
            zip.write("不是表格".toByteArray())
            zip.closeEntry()
        }
        BillTableReader.read(ByteArrayInputStream(out.toByteArray()))
    }

    @Test
    fun `XML转义字符正确还原`() {
        val xlsx = buildXlsx(
            sheetXml = """<row r="1"><c r="A1" t="inlineStr"><is><t>A&amp;B&lt;C&gt;"D"</t></is></c></row>""",
        )
        assertEquals("A&B<C>\"D\"", read(xlsx)[0].text(0))
    }

    @Test
    fun `中文和emoji不丢`() {
        val xlsx = buildXlsx(
            sheetXml = """<row r="1"><c r="A1" t="s"><v>0</v></c></row>""",
            sharedStrings = """<sst><si><t>示例好友 (示例昵称🍩)</t></si></sst>""",
        )
        assertEquals("示例好友 (示例昵称🍩)", read(xlsx)[0].text(0))
    }
}
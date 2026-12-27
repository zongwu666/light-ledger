package com.zhaoyao.lightledger.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.StringReader
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/** v1.38：兼容钱迹 / 随手记 / 鲨鱼记账 / 一羽通用模板的导出格式单测 */
class ExportCompatV138Test {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    private fun millis(y: Int, mo: Int, d: Int, h: Int, mi: Int): Long =
        LocalDateTime.of(y, mo, d, h, mi).atZone(zone).toInstant().toEpochMilli()

    private val income = ExportTx(
        type = 1,
        amountCents = 500000,
        categoryName = "工资",
        note = "12月工资",
        merchant = "",
        timeMillis = millis(2026, 12, 21, 9, 5),
    )
    private val lunch = ExportTx(
        type = 0,
        amountCents = 1350,
        categoryName = "餐饮",
        note = "一卡通, \"午餐\"\n第二行",
        merchant = "示例食堂",
        timeMillis = millis(2026, 12, 22, 11, 46),
    )
    private val formulaNote = ExportTx(
        type = 0,
        amountCents = 5000,
        categoryName = "购物",
        note = "=SUM(A1:A2)",
        merchant = "A&B <tag>",
        timeMillis = millis(2026, 12, 22, 17, 16),
    )
    private val longNote = ExportTx(
        type = 0,
        amountCents = 990,
        categoryName = "其他",
        note = "长".repeat(100),
        merchant = "",
        timeMillis = millis(2026, 12, 20, 8, 0),
    )
    private val rows = listOf(lunch, income, formulaNote, longNote)

    // ---------- 迷你 CSV 解析（支持引号内逗号 / 引号 / 换行） ----------
    private fun parseCsv(text: String): List<List<String>> {
        val out = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val cur = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') { cur.append('"'); i++ } else inQuotes = false
                } else cur.append(c)
            } else {
                when (c) {
                    '"' -> inQuotes = true
                    ',' -> { row.add(cur.toString()); cur.setLength(0) }
                    '\r' -> {}
                    '\n' -> { row.add(cur.toString()); cur.setLength(0); out.add(row); row = ArrayList() }
                    else -> cur.append(c)
                }
            }
            i++
        }
        if (cur.isNotEmpty() || row.isNotEmpty()) { row.add(cur.toString()); out.add(row) }
        return out
    }

    private fun decodeUtf8Bom(bytes: ByteArray): String {
        assertEquals(0xEF, bytes[0].toInt() and 0xFF)
        assertEquals(0xBB, bytes[1].toInt() and 0xFF)
        assertEquals(0xBF, bytes[2].toInt() and 0xFF)
        return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
    }

    @Test
    fun qianji_uses_official_13_column_template() {
        val text = decodeUtf8Bom(LedgerExporter.build(CompatFormat.QIANJI, rows, zone))
        val table = parseCsv(text)
        assertEquals(5, table.size)
        assertEquals(LedgerExporter.QIANJI_HEADER, text.substringBefore("\r\n"))
        assertEquals(13, table[0].size)
        table.forEach { assertEquals(13, it.size) }

        // 按时间升序导出：12-20 长备注 → 12-21 收入 → 12-22 11:46 → 12-22 17:16
        val r1 = table[1]
        assertEquals("2026-12-20 08:00", r1[0])
        assertEquals("其他", r1[1])
        assertEquals("", r1[2])
        assertEquals("支出", r1[3])
        assertEquals("9.90", r1[4])
        assertEquals("", r1[5])
        assertEquals("", r1[6])
        assertTrue(r1[7].startsWith("长"))  // 钱迹不截断备注

        val r2 = table[2]
        assertEquals("2026-12-21 09:05", r2[0])
        assertEquals("工资", r2[1])
        assertEquals("收入", r2[3])
        assertEquals("5000.00", r2[4])
        assertEquals("12月工资", r2[7])

        val r3 = table[3]
        assertEquals("餐饮", r3[1])
        assertEquals("支出", r3[3])
        assertEquals("13.50", r3[4])
        assertEquals("示例食堂 一卡通, \"午餐\"\n第二行", r3[7])

        val r4 = table[4]
        assertEquals("A&B <tag> =SUM(A1:A2)", r4[7])
    }

    @Test
    fun yiyu_uses_official_header_account_and_note_limit() {
        val text = decodeUtf8Bom(LedgerExporter.build(CompatFormat.GENERIC, rows, zone))
        assertEquals(LedgerExporter.YIYU_HEADER, text.substringBefore("\r\n"))
        val table = parseCsv(text)
        assertEquals(5, table.size)
        table.forEach { assertEquals(13, it.size) }

        val longRow = table[1]
        assertEquals("其他", longRow[2])
        assertEquals("现金", longRow[4])
        assertEquals(80, longRow[6].length)
        assertTrue(longRow[6].endsWith("…"))

        val incomeRow = table[2]
        assertEquals("2026-12-21 09:05", incomeRow[0])
        assertEquals("收入", incomeRow[1])
        assertEquals("工资", incomeRow[2])
        assertEquals("5000.00", incomeRow[3])
        assertEquals("现金", incomeRow[4])
        assertEquals("12月工资", incomeRow[6])

        val formulaRow = table[4]
        assertEquals("2026-12-22 17:16", formulaRow[0])
        assertEquals("A&B <tag> =SUM(A1:A2)", formulaRow[6])
    }

    @Test
    fun shark_is_utf16le_with_bom_and_date_style() {
        val bytes = LedgerExporter.build(CompatFormat.SHARK, rows, zone)
        assertEquals(0xFF, bytes[0].toInt() and 0xFF)
        assertEquals(0xFE, bytes[1].toInt() and 0xFF)
        val text = String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        assertEquals(LedgerExporter.SHARK_HEADER, text.substringBefore("\r\n"))
        val table = parseCsv(text)
        assertEquals(5, table.size)
        table.forEach { assertEquals(5, it.size) }
        assertEquals("2026年12月21日", table[2][0])
        assertEquals("收入", table[2][1])
        assertEquals("工资", table[2][2])
        assertEquals("5000.00", table[2][3])
        assertEquals("2026年12月22日", table[4][0])
        assertEquals("支出", table[4][1])
        assertEquals("A&B <tag> =SUM(A1:A2)", table[4][4])
    }

    @Test
    fun suishouji_xlsx_has_three_valid_sheets() {
        val bytes = LedgerExporter.build(CompatFormat.SUISHOUJI, rows, zone)
        assertEquals('P'.code, bytes[0].toInt())
        assertEquals('K'.code, bytes[1].toInt())
        val files = HashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var e = zis.nextEntry
            while (e != null) {
                val out = ByteArrayOutputStream()
                zis.copyTo(out)
                files[e.name] = out.toByteArray()
                e = zis.nextEntry
            }
        }
        val required = listOf(
            "[Content_Types].xml", "_rels/.rels", "xl/workbook.xml", "xl/_rels/workbook.xml.rels",
            "xl/styles.xml", "xl/worksheets/sheet1.xml", "xl/worksheets/sheet2.xml", "xl/worksheets/sheet3.xml",
        )
        for (name in required) assertTrue("missing $name", files.containsKey(name))

        // 所有 XML 片段都必须格式良好
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        for ((name, data) in files) {
            val doc = factory.newDocumentBuilder().parse(ByteArrayInputStream(data))
            assertTrue("empty $name", doc.documentElement != null)
            if (name.startsWith("xl/worksheets/")) {
                assertFalse(name + " should not be shared strings", String(data).contains("sharedStrings"))
            }
        }

        val workbook = String(files["xl/workbook.xml"]!!, Charsets.UTF_8)
        assertTrue(workbook.contains("name=\"支出\""))
        assertTrue(workbook.contains("name=\"收入\""))
        assertTrue(workbook.contains("name=\"转账\""))
        assertTrue(workbook.contains("r:id=\"rId3\""))

        val contentTypes = String(files["[Content_Types].xml"]!!, Charsets.UTF_8)
        assertTrue(contentTypes.contains("/xl/worksheets/sheet3.xml"))

        val s1 = String(files["xl/worksheets/sheet1.xml"]!!, Charsets.UTF_8)
        val s2 = String(files["xl/worksheets/sheet2.xml"]!!, Charsets.UTF_8)
        val s3 = String(files["xl/worksheets/sheet3.xml"]!!, Charsets.UTF_8)
        // 支出有 3 笔（lunch / formula / long），收入 1 笔；转账只有表头
        assertEquals(4, Regex("<row ").findAll(s1).count())
        assertEquals(2, Regex("<row ").findAll(s2).count())
        assertEquals(1, Regex("<row ").findAll(s3).count())

        for (col in LedgerExporter.SUISHOUJI_HEADER.split(",")) {
            assertTrue("sheet1 header missing $col", s1.contains(">$col<"))
        }
        assertTrue(s1.contains("<v>13.50</v>"))
        assertTrue(s1.contains("<v>50.00</v>"))
        assertTrue(s1.contains("现金"))
        assertTrue(s2.contains(">收入</t>"))
        assertTrue(s2.contains(">5000.00</v>"))
        // XML 转义：& < > 不能裸出现
        assertTrue(s1.contains("A&amp;B &lt;tag&gt;"))
        assertTrue(s1.contains(">=SUM(A1:A2)<"))
        // 日期时间格式
        assertTrue(s1.contains("2026-12-22 11:46:00"))
        assertTrue(s1.contains("2026-12-20 08:00:00"))
    }

    @Test
    fun emptyLedgerStillProducesValidFiles() {
        for (f in CompatFormat.entries) {
            val bytes = LedgerExporter.build(f, emptyList(), zone)
            assertTrue(f.key, bytes.isNotEmpty())
        }
        val xlsx = LedgerExporter.build(CompatFormat.SUISHOUJI, emptyList(), zone)
        assertEquals('P'.code, xlsx[0].toInt())
    }

    @Test
    fun suggestedFileNamesAndMimeTypes() {
        val now = millis(2026, 12, 27, 15, 30)
        assertEquals("轻记-通用模板-20261227-1530.csv", LedgerExporter.suggestFileName(CompatFormat.GENERIC, now, zone))
        assertEquals("轻记-钱迹-20261227-1530.csv", LedgerExporter.suggestFileName(CompatFormat.QIANJI, now, zone))
        assertEquals("轻记-鲨鱼记账-20261227-1530.csv", LedgerExporter.suggestFileName(CompatFormat.SHARK, now, zone))
        assertEquals("轻记-随手记-20261227-1530.xlsx", LedgerExporter.suggestFileName(CompatFormat.SUISHOUJI, now, zone))
        assertEquals("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", CompatFormat.SUISHOUJI.mime)
        assertEquals("text/csv", CompatFormat.GENERIC.mime)
        assertEquals(CompatFormat.QIANJI, CompatFormat.fromKey("qianji"))
        assertEquals(CompatFormat.GENERIC, CompatFormat.fromKey("nope"))
    }

    @Test
    fun csvFieldEscapesQuotesCommasAndNewlines() {
        assertEquals("abc", LedgerExporter.csvField("abc"))
        assertEquals("\"a,b\"", LedgerExporter.csvField("a,b"))
        assertEquals("\"say \"\"hi\"\"\"", LedgerExporter.csvField("say \"hi\""))
        assertEquals("\"line1\nline2\"", LedgerExporter.csvField("line1\r\nline2"))
        assertEquals("'=1+1", LedgerExporter.csvField("=1+1"))
        assertEquals("'-abc", LedgerExporter.csvField("-abc"))
        assertEquals("-12.5", LedgerExporter.csvField("-12.5"))
    }
}
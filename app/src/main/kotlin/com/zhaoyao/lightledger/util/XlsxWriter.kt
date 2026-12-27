package com.zhaoyao.lightledger.util

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * v1.38：零依赖的最小 .xlsx 写入器（只用 JDK 自带的 ZipOutputStream）。
 * 用来生成随手记网页版「导入导出 → 随手记 web 版」能识别的 Excel 模板（支出 / 收入 / 转账 三个工作表），
 * 不引入第三方表格库，APK 体积不变。
 */
object XlsxWriter {

    data class Cell(val text: String, val number: Boolean = false)

    data class Sheet(val name: String, val rows: List<List<Cell>>)

    private const val NS_MAIN = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    private const val NS_REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val NS_PKG_REL = "http://schemas.openxmlformats.org/package/2006/relationships"

    fun write(sheets: List<Sheet>): ByteArray {
        require(sheets.isNotEmpty()) { "no sheets" }
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putText("[Content_Types].xml", contentTypes(sheets.size))
            zip.putText("_rels/.rels",
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
                    "<Relationships xmlns=\"$NS_PKG_REL\">" +
                    "<Relationship Id=\"rId1\" Type=\"$NS_REL/officeDocument\" Target=\"xl/workbook.xml\"/>" +
                    "</Relationships>")
            zip.putText("xl/workbook.xml", workbook(sheets))
            zip.putText("xl/_rels/workbook.xml.rels", workbookRels(sheets.size))
            zip.putText("xl/styles.xml", STYLES)
            sheets.forEachIndexed { i, sheet ->
                zip.putText("xl/worksheets/sheet${i + 1}.xml", worksheet(sheet))
            }
        }
        return out.toByteArray()
    }

    private fun ZipOutputStream.putText(name: String, text: String) {
        putNextEntry(ZipEntry(name))
        write(text.toByteArray(Charsets.UTF_8))
        closeEntry()
    }

    private fun contentTypes(n: Int): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
        append("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">")
        append("<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>")
        append("<Default Extension=\"xml\" ContentType=\"application/xml\"/>")
        append("<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>")
        for (i in 1..n) {
            append("<Override PartName=\"/xl/worksheets/sheet$i.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>")
        }
        append("<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>")
        append("</Types>")
    }

    private fun workbook(sheets: List<Sheet>): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
        append("<workbook xmlns=\"$NS_MAIN\" xmlns:r=\"$NS_REL\"><sheets>")
        sheets.forEachIndexed { i, s ->
            append("<sheet name=\"").append(escapeAttr(s.name)).append("\" sheetId=\"").append(i + 1)
                .append("\" r:id=\"rId").append(i + 1).append("\"/>")
        }
        append("</sheets></workbook>")
    }

    private fun workbookRels(n: Int): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
        append("<Relationships xmlns=\"$NS_PKG_REL\">")
        for (i in 1..n) {
            append("<Relationship Id=\"rId$i\" Type=\"$NS_REL/worksheet\" Target=\"worksheets/sheet$i.xml\"/>")
        }
        append("<Relationship Id=\"rId${n + 1}\" Type=\"$NS_REL/styles\" Target=\"styles.xml\"/>")
        append("</Relationships>")
    }

    private fun worksheet(sheet: Sheet): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
        append("<worksheet xmlns=\"$NS_MAIN\">")
        val maxCols = sheet.rows.maxOfOrNull { it.size } ?: 0
        if (maxCols > 0) {
            val lastRef = colName(maxCols - 1) + maxOf(1, sheet.rows.size)
            append("<dimension ref=\"A1:").append(lastRef).append("\"/>")
        }
        append("<sheetViews><sheetView workbookViewId=\"0\">")
        if (sheet.rows.size > 1) {
            append("<pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/>")
        }
        append("</sheetView></sheetViews>")
        if (maxCols > 0) {
            append("<cols>")
            for (c in 0 until maxCols) {
                val width = columnWidth(sheet, c)
                append("<col min=\"").append(c + 1).append("\" max=\"").append(c + 1)
                    .append("\" width=\"").append(width).append("\" customWidth=\"1\"/>")
            }
            append("</cols>")
        }
        append("<sheetData>")
        sheet.rows.forEachIndexed { r, row ->
            append("<row r=\"").append(r + 1).append("\">")
            row.forEachIndexed { c, cell ->
                val ref = colName(c) + (r + 1)
                if (cell.number) {
                    val num = cell.text.trim()
                    if (num.isNotEmpty() && num.all { it.isDigit() || it == '.' || it == '-' }) {
                        append("<c r=\"").append(ref).append("\"><v>").append(num).append("</v></c>")
                    } else {
                        appendInlineStr(ref, cell.text)
                    }
                } else {
                    appendInlineStr(ref, cell.text)
                }
            }
            append("</row>")
        }
        append("</sheetData></worksheet>")
    }

    private fun StringBuilder.appendInlineStr(ref: String, raw: String) {
        append("<c r=\"").append(ref).append("\" t=\"inlineStr\"><is><t xml:space=\"preserve\">")
        append(escapeText(raw))
        append("</t></is></c>")
    }

    private fun columnWidth(sheet: Sheet, col: Int): Int {
        var maxUnits = 6
        for (row in sheet.rows.take(300)) {
            val text = row.getOrNull(col)?.text ?: continue
            var units = 0
            for (ch in text.lineSequence().firstOrNull().orEmpty()) units += if (ch.code > 0x2E7F) 2 else 1
            if (units > maxUnits) maxUnits = units
        }
        return (maxUnits + 2).coerceIn(8, 42)
    }

    private fun colName(index: Int): String {
        var n = index
        val sb = StringBuilder()
        while (n >= 0) {
            sb.insert(0, ('A' + (n % 26)))
            n = n / 26 - 1
        }
        return sb.toString()
    }

    internal fun escapeText(raw: String): String = buildString(raw.length + 8) {
        for (ch in raw) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\t', '\n', '\r' -> append(ch)
                else -> if (ch.code >= 0x20 && ch.code != 0xFFFE && ch.code != 0xFFFF) append(ch)
            }
        }
    }

    private fun escapeAttr(raw: String): String = escapeText(raw).replace("\n", " ").replace("\r", " ")

    private val STYLES =
        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<styleSheet xmlns=\"$NS_MAIN\">" +
            "<fonts count=\"1\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font></fonts>" +
            "<fills count=\"2\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill></fills>" +
            "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>" +
            "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>" +
            "<cellXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/></cellXfs>" +
            "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>" +
            "</styleSheet>"
}
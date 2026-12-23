package com.zhaoyao.lightledger.util

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

/**
 * 极简 .xlsx 读取器（不引入第三方库）：
 * 解压 xlsx（本质是 zip）→ 读 xl/sharedStrings.xml 与第一个工作表 → 按行返回单元格文本。
 * 支持共享字符串、内联字符串、数字/公式缓存值；日期序列号交给 parseDateTimeMillis 处理。
 */
object XlsxReader {

    /** 如果是合法的 xlsx 就返回第一个工作表的全部行，否则返回 null */
    fun tryRead(bytes: ByteArray): List<List<String>>? {
        if (bytes.size < 4 || bytes[0] != 0x50.toByte() || bytes[1] != 0x4B.toByte()) return null
        val entries = try {
            zipEntries(bytes)
        } catch (_: Exception) {
            return null
        }
        if (!entries.containsKey("xl/workbook.xml")) return null
        val shared = entries["xl/sharedStrings.xml"]?.let { parseSharedStrings(it) } ?: emptyList()
        val sheetPath = entries.keys
            .filter { it.startsWith("xl/worksheets/") && it.endsWith(".xml") }
            .sorted()
            .firstOrNull() ?: return null
        return parseSheet(entries[sheetPath]!!, shared)
    }

    private fun zipEntries(bytes: ByteArray): Map<String, ByteArray> {
        val out = HashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var e = zis.nextEntry
            while (e != null) {
                val name = e.name
                if (!e.isDirectory && (name == "xl/workbook.xml" || name == "xl/sharedStrings.xml" ||
                            (name.startsWith("xl/worksheets/") && name.endsWith(".xml")))
                ) {
                    val buf = ByteArrayOutputStream()
                    val tmp = ByteArray(8192)
                    while (true) {
                        val n = zis.read(tmp)
                        if (n <= 0) break
                        buf.write(tmp, 0, n)
                    }
                    out[name] = buf.toByteArray()
                }
                e = zis.nextEntry
            }
        }
        return out
    }

    private fun newParser(data: ByteArray): XmlPullParser {
        val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        p.setInput(ByteArrayInputStream(data), "UTF-8")
        return p
    }

    /** sharedStrings.xml：每个 <si> 是一条字符串，里面可能被拆成多个 <r><t> 片段 */
    private fun parseSharedStrings(data: ByteArray): List<String> {
        val result = ArrayList<String>()
        val p = newParser(data)
        var event = p.eventType
        var cur: StringBuilder? = null
        var inT = false
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (p.name) {
                    "si" -> cur = StringBuilder()
                    "t" -> inT = true
                }
                XmlPullParser.TEXT -> if (inT && cur != null) cur.append(p.text ?: "")
                XmlPullParser.END_TAG -> when (p.name) {
                    "t" -> inT = false
                    "si" -> {
                        result.add(cur?.toString() ?: "")
                        cur = null
                    }
                }
            }
            event = p.next()
        }
        return result
    }

    private fun parseSheet(data: ByteArray, shared: List<String>): List<List<String>> {
        val rows = ArrayList<List<String>>()
        val p = newParser(data)
        var event = p.eventType
        var curRow: ArrayList<String>? = null
        var cellType: String? = null
        var cellCol = 0
        var nextCol = 0
        var value: StringBuilder? = null
        var inlineStr: StringBuilder? = null
        var inV = false
        var inT = false
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (p.name) {
                    "row" -> {
                        curRow = ArrayList()
                        nextCol = 0
                    }
                    "c" -> {
                        cellType = p.getAttributeValue(null, "t")
                        val ref = p.getAttributeValue(null, "r")
                        cellCol = if (ref != null) columnIndex(ref) else nextCol
                        value = StringBuilder()
                        inlineStr = if (cellType == "inlineStr") StringBuilder() else null
                        inV = false
                        inT = false
                    }
                    "v" -> inV = true
                    "t" -> inT = true
                }
                XmlPullParser.TEXT -> {
                    if (inV) value?.append(p.text ?: "")
                    else if (inT && inlineStr != null) inlineStr.append(p.text ?: "")
                }
                XmlPullParser.END_TAG -> when (p.name) {
                    "v" -> inV = false
                    "t" -> inT = false
                    "c" -> {
                        val row = curRow
                        if (row != null) {
                            val raw: String = when (cellType) {
                                "s" -> shared.getOrNull(value.toString().trim().toIntOrNull() ?: -1) ?: ""
                                "inlineStr" -> inlineStr?.toString() ?: ""
                                "str", "b", "e" -> value?.toString() ?: ""
                                "d" -> value?.toString() ?: ""
                                else -> value?.toString() ?: ""
                            }
                            while (row.size < cellCol) row.add("")
                            if (row.size == cellCol) row.add(raw) else row[cellCol] = raw
                            nextCol = cellCol + 1
                        }
                        value = null
                        inlineStr = null
                        cellType = null
                    }
                    "row" -> {
                        curRow?.let { rows.add(it) }
                        curRow = null
                    }
                }
            }
            event = p.next()
        }
        return rows
    }

    /** "BC12" -> 54（从 0 开始） */
    private fun columnIndex(ref: String): Int {
        var col = 0
        for (ch in ref) {
            if (ch.isLetter()) col = col * 26 + (ch.uppercaseChar() - 'A' + 1) else break
        }
        return (col - 1).coerceAtLeast(0)
    }
}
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

    /**
     * 如果是合法的 xlsx 就返回内容最多的一张工作表（若工作簿里同时有支付明细和退款明细，选记录更多的那张），否则返回 null。
     * v1.22：限制解压内存并在解析异常时返回 null，避免损坏 / 异常 xlsx 让导入流程抛异常卡住。
     */
    fun tryRead(bytes: ByteArray): List<List<String>>? {
        if (bytes.size < 4 || bytes[0] != 0x50.toByte() || bytes[1] != 0x4B.toByte()) return null
        return try {
            val entries = zipEntries(bytes)
            if (!entries.containsKey("xl/workbook.xml")) return null
            val shared = entries["xl/sharedStrings.xml"]?.let { parseSharedStrings(it) } ?: emptyList()
            val sheetNames = entries.keys
                .filter { it.startsWith("xl/worksheets/") && it.endsWith(".xml") }
                .sorted()
                .take(10)
            if (sheetNames.isEmpty()) return null
            val parsed = LinkedHashMap<String, List<List<String>>>()
            for (name in sheetNames) parsed[name] = parseSheet(entries[name] ?: continue, shared)
            pickBestSheet(parsed)
        } catch (_: Throwable) {
            null
        }
    }

    /** 从多张工作表里选非空单元格最多的一张（支付明细通常比退款明细 / 说明页记录更多） */
    internal fun pickBestSheet(sheets: Map<String, List<List<String>>>): List<List<String>>? {
        var best: List<List<String>>? = null
        var bestScore = -1
        for (name in sheets.keys.sorted()) {
            val rows = sheets[name] ?: continue
            val score = rows.sumOf { r -> r.count { it.isNotBlank() } }
            if (score > bestScore) {
                bestScore = score
                best = rows
            }
        }
        return best
    }

    private fun zipEntries(bytes: ByteArray): Map<String, ByteArray> {
        val out = HashMap<String, ByteArray>()
        // 与压缩包导入保持一致：单张 XML ≤15MB、合计 ≤40MB，防止异常 xlsx 占满内存
        val maxEntry = 15L * 1024 * 1024
        val maxTotal = 40L * 1024 * 1024
        var total = 0L
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var e = zis.nextEntry
            while (e != null) {
                val name = e.name
                if (!e.isDirectory && (name == "xl/workbook.xml" || name == "xl/sharedStrings.xml" ||
                            (name.startsWith("xl/worksheets/") && name.endsWith(".xml")))
                ) {
                    val buf = ByteArrayOutputStream()
                    val tmp = ByteArray(8192)
                    var entryBytes = 0L
                    var tooBig = false
                    while (true) {
                        val n = zis.read(tmp)
                        if (n <= 0) break
                        entryBytes += n
                        if (entryBytes > maxEntry || total + entryBytes > maxTotal) {
                            tooBig = true
                            break
                        }
                        buf.write(tmp, 0, n)
                    }
                    if (!tooBig) {
                        val data = buf.toByteArray()
                        total += data.size
                        out[name] = data
                    }
                }
                e = zis.nextEntry
            }
        }
        return out
    }

    private fun newParser(data: ByteArray): XmlPullParser {
        val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        // v1.39：去掉 UTF-8 BOM 并让解析器按 BOM / XML 声明自动识别编码，避免首个字符串带 \uFEFF
        val start = if (data.size >= 3 && data[0] == 0xEF.toByte() && data[1] == 0xBB.toByte() && data[2] == 0xBF.toByte()) 3 else 0
        p.setInput(ByteArrayInputStream(data, start, data.size - start), "UTF-8")
        return p
    }

    /** sharedStrings.xml：每个 <si> 是一条字符串，里面可能被拆成多个 <r><t> 片段 */
    private fun parseSharedStrings(data: ByteArray): List<String> {
        val result = ArrayList<String>()
        val p = newParser(data)
        var event = p.eventType
        var cur: StringBuilder? = null
        var inT = false
        // v1.39：<rPh> 是拼音标注（中文 Excel 偶发带），不是单元格正文，不能拼进商户名
        var inPhonetic = false
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (p.name) {
                    "si" -> cur = StringBuilder()
                    "rPh" -> inPhonetic = true
                    "t" -> if (!inPhonetic) inT = true
                }
                XmlPullParser.TEXT -> if (inT && !inPhonetic && cur != null) cur.append(p.text ?: "")
                XmlPullParser.END_TAG -> when (p.name) {
                    "t" -> inT = false
                    "rPh" -> inPhonetic = false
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
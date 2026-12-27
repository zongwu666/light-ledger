package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.TYPE_INCOME
import java.nio.charset.Charset
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

/**
 * v1.38：把轻记的流水导出成市面上主流记账软件能直接导入的格式。
 *
 * 表头与字段顺序均按各家官方模板 / 官方文档核对：
 *  - 钱迹：官方模板 V10（13 列）https://docs.qianjiapp.com/other/import_templete.html
 *  - 一羽：官方 template3.csv（13 列），同时可被一木记账的通用表头识别
 *  - 鲨鱼记账：App 导出 CSV（5 列，UTF-16 LE，日期 yyyy年M月d日）
 *  - 随手记：网页版「导入导出 → 随手记 web 版」Excel 模板（支出 / 收入 / 转账 三个工作表）
 *
 * 本文件刻意不依赖任何 android.* API，方便在 JVM 单元测试里逐字段验证。
 */
data class ExportTx(
    val type: Int,
    val amountCents: Long,
    val categoryName: String,
    val note: String,
    val merchant: String,
    val timeMillis: Long,
)

enum class CompatFormat(
    val key: String,
    /** 对话框里的标题（简体中文原文即翻译 key） */
    val title: String,
    /** 用法提示（简体中文原文即翻译 key） */
    val hint: String,
    val ext: String,
    val mime: String,
    /** 文件名里的来源标签 */
    val fileLabel: String,
) {
    GENERIC(
        key = "generic",
        title = "通用模板（推荐）",
        hint = "一羽记账模板导入、一木记账通用识别、Excel / WPS 都能打开",
        ext = "csv",
        mime = "text/csv",
        fileLabel = "通用模板",
    ),
    QIANJI(
        key = "qianji",
        title = "钱迹",
        hint = "钱迹 App 选「模板导入」；一木记账选「钱迹」来源也能导入",
        ext = "csv",
        mime = "text/csv",
        fileLabel = "钱迹",
    ),
    SHARK(
        key = "shark",
        title = "鲨鱼记账",
        hint = "鲨鱼记账直接导入；一木记账选「鲨鱼记账」来源也能导入",
        ext = "csv",
        mime = "text/csv",
        fileLabel = "鲨鱼记账",
    ),
    SUISHOUJI(
        key = "suishouji",
        title = "随手记",
        hint = "随手记网页版选「随手记 web 版」导入，Excel 含支出 / 收入工作表",
        ext = "xlsx",
        mime = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        fileLabel = "随手记",
    );

    companion object {
        fun fromKey(key: String): CompatFormat = entries.firstOrNull { it.key == key } ?: GENERIC
    }
}

object LedgerExporter {

    const val QIANJI_HEADER = "时间,分类,二级分类,类型,金额,账户1,账户2,备注,账单标记,手续费,优惠券,标签,账单图片"
    const val YIYU_HEADER = "日期,类型,分类,金额,账户,账户2,备注,账单图片,标签,手续费,优惠,不计预算,不计收支"
    const val SHARK_HEADER = "日期,收支类型,类别,金额,备注"
    const val SUISHOUJI_HEADER = "交易类型,日期,分类,子分类,账户1,账户2,金额,成员,商家,项目,备注"

    private val QIANJI_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    private val SHARK_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy年M月d日")
    private val SUISHOUJI_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    private val FILE_STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")

    /** 导出文件名，例如「轻记-通用模板-20261227-1530.csv」 */
    fun suggestFileName(
        format: CompatFormat,
        nowMillis: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): String {
        val stamp = FILE_STAMP.format(Instant.ofEpochMilli(nowMillis).atZone(zone))
        return "轻记-${format.fileLabel}-$stamp.${format.ext}"
    }

    fun build(
        format: CompatFormat,
        rows: List<ExportTx>,
        zone: ZoneId = ZoneId.systemDefault(),
    ): ByteArray {
        val sorted = rows.sortedBy { it.timeMillis }
        return when (format) {
            CompatFormat.GENERIC -> utf8Bom(buildYiyuCsv(sorted, zone))
            CompatFormat.QIANJI -> utf8Bom(buildQianjiCsv(sorted, zone))
            CompatFormat.SHARK -> buildSharkCsv(sorted, zone)
            CompatFormat.SUISHOUJI -> buildSuishoujiXlsx(sorted, zone)
        }
    }

    // ---------- 钱迹：13 列模板 ----------
    fun buildQianjiCsv(rows: List<ExportTx>, zone: ZoneId): String {
        val sb = StringBuilder()
        sb.append(QIANJI_HEADER).append("\r\n")
        for (r in rows) {
            val time = QIANJI_TIME.format(Instant.ofEpochMilli(r.timeMillis).atZone(zone))
            sb.append(csvRow(
                time,
                clean(r.categoryName).ifBlank { "其他" },
                "",                     // 二级分类
                typeLabel(r.type),      // 类型
                money(r.amountCents),   // 金额
                "",                     // 账户1（可空，导入不自动调余额）
                "",                     // 账户2
                fullNote(r),
                "", "", "", "",         // 账单标记 / 手续费 / 优惠券 / 标签
                "",                     // 账单图片
            ))
        }
        return sb.toString()
    }

    // ---------- 一羽官方模板 / 一木通用识别：13 列 ----------
    fun buildYiyuCsv(rows: List<ExportTx>, zone: ZoneId): String {
        val sb = StringBuilder()
        sb.append(YIYU_HEADER).append("\r\n")
        for (r in rows) {
            val time = QIANJI_TIME.format(Instant.ofEpochMilli(r.timeMillis).atZone(zone))
            val note = fullNote(r).let { if (it.length > 80) it.take(79) + "…" else it }
            sb.append(csvRow(
                time,
                typeLabel(r.type),      // 类型：收入 / 支出
                clean(r.categoryName).ifBlank { "其他" },
                money(r.amountCents),
                "现金",                 // 账户（必填；应用内没有同名账户时会提示，不阻断）
                "",                     // 账户2
                note,
                "", "", "", "", "", "", // 图片 / 标签 / 手续费 / 优惠 / 不计预算 / 不计收支
            ))
        }
        return sb.toString()
    }

    // ---------- 鲨鱼记账：5 列 CSV，UTF-16 LE with BOM ----------
    fun buildSharkCsv(rows: List<ExportTx>, zone: ZoneId): ByteArray {
        val sb = StringBuilder()
        sb.append(SHARK_HEADER).append("\r\n")
        for (r in rows) {
            val date = SHARK_DATE.format(Instant.ofEpochMilli(r.timeMillis).atZone(zone))
            sb.append(csvRow(
                date,
                typeLabel(r.type),
                clean(r.categoryName).ifBlank { "其他" },
                money(r.amountCents),
                fullNote(r),
            ))
        }
        val body = sb.toString().toByteArray(Charsets.UTF_16LE)
        return byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + body
    }

    // ---------- 随手记网页版：3 个 sheet 的 xlsx ----------
    fun buildSuishoujiXlsx(rows: List<ExportTx>, zone: ZoneId): ByteArray {
        val header = SUISHOUJI_HEADER.split(",").map { XlsxWriter.Cell(it) }
        val expense = rows.filter { it.type != TYPE_INCOME }.map { suishoujiRow(it, zone, "支出") }
        val income = rows.filter { it.type == TYPE_INCOME }.map { suishoujiRow(it, zone, "收入") }
        return XlsxWriter.write(
            listOf(
                XlsxWriter.Sheet("支出", listOf(header) + expense),
                XlsxWriter.Sheet("收入", listOf(header) + income),
                XlsxWriter.Sheet("转账", listOf(header)),
            )
        )
    }

    private fun suishoujiRow(r: ExportTx, zone: ZoneId, typeText: String): List<XlsxWriter.Cell> {
        val time = SUISHOUJI_TIME.format(Instant.ofEpochMilli(r.timeMillis).atZone(zone))
        return listOf(
            XlsxWriter.Cell(typeText),                              // 交易类型
            XlsxWriter.Cell(time),                                  // 日期
            XlsxWriter.Cell(clean(r.categoryName).ifBlank { "其他" }), // 分类
            XlsxWriter.Cell(""),                                    // 子分类
            XlsxWriter.Cell("现金"),                                // 账户1
            XlsxWriter.Cell(""),                                    // 账户2
            XlsxWriter.Cell(money(r.amountCents), number = true),   // 金额
            XlsxWriter.Cell(""),                                    // 成员
            XlsxWriter.Cell(clean(r.merchant)),                     // 商家
            XlsxWriter.Cell(""),                                    // 项目
            XlsxWriter.Cell(clean(r.note)),                         // 备注
        )
    }

    // ---------- 公共字段处理 ----------
    private fun typeLabel(type: Int): String = if (type == TYPE_INCOME) "收入" else "支出"

    internal fun money(cents: Long): String = centsToPlain(abs(cents))

    /** 备注 = 商家 + 备注，去掉重复；两者都空时留空 */
    internal fun fullNote(r: ExportTx): String {
        val merchant = clean(r.merchant)
        val note = clean(r.note)
        return when {
            merchant.isEmpty() -> note
            note.isEmpty() -> merchant
            note.contains(merchant, ignoreCase = true) -> note
            merchant.contains(note, ignoreCase = true) -> merchant
            else -> "$merchant $note"
        }
    }

    private fun clean(s: String): String = s.trim()

    private fun csvRow(vararg cells: String): String =
        cells.joinToString(",") { csvField(it) } + "\r\n"

    /**
     * RFC 4180 转义：含逗号 / 引号 / 换行时加双引号并把引号翻倍。
     * 同时避免备注以 = + - @ 开头被 Excel 当公式执行（纯数字负数除外）。
     */
    internal fun csvField(raw: String): String {
        var s = raw.replace("\r\n", "\n").replace('\r', '\n')
        val first = s.firstOrNull()
        if (first == '=' || first == '@' ||
            ((first == '+' || first == '-') && s.getOrNull(1)?.isDigit() != true)
        ) {
            s = "'$s"
        }
        val needsQuote = s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        return if (needsQuote) "\"${s.replace("\"", "\"\"")}\"" else s
    }

    private fun utf8Bom(text: String): ByteArray {
        val body = text.toByteArray(Charset.forName("UTF-8"))
        return byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + body
    }
}
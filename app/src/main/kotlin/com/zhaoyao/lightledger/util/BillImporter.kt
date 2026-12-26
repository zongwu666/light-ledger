package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.Category
import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.data.TYPE_INCOME
import com.zhaoyao.lightledger.data.TxRecord
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.zip.ZipInputStream

data class BillParseResult(
    val records: List<TxRecord>,
    val skipped: Int,
    /** wechat / alipay / jd / taobao / tmall / pdd / jdorder / shop */
    val source: String,
    val label: String,
)

/**
 * 账单解析 + 自动分类。支持：
 *  - 微信支付账单（csv / xlsx / zip）
 *  - 支付宝账单（csv / xlsx / zip）
 *  - 京东钱包账单（csv / xlsx，表头和支付宝类似）
 *  - 淘宝 / 天猫 / 京东 / 拼多多 订单导出（xlsx / csv，一行一个订单）
 *  - 轻记 v1.18 自动合并后的「轻记合并账单.csv」（可反复再次导入 / 再合并）
 */
object BillImporter {

    // v1.31：补齐淘宝「等待买家付款」、拼多多「拼单中 / 待分享」等未付款状态，避免把没付钱的订单导成支出
    private val ORDER_SKIP_STATUS = listOf(
        "关闭", "取消", "作废", "未付款", "待付款", "等待付款", "等待买家付款", "待支付", "未支付",
        "拼单中", "待成团", "待分享", "交易失败", "已失效", "退款",
    )
    private val PAY_SKIP_STATUS = listOf("关闭", "失败", "退款")

    fun parse(fileName: String, bytes: ByteArray, categories: List<Category>): BillParseResult {
        if (bytes.isEmpty()) throw IllegalArgumentException("文件是空的")

        val lowerName = fileName.lowercase()
        // 先判断 xlsx：.xlsx 本身也是 zip，不能直接走压缩包解压分支
        if (XlsxReader.tryRead(bytes) != null) return parseOne(fileName, bytes, categories)
        if (lowerName.endsWith(".xlsx")) {
            throw IllegalArgumentException("xlsx 文件无法读取（可能已损坏、加密或实际不是 Excel 文件），请重新导出，或用 WPS / Excel 另存为 .xlsx / .csv 再导入")
        }
        if (isZip(bytes)) {
            // v1.22：压缩包里可能有「支付明细 + 退款明细」多个表格，逐个尝试并选记录最多的那张，
            // 不再盲目取第一个文件；加密压缩包给出明确提示。
            val sheets = try {
                readZipSheets(bytes)
            } catch (_: Throwable) {
                throw IllegalArgumentException("压缩包无法解压：如果是微信 / 支付宝带密码的压缩包，请先用解压码解压出 csv / xlsx 再导入（原压缩包会保留）")
            }
            if (sheets.isEmpty()) throw IllegalArgumentException("压缩包里没找到表格文件（csv / xlsx）")
            var best: BillParseResult? = null
            var firstErr: Throwable? = null
            for ((entryName, data) in sheets) {
                if (data.isEmpty()) continue
                val r = try {
                    parseOne("$fileName/$entryName", data, categories)
                } catch (e: Throwable) {
                    if (firstErr == null) firstErr = e
                    null
                }
                if (r != null && (best == null || r.records.size > best.records.size)) best = r
            }
            if (best != null) return best
            throw IllegalArgumentException(
                "压缩包里的表格无法导入（${firstErr?.message ?: "没有可识别的表头"}）。" +
                    "如果是带密码的微信 / 支付宝压缩包，请先解压出 csv / xlsx 再导入，原压缩包会保留。"
            )
        }
        if (lowerName.endsWith(".xls")) {
            throw IllegalArgumentException("这是旧版 .xls 表格，请用 WPS / Excel 打开后另存为 .xlsx 或 .csv 再导入")
        }
        return parseOne(fileName, bytes, categories)
    }

    private fun parseOne(fileName: String, bytes: ByteArray, categories: List<Category>): BillParseResult {
        if (bytes.isEmpty()) throw IllegalArgumentException("文件是空的")
        // 1. 统一成行列表：xlsx 直接读第一张表；否则按文本 csv 解析
        val rows: List<List<String>> = run {
            val xlsx = XlsxReader.tryRead(bytes)
            if (xlsx != null) {
                xlsx.map { r -> r.map { clean(it) } }.filter { r -> r.any { it.isNotEmpty() } }
            } else {
                val text = decodeSmart(bytes)
                // v1.31：按 CSV 引号规则拆行，支持引号字段里的逗号、换行和 "" 转义
                splitCsvRecords(text)
                    .map { line -> parseCsvLine(line.trim().trimStart('`').trim()).map { clean(it) } }
                    .filter { it.isNotEmpty() }
            }
        }

        // 2. 找表头：支付账单（含「交易时间」+「收/支」）或购物订单导出（订单号 + 金额 + 时间）
        val payHeaderIdx = rows.indexOfFirst { isPayHeader(it) }
        val orderHeaderIdx = rows.indexOfFirst { isOrderHeader(it) }
        val useOrder = orderHeaderIdx >= 0 && (payHeaderIdx < 0 || orderHeaderIdx < payHeaderIdx)
        val headerIdx = if (useOrder) orderHeaderIdx else payHeaderIdx
        if (headerIdx < 0) {
            throw IllegalArgumentException("没找到账单表头，请确认是微信 / 支付宝 / 京东 / 拼多多 / 淘宝账单或订单导出文件")
        }
        val header = rows[headerIdx].map { normalizeHeader(it) }.toList()
        val preamble = (rows.take(headerIdx).flatten() + fileName).joinToString(" ")

        val col: (List<String>) -> Int = { names ->
            val exact = names.firstNotNullOfOrNull { n -> header.indexOfFirst { it == n }.takeIf { i -> i >= 0 } }
            exact ?: names.firstNotNullOfOrNull { n -> header.indexOfFirst { it.contains(n) }.takeIf { i -> i >= 0 } } ?: -1
        }

        val catId = HashMap<String, Long>()
        for (c in categories) catId["${c.type}:${c.name}"] = c.id
        fun resolve(type: Int, merchant: String, detail: String, fallbackName: String): Long {
            var name = AutoCategory.categoryNameForMerchant(merchant, detail, type)
            if (name == "其他" && fallbackName != "其他" && catId.containsKey("$type:$fallbackName")) name = fallbackName
            return catId["$type:$name"] ?: catId["$type:其他"] ?: categories.firstOrNull { it.type == type }?.id ?: 0L
        }

        return if (useOrder) {
            parseOrderExport(rows, headerIdx, preamble, fileName, col, ::resolve)
        } else {
            parsePaymentBill(rows, headerIdx, header, preamble, col, ::resolve, categories)
        }
    }

    // ------------------------------------------------------------------ 支付账单

    private fun parsePaymentBill(
        rows: List<List<String>>,
        headerIdx: Int,
        header: List<String>,
        preamble: String,
        col: (List<String>) -> Int,
        resolve: (Int, String, String, String) -> Long,
        categories: List<Category>,
    ): BillParseResult {
        val iTime = col(listOf("交易时间", "交易日期", "付款时间", "时间"))
        // v1.31：支付宝同时有「交易创建时间」和「付款时间」，部分收入 / 转账行付款时间为空，回退到创建时间
        val iTimeFallback = col(listOf("交易创建时间", "创建时间", "下单时间", "订单创建时间"))
        val iDir = col(listOf("收/支", "收支"))
        // v1.32：支付宝旧版流水里余额宝收益等收入行的「收/支」可能为空，方向写在「资金状态=已收入/已支出」里
        val iFundStatus = col(listOf("资金状态", "收支状态"))
        val iAmount = col(listOf("金额(元)", "金额（元）", "金额", "交易金额"))
        val iMerchant = col(listOf("交易对方", "商户名称", "交易商户", "对方户名", "商户"))
        val iGoods = col(listOf("商品说明", "商品", "交易说明", "商品名称", "交易备注"))
        val iStatus = col(listOf("当前状态", "交易状态", "状态"))
        val iTradeType = col(listOf("交易类型", "交易分类", "类型"))
        // v1.31：支付宝官方导出第一列是「交易号」，以前漏了它导致交易单号全空、跨年账单只能靠模糊去重
        val iExt = col(listOf("交易单号", "交易订单号", "交易号", "交易流水号", "订单号", "流水号", "商户单号"))
        val iPlatform = col(listOf("平台"))
        val iCategory = col(listOf("分类"))

        val sig = header.joinToString("|")
        val lowPre = preamble.lowercase()
        val mergedMode = header.any { it == "平台" } && header.any { it == "分类" }
        val source = when {
            mergedMode -> "merged"
            preamble.contains("轻记演练") -> "mock"
            preamble.contains("微信") || lowPre.contains("wechat") || lowPre.contains("weixin") || sig.contains("商户单号") -> "wechat"
            preamble.contains("京东") || lowPre.contains("jd") -> "jd"
            preamble.contains("拼多多") || lowPre.contains("pdd") || lowPre.contains("pinduoduo") -> "pdd"
            preamble.contains("支付宝") || sig.contains("交易订单号") || sig.contains("对方账号") || sig.contains("收/付款方式") -> "alipay"
            else -> "alipay"
        }
        val label = when (source) {
            "merged" -> "轻记合并账单"
            "mock" -> "演练账单"
            "wechat" -> "微信支付账单"
            "jd" -> "京东账单"
            "pdd" -> "拼多多账单"
            else -> "支付宝账单"
        }

        val records = ArrayList<TxRecord>()
        var skipped = 0
        val seenExt = HashMap<String, Int>()
        for (r in rows.drop(headerIdx + 1)) {
            if (r.size < 4) continue
            fun cell(i: Int) = if (i in r.indices) r[i].trim() else ""
            val timeStr = cell(iTime).ifBlank { if (iTimeFallback >= 0 && iTimeFallback != iTime) cell(iTimeFallback) else "" }
            if (parseDateTimeMillis(timeStr) == null) continue

            val dirRaw = cell(iDir)
            val fund = if (iFundStatus >= 0 && iFundStatus != iDir) cell(iFundStatus) else ""
            val dir = if (dirRaw.isNotBlank()) dirRaw else when {
                fund.contains("已收入") || fund == "收入" || fund.contains("已收款") || fund == "已收" -> "收入"
                fund.contains("已支出") || fund == "支出" || fund.contains("已付款") -> "支出"
                else -> ""
            }
            val type = when {
                dir.contains("不计") -> { skipped++; continue }
                dir == "支出" || dir == "支" || dir.contains("支出") -> TYPE_EXPENSE
                dir == "收入" || dir == "收" || dir.contains("收入") -> TYPE_INCOME
                else -> { skipped++; continue }
            }
            val status = cell(iStatus)
            if (PAY_SKIP_STATUS.any { status.contains(it) }) { skipped++; continue }

            // v1.32：部分平台模板的「金额」列带负号，不能直接丢弃；统一按绝对值和「收/支」方向记账
            val parsedAmount = parseYuanToCents(cell(iAmount).replace("+", "")) ?: run { skipped++; continue }
            val amount = kotlin.math.abs(parsedAmount)
            if (amount <= 0) { skipped++; continue }
            val timeMillis = parseDateTimeMillis(timeStr) ?: run { skipped++; continue }

            val merchant = cell(iMerchant)
            val goods = cell(iGoods)
            val note = if (goods.isNotBlank() && goods != "/") goods else ""
            // v1.31：微信 / 支付宝「转账」行的商品说明常常是「/」，把交易类型也交给分类器，转账归「人情」
            val tradeType = if (iTradeType >= 0 && iTradeType != iGoods) cell(iTradeType) else ""
            val detailForCategory = listOf(goods, tradeType).filter { it.isNotBlank() && it != "/" }.joinToString(" ")
            val rawExt = cell(iExt)
            val extId = uniqueExt(rawExt, seenExt)
            val rowSource = if (mergedMode) sourceFromPlatformLabel(cell(iPlatform)) else source
            val storedCat = if (mergedMode) cell(iCategory) else ""
            val categoryId = if (storedCat.isNotBlank()) {
                categories.firstOrNull { it.type == type && it.name == storedCat }?.id
                    ?: resolve(type, merchant, detailForCategory, storedCat)
            } else {
                resolve(type, merchant, detailForCategory, "其他")
            }

            records.add(
                TxRecord(
                    type = type,
                    amountCents = amount,
                    categoryId = categoryId,
                    note = note,
                    merchant = merchant,
                    timeMillis = timeMillis,
                    source = rowSource,
                    extId = extId,
                )
            )
        }
        return BillParseResult(records, skipped, source, label)
    }

    // ------------------------------------------------------------------ 购物订单导出

    private fun parseOrderExport(
        rows: List<List<String>>,
        headerIdx: Int,
        preamble: String,
        fileName: String,
        col: (List<String>) -> Int,
        resolve: (Int, String, String, String) -> Long,
    ): BillParseResult {
        val iTime = col(listOf("订单提交时间", "下单时间", "订单创建时间", "创建时间", "下单日期", "订单时间", "成交时间", "订单成交时间", "付款时间", "支付时间", "时间"))
        val iAmount = col(listOf("实付金额", "实付款", "实付", "订单实付金额", "订单金额", "应付金额", "商品金额", "金额"))
        val iMerchant = col(listOf("店铺名称", "店铺", "卖家昵称", "卖家名称", "卖家", "商家名称", "商家"))
        val iGoods = col(listOf("商品名称", "商品标题", "宝贝标题", "宝贝名称", "商品明细", "商品"))
        val iStatus = col(listOf("订单状态", "交易状态", "状态"))
        val iExt = col(listOf("订单号", "订单编号", "订单号码", "主订单编号"))

        val lowPre = preamble.lowercase()
        val source = when {
            preamble.contains("天猫") || lowPre.contains("tmall") -> "tmall"
            preamble.contains("淘宝") || lowPre.contains("taobao") || preamble.contains("已买到的宝贝") || preamble.contains("已买到的货物") -> "taobao"
            preamble.contains("拼多多") || lowPre.contains("pdd") || lowPre.contains("pinduoduo") -> "pdd"
            preamble.contains("京东") || lowPre.contains("jd") -> "jdorder"
            else -> "shop"
        }
        val label = when (source) {
            "tmall" -> "天猫订单"
            "taobao" -> "淘宝订单"
            "pdd" -> "拼多多订单"
            "jdorder" -> "京东订单"
            else -> "购物订单"
        }
        val platformName = when (source) {
            "tmall" -> "天猫"
            "taobao" -> "淘宝"
            "pdd" -> "拼多多"
            "jdorder" -> "京东"
            else -> "购物"
        }

        val records = ArrayList<TxRecord>()
        var skipped = 0
        val seenExt = HashMap<String, Int>()
        for (r in rows.drop(headerIdx + 1)) {
            if (r.size < 2) continue
            fun cell(i: Int) = if (i in r.indices) r[i].trim() else ""
            val timeStr = cell(iTime)
            val timeMillis = parseDateTimeMillis(timeStr) ?: continue

            val status = cell(iStatus)
            if (ORDER_SKIP_STATUS.any { status.contains(it) }) { skipped++; continue }

            val amount = kotlin.math.abs(
                parseYuanToCents(cell(iAmount).replace("+", "")) ?: run { skipped++; continue }
            )
            if (amount <= 0) { skipped++; continue }

            val shop = cell(iMerchant).ifBlank { platformName }
            val goods = cell(iGoods)
            val rawExt = cell(iExt)
            val extId = uniqueExt(rawExt, seenExt)

            records.add(
                TxRecord(
                    type = TYPE_EXPENSE,
                    amountCents = amount,
                    categoryId = resolve(TYPE_EXPENSE, shop, goods, "购物"),
                    note = goods.ifBlank { shop },
                    merchant = shop,
                    timeMillis = timeMillis,
                    source = source,
                    extId = extId,
                )
            )
        }
        return BillParseResult(records, skipped, source, label)
    }

    // ------------------------------------------------------------------ 表头识别

    private fun sourceFromPlatformLabel(label: String): String = when {
        label.contains("演练") -> "mock"
        label.contains("微信") || label.contains("wechat", true) -> "wechat"
        label.contains("支付宝") || label.contains("alipay", true) -> "alipay"
        label.contains("天猫") || label.contains("tmall", true) -> "tmall"
        label.contains("淘宝") || label.contains("taobao", true) -> "taobao"
        label.contains("拼多多") || label.contains("pdd", true) -> "pdd"
        label.contains("京东") || label.contains("jd", true) -> "jdorder"
        else -> "merged"
    }

    private fun normalizeHeader(s: String): String =
        clean(s).replace("（", "(").replace("）", ")").replace(" ", "")

    private fun isPayHeader(row: List<String>): Boolean {
        val cells = row.map { normalizeHeader(it) }
        // v1.31：支付宝旧版导出表头是「交易号, 交易创建时间, 付款时间 … 收/支 …」没有「交易时间」列
        val hasTime = cells.any {
            it == "交易时间" || it == "交易日期" || it == "付款时间" || it == "交易创建时间" ||
                it == "创建时间" || it == "记账时间"
        }
        if (!hasTime) return false
        val hasDir = cells.any { it.contains("收/支") || it == "收支" || it == "收支类型" }
        val hasAmount = cells.any { it.contains("金额") }
        return hasDir && hasAmount
    }

    private fun isOrderHeader(row: List<String>): Boolean {
        val cells = row.map { normalizeHeader(it) }
        val idNames = listOf("订单号", "订单编号", "订单号码", "主订单编号", "子订单编号", "子订单号")
        val hasId = cells.any { c -> idNames.any { c == it || c.contains(it) } }
        val amountNames = listOf("实付金额", "实付款", "实付", "订单金额", "商品金额", "应付金额")
        val hasAmount = cells.any { c -> amountNames.any { c == it || c.contains(it) } }
        // v1.31：拼多多「订单成交时间」、京东「下单时间」、淘宝「订单创建时间」等都能识别
        val hasTime = cells.any { it.contains("时间") || it.contains("日期") }
        return hasId && hasAmount && hasTime
    }

    // ------------------------------------------------------------------ 小工具

    private fun uniqueExt(raw: String, seen: MutableMap<String, Int>): String {
        val cleaned = RecordDedupe.cleanExtRaw(raw)
        if (cleaned.isBlank()) return ""
        val n = (seen[cleaned] ?: 0) + 1
        seen[cleaned] = n
        return if (n == 1) cleaned else "$cleaned#$n"
    }

    private fun clean(s: String): String =
        s.replace("\uFEFF", "").trim().trim('\t', '"', '\'', '`').trim()

    private fun isZip(b: ByteArray): Boolean = b.size > 4 && b[0] == 0x50.toByte() && b[1] == 0x4B.toByte()

    private fun readZipSheets(zipBytes: ByteArray): List<Pair<String, ByteArray>> {
        val out = ArrayList<Pair<String, ByteArray>>()
        // v1.22：限制压缩包解压后的总内存（最多 12 张表、单张 15MB、合计 40MB），防止异常压缩包占满内存
        var totalAll = 0L
        val maxAll = 40L * 1024L * 1024L
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null && out.size < 12) {
                if (!entry.isDirectory) {
                    val lower = entry.name.lowercase()
                    if (lower.endsWith(".csv") || lower.endsWith(".xlsx")) {
                        val bufOut = ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        var total = 0L
                        var tooBig = false
                        while (true) {
                            val n = zis.read(buf)
                            if (n <= 0) break
                            total += n
                            if (total > 15L * 1024L * 1024L || totalAll + total > maxAll) { tooBig = true; break }
                            bufOut.write(buf, 0, n)
                        }
                        if (!tooBig) {
                            val bytes = bufOut.toByteArray()
                            totalAll += bytes.size
                            out.add(entry.name to bytes)
                        }
                    }
                }
                entry = zis.nextEntry
            }
        }
        return out
    }

    private fun decodeSmart(bytes: ByteArray): String {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        // v1.22：部分 Excel / 支付宝导出的 CSV 是 UTF-16LE / BE 带 BOM，直接按 UTF-8/GB18030 读会全是乱码
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }
        return try {
            val dec = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            dec.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: Exception) {
            String(bytes, Charset.forName("GB18030"))
        }
    }

    /** 按 CSV 规则拆记录：只在引号外遇到换行时才结束一条记录，引号内的换行保留在字段中 */
    internal fun splitCsvRecords(text: String): List<String> {
        val out = ArrayList<String>()
        val sb = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (ch == '"') {
                if (inQuotes && i + 1 < text.length && text[i + 1] == '"') {
                    sb.append("\"\"")
                    i++
                } else {
                    inQuotes = !inQuotes
                    sb.append(ch)
                }
            } else if ((ch == '\n' || ch == '\r') && !inQuotes) {
                if (ch == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                out.add(sb.toString())
                sb.clear()
            } else {
                sb.append(ch)
            }
            i++
        }
        if (sb.isNotEmpty()) out.add(sb.toString())
        return out
    }

    private fun parseCsvLine(line: String): List<String> {
        if (line.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        val sb = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' -> {
                    if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                        sb.append('"'); i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                ch == ',' && !inQuotes -> {
                    out.add(sb.toString()); sb.clear()
                }
                else -> sb.append(ch)
            }
            i++
        }
        out.add(sb.toString())
        return out
    }
}
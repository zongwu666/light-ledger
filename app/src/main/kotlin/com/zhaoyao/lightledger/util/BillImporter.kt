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
                // v1.39：支付宝部分导出是 | 或 Tab 分隔；自动识别分隔符
                val rawRecords = splitCsvRecords(text)
                val delimiter = detectDelimiter(rawRecords)
                // v1.31：按 CSV 引号规则拆行，支持引号字段里的逗号、换行和 "" 转义
                rawRecords
                    .map { line -> parseCsvLine(line.trim().trimStart('`').trim(), delimiter).map { clean(it) } }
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
        fun resolve(type: Int, merchant: String, detail: String, fallbackName: String, platformCat: String = ""): Long {
            // v1.39：「含学校一律吃饭」优先于平台分类；其次平台自带的交易分类作为兜底
            var name = if (type != TYPE_INCOME && AutoCategory.hasSchoolKeyword("$merchant $detail")) {
                "餐饮"
            } else {
                AutoCategory.categoryNameForMerchant(merchant, detail, type)
            }
            val mapped = AutoCategory.categoryFromPlatform(platformCat, merchant, detail, type)
            if (mapped != null && mapped != name) {
                if (name == "其他" || AutoCategory.isAmbiguousPlatform(merchant)) name = mapped
            }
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
        resolve: (Int, String, String, String, String) -> Long,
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
        // 注意：「交易分类」是平台分类，只走 iPlatformCat 做兜底，不塞进商品说明里
        val iTradeType = col(listOf("交易类型", "类型"))
        // v1.31：支付宝官方导出第一列是「交易号」，以前漏了它导致交易单号全空、跨年账单只能靠模糊去重
        val iExt = col(listOf("交易单号", "交易订单号", "交易号", "交易流水号", "订单号", "流水号", "商户单号"))
        val iPlatform = col(listOf("平台"))
        val iCategory = col(listOf("分类"))
        // 新版支付宝账单有「交易分类」列（餐饮美食 / 交通出行 / 文化休闲…），直接用来兜底分类
        val iPlatformCat = header.indexOfFirst { it == "交易分类" }.takeIf { it >= 0 } ?: -1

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
            val platformCat = if (!mergedMode && iPlatformCat >= 0) cell(iPlatformCat) else ""
            val categoryId = if (storedCat.isNotBlank()) {
                categories.firstOrNull { it.type == type && it.name == storedCat }?.id
                    ?: resolve(type, merchant, detailForCategory, storedCat, platformCat)
            } else {
                resolve(type, merchant, detailForCategory, "其他", platformCat)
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

    /**
     * 单元格清理：v1.39 起先修「UTF-8 被当成 GBK / Latin-1」的乱码（文件在别处被错误转存时会出现），
     * 再清掉 BOM、图标字体私人区字符、控制符与零宽字符。
     */
    private fun clean(s: String): String =
        TextSanitizer.cleanField(s.replace("\uFEFF", "")).trim().trim('\t', '"', '\'', '`').trim()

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

    /**
     * v1.39：编码识别改为「候选解码 + 评分」，不再「UTF-8 严格解码一旦失败就整份按 GB18030」。
     *  - UTF-8 文件末尾被截断（自动导入刚好读到下载中的半截文件）时，只坏最后一个字，
     *    以前会整份按 GBK 解成「闄曡タ绉戞妧澶у」这种乱码，商户名和分类全毁；
     *  - 现在严格 UTF-8 失败后会用「宽松 UTF-8（只把坏字节替换成 ）」参与评分，配合账单表头关键词，
     *    正确的那份解码方式得分远高于错配的 GBK / Big5；
     *  - 同时支持 UTF-16LE/BE 无 BOM（Excel「Unicode 文本」另存）与 Big5（港澳台繁体导出）。
     */
    internal fun decodeSmart(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        // BOM 优先
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8).replace("\u0000", "")
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE).replace("\u0000", "")
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE).replace("\u0000", "")
        }
        // 无 BOM 的 UTF-16（ASCII / 数字占一半字节为 0）
        if (looksUtf16(bytes, little = true)) {
            return String(bytes, Charsets.UTF_16LE).replace("\u0000", "")
        }
        if (looksUtf16(bytes, little = false)) {
            return String(bytes, Charsets.UTF_16BE).replace("\u0000", "")
        }

        val utf8Strict = decodeStrict(bytes, Charsets.UTF_8)
        val candidates = ArrayList<String>(4)
        if (utf8Strict != null) candidates.add(utf8Strict)
        candidates.add(decodeLenient(bytes, Charsets.UTF_8))
        candidates.add(decodeLenient(bytes, Charset.forName("GB18030")))
        candidates.add(decodeLenient(bytes, Charset.forName("Big5")))

        var best = candidates[0]
        var bestScore = Long.MIN_VALUE
        for ((idx, c) in candidates.withIndex()) {
            var sc = scoreEncoding(c)
            // 严格 UTF-8 本来就干净，同分优先它（避免短文件 GBK 误判）
            if (idx == 0 && utf8Strict != null) sc += 10
            if (sc > bestScore) {
                bestScore = sc
                best = c
            }
        }
        return best.replace("\u0000", "")
    }

    private fun decodeStrict(bytes: ByteArray, cs: Charset): String? = try {
        cs.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: Throwable) {
        null
    }

    private fun decodeLenient(bytes: ByteArray, cs: Charset): String = try {
        cs.newDecoder()
            .onMalformedInput(CodingErrorAction.REPLACE)
            .onUnmappableCharacter(CodingErrorAction.REPLACE)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: Throwable) {
        String(bytes, cs)
    }

    private fun looksUtf16(bytes: ByteArray, little: Boolean): Boolean {
        if (bytes.size < 8 || bytes.size % 2 != 0) return false
        var zeros = 0
        var units = 0
        var i = 0
        while (i + 1 < bytes.size) {
            val hi = bytes[i + 1].toInt() and 0xFF
            val lo = bytes[i].toInt() and 0xFF
            if (if (little) hi == 0 else lo == 0) zeros++
            units++
            i += 2
        }
        return zeros >= 2 && zeros * 100 / units >= 10
    }

    private fun scoreEncoding(s: String): Long {
        var score = 0L
        val cap = minOf(s.length, 200_000)
        var i = 0
        while (i < cap) {
            val c = s[i].code
            score += when {
                c in 0x4E00..0x9FFF -> 4
                c in 0x3400..0x4DBF || c in 0xF900..0xFAFF -> 1
                c in '0'.code..'9'.code || c in 'A'.code..'Z'.code || c in 'a'.code..'z'.code -> 1
                c == 0x0A || c == 0x0D || c == 0x09 || c == ','.code || c == ' '.code -> 1
                c in 0x20..0x7E -> 1
                c == '¥'.code || c == '￥'.code || c in 0x3000..0x303F || c in 0xFF01..0xFF5E -> 2
                c == 0xFFFD -> -60
                c < 0x20 || c in 0x7F..0x9F -> -25
                c in 0xE000..0xF8FF -> -25
                c in 0x80..0x24F || c in 0x400..0x52F -> -4
                c in 0x3040..0x30FF -> -2
                else -> 0
            }
            i++
        }
        val head = s.take(4000)
        val hits = listOf(
            "交易时间", "交易对方", "交易分类", "交易类型", "收/支", "金额", "账单", "微信", "支付宝",
            "订单号", "商品", "商户", "收入", "支出", "退款", "付款时间", "交易单号", "金额(元)", "金额（元）",
        )
        for (k in hits) if (head.contains(k)) score += 300
        return score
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

    /** v1.39：识别 CSV 分隔符（英文逗号 / Tab / 管道符 / 分号），默认英文逗号 */
    internal fun detectDelimiter(records: List<String>): Char {
        val candidates = charArrayOf(',', '\t', '|', ';')
        for (line in records.take(80)) {
            val t = line.replace("\uFEFF", "")
            if (t.length < 8) continue
            val isHeaderish = t.contains("交易时间") || t.contains("交易对方") || t.contains("交易分类") ||
                t.contains("订单号") || t.contains("金额") || t.contains("收/支")
            if (!isHeaderish) continue
            var bestCh = ','
            var bestN = 0
            for (d in candidates) {
                val n = countOutsideQuotes(t, d)
                if (n > bestN) { bestN = n; bestCh = d }
            }
            if (bestN >= 2) return bestCh
        }
        return ','
    }

    private fun countOutsideQuotes(line: String, delimiter: Char): Int {
        var inQuotes = false
        var n = 0
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            if (ch == '"') {
                if (inQuotes && i + 1 < line.length && line[i + 1] == '"') i++ else inQuotes = !inQuotes
            } else if (ch == delimiter && !inQuotes) {
                n++
            }
            i++
        }
        return n
    }

    internal fun parseCsvLine(line: String, delimiter: Char = ','): List<String> {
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
                ch == delimiter && !inQuotes -> {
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
package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.Category
import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.data.TYPE_INCOME
import com.zhaoyao.lightledger.data.TxRecord
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.roundToInt

/** v1.42：一份奶蛙月度总结的全部统计数据（纯数据，方便单元测试与 HTML 渲染） */
data class MonthlyReportData(
    val yearMonth: String,
    val year: Int,
    val month: Int,
    val daysInMonth: Int,
    val generatedAt: Long,
    val totalExpenseCents: Long,
    val totalIncomeCents: Long,
    val balanceCents: Long,
    val txCount: Int,
    val expenseCount: Int,
    val incomeCount: Int,
    val activeDays: Int,
    val noSpendDays: Int,
    val avgDailyExpenseCents: Long,
    val topCategoryName: String,
    val topCategoryEmoji: String,
    val topCategoryCents: Long,
    val topCategorySharePercent: Int,
    val topMerchant: String,
    val topMerchantCents: Long,
    val topMerchantCount: Int,
    val biggestExpenseMerchant: String,
    val biggestExpenseCents: Long,
    val biggestExpenseDay: Int,
    val busiestExpenseDay: Int,
    val busiestExpenseCount: Int,
    val previousExpenseCents: Long,
    val expenseDeltaPercent: Int?,
    val budgetCents: Long,
    val grade: String,
    val gradeTitle: String,
    val verdict: String,
    val foodCount: Int,
    val foodCents: Long,
    val smallCount: Int,
    val smallCents: Long,
    val funCount: Int,
    val funCents: Long,
    val drinkCount: Int,
    val drinkCents: Long,
) {
    val isPanda: Boolean get() = expenseCount == 0 && incomeCount == 0
}

/**
 * 把某个月的流水 + 分类 + 预算汇总成奶蛙月报数据。
 * 所有除法都有 0 保护；空账本也能生成一份「奶蛙躺平月」报告，不会崩。
 */
object MonthlyReportBuilder {

    private val YM_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM")

    private val FUN_CATEGORY_WORDS = listOf("娱乐", "购物", "休闲", "游戏", "会员", "电影", "旅行", "旅游", "运动", "宠物", "美容", "美发", "数码", "服饰", "护肤", "文创", "逛街", "玩乐")
    private val DRINK_WORDS = listOf("奶茶", "咖啡", "饮品", "饮料", "豆奶", "牛奶", "果汁", "果茶", "茶百道", "蜜雪", "瑞幸", "星巴克", "喜茶", "霸王茶姬", "古茗", "库迪", "幸运咖", "一点点", "沪上阿姨", "柠季", "茶颜")
    private val FOOD_CATEGORY_WORDS = listOf("餐饮", "美食", "吃饭", "干饭", "食堂")

    fun build(
        yearMonth: String,
        records: List<TxRecord>,
        categories: List<Category>,
        budgets: Map<String, Long>,
        generatedAt: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): MonthlyReportData {
        val ym = runCatching { YearMonth.parse(yearMonth, YM_FMT) }.getOrElse { YearMonth.now(zone) }
        val ymKey = ym.format(YM_FMT)
        val daysInMonth = ym.lengthOfMonth()
        val catById = categories.associateBy { it.id }

        val monthRecords = records.filter {
            val d = Instant.ofEpochMilli(it.timeMillis).atZone(zone).toLocalDate()
            d.year == ym.year && d.monthValue == ym.monthValue
        }
        val prevYm = ym.minusMonths(1)
        val previousExpenseCents = records.filter {
            val d = Instant.ofEpochMilli(it.timeMillis).atZone(zone).toLocalDate()
            d.year == prevYm.year && d.monthValue == prevYm.monthValue && it.type == TYPE_EXPENSE && it.amountCents > 0
        }.sumOf { it.amountCents }

        var totalExpense = 0L
        var totalIncome = 0L
        var expenseCount = 0
        var incomeCount = 0
        val expenseDays = HashSet<Int>()
        val expenseCountByDay = HashMap<Int, Int>()
        val categoryExpense = HashMap<String, Long>()
        val categoryEmoji = HashMap<String, String>()
        val merchantExpense = HashMap<String, Long>()
        val merchantCount = HashMap<String, Int>()

        var biggestCents = 0L
        var biggestMerchant = ""
        var biggestDay = 0
        var foodCount = 0
        var foodCents = 0L
        var smallCount = 0
        var smallCents = 0L
        var funCount = 0
        var funCents = 0L
        var drinkCount = 0
        var drinkCents = 0L

        for (r in monthRecords) {
            val amount = r.amountCents.coerceAtLeast(0L)
            if (r.type == TYPE_INCOME) {
                totalIncome += amount
                if (amount > 0) incomeCount++
                continue
            }
            if (r.type != TYPE_EXPENSE) continue
            if (amount <= 0) continue
            totalExpense += amount
            expenseCount++
            val day = Instant.ofEpochMilli(r.timeMillis).atZone(zone).toLocalDate().dayOfMonth
            expenseDays.add(day)
            expenseCountByDay[day] = (expenseCountByDay[day] ?: 0) + 1

            val cat = catById[r.categoryId]
            val catName = cat?.name?.takeIf { it.isNotBlank() } ?: "未分类"
            val catEm = cat?.emoji?.takeIf { it.isNotBlank() } ?: "📦"
            categoryExpense[catName] = (categoryExpense[catName] ?: 0L) + amount
            categoryEmoji[catName] = catEm

            val merchant = cleanLabel(r.merchant)
            if (merchant.isNotBlank()) {
                merchantExpense[merchant] = (merchantExpense[merchant] ?: 0L) + amount
                merchantCount[merchant] = (merchantCount[merchant] ?: 0) + 1
            }

            if (amount > biggestCents) {
                biggestCents = amount
                biggestMerchant = cleanLabel(r.merchant).ifBlank { cleanLabel(r.note).ifBlank { catName } }.take(28)
                biggestDay = day
            }

            val searchText = (r.merchant + " " + r.note).lowercase()
            val isFood = FOOD_CATEGORY_WORDS.any { catName.contains(it) }
            if (isFood) {
                foodCount++
                foodCents += amount
            }
            if (amount <= 1000L) {
                smallCount++
                smallCents += amount
            }
            val isFun = FUN_CATEGORY_WORDS.any { catName.contains(it) }
            if (isFun) {
                funCount++
                funCents += amount
            }
            val isDrink = catName.contains("饮品") || catName.contains("饮料") || catName.contains("奶茶") || catName.contains("咖啡") ||
                DRINK_WORDS.any { searchText.contains(it.lowercase()) }
            if (isDrink) {
                drinkCount++
                drinkCents += amount
            }
        }

        val activeDays = expenseDays.size
        val noSpendDays = (daysInMonth - activeDays).coerceAtLeast(0)
        val avgDaily = if (daysInMonth > 0) totalExpense / daysInMonth else 0L

        val topCatEntry = categoryExpense.maxByOrNull { it.value }
        val topCategoryName = topCatEntry?.key ?: "暂无支出"
        val topCategoryEmoji = categoryEmoji[topCategoryName] ?: "🫥"
        val topCategoryCents = topCatEntry?.value ?: 0L
        val topCategoryShare = if (totalExpense > 0) ((topCategoryCents * 100.0) / totalExpense).roundToInt().coerceIn(0, 100) else 0

        val topMerchantEntry = merchantExpense.maxByOrNull { it.value }
        val topMerchant = topMerchantEntry?.key ?: ""
        val topMerchantCents = topMerchantEntry?.value ?: 0L
        val topMerchantCount = merchantCount[topMerchant] ?: 0

        val busiestEntry = expenseCountByDay.maxByOrNull { it.value }
        val busiestDay = busiestEntry?.key ?: 0
        val busiestCount = busiestEntry?.value ?: 0

        val delta: Int? = when {
            previousExpenseCents <= 0L -> null
            else -> (((totalExpense - previousExpenseCents).toDouble() / previousExpenseCents.toDouble()) * 100.0).roundToInt()
        }
        val budget = budgets[ymKey] ?: 0L

        val balance = totalIncome - totalExpense
        val grade: String
        val gradeTitle: String
        val verdict: String
        val yuanExpense = centsToYuan(totalExpense)
        when {
            expenseCount == 0 && incomeCount == 0 -> {
                grade = "休学"
                gradeTitle = "奶蛙躺平月"
                verdict = "本月账本空空如也，奶蛙饿得只剩一双眼圈，但依然捧腹大笑。"
            }
            incomeCount > 0 && balance >= (totalIncome * 50 / 100) -> {
                grade = "A+"
                gradeTitle = "招财金蛙"
                verdict = "本月奶蛙笑到打鸣，居然攒下了 ${centsToYuan(balance)}，招财金蛙实锤！"
            }
            incomeCount > 0 && balance >= 0 -> {
                grade = "A"
                gradeTitle = "稳如奶蛙肚"
                verdict = "本月收支稳稳的，奶蛙捧着肚子笑出了声，下月继续吃好喝好身体好。"
            }
            incomeCount > 0 && balance < 0 -> {
                grade = "C"
                gradeTitle = "捧腹苦笑蛙"
                verdict = "本月花超了 ${centsToYuan(abs(balance))}，奶蛙捂着肚子：钱都去哪了？但它还在笑。"
            }
            else -> {
                grade = "D"
                gradeTitle = "纯支出选手"
                verdict = "本月纯支出 $yuanExpense，奶蛙笑得很大声，钱包哭得很小声。"
            }
        }

        return MonthlyReportData(
            yearMonth = ymKey,
            year = ym.year,
            month = ym.monthValue,
            daysInMonth = daysInMonth,
            generatedAt = generatedAt,
            totalExpenseCents = totalExpense,
            totalIncomeCents = totalIncome,
            balanceCents = balance,
            txCount = expenseCount + incomeCount,
            expenseCount = expenseCount,
            incomeCount = incomeCount,
            activeDays = activeDays,
            noSpendDays = noSpendDays,
            avgDailyExpenseCents = avgDaily,
            topCategoryName = topCategoryName.take(16),
            topCategoryEmoji = topCategoryEmoji,
            topCategoryCents = topCategoryCents,
            topCategorySharePercent = topCategoryShare,
            topMerchant = topMerchant.take(24),
            topMerchantCents = topMerchantCents,
            topMerchantCount = topMerchantCount,
            biggestExpenseMerchant = biggestMerchant,
            biggestExpenseCents = biggestCents,
            biggestExpenseDay = biggestDay,
            busiestExpenseDay = busiestDay,
            busiestExpenseCount = busiestCount,
            previousExpenseCents = previousExpenseCents,
            expenseDeltaPercent = delta,
            budgetCents = budget,
            grade = grade,
            gradeTitle = gradeTitle,
            verdict = verdict,
            foodCount = foodCount,
            foodCents = foodCents,
            smallCount = smallCount,
            smallCents = smallCents,
            funCount = funCount,
            funCents = funCents,
            drinkCount = drinkCount,
            drinkCents = drinkCents,
        )
    }

    private fun cleanLabel(raw: String): String =
        raw.replace(Regex("[\\p{Cntrl}\\u200B-\\u200F\\uFEFF]"), " ").replace(Regex("\\s+"), " ").trim()
}
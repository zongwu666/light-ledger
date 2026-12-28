package com.zhaoyao.lightledger.util

import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale

/**
 * v1.43：把一份奶蛙月度总结渲染成完全离线的单文件 HTML（CSS/JS/原版透明图片/原版 GIF/原声全部内联，无外部请求）。
 *
 * 与 v1.42 的区别：
 * - 不再使用任何手绘 SVG 奶蛙 / 奶家人，改用 milkyfrog.com 官网「奶氏家族」的透明底单人原图（内联 base64）。
 * - 点一下主奶蛙：播放 naiwa.meme 的「奶蛙捧腹大笑」透明循环 GIF（每次点击从头播放，约两轮）+
 *   milkyfrog.com 官网交互演示里的 4.3s 狂笑原声。
 * - 连点 5 下保留奶豆彩蛋（奶豆从奶蛙身边飞出来），但不再伪造 CSS 捧腹动画。
 * 所有用户数据（商户 / 分类名等）都做 HTML 转义，防止备注里的尖括号破坏页面。
 */
object MonthlyReportHtml {

    const val VERSION_MARKER = "lightledger-monthly-report:1.43"

    private data class FamCard(
        val id: String,
        val name: String,
        val tag: String,
        val stat: String,
        val line: String,
    )

    private val FAMILY_FILES = mapOf(
        "egg" to "egg.webp",
        "mouse" to "mouse.webp",
        "bean" to "bean.webp",
        "dog" to "dog.webp",
        "fen" to "fen.webp",
        "chicken" to "chicken.webp",
        "dounai" to "dounai.webp",
        "xiaowa" to "xiaowa.webp",
    )

    private fun esc(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;")

    private fun money(cents: Long): String = centsToYuan(cents)

    private fun signedMoney(cents: Long): String =
        if (cents >= 0) "+" + centsToYuan(cents) else centsToYuan(cents)

    private fun deltaText(d: MonthlyReportData): String {
        val delta = d.expenseDeltaPercent
        return when {
            d.previousExpenseCents <= 0L && d.totalExpenseCents <= 0L -> "与上月持平"
            d.previousExpenseCents <= 0L -> "上月无支出可比"
            delta == null -> "与上月持平"
            delta > 0 -> "较上月 +$delta%"
            delta < 0 -> "较上月 $delta%"
            else -> "与上月持平"
        }
    }

    private fun deltaShort(d: MonthlyReportData): String = deltaText(d)

    private fun mimeOf(name: String): String = when {
        name.endsWith(".webp") -> "image/webp"
        name.endsWith(".gif") -> "image/gif"
        name.endsWith(".mp3") -> "audio/mpeg"
        else -> "application/octet-stream"
    }

    private fun dataUri(name: String, assets: Map<String, ByteArray>): String {
        val bytes = assets[name] ?: error("缺少月报原版素材：$name")
        return "data:" + mimeOf(name) + ";base64," + Base64.getEncoder().encodeToString(bytes)
    }

    private fun familyCards(d: MonthlyReportData): List<FamCard> {
        val cards = ArrayList<FamCard>(8)

        // 奶蛋：最重的一颗奶蛋（最大单笔支出）
        if (d.biggestExpenseCents > 0) {
            val dayText = if (d.biggestExpenseDay > 0) "${d.month}月${d.biggestExpenseDay}日" else "本月"
            cards.add(
                FamCard(
                    id = "egg", name = "奶蛋", tag = "最重的一颗奶蛋",
                    stat = "${money(d.biggestExpenseCents)} · ${esc(d.biggestExpenseMerchant)}",
                    line = "$dayText 挨了一记重蛋。安迪！钱包挺住！",
                )
            )
        } else {
            cards.add(
                FamCard(
                    id = "egg", name = "奶蛋", tag = "最重的一颗奶蛋",
                    stat = "本月 0 颗奶蛋",
                    line = "奶蛋滚到墙角：这个月居然没有支出，安迪！",
                )
            )
        }

        // 奶鼠：餐饮干饭
        if (d.foodCount > 0) {
            cards.add(
                FamCard(
                    id = "mouse", name = "奶鼠", tag = "餐饮干饭王",
                    stat = "偷吃 ${d.foodCount} 顿 · ${money(d.foodCents)}",
                    line = "奶鼠奶鼠，原来都是饭钱。",
                )
            )
        } else {
            cards.add(
                FamCard(
                    id = "mouse", name = "奶鼠", tag = "餐饮干饭王",
                    stat = "干了 0 顿 · ¥0.00",
                    line = "奶鼠抱着空碗：这个月居然没干饭？",
                )
            )
        }

        // 奶豆：小额碎钞
        if (d.smallCount > 0) {
            cards.add(
                FamCard(
                    id = "bean", name = "奶豆", tag = "小额碎钞机",
                    stat = "踩了 ${d.smallCount} 脚碎钞 · ${money(d.smallCents)}",
                    line = "别小看小土豆，积少成多也是钱。",
                )
            )
        } else {
            cards.add(
                FamCard(
                    id = "bean", name = "奶豆", tag = "小额碎钞机",
                    stat = "0 脚碎钞",
                    line = "奶豆迈着小短腿：全是整钱，踩不动。",
                )
            )
        }

        // 奶狗：快乐消费
        if (d.funCount > 0) {
            cards.add(
                FamCard(
                    id = "dog", name = "奶狗", tag = "快乐基金",
                    stat = "快乐消费 ${d.funCount} 笔 · ${money(d.funCents)}",
                    line = "转圈圈花钱，开心就值。",
                )
            )
        } else {
            cards.add(
                FamCard(
                    id = "dog", name = "奶狗", tag = "快乐基金",
                    stat = "0 笔 · ¥0.00",
                    line = "奶狗只叼来了奶屎，没叼走一分钱。",
                )
            )
        }

        // 奶粉：预算监督
        if (d.budgetCents > 0) {
            val usedPct = ((d.totalExpenseCents * 100.0) / d.budgetCents).toInt().coerceAtLeast(0)
            if (d.totalExpenseCents > d.budgetCents) {
                val over = d.totalExpenseCents - d.budgetCents
                cards.add(
                    FamCard(
                        id = "fen", name = "奶粉", tag = "预算监督员",
                        stat = "超支 ${money(over)} · 已用 ${usedPct}%",
                        line = "奶粉拎起奶鼠：快把嘴里的放下！",
                    )
                )
            } else {
                val left = d.budgetCents - d.totalExpenseCents
                cards.add(
                    FamCard(
                        id = "fen", name = "奶粉", tag = "预算监督员",
                        stat = "预算还剩 ${money(left)} · 已用 ${usedPct}%",
                        line = "奶粉叉腰：这次先放过奶鼠。",
                    )
                )
            }
        } else {
            cards.add(
                FamCard(
                    id = "fen", name = "奶粉", tag = "预算监督员",
                    stat = "本月没设预算",
                    line = "奶粉叉腰：没预算抓不到把柄，先放过你。",
                )
            )
        }

        // 奶鸡：记账笔数 = 下的奶蛋
        if (d.expenseCount > 0) {
            cards.add(
                FamCard(
                    id = "chicken", name = "奶鸡", tag = "下蛋记账员",
                    stat = "下了 ${d.expenseCount} 颗奶蛋 · 活跃 ${d.activeDays} 天",
                    line = "不停产蛋，也不停记账。",
                )
            )
        } else {
            cards.add(
                FamCard(
                    id = "chicken", name = "奶鸡", tag = "下蛋记账员",
                    stat = "下了 0 颗奶蛋",
                    line = "奶鸡蹲在空窝里：本月一颗蛋都没下。",
                )
            )
        }

        // 豆奶：饮品搭子
        if (d.drinkCount > 0) {
            cards.add(
                FamCard(
                    id = "dounai", name = "豆奶", tag = "饮品搭子",
                    stat = "捧碗喝了 ${d.drinkCount} 杯 · ${money(d.drinkCents)}",
                    line = "豆包混血，奶茶咖啡都归它管。",
                )
            )
        } else {
            cards.add(
                FamCard(
                    id = "dounai", name = "豆奶", tag = "饮品搭子",
                    stat = "干了 0 杯 · ¥0.00",
                    line = "豆奶捧着空碗：省下的都是奶蛙的。",
                )
            )
        }

        // 小奶蛙：0 元生存日
        if (d.noSpendDays > 0) {
            cards.add(
                FamCard(
                    id = "xiaowa", name = "小奶蛙", tag = "躺平省钱王",
                    stat = "0 元生存 ${d.noSpendDays} 天",
                    line = "躺平也是一种省钱，软萌又省心。",
                )
            )
        } else {
            cards.add(
                FamCard(
                    id = "xiaowa", name = "小奶蛙", tag = "躺平省钱王",
                    stat = "0 元生存 0 天",
                    line = "天天都在花钱，小奶蛙没机会躺平。",
                )
            )
        }
        return cards
    }

    /**
     * @param assets 必须包含 [MonthlyReportAssets.REQUIRED] 中全部文件；缺一个都会直接报错，
     *               避免 APK 漏包素材时又悄悄退回手绘占位图。
     */
    fun render(d: MonthlyReportData, assets: Map<String, ByteArray>): String {
        val sb = StringBuilder(32_000)
        val gradeClass = when (d.grade) {
            "A+" -> "ap"
            "A" -> "a"
            "C" -> "c"
            "D" -> "d"
            else -> "x"
        }
        val generatedText = SimpleDateFormat("yyyy年M月d日 HH:mm", Locale.CHINA).format(Date(d.generatedAt))
        val topCatLine = if (d.topCategoryCents > 0) {
            "占本月支出的 ${d.topCategorySharePercent}%"
        } else "本月还没有支出分类"
        val topMerchantTitle = d.topMerchant.ifBlank { "还没抓到常去的商户" }
        val topMerchantSub = if (d.topMerchantCents > 0) {
            "光顾 ${d.topMerchantCount} 次 · 花掉 ${money(d.topMerchantCents)}"
        } else "本月没有带商户名的支出"
        val biggestTitle = d.biggestExpenseMerchant.ifBlank { "本月没有支出" }
        val biggestSub = if (d.biggestExpenseCents > 0) {
            "${d.month}月${d.biggestExpenseDay}日 · 最重的一颗奶蛋"
        } else "奶蛙把肚皮饿扁了"
        val biggestAmount = if (d.biggestExpenseCents > 0) money(d.biggestExpenseCents) else "—"
        val topMerchantAmount = if (d.topMerchantCents > 0) money(d.topMerchantCents) else "—"
        val topCatAmount = if (d.topCategoryCents > 0) money(d.topCategoryCents) else "—"
        val busiestText = if (d.busiestExpenseDay > 0) {
            "${d.month}月${d.busiestExpenseDay}日 · ${d.busiestExpenseCount} 笔"
        } else "暂无"
        val verdictEsc = esc(d.verdict)

        // v1.43：原版透明立绘 / 捧腹大笑 GIF / 狂笑原声一次性转成 data URI 内联，离线可用
        val uris = HashMap<String, String>(16)
        fun uri(name: String): String = uris.getOrPut(name) { dataUri(name, assets) }
        val idleUri = uri("idle.webp")
        val laughGifUri = uri("laugh.gif")
        val audioUri = uri("laugh.mp3")

        val familyHtml = familyCards(d).joinToString("\n") { card ->
            val file = FAMILY_FILES[card.id] ?: error("未知的奶家人：${card.id}")
            val imgSrc = uri(file)
            val tag = esc(card.tag)
            val name = esc(card.name)
            val stat = card.stat // 已对动态字段 esc；符号与数字安全
            val line = card.line // 内部固定文案，动态部分已 esc
            """
            <div class="fam-card">
              <div class="fam-art"><img class="fam-img" src="$imgSrc" alt="$name" draggable="false" loading="eager"></div>
              <div class="fam-tag">$tag</div>
              <div class="fam-name">$name</div>
              <div class="fam-stat">$stat</div>
              <div class="fam-line">$line</div>
            </div>
            """.trimIndent()
        }

        sb.append("<!DOCTYPE html>\n<!-- ").append(VERSION_MARKER).append(" -->\n<html lang=\"zh-CN\">\n<head>\n")
        sb.append("<meta charset=\"utf-8\">\n")
        sb.append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1, maximum-scale=1, user-scalable=no\">\n")
        sb.append("<title>奶蛙月度营业报告 · ${d.year}年${d.month}月</title>\n")
        sb.append("<style>\n").append(CSS).append("\n</style>\n</head>\n<body>\n")
        sb.append("<div class=\"deco d1\">🐸</div><div class=\"deco d2\">🍼</div><div class=\"deco d3\">🥚</div>\n")
        sb.append("<main class=\"page\">\n")

        // 顶部滚动条幅
        sb.append("""
        <div class="ticker"><div class="ticker-track">全网呼叫奶家人 ✦ 一奶同心 ✦ 奶蛙月度营业报告 ✦ 吃好喝好身体好 ✦ 奶蛙抱抱你 ✦ 触之即笑 ✦ 全网呼叫奶家人 ✦ 一奶同心 ✦ 奶蛙月度营业报告 ✦ 吃好喝好身体好 ✦ 奶蛙抱抱你 ✦ 触之即笑 ✦&nbsp;</div></div>
        """.trimIndent()).append('\n')

        // 头图卡片：标题 + 评级贴纸 + 可点击的原版奶蛙（静止立绘 / 捧腹大笑 GIF + 原声）
        sb.append("<header class=\"hero-card\">\n")
        sb.append("  <div class=\"hero-top\">\n")
        sb.append("    <div class=\"hero-title\">\n")
        sb.append("      <div class=\"kicker\">🐸 轻记 · 奶蛙月度营业报告</div>\n")
        sb.append("      <h1>${d.year}年${d.month}月<br><span>奶蛙月度营业报告</span></h1>\n")
        sb.append("      <p class=\"sub\">原版奶蛙 · 触之即笑 · 有声音</p>\n")
        sb.append("    </div>\n")
        sb.append("    <div class=\"grade-stamp gc-$gradeClass\"><span>奶蛙学评级</span><b>${esc(d.grade)}</b><em>${esc(d.gradeTitle)}</em></div>\n")
        sb.append("  </div>\n")
        sb.append("  <div class=\"frog-stage\" id=\"stage\">\n")
        sb.append("    <div class=\"bubble show\" id=\"bubble\">点我！点我！</div>\n")
        sb.append("    <div class=\"beans\" id=\"beans\"></div>\n")
        sb.append("    <button class=\"frog-btn\" id=\"frog\" type=\"button\" aria-label=\"点一下奶蛙，播放原版捧腹大笑和狂笑原声\">\n")
        sb.append("      <img class=\"frog-img frog-idle\" id=\"frogIdle\" src=\"$idleUri\" alt=\"奶蛙\" draggable=\"false\">\n")
        sb.append("      <img class=\"frog-img frog-laugh\" id=\"frogLaugh\" src=\"$laughGifUri\" alt=\"奶蛙捧腹大笑\" draggable=\"false\">\n")
        sb.append("    </button>\n")
        sb.append("    <audio id=\"laughAudio\" preload=\"auto\" src=\"$audioUri\"></audio>\n")
        sb.append("    <div class=\"hint\" id=\"hint\">👆 点一下奶蛙，原版捧腹大笑 + 狂笑原声 <span>· 连点 5 下有惊喜</span></div>\n")
        sb.append("  </div>\n")
        sb.append("  <div class=\"quote\">《山海经·奶蛙志》：其鸣如人捧腹，见则天下大笑。<small>（网友二创 · 虚构演绎）</small></div>\n")
        sb.append("</header>\n")

        // 四格核心数据
        sb.append("<section class=\"stats\">\n")
        sb.append("  <div class=\"stat b1\"><span>本月总支出</span><b>${money(d.totalExpenseCents)}</b><em>${d.expenseCount} 笔支出</em></div>\n")
        sb.append("  <div class=\"stat b2\"><span>本月总收入</span><b>${money(d.totalIncomeCents)}</b><em>${d.incomeCount} 笔收入</em></div>\n")
        sb.append("  <div class=\"stat b3\"><span>本月结余</span><b class=\"${if (d.balanceCents >= 0) "pos" else "neg"}\">${signedMoney(d.balanceCents)}</b><em>${deltaText(d)}</em></div>\n")
        sb.append("  <div class=\"stat b4\"><span>记账天数</span><b>${d.activeDays} 天</b><em>共 ${d.txCount} 笔 · 0元生存 ${d.noSpendDays} 天</em></div>\n")
        sb.append("</section>\n")

        // 本月名场面
        sb.append("<section class=\"card highlights\">\n")
        sb.append("  <div class=\"sec-head\"><h2>本月名场面</h2><span>钱都去哪了？</span></div>\n")
        sb.append("  <div class=\"hl-row\">\n")
        sb.append("    <div class=\"hl-icon\">${esc(d.topCategoryEmoji)}</div>\n")
        sb.append("    <div class=\"hl-body\"><span>最大头分类</span><b>${esc(d.topCategoryName)}</b><small>$topCatLine</small></div>\n")
        sb.append("    <div class=\"hl-amt\">$topCatAmount</div>\n")
        sb.append("  </div>\n")
        sb.append("  <div class=\"hl-row\">\n")
        sb.append("    <div class=\"hl-icon\">🏪</div>\n")
        sb.append("    <div class=\"hl-body\"><span>常去商户</span><b>${esc(topMerchantTitle)}</b><small>${esc(topMerchantSub)}</small></div>\n")
        sb.append("    <div class=\"hl-amt\">$topMerchantAmount</div>\n")
        sb.append("  </div>\n")
        sb.append("  <div class=\"hl-row\">\n")
        sb.append("    <div class=\"hl-icon\">🥚</div>\n")
        sb.append("    <div class=\"hl-body\"><span>最贵一颗奶蛋</span><b>${esc(biggestTitle)}</b><small>${esc(biggestSub)}</small></div>\n")
        sb.append("    <div class=\"hl-amt\">$biggestAmount</div>\n")
        sb.append("  </div>\n")
        sb.append("</section>\n")

        // 奶家人图鉴
        sb.append("<section class=\"card family\">\n")
        sb.append("  <div class=\"sec-head\"><h2>奶家人月度图鉴</h2><span>全网呼叫奶家人</span></div>\n")
        sb.append("  <div class=\"fam-grid\">\n").append(familyHtml).append("\n  </div>\n")
        sb.append("</section>\n")

        // 评级卡
        sb.append("<section class=\"card grade-card gc-$gradeClass\">\n")
        sb.append("  <div class=\"grade-head\"><div class=\"big-grade\">${esc(d.grade)}</div><div><b>${esc(d.gradeTitle)}</b><small>奶蛙鉴定：黄色 ✓ 大肚子 ✓ 本月还笑得出来 ✓</small></div></div>\n")
        sb.append("  <p class=\"verdict\">$verdictEsc</p>\n")
        sb.append("  <div class=\"mini-stats\">\n")
        sb.append("    <div><span>日均支出</span><b>${money(d.avgDailyExpenseCents)}</b></div>\n")
        sb.append("    <div><span>最忙记账日</span><b>$busiestText</b></div>\n")
        sb.append("    <div><span>较上月支出</span><b>${esc(deltaShort(d))}</b></div>\n")
        sb.append("    <div><span>0元生存日</span><b>${d.noSpendDays} 天</b></div>\n")
        sb.append("  </div>\n")
        sb.append("  <div class=\"cuddle\">如果全世界都欺负你，那奶蛙抱抱你。<br>下月继续吃好喝好身体好！</div>\n")
        sb.append("</section>\n")

        sb.append("<footer>奶蛙形象与原声：milkyfrog.com 官网 · 捧腹大笑动图：naiwa.meme<br>轻记 × 奶蛙 · 本地生成 · 不联网不上传<br>生成于 $generatedText · 仅供个人娱乐的粉丝二创，非官方产品</footer>\n")
        sb.append("</main>\n")
        sb.append("<script>\n").append(JS).append("\n</script>\n")
        sb.append("</body>\n</html>\n")
        return sb.toString()
    }

    private val CSS = """
:root{
  --cream:#FFF6DA; --butter:#F8D060; --butter-deep:#F0BC3F; --green:#83CC73;
  --ink:#1E1B12; --olive:#6B6638; --pink:#F4A7B9; --pink-soft:#FFE3EA;
  --red:#E7543D; --white:#FFFDF4; --muted:#6C6148;
}
*{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
html,body{margin:0;padding:0;background:var(--cream);color:var(--ink);font-family:"PingFang SC","Hiragino Sans GB","Microsoft YaHei","Noto Sans CJK SC",system-ui,-apple-system,sans-serif}
body{min-height:100vh;overflow-x:hidden;background-image:radial-gradient(rgba(30,27,18,.055) 1.4px,transparent 1.4px);background-size:18px 18px}
.deco{position:fixed;font-size:54px;opacity:.12;pointer-events:none;z-index:0;filter:grayscale(.1)}
.deco.d1{top:12px;left:8px;transform:rotate(-18deg)} .deco.d2{top:38%;right:6px;transform:rotate(14deg)} .deco.d3{bottom:8%;left:10px;transform:rotate(8deg)}
.page{position:relative;z-index:1;max-width:720px;margin:0 auto;padding:14px 14px 34px}

.ticker{overflow:hidden;background:var(--ink);color:var(--butter);border-radius:999px;padding:7px 0;font-size:12px;font-weight:800;letter-spacing:.06em;white-space:nowrap;margin-bottom:12px}
.ticker-track{display:inline-block;animation:ticker 22s linear infinite}
@keyframes ticker{from{transform:translateX(0)}to{transform:translateX(-50%)}}

.hero-card{position:relative;background:linear-gradient(165deg,#FFFBEA 0%,#FFF1BF 56%,#FFE59B 100%);border:4px solid var(--ink);border-radius:30px;padding:18px 16px 14px;box-shadow:7px 7px 0 var(--ink);overflow:hidden}
.hero-card::before{content:"";position:absolute;right:-28px;top:-28px;width:150px;height:150px;border-radius:50%;background:radial-gradient(circle, var(--butter) 0 38%, transparent 39%);opacity:.55;pointer-events:none}
.hero-top{display:flex;justify-content:space-between;align-items:flex-start;gap:10px;position:relative;z-index:2}
.kicker{font-size:12px;font-weight:800;color:var(--olive);letter-spacing:.05em;margin-bottom:5px}
.hero-title h1{margin:0;font-size:30px;line-height:1.12;font-weight:900;letter-spacing:-.03em}
.hero-title h1 span{display:inline-block;background:var(--ink);color:var(--butter);border-radius:10px;padding:2px 8px 3px;margin-top:3px;transform:rotate(-1.5deg)}
.sub{margin:8px 0 0;font-size:13px;font-weight:800;color:var(--olive)}

.grade-stamp{flex:none;background:var(--ink);color:var(--butter);border-radius:16px;padding:8px 10px 7px;text-align:center;transform:rotate(7deg);box-shadow:3px 3px 0 rgba(30,27,18,.18);min-width:88px}
.grade-stamp span{display:block;font-size:9px;font-weight:800;letter-spacing:.08em;opacity:.85}
.grade-stamp b{display:block;font-size:25px;line-height:1.05;font-weight:900}
.grade-stamp em{display:block;font-size:9px;font-style:normal;font-weight:700;margin-top:2px}
.grade-stamp.gc-ap{background:#E7543D;color:#FFFDF4} .grade-stamp.gc-a{background:#83CC73;color:#1E1B12} .grade-stamp.gc-c{background:#F4A7B9;color:#1E1B12} .grade-stamp.gc-x{background:var(--ink);color:var(--butter)}

.frog-stage{position:relative;padding:36px 0 0;text-align:center;user-select:none;-webkit-user-select:none}
.frog-btn{position:relative;display:inline-block;width:min(64vw,252px);aspect-ratio:1/1;border:0;background:transparent;padding:0;margin:0;cursor:pointer;line-height:0;outline:none}
.frog-btn:focus-visible{outline:3px dashed var(--ink);outline-offset:4px}
.frog-img{position:absolute;inset:0;width:100%;height:100%;object-fit:contain;pointer-events:none;transition:opacity .07s linear;filter:drop-shadow(0 8px 0 rgba(30,27,18,.10))}
.frog-idle{opacity:1;transform-origin:50% 92%;animation:breathe 2.8s ease-in-out infinite}
.frog-laugh{opacity:0;transform:scale(1.24) translateY(-2%)}
.frog-btn.is-laughing .frog-idle{opacity:0;animation:none}
.frog-btn.is-laughing .frog-laugh{opacity:1}
@keyframes breathe{0%,100%{transform:translateY(0) scale(1)}50%{transform:translateY(-4px) scale(1.015)}}

.bubble{position:absolute;left:50%;top:0;transform:translate(-50%,6px) scale(.8);background:var(--white);border:3px solid var(--ink);border-radius:18px;padding:7px 12px;font-size:14px;font-weight:900;box-shadow:3px 3px 0 var(--ink);opacity:0;pointer-events:none;transition:opacity .16s,transform .18s cubic-bezier(.2,1.4,.4,1);z-index:5;white-space:nowrap;max-width:92%}
.bubble::after{content:"";position:absolute;left:50%;bottom:-10px;width:14px;height:14px;background:var(--white);border-right:3px solid var(--ink);border-bottom:3px solid var(--ink);transform:translateX(-50%) rotate(45deg)}
.bubble.show{opacity:1;transform:translate(-50%,0) scale(1)}
.beans{position:absolute;inset:0;pointer-events:none;overflow:visible;z-index:4}
.bean{position:absolute;width:13px;height:17px;border-radius:50% 50% 46% 46%;border:2.5px solid var(--ink);animation:beanFly .9s ease-out forwards}
.bean::before,.bean::after{content:"";position:absolute;top:6px;width:2.5px;height:2.5px;border-radius:50%;background:var(--ink)}
.bean::before{left:2px}.bean::after{right:2px}
@keyframes beanFly{0%{transform:translate(-50%,-50%) scale(.4) rotate(0);opacity:1}70%{opacity:1}100%{transform:translate(calc(-50% + var(--dx)),calc(-50% + var(--dy))) scale(1) rotate(220deg);opacity:0}}
.hint{margin-top:2px;font-size:12px;font-weight:800;color:var(--olive);animation:hintPulse 1.8s ease-in-out infinite}
.hint span{font-weight:600;opacity:.75}
@keyframes hintPulse{0%,100%{opacity:1}50%{opacity:.55}}
.quote{margin-top:10px;border-top:2px dashed rgba(30,27,18,.25);padding-top:9px;text-align:center;font-size:11px;font-weight:700;color:var(--muted)}
.quote small{font-weight:500;opacity:.75}

.stats{display:grid;grid-template-columns:1fr 1fr;gap:10px;margin-top:14px}
.stat{border:3px solid var(--ink);border-radius:20px;padding:11px 12px 10px;box-shadow:4px 4px 0 var(--ink);display:flex;flex-direction:column;gap:2px;min-width:0}
.stat.b1{background:var(--butter)} .stat.b2{background:var(--white)} .stat.b3{background:#DDF2D4} .stat.b4{background:var(--pink-soft)}
.stat span{font-size:11px;font-weight:800;color:var(--muted)}
.stat b{font-size:19px;font-weight:900;letter-spacing:-.03em;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.stat b.pos{color:#2E5B24} .stat b.neg{color:#A12B1B}
.stat em{font-size:10px;font-style:normal;font-weight:600;color:var(--muted)}

.card{background:var(--white);border:3px solid var(--ink);border-radius:24px;padding:15px 14px;margin-top:14px;box-shadow:5px 5px 0 var(--ink)}
.sec-head{display:flex;align-items:baseline;justify-content:space-between;gap:8px;margin-bottom:10px}
.sec-head h2{margin:0;font-size:19px;font-weight:900;letter-spacing:-.02em}
.sec-head span{font-size:10px;font-weight:800;color:var(--olive);background:var(--cream);border:2px solid var(--ink);border-radius:999px;padding:3px 8px;white-space:nowrap}

.hl-row{display:flex;align-items:center;gap:10px;padding:9px 0;border-top:2px dashed rgba(30,27,18,.16)}
.hl-row:first-of-type{border-top:0;padding-top:2px}
.hl-icon{width:42px;height:42px;flex:none;display:flex;align-items:center;justify-content:center;font-size:21px;background:var(--cream);border:2.5px solid var(--ink);border-radius:13px}
.hl-body{flex:1;min-width:0;display:flex;flex-direction:column;gap:1px}
.hl-body span{font-size:10px;font-weight:800;color:var(--muted)}
.hl-body b{font-size:14px;font-weight:900;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.hl-body small{font-size:10px;color:var(--muted);font-weight:600;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.hl-amt{flex:none;font-size:15px;font-weight:900;white-space:nowrap}

.fam-grid{display:grid;grid-template-columns:1fr 1fr;gap:10px}
.fam-card{background:var(--cream);border:2.5px solid var(--ink);border-radius:18px;padding:8px 9px 11px;display:flex;flex-direction:column;align-items:flex-start;min-width:0;position:relative;overflow:hidden}
.fam-card:nth-child(4n+1){background:#FFF2C2} .fam-card:nth-child(4n+2){background:#E8F6E1} .fam-card:nth-child(4n+3){background:#FFE8EE} .fam-card:nth-child(4n){background:#FFFDF4}
.fam-art{width:98px;height:98px;align-self:center;margin:0 0 2px;display:flex;align-items:center;justify-content:center}
.fam-img{width:100%;height:100%;object-fit:contain;display:block;filter:drop-shadow(0 4px 0 rgba(30,27,18,.10))}
.fam-tag{font-size:9px;font-weight:800;color:var(--olive);background:var(--white);border:2px solid var(--ink);border-radius:999px;padding:2px 7px;margin-top:0;position:relative}
.fam-name{font-size:16px;font-weight:900;margin-top:5px}
.fam-stat{font-size:10px;font-weight:800;line-height:1.35;margin-top:2px;word-break:break-all}
.fam-line{font-size:10px;font-weight:600;color:var(--muted);line-height:1.45;margin-top:4px}

.grade-card{background:var(--butter)}
.grade-card.gc-ap{background:linear-gradient(160deg,#FFE8A3,#FFD25A)}
.grade-card.gc-c{background:#FFDDE4} .grade-card.gc-x{background:#EFEAD9}
.grade-head{display:flex;align-items:center;gap:12px}
.big-grade{font-size:42px;font-weight:900;line-height:1;background:var(--ink);color:var(--butter);border-radius:16px;padding:6px 12px 8px;flex:none;transform:rotate(-3deg)}
.grade-head b{display:block;font-size:20px;font-weight:900}
.grade-head small{display:block;font-size:10px;font-weight:700;color:var(--olive);margin-top:3px}
.verdict{margin:11px 0 10px;font-size:14px;font-weight:800;line-height:1.65;background:rgba(255,253,244,.72);border:2.5px dashed var(--ink);border-radius:16px;padding:10px 11px}
.mini-stats{display:grid;grid-template-columns:1fr 1fr;gap:8px}
.mini-stats div{background:rgba(255,253,244,.74);border:2px solid var(--ink);border-radius:13px;padding:7px 9px;display:flex;flex-direction:column;gap:2px;min-width:0}
.mini-stats span{font-size:9px;font-weight:800;color:var(--muted)}
.mini-stats b{font-size:12px;font-weight:900;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.cuddle{margin-top:11px;text-align:center;font-size:12px;font-weight:800;line-height:1.6;color:var(--ink)}
footer{text-align:center;font-size:10px;font-weight:600;color:var(--muted);line-height:1.7;margin-top:16px;padding-bottom:8px}

@media (max-width:360px){
  .hero-title h1{font-size:25px}.grade-stamp{min-width:78px}.stat b{font-size:17px}
  .fam-grid{gap:8px}.fam-card{padding:8px}.fam-name{font-size:15px}.fam-art{width:86px;height:86px}
}
@media (prefers-reduced-motion:reduce){
  .ticker-track,.frog-idle,.hint{animation:none!important}
}
""".trimIndent()

    private val JS = """
(function () {
  var frog = document.getElementById('frog');
  var bubble = document.getElementById('bubble');
  var hint = document.getElementById('hint');
  var beans = document.getElementById('beans');
  var audio = document.getElementById('laughAudio');
  var gif = document.getElementById('frogLaugh');
  var gifSrc = gif ? gif.getAttribute('src') : '';
  var LAUGH_MS = 4400;
  var phrases = ['哈哈哈哈哈！', '安迪！', '哟齁齁齁！', '奶鼠奶鼠！', '卡脚先！', '已老实', '一奶同心！', '吃好喝好身体好', '触之即笑！'];
  var bubbleTimer = null;
  var laughTimer = null;
  var hintTimer = null;
  var clicks = [];
  var defaultHint = '👆 点一下奶蛙，原版捧腹大笑 + 狂笑原声 <span>· 连点 5 下有惊喜</span>';

  function say(text) {
    bubble.textContent = text;
    bubble.classList.add('show');
    if (bubbleTimer) clearTimeout(bubbleTimer);
    bubbleTimer = setTimeout(function () { bubble.classList.remove('show'); }, 2300);
  }

  function burst() {
    if (!beans) return;
    for (var i = 0; i < 18; i++) {
      (function (delay) {
        setTimeout(function () {
          var b = document.createElement('i');
          b.className = 'bean';
          var a = Math.random() * Math.PI * 2;
          var dist = 52 + Math.random() * 130;
          b.style.setProperty('--dx', (Math.cos(a) * dist).toFixed(1) + 'px');
          b.style.setProperty('--dy', (Math.sin(a) * dist - 28).toFixed(1) + 'px');
          b.style.left = '50%';
          b.style.top = '52%';
          b.style.background = (i % 4 === 0) ? '#F4A7B9' : (i % 4 === 1 ? '#83CC73' : '#F8D060');
          beans.appendChild(b);
          setTimeout(function () { if (b.parentNode) b.parentNode.removeChild(b); }, 980);
        }, delay);
      })(i * 18);
    }
  }

  // 原版捧腹大笑 GIF：每次点击都换一个新 img 节点加载同一份内联 GIF，保证从第 0 帧重新播放
  function playOriginalGif() {
    if (!gif || !gifSrc) return;
    var fresh = gif.cloneNode(false);
    fresh.removeAttribute('src');
    fresh.id = 'frogLaugh';
    fresh.className = 'frog-img frog-laugh';
    fresh.alt = '奶蛙捧腹大笑';
    fresh.draggable = false;
    gif.parentNode.replaceChild(fresh, gif);
    gif = fresh;
    gif.src = gifSrc;
    frog.classList.add('is-laughing');
    if (laughTimer) clearTimeout(laughTimer);
    laughTimer = setTimeout(function () { frog.classList.remove('is-laughing'); }, LAUGH_MS);
  }

  // 官网原声：每次点击都从头播放
  function playOriginalSound() {
    if (!audio) return;
    try {
      audio.pause();
      audio.currentTime = 0;
      var p = audio.play();
      if (p && p.catch) p.catch(function () {});
    } catch (e) {}
  }

  function tap() {
    var now = Date.now();
    clicks = clicks.filter(function (t) { return now - t < 4500; });
    clicks.push(now);
    playOriginalGif();
    playOriginalSound();
    if (clicks.length >= 5) {
      clicks = [];
      say('一奶同心！奶家人集合！');
      hint.innerHTML = '🎉 奶豆们都被你笑出来了！';
      burst();
      if (hintTimer) clearTimeout(hintTimer);
      hintTimer = setTimeout(function () { hint.innerHTML = defaultHint; }, 3800);
    } else {
      say(clicks.length >= 2 ? phrases[Math.floor(Math.random() * phrases.length)] : '哈哈哈哈！');
    }
  }

  frog.addEventListener('click', tap);
  frog.addEventListener('keydown', function (e) {
    if (e.key === 'Enter' || e.key === ' ' || e.key === 'Spacebar') {
      e.preventDefault();
      tap();
    }
  });

  // 点完 4.4 秒后由 laughTimer 把 is-laughing 移除，GIF 回到静止的原版立绘
})();
""".trimIndent()
}
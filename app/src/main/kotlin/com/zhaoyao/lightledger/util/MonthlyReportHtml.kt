package com.zhaoyao.lightledger.util

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * v1.42：把一份奶蛙月度总结渲染成完全离线的单文件 HTML（CSS/JS/SVG 全部内联，无外部请求）。
 * 页面里点一下奶蛙会触发「蹲跳 + 捧腹大笑」动画，连点 5 下还有奶豆彩蛋。
 * 所有用户数据（商户 / 分类名等）都做 HTML 转义，防止备注里的尖括号破坏页面。
 */
object MonthlyReportHtml {

    private data class FamCard(
        val id: String,
        val name: String,
        val tag: String,
        val stat: String,
        val line: String,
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

    fun render(d: MonthlyReportData): String {
        val sb = StringBuilder(24_000)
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
        val familyHtml = familyCards(d).joinToString("\n") { card ->
            val svg = familySvg(card.id)
            val tag = esc(card.tag)
            val name = esc(card.name)
            val stat = card.stat // 已对动态字段 esc；符号与数字安全
            val line = card.line // 内部固定文案，动态部分已 esc
            """
            <div class="fam-card">
              <div class="fam-art">$svg</div>
              <div class="fam-tag">$tag</div>
              <div class="fam-name">$name</div>
              <div class="fam-stat">$stat</div>
              <div class="fam-line">$line</div>
            </div>
            """.trimIndent()
        }

        sb.append("<!DOCTYPE html>\n<html lang=\"zh-CN\">\n<head>\n")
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

        // 头图卡片：标题 + 评级贴纸 + 可点击奶蛙
        sb.append("<header class=\"hero-card\">\n")
        sb.append("  <div class=\"hero-top\">\n")
        sb.append("    <div class=\"hero-title\">\n")
        sb.append("      <div class=\"kicker\">🐸 轻记 · 奶蛙月度营业报告</div>\n")
        sb.append("      <h1>${d.year}年${d.month}月<br><span>奶蛙月度营业报告</span></h1>\n")
        sb.append("      <p class=\"sub\">触之即笑 · 忧者触之忧解</p>\n")
        sb.append("    </div>\n")
        sb.append("    <div class=\"grade-stamp gc-$gradeClass\"><span>奶蛙学评级</span><b>${esc(d.grade)}</b><em>${esc(d.gradeTitle)}</em></div>\n")
        sb.append("  </div>\n")
        sb.append("  <div class=\"frog-stage\" id=\"stage\">\n")
        sb.append("    <div class=\"bubble show\" id=\"bubble\">点我！点我！</div>\n")
        sb.append("    <div class=\"beans\" id=\"beans\"></div>\n")
        sb.append("    <button class=\"frog-btn\" id=\"frog\" type=\"button\" aria-label=\"点一下奶蛙，让它笑给你看\">\n")
        sb.append(MAIN_FROG_SVG).append('\n')
        sb.append("    </button>\n")
        sb.append("    <div class=\"hint\" id=\"hint\">👆 点一下奶蛙，让它笑给你看 <span>· 连点 5 下有惊喜</span></div>\n")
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

        sb.append("<footer>轻记 × 奶蛙 · 本地生成 · 不联网不上传<br>生成于 $generatedText · 仅供个人娱乐的粉丝二创，非官方产品</footer>\n")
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

.frog-stage{position:relative;padding:8px 0 0;text-align:center;user-select:none;-webkit-user-select:none}
.frog-btn{display:inline-block;border:0;background:transparent;padding:0;margin:0;cursor:pointer;line-height:0;border-radius:40px;outline:none}
.frog-btn:focus-visible{outline:3px dashed var(--ink);outline-offset:4px}
.frog-svg{width:min(62vw,245px);height:auto;overflow:visible;filter:drop-shadow(0 8px 0 rgba(30,27,18,.10))}
.frog-all{transform-origin:130px 290px;animation:breathe 2.8s ease-in-out infinite}
@keyframes breathe{0%,100%{transform:translateY(0) scaleY(1)}50%{transform:translateY(-4px) scaleY(1.016)}}
.eye .eyeball{transform-origin:center;transform-box:fill-box;animation:blink 4.2s infinite}
@keyframes blink{0%,92%,100%{transform:scaleY(1)}95%{transform:scaleY(.12)}}
.pupil{transition:transform .12s linear}
.mouth-laugh{opacity:0}
.stage-giggle .frog-all{animation:giggle .6s ease both}
.stage-giggle .mouth-laugh{opacity:1}
.stage-giggle .mouth-normal{opacity:0}
.stage-giggle .eye .eyeball{animation:none;transform:scaleY(.72)}
@keyframes giggle{0%{transform:translateY(0) scale(1,1)}28%{transform:translateY(5px) scale(1.06,.93)}60%{transform:translateY(-12px) scale(.97,1.05) rotate(-2deg)}100%{transform:translateY(0) scale(1,1)}}
.stage-laugh .frog-all{animation:bellyLaugh 1.15s cubic-bezier(.3,.7,.3,1) both}
.stage-laugh .mouth-laugh{opacity:1} .stage-laugh .mouth-normal{opacity:0}
.stage-laugh .eye .eyeball{animation:none;transform:scaleY(.26)}
.stage-laugh .frog-arms{transform-origin:130px 190px;animation:armWiggle .28s ease-in-out infinite alternate}
@keyframes armWiggle{from{transform:rotate(-3deg) translateY(0)}to{transform:rotate(3deg) translateY(-5px)}}
@keyframes bellyLaugh{
  0%{transform:translate(0,0) rotate(0) scale(1,1)}
  14%{transform:translate(16px,-16px) rotate(10deg) scale(1.05,.95)}
  30%{transform:translate(0,2px) rotate(-9deg) scale(1.07,.92)}
  46%{transform:translate(0,0) rotate(5deg) scale(.95,1.07)}
  62%{transform:translate(0,2px) rotate(-8deg) scale(1.06,.93)}
  78%{transform:translate(0,0) rotate(4deg) scale(.97,1.04)}
  100%{transform:translate(0,0) rotate(0) scale(1,1)}
}
.stage-mega .frog-all{animation:bellyLaugh .82s cubic-bezier(.3,.7,.3,1) 2 both}
.stage-mega .mouth-laugh{opacity:1} .stage-mega .mouth-normal{opacity:0}
.stage-mega .eye .eyeball{animation:none;transform:scaleY(.2)}
.stage-mega .frog-arms{transform-origin:130px 190px;animation:armWiggle .2s ease-in-out infinite alternate}

.bubble{position:absolute;left:50%;top:2px;transform:translate(-50%,6px) scale(.8);background:var(--white);border:3px solid var(--ink);border-radius:18px;padding:7px 12px;font-size:14px;font-weight:900;box-shadow:3px 3px 0 var(--ink);opacity:0;pointer-events:none;transition:opacity .16s,transform .18s cubic-bezier(.2,1.4,.4,1);z-index:5;white-space:nowrap;max-width:92%}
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
.fam-card{background:var(--cream);border:2.5px solid var(--ink);border-radius:18px;padding:9px 9px 11px;display:flex;flex-direction:column;align-items:flex-start;min-width:0;position:relative;overflow:hidden}
.fam-card:nth-child(4n+1){background:#FFF2C2} .fam-card:nth-child(4n+2){background:#E8F6E1} .fam-card:nth-child(4n+3){background:#FFE8EE} .fam-card:nth-child(4n){background:#FFFDF4}
.fam-art{width:68px;height:68px;align-self:center;margin-top:-2px}
.fam-art svg{width:100%;height:100%;display:block;overflow:visible}
.fam-tag{font-size:9px;font-weight:800;color:var(--olive);background:var(--white);border:2px solid var(--ink);border-radius:999px;padding:2px 7px;margin-top:-2px;position:relative}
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
  .fam-grid{gap:8px}.fam-card{padding:8px}.fam-name{font-size:15px}
}
@media (prefers-reduced-motion:reduce){
  .ticker-track,.frog-all,.hint{animation:none!important}
}
""".trimIndent()

    private val JS = """
(function () {
  var stage = document.getElementById('stage');
  var frog = document.getElementById('frog');
  var bubble = document.getElementById('bubble');
  var hint = document.getElementById('hint');
  var beans = document.getElementById('beans');
  var phrases = ['哈哈哈哈哈！', '安迪！', '哟齁齁齁！', '奶鼠奶鼠！', '卡脚先！', '已老实', '一奶同心！', '吃好喝好身体好', '触之即笑！'];
  var bubbleTimer = null;
  var resetTimer = null;
  var megaTimer = null;
  var clicks = [];
  var defaultHint = '👆 点一下奶蛙，让它笑给你看 <span>· 连点 5 下有惊喜</span>';

  function say(text) {
    bubble.textContent = text;
    bubble.classList.add('show');
    if (bubbleTimer) clearTimeout(bubbleTimer);
    bubbleTimer = setTimeout(function () { bubble.classList.remove('show'); }, 2300);
  }

  function clearStage() {
    frog.classList.remove('stage-giggle', 'stage-laugh', 'stage-mega');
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

  function tap() {
    var now = Date.now();
    clicks = clicks.filter(function (t) { return now - t < 4500; });
    clicks.push(now);
    var combo = clicks.length;
    if (resetTimer) clearTimeout(resetTimer);
    if (megaTimer) clearTimeout(megaTimer);
    clearStage();
    void frog.offsetWidth;
    if (combo >= 5) {
      frog.classList.add('stage-mega');
      say('一奶同心！奶家人集合！');
      hint.textContent = '🎉 奶豆们都被你笑出来了！';
      burst();
      megaTimer = setTimeout(function () {
        clearStage();
        frog.classList.add('stage-laugh');
        resetTimer = setTimeout(function () {
          clearStage();
          hint.innerHTML = defaultHint;
        }, 1200);
      }, 1550);
    } else if (combo >= 2) {
      frog.classList.add('stage-laugh');
      say(phrases[Math.floor(Math.random() * phrases.length)]);
      resetTimer = setTimeout(function () { clearStage(); }, 1250);
    } else {
      frog.classList.add('stage-giggle');
      say('嘿嘿！');
      resetTimer = setTimeout(function () { clearStage(); }, 720);
    }
  }

  frog.addEventListener('click', tap);
  frog.addEventListener('keydown', function (e) {
    if (e.key === 'Enter' || e.key === ' ' || e.key === 'Spacebar') {
      e.preventDefault();
      tap();
    }
  });

  var pupils = document.querySelectorAll('.pupil');
  stage.addEventListener('pointermove', function (e) {
    var r = frog.getBoundingClientRect();
    if (!r.width) return;
    var x = (e.clientX - (r.left + r.width / 2)) / r.width;
    var y = (e.clientY - (r.top + r.height * 0.36)) / r.height;
    x = Math.max(-1, Math.min(1, x));
    y = Math.max(-1, Math.min(1, y));
    for (var i = 0; i < pupils.length; i++) {
      pupils[i].style.transform = 'translate(' + (x * 4).toFixed(1) + 'px,' + (y * 3).toFixed(1) + 'px)';
    }
  });
  stage.addEventListener('pointerleave', function () {
    for (var i = 0; i < pupils.length; i++) pupils[i].style.transform = 'translate(0,0)';
  });
})();
""".trimIndent()

    // 主视觉：奶油黄梨形、无脖子、绿圈黑瞳、深橄榄手脚、浅色肚皮（粉丝向原创 SVG 二创）
    private val MAIN_FROG_SVG = """
<svg class="frog-svg" viewBox="0 0 260 320" xmlns="http://www.w3.org/2000/svg" aria-hidden="true">
  <defs>
    <radialGradient id="butterGrad" cx="38%" cy="28%" r="80%">
      <stop offset="0%" stop-color="#FFE69B"/><stop offset="55%" stop-color="#F8D060"/><stop offset="100%" stop-color="#F0BC3F"/>
    </radialGradient>
  </defs>
  <ellipse cx="130" cy="298" rx="80" ry="12" fill="#1E1B12" opacity="0.16"/>
  <g class="frog-all">
    <!-- 腿与脚 -->
    <path d="M92 248 C88 264 88 278 91 288" stroke="#F8D060" stroke-width="25" stroke-linecap="round" fill="none"/>
    <path d="M168 248 C172 264 172 278 169 288" stroke="#F8D060" stroke-width="25" stroke-linecap="round" fill="none"/>
    <ellipse cx="86" cy="295" rx="27" ry="11" fill="#6B6638" stroke="#1E1B12" stroke-width="3.5"/>
    <ellipse cx="174" cy="295" rx="27" ry="11" fill="#6B6638" stroke="#1E1B12" stroke-width="3.5"/>
    <path d="M68 296 L61 296 M85 300 L85 303 M102 296 L109 296" stroke="#1E1B12" stroke-width="2.5" stroke-linecap="round"/>
    <path d="M158 296 L152 296 M174 300 L174 303 M192 296 L198 296" stroke="#1E1B12" stroke-width="2.5" stroke-linecap="round"/>
    <!-- 身体 -->
    <path d="M130 26 C96 26 78 58 74 98 C70 138 44 168 36 208 C28 250 66 280 130 280 C194 280 232 250 224 208 C216 168 190 138 186 98 C182 58 164 26 130 26 Z" fill="url(#butterGrad)" stroke="#1E1B12" stroke-width="4"/>
    <!-- 肚皮 -->
    <ellipse cx="130" cy="210" rx="65" ry="57" fill="#FFF3C9"/>
    <!-- 手臂（捧腹时抖动） -->
    <g class="frog-arms">
      <path d="M74 154 C57 170 60 194 86 206" stroke="#F8D060" stroke-width="24" stroke-linecap="round" fill="none"/>
      <path d="M186 154 C203 170 200 194 174 206" stroke="#F8D060" stroke-width="24" stroke-linecap="round" fill="none"/>
      <ellipse cx="100" cy="210" rx="19" ry="14" transform="rotate(-16 100 210)" fill="#6B6638" stroke="#1E1B12" stroke-width="3.5"/>
      <ellipse cx="160" cy="210" rx="19" ry="14" transform="rotate(16 160 210)" fill="#6B6638" stroke="#1E1B12" stroke-width="3.5"/>
      <path d="M88 213 L84 219 M96 217 L94 224 M105 217 L106 224" stroke="#1E1B12" stroke-width="2.4" stroke-linecap="round"/>
      <path d="M172 213 L176 219 M164 217 L166 224 M155 217 L154 224" stroke="#1E1B12" stroke-width="2.4" stroke-linecap="round"/>
    </g>
    <!-- 眼睛：绿圈 + 黑瞳，无眼白 -->
    <g class="eye eye-left">
      <circle cx="98" cy="96" r="19" fill="#83CC73" stroke="#1E1B12" stroke-width="3.5"/>
      <g class="eyeball"><g class="pupil"><circle cx="98" cy="96" r="8.6" fill="#000000"/></g></g>
    </g>
    <g class="eye eye-right">
      <circle cx="162" cy="96" r="19" fill="#83CC73" stroke="#1E1B12" stroke-width="3.5"/>
      <g class="eyeball"><g class="pupil"><circle cx="162" cy="96" r="8.6" fill="#000000"/></g></g>
    </g>
    <!-- 嘴：待机小直线 / 大笑张嘴 -->
    <path class="mouth-normal" d="M122 122 L138 122" stroke="#1E1B12" stroke-width="5" stroke-linecap="round"/>
    <g class="mouth-laugh">
      <path d="M99 117 C112 111 148 111 161 117 C160 151 147 173 130 173 C113 173 100 151 99 117 Z" fill="#4B2418" stroke="#1E1B12" stroke-width="4"/>
      <path d="M107 123 C118 119 142 119 153 123 L149 134 C138 130 122 130 111 134 Z" fill="#FFFDF4"/>
      <path d="M118 160 C124 150 136 150 142 160 C136 168 124 168 118 160 Z" fill="#F48A9B"/>
    </g>
  </g>
</svg>
""".trimIndent()

    private fun familySvg(id: String): String = when (id) {
        "egg" -> """
<svg viewBox="0 0 120 120" xmlns="http://www.w3.org/2000/svg" aria-hidden="true">
  <ellipse cx="60" cy="110" rx="24" ry="5" fill="#1E1B12" opacity=".14"/>
  <ellipse cx="60" cy="64" rx="34" ry="43" fill="#F8D060" stroke="#1E1B12" stroke-width="4"/>
  <circle cx="46" cy="59" r="10" fill="#83CC73" stroke="#1E1B12" stroke-width="3"/>
  <circle cx="46" cy="59" r="4.5" fill="#000"/><circle cx="74" cy="59" r="10" fill="#83CC73" stroke="#1E1B12" stroke-width="3"/>
  <circle cx="74" cy="59" r="4.5" fill="#000"/>
  <path d="M53 78 L67 78" stroke="#1E1B12" stroke-width="4" stroke-linecap="round"/>
</svg>
""".trimIndent()
        "mouse" -> """
<svg viewBox="0 0 120 120" xmlns="http://www.w3.org/2000/svg" aria-hidden="true">
  <ellipse cx="60" cy="110" rx="28" ry="5" fill="#1E1B12" opacity=".14"/>
  <path d="M84 86 C104 84 110 98 100 102 C96 103 92 101 91 98" stroke="#F8D060" stroke-width="7" stroke-linecap="round" fill="none"/>
  <circle cx="33" cy="36" r="20" fill="#F8D060" stroke="#1E1B12" stroke-width="4"/>
  <circle cx="33" cy="36" r="11" fill="#F4A780"/>
  <circle cx="87" cy="36" r="20" fill="#F8D060" stroke="#1E1B12" stroke-width="4"/>
  <circle cx="87" cy="36" r="11" fill="#F4A780"/>
  <path d="M60 38 C43 38 34 53 34 70 C34 92 45 103 60 103 C75 103 86 92 86 70 C86 53 77 38 60 38 Z" fill="#F8D060" stroke="#1E1B12" stroke-width="4"/>
  <circle cx="49" cy="66" r="9" fill="#83CC73" stroke="#1E1B12" stroke-width="3"/>
  <circle cx="49" cy="66" r="4" fill="#000"/><circle cx="71" cy="66" r="9" fill="#83CC73" stroke="#1E1B12" stroke-width="3"/>
  <circle cx="71" cy="66" r="4" fill="#000"/>
  <path d="M55 83 L65 83" stroke="#1E1B12" stroke-width="4" stroke-linecap="round"/>
  <ellipse cx="90" cy="90" rx="10" ry="12" fill="#F8D060" stroke="#1E1B12" stroke-width="3.5"/>
</svg>
""".trimIndent()
        "bean" -> """
<svg viewBox="0 0 120 120" xmlns="http://www.w3.org/2000/svg" aria-hidden="true">
  <ellipse cx="60" cy="110" rx="24" ry="5" fill="#1E1B12" opacity=".14"/>
  <path d="M35 76 C28 80 28 87 35 88" stroke="#F8D060" stroke-width="5" stroke-linecap="round" fill="none"/>
  <path d="M85 76 C92 80 92 87 85 88" stroke="#F8D060" stroke-width="5" stroke-linecap="round" fill="none"/>
  <ellipse cx="60" cy="72" rx="28" ry="31" fill="#F8D060" stroke="#1E1B12" stroke-width="4"/>
  <circle cx="49" cy="65" r="8.5" fill="#83CC73" stroke="#1E1B12" stroke-width="3"/>
  <circle cx="49" cy="65" r="3.8" fill="#000"/><circle cx="71" cy="65" r="8.5" fill="#83CC73" stroke="#1E1B12" stroke-width="3"/>
  <circle cx="71" cy="65" r="3.8" fill="#000"/>
  <path d="M55 81 C58 85 62 85 65 81" stroke="#1E1B12" stroke-width="3.5" stroke-linecap="round" fill="none"/>
  <ellipse cx="46" cy="102" rx="10" ry="6" fill="#6B6638" stroke="#1E1B12" stroke-width="3"/>
  <ellipse cx="74" cy="102" rx="10" ry="6" fill="#6B6638" stroke="#1E1B12" stroke-width="3"/>
</svg>
""".trimIndent()
        "dog" -> """
<svg viewBox="0 0 120 120" xmlns="http://www.w3.org/2000/svg" aria-hidden="true">
  <ellipse cx="60" cy="110" rx="34" ry="5" fill="#1E1B12" opacity=".14"/>
  <path d="M27 68 C10 62 12 80 27 85" stroke="#F8D060" stroke-width="9" stroke-linecap="round" fill="none"/>
  <ellipse cx="58" cy="80" rx="36" ry="22" fill="#F8D060" stroke="#1E1B12" stroke-width="4"/>
  <circle cx="76" cy="56" r="25" fill="#F8D060" stroke="#1E1B12" stroke-width="4"/>
  <ellipse cx="58" cy="40" rx="9" ry="19" transform="rotate(-28 58 40)" fill="#8C5A3C" stroke="#1E1B12" stroke-width="3.5"/>
  <ellipse cx="96" cy="42" rx="9" ry="18" transform="rotate(28 96 42)" fill="#8C5A3C" stroke="#1E1B12" stroke-width="3.5"/>
  <path d="M65 50 C68 46 72 46 75 50" stroke="#1E1B12" stroke-width="3.2" stroke-linecap="round" fill="none"/>
  <path d="M83 50 C86 46 90 46 93 50" stroke="#1E1B12" stroke-width="3.2" stroke-linecap="round" fill="none"/>
  <path d="M66 60 C72 56 84 56 90 60 C88 77 80 84 78 84 C76 84 68 77 66 60 Z" fill="#4B2418" stroke="#1E1B12" stroke-width="3.2"/>
  <path d="M73 69 C76 74 80 74 83 69 C79 66 77 66 73 69 Z" fill="#F48A9B"/>
  <ellipse cx="44" cy="102" rx="10" ry="6.5" fill="#6B6638" stroke="#1E1B12" stroke-width="3"/>
  <ellipse cx="78" cy="102" rx="10" ry="6.5" fill="#6B6638" stroke="#1E1B12" stroke-width="3"/>
</svg>
""".trimIndent()
        "fen" -> """
<svg viewBox="0 0 120 120" xmlns="http://www.w3.org/2000/svg" aria-hidden="true">
  <ellipse cx="60" cy="110" rx="28" ry="5" fill="#1E1B12" opacity=".14"/>
  <path d="M42 80 C34 88 38 97 48 98" stroke="#F4A7B9" stroke-width="16" stroke-linecap="round" fill="none"/>
  <path d="M78 80 C86 88 82 97 72 98" stroke="#F4A7B9" stroke-width="16" stroke-linecap="round" fill="none"/>
  <path d="M60 26 C42 26 32 44 30 64 C28 88 40 104 60 104 C80 104 92 88 90 64 C88 44 78 26 60 26 Z" fill="#F4A7B9" stroke="#1E1B12" stroke-width="4"/>
  <ellipse cx="60" cy="77" rx="25" ry="23" fill="#FFF0E0"/>
  <circle cx="48" cy="54" r="9.5" fill="#83CC73" stroke="#1E1B12" stroke-width="3"/>
  <circle cx="48" cy="54" r="4.2" fill="#000"/><circle cx="72" cy="54" r="9.5" fill="#83CC73" stroke="#1E1B12" stroke-width="3"/>
  <circle cx="72" cy="54" r="4.2" fill="#000"/>
  <path d="M55 67 L65 67" stroke="#1E1B12" stroke-width="4" stroke-linecap="round"/>
  <circle cx="38" cy="91" r="8" fill="#6B6638" stroke="#1E1B12" stroke-width="3"/>
  <circle cx="82" cy="91" r="8" fill="#6B6638" stroke="#1E1B12" stroke-width="3"/>
  <ellipse cx="48" cy="106" rx="11" ry="5" fill="#6B6638" stroke="#1E1B12" stroke-width="3"/>
  <ellipse cx="72" cy="106" rx="11" ry="5" fill="#6B6638" stroke="#1E1B12" stroke-width="3"/>
</svg>
""".trimIndent()
        "chicken" -> """
<svg viewBox="0 0 120 120" xmlns="http://www.w3.org/2000/svg" aria-hidden="true">
  <ellipse cx="60" cy="110" rx="28" ry="5" fill="#1E1B12" opacity=".14"/>
  <path d="M88 78 C104 70 108 82 100 88 C110 92 104 102 90 96" fill="#F8D060" stroke="#1E1B12" stroke-width="3.5" stroke-linejoin="round"/>
  <path d="M48 22 C44 12 54 10 55 20 C58 10 68 13 64 24 Z" fill="#E7543D" stroke="#1E1B12" stroke-width="3.5" stroke-linejoin="round"/>
  <path d="M60 26 C42 26 32 46 31 66 C30 88 42 102 60 102 C78 102 90 88 89 66 C88 46 78 26 60 26 Z" fill="#F8D060" stroke="#1E1B12" stroke-width="4"/>
  <ellipse cx="60" cy="78" rx="24" ry="22" fill="#FFF3C9"/>
  <circle cx="48" cy="54" r="9.5" fill="#83CC73" stroke="#1E1B12" stroke-width="3"/>
  <circle cx="48" cy="54" r="4.2" fill="#000"/><circle cx="72" cy="54" r="9.5" fill="#83CC73" stroke="#1E1B12" stroke-width="3"/>
  <circle cx="72" cy="54" r="4.2" fill="#000"/>
  <path d="M54 67 L66 67 L60 75 Z" fill="#F0A23A" stroke="#1E1B12" stroke-width="3" stroke-linejoin="round"/>
  <path d="M78 72 C86 76 86 86 78 90" stroke="#1E1B12" stroke-width="3.5" stroke-linecap="round" fill="none"/>
  <path d="M52 102 L50 110 M52 102 L58 109 M52 102 L46 109" stroke="#F0A23A" stroke-width="4" stroke-linecap="round"/>
  <path d="M68 102 L70 110 M68 102 L62 109 M68 102 L74 109" stroke="#F0A23A" stroke-width="4" stroke-linecap="round"/>
</svg>
""".trimIndent()
        "dounai" -> """
<svg viewBox="0 0 120 120" xmlns="http://www.w3.org/2000/svg" aria-hidden="true">
  <ellipse cx="60" cy="110" rx="28" ry="5" fill="#1E1B12" opacity=".14"/>
  <path d="M34 58 C28 30 44 16 60 16 C76 16 92 30 86 58 L88 74 L32 74 Z" fill="#5C3B2E" stroke="#1E1B12" stroke-width="4"/>
  <circle cx="60" cy="48" r="25" fill="#F8D060" stroke="#1E1B12" stroke-width="4"/>
  <path d="M35 46 C42 24 78 24 85 46 C74 36 46 36 35 46 Z" fill="#5C3B2E" stroke="#1E1B12" stroke-width="3.5"/>
  <circle cx="50" cy="50" r="6.5" fill="#3A2418"/><circle cx="70" cy="50" r="6.5" fill="#3A2418"/>
  <circle cx="52" cy="47" r="2" fill="#FFFDF4"/><circle cx="72" cy="47" r="2" fill="#FFFDF4"/>
  <path d="M54 60 C58 64 62 64 66 60" stroke="#1E1B12" stroke-width="3.2" stroke-linecap="round" fill="none"/>
  <path d="M44 70 C40 82 42 94 48 100 L72 100 C78 94 80 82 76 70 Z" fill="#F8D060" stroke="#1E1B12" stroke-width="4"/>
  <ellipse cx="60" cy="84" rx="19" ry="9" fill="#C9CED4" stroke="#1E1B12" stroke-width="3.5"/>
  <ellipse cx="60" cy="81" rx="15" ry="5.5" fill="#FFFDF4" stroke="#1E1B12" stroke-width="2.5"/>
  <path d="M44 84 C42 92 44 96 48 97" stroke="#F8D060" stroke-width="8" stroke-linecap="round" fill="none"/>
  <path d="M76 84 C78 92 76 96 72 97" stroke="#F8D060" stroke-width="8" stroke-linecap="round" fill="none"/>
  <path d="M50 100 L50 108 M70 100 L70 108" stroke="#F8D060" stroke-width="8" stroke-linecap="round"/>
  <ellipse cx="47" cy="109" rx="8" ry="4" fill="#6B6638" stroke="#1E1B12" stroke-width="2.5"/>
  <ellipse cx="73" cy="109" rx="8" ry="4" fill="#6B6638" stroke="#1E1B12" stroke-width="2.5"/>
</svg>
""".trimIndent()
        "xiaowa" -> """
<svg viewBox="0 0 120 120" xmlns="http://www.w3.org/2000/svg" aria-hidden="true">
  <ellipse cx="60" cy="110" rx="26" ry="5" fill="#1E1B12" opacity=".14"/>
  <path d="M46 88 C40 76 46 62 52 46" stroke="#F8D060" stroke-width="12" stroke-linecap="round" fill="none"/>
  <path d="M74 88 C80 76 74 62 68 46" stroke="#F8D060" stroke-width="12" stroke-linecap="round" fill="none"/>
  <path d="M42 92 C32 100 33 108 46 108" stroke="#F8D060" stroke-width="12" stroke-linecap="round" fill="none"/>
  <path d="M78 92 C88 98 86 106 74 106" stroke="#F8D060" stroke-width="12" stroke-linecap="round" fill="none"/>
  <ellipse cx="60" cy="66" rx="30" ry="33" fill="#F8D060" stroke="#1E1B12" stroke-width="4"/>
  <ellipse cx="60" cy="81" rx="20" ry="17" fill="#FFF3C9"/>
  <circle cx="48" cy="58" r="10" fill="#83CC73" stroke="#1E1B12" stroke-width="3"/>
  <circle cx="48" cy="58" r="4.5" fill="#000"/><circle cx="72" cy="58" r="10" fill="#83CC73" stroke="#1E1B12" stroke-width="3"/>
  <circle cx="72" cy="58" r="4.5" fill="#000"/>
  <path d="M52 74 C56 84 64 84 68 74 Z" fill="#4B2418" stroke="#1E1B12" stroke-width="3" stroke-linejoin="round"/>
  <ellipse cx="45" cy="106" rx="10" ry="5" fill="#6B6638" stroke="#1E1B12" stroke-width="3"/>
  <ellipse cx="75" cy="106" rx="10" ry="5" fill="#6B6638" stroke="#1E1B12" stroke-width="3"/>
</svg>
""".trimIndent()
        else -> ""
    }
}
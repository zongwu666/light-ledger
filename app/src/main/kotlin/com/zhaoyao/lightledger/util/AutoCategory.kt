package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.TYPE_INCOME

/** 根据商户/备注文本猜分类 */
object AutoCategory {

    private val expenseRules: List<Pair<List<String>, String>> = listOf(
        listOf("美团", "饿了么", "肯德基", "麦当劳", "瑞幸", "星巴克", "蜜雪", "奶茶", "咖啡", "食堂", "餐厅", "饭店", "面馆", "烧烤", "火锅", "早餐", "午餐", "晚餐", "外卖", "零食", "水果", "生鲜", "菜市场", "美食", "小吃", "饮品") to "餐饮",
        listOf("滴滴", "高德打车", "出租车", "地铁", "公交", "乘车", "哈啰", "青桔", "单车", "12306", "铁路", "加油", "停车", "高速", "ETC", "出行", "航空", "机票", "火车", "车费") to "交通",
        listOf("淘宝", "天猫", "京东", "拼多多", "唯品会", "盒马", "沃尔玛", "超市", "便利店", "优衣库", "小米", "苹果", "服饰", "日用品", "百货", "商场", "得物", "闲鱼", "1688", "山姆", "抖音商城", "抖音电商", "转转", "数码", "家电") to "购物",
        listOf("电影", "影院", "腾讯视频", "爱奇艺", "优酷", "哔哩哔哩", "哔哩", "Steam", "游戏", "KTV", "演出", "门票", "会员", "健身", "娱乐") to "娱乐",
        listOf("房租", "租金", "物业", "水费", "电费", "燃气", "暖气", "宽带", "租房", "房贷", "生活缴费") to "居住",
        listOf("医院", "药店", "药房", "体检", "挂号", "药品", "诊所", "医保") to "医疗",
        listOf("书店", "图书", "当当", "课程", "学费", "文具", "考试", "培训", "网课", "教育") to "学习",
        listOf("话费", "中国移动", "中国联通", "中国电信", "流量", "通信") to "通讯",
        listOf("红包", "转账", "礼金", "份子", "礼物", "拜年") to "人情",
    )

    private val incomeRules: List<Pair<List<String>, String>> = listOf(
        listOf("工资", "薪资", "薪", "代发") to "工资",
        listOf("奖金", "绩效", "年终") to "奖金",
        listOf("利息", "理财", "收益", "分红", "基金", "余额宝") to "理财",
        listOf("兼职", "外快", "稿费", "佣金") to "兼职",
    )

    fun categoryNameFor(text: String, type: Int): String {
        val rules = if (type == TYPE_INCOME) incomeRules else expenseRules
        for ((keywords, name) in rules) {
            if (keywords.any { text.contains(it, ignoreCase = true) }) return name
        }
        return "其他"
    }
}
package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.TYPE_INCOME

/**
 * 根据商户 / 店名 / 商品说明猜分类（v1.18 增强版）。
 *
 * 规则优先级：先看商户 / 店名（例如「学校」一律算吃饭，不管买的是什么），
 * 再看商品说明；同一段文字按规则表从上到下命中第一条。
 * 关键词覆盖常见连锁店与店名里的品类词，而不是只看支付平台名称。
 */
object AutoCategory {

    /** 包含「学校」的消费统一算吃饭（食堂、校园超市、学校缴费等按用户约定都归餐饮） */
    private val mealStores = listOf(
        "学校", "校园", "大学", "学院", "食堂", "饭堂", "教工餐厅", "学生餐厅",
    )

    private val diningKeywords = listOf(
        "餐饮", "餐厅", "饭店", "餐馆", "菜馆", "酒家", "食府", "美食", "小吃", "快餐", "简餐",
        "面馆", "拉面", "刀削面", "拌面", "米粉", "米线", "螺蛳粉", "酸辣粉", "粉面", "馄饨", "云吞", "饺子", "包子", "粥",
        "麻辣烫", "冒菜", "串串", "火锅", "烧烤", "烤肉", "烤鱼", "炸鸡", "汉堡", "披萨", "寿司", "日料", "韩餐",
        "黄焖鸡", "煲仔饭", "盖浇饭", "沙县", "兰州", "老乡鸡", "乡村基", "真功夫", "吉野家", "萨莉亚", "必胜客",
        "肯德基", "KFC", "麦当劳", "汉堡王", "德克士", "华莱士", "塔斯汀", "达美乐",
        "美团", "饿了么", "外卖", "早餐", "午餐", "晚餐", "夜宵", "早茶", "下午茶",
        "奶茶", "茶百道", "蜜雪冰城", "蜜雪", "喜茶", "奈雪", "古茗", "沪上阿姨", "一点点", "茶颜悦色", "霸王茶姬",
        "瑞幸", "星巴克", "库迪", "咖啡", "烘焙", "面包", "蛋糕", "甜品", "冰淇淋", "饮品", "果汁", "果茶",
        "零食", "良品铺子", "三只松鼠", "来伊份", "赵一鸣", "零食很忙", "水果", "百果园", "鲜丰水果", "生鲜", "菜市场", "菜店",
        "卤味", "绝味", "周黑鸭", "紫燕百味鸡", "熟食", "烤鸭", "炸串", "煎饼", "肠粉", "凉皮", "肉夹馍",
    )

    private val transportKeywords = listOf(
        "滴滴", "花小猪", "T3出行", "曹操出行", "高德打车", "打车", "出租", "网约车", "顺风车", "快车", "专车", "拼车", "骑行",
        "地铁", "公交", "轨道交通", "乘车码", "通卡", "交通卡", "公交卡", "地铁卡", "交通联合", "交通一卡通",
        "长安通", "羊城通", "深圳通", "天府通", "上海交通卡", "市政一卡通",
        "哈啰", "青桔", "美团单车", "共享单车", "单车", "12306", "铁路", "火车", "高铁", "动车",
        "航空", "机票", "机场", "船票", "加油", "中国石化", "中石化", "中国石油", "中石油", "壳牌", "道达尔",
        "停车", "停车费", "高速", "ETC", "充电桩", "车费", "代驾", "洗车",
    )

    private val medicalKeywords = listOf(
        "医院", "卫生院", "诊所", "门诊", "急诊", "药房", "药店", "大药房", "益丰", "老百姓大药房", "一心堂", "海王星辰", "国大药房",
        "体检", "挂号", "医保", "口腔", "牙科", "眼科", "药品", "医药", "康复", "理疗", "疫苗",
    )

    private val studyKeywords = listOf(
        "书店", "图书", "书城", "当当", "新华书店", "文具", "晨光", "得力", "课程", "学费", "培训", "网课", "考试", "报名费",
        "教育", "驾校", "学车", "资料", "打印", "复印", "自习室",
    )

    private val telecomKeywords = listOf(
        "话费", "流量", "通信", "中国移动", "中国联通", "中国电信", "移动营业厅", "联通营业厅", "电信营业厅", "宽带", "手机充值", "充话费",
    )

    private val homeKeywords = listOf(
        "房租", "租金", "物业", "水费", "电费", "燃气", "燃气费", "暖气", "取暖费", "租房", "房贷", "生活缴费",
        "国家电网", "自来水", "水务", "燃气公司", "公寓", "民宿", "酒店", "宾馆", "旅馆",
    )

    private val funKeywords = listOf(
        "电影", "影城", "影院", "猫眼", "淘票票", "腾讯视频", "爱奇艺", "优酷", "芒果TV", "哔哩哔哩", "哔哩", "网易云音乐", "QQ音乐", "酷狗",
        "Steam", "游戏", "KTV", "K歌", "演出", "门票", "景区", "旅游", "会员", "健身", "健身房", "游泳", "台球", "网吧", "剧本杀", "密室", "游乐",
    )

    private val shoppingKeywords = listOf(
        "淘宝", "天猫", "京东", "拼多多", "唯品会", "得物", "闲鱼", "1688", "抖音商城", "抖音电商", "转转", "小红书",
        "山姆", "盒马", "沃尔玛", "永辉", "大润发", "华润万家", "物美", "家乐福", "麦德龙", "开市客", "Costco",
        "7-11", "7-Eleven", "全家", "罗森", "便利蜂", "美宜佳", "便利店", "超市", "百货", "商场", "购物中心", "商业广场",
        "优衣库", "服饰", "服装", "鞋", "运动鞋", "安踏", "李宁", "耐克", "阿迪", "斯凯奇", "内衣", "箱包",
        "小米", "华为", "苹果", "Apple", "OPPO", "vivo", "荣耀", "数码", "家电", "苏宁", "国美", "手机店",
        "日用品", "洗护", "屈臣氏", "名创优品", "无印良品", "MUJI", "宜家", "家具", "家居", "五金",
        "鲜花", "花店", "花艺", "宠物", "理发", "美发", "美容", "美甲", "洗衣", "干洗",
        "顺丰", "菜鸟", "驿站", "快递", "邮费", "运费", "寄件",
    )

    private val giftKeywords = listOf(
        "红包", "转账", "礼金", "份子", "礼物", "礼品", "拜年", "随礼", "捐赠", "公益",
    )

    private val expenseRules: List<Pair<List<String>, String>> = listOf(
        mealStores + diningKeywords to "餐饮",
        transportKeywords to "交通",
        medicalKeywords to "医疗",
        studyKeywords to "学习",
        telecomKeywords to "通讯",
        homeKeywords to "居住",
        funKeywords to "娱乐",
        shoppingKeywords to "购物",
        giftKeywords to "人情",
    )

    private val incomeRules: List<Pair<List<String>, String>> = listOf(
        listOf("工资", "薪资", "薪", "代发", "劳务") to "工资",
        listOf("奖金", "绩效", "年终", "补贴", "津贴") to "奖金",
        listOf("利息", "理财", "收益", "分红", "基金", "余额宝", "投资") to "理财",
        listOf("兼职", "外快", "稿费", "佣金", "私活", "报销") to "兼职",
    )

    fun categoryNameFor(text: String, type: Int): String {
        val t = text.trim()
        if (t.isEmpty()) return "其他"
        if (type != TYPE_INCOME) {
            if (mealStores.any { t.contains(it, ignoreCase = true) }) return "餐饮"
            val dHit = diningKeywords.any { t.contains(it, ignoreCase = true) }
            val tHit = transportKeywords.any { t.contains(it, ignoreCase = true) }
            // v1.31：像「美团打车」「美团单车」这种同时带餐饮平台名和交通词的，按交通算
            if (dHit && tHit) return "交通"
        }
        val rules = if (type == TYPE_INCOME) incomeRules else expenseRules
        for ((keywords, name) in rules) {
            if (keywords.any { t.contains(it, ignoreCase = true) }) return name
        }
        return "其他"
    }

    /**
     * 店名优先：先单独用 merchant 匹配（含「学校」等强规则），没命中才看商品说明 / 备注。
     * 避免备注里出现「学校」以外的词把店名识别结果抢走。
     */
    fun categoryNameForMerchant(merchant: String, detail: String, type: Int): String {
        if (type != TYPE_INCOME) {
            if (mealStores.any { merchant.contains(it, ignoreCase = true) }) return "餐饮"
            // 店名同时命中餐饮与交通词（如「美团单车」「美团打车」）时按交通算，避免「美团」把单车/打车吃掉
            val dHit = diningKeywords.any { merchant.contains(it, ignoreCase = true) }
            val tHit = transportKeywords.any { merchant.contains(it, ignoreCase = true) }
            if (dHit && tHit) return "交通"
            val byMerchant = categoryNameFor(merchant, type)
            if (byMerchant != "其他") {
                // v1.31：「美团」「美团外卖」「饿了么」既是餐饮平台也可能是打车/单车平台；
                // 当商户名只有平台泛称时，以商品说明（打车 / 快车 / 单车…）为准，避免把打车记成吃饭
                if (byMerchant == "餐饮" && isAmbiguousFoodPlatform(merchant) && detail.isNotBlank()) {
                    val byDetail = categoryNameFor(detail, type)
                    if (byDetail != "其他" && byDetail != "餐饮") return byDetail
                }
                return byMerchant
            }
        }
        val byDetail = categoryNameFor(detail, type)
        if (byDetail != "其他") return byDetail
        return categoryNameFor("$merchant $detail", type)
    }

    /** v1.32：把「美团 / 美团外卖 / 饿了么」这类既做外卖又做出行的平台泛称开放给仓库层判断 */
    fun isAmbiguousPlatform(merchant: String): Boolean {
        var rest = merchant.trim()
        for (w in listOf("美团", "饿了么", "外卖")) rest = rest.replace(w, "")
        return rest.none { it.isLetterOrDigit() }
    }

    private fun isAmbiguousFoodPlatform(merchant: String): Boolean = isAmbiguousPlatform(merchant)

    /** v1.39：是否含「学校 / 校园 / 大学 / 学院 / 食堂」等强规则词（用户约定：含学校一律算餐饮） */
    fun hasSchoolKeyword(text: String): Boolean =
        text.isNotBlank() && mealStores.any { text.contains(it, ignoreCase = true) }

    /**
     * v1.39：把支付宝「交易分类」/ 微信「交易类型」等平台自带分类映射成本地分类名。
     * 只在本地规则猜不出（其他）或商户是美团这类泛称时作为兜底，不覆盖明确的店名关键词。
     */
    fun categoryFromPlatform(raw: String, merchant: String = "", detail: String = "", type: Int = 0): String? {
        if (type == TYPE_INCOME) return null
        val s = raw.trim()
        if (s.isEmpty()) return null
        val combo = "$merchant $detail"
        return when {
            s.contains("餐饮") || s.contains("美食") || s.contains("食品") || s.contains("生鲜") ||
                s.contains("茶饮") || s.contains("咖啡") || s.contains("外卖") -> "餐饮"
            s.contains("交通") || s.contains("出行") || s.contains("爱车") || s.contains("养车") ||
                s.contains("汽车") || s.contains("加油") || s.contains("停车") || s.contains("打车") -> "交通"
            s.contains("医疗") || s.contains("医药") || s.contains("健康") || s.contains("药店") -> "医疗"
            s.contains("教育") || s.contains("培训") || s.contains("学习") || s.contains("图书") || s.contains("文教") -> "学习"
            s.contains("充值缴费") || s.contains("生活缴费") || s.contains("通讯") || s.contains("通信") -> {
                val phone = combo.contains("话费") || combo.contains("流量") || combo.contains("宽带") ||
                    combo.contains("移动") || combo.contains("联通") || combo.contains("电信") || combo.contains("手机")
                if (phone) "通讯" else "居住"
            }
            s.contains("住房") || s.contains("物业") || s.contains("房租") || s.contains("居住") ||
                s.contains("水电") || s.contains("燃气") -> "居住"
            s.contains("文化") || s.contains("休闲") || s.contains("娱乐") || s.contains("旅游") ||
                s.contains("酒店") || s.contains("演出") || s.contains("运动") || s.contains("户外") ||
                s.contains("影") || s.contains("游戏") -> "娱乐"
            s.contains("服饰") || s.contains("装扮") || s.contains("日用") || s.contains("百货") ||
                s.contains("数码") || s.contains("电器") || s.contains("美妆") || s.contains("护肤") ||
                s.contains("家居") || s.contains("家装") || s.contains("母婴") || s.contains("亲子") ||
                s.contains("宠物") || s.contains("珠宝") || s.contains("购物") -> "购物"
            s.contains("转账") || s.contains("红包") || s.contains("人情") || s.contains("礼金") ||
                s.contains("公益") || s.contains("捐赠") -> "人情"
            else -> null
        }
    }
}
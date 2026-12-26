package com.zhaoyao.lightledger.util

import com.zhaoyao.lightledger.data.TYPE_EXPENSE
import com.zhaoyao.lightledger.data.TYPE_INCOME
import org.junit.Assert.assertEquals
import org.junit.Test

/** v1.31：平台泛称 + 商品说明联合判断分类；学校/食堂规则仍优先 */
class AutoCategoryV131Test {

    @Test
    fun meituanRideUsesDetailInsteadOfFoodPlatform() {
        assertEquals("交通", AutoCategory.categoryNameForMerchant("美团", "打车", TYPE_EXPENSE))
        assertEquals("交通", AutoCategory.categoryNameForMerchant("美团外卖", "快车", TYPE_EXPENSE))
        assertEquals("交通", AutoCategory.categoryNameFor("美团打车", TYPE_EXPENSE))
        assertEquals("交通", AutoCategory.categoryNameForMerchant("美团", "美团单车月卡", TYPE_EXPENSE))
        assertEquals("交通", AutoCategory.categoryNameForMerchant("饿了么", "打车", TYPE_EXPENSE))
    }

    @Test
    fun meituanFoodStillDining() {
        assertEquals("餐饮", AutoCategory.categoryNameForMerchant("美团", "黄焖鸡米饭", TYPE_EXPENSE))
        assertEquals("餐饮", AutoCategory.categoryNameForMerchant("美团", "", TYPE_EXPENSE))
        assertEquals("餐饮", AutoCategory.categoryNameForMerchant("美团外卖", "", TYPE_EXPENSE))
        assertEquals("餐饮", AutoCategory.categoryNameForMerchant("美团外卖黄焖鸡", "", TYPE_EXPENSE))
    }

    @Test
    fun schoolRuleTakesPriorityEvenWithTransportKeyword() {
        assertEquals("餐饮", AutoCategory.categoryNameForMerchant("陕西科技大学", "一卡通", TYPE_EXPENSE))
        assertEquals("餐饮", AutoCategory.categoryNameForMerchant("", "学校食堂一卡通", TYPE_EXPENSE))
        assertEquals("餐饮", AutoCategory.categoryNameFor("学校食堂一卡通", TYPE_EXPENSE))
        assertEquals("餐饮", AutoCategory.categoryNameFor("陕西科技大学", TYPE_EXPENSE))
    }

    @Test
    fun incomeRulesStillWork() {
        assertEquals("工资", AutoCategory.categoryNameForMerchant("公司", "12月工资", TYPE_INCOME))
        assertEquals("其他", AutoCategory.categoryNameForMerchant("张三", "转账", TYPE_INCOME))
    }
}
package com.tiegongji88.data.model

/** 分类：预置一批常用的，用户可自己加。图标用 Material 图标名，避免塞图片资源。 */
data class Category(
    val id: Long,
    val name: String,
    val kind: TxnKind,
    val iconName: String,
    val sortOrder: Int,
    val builtIn: Boolean,
)

/** 开箱可用的分类。顺序即显示顺序。 */
object DefaultCategories {

    val expense: List<Pair<String, String>> = listOf(
        "餐饮" to "restaurant",
        "交通" to "directions_bus",
        "购物" to "shopping_bag",
        "日用" to "cleaning_services",
        "住房" to "home",
        "通讯" to "smartphone",
        "娱乐" to "sports_esports",
        "医疗" to "local_hospital",
        "学习" to "school",
        "人情" to "card_giftcard",
        "宠物" to "pets",
        "其他" to "more_horiz",
        // 无障碍自动记账的场景默认分类：发红包算支出、转账算支出
        "转账" to "payments",
        "红包" to "redeem",
    )

    val income: List<Pair<String, String>> = listOf(
        "工资" to "payments",
        "奖金" to "emoji_events",
        "红包" to "redeem",
        "退款" to "undo",
        "理财" to "trending_up",
        "其他" to "more_horiz",
        // 无障碍自动记账：收款场景默认进「收款」
        "收款" to "payments",
    )
}
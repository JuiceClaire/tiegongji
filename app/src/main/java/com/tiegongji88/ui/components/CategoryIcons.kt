package com.tiegongji88.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LocalHospital
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Pets
import androidx.compose.material.icons.filled.Redeem
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.ui.graphics.vector.ImageVector

/** 分类名 → 图标。存名字而不是图片，省体积也省资源维护。 */
fun categoryIcon(name: String): ImageVector = when (name) {
    "restaurant" -> Icons.Filled.Restaurant
    "directions_bus" -> Icons.Filled.DirectionsBus
    "shopping_bag" -> Icons.Filled.ShoppingBag
    "cleaning_services" -> Icons.Filled.CleaningServices
    "home" -> Icons.Filled.Home
    "smartphone" -> Icons.Filled.Smartphone
    "sports_esports" -> Icons.Filled.SportsEsports
    "local_hospital" -> Icons.Filled.LocalHospital
    "school" -> Icons.Filled.School
    "card_giftcard" -> Icons.Filled.CardGiftcard
    "pets" -> Icons.Filled.Pets
    "payments" -> Icons.Filled.Payments
    "emoji_events" -> Icons.Filled.EmojiEvents
    "redeem" -> Icons.Filled.Redeem
    "undo" -> Icons.AutoMirrored.Filled.Undo
    "trending_up" -> Icons.AutoMirrored.Filled.TrendingUp
    "more_horiz" -> Icons.Filled.MoreHoriz
    "category" -> Icons.Filled.Category
    else -> Icons.AutoMirrored.Filled.Label
}
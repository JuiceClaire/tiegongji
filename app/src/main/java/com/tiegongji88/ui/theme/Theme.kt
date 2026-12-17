package com.tiegongji88.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// 铁公鸡配色：墨绿打底、金黄点缀。支出用砖红，收入用青绿。
val InkGreen = Color(0xFF14342B)
val InkGreenLight = Color(0xFF1F4A3D)
val RoosterGold = Color(0xFFF2B233)
val RoosterGoldDeep = Color(0xFFD9971B)
val CombRed = Color(0xFFE2543F)
val PaperWhite = Color(0xFFFAF8F3)
val PaperCard = Color(0xFFFFFFFF)
val TextInk = Color(0xFF1B2420)
val TextMuted = Color(0xFF6B7A73)
val ExpenseRed = Color(0xFFC4452F)
val IncomeGreen = Color(0xFF2E7D5B)

private val LightColors = lightColorScheme(
    primary = InkGreen,
    onPrimary = Color.White,
    primaryContainer = RoosterGold,
    onPrimaryContainer = InkGreen,
    secondary = RoosterGoldDeep,
    onSecondary = InkGreen,
    tertiary = CombRed,
    background = PaperWhite,
    onBackground = TextInk,
    surface = PaperCard,
    onSurface = TextInk,
    surfaceVariant = Color(0xFFEFEDE5),
    onSurfaceVariant = TextMuted,
    outline = Color(0xFFD6D2C6),
    error = ExpenseRed,
)

private val DarkColors = darkColorScheme(
    primary = RoosterGold,
    onPrimary = InkGreen,
    primaryContainer = InkGreenLight,
    onPrimaryContainer = RoosterGold,
    secondary = RoosterGold,
    onSecondary = InkGreen,
    tertiary = CombRed,
    background = Color(0xFF101A16),
    onBackground = Color(0xFFE8E6DF),
    surface = Color(0xFF18251F),
    onSurface = Color(0xFFE8E6DF),
    surfaceVariant = Color(0xFF22302A),
    onSurfaceVariant = Color(0xFFA8B4AE),
    outline = Color(0xFF3A4A43),
    error = CombRed,
)

@Composable
fun TiegongjiTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content,
    )
}
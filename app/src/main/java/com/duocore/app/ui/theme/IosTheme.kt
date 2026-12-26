package com.duocore.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * iOS 视觉语言：systemGroupedBackground、inset grouped list、
 * systemBlue / systemGreen、发丝分隔线、大标题。
 * 字体用系统默认（Android 上是 Roboto，字重与字号按 SF 的节奏排）。
 */
data class IosColors(
    val groupedBackground: Color,
    val card: Color,
    val cardSecondary: Color,
    val label: Color,
    val secondaryLabel: Color,
    val tertiaryLabel: Color,
    val separator: Color,
    val blue: Color,
    val green: Color,
    val red: Color,
    val orange: Color,
    val purple: Color,
    val segmentedTrack: Color,
    val segmentedSelected: Color,
    val tabBar: Color,
)

private val LightIos = IosColors(
    groupedBackground = Color(0xFFF2F2F7),
    card = Color(0xFFFFFFFF),
    cardSecondary = Color(0xFFF2F2F7),
    label = Color(0xFF000000),
    secondaryLabel = Color(0xFF3C3C43).copy(alpha = 0.6f),
    tertiaryLabel = Color(0xFF3C3C43).copy(alpha = 0.3f),
    separator = Color(0xFF3C3C43).copy(alpha = 0.12f),
    blue = Color(0xFF007AFF),
    green = Color(0xFF34C759),
    red = Color(0xFFFF3B30),
    orange = Color(0xFFFF9500),
    purple = Color(0xFFAF52DE),
    segmentedTrack = Color(0xFF767680).copy(alpha = 0.12f),
    segmentedSelected = Color(0xFFFFFFFF),
    tabBar = Color(0xFFF9F9F9).copy(alpha = 0.92f),
)

private val DarkIos = IosColors(
    groupedBackground = Color(0xFF000000),
    card = Color(0xFF1C1C1E),
    cardSecondary = Color(0xFF2C2C2E),
    label = Color(0xFFFFFFFF),
    secondaryLabel = Color(0xFFEBEBF5).copy(alpha = 0.6f),
    tertiaryLabel = Color(0xFFEBEBF5).copy(alpha = 0.3f),
    separator = Color(0xFF545458).copy(alpha = 0.35f),
    blue = Color(0xFF0A84FF),
    green = Color(0xFF30D158),
    red = Color(0xFFFF453A),
    orange = Color(0xFFFF9F0A),
    purple = Color(0xFFBF5AF2),
    segmentedTrack = Color(0xFF767680).copy(alpha = 0.24f),
    segmentedSelected = Color(0xFF636366),
    tabBar = Color(0xFF1C1C1E).copy(alpha = 0.92f),
)

val LocalIosColors = staticCompositionLocalOf { LightIos }

val ios: IosColors
    @Composable get() = LocalIosColors.current

private val IosTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = FontFamily.Default, fontWeight = FontWeight.Bold,
        fontSize = 34.sp, lineHeight = 41.sp, letterSpacing = 0.37.sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.Default, fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp, lineHeight = 25.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.Default, fontWeight = FontWeight.SemiBold,
        fontSize = 17.sp, lineHeight = 22.sp, letterSpacing = (-0.41).sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.Default, fontWeight = FontWeight.Normal,
        fontSize = 17.sp, lineHeight = 22.sp, letterSpacing = (-0.41).sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.Default, fontWeight = FontWeight.Normal,
        fontSize = 15.sp, lineHeight = 20.sp, letterSpacing = (-0.24).sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.Default, fontWeight = FontWeight.Normal,
        fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = (-0.08).sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Default, fontWeight = FontWeight.Normal,
        fontSize = 12.sp, lineHeight = 16.sp,
    ),
)

@Composable
fun DuoCoreTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val colors = if (dark) DarkIos else LightIos
    val scheme = if (dark) {
        darkColorScheme(
            primary = colors.blue, background = colors.groupedBackground,
            surface = colors.card, onSurface = colors.label,
        )
    } else {
        lightColorScheme(
            primary = colors.blue, background = colors.groupedBackground,
            surface = colors.card, onSurface = colors.label,
        )
    }
    CompositionLocalProvider(LocalIosColors provides colors) {
        MaterialTheme(colorScheme = scheme, typography = IosTypography, content = content)
    }
}

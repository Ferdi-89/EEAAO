package com.eeaao.app.core.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

@Immutable
data class EeaaoPalette(
    val isDark: Boolean,
    val canvas: Color,
    val sidebar: Color,
    val surface: Color,
    val subtle: Color,
    val border: Color,
    val textPrimary: Color,
    val textMuted: Color,
    val textSoft: Color,
    val accent: Color,
    val accentSoft: Color,
    val onAccent: Color,
    val ok: Color,
    val okSoft: Color,
    val warn: Color,
    val warnSoft: Color,
    val err: Color,
    val errSoft: Color,
    val info: Color,
    val infoSoft: Color,
)

val SoftLightPalette = EeaaoPalette(
    isDark = false,
    canvas = Color(0xFFF5F6FB),
    sidebar = Color(0xFFFCFCFF),
    surface = Color(0xFFFFFFFF),
    subtle = Color(0xFFF2F3FB),
    border = Color(0xFFE0E4EF),
    textPrimary = Color(0xFF17213B),
    textMuted = Color(0xFF56647E),
    textSoft = Color(0xFF60728A),
    accent = Color(0xFF514BD5),
    accentSoft = Color(0xFFEFEEFF),
    onAccent = Color(0xFFFFFFFF),
    ok = Color(0xFF10775A),
    okSoft = Color(0xFFE9F5EE),
    warn = Color(0xFF9A6921),
    warnSoft = Color(0xFFFCF3E3),
    err = Color(0xFFAD3F4F),
    errSoft = Color(0xFFFCECEF),
    info = Color(0xFF4B6899),
    infoSoft = Color(0xFFEDF2F9),
)

val SoftDarkPalette = EeaaoPalette(
    isDark = true,
    canvas = Color(0xFF10162A),
    sidebar = Color(0xFF151D34),
    surface = Color(0xFF1A243D),
    subtle = Color(0xFF252F4C),
    border = Color(0xFF34405E),
    textPrimary = Color(0xFFE4E7EE),
    textMuted = Color(0xFF98A0AF),
    textSoft = Color(0xFFA0AFC3),
    accent = Color(0xFFB7B3FF),
    accentSoft = Color(0xFF323055),
    onAccent = Color(0xFF11151D),
    ok = Color(0xFF78C99C),
    okSoft = Color(0xFF1B2D24),
    warn = Color(0xFFE2B86D),
    warnSoft = Color(0xFF332A1B),
    err = Color(0xFFE48A97),
    errSoft = Color(0xFF341E22),
    info = Color(0xFF8FB0E3),
    infoSoft = Color(0xFF1D283A),
)

val LocalEeaaoPalette = staticCompositionLocalOf { SoftLightPalette }

private val EeaaoTypography = Typography(
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 23.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.4).sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 22.sp,
        letterSpacing = (-0.15).sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        lineHeight = 14.sp
    ),
)

@Composable
fun EeaaoTheme(
    themeMode: String = "light",
    content: @Composable () -> Unit
) {
    val dark = when (themeMode) {
        "dark" -> true
        "system" -> isSystemInDarkTheme()
        else -> false
    }
    val palette = if (dark) SoftDarkPalette else SoftLightPalette
    val colorScheme = if (dark) {
        darkColorScheme(
            primary = palette.accent,
            onPrimary = palette.onAccent,
            background = palette.canvas,
            surface = palette.surface,
            onBackground = palette.textPrimary,
            onSurface = palette.textPrimary,
            outline = palette.border,
            error = palette.err,
        )
    } else {
        lightColorScheme(
            primary = palette.accent,
            onPrimary = palette.onAccent,
            background = palette.canvas,
            surface = palette.surface,
            onBackground = palette.textPrimary,
            onSurface = palette.textPrimary,
            outline = palette.border,
            error = palette.err,
        )
    }

    CompositionLocalProvider(LocalEeaaoPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = EeaaoTypography,
            content = content
        )
    }
}

object EeaaoColors {
    val current: EeaaoPalette
        @Composable get() = LocalEeaaoPalette.current
}

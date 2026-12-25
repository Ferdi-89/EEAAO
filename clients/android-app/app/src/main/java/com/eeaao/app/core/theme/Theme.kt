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
    canvas = Color(0xFFF6F6F3),
    sidebar = Color(0xFFFBFBF9),
    surface = Color(0xFFFFFFFF),
    subtle = Color(0xFFF3F3EF),
    border = Color(0xFFE6E4DE),
    textPrimary = Color(0xFF252932),
    textMuted = Color(0xFF6F7683),
    textSoft = Color(0xFF9AA0AC),
    accent = Color(0xFF5B76A3),
    accentSoft = Color(0xFFECF0F7),
    onAccent = Color(0xFFFFFFFF),
    ok = Color(0xFF2E7D54),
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
    canvas = Color(0xFF15171C),
    sidebar = Color(0xFF191C22),
    surface = Color(0xFF1F232A),
    subtle = Color(0xFF262B34),
    border = Color(0xFF2F3540),
    textPrimary = Color(0xFFE4E7EE),
    textMuted = Color(0xFF98A0AF),
    textSoft = Color(0xFF6F7787),
    accent = Color(0xFF86A3D4),
    accentSoft = Color(0xFF1F293A),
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

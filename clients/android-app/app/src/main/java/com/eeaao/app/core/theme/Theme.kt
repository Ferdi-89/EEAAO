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
    val darkPanel: Color,
    val darkClock: Color,
    val onDark: Color,
    val onDarkMuted: Color,
    val darkOutline: Color,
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
    canvas = Color(0xFFF6F7FA),
    sidebar = Color(0xFFFFFFFF),
    surface = Color(0xFFFFFFFF),
    subtle = Color(0xFFEFF1F6),
    border = Color(0xFFE4E7EE),
    textPrimary = Color(0xFF111827),
    textMuted = Color(0xFF5B6472),
    textSoft = Color(0xFF6B7280),
    accent = Color(0xFF3E46C9),
    accentSoft = Color(0xFFEEF0FF),
    onAccent = Color(0xFFFFFFFF),
    darkPanel = Color(0xFF101420),
    darkClock = Color(0xFF141926),
    onDark = Color(0xFFF8FAFC),
    onDarkMuted = Color(0xFF94A3B8),
    darkOutline = Color(0xFF232A3B),
    ok = Color(0xFF15803D),
    okSoft = Color(0xFFDCFCE7),
    warn = Color(0xFFB45309),
    warnSoft = Color(0xFFFEF3C7),
    err = Color(0xFFB91C1C),
    errSoft = Color(0xFFFEE2E2),
    info = Color(0xFF2563EB),
    infoSoft = Color(0xFFEFF6FF),
)

val SoftDarkPalette = EeaaoPalette(
    isDark = true,
    canvas = Color(0xFF0E121C),
    sidebar = Color(0xFF101420),
    surface = Color(0xFF141926),
    subtle = Color(0xFF1B2233),
    border = Color(0xFF232A3B),
    textPrimary = Color(0xFFF8FAFC),
    textMuted = Color(0xFF94A3B8),
    textSoft = Color(0xFF7B8799),
    accent = Color(0xFF818CF8),
    accentSoft = Color(0xFF1E2240),
    onAccent = Color(0xFF0E121C),
    darkPanel = Color(0xFF0B0E17),
    darkClock = Color(0xFF101420),
    onDark = Color(0xFFF8FAFC),
    onDarkMuted = Color(0xFF94A3B8),
    darkOutline = Color(0xFF232A3B),
    ok = Color(0xFF4ADE80),
    okSoft = Color(0xFF132A1C),
    warn = Color(0xFFFBBF24),
    warnSoft = Color(0xFF2E2210),
    err = Color(0xFFF87171),
    errSoft = Color(0xFF2E1518),
    info = Color(0xFF60A5FA),
    infoSoft = Color(0xFF14233B),
)

val LocalEeaaoPalette = staticCompositionLocalOf { SoftLightPalette }

private val EeaaoTypography = Typography(
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.4).sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = (-0.15).sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 19.sp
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
        lineHeight = 14.sp,
        letterSpacing = 0.4.sp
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

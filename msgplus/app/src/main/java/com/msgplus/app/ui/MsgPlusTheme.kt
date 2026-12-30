package com.msgplus.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.msgplus.app.model.AppAccentTheme
import com.msgplus.app.model.AppThemeMode

@Immutable
data class MsgPalette(
    val accent: Color,
    val accentDeep: Color,
    val accentSoft: Color,
    val bubbleOut: Color,
    val bubbleOutText: Color,
    val bubbleIn: Color,
    val bubbleInText: Color,
    val surface: Color,
    val surfaceAlt: Color,
    val card: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val divider: Color,
    val isDark: Boolean
)

val LocalMsgPalette = staticCompositionLocalOf {
    MsgPalette(
        accent = AppAccentTheme.OCEAN_BLUE.color,
        accentDeep = AppAccentTheme.OCEAN_BLUE.deepColor,
        accentSoft = AppAccentTheme.OCEAN_BLUE.softTint,
        bubbleOut = AppAccentTheme.OCEAN_BLUE.color,
        bubbleOutText = Color.White,
        bubbleIn = Color(0xFFF0F2F5),
        bubbleInText = Color(0xFF14171A),
        surface = Color(0xFFFFFFFF),
        surfaceAlt = Color(0xFFF4F6F9),
        card = Color(0xFFFFFFFF),
        textPrimary = Color(0xFF111827),
        textSecondary = Color(0xFF6B7280),
        divider = Color(0xFFE5E7EB),
        isDark = false
    )
}

@Composable
fun MsgPlusTheme(
    themeMode: AppThemeMode,
    accentTheme: AppAccentTheme,
    content: @Composable () -> Unit
) {
    val isDark = when (themeMode) {
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
        AppThemeMode.LIGHT -> false
        AppThemeMode.DARK -> true
    }

    val palette = if (isDark) {
        MsgPalette(
            accent = accentTheme.color,
            accentDeep = accentTheme.color.copy(alpha = 0.85f),
            accentSoft = accentTheme.color.copy(alpha = 0.22f),
            bubbleOut = accentTheme.deepColor,
            bubbleOutText = Color.White,
            bubbleIn = Color(0xFF23272F),
            bubbleInText = Color(0xFFF3F4F6),
            surface = Color(0xFF0E1116),
            surfaceAlt = Color(0xFF181C24),
            card = Color(0xFF161A22),
            textPrimary = Color(0xFFF9FAFB),
            textSecondary = Color(0xFF9CA3AF),
            divider = Color(0xFF272C36),
            isDark = true
        )
    } else {
        MsgPalette(
            accent = accentTheme.color,
            accentDeep = accentTheme.deepColor,
            accentSoft = accentTheme.color.copy(alpha = 0.13f),
            bubbleOut = accentTheme.color,
            bubbleOutText = Color.White,
            bubbleIn = Color(0xFFF1F3F6),
            bubbleInText = Color(0xFF111827),
            surface = Color(0xFFFFFFFF),
            surfaceAlt = Color(0xFFF4F6FA),
            card = Color(0xFFFFFFFF),
            textPrimary = Color(0xFF111827),
            textSecondary = Color(0xFF6B7280),
            divider = Color(0xFFE6E9EF),
            isDark = false
        )
    }

    val colorScheme = if (isDark) {
        darkColorScheme(
            primary = accentTheme.color,
            onPrimary = Color.White,
            secondary = accentTheme.deepColor,
            background = palette.surface,
            surface = palette.surface,
            surfaceVariant = palette.surfaceAlt,
            onBackground = palette.textPrimary,
            onSurface = palette.textPrimary,
            onSurfaceVariant = palette.textSecondary,
            outlineVariant = palette.divider
        )
    } else {
        lightColorScheme(
            primary = accentTheme.color,
            onPrimary = Color.White,
            secondary = accentTheme.deepColor,
            background = palette.surface,
            surface = palette.surface,
            surfaceVariant = palette.surfaceAlt,
            onBackground = palette.textPrimary,
            onSurface = palette.textPrimary,
            onSurfaceVariant = palette.textSecondary,
            outlineVariant = palette.divider
        )
    }

    CompositionLocalProvider(LocalMsgPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content
        )
    }
}

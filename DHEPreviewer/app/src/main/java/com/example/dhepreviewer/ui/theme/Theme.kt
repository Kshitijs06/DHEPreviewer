package com.example.dhepreviewer.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

enum class AppThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark")
}

enum class CanvasBgMode(val label: String) {
    AUTO("Auto"),
    DARK("Dark"),
    LIGHT("Light")
}

@Immutable
data class DhePalette(
    val isDark: Boolean,
    val canvasBackground: Color,
    val panelSurface: Color,
    val cardSurface: Color,
    val primaryText: Color,
    val mutedText: Color,
    val subtitleText: Color,
    val errorText: Color,
    val borderSubtle: Color,
    val jumpLine: Color,
    val sequinGold: Color
)

private val DarkPalette = DhePalette(
    isDark = true,
    canvasBackground = Color(0xFF0D0F12),
    panelSurface = Color(0xFF1B1E23),
    cardSurface = Color(0xFF13161B),
    primaryText = Color.White,
    mutedText = Color(0xFF8B949E),
    subtitleText = Color(0xFF9BA3AE),
    errorText = Color(0xFFFF6B6B),
    borderSubtle = Color.White.copy(alpha = 0.16f),
    jumpLine = Color.White.copy(alpha = 0.28f),
    sequinGold = Color(0xFFFFD166)
)

private val LightPalette = DhePalette(
    isDark = false,
    canvasBackground = Color(0xFFF6F7FA),
    panelSurface = Color(0xFFFFFFFF),
    cardSurface = Color(0xFFEDEFF4),
    primaryText = Color(0xFF111827),
    mutedText = Color(0xFF6B7280),
    subtitleText = Color(0xFF4B5563),
    errorText = Color(0xFFDC2626),
    borderSubtle = Color.Black.copy(alpha = 0.12f),
    jumpLine = Color.Black.copy(alpha = 0.26f),
    sequinGold = Color(0xFFD97706)
)

val LocalDhePalette = staticCompositionLocalOf { DarkPalette }

object DheTheme {
    val colors: DhePalette
        @Composable get() = LocalDhePalette.current
}

private val StudioDarkScheme = darkColorScheme(
    primary = Color(0xFFD0BCFF),
    onPrimary = Color(0xFF381E72),
    background = DarkPalette.canvasBackground,
    onBackground = DarkPalette.primaryText,
    surface = DarkPalette.panelSurface,
    onSurface = DarkPalette.primaryText,
    surfaceVariant = DarkPalette.cardSurface,
    onSurfaceVariant = DarkPalette.subtitleText
)

private val StudioLightScheme = lightColorScheme(
    primary = Color(0xFF5B4BDB),
    onPrimary = Color.White,
    background = LightPalette.canvasBackground,
    onBackground = LightPalette.primaryText,
    surface = LightPalette.panelSurface,
    onSurface = LightPalette.primaryText,
    surfaceVariant = LightPalette.cardSurface,
    onSurfaceVariant = LightPalette.subtitleText
)

@Composable
fun DheStudioTheme(
    themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    content: @Composable () -> Unit
) {
    val darkTheme = when (themeMode) {
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
        AppThemeMode.DARK -> true
        AppThemeMode.LIGHT -> false
    }
    val palette = if (darkTheme) DarkPalette else LightPalette
    val colorScheme = if (darkTheme) StudioDarkScheme else StudioLightScheme

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            window.statusBarColor = palette.panelSurface.toArgb()
            window.navigationBarColor = palette.canvasBackground.toArgb()
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !darkTheme
            controller.isAppearanceLightNavigationBars = !darkTheme
        }
    }

    CompositionLocalProvider(LocalDhePalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content
        )
    }
}

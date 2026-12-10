package com.example.dhepreviewer.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object DheColors {
    val CanvasBackground = Color(0xFF0D0F12)
    val PanelSurface = Color(0xFF1B1E23)
    val MutedText = Color(0xFF8B949E)
    val SubtitleText = Color(0xFF9BA3AE)
    val ErrorText = Color(0xFFFF6B6B)
    val SequinGold = Color(0xFFFFD166)
}

private val StudioDarkScheme = darkColorScheme(
    background = DheColors.CanvasBackground,
    surface = DheColors.PanelSurface
)

@Composable
fun DheStudioTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = StudioDarkScheme,
        content = content
    )
}

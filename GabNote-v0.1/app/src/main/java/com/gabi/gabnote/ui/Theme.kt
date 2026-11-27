package com.gabi.gabnote.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val GabColors = lightColorScheme(
    primary = Color(0xFF3949AB),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDDE1FF),
    onPrimaryContainer = Color(0xFF0E1A5C),
    secondaryContainer = Color(0xFFE3E6F3),
    background = Color(0xFFF6F7FB),
    surface = Color(0xFFF6F7FB),
)

@Composable
fun GabNoteTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = GabColors, content = content)
}

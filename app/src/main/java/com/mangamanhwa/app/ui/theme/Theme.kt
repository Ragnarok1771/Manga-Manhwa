package com.mangamanhwa.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Pink = Color(0xFFFF5C8A)
private val PinkDark = Color(0xFF5C1230)
private val Violet = Color(0xFFB9A8FF)

private val DarkColors = darkColorScheme(
    primary = Pink,
    onPrimary = Color(0xFF2A0012),
    primaryContainer = PinkDark,
    onPrimaryContainer = Color(0xFFFFD9E2),
    secondary = Violet,
    onSecondary = Color(0xFF1E1147),
    secondaryContainer = Color(0xFF332A5C),
    onSecondaryContainer = Color(0xFFE6DEFF),
    background = Color(0xFF121216),
    onBackground = Color(0xFFE6E1E6),
    surface = Color(0xFF121216),
    onSurface = Color(0xFFE6E1E6),
    surfaceVariant = Color(0xFF2A2830),
    onSurfaceVariant = Color(0xFFC9C4CF),
    surfaceContainer = Color(0xFF1C1B21),
    surfaceContainerHigh = Color(0xFF25232B),
    surfaceContainerHighest = Color(0xFF2F2D36),
    surfaceContainerLow = Color(0xFF18171C),
    outline = Color(0xFF8F8A96),
    outlineVariant = Color(0xFF45424C),
)

@Composable
fun MangaTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = DarkColors, content = content)
}

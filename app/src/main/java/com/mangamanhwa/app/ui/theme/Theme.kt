package com.mangamanhwa.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb

/** Cada color de la app que se puede cambiar en Ajustes > Apariencia. */
enum class ThemeColor(val label: String, val group: String, val default: Long) {
    ACCENT("Color principal", "Interfaz", 0xFFFF5C8A),
    SECONDARY("Color secundario", "Interfaz", 0xFFB9A8FF),
    BACKGROUND("Fondo", "Interfaz", 0xFF121216),
    NEW_BADGE("Etiqueta «NUEVO»", "Etiquetas", 0xFFFFD54F),
    READING("Leyendo", "Estados de lectura", 0xFF4CAF50),
    PAUSED("Pausado", "Estados de lectura", 0xFFFFB300),
    PLANNED("Plan para leer", "Estados de lectura", 0xFF42A5F5),
    COMPLETED("Completado", "Estados de lectura", 0xFFAB47BC),
    DROPPED("Abandonado", "Estados de lectura", 0xFFEF5350),
}

/** Los colores elegidos por el usuario (solo se guardan los que cambió). */
data class ThemeColors(val custom: Map<ThemeColor, Int> = emptyMap()) {
    operator fun get(key: ThemeColor): Color = Color(custom[key] ?: key.default.toInt())

    fun with(key: ThemeColor, color: Color?): ThemeColors =
        ThemeColors(if (color == null) custom - key else custom + (key to color.toArgb()))

    /** "ACCENT=ff5c8a…;BACKGROUND=…" para guardarlo en los ajustes. */
    fun encode(): String = custom.entries.joinToString(";") { (k, v) -> "${k.name}=${Integer.toHexString(v)}" }

    companion object {
        fun parse(saved: String?): ThemeColors = ThemeColors(
            saved.orEmpty().split(';').mapNotNull { part ->
                val (name, hex) = part.split('=').takeIf { it.size == 2 } ?: return@mapNotNull null
                val key = ThemeColor.entries.firstOrNull { it.name == name } ?: return@mapNotNull null
                val value = hex.toLongOrNull(16)?.toInt() ?: return@mapNotNull null
                key to value
            }.toMap(),
        )
    }
}

/** Combinaciones listas para elegir de un toque. */
data class ThemePreset(val name: String, val colors: Map<ThemeColor, Long>)

val THEME_PRESETS = listOf(
    ThemePreset("Shiori", emptyMap()),
    ThemePreset("AMOLED", mapOf(ThemeColor.BACKGROUND to 0xFF000000)),
    ThemePreset(
        "Océano",
        mapOf(ThemeColor.ACCENT to 0xFF4FC3F7, ThemeColor.SECONDARY to 0xFF80CBC4, ThemeColor.BACKGROUND to 0xFF0E1621),
    ),
    ThemePreset(
        "Bosque",
        mapOf(ThemeColor.ACCENT to 0xFF66BB6A, ThemeColor.SECONDARY to 0xFFD4E157, ThemeColor.BACKGROUND to 0xFF111812),
    ),
    ThemePreset(
        "Atardecer",
        mapOf(ThemeColor.ACCENT to 0xFFFF8A50, ThemeColor.SECONDARY to 0xFFFFD180, ThemeColor.BACKGROUND to 0xFF1A1210),
    ),
    ThemePreset(
        "Lavanda",
        mapOf(ThemeColor.ACCENT to 0xFFB388FF, ThemeColor.SECONDARY to 0xFFFF80AB, ThemeColor.BACKGROUND to 0xFF15121E),
    ),
    ThemePreset(
        "Claro",
        mapOf(ThemeColor.ACCENT to 0xFFD81B60, ThemeColor.SECONDARY to 0xFF6750A4, ThemeColor.BACKGROUND to 0xFFFAF7FA),
    ),
)

/** Texto legible encima de [color] (negro sobre colores claros, blanco sobre oscuros). */
fun contentOn(color: Color): Color = if (color.luminance() > 0.45f) Color(0xFF16141A) else Color.White

/** Esquema de colores completo a partir de los colores principales elegidos. */
fun colorSchemeFor(colors: ThemeColors): ColorScheme {
    val bg = colors[ThemeColor.BACKGROUND]
    val accent = colors[ThemeColor.ACCENT]
    val second = colors[ThemeColor.SECONDARY]
    val light = bg.luminance() > 0.5f
    val onBg = if (light) Color(0xFF1C1A20) else Color(0xFFE6E1E6)
    fun tone(fraction: Float) = lerp(bg, onBg, fraction)
    val strong = if (light) Color.Black else Color.White
    val base = if (light) lightColorScheme() else darkColorScheme()
    return base.copy(
        primary = accent,
        onPrimary = contentOn(accent),
        primaryContainer = lerp(bg, accent, if (light) 0.22f else 0.3f),
        onPrimaryContainer = lerp(accent, strong, 0.7f),
        inversePrimary = lerp(accent, bg, 0.4f),
        secondary = second,
        onSecondary = contentOn(second),
        secondaryContainer = lerp(bg, second, if (light) 0.22f else 0.25f),
        onSecondaryContainer = lerp(second, strong, 0.7f),
        tertiary = second,
        onTertiary = contentOn(second),
        tertiaryContainer = lerp(bg, second, 0.25f),
        onTertiaryContainer = lerp(second, strong, 0.7f),
        background = bg,
        onBackground = onBg,
        surface = bg,
        onSurface = onBg,
        surfaceVariant = tone(0.11f),
        onSurfaceVariant = tone(0.82f),
        surfaceTint = accent,
        inverseSurface = onBg,
        inverseOnSurface = bg,
        surfaceBright = tone(0.16f),
        surfaceDim = bg,
        surfaceContainerLowest = lerp(bg, if (light) Color.White else Color.Black, 0.4f),
        surfaceContainerLow = tone(0.03f),
        surfaceContainer = tone(0.045f),
        surfaceContainerHigh = tone(0.085f),
        surfaceContainerHighest = tone(0.13f),
        outline = tone(0.58f),
        outlineVariant = tone(0.24f),
    )
}

/** Colores propios de Shiori que no están en el esquema de Material (etiquetas y estados). */
val LocalThemeColors = staticCompositionLocalOf { ThemeColors() }

@Composable
fun MangaTheme(colors: ThemeColors = ThemeColors(), content: @Composable () -> Unit) {
    val scheme = remember(colors) { colorSchemeFor(colors) }
    CompositionLocalProvider(LocalThemeColors provides colors) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

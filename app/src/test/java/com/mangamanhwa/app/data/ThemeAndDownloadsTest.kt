package com.mangamanhwa.app.data

import com.mangamanhwa.app.data.extensions.friendlyError
import com.mangamanhwa.app.data.extensions.originOfSource
import com.mangamanhwa.app.ui.downloads.formatSize
import com.mangamanhwa.app.ui.explore.toUserMessage
import com.mangamanhwa.app.ui.theme.ThemeColor
import com.mangamanhwa.app.ui.theme.ThemeColors
import com.mangamanhwa.app.ui.theme.colorSchemeFor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class ThemeAndDownloadsTest {
    @Test
    fun themeColorsSurviveSaving() {
        val colors = ThemeColors().with(ThemeColor.ACCENT, Color(0xFF4FC3F7)).with(ThemeColor.BACKGROUND, Color.Black)
        val parsed = ThemeColors.parse(colors.encode())
        assertEquals(colors, parsed)
        assertEquals(Color(0xFF4FC3F7), parsed[ThemeColor.ACCENT])
        // Lo que no se cambió sigue con su color de siempre.
        assertEquals(Color(0xFFB9A8FF), parsed[ThemeColor.SECONDARY])
        assertEquals(ThemeColors(), ThemeColors.parse("basura;ACCENT=zz;NOEXISTE=ff000000"))
        assertEquals(ThemeColors(), parsed.with(ThemeColor.ACCENT, null).with(ThemeColor.BACKGROUND, null))
    }

    @Test
    fun lightBackgroundGivesDarkText() {
        val light = colorSchemeFor(ThemeColors().with(ThemeColor.BACKGROUND, Color(0xFFFAF7FA)))
        assertTrue(light.onSurface.luminance() < 0.2f)
        val dark = colorSchemeFor(ThemeColors())
        assertTrue(dark.onSurface.luminance() > 0.6f)
        assertEquals(Color(0xFFFF5C8A), dark.primary)
    }

    @Test
    fun extensionErrorsAreReadable() {
        val novel = friendlyError("La fuente no pudo leer los capítulos", NoSuchElementException("No element of the collection was transformed to a non-null value."))
        assertFalse(novel.message!!.contains("collection"))
        assertTrue(novel.message!!.startsWith("La fuente no pudo leer los capítulos"))
        assertTrue(friendlyError("X", IOException("HTTP error 403")).message!!.contains("Cloudflare"))
        assertTrue(friendlyError("X", IOException("HTTP error 502")).message!!.contains("caída"))
        val offline = java.net.UnknownHostException("host")
        assertTrue(friendlyError("X", offline) === offline)
        // Los errores internos nunca se muestran en inglés.
        assertEquals("Ocurrió un error inesperado.", NullPointerException("x is null").toUserMessage())
    }

    @Test
    fun sourceNamesGiveTheKind() {
        assertEquals("ko", originOfSource("Lector Manhwa"))
        assertEquals("zh", originOfSource("Manhua Online"))
        // "Manga" en el nombre no basta: MangasIn o TuManga también tienen manhwas.
        assertNull(originOfSource("TuManga"))
        assertNull(originOfSource("MangasIn"))
        assertNull(originOfSource("Olympus Scanlation"))
        // Si el nombre mezcla tipos no se adivina.
        assertNull(originOfSource("Manga y Manhwa ES"))
    }

    @Test
    fun sizesAreShort() {
        assertEquals("0 MB", formatSize(0))
        assertEquals("1 KB", formatSize(300))
        assertTrue(formatSize(5L * 1024 * 1024).startsWith("5"))
        assertTrue(formatSize(3L * 1024 * 1024 * 1024).endsWith("GB"))
    }
}

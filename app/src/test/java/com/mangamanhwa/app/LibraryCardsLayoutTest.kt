package com.mangamanhwa.app

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.mangamanhwa.app.data.LibraryLayout
import com.mangamanhwa.app.data.ReadingStatus
import com.mangamanhwa.app.data.local.ChapterProgressEntity
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.ui.library.CARD_ACTION_TAG
import com.mangamanhwa.app.ui.library.CARD_STATUS_TAG
import com.mangamanhwa.app.ui.library.LibraryCard
import com.mangamanhwa.app.ui.library.LibraryItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Tarjetas de la biblioteca en 2, 3 y 4 columnas: títulos cortos y largos, obras sin empezar, a medias,
 * leídas, de MyAnimeList sin fuente y con distintos estados. En cada fila, los botones "Continuar /
 * Empezar" y los selectores de estado quedan exactamente a la misma altura, también con letra grande.
 * Con -Dscreenshots=/carpeta guarda capturas de cada caso.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class LibraryCardsLayoutTest {
    @get:Rule val rule = createComposeRule()

    private val outDir = System.getProperty("screenshots")?.let { File(it).apply { mkdirs() } }

    private fun entry(id: String, title: String, status: ReadingStatus, newCount: Int = 0, source: String? = id) = LibraryEntity(
        mangaId = id, title = title, coverUrl = null, originalLanguage = if (id.hashCode() % 2 == 0) "ko" else "ja",
        status = status.name, addedAt = 0, updatedAt = 0, newCount = newCount, sourceId = source,
        // La etiqueta "NUEVO" es la de hoy (ver NewLabel).
        newMarkAt = if (newCount > 0) System.currentTimeMillis() else null, newMarkCount = newCount,
    )

    private fun progress(id: String, chapter: String, page: Int, total: Int, done: Boolean = false) =
        ChapterProgressEntity("c-$id", id, chapter, page, total, done, 0)

    private val items = listOf(
        LibraryItem(entry("a", "Solo", ReadingStatus.READING), progress("a", "12", 4, 30)),
        LibraryItem(entry("b", "Un título muy, muy largo que no cabe en dos líneas de ninguna manera posible", ReadingStatus.READING, newCount = 3), progress("b", "128", 17, 64)),
        LibraryItem(entry("c", "Sin empezar", ReadingStatus.PLANNED), null),
        LibraryItem(entry("d", "Leída hasta el final", ReadingStatus.COMPLETED), progress("d", "250", 0, 0, done = true)),
        LibraryItem(entry("e", "Desde MyAnimeList", ReadingStatus.PLANNED, source = null), null, malRead = 40),
        LibraryItem(entry("f", "Medio título largo de manhwa", ReadingStatus.PAUSED), progress("f", "3", 0, 0)),
        LibraryItem(entry("g", "X", ReadingStatus.DROPPED), progress("g", "1.5", 9, 10)),
        LibraryItem(entry("h", "Otro título con nombre bastante largo, de verdad", ReadingStatus.READING), null),
        // Las tres etiquetas a la vez, con muchos capítulos nuevos: el caso más ancho.
        LibraryItem(entry("i", "Nueva y sin fuente", ReadingStatus.READING, newCount = 128, source = null), null),
        LibraryItem(entry("j", "Con capítulos nuevos", ReadingStatus.READING, newCount = 1), null),
    )

    private fun render(layout: LibraryLayout, fontScale: Float, name: String) {
        org.robolectric.RuntimeEnvironment.setFontScale(fontScale)
        rule.setContent {
            MaterialTheme {
                Surface {
                  androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
                    val coverHeight = com.mangamanhwa.app.ui.library.libraryCoverHeight(maxWidth, layout.columns)
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(layout.columns),
                        contentPadding = PaddingValues(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(items.size) { i ->
                            LibraryCard(
                                item = items[i], layout = layout, format = if (i % 2 == 0) "Manhwa" else "Manga",
                                order = ReadingStatus.DEFAULT_ORDER, selected = null,
                                onClick = {}, onLongClick = {}, onContinue = {}, onStatusChange = {},
                                coverHeight = coverHeight,
                            )
                        }
                    }
                  }
                }
            }
        }
        rule.waitForIdle()
        outDir?.let { dir ->
            val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
            File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    /** Agrupa por fila (misma columna de arranque cada n tarjetas) y comprueba que todas tienen el mismo alto. */
    private fun assertAligned(tag: String, columns: Int) {
        val tops = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot.top }
        assertTrue("No hay tarjetas visibles con $tag", tops.size >= columns)
        tops.chunked(columns).filter { it.size == columns }.forEach { row ->
            assertEquals("Desalineado en una fila: $row", row.first(), row.max(), 0.5f)
            assertEquals("Desalineado en una fila: $row", row.first(), row.min(), 0.5f)
        }
    }

    private fun check(layout: LibraryLayout, fontScale: Float, prefix: String = "biblioteca") {
        render(layout, fontScale, "$prefix-${layout.columns}col-letra${(fontScale * 100).toInt()}")
        assertAligned(CARD_ACTION_TAG, layout.columns)
        if (layout.columns == 2) assertAligned(CARD_STATUS_TAG, 2)
    }

    /**
     * Las etiquetas (formato, Nuevo, Sin fuente) caben en la portada en cualquier ancho: ninguna se sale de
     * su tarjeta ni se corta el texto (con poco sitio la letra se reduce o el texto se abrevia).
     */
    private fun assertPillsFit(columns: Int) {
        val root = rule.onRoot().fetchSemanticsNode().boundsInRoot
        val density = rule.density.density
        val pad = 12f * density
        val cell = (root.width - 2 * pad - (columns - 1) * pad) / columns
        val pills = rule.onAllNodesWithTag(com.mangamanhwa.app.ui.library.PILL_TAG, useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue("No hay etiquetas", pills.size >= columns)
        pills.forEach { pill ->
            val b = pill.boundsInRoot
            val column = ((b.left - pad) / (cell + pad)).toInt()
            val right = pad + column * (cell + pad) + cell
            assertTrue("Una etiqueta se sale de su tarjeta: $b (borde $right)", b.right <= right + 0.5f)
        }
        val texts = rule.onAllNodes(
            androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag(com.mangamanhwa.app.ui.library.PILL_TAG)),
            useUnmergedTree = true,
        ).fetchSemanticsNodes().filter { it.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Text) }
        assertTrue(texts.isNotEmpty())
        texts.forEach { node ->
            val text = node.config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString()
            val results = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            node.config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action?.invoke(results)
            val r = results.single()
            assertTrue("\"$text\" se corta (${r.size}, letra ${r.layoutInput.style.fontSize}, w=${r.didOverflowWidth} h=${r.didOverflowHeight} lines=${r.lineCount} c=${r.layoutInput.constraints})", !r.didOverflowWidth && !r.didOverflowHeight && r.lineCount == 1)
        }
    }

    private fun checkPills(layout: LibraryLayout, fontScale: Float, name: String) {
        render(layout, fontScale, name)
        assertPillsFit(layout.columns)
        assertPillsHugTheirText()
    }

    /**
     * Etapa C.0 §5: cada etiqueta ocupa solo lo que necesita su texto (más su margen), nunca el ancho
     * de la portada.
     */
    private fun assertPillsHugTheirText() {
        val density = rule.density.density
        val pills = rule.onAllNodesWithTag(com.mangamanhwa.app.ui.library.PILL_TAG, useUnmergedTree = true).fetchSemanticsNodes()
        val texts = rule.onAllNodes(
            androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag(com.mangamanhwa.app.ui.library.PILL_TAG)),
            useUnmergedTree = true,
        ).fetchSemanticsNodes().filter { it.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Text) }
        texts.forEach { node ->
            val pill = pills.first { p -> p.boundsInRoot.contains(node.boundsInRoot.center) }
            val results = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            node.config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action?.invoke(results)
            val r = results.single()
            val ink = r.getLineRight(0) - r.getLineLeft(0)
            val text = node.config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString()
            // Margen a cada lado (como mucho 6 dp) y algo de holgura por redondeo.
            assertTrue(
                "\"$text\" se estira: etiqueta ${pill.boundsInRoot.width} px, texto $ink px",
                pill.boundsInRoot.width <= ink + (2 * 6 + 2) * density,
            )
        }
    }

    @Test fun pillsTwoColumns() = checkPills(LibraryLayout.GRID2, 1f, "etiquetas-2col")
    @Test fun pillsThreeColumns() = checkPills(LibraryLayout.GRID3, 1f, "etiquetas-3col")
    @Test fun pillsFourColumns() = checkPills(LibraryLayout.GRID4, 1f, "etiquetas-4col")
    @Test fun pillsFourColumnsLargeText() = checkPills(LibraryLayout.GRID4, 1.3f, "etiquetas-4col-letra130")
    @Test fun pillsThreeColumnsHugeText() = checkPills(LibraryLayout.GRID3, 2f, "etiquetas-3col-letra200")
    @Test fun pillsNarrowScreen() {
        org.robolectric.RuntimeEnvironment.setQualifiers("w320dp-h640dp-xhdpi")
        checkPills(LibraryLayout.GRID4, 1.3f, "etiquetas-estrecha-4col-letra130")
    }

    /** Con 4 columnas, "Sin fuente" es un icono con su descripción (lo lee TalkBack). */
    @Test fun withoutSourceIsAnIconWithFourColumns() {
        render(LibraryLayout.GRID4, 1f, "etiquetas-4col-icono")
        assertTrue(rule.onAllNodes(androidx.compose.ui.test.hasContentDescription("Sin fuente"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun shortPillTexts() {
        val tiny = com.mangamanhwa.app.ui.library.PillSize.forColumns(4)
        assertEquals("+12", com.mangamanhwa.app.ui.library.PillText.new(12, tiny))
        assertEquals("NUEVO", com.mangamanhwa.app.ui.library.PillText.new(1, tiny))
        assertEquals("NUEVO · 12", com.mangamanhwa.app.ui.library.PillText.new(12, com.mangamanhwa.app.ui.library.PillSize.forColumns(2)))
        assertEquals(null, com.mangamanhwa.app.ui.library.PillText.new(0, tiny))
    }

    @Test fun twoColumns() = check(LibraryLayout.GRID2, 1f)
    @Test fun threeColumns() = check(LibraryLayout.GRID3, 1f)
    @Test fun fourColumns() = check(LibraryLayout.GRID4, 1f)
    @Test fun twoColumnsLargeText() = check(LibraryLayout.GRID2, 1.3f)
    @Test fun threeColumnsLargeText() = check(LibraryLayout.GRID3, 1.3f)
    @Test fun fourColumnsLargeText() = check(LibraryLayout.GRID4, 1.3f)
    @Test fun narrowScreenFourColumns() {
        // Pantalla estrecha (320 dp): misma estructura.
        org.robolectric.RuntimeEnvironment.setQualifiers("w320dp-h640dp-xhdpi")
        check(LibraryLayout.GRID4, 1f, prefix = "estrecha")
    }

    /** "Continuar" se lee entero también con 4 columnas (sin cortarse con "…"). */
    @Test fun fourColumnsShowTheWholeButton() {
        render(LibraryLayout.GRID4, 1f, "biblioteca-4col-botones")
        val texts = rule.onAllNodesWithTag(CARD_ACTION_TAG, useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue(texts.isNotEmpty())
        texts.forEach { node ->
            val text = node.config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString()
            assertTrue(text, text == "Continuar" || text == "Empezar" || text == "Buscar")
            val results = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            node.config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action?.invoke(results)
            results.single().let { r -> assertTrue("\"$text\" se corta: w=${r.didOverflowWidth} h=${r.didOverflowHeight} ${r.size} lines=${r.lineCount} ellipsis=${r.isLineEllipsized(0)}", !r.isLineEllipsized(0)) }
        }
    }
}

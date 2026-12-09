package com.mangamanhwa.app.data

import com.mangamanhwa.app.data.extensions.ExtPage
import com.mangamanhwa.app.data.extensions.SourceInfo
import com.mangamanhwa.app.ui.explore.Batch
import com.mangamanhwa.app.ui.explore.mergeAll
import org.junit.Assert.assertEquals
import org.junit.Test

class MergeTitlesTest {
    private fun manga(id: String, title: String, alt: List<String> = emptyList()) = Manga(
        id = id, title = title, coverUrl = null, description = "", status = null, year = null,
        originalLanguage = "ko", genres = emptyList(), authors = emptyList(), altTitles = alt,
    )

    @Test
    fun sameWorkInSpanishAndEnglishIsShownOnce() {
        // MangaDex la oculta (sin capítulos en español) pero sus títulos sirven de puente.
        val md = Batch(
            items = emptyList(),
            nextOffset = 0,
            hasMore = false,
            aliases = listOf(listOf("My Bias Gets on the Last Train", "Mi bias toma el último tren", "Choeae-ga makcha-reul tatda")),
        )
        val ext = listOf(
            SourceInfo(1, "MangasIn") to Result.success(ExtPage(listOf(manga("ext:1:a", "Mi bias toma el ultimo tren")), false)),
            SourceInfo(2, "ManhwaWeb") to Result.success(ExtPage(listOf(manga("ext:2:b", "My bias gets on the last train")), false)),
            SourceInfo(2, "ManhwaWeb") to Result.success(ExtPage(listOf(manga("ext:2:c", "Otra obra")), false)),
        )
        val result = mergeAll("my bias gets on the last train", Result.success(md), ext)
        assertEquals(2, result.items.size)
        // La que coincide con lo buscado va primero aunque se muestre con el título en español.
        assertEquals("ext:1:a", result.items.first().first.id)
        // Etapa C.1: la tarjeta dice en cuántas fuentes está.
        assertEquals("2 fuentes", result.captions["ext:1:a"])
    }
}

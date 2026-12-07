package com.mangamanhwa.app.data

import com.mangamanhwa.app.data.extensions.ExtensionKind
import com.mangamanhwa.app.ui.explore.rankedFor
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchRankTest {
    private fun manga(title: String, alt: List<String> = emptyList()) = Manga(
        id = title, title = title, coverUrl = null, description = "", status = null, year = null,
        originalLanguage = "ko", genres = emptyList(), authors = emptyList(), altTitles = alt,
    )

    @Test
    fun exactTitleGoesFirst() {
        val results = listOf(
            manga("Vicious Circles of Love"),
            manga("Otra obra"),
            manga("Circles"),
            manga("Circles: Segunda parte"),
        )
        val ranked = results.rankedFor("circles") { it }.map { it.title }
        assertEquals(listOf("Circles", "Circles: Segunda parte", "Vicious Circles of Love", "Otra obra"), ranked)
    }

    @Test
    fun alternativeTitlesAndAccentsCount() {
        val results = listOf(
            manga("Algo para adultos"),
            manga("The World's Best Engineer", alt = listOf("El mejor ingeniero del mundo")),
        )
        val ranked = results.rankedFor("El mejor ingeniero del mundo") { it }
        assertEquals("The World's Best Engineer", ranked.first().title)
        // Sin texto buscado no se cambia el orden.
        assertEquals(results, results.rankedFor("") { it })
    }

    @Test
    fun extensionKindsFromNames() {
        assertEquals(setOf(ExtensionKind.MANHWA), ExtensionKind.fromNames(listOf("ManhwaWeb")))
        assertEquals(setOf(ExtensionKind.MANGA), ExtensionKind.fromNames(listOf("LectorManga")))
        assertEquals(setOf(ExtensionKind.COMICS), ExtensionKind.fromNames(listOf("Comics Latino")))
        assertEquals(setOf(ExtensionKind.MIXED), ExtensionKind.fromNames(listOf("Olympus Scanlation")))
        assertEquals(setOf(ExtensionKind.MANGA, ExtensionKind.MANHUA), ExtensionKind.fromNames(listOf("Manga y Manhua")))
    }
}

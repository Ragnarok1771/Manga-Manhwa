package com.mangamanhwa.app.data

import com.mangamanhwa.app.data.extensions.AdultRating
import com.mangamanhwa.app.data.extensions.ExtIds
import com.mangamanhwa.app.data.extensions.ExtMeta
import com.mangamanhwa.app.ui.explore.LocalFilters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Etapa B.1: exclusión de cómics occidentales y novelas por las etiquetas explícitas de cada obra (no por el
 * nombre de la fuente ni su idioma), adaptaciones ilustradas que se mantienen, y el difuminado provisional
 * de portadas +18, que nunca se queda para siempre en el modo equilibrado.
 */
class B1FormatsTest {
    private fun classify(vararg tags: String, origin: String? = null) = FormatClassifier.classify(origin, tags.toList())

    private fun ext(path: String, genres: List<String> = emptyList()) =
        Manga(ExtIds.of(7, path), path, "c", "", null, null, null, genres, emptyList())

    @Test fun novelsAreExcludedByExplicitTags() {
        listOf(
            "Novela", "Novela ligera", "Novela Ligera (LN)", "Light Novel", "Web Novel", "WebNovel", "Novela web",
            "Tipo: Novela", "Type: Light Novel", "Formato: Novela ligera", "Novela coreana", "Korean Novel", "Chinese web novel",
        ).forEach { tag -> assertEquals(tag, WorkFormat.INCOMPATIBLE, classify(tag, "Fantasía")) }
    }

    @Test fun westernComicsAreExcludedByExplicitTags() {
        listOf("Cómic", "Comics", "Cómic occidental", "Western Comic", "Novela gráfica", "Graphic Novel", "OEL Manga", "Global manga", "Manga occidental")
            .forEach { tag -> assertEquals(tag, WorkFormat.INCOMPATIBLE, classify(tag, "Acción")) }
    }

    @Test fun illustratedAdaptationsAreKept() {
        // La fuente dice el tipo: es la adaptación (manhwa) de una novela.
        assertEquals(WorkFormat.MANHWA, classify("Manhwa", "Novela", "Fantasía"))
        assertEquals(WorkFormat.MANHUA, classify("Tipo: Manhua", "Web Novel"))
        assertEquals(WorkFormat.MANHWA, classify("Cómic coreano", "Novela"))
        // "Adaptación de novela", "Basado en una novela" o "Visual novel" no son novelas.
        assertEquals(WorkFormat.UNKNOWN, classify("Adaptación de novela", "Romance"))
        assertEquals(WorkFormat.UNKNOWN, classify("Based on a Novel"))
        assertEquals(WorkFormat.UNKNOWN, classify("Visual Novel"))
        // Un formato de cómic junto a "Novela": adaptación ilustrada (sin tipo, queda sin clasificar).
        assertEquals(WorkFormat.UNKNOWN, classify("Webtoon", "Novela"))
        // Con el país fiable de MangaDex: manhwa.
        assertEquals(WorkFormat.MANHWA, classify("Webtoon", "Novela", origin = "ko"))
    }

    @Test fun neverByNameLanguageOrGenreAlone() {
        // "Western" (del oeste) es un género; "Webtoon" no implica Corea; el idioma de la fuente no cuenta.
        assertEquals(WorkFormat.UNKNOWN, classify("Western", "Acción"))
        assertEquals(WorkFormat.UNKNOWN, classify("Webtoon"))
        assertEquals(WorkFormat.UNKNOWN, classify("Español", "Romance"))
        // El tipo explícito gana a una etiqueta genérica de "Cómic" que ponen algunas fuentes a todo.
        assertEquals(WorkFormat.MANGA, classify("Cómic", "Manga"))
        assertEquals(WorkFormat.MANGA, classify("Cómic", origin = "ja"))
        // Tipos explícitos con prefijo de categoría.
        assertEquals(WorkFormat.MANHWA, classify("Tipo: Manhwa"))
        assertEquals(WorkFormat.MANGA, classify("Type: Manga"))
    }

    @Test fun mixedSourcesAreFilteredWorkByWork() {
        // Misma fuente (mixta): la novela se quita, el manhwa y la sin clasificar se quedan.
        val novel = ext("/n", listOf("Novela ligera"))
        val manhwa = ext("/m", listOf("Manhwa", "Novela"))
        val unknown = ext("/u", listOf("Acción"))
        fun keep(m: Manga, hideUnknown: Boolean = false) = LocalFilters.keep(
            m, null, ComicKind.ALL, emptyList(), PublicationStatus.ANY, adultNow = true,
            quality = QualityFilters(hideZeroChapters = false, hideUnknownFormat = hideUnknown),
        )
        assertFalse(keep(novel))
        assertTrue(keep(manhwa))
        assertTrue(keep(unknown))
        // "Ocultar sin clasificar" sigue funcionando.
        assertFalse(keep(unknown, hideUnknown = true))
        assertTrue(keep(manhwa, hideUnknown = true))
    }

    @Test fun provisionalBlurNeverStaysInBalancedMode() {
        val m = ext("/x")
        // Sin comprobar todavía: difuminada (se está comprobando).
        assertTrue(LocalFilters.coverPending(m, null, adultNow = false))
        // MangaDex ya consultado y sigue sin saberse: se muestra con normalidad (no se difumina para siempre).
        val checked = ExtMeta(false, null, emptyList(), null, AdultRating.UNKNOWN, mdChecked = true)
        assertFalse(LocalFilters.coverPending(m, checked, adultNow = false))
        // La comprobación falló (sin red, fuente caída): tampoco.
        val unchecked = checked.copy(mdChecked = false)
        assertFalse(LocalFilters.coverPending(m, unchecked, adultNow = false, checkFailed = true))
        // Clasificada como no adulta: nunca.
        assertFalse(LocalFilters.coverPending(m, unchecked.copy(rating = AdultRating.NO), adultNow = false))
        // Con +18 encendido no se difumina nada.
        assertFalse(LocalFilters.coverPending(m, null, adultNow = true))
        // Equilibrado: la desconocida comprobada se muestra; estricto: se oculta.
        fun keep(strict: Boolean) = LocalFilters.keep(m, checked, ComicKind.ALL, emptyList(), PublicationStatus.ANY, false, strict = strict)
        assertTrue(keep(strict = false))
        assertFalse(keep(strict = true))
        // +18 nunca permite formatos incompatibles.
        val adultNovel = ext("/a", listOf("Novela", "Adulto"))
        assertFalse(LocalFilters.keep(adultNovel, null, ComicKind.ALL, emptyList(), PublicationStatus.ANY, adultNow = true))
    }
}

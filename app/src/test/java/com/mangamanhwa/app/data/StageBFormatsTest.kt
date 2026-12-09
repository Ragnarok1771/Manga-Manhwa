package com.mangamanhwa.app.data

import com.mangamanhwa.app.data.extensions.AdultRating
import com.mangamanhwa.app.data.extensions.ExtIds
import com.mangamanhwa.app.data.extensions.ExtMeta
import com.mangamanhwa.app.data.extensions.SourceInfo
import com.mangamanhwa.app.ui.explore.FormatHints
import com.mangamanhwa.app.ui.explore.LocalFilters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Correcciones de cierre de la etapa B: formatos incompatibles por fuente (decide el usuario) y filtro +18
 * cuando la clasificación llega después de mostrar la obra.
 */
class StageBFormatsTest {
    private fun ext(source: Long, path: String, genres: List<String> = emptyList()) =
        Manga(ExtIds.of(source, path), path, "c", "", null, null, null, genres, emptyList())

    private fun meta(rating: Int, md: Boolean = true, genres: List<String> = emptyList()) =
        ExtMeta(false, null, genres, null, rating, mdOrigin = "ko".takeIf { md }, mdChecked = md)

    private fun keep(m: Manga, meta: ExtMeta?, adultNow: Boolean = false, strict: Boolean = false, format: WorkFormat? = null) =
        LocalFilters.keep(m, meta, ComicKind.ALL, emptyList(), PublicationStatus.ANY, adultNow, format = format, strict = strict)

    @Test fun incompatibleAndMixedTiersAreSavedAndOnlyIncompatibleIsSkipped() {
        val tiers = mapOf(1L to SourceTier.INCOMPATIBLE, 2L to SourceTier.MIXED, 3L to SourceTier.EXCLUDED)
        assertEquals(tiers, SourceTier.parse(SourceTier.encode(tiers)))
        val all = (1L..4L).map { SourceInfo(it, "F$it") }
        val exhaustive = SourcePlan.targets(all, tiers, SearchMode.EXHAUSTIVE, rank = { 0L })
        assertEquals(listOf(2L, 4L), exhaustive.map { it.id })
        val b = SourceBreakdown.of(SourceSummary(), all, all, tiers) { false }
        assertEquals(1, b.excluded)
        assertEquals(1, b.incompatible)
        assertEquals(2, b.eligible)
        assertTrue(b.lines().any { "formato incompatible" in it })
    }

    @Test fun aSourceIsOnlyProposedWithEvidenceOrAHintAndNeverMarkedAlone() {
        val comics = SourceInfo(1, "Comics Online")
        val evidence = SourceInfo(2, "Fuente X")
        val mixed = SourceInfo(3, "Fuente Y")
        val unknown = SourceInfo(4, "Fuente Z")
        val items = listOf(ext(1, "/a")) +
            (1..5).map { ext(2, "/n$it") } +
            (1..5).map { ext(3, "/m$it") } + ext(3, "/manhwa") +
            (1..3).map { ext(4, "/u$it") }
        val format = { m: Manga ->
            when {
                m.id.endsWith("/manhwa") -> WorkFormat.MANHWA
                ExtIds.sourceId(m.id) in setOf(2L, 3L) -> WorkFormat.INCOMPATIBLE
                else -> WorkFormat.UNKNOWN
            }
        }
        val sources = listOf(comics, evidence, mixed, unknown)
        // Por el nombre (solo se pregunta) y por 5 obras incompatibles sin ninguna compatible.
        assertEquals(listOf(1L, 2L), FormatHints.suggest(items, format, sources, emptyMap(), emptySet()).map { it.id })
        // Ya decididas por el usuario o descartadas en esta sesión: no se vuelve a preguntar.
        assertEquals(listOf(2L), FormatHints.suggest(items, format, sources, mapOf(1L to SourceTier.MIXED), emptySet()).map { it.id })
        assertTrue(FormatHints.suggest(items, format, sources, emptyMap(), setOf(1L, 2L)).isEmpty())
        // Una fuente cuyo nombre lo sugiere pero tiene obras compatibles no se propone.
        val withManhwa = items + ext(1, "/manhwa")
        assertEquals(listOf(2L), FormatHints.suggest(withManhwa, format, sources, emptyMap(), emptySet()).map { it.id })
        assertFalse(FormatHints.nameSuggests("Leer Capítulo"))
        assertTrue(FormatHints.nameSuggests("NovelasLigeras"))
    }

    @Test fun adultFilterBeforeAndAfterClassification() {
        val m = ext(9, "/obra")
        // Sin comprobar: el equilibrado la muestra (difuminada), el estricto no.
        assertTrue(keep(m, null))
        assertTrue(LocalFilters.coverPending(m, null, adultNow = false))
        assertFalse(keep(m, null, strict = true))
        // Llega la clasificación +18: se oculta en los dos modos.
        assertFalse(keep(m, meta(AdultRating.YES)))
        assertFalse(keep(m, meta(AdultRating.YES), strict = true))
        // Llega "no adulto": se ve con normalidad.
        assertTrue(keep(m, meta(AdultRating.NO), strict = true))
        assertFalse(LocalFilters.coverPending(m, meta(AdultRating.NO), adultNow = false))
        // Desconocida tras preguntar a MangaDex: equilibrado la muestra (sin difuminar), estricto no.
        assertTrue(keep(m, meta(AdultRating.UNKNOWN)))
        assertFalse(LocalFilters.coverPending(m, meta(AdultRating.UNKNOWN), adultNow = false))
        assertFalse(keep(m, meta(AdultRating.UNKNOWN), strict = true))
        // Aún falta MangaDex: sigue difuminada, salvo si la comprobación no se pudo hacer.
        assertTrue(LocalFilters.coverPending(m, meta(AdultRating.UNKNOWN, md = false), adultNow = false))
        assertFalse(LocalFilters.coverPending(m, meta(AdultRating.UNKNOWN, md = false), adultNow = false, checkFailed = true))
        // Con +18 encendido: nada se difumina y las +18 se ven.
        assertTrue(keep(m, meta(AdultRating.YES), adultNow = true))
        assertFalse(LocalFilters.coverPending(m, null, adultNow = true))
    }

    @Test fun adultNeverAllowsIncompatibleFormats() {
        val comic = ext(9, "/comic", listOf("Comic"))
        assertFalse(keep(comic, null, adultNow = true))
        assertFalse(keep(ext(9, "/x"), meta(AdultRating.YES), adultNow = true, format = WorkFormat.INCOMPATIBLE))
        // Corrección manual del usuario a compatible: se respeta.
        assertTrue(keep(comic, null, adultNow = true, format = WorkFormat.MANHWA))
    }

    @Test fun koreanAdultTagsCount() {
        assertEquals(AdultRating.YES, AdultRating.of(null, listOf("Acción", "19+")))
        assertEquals(AdultRating.YES, AdultRating.of(null, listOf("R-19")))
        // Romance, ecchi, violencia o gore no son +18 por sí solos; sin etiquetas no se sabe.
        assertEquals(AdultRating.UNKNOWN, AdultRating.of(null, listOf("Romance", "Ecchi", "Gore", "Violencia")))
        assertEquals(AdultRating.UNKNOWN, AdultRating.of(null, emptyList()))
    }

    @Test fun resultsThatArriveLaterDoNotMoveWhatIsOnScreen() {
        val a = ext(1, "/a"); val b = ext(1, "/b"); val c = ext(2, "/c"); val d = ext(2, "/d")
        // Arriba del todo: se reordena por relevancia.
        assertEquals(listOf(c, a, b), com.mangamanhwa.app.ui.explore.stableOrder(listOf(a, b), listOf(c, a, b), frozen = false))
        // Ya bajó: lo que se ve no se mueve y lo nuevo va al final.
        assertEquals(listOf(a, b, c, d), com.mangamanhwa.app.ui.explore.stableOrder(listOf(a, b), listOf(c, a, d, b), frozen = true))
    }

    @Test fun aCoverStillBeingLookedUpIsNotMissing() {
        val noCover = Manga(ExtIds.of(1, "/x"), "x", null, "", null, null, null, emptyList(), emptyList())
        // Sin buscar aún o buscando: pendiente (el filtro de calidad no la oculta).
        val pending = LocalFilters.cardCover(noCover, null, null, broken = false, lookup = null)
        assertTrue(pending.pending)
        assertFalse(pending.missing)
        assertTrue(LocalFilters.cardCover(noCover, null, null, false, com.mangamanhwa.app.data.extensions.CoverLookup.LOADING).pending)
        // Encontrada en la ficha.
        assertEquals("f", LocalFilters.cardCover(noCover, null, "f", false, null).url)
        // La fuente no tiene, o la consulta falló: sin portada (distinto de "cargando").
        val none = LocalFilters.cardCover(noCover, null, null, false, com.mangamanhwa.app.data.extensions.CoverLookup.NONE)
        assertTrue(none.missing)
        assertFalse(none.pending)
        assertTrue(LocalFilters.cardCover(noCover, null, null, false, com.mangamanhwa.app.data.extensions.CoverLookup.FAILED).missing)
        // La del listado no cargó: la de MangaDex si la hay.
        val listed = ext(1, "/y")
        assertEquals("md", LocalFilters.cardCover(listed, meta(AdultRating.NO).copy(mdCover = "md"), null, broken = true, lookup = null).url)
        assertTrue(LocalFilters.cardCover(listed, null, null, broken = true, lookup = null).missing)
        // MangaDex sin portada: sin portada.
        assertTrue(LocalFilters.cardCover(noCover.copy(id = "md-1"), null, null, false, null).missing)
    }
}

package com.mangamanhwa.app.data

import com.mangamanhwa.app.data.extensions.AdultRating
import com.mangamanhwa.app.data.extensions.ExtMeta
import com.mangamanhwa.app.data.remote.GenreNames
import com.mangamanhwa.app.data.works.Availability
import com.mangamanhwa.app.ui.explore.LocalFilters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Bloque 3: disponibilidad real, clasificación +18 de tres estados y filtros en todas las fuentes. */
class Block3Test {
    /** Los siete estados de disponibilidad (8 capítulos no bastan si vas por el 100). */
    @Test fun availabilityStates() {
        assertEquals(Availability.NO_SOURCE, Availability.of(false, null, false, false, 0.0))
        assertEquals(Availability.ERROR, Availability.of(true, 50.0, true, true, 10.0))
        assertEquals(Availability.UNCHECKED, Availability.of(true, null, false, false, 10.0))
        assertEquals(Availability.NO_SPANISH, Availability.of(true, null, true, false, 0.0))
        assertEquals(Availability.INCOMPLETE, Availability.of(true, 8.0, true, false, 100.0))
        assertEquals(Availability.CONTINUE, Availability.of(true, 120.0, true, false, 100.0))
        assertEquals(Availability.UP_TO_DATE, Availability.of(true, 100.0, true, false, 100.0))
        assertTrue(Availability.INCOMPLETE.needsSource)
        assertFalse(Availability.CONTINUE.needsSource)
    }

    /** Solo clasificaciones fiables: ecchi, romance, gore o violencia no la hacen +18. */
    @Test fun adultRatingIsReliableOnly() {
        assertEquals(AdultRating.YES, AdultRating.of("erotica", emptyList()))
        assertEquals(AdultRating.YES, AdultRating.of("pornographic", emptyList()))
        assertEquals(AdultRating.YES, AdultRating.of(null, listOf("Acción", "Hentai")))
        assertEquals(AdultRating.YES, AdultRating.of("safe", listOf("Pornográfico")))
        assertEquals(AdultRating.NO, AdultRating.of("suggestive", listOf("Ecchi")))
        assertEquals(AdultRating.NO, AdultRating.of("safe", emptyList()))
        // Etiquetas de contenido sexual adulto de la propia fuente (autorizadas tras la v1.0.49).
        for (tag in listOf("Adulto", "+18", "Erótico", "Smut", "Contenido sexual")) {
            assertEquals(tag, AdultRating.YES, AdultRating.of(null, listOf("Drama", tag)))
        }
        // Ni ecchi, ni romance, ni maduro, ni violencia, ni gore, ni "Young Adult".
        assertEquals(
            AdultRating.UNKNOWN,
            AdultRating.of(null, listOf("Ecchi", "Romance", "Gore", "Violencia", "Maduro", "Mature", "Seinen", "Young Adult", "Escolar")),
        )
        assertEquals(AdultRating.UNKNOWN, AdultRating.of(null, emptyList()))
    }

    private fun ext(id: String, status: String? = null, origin: String? = null) =
        Manga("ext:7:$id", id, null, "", status, null, origin, emptyList(), emptyList())

    private fun meta(rating: Int = AdultRating.UNKNOWN, origin: String? = null, genres: List<String> = emptyList()) =
        ExtMeta(adult = false, originalLanguage = origin, genres = genres, malId = null, rating = rating, mdOrigin = origin)

    /** El +18 se aplica a las obras de extensiones: solo se ocultan las clasificadas como adultas. */
    @Test fun adultFilterHidesOnlyKnownAdultWorks() {
        fun keep(m: ExtMeta?, adultNow: Boolean) = LocalFilters.keep(ext("/a"), m, ComicKind.ALL, emptyList(), PublicationStatus.ANY, adultNow)
        assertFalse(keep(meta(AdultRating.YES), adultNow = false))
        assertTrue(keep(meta(AdultRating.YES), adultNow = true))
        assertTrue(keep(meta(AdultRating.UNKNOWN), adultNow = false))
        assertTrue(keep(meta(AdultRating.NO), adultNow = false))
        assertTrue(keep(null, adultNow = false))
    }

    /** Tipo, géneros y estado de MangaDex también filtran las extensiones con lo que se sabe de cada obra. */
    @Test fun mangaDexFiltersApplyToExtensions() {
        val action = meta(origin = "ko", genres = listOf("Accion", "Fantasy"))
        // Tipo: un manhwa no sale buscando manga; sin país conocido se muestra.
        assertFalse(LocalFilters.keep(ext("/a"), action, ComicKind.MANGA, emptyList(), PublicationStatus.ANY, false))
        assertTrue(LocalFilters.keep(ext("/a"), action, ComicKind.MANHWA, emptyList(), PublicationStatus.ANY, false))
        assertTrue(LocalFilters.keep(ext("/a"), meta(), ComicKind.MANGA, emptyList(), PublicationStatus.ANY, false))
        // Géneros (en español o en inglés, sin tildes): todos los elegidos.
        assertTrue(LocalFilters.keep(ext("/a"), action, ComicKind.ALL, listOf("Acción", "Fantasía"), PublicationStatus.ANY, false))
        assertFalse(LocalFilters.keep(ext("/a"), action, ComicKind.ALL, listOf("Acción", "Romance"), PublicationStatus.ANY, false))
        // Sin géneros conocidos no puede saberse: no sale (lo explica el aviso); sin comprobar aún, sí.
        assertFalse(LocalFilters.keep(ext("/a"), meta(), ComicKind.ALL, listOf("Acción"), PublicationStatus.ANY, false))
        assertTrue(LocalFilters.keep(ext("/a"), null, ComicKind.ALL, listOf("Acción"), PublicationStatus.ANY, false))
        // Estado: solo si la fuente lo dice.
        assertTrue(LocalFilters.keep(ext("/a", status = "Finalizado"), null, ComicKind.ALL, emptyList(), PublicationStatus.COMPLETED, false))
        assertFalse(LocalFilters.keep(ext("/a"), null, ComicKind.ALL, emptyList(), PublicationStatus.COMPLETED, false))
        // MangaDex ya viene filtrado de su servidor.
        val md = Manga("md1", "x", null, "", null, null, null, emptyList(), emptyList())
        assertTrue(LocalFilters.keep(md, null, ComicKind.ALL, listOf("Acción"), PublicationStatus.COMPLETED, false))
        assertEquals("Action", GenreNames.englishOf("Acción"))
    }

    /** Lo que no puede filtrarse en las extensiones se dice (no se quitan sin avisar). */
    @Test fun explainsWhatCannotBeFiltered() {
        assertNull(LocalFilters.note(true, ComicKind.ALL, false, PublicationStatus.ANY))
        assertNull(LocalFilters.note(false, ComicKind.MANGA, true, PublicationStatus.COMPLETED))
        assertNotNull(LocalFilters.note(true, ComicKind.ALL, true, PublicationStatus.ANY))
        assertTrue(LocalFilters.note(true, ComicKind.ALL, false, PublicationStatus.ONGOING)!!.contains("estado de publicación"))
    }

    @Test fun sourcePriorityDefaultsToMangaDexFirst() {
        assertEquals(SourcePriority.MANGADEX_FIRST, SourcePriority.from(null))
        assertEquals(SourcePriority.MANGADEX_FIRST, SourcePriority.from("NOPE"))
        assertEquals(SourcePriority.EXTENSIONS_ONLY, SourcePriority.from("EXTENSIONS_ONLY"))
    }
}

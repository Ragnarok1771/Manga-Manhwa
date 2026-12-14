package com.mangamanhwa.app.data

import com.mangamanhwa.app.data.extensions.AdultRating
import com.mangamanhwa.app.data.extensions.ExtMeta
import com.mangamanhwa.app.ui.explore.LocalFilters
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Etapa C.0 §4: selector +18 de tres modos (Excluir +18, Todos, Solo +18). */
@RunWith(RobolectricTestRunner::class)
class AdultFilterTest {
    private val settings = SettingsRepository(RuntimeEnvironment.getApplication())

    @After fun reset() {
        // Las preferencias se comparten entre pruebas: se dejan como en una instalación nueva.
        runBlocking { settings.setAdultContent(false) }
        ContentPrefs.adult.value = false
        ContentPrefs.showAdult.value = false
        ContentPrefs.onlyAdult.value = false
    }

    private fun md(id: String, rating: String?, origin: String = "ja") =
        Manga(id, id, null, "", null, null, origin, emptyList(), emptyList(), contentRating = rating)

    private fun ext(id: String) = Manga("ext:7:/$id", id, null, "", null, null, null, emptyList(), emptyList(), sourceName = "Fuente")

    private fun meta(rating: Int) = ExtMeta(false, "ko", emptyList(), null, rating, mdOrigin = "ko", mdChecked = true)

    private fun keep(m: Manga, meta: ExtMeta?, filter: AdultFilter, strict: Boolean = false) = LocalFilters.keep(
        m, meta, ComicKind.ALL, emptyList(), PublicationStatus.ANY,
        adultNow = filter != AdultFilter.EXCLUDE, strict = strict, onlyAdult = filter == AdultFilter.ONLY,
    )

    @Test fun onlyAdultShowsOnlyReliablyAdultWorks() {
        val safe = md("a", "safe")
        val erotic = md("b", "erotica")
        val unknownMd = md("c", null)
        // MangaDex: por su clasificación.
        assertTrue(keep(erotic, null, AdultFilter.ONLY))
        assertFalse(keep(safe, null, AdultFilter.ONLY))
        assertFalse(keep(unknownMd, null, AdultFilter.ONLY))
        // Extensiones: solo las comprobadas como +18; nunca las desconocidas ni las sin comprobar.
        assertTrue(keep(ext("x"), meta(AdultRating.YES), AdultFilter.ONLY))
        assertFalse(keep(ext("x"), meta(AdultRating.UNKNOWN), AdultFilter.ONLY))
        assertFalse(keep(ext("x"), meta(AdultRating.NO), AdultFilter.ONLY))
        assertFalse(keep(ext("x"), null, AdultFilter.ONLY))
    }

    @Test fun allAndExcludeKeepTheirBehaviour() {
        val erotic = md("b", "erotica")
        assertTrue(keep(erotic, null, AdultFilter.ALL))
        assertTrue(keep(ext("x"), meta(AdultRating.YES), AdultFilter.ALL))
        assertTrue(keep(ext("x"), meta(AdultRating.UNKNOWN), AdultFilter.ALL))
        // Excluir: equilibrado oculta solo las +18; estricto también las desconocidas.
        assertFalse(keep(ext("x"), meta(AdultRating.YES), AdultFilter.EXCLUDE))
        assertTrue(keep(ext("x"), meta(AdultRating.UNKNOWN), AdultFilter.EXCLUDE))
        assertFalse(keep(ext("x"), meta(AdultRating.UNKNOWN), AdultFilter.EXCLUDE, strict = true))
    }

    /** Ningún modo deja pasar formatos incompatibles (novelas, cómics occidentales). */
    @Test fun noModeAllowsIncompatibleFormats() {
        val novel = md("n", "erotica").copy(genres = listOf("Novela"))
        AdultFilter.entries.forEach { filter ->
            val kept = LocalFilters.keep(
                novel, null, ComicKind.ALL, emptyList(), PublicationStatus.ANY, adultNow = filter != AdultFilter.EXCLUDE,
                format = WorkFormat.INCOMPATIBLE, onlyAdult = filter == AdultFilter.ONLY,
            )
            assertFalse(filter.name, kept)
        }
    }

    @Test fun searchAsksMangaDexOnlyForWhatWillBeShown() = runBlocking {
        // Con los ajustes guardados (no solo los valores en memoria): la app los vuelve a leer de ahí
        // en segundo plano, y antes la prueba podía ver un valor anterior según el orden de ejecución.
        settings.setAdultContent(true)
        settings.setAdultFilter(AdultFilter.ONLY)
        assertEquals(ContentPrefs.ADULT_RATINGS, settled(ContentPrefs.ADULT_RATINGS))
        // La biblioteca y las fichas siguen pidiendo todo (no se pierde ninguna obra guardada).
        assertEquals(ContentPrefs.ALL_RATINGS, ContentPrefs.ratings())
        settings.setAdultFilter(AdultFilter.ALL)
        assertEquals(ContentPrefs.ALL_RATINGS, settled(ContentPrefs.ALL_RATINGS))
        settings.setAdultFilter(AdultFilter.EXCLUDE)
        assertEquals(ContentPrefs.SAFE_RATINGS, settled(ContentPrefs.SAFE_RATINGS))
    }

    /** Lo que pide la búsqueda una vez que la app ha aplicado los ajustes guardados (como mucho 2 s). */
    private fun settled(expected: Any): Any {
        val until = System.currentTimeMillis() + 2_000
        while (ContentPrefs.searchRatings() != expected && System.currentTimeMillis() < until) Thread.sleep(10)
        return ContentPrefs.searchRatings()
    }

    @Test fun selectorIsRememberedAndNeedsConfirmedAge() = runBlocking {
        // Sin la edad confirmada no se puede salir de «Excluir +18».
        settings.setAdultContent(false)
        settings.setAdultFilter(AdultFilter.ONLY)
        assertEquals(AdultFilter.EXCLUDE, settings.current().adultFilter)
        assertFalse(ContentPrefs.onlyAdult.value)
        settings.setAdultContent(true)
        settings.setAdultFilter(AdultFilter.ONLY)
        assertEquals(AdultFilter.ONLY, settings.current().adultFilter)
        assertTrue(ContentPrefs.onlyAdult.value && ContentPrefs.showAdult.value)
        // Quitar el permiso vuelve a «Excluir +18».
        settings.setAdultContent(false)
        assertEquals(AdultFilter.EXCLUDE, settings.current().adultFilter)
        assertFalse(ContentPrefs.showAdult.value || ContentPrefs.onlyAdult.value)
    }

    /** Quien tenía el botón +18 encendido en la versión anterior pasa a «Todos». */
    @Test fun legacyButtonMapsToAll() {
        assertEquals(AdultFilter.ALL, AdultFilter.from(null, legacyShow = true))
        assertEquals(AdultFilter.EXCLUDE, AdultFilter.from(null, legacyShow = false))
        assertEquals(AdultFilter.ONLY, AdultFilter.from("ONLY", legacyShow = false))
        assertEquals(AdultFilter.EXCLUDE, AdultFilter.from("raro", legacyShow = false))
        runBlocking {
            settings.setAdultContent(true)
            settings.setShowAdult(true)
            assertEquals(AdultFilter.ALL, settings.current().adultFilter)
            assertTrue(settings.current().showAdult)
        }
    }
}

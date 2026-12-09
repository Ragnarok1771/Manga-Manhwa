package com.mangamanhwa.app.data

import com.mangamanhwa.app.data.extensions.ExtIds
import com.mangamanhwa.app.data.extensions.ExtensionCatalog
import com.mangamanhwa.app.data.extensions.ExtensionManager
import com.mangamanhwa.app.data.extensions.ExtensionRepoClient
import com.mangamanhwa.app.data.extensions.SafeMode
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Correcciones de cierre de la etapa B: falsos "0 capítulos". Caso real (Leer Capítulo, v1.0.56): la
 * extensión no admite dos consultas a la vez de la misma obra ("getMangaUpdate must not be called
 * concurrently for same manga") y Shiori pedía la ficha y los capítulos a la vez: la segunda fallaba y la
 * ficha mostraba "no pudo leer los capítulos"; al reintentar, funcionaba.
 */
@RunWith(RobolectricTestRunner::class)
class StageBFixesTest {
    private val context = RuntimeEnvironment.getApplication()
    private val sourceId = 4242L
    private val mangaId = ExtIds.of(sourceId, "/manga/obra")

    @Before fun clean() {
        SafeMode.init(context)
        SafeMode.exit()
        context.filesDir.resolve("exts").deleteRecursively()
    }

    private fun catalog(source: CatalogueSource): ExtensionCatalog {
        val client = OkHttpClient()
        val manager = ExtensionManager(context, ExtensionRepoClient(client, Json), client).also { it.start() }
        runBlocking { withTimeout(20_000) { manager.ready.first { it } } }
        return ExtensionCatalog(manager).also { it.testSources = { id -> source.takeIf { id == sourceId } } }
    }

    private fun chapters(n: Int) = (1..n).map { i ->
        SChapter.create().apply {
            url = "/c/$i"
            name = "Capítulo $i"
        }
    }

    /** Fuente falsa: [respond] decide qué devuelve cada llamada (número de llamada empezando en 1). */
    private open class FakeSource(
        val respond: suspend (call: Int, manga: SManga, details: Boolean, chapters: Boolean) -> SMangaUpdate,
    ) : CatalogueSource {
        override val id = 4242L
        override val name = "Falsa"
        override val lang = "es"
        override val supportsLatest = false
        val calls = AtomicInteger()
        private val inFlight = ConcurrentHashMap<String, Boolean>()

        override suspend fun getPopularManga(page: Int) = MangasPage(emptyList(), false)
        override suspend fun getLatestUpdates(page: Int) = MangasPage(emptyList(), false)
        override suspend fun getSearchManga(page: Int, query: String, filters: FilterList) = MangasPage(emptyList(), false)
        override suspend fun getPageList(chapter: SChapter): List<Page> = emptyList()

        override suspend fun getMangaUpdate(manga: SManga, chapters: List<SChapter>, fetchDetails: Boolean, fetchChapters: Boolean): SMangaUpdate {
            // Igual que las extensiones nuevas (KeiSource): dos consultas a la vez de la misma obra fallan.
            check(inFlight.putIfAbsent(manga.url, true) == null) { "getMangaUpdate must not be called concurrently for same manga" }
            try {
                return respond(calls.incrementAndGet(), manga, fetchDetails, fetchChapters)
            } finally {
                inFlight.remove(manga.url)
            }
        }
    }

    private fun details(title: String) = SManga.create().apply {
        url = "/manga/obra"
        this.title = title
        description = "Sinopsis"
        initialized = true
    }

    @Test fun detailsAndChaptersAtTheSameTimeDoNotFail() = runBlocking {
        // Como Leer Capítulo: una sola página trae la ficha y los capítulos, y tarda (límite de peticiones).
        val source = FakeSource { _, _, _, _ -> delay(300); SMangaUpdate(details("Obra"), chapters(12)) }
        val catalog = catalog(source)
        val ficha = async { catalog.details(mangaId) }
        val caps = async { catalog.chapters(mangaId) }
        assertEquals("Obra", ficha.await().title)
        assertEquals(12, caps.await().size)
        // Los capítulos llegaron con la ficha: no hizo falta una segunda petición a la web.
        assertEquals(1, source.calls.get())
    }

    @Test fun aFailedFirstQueryIsRetriedOnceAndIsNotZero() = runBlocking {
        val source = FakeSource { call, _, details, _ ->
            if (call == 1) throw IllegalStateException("fallo pasajero")
            SMangaUpdate(details("Obra"), if (details) emptyList() else chapters(30))
        }
        val catalog = catalog(source)
        assertEquals(30, catalog.chapterReport(mangaId).chapters.size)
    }

    @Test fun anEmptyAnswerBeforeReadingTheFichaIsRetried() = runBlocking {
        // Hay fuentes que necesitan leer la ficha antes: la primera respuesta llega vacía.
        val source = FakeSource { call, manga, details, _ ->
            when {
                details -> SMangaUpdate(details("Obra"), emptyList())
                call == 1 -> SMangaUpdate(manga, emptyList())
                else -> SMangaUpdate(manga, chapters(7))
            }
        }
        val catalog = catalog(source)
        assertEquals(7, catalog.chapterReport(mangaId).chapters.size)
        assertEquals(3, source.calls.get())
    }

    @Test fun aTimeoutIsNotRetriedAndIsAnErrorNotZero() = runBlocking {
        val source = FakeSource { _, _, _, _ -> throw SocketTimeoutException("lenta") }
        val catalog = catalog(source)
        try {
            catalog.chapterReport(mangaId)
            fail("Un tiempo agotado no puede dar una lista (vacía o no)")
        } catch (_: IOException) {
            // Correcto: es un error, no "0 capítulos".
        }
        assertEquals(1, source.calls.get())
    }

    @Test fun retriesAreLimited() = runBlocking {
        val source = FakeSource { _, _, _, _ -> throw IllegalStateException("web cambiada") }
        val catalog = catalog(source)
        try {
            catalog.chapterReport(mangaId)
            fail("Debía fallar")
        } catch (_: IOException) {
        }
        // Capítulos, ficha y capítulos otra vez: nunca un bucle.
        assertTrue(source.calls.get() <= 3)
    }
}

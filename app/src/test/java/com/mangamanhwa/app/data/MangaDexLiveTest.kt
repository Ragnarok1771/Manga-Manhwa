package com.mangamanhwa.app.data

import com.mangamanhwa.app.data.remote.MangaDexApi
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.Assume.assumeTrue
import org.junit.Assert.assertTrue
import org.junit.Test

/** Prueba contra la API real de MangaDex. Solo se ejecuta con -DliveTests=true. */
class MangaDexLiveTest {
    private val api = MangaDexApi(
        OkHttpClient.Builder().addInterceptor {
            it.proceed(it.request().newBuilder().header("User-Agent", "MangaManhwa-tests").build())
        }.build(),
        Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true },
    )

    @Test fun searchDetailChaptersPages() = runBlocking {
        assumeTrue(System.getProperty("liveTests") == "true")
        val genres = api.getGenres()
        println("Géneros: ${genres.size} -> ${genres.take(6).map { it.name }}")
        assertTrue(genres.size > 30)

        val romance = genres.first { it.name == "Romance" }
        val page = api.searchManga("", listOf(romance.id), ComicKind.MANHWA, SortOrder.POPULAR, 0)
        println("Manhwa de romance en español: ${page.total}")
        page.items.take(5).forEach { println(" - ${it.title} | ${it.coverUrl} | ${it.genres.take(3)}") }
        assertTrue(page.items.isNotEmpty())

        val search = api.searchManga("one punch", emptyList(), ComicKind.ALL, SortOrder.POPULAR, 0)
        println("Búsqueda 'one punch': ${search.items.take(3).map { it.title }}")

        // Busca una obra con capítulos legibles en español entre las populares.
        val popular = api.searchManga("", emptyList(), ComicKind.ALL, SortOrder.LATEST, 0)
        var found: Pair<Manga, List<Chapter>>? = null
        for (candidate in popular.items) {
            val list = api.getChapters(candidate.id)
            if (list.isNotEmpty()) { found = candidate to list; break }
        }
        val (manga, chapters) = found!!
        val detail = api.getManga(manga.id)
        println("Detalle: ${detail.title} (${detail.kind}) autores=${detail.authors} genres=${detail.genres}")
        println("Sinopsis: ${detail.description.take(160)}")
        println("Capítulos ES: ${chapters.size}, último: ${chapters.first().displayName} [${chapters.first().groups}]")
        val pages = api.getPageUrls(chapters.first().id, dataSaver = true)
        println("Páginas: ${pages.size} -> ${pages.first()}")
        assertTrue(pages.isNotEmpty())
    }
}

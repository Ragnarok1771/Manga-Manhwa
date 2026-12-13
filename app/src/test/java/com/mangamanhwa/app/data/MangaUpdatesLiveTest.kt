package com.mangamanhwa.app.data

import com.mangamanhwa.app.data.calendar.PubStatus
import com.mangamanhwa.app.data.meta.CatalogMatcher
import com.mangamanhwa.app.data.meta.CatalogQuery
import com.mangamanhwa.app.data.meta.MangaUpdatesApi
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * Consulta real a la API pública de MangaUpdates (sin cuenta), con obras conocidas que no son de ninguna
 * biblioteca. Solo con -DliveTests=true; con -Dscreenshots=/carpeta deja el resultado en
 * mangaupdates-consulta-real.txt. Pocas peticiones y espaciadas, como pide su política de uso.
 */
@RunWith(RobolectricTestRunner::class)
class MangaUpdatesLiveTest {
    @Test fun publicQueries(): Unit = runBlocking {
        assumeTrue(System.getProperty("liveTests") == "true")
        val api = MangaUpdatesApi(OkHttpClient(), Json { ignoreUnknownKeys = true })
        val queries = listOf(
            CatalogQuery(listOf("One Piece"), WorkFormat.MANGA, listOf("ODA Eiichiro")),
            CatalogQuery(listOf("Solo Leveling"), WorkFormat.MANHWA, emptyList()),
            CatalogQuery(listOf("Omniscient Reader"), WorkFormat.MANHWA, emptyList()),
            CatalogQuery(listOf("Omniscient Reader's Viewpoint"), WorkFormat.INCOMPATIBLE, emptyList()),
        )
        val out = StringBuilder("Consulta real a api.mangaupdates.com (${java.time.LocalDate.now()}), sin cuenta\n")
        for (q in queries) {
            val hits = api.search(q.titles.first())
            val pick = CatalogMatcher.pick(q, hits)
            out.append("\n• Búsqueda «${q.titles.first()}» (formato esperado: ${q.format}): ${hits.size} resultados\n")
            hits.take(5).forEach { out.append("    - ${it.id} | ${it.title} | ${it.type} | ${it.year}\n") }
            out.append("  Elegida: ${pick.hit?.let { "${it.id} ${it.title} (${it.type})" } ?: "ninguna"} — ${pick.note}\n")
            val series = pick.hit?.let { api.series(it.id) } ?: continue
            val verdict = CatalogMatcher.verify(q, series)
            out.append("  Ficha: tipo ${series.type}, año ${series.year}, autores ${series.authors}\n")
            out.append("  Estado (texto): ${series.statusText?.lineSequence()?.firstOrNull()}\n")
            out.append("  Estado (Shiori): ${PubStatus.fromMangaUpdates(series.statusText)}; capítulos de la obra original: ${PubStatus.mangaUpdatesChapters(series.statusText)}\n")
            out.append("  Identidad: ${verdict.identity} — ${verdict.note}\n")
            out.append("  Relaciones: ${series.related.take(3)}\n")
        }
        println(out)
        System.getProperty("screenshots")?.let { File(it, "mangaupdates-consulta-real.txt").writeText(out.toString()) }
    }
}

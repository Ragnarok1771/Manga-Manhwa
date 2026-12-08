package com.mangamanhwa.app.data

import com.mangamanhwa.app.data.extensions.ChapterReport
import com.mangamanhwa.app.data.extensions.chapterNumberOf
import com.mangamanhwa.app.data.remote.MangaDexApi
import com.mangamanhwa.app.data.works.Availability
import com.mangamanhwa.app.data.works.TitleQueries
import eu.kanade.tachiyomi.source.model.SChapter
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Discrepancia de capítulos (I Killed the Main Player: «la fuente llega al 9» y otra app ve 141):
 * lo que devuelve una fuente debe llegar entero a la ficha. Listados largos, paginados, decimales y
 * varias ediciones del mismo capítulo, con fuentes simuladas.
 */
@RunWith(RobolectricTestRunner::class)
class ChapterSourcesTest {
    private fun chapter(name: String, url: String = "/c/$name", number: Float = -1f, group: String? = null) =
        SChapter.create().apply {
            this.url = url
            this.name = name
            chapter_number = number
            scanlator = group
        }

    private fun report(list: List<SChapter>, title: String? = null) = ChapterReport.of(list, 5L, "ext:5:/m", "es", title)

    @Test fun longListArrivesWhole() {
        // 141 capítulos sin número de la fuente (como muchas webs): el número sale del nombre.
        val list = (141 downTo 1).map { chapter("Capítulo $it") }
        val r = report(list)
        assertEquals(141, r.raw)
        assertEquals(141, r.chapters.size)
        assertEquals(141, r.distinctNumbers)
        assertEquals(1.0, r.min)
        assertEquals(141.0, r.max)
        // Con 141 capítulos y progreso 140 la ficha dice "disponible para continuar", no "incompleta".
        assertEquals(Availability.CONTINUE, Availability.of(true, r.max, true, false, 140.0))
    }

    @Test fun decimalsKeepTheirValue() {
        val r = report(listOf(chapter("Cap 12.1", number = 12.1f), chapter("Capítulo 12,5"), chapter("Capítulo 13")))
        // 12.1f como Float daba 12.100000381469727.
        assertEquals(listOf("12.1", "12.5", "13"), r.chapters.map { it.number })
        assertEquals(13.0, r.max)
    }

    @Test fun editionsAndRepeatsAreCountedApart() {
        val list = listOf(
            chapter("Capítulo 10", url = "/a/10", group = "Grupo A"),
            chapter("Capítulo 10", url = "/b/10", group = "Grupo B"), // otra traducción: se conserva
            chapter("Capítulo 10", url = "/a/10", group = "Grupo A"), // la misma dirección dos veces
            chapter("Capítulo 11", url = "/a/11"),
        )
        val r = report(list)
        assertEquals(4, r.raw)
        assertEquals(3, r.chapters.size)
        assertEquals(1, r.repeated)
        assertEquals(2, r.distinctNumbers)
    }

    @Test fun volumesSeasonsAndTitlesAreNotChapterNumbers() {
        assertEquals(15.0, chapterNumberOf("Vol. 2 Capítulo 15"))
        assertEquals(15.0, chapterNumberOf("Tomo 3 - 15"))
        assertEquals(7.0, chapterNumberOf("Temporada 2 - 7"))
        assertEquals(141.0, chapterNumberOf("Solo Leveling 2 - 141", "Solo Leveling 2"))
        assertEquals(141.0, chapterNumberOf("141"))
        assertEquals(3.0, chapterNumberOf("Episodio 3: El regreso"))
        assertNull(chapterNumberOf("Prólogo"))
        // El capítulo 86 de la obra «86»: no se pierde al quitar el título.
        assertEquals(86.0, chapterNumberOf("Capítulo 86", "86"))
        assertEquals(86.0, chapterNumberOf("86", "86"))
        assertEquals(5.0, chapterNumberOf("86 - 5", "86"))
        // Con el título de la obra en el nombre, el listado entero queda bien numerado.
        val r = report((1..50).map { chapter("86 Eighty Six $it") }, "86 Eighty Six")
        assertEquals(1.0, r.min)
        assertEquals(50.0, r.max)
        assertEquals(50, r.distinctNumbers)
    }

    @Test fun mangaDexFeedIsReadPageByPage() = runBlocking {
        // 1141 capítulos en tres páginas de 500 como máximo. Mientras se pagina se publica uno, así que
        // la segunda página repite el último de la primera (el total pasa a 1142); el 7 es externo.
        val total = 1142
        val pages = HashSet<Int>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val url = chain.request().url
            val offset = url.queryParameter("offset")!!.toInt()
            val limit = url.queryParameter("limit")!!.toInt()
            pages += offset
            val numbers = if (offset == 0) (1..limit).toList() else (offset..minOf(offset + limit - 1, 1141)).toList()
            val items = numbers.joinToString(",") { n ->
                val external = if (n == 7) "\"https://web.oficial\"" else "null"
                """{"id":"c$n","attributes":{"chapter":"$n","translatedLanguage":"es-la","pages":${if (n == 7) 0 else 20},"externalUrl":$external}}"""
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"data":[$items],"limit":$limit,"offset":$offset,"total":$total}""".toResponseBody("application/json".toMediaType()))
                .build()
        }.build()
        val chapters = MangaDexApi(client, Json { ignoreUnknownKeys = true }).getChapters("md")
        assertEquals(setOf(0, 500, 1000), pages)
        assertEquals(1140, chapters.size) // 1141 sin el repetido y sin el externo (7)
        assertEquals(1141.0, chapters.first().numberValue)
        assertTrue(chapters.none { it.number == "7" })
    }

    @Test fun searchTriesTitlesWithoutSigns() {
        assertEquals(
            listOf("The Esper's Game", "The Espers Game"),
            TitleQueries.variants("The Esper's Game"),
        )
        assertEquals(listOf("Campo de Batalla Superhumano"), TitleQueries.variants("Campo de Batalla Superhumano"))
    }
}

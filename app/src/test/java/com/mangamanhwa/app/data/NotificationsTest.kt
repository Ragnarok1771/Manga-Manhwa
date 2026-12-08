package com.mangamanhwa.app.data

import androidx.room.Room
import com.mangamanhwa.app.data.extensions.ExtensionCatalog
import com.mangamanhwa.app.data.extensions.ExtensionManager
import com.mangamanhwa.app.data.extensions.ExtensionRepoClient
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.data.remote.MangaDexApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Avisos de capítulos nuevos (16.2): uno por obra de Shiori y por novedad real. El mismo capítulo en
 * dos traducciones no avisa dos veces, cambiar de fuente no avisa de los capítulos de la nueva, y un
 * aviso no impide los siguientes.
 */
@RunWith(RobolectricTestRunner::class)
class NotificationsTest {
    private val context = RuntimeEnvironment.getApplication()
    private val json = Json { ignoreUnknownKeys = true }
    private lateinit var db: AppDatabase
    private lateinit var repository: MangaRepository

    /** Capítulos en español de cada obra de MangaDex: número → grupos que lo tradujeron. */
    private val feeds = HashMap<String, List<Pair<Int, String>>>()

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val url = chain.request().url
        val id = url.pathSegments.getOrNull(1).orEmpty()
        val items = feeds[id].orEmpty().joinToString(",") { (n, group) ->
            """{"id":"$id-$n-$group","attributes":{"chapter":"$n","translatedLanguage":"es-la","pages":20,"readableAt":"2030-01-0${(n % 9) + 1}T00:00:00+00:00"}}"""
        }
        val body = if (url.pathSegments.lastOrNull() == "feed") """{"data":[$items],"total":${feeds[id].orEmpty().size}}""" else "{}"
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }.build()

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val manager = ExtensionManager(context, ExtensionRepoClient(client, json), client).also { it.start() }
        runBlocking { withTimeout(20_000) { manager.ready.first { it } } }
        repository = MangaRepository(MangaDexApi(client, json), db, ExtensionCatalog(manager))
    }

    @After fun tearDown() = db.close()

    @Test fun oneNoticePerNewChapterAndNoneAfterSwitchingSource() = runBlocking {
        val workId = repository.works.ensure("md-a", "Mago Infinito")
        db.libraryDao().upsert(LibraryEntity(workId, "Mago Infinito", null, "ko", ReadingStatus.READING.name, 1, 1, sourceId = "md-a"))
        feeds["md-a"] = (1..10).map { it to "g1" }

        // La primera revisión solo fija el punto de partida.
        assertEquals(emptyList<NewChapters>(), repository.checkUpdates())

        // El capítulo 11 en dos traducciones: un solo aviso, de un capítulo, para la obra de Shiori.
        feeds["md-a"] = feeds["md-a"]!! + listOf(11 to "g1", 11 to "g2")
        val first = repository.checkUpdates()
        assertEquals(listOf(workId), first.map { it.mangaId })
        assertEquals(1, first.single().count)

        // Sin novedades: no se repite.
        assertEquals(emptyList<NewChapters>(), repository.checkUpdates())

        // Otro capítulo: avisa otra vez (un aviso no impide los siguientes).
        feeds["md-a"] = feeds["md-a"]!! + listOf(12 to "g1")
        assertEquals(1, repository.checkUpdates().size)

        // Se pasa a otra fuente con más capítulos: sus capítulos no son "nuevos" ni avisan.
        feeds["md-b"] = (1..14).map { it to "g3" }
        val to = Manga("md-b", "Mago Infinito", null, "", null, null, "ko", emptyList(), emptyList())
        repository.moveToSource(workId, to)
        assertEquals(emptyList<NewChapters>(), repository.checkUpdates())
        assertEquals(0, db.libraryDao().get(workId)!!.newCount)

        // Y un capítulo nuevo de verdad en la nueva fuente sí avisa, con la misma identidad.
        feeds["md-b"] = feeds["md-b"]!! + listOf(15 to "g3")
        val later = repository.checkUpdates()
        assertEquals(listOf(workId), later.map { it.mangaId })
        assertEquals(1, later.single().count)
    }
}

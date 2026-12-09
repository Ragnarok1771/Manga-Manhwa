package com.mangamanhwa.app.data

import androidx.room.Room
import com.mangamanhwa.app.data.extensions.ExtensionCatalog
import com.mangamanhwa.app.data.extensions.ExtensionManager
import com.mangamanhwa.app.data.extensions.ExtensionRepoClient
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.local.ChapterProgressEntity
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.data.remote.MangaDexApi
import com.mangamanhwa.app.data.works.CoverageState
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Etapa C.2 con la base de datos: los avisos no avisan como capítulos nuevos ni suben "hasta dónde
 * vas", lo guardado antes no cambia, y lo comprobado de cada fuente se guarda con su fecha.
 */
@RunWith(RobolectricTestRunner::class)
class ChapterKindsRepoTest {
    private val context = RuntimeEnvironment.getApplication()
    private val json = Json { ignoreUnknownKeys = true }
    private lateinit var db: AppDatabase
    private lateinit var repository: MangaRepository

    /** Capítulos de cada obra de MangaDex: número → título (null = sin título). */
    private val feeds = HashMap<String, List<Pair<Int, String?>>>()

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val url = chain.request().url
        val id = url.pathSegments.getOrNull(1).orEmpty()
        val items = feeds[id].orEmpty().joinToString(",") { (n, title) ->
            val t = title?.let { ""","title":"$it"""" } ?: ""
            """{"id":"$id-$n","attributes":{"chapter":"$n"$t,"translatedLanguage":"es","pages":20,"readableAt":"2030-01-0${(n % 9) + 1}T00:00:00+00:00"}}"""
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

    @Test fun noticesDoNotNotifyNorBecomeTheLatestChapter() = runBlocking {
        val workId = repository.works.ensure("md-a", "Obra")
        db.libraryDao().upsert(LibraryEntity(workId, "Obra", null, "ko", ReadingStatus.READING.name, 1, 1, sourceId = "md-a"))
        feeds["md-a"] = (1..10).map { it to null }
        repository.checkUpdates()
        // Sale un aviso con número: no es un capítulo nuevo ni el último.
        feeds["md-a"] = feeds["md-a"]!! + (11 to "Aviso: hiatus")
        assertEquals(emptyList<NewChapters>(), repository.checkUpdates())
        assertEquals(10.0, db.libraryDao().get(workId)!!.latestChapter)
        // Y el capítulo de verdad avisa (un aviso no bloquea los siguientes).
        feeds["md-a"] = feeds["md-a"]!! + (12 to null)
        assertEquals(1, repository.checkUpdates().single().count)
        assertEquals(12.0, db.libraryDao().get(workId)!!.latestChapter)
    }

    @Test fun readingANoticeDoesNotCountAsReadButOldProgressStays() = runBlocking {
        val manga = Manga("md-a", "Obra", null, "", null, null, "ko", emptyList(), emptyList())
        val notice = Chapter("n-50", "md-a", "50", null, "Aviso", "es", emptyList(), 2, null)
        val real = Chapter("c-4", "md-a", "4", null, null, "es", emptyList(), 20, null)
        repository.saveProgress(real, 19, 20, manga)
        repository.saveProgress(notice, 1, 2, manga)
        val workId = repository.works.workIdOf("md-a")!!
        // Se puede abrir y se recuerda la posición, pero no sube "hasta dónde vas" ni las estadísticas.
        assertTrue(db.progressDao().get("n-50")!!.completed)
        assertNull(db.progressDao().get("n-50")!!.chapterNumber)
        assertEquals(4.0, repository.readUpTo(workId), 0.0)
        assertNull(db.statsDao().getRead("n-50"))
        // Lo guardado antes (aunque fuera un aviso) no se cambia: no es retroactivo.
        db.progressDao().upsert(ChapterProgressEntity("old-notice", workId, "60", 1, 2, completed = true, updatedAt = 1, sourceId = "md-a"))
        repository.saveProgress(real, 19, 20, manga)
        assertEquals("60", db.progressDao().get("old-notice")!!.chapterNumber)
    }

    @Test fun coverageIsCheckedOnceAndStoredWithItsDate() = runBlocking {
        feeds["md-b"] = (1..30).map { it to null } + (31 to "Anuncio")
        val manga = Manga("md-b", "Obra", null, "", null, null, "ko", emptyList(), emptyList())
        val state = repository.checkCoverage(manga) as CoverageState.Counted
        assertEquals(30, state.coverage.narrative)
        assertEquals(1, state.coverage.excluded)
        val stored = db.providerCoverageDao().get(listOf("md-b")).single()
        assertEquals(30, stored.narrative)
        assertTrue(stored.checkedAt > 0)
        // Otra consulta usa lo guardado (sin red): aunque la fuente cambie, sigue igual hasta actualizar.
        feeds["md-b"] = (1..40).map { it to null }
        assertEquals(30, (repository.checkCoverage(manga) as CoverageState.Counted).coverage.narrative)
        assertEquals(40, (repository.checkCoverage(manga, force = true) as CoverageState.Counted).coverage.narrative)
    }
}

package com.mangamanhwa.app.data

import androidx.room.Room
import com.mangamanhwa.app.data.extensions.ExtensionCatalog
import com.mangamanhwa.app.data.extensions.ExtensionManager
import com.mangamanhwa.app.data.extensions.ExtensionRepoClient
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.data.remote.MangaDexApi
import kotlinx.coroutines.async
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Etapa B.1 §3: la actualización manual de la Biblioteca siempre termina (éxito, fallo, cancelación o
 * tiempo agotado), no repite peticiones si ya hay una en marcha y conserva los datos personales.
 */
@RunWith(RobolectricTestRunner::class)
class LibraryUpdateTest {
    private val context = RuntimeEnvironment.getApplication()
    private val json = Json { ignoreUnknownKeys = true }
    private lateinit var db: AppDatabase
    private lateinit var repository: MangaRepository

    /** Cuánto tarda (bloqueando, como una red colgada) cada obra en responder. */
    private val delays = ConcurrentHashMap<String, Long>()
    private val requests = AtomicInteger()

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val url = chain.request().url
        val id = url.pathSegments.getOrNull(1).orEmpty()
        requests.incrementAndGet()
        delays[id]?.let { Thread.sleep(it) }
        val items = (1..3).joinToString(",") { n ->
            """{"id":"$id-$n","attributes":{"chapter":"$n","translatedLanguage":"es","pages":20}}"""
        }
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body("""{"data":[$items],"total":3}""".toResponseBody("application/json".toMediaType())).build()
    }.build()

    private var perWork = 0L
    private var total = 0L

    @Before fun setUp() {
        perWork = LibraryUpdate.perWorkMs
        total = LibraryUpdate.totalMs
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val manager = ExtensionManager(context, ExtensionRepoClient(client, json), client).also { it.start() }
        runBlocking { withTimeout(20_000) { manager.ready.first { it } } }
        repository = MangaRepository(MangaDexApi(client, json), db, ExtensionCatalog(manager))
    }

    @After fun tearDown() {
        LibraryUpdate.perWorkMs = perWork
        LibraryUpdate.totalMs = total
        db.close()
    }

    private suspend fun add(vararg refs: String): List<String> = refs.map { ref ->
        val workId = repository.works.ensure(ref, "Obra $ref")
        db.libraryDao().upsert(LibraryEntity(workId, "Obra $ref", null, "ko", ReadingStatus.PAUSED.name, 1, 1, sourceId = ref))
        workId
    }

    @Test fun aSourceThatHangsDoesNotKeepTheUpdateRunning() = runBlocking {
        LibraryUpdate.perWorkMs = 500
        add("md-a", "md-b", "md-c")
        delays["md-b"] = 4_000
        val started = System.currentTimeMillis()
        val result = repository.updateLibrary()
        assertTrue("tardó ${System.currentTimeMillis() - started} ms", System.currentTimeMillis() - started < 3_500)
        assertEquals(3, result.total)
        assertEquals(3, result.checked)
        assertEquals(1, result.failed)
        assertEquals(0, result.pending)
        // El indicador se quita al terminar.
        assertNull(repository.updateProgress.value)
        assertTrue(result.message, result.message.contains("1 obra no respondió"))
    }

    @Test fun overlappingRequestsShareOneUpdate() = runBlocking {
        add("md-a", "md-b")
        delays["md-a"] = 300
        val first = async(kotlinx.coroutines.Dispatchers.IO) { repository.updateLibrary() }
        withTimeout(5_000) { repository.updateProgress.first { it != null } }
        // Inicio, Calendario o el aviso en segundo plano piden lo mismo mientras tanto: se espera a la misma.
        val second = async(kotlinx.coroutines.Dispatchers.IO) { repository.checkUpdates() }
        first.await()
        second.await()
        assertEquals(2, requests.get())
    }

    @Test fun cancellingStopsAndResetsTheIndicator() = runBlocking {
        val ids = add(*(1..8).map { "md-$it" }.toTypedArray())
        ids.forEach { db.libraryDao().get(it) }
        (1..8).forEach { delays["md-$it"] = 200 }
        val run = async(kotlinx.coroutines.Dispatchers.IO) { repository.updateLibrary() }
        withTimeout(10_000) { repository.updateProgress.first { (it?.done ?: 0) >= 1 } }
        repository.cancelLibraryUpdate()
        val result = run.await()
        assertTrue(result.cancelled)
        assertTrue(result.pending > 0)
        assertNull(repository.updateProgress.value)
        assertTrue(result.message.startsWith("Búsqueda cancelada"))
    }

    @Test fun totalTimeLimitEndsTheUpdate() = runBlocking {
        LibraryUpdate.totalMs = 600
        add(*(1..6).map { "md-$it" }.toTypedArray())
        (1..6).forEach { delays["md-$it"] = 250 }
        val result = repository.updateLibrary()
        assertTrue(result.timedOut)
        assertTrue(result.pending > 0)
        assertNull(repository.updateProgress.value)
    }

    @Test fun updateKeepsStatusAndCountsChapters() = runBlocking {
        val (workId) = add("md-a")
        repository.updateLibrary()
        val entry = db.libraryDao().get(workId)!!
        assertEquals(ReadingStatus.PAUSED.name, entry.status)
        assertEquals(3.0, entry.latestChapter!!, 0.0)
        assertTrue(entry.lastCheckedAt > 0)
    }

    @Test fun emptyLibraryFinishesAtOnce() = runBlocking {
        val result = repository.updateLibrary()
        assertEquals(0, result.total)
        assertEquals("No hay obras con fuente que revisar.", result.message)
        assertNull(repository.updateProgress.value)
    }

    /** Sin conexión (también desde Inicio o Calendario): no se pregunta a nadie ni se marca ningún error. */
    @Test fun offlineKeepsStoredData() = runBlocking {
        val (workId) = add("md-a")
        val before = db.libraryDao().get(workId)!!
        repository.isOnline = { false }
        val result = repository.updateLibrary()
        assertTrue(result.offline)
        assertEquals("Sin conexión: se conservan los datos guardados.", result.message)
        assertEquals(before, db.libraryDao().get(workId))
        assertNull(repository.updateProgress.value)
    }
}

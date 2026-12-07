package com.mangamanhwa.app.data

import android.content.Context
import androidx.room.Room
import com.mangamanhwa.app.data.extensions.ExtensionCatalog
import com.mangamanhwa.app.data.extensions.ExtensionManager
import com.mangamanhwa.app.data.extensions.ExtensionRepoClient
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.local.ChapterProgressEntity
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.data.mal.MalClient
import com.mangamanhwa.app.data.mal.MalLinkEntity
import com.mangamanhwa.app.data.mal.MalStatus
import com.mangamanhwa.app.data.mal.MalSync
import com.mangamanhwa.app.data.remote.MangaDexApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.Collections

/** Sincronización con MyAnimeList contra un servidor simulado (sin internet). */
@RunWith(RobolectricTestRunner::class)
class MalSyncTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val json = Json { ignoreUnknownKeys = true }
    private lateinit var db: AppDatabase

    /** Lo que se envió a MyAnimeList: "100 status=reading&num_chapters_read=3". */
    private val patches = Collections.synchronizedList(mutableListOf<String>())
    private var myList = """{"data":[]}"""
    private var searchResult = """{"data":[]}"""

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val url = request.url
        val body = when {
            request.method == "PATCH" -> {
                val form = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
                patches += "${url.pathSegments[2]} $form"
                "{}"
            }
            url.encodedPath.endsWith("/users/@me/mangalist") -> myList
            url.encodedPath.endsWith("/v2/manga") -> searchResult
            else -> return@addInterceptor Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(503).message("No").body("".toResponseBody()).build()
        }
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }.build()

    private lateinit var repository: MangaRepository
    private lateinit var sync: MalSync

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        // Cuenta "conectada" con una llave que aún no caduca.
        context.getSharedPreferences(MalClient.PREFS, Context.MODE_PRIVATE).edit()
            .putString("access", "a").putString("refresh", "r").putString("user", "lector")
            .putLong("expires", System.currentTimeMillis() + 3_600_000).commit()
        val extensions = ExtensionCatalog(ExtensionManager(context, ExtensionRepoClient(client, json), client))
        repository = MangaRepository(MangaDexApi(client, json), db, extensions)
        sync = MalSync(context, MalClient(context, client), db, repository, CoroutineScope(Dispatchers.Unconfined))
    }

    @After fun tearDown() {
        db.close()
        context.getSharedPreferences(MalClient.PREFS, Context.MODE_PRIVATE).edit().clear().commit()
    }

    private suspend fun addToLibrary(id: String, title: String, status: ReadingStatus, updatedAt: Long) {
        db.libraryDao().upsert(LibraryEntity(id, title, null, "ko", status.name, 1, updatedAt))
    }

    private suspend fun completed(mangaId: String, vararg numbers: String) {
        db.progressDao().upsertAll(
            numbers.map { ChapterProgressEntity("$mangaId-$it", mangaId, it, 9, 10, true, 1) },
        )
    }

    private fun chapters(mangaId: String, count: Int) = (1..count).map {
        Chapter(id = "$mangaId-$it", mangaId = mangaId, number = "$it", title = null, volume = null, language = "es", pages = 10, publishedAt = null, groups = emptyList())
    }

    @Test fun statusesMapBothWays() {
        ReadingStatus.entries.forEach { assertEquals(it, MalStatus.fromMal(MalStatus.toMal(it))) }
        assertEquals("on_hold", MalStatus.toMal(ReadingStatus.PAUSED))
        assertEquals("plan_to_read", MalStatus.toMal(ReadingStatus.PLANNED))
    }

    /**
     * Quién gana el estado: el lado que cambió desde la última vez. Una obra con capítulo nuevo cambia
     * su fecha en Shiori, pero eso no debe tapar un cambio hecho en MyAnimeList.
     */
    @Test fun picksTheSideThatChanged() {
        val link = MalLinkEntity("m", 1, "Obra", 0, 0, syncedStatus = ReadingStatus.READING.name)
        val r = ReadingStatus.READING
        val c = ReadingStatus.COMPLETED
        val p = ReadingStatus.PAUSED
        // Solo cambió MyAnimeList (aunque Shiori tenga fecha más reciente por un capítulo nuevo).
        assertTrue(MalSync.pickRemote(link, local = r, remote = c, localUpdatedAt = 900, remoteUpdatedAt = 100))
        // Solo cambió Shiori.
        assertEquals(false, MalSync.pickRemote(link, local = p, remote = r, localUpdatedAt = 100, remoteUpdatedAt = 900))
        // Cambiaron los dos: el más reciente.
        assertTrue(MalSync.pickRemote(link, local = p, remote = c, localUpdatedAt = 100, remoteUpdatedAt = 900))
        assertEquals(false, MalSync.pickRemote(link, local = p, remote = c, localUpdatedAt = 900, remoteUpdatedAt = 100))
        // Cambios de Shiori sin enviar (sin internet): ganan si los dos cambiaron.
        assertEquals(false, MalSync.pickRemote(link.copy(dirty = true), local = p, remote = c, localUpdatedAt = 100, remoteUpdatedAt = 900))
    }

    /** Lo leído en Shiori (el capítulo 3.5 cuenta como 3) se envía si MyAnimeList no lo tiene. */
    @Test fun sendsShioriProgress() = runBlocking {
        addToLibrary("m1", "Obra", ReadingStatus.READING, System.currentTimeMillis())
        completed("m1", "1", "2", "3.5")
        db.malLinkDao().upsert(MalLinkEntity("m1", 100, "Obra", 0, System.currentTimeMillis()))
        assertEquals(1, sync.syncAll())
        assertEquals(listOf("100 status=reading&num_chapters_read=3"), patches.toList())
        assertEquals(3, db.malLinkDao().get("m1")!!.malChaptersRead)
        // La segunda vez ya está al día: no se envía nada.
        myList = """{"data":[{"node":{"id":100,"title":"Obra"},"list_status":{"status":"reading","num_chapters_read":3,"updated_at":"2000-01-01T00:00:00+00:00"}}]}"""
        patches.clear()
        assertEquals(0, sync.syncAll())
        assertTrue(patches.isEmpty())
    }

    /**
     * Cambiada más tarde en MyAnimeList: el estado pasa a Shiori y sus capítulos leídos se marcan al
     * abrir la ficha. Un capítulo desmarcado a mano después no se vuelve a marcar solo.
     */
    @Test fun appliesNewerMalChanges() = runBlocking {
        addToLibrary("m2", "Otra", ReadingStatus.PAUSED, 1)
        db.malLinkDao().upsert(MalLinkEntity("m2", 200, "Otra", 0, 1))
        myList = """{"data":[{"node":{"id":200,"title":"Otra"},"list_status":{"status":"completed","num_chapters_read":20,"updated_at":"2030-01-01T00:00:00+00:00"}}]}"""
        assertEquals(1, sync.syncAll())
        assertTrue(patches.isEmpty())
        assertEquals(ReadingStatus.COMPLETED.name, db.libraryDao().get("m2")!!.status)

        val list = chapters("m2", 25)
        sync.applyProgress("m2", list)
        val read = db.progressDao().completedFor("m2").map { it.chapterNumber!!.toInt() }.sorted()
        assertEquals((1..20).toList(), read)

        repository.setChaptersRead(listOf(list[4]), read = false)
        sync.applyProgress("m2", list)
        assertEquals(19, db.progressDao().completedFor("m2").size)
    }

    /** Sin vínculo: se busca por título y vale el título en inglés que da MyAnimeList. */
    @Test fun linksByAlternativeTitle() = runBlocking {
        addToLibrary("ext:1:x", "My Bias Gets on the Last Train", ReadingStatus.PLANNED, System.currentTimeMillis())
        searchResult = """{"data":[{"node":{"id":300,"title":"Oshi ga Shuuden ni Noru","alternative_titles":{"en":"My bias gets on the last train","synonyms":[]}}}]}"""
        sync.syncAll()
        val link = db.malLinkDao().get("ext:1:x")!!
        assertEquals(300, link.malId)
        assertEquals(listOf("300 status=plan_to_read"), patches.toList())
    }

    /** Si no se encuentra, queda apuntado para no buscarla en cada sincronización. */
    @Test fun remembersNotFound() = runBlocking {
        addToLibrary("ext:1:y", "Obra rarísima", ReadingStatus.READING, System.currentTimeMillis())
        sync.syncAll()
        assertEquals(0, db.malLinkDao().get("ext:1:y")!!.malId)
        searchResult = """{"data":[{"node":{"id":9,"title":"Obra rarísima"}}]}"""
        sync.syncAll()
        assertEquals(0, db.malLinkDao().get("ext:1:y")!!.malId)
        assertTrue(patches.isEmpty())
    }
}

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
import com.mangamanhwa.app.data.mal.ReadingProviders
import com.mangamanhwa.app.data.extensions.SourceInfo
import com.mangamanhwa.app.data.remote.MangaDexApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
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

    /** La cuenta conectada según MyAnimeList (users/@me). */
    private var me = """{"id":1,"name":"lector"}"""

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
            url.encodedPath.endsWith("/users/@me") -> me
            url.encodedPath.endsWith("/v2/manga") -> searchResult
            else -> return@addInterceptor Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(503).message("No").body("".toResponseBody()).build()
        }
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }.build()

    private lateinit var repository: MangaRepository
    private lateinit var sync: MalSync

    /** Otra sincronización igual, pero con proveedores de lectura simulados (MangaDex y una extensión). */
    private lateinit var importer: MalSync
    private lateinit var providers: FakeProviders

    /** MangaDex y una extensión ("Fuente", id 7) de mentira: qué devuelve cada búsqueda y cada obra. */
    private class FakeProviders : ReadingProviders {
        val mangaDex = HashMap<String, List<Manga>>()
        val readable = HashMap<String, Boolean>()
        val extension = HashMap<String, List<Manga>>()
        val details = HashMap<String, Manga>()
        val chapters = HashMap<String, List<Chapter>>()

        override suspend fun mangaDexSearch(title: String) = mangaDex[title].orEmpty()
        override suspend fun mangaDexReadable(ids: List<String>) = ids.mapNotNull { id -> readable[id]?.let { id to it } }.toMap()
        override suspend fun mangaDexLookup(titles: List<String>): MdLookup? = null
        override suspend fun extensionSources() = listOf(SourceInfo(7, "Fuente"))
        override suspend fun searchSources(sources: List<SourceInfo>, query: String) =
            sources.map { it to extension[query].orEmpty() }
        override suspend fun details(manga: Manga) = details[manga.id] ?: manga
        override suspend fun chapters(manga: Manga) = chapters[manga.id]
    }

    private fun work(id: String, title: String, malId: Int? = null, authors: List<String> = emptyList()) =
        Manga(id, title, null, "", null, null, null, emptyList(), authors, malId = malId)

    /** Una obra de la lista de MyAnimeList en el formato de su API. */
    private fun malItem(id: Int, title: String, status: String, read: Int, score: Int = 0, type: String = "manhwa", authors: String = "") =
        "{\"node\":{\"id\":$id,\"title\":\"$title\",\"media_type\":\"$type\",\"authors\":[$authors]}," +
            "\"list_status\":{\"status\":\"$status\",\"num_chapters_read\":$read,\"score\":$score,\"updated_at\":\"2030-01-01T00:00:00+00:00\"}}"

    private fun malList(vararg items: String) = "{\"data\":[${items.joinToString(",")}]}"

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        // Cuenta "conectada" con una llave que aún no caduca.
        context.getSharedPreferences(MalClient.PREFS, Context.MODE_PRIVATE).edit()
            .putString("access", "a").putString("refresh", "r").putString("user", "lector")
            .putLong("expires", System.currentTimeMillis() + 3_600_000).commit()
        // Gestor de extensiones arrancado (sin ninguna instalada), como al abrir la app.
        val manager = ExtensionManager(context, ExtensionRepoClient(client, json), client).also { it.start() }
        runBlocking { withTimeout(20_000) { manager.ready.first { it } } }
        val extensions = ExtensionCatalog(manager)
        repository = MangaRepository(MangaDexApi(client, json), db, extensions)
        sync = MalSync(context, MalClient(context, client, FakeTokenCipher()), db, repository, CoroutineScope(Dispatchers.Unconfined), spacingMs = 0)
        providers = FakeProviders()
        importer = MalSync(context, MalClient(context, client, FakeTokenCipher()), db, repository, CoroutineScope(Dispatchers.Unconfined), providers, spacingMs = 0)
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

    /** Los géneros que ponen las fuentes en español marcan la obra como +18. */
    @Test fun detectsAdultGenres() {
        val adult = com.mangamanhwa.app.data.extensions.isAdultGenres(listOf("Acción", "Ecchi"))
        assertTrue(adult)
        assertTrue(com.mangamanhwa.app.data.extensions.isAdultGenres(listOf("Contenido Erótico")))
        assertTrue(com.mangamanhwa.app.data.extensions.isAdultGenres(listOf("+18")))
        assertTrue(com.mangamanhwa.app.data.extensions.isAdultGenres(listOf("Adulto")))
        assertEquals(false, com.mangamanhwa.app.data.extensions.isAdultGenres(listOf("Acción", "Romance", "Young Adult", "Drama")))
        assertEquals(false, com.mangamanhwa.app.data.extensions.isAdultGenres(emptyList()))
    }

    /** Cambiar de fuente conserva el estado, la fecha de alta y el vínculo con MyAnimeList. */
    @Test fun movesToAnotherSource() = runBlocking {
        db.libraryDao().upsert(LibraryEntity("md1", "Player", null, "ko", ReadingStatus.PAUSED.name, 5, 10))
        db.malLinkDao().upsert(MalLinkEntity("md1", 400, "Player", 3, 1, syncedStatus = "PAUSED"))
        val target = Manga("ext:7:/player", "Player", null, "", null, null, null, emptyList(), emptyList(), sourceName = "Fuente")
        repository.moveToSource("md1", target)
        assertEquals(null, db.libraryDao().get("md1"))
        val moved = db.libraryDao().get("ext:7:/player")!!
        assertEquals(ReadingStatus.PAUSED.name, moved.status)
        assertEquals(5L, moved.addedAt)
        assertEquals(null, db.malLinkDao().get("md1"))
        assertEquals(400, db.malLinkDao().get("ext:7:/player")!!.malId)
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

    /**
     * Las 45 obras de la lista entran en la biblioteca con su estado, valoración y capítulos leídos:
     * 20 se leen en MangaDex, 15 en la extensión y 10 quedan «Sin fuente». La novela no se importa.
     * Importar no envía nada a MyAnimeList.
     */
    @Test fun importsTheWholeList() = runBlocking {
        val statuses = listOf("reading", "on_hold", "completed", "plan_to_read", "dropped")
        val items = (1..45).map { i -> malItem(i, "Obra $i", statuses[i % 5], read = 5, score = 8) } +
            malItem(46, "Novela", "reading", read = 0, type = "light_novel")
        myList = malList(*items.toTypedArray())
        (1..20).forEach { i ->
            providers.mangaDex["Obra $i"] = listOf(work("md$i", "Obra $i", malId = i))
            providers.chapters["md$i"] = chapters("md$i", 10)
        }
        (21..35).forEach { i ->
            providers.extension["Obra $i"] = listOf(work("ext:7:/obra$i", "Obra $i"))
            providers.chapters["ext:7:/obra$i"] = chapters("ext:7:/obra$i", 10)
        }

        val result = importer.importList()

        val library = db.libraryDao().getAll().associateBy { it.mangaId }
        assertEquals(45, library.size)
        assertEquals(45, result.added)
        assertEquals(35, result.sourced)
        assertEquals((36..45).map { "Obra $it" }.toSet(), result.withoutSource.toSet())
        assertEquals(listOf("Novela"), result.novels)
        (1..45).forEach { i ->
            val id = when (i) {
                in 1..20 -> "md$i"
                in 21..35 -> "ext:7:/obra$i"
                else -> MalIds.of(i)
            }
            val entry = library[id] ?: error("Falta la obra $i ($id)")
            assertEquals(MalStatus.fromMal(statuses[i % 5])!!.name, entry.status)
            val link = db.malLinkDao().get(id)!!
            assertEquals(i, link.malId)
            assertEquals(8, link.malScore)
            assertEquals(5, link.malChaptersRead)
            // Lo leído en MyAnimeList ya se ve en la biblioteca (sin abrir la ficha).
            if (i <= 35) assertEquals(5, db.progressDao().completedFor(id).size)
        }
        assertEquals("ko", library.getValue(MalIds.of(40)).originalLanguage)
        assertTrue(patches.isEmpty())

        // Más tarde aparece una de las «Sin fuente» en la extensión: se le asigna conservándolo todo.
        providers.extension["Obra 40"] = listOf(work("ext:7:/obra40", "Obra 40"))
        providers.chapters["ext:7:/obra40"] = chapters("ext:7:/obra40", 10)
        importer.importList()
        assertEquals(null, db.libraryDao().get(MalIds.of(40)))
        assertEquals(MalStatus.fromMal(statuses[0])!!.name, db.libraryDao().get("ext:7:/obra40")!!.status)
        assertEquals(5, db.progressDao().completedFor("ext:7:/obra40").size)
        assertEquals(45, db.libraryDao().getAll().size)
    }

    /** Una obra importada de MangaDex sin capítulos en español pasa a la extensión que sí los tiene. */
    @Test fun movesZeroChapterMangaDexWork() = runBlocking {
        db.libraryDao().upsert(LibraryEntity("md-player", "Player", null, "ko", ReadingStatus.PAUSED.name, 5, 10))
        db.malLinkDao().upsert(MalLinkEntity("md-player", 400, "Player", 12, 1, syncedStatus = "PAUSED"))
        myList = malList(malItem(400, "Player", "on_hold", read = 12))
        providers.readable["md-player"] = false
        providers.extension["Player"] = listOf(work("ext:7:/player", "Player"))
        providers.chapters["ext:7:/player"] = chapters("ext:7:/player", 20)

        importer.importList()

        assertEquals(null, db.libraryDao().get("md-player"))
        val moved = db.libraryDao().get("ext:7:/player")!!
        assertEquals(ReadingStatus.PAUSED.name, moved.status)
        assertEquals(5L, moved.addedAt)
        assertEquals(400, db.malLinkDao().get("ext:7:/player")!!.malId)
        assertEquals((1..12).toList(), db.progressDao().completedFor("ext:7:/player").map { it.chapterNumber!!.toInt() }.sorted())
        assertTrue(patches.isEmpty())
    }

    /**
     * La fuente tiene menos capítulos que los leídos en MyAnimeList: se marcan los que hay, MyAnimeList
     * no baja, y los que salgan después se marcan solos (menos los desmarcados a mano).
     */
    @Test fun keepsProgressWithFewerChapters() = runBlocking {
        myList = malList(malItem(500, "Largo", "reading", read = 50))
        providers.extension["Largo"] = listOf(work("ext:7:/largo", "Largo"))
        providers.chapters["ext:7:/largo"] = chapters("ext:7:/largo", 30)

        importer.importList()
        val id = "ext:7:/largo"
        assertEquals(30, db.progressDao().completedFor(id).size)
        assertEquals(50, db.malLinkDao().get(id)!!.malChaptersRead)

        // Sincronizar no baja MyAnimeList a 30.
        importer.syncAll()
        assertTrue(patches.none { "num_chapters_read=30" in it })
        assertEquals(50, db.malLinkDao().get(id)!!.malChaptersRead)

        repository.setChaptersRead(listOf(chapters(id, 30)[4]), read = false)
        importer.applyProgress(id, chapters(id, 35))
        val read = db.progressDao().completedFor(id).map { it.chapterNumber!!.toInt() }.sorted()
        assertEquals((1..35).filter { it != 5 }, read)
    }

    /** Mismo título pero otros autores: no se asocia, queda «Sin fuente» con su estado y progreso. */
    @Test fun rejectsAWorkWithTheSameTitle() = runBlocking {
        myList = malList(
            malItem(600, "Player", "reading", read = 3, authors = "{\"node\":{\"first_name\":\"Min-soo\",\"last_name\":\"Kim\"}}"),
        )
        providers.extension["Player"] = listOf(work("ext:7:/otro", "Player"))
        providers.details["ext:7:/otro"] = work("ext:7:/otro", "Player", authors = listOf("Hiroshi Tanaka"))
        providers.chapters["ext:7:/otro"] = chapters("ext:7:/otro", 10)

        val result = importer.importList()

        assertEquals(listOf("Player"), result.withoutSource)
        assertEquals(null, db.libraryDao().get("ext:7:/otro"))
        val placeholder = db.libraryDao().get(MalIds.of(600))!!
        assertEquals(ReadingStatus.READING.name, placeholder.status)
        assertEquals(3, db.malLinkDao().get(MalIds.of(600))!!.malChaptersRead)
        assertEquals(emptyList<Chapter>(), repository.chapters(MalIds.of(600)))
    }

    /**
     * Las obras de extensiones se comprueban para saber su tipo (manga/manhwa/manhua) y sus géneros;
     * lo comprobado se guarda (sobrevive a reiniciar). No se usa para ocultar obras (+18 por obra).
     */
    /**
     * Mago Infinito (manhwa) estaba guardado como manga porque la fuente tiene "Manga" en el nombre.
     * El arreglo de una sola vez lo olvida (solo en obras de extensiones) y MyAnimeList lo corrige al sincronizar.
     */
    @Test fun fixesKindGuessedFromTheSourceName() = runBlocking {
        addToLibrary("ext:7:/mago", "Mago Infinito", ReadingStatus.READING, 1)
        db.libraryDao().setOrigin("ext:7:/mago", "ja")
        addToLibrary("md-japonesa", "Obra japonesa", ReadingStatus.READING, 1)
        db.libraryDao().setOrigin("md-japonesa", "ja")
        repository.repairGuessedOrigins()
        assertEquals(null, db.libraryDao().get("ext:7:/mago")!!.originalLanguage)
        assertEquals("ja", db.libraryDao().get("md-japonesa")!!.originalLanguage)

        db.libraryDao().setOrigin("ext:7:/mago", "ja")
        db.malLinkDao().upsert(MalLinkEntity("ext:7:/mago", 500, "Mugeun-ui Mabeopsa", 0, 1))
        db.malLinkDao().upsert(MalLinkEntity("md-japonesa", 501, "Obra japonesa", 0, 1))
        myList = malList(malItem(500, "Mugeun-ui Mabeopsa", "reading", 0), malItem(501, "Obra japonesa", "reading", 0, type = "manga"))
        sync.syncAll()
        assertEquals("ko", db.libraryDao().get("ext:7:/mago")!!.originalLanguage)
        assertEquals("ja", db.libraryDao().get("md-japonesa")!!.originalLanguage)
    }

    /** Desconectar la cuenta no borra el seguimiento: vínculos, capítulos leídos y valoración se quedan. */
    @Test fun disconnectKeepsTracking() = runBlocking {
        addToLibrary(MalIds.of(9), "Sin fuente", ReadingStatus.PAUSED, 1)
        db.malLinkDao().upsert(MalLinkEntity(MalIds.of(9), 9, "Sin fuente", malChaptersRead = 40, checkedAt = 1, dirty = true, syncedStatus = "PAUSED", malScore = 7))
        sync.disconnect()
        // Se guarda en segundo plano: se espera a que termine.
        kotlinx.coroutines.withTimeout(5_000) {
            while (db.malLinkDao().get(MalIds.of(9))!!.syncedStatus != null) kotlinx.coroutines.delay(20)
        }
        val link = db.malLinkDao().get(MalIds.of(9))!!
        assertEquals(9, link.malId)
        assertEquals(40, link.malChaptersRead)
        assertEquals(7, link.malScore)
        assertEquals(null, link.syncedStatus)
        assertEquals(false, link.dirty)
        assertEquals(false, sync.client.connected)
    }

    @Test fun remembersExtensionChecks() = runBlocking {
        val adultWork = work("ext:7:/adulta", "Adulta").copy(genres = listOf("Romance", "Ecchi"), originalLanguage = "ko")
        val safeWork = work("ext:7:/normal", "Normal").copy(genres = listOf("Acción"), originalLanguage = "ja")
        repository.extMeta.record(adultWork)
        repository.extMeta.record(safeWork)
        assertEquals("ko", repository.extMeta.saved(adultWork.id)!!.originalLanguage)
        assertEquals(listOf("Acción"), repository.extMeta.saved(safeWork.id)!!.genres)

        // Otra sesión (la app reiniciada) lo sabe sin volver a comprobarlo.
        val again = MangaRepository(MangaDexApi(client, json), db, repository.extensions)
        assertTrue(again.extMeta.saved(adultWork.id)!!.adult)
        assertEquals("ja", again.extMeta.saved(safeWork.id)!!.originalLanguage)
    }

    /** Cliente conectado a otra cuenta (número [id]), conectada ya con esta versión. */
    private fun connectAs(id: Int): MalSync {
        context.getSharedPreferences(MalClient.PREFS, Context.MODE_PRIVATE).edit()
            .putInt("user_id", id).remove("legacy_session").commit()
        me = """{"id":$id,"name":"otra"}"""
        return MalSync(context, MalClient(context, client, FakeTokenCipher()), db, repository, CoroutineScope(Dispatchers.Unconfined), spacingMs = 0)
    }

    /** Una sesión de una versión anterior (sin cuenta guardada) se queda con los vínculos sin cuenta. */
    @Test fun oldSessionAdoptsItsLinks() = runBlocking {
        addToLibrary("m1", "Obra", ReadingStatus.READING, System.currentTimeMillis())
        completed("m1", "1", "2")
        db.malLinkDao().upsert(MalLinkEntity("m1", 100, "Obra", 0, System.currentTimeMillis()))
        assertEquals(1, sync.syncAll())
        assertEquals(listOf("100 status=reading&num_chapters_read=2"), patches.toList())
        assertEquals(1, db.malLinkDao().get("m1")!!.account)
        assertEquals(1, sync.client.knownAccountId)
        assertEquals(false, sync.client.isLegacySession)
    }

    /**
     * Otra cuenta conectada: el seguimiento de la anterior (y el que no tiene cuenta) no se le envía ni
     * se mezcla, hasta que el usuario lo pasa a mano. Entonces se envía y los capítulos no bajan.
     */
    @Test fun anotherAccountDoesNotGetTheOldTracking() = runBlocking {
        addToLibrary("m1", "Obra", ReadingStatus.READING, System.currentTimeMillis())
        addToLibrary("m2", "Sin cuenta", ReadingStatus.PAUSED, System.currentTimeMillis())
        completed("m1", "1", "2", "3")
        db.malLinkDao().upsert(MalLinkEntity("m1", 100, "Obra", 5, 1, account = 1))
        db.malLinkDao().upsert(MalLinkEntity("m2", 200, "Sin cuenta", 0, 1))
        val other = connectAs(2)
        assertEquals(0, other.syncAll())
        assertTrue("No se envía nada a la otra cuenta", patches.isEmpty())
        assertTrue(other.state.value.message!!.contains("otra cuenta"))
        assertEquals(1, db.malLinkDao().get("m1")!!.account)
        assertEquals(null, db.malLinkDao().get("m2")!!.account)
        // Lo que se lee tampoco se envía.
        other.pushNow("m1")
        assertTrue(patches.isEmpty())
        // El informe lo muestra.
        val review = other.review()
        assertEquals(2, review.foreignInLibrary)
        assertEquals(1, review.otherAccount)
        assertEquals(1, review.noAccount)
        assertEquals(0, review.thisAccount)

        // El usuario lo pasa a esta cuenta: se envía lo de Shiori (3 capítulos leídos aquí).
        other.transferToThisAccount()
        withTimeout(5_000) { while (other.state.value.running || patches.size < 2) kotlinx.coroutines.delay(20) }
        assertEquals(2, db.malLinkDao().get("m1")!!.account)
        assertEquals(2, db.malLinkDao().get("m2")!!.account)
        assertTrue(patches.toString(), patches.any { it.startsWith("100 ") && "num_chapters_read=3" in it })
        assertTrue(patches.any { it.startsWith("200 ") && "status=on_hold" in it })
    }

    /** Al importar la lista de otra cuenta no se duplica una obra que ya sigue otra cuenta. */
    @Test fun importDoesNotDuplicateOtherAccountWorks() = runBlocking {
        addToLibrary("ext:7:/obra", "Obra", ReadingStatus.READING, 1)
        db.malLinkDao().upsert(MalLinkEntity("ext:7:/obra", 100, "Obra", 5, 1, account = 1))
        myList = malList(malItem(100, "Obra", "reading", 9), malItem(300, "Nueva", "plan_to_read", 0))
        val other = connectAs(2)
        other.importList()
        assertEquals(null, db.libraryDao().get(MalIds.of(100)))
        assertTrue(db.libraryDao().get(MalIds.of(300)) != null)
        assertEquals(1, db.malLinkDao().get("ext:7:/obra")!!.account)
        assertEquals(5, db.malLinkDao().get("ext:7:/obra")!!.malChaptersRead)
        assertEquals(2, db.malLinkDao().get(MalIds.of(300))!!.account)
    }

    /** «Revisar vínculos»: cuenta encontrados, no encontrados, obras quitadas y duplicados; no borra nada. */
    @Test fun reviewExplainsTheLinks() = runBlocking {
        addToLibrary("a", "Obra A", ReadingStatus.READING, 1)
        addToLibrary("b", "Obra B", ReadingStatus.READING, 1)
        addToLibrary("c", "Obra C", ReadingStatus.READING, 1)
        addToLibrary(MalIds.of(5), "Sin fuente", ReadingStatus.PLANNED, 1)
        addToLibrary("d", "Sin buscar", ReadingStatus.PLANNED, 1)
        db.malLinkDao().upsert(MalLinkEntity("a", 1, "Uno", 0, 1, account = 1))
        db.malLinkDao().upsert(MalLinkEntity("b", 1, "Uno", 0, 1, account = 1))
        db.malLinkDao().upsert(MalLinkEntity("c", 0, "", 0, 1, account = 1))
        db.malLinkDao().upsert(MalLinkEntity(MalIds.of(5), 5, "Sin fuente", 0, 1, account = 1))
        db.malLinkDao().upsert(MalLinkEntity("quitada", 9, "Quitada", 0, 1, account = 1))
        val r = connectAs(1).review()
        assertEquals(5, r.total)
        assertEquals(1, r.notFound)
        assertEquals(3, r.inLibrary)
        assertEquals(1, r.withoutSource)
        assertEquals(1, r.libraryWithoutLink)
        assertEquals(listOf("Quitada"), r.orphans)
        assertEquals(listOf("Uno" to listOf("Obra A", "Obra B")), r.duplicates)
        assertEquals(4, r.thisAccount)
        assertEquals(0, r.foreignInLibrary)
        assertEquals(5, db.malLinkDao().all().size)
    }
}

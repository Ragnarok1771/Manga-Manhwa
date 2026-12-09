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
import org.junit.Assert.assertFalse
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

    /** Búsquedas de MyAnimeList por texto (lo pedido) y sus respuestas por texto exacto. */
    private val searches = Collections.synchronizedList(mutableListOf<String>())
    private val searchByQuery = HashMap<String, String>()

    /** Obras de MyAnimeList por número (manga/{id}). */
    private val byId = HashMap<Int, String>()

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
            url.encodedPath.endsWith("/v2/manga") -> {
                searches += url.queryParameter("q").orEmpty()
                searchByQuery[url.queryParameter("q")] ?: searchResult
            }
            Regex(".*/v2/manga/(\\d+)$").matches(url.encodedPath) ->
                byId[url.pathSegments.last().toInt()] ?: return@addInterceptor Response.Builder().request(request)
                    .protocol(Protocol.HTTP_1_1).code(404).message("No").body("{}".toResponseBody()).build()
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
        val titles = HashMap<String, List<MdLookup>>()
        override suspend fun mangaDexTitles(query: String) = titles[query].orEmpty()
        override suspend fun extensionSources() = listOf(SourceInfo(7, "Fuente"))
        override suspend fun searchSources(sources: List<SourceInfo>, query: String) =
            sources.map { it to extension[query].orEmpty() }
        override suspend fun details(manga: Manga) = details[manga.id] ?: manga
        /** Obras cuyos capítulos se pidieron (para ver cuántas se comprobaron). */
        val chapterCalls = mutableListOf<String>()
        override suspend fun chapters(manga: Manga): List<Chapter>? {
            chapterCalls += manga.id
            return chapters[manga.id]
        }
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

    /** La obra de Shiori de una referencia ("m1", "ext:…", "mal:…"); se crea si no existe. */
    private suspend fun w(id: String): String = repository.works.workIdOf(id) ?: repository.works.ensure(id, id)

    /** La obra de la biblioteca a la que pertenece esa referencia. */
    private suspend fun lib(id: String): LibraryEntity? = db.libraryDao().get(w(id))

    /** Guarda en la biblioteca una obra dada por su referencia (como hace la app). */
    private suspend fun put(e: LibraryEntity) =
        db.libraryDao().upsert(e.copy(mangaId = w(e.mangaId), sourceId = e.mangaId.takeIf { hasReadingSource(it) }))

    private suspend fun addToLibrary(id: String, title: String, status: ReadingStatus, updatedAt: Long) {
        put(LibraryEntity(id, title, null, "ko", status.name, 1, updatedAt))
    }

    private suspend fun completed(mangaId: String, vararg numbers: String) {
        val work = w(mangaId)
        db.progressDao().upsertAll(
            numbers.map { ChapterProgressEntity("$mangaId-$it", work, it, 9, 10, true, 1, sourceId = mangaId) },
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
        db.malLinkDao().upsert(MalLinkEntity(w("m1"), 100, "Obra", 0, System.currentTimeMillis()))
        assertEquals(1, sync.syncAll())
        assertEquals(listOf("100 status=reading&num_chapters_read=3"), patches.toList())
        assertEquals(3, db.malLinkDao().get(w("m1"))!!.malChaptersRead)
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
        db.malLinkDao().upsert(MalLinkEntity(w("m2"), 200, "Otra", 0, 1))
        myList = """{"data":[{"node":{"id":200,"title":"Otra"},"list_status":{"status":"completed","num_chapters_read":20,"updated_at":"2030-01-01T00:00:00+00:00"}}]}"""
        assertEquals(1, sync.syncAll())
        assertTrue(patches.isEmpty())
        assertEquals(ReadingStatus.COMPLETED.name, lib("m2")!!.status)

        val list = chapters("m2", 25)
        sync.applyProgress("m2", list)
        val read = db.progressDao().completedFor(w("m2")).map { it.chapterNumber!!.toInt() }.sorted()
        assertEquals((1..20).toList(), read)

        repository.setChaptersRead(listOf(list[4]), read = false)
        sync.applyProgress("m2", list)
        assertEquals(19, db.progressDao().completedFor(w("m2")).size)
    }

    /** Sin vínculo: se busca por título y vale el título en inglés que da MyAnimeList. */
    @Test fun linksByAlternativeTitle() = runBlocking {
        addToLibrary("ext:1:x", "My Bias Gets on the Last Train", ReadingStatus.PLANNED, System.currentTimeMillis())
        searchResult = """{"data":[{"node":{"id":300,"title":"Oshi ga Shuuden ni Noru","alternative_titles":{"en":"My bias gets on the last train","synonyms":[]}}}]}"""
        sync.syncAll()
        val link = db.malLinkDao().get(w("ext:1:x"))!!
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
        put(LibraryEntity("md1", "Player", null, "ko", ReadingStatus.PAUSED.name, 5, 10))
        db.malLinkDao().upsert(MalLinkEntity(w("md1"), 400, "Player", 3, 1, syncedStatus = "PAUSED"))
        val target = Manga("ext:7:/player", "Player", null, "", null, null, null, emptyList(), emptyList(), sourceName = "Fuente")
        val before = w("md1")
        assertTrue(repository.moveToSource("md1", target))
        // La misma obra (misma identidad), ahora con la otra fuente; la anterior queda como referencia.
        val moved = lib("ext:7:/player")!!
        assertEquals(before, moved.mangaId)
        assertEquals(before, w("md1"))
        assertEquals("ext:7:/player", moved.sourceId)
        assertEquals(ReadingStatus.PAUSED.name, moved.status)
        assertEquals(5L, moved.addedAt)
        assertEquals(400, db.malLinkDao().get(before)!!.malId)
        assertEquals(1, db.libraryDao().getAll().size)
    }

    /**
     * Pruebas 10 y 11: varias fuentes en una misma identidad. Al cambiar de fuente (y volver) la obra
     * es la misma, conserva estado, valoración y vínculo, y lo leído en la fuente anterior sigue
     * guardado con su página exacta y su fuente (se puede abrir). Sin la lista de capítulos de la nueva
     * fuente no se marca nada como leído.
     */
    @Test fun switchingSourcesKeepsTheIdentityAndProgress() = runBlocking {
        put(LibraryEntity("md1", "Player", null, "ko", ReadingStatus.READING.name, 5, 10))
        val workId = w("md1")
        completed("md1", "1", "2")
        db.progressDao().upsert(ChapterProgressEntity("md1-3", workId, "3", 6, 20, false, 2, sourceId = "md1"))
        db.malLinkDao().upsert(MalLinkEntity(workId, 400, "Player", 2, 1, malScore = 9, account = 1))
        repository.works.attach(workId, "mal:400") // como al vincular (MalSync.link)
        val ext = Manga("ext:7:/player", "Player", null, "", null, null, null, emptyList(), emptyList(), sourceName = "Fuente")

        assertTrue(repository.moveToSource(workId, ext))
        assertEquals(workId, w("ext:7:/player"))
        assertEquals("ext:7:/player", repository.readingRef(workId))
        // Lo leído en MangaDex: misma obra, su fuente, su página. Se abre en MangaDex.
        val partial = db.progressDao().get("md1-3")!!
        assertEquals(workId, partial.mangaId)
        assertEquals("md1", partial.sourceId)
        assertEquals(6, partial.lastPage)
        assertEquals(false, partial.completed)
        assertEquals("md1", repository.readingRefFor(workId, "md1-3"))
        // La extensión no está instalada (no hay lista de capítulos): nada se marca solo.
        assertEquals(setOf("md1-1", "md1-2"), db.progressDao().completedFor(workId).map { it.chapterId }.toSet())
        // Vuelta a MangaDex: la misma obra otra vez, sin duplicados.
        assertTrue(repository.moveToSource("ext:7:/player", work("md1", "Player")))
        assertEquals("md1", lib("md1")!!.sourceId)
        assertEquals(workId, w("ext:7:/player"))
        assertEquals(ReadingStatus.READING.name, lib("md1")!!.status)
        assertEquals(1, db.libraryDao().getAll().size)
        assertEquals(1, db.workDao().allWorks().size)
        assertEquals(setOf("md1", "ext:7:/player", "mal:400"), repository.works.refs(workId).map { it.ref }.toSet())
        db.malLinkDao().get(workId)!!.let { assertEquals(400, it.malId); assertEquals(9, it.malScore); assertEquals(1, it.account) }
    }

    /** Cambiar a una fuente que ya es de otra obra de la biblioteca no une las dos obras. */
    @Test fun doesNotMergeTwoLibraryWorks() = runBlocking {
        put(LibraryEntity("md1", "Obra", null, "ko", ReadingStatus.READING.name, 5, 10))
        put(LibraryEntity("ext:7:/obra", "Obra", null, "ko", ReadingStatus.PLANNED.name, 6, 11))
        val target = Manga("ext:7:/obra", "Obra", null, "", null, null, null, emptyList(), emptyList(), sourceName = "Fuente")
        assertEquals(false, repository.moveToSource("md1", target))
        assertEquals("md1", lib("md1")!!.sourceId)
        assertEquals("ext:7:/obra", lib("ext:7:/obra")!!.sourceId)
        assertTrue(w("md1") != w("ext:7:/obra"))
        assertEquals(2, db.libraryDao().getAll().size)
    }

    /**
     * Quitar una obra de la biblioteca conserva su identidad, su progreso y su vínculo; al volver a
     * añadirla (también una «Sin fuente») es la misma obra, con su fuente y lo leído.
     */
    @Test fun readdedWorkIsTheSameWork() = runBlocking {
        put(LibraryEntity("ext:7:/b", "Obra B", null, "ko", ReadingStatus.READING.name, 5, 10))
        val workId = w("ext:7:/b")
        completed("ext:7:/b", "1", "2")
        db.malLinkDao().upsert(MalLinkEntity(workId, 200, "Obra B", 2, 1, account = 1))
        repository.works.attach(workId, "mal:200") // como al vincular (MalSync.link)
        repository.removeFromLibrary(workId)
        assertEquals(null, db.libraryDao().get(workId))
        assertEquals(2, db.progressDao().completedFor(workId).size)
        assertEquals(200, db.malLinkDao().get(workId)!!.malId)

        // Vuelve desde MyAnimeList (su número): la misma obra con la fuente que tenía.
        val again = repository.setStatus(work("mal:200", "Obra B"), ReadingStatus.PAUSED)
        assertEquals(workId, again)
        assertEquals("ext:7:/b", db.libraryDao().get(workId)!!.sourceId)
        assertEquals(2, db.progressDao().completedFor(workId).size)
        // Y desde la fuente: sigue siendo la misma.
        repository.removeFromLibrary(workId)
        assertEquals(workId, repository.setStatus(work("ext:7:/b", "Obra B"), ReadingStatus.READING))
        assertEquals(1, db.workDao().allWorks().size)

        // Una «Sin fuente» quitada y vuelta a añadir conserva su identidad y sigue sin fuente.
        val c = repository.setStatus(work(MalIds.of(300), "Obra C"), ReadingStatus.COMPLETED)
        repository.removeFromLibrary(c)
        assertEquals(c, repository.setStatus(work(MalIds.of(300), "Obra C"), ReadingStatus.COMPLETED))
        assertEquals(null, db.libraryDao().get(c)!!.sourceId)
        assertEquals(null, repository.readingRef(c))
    }

    /** Si no se encuentra, queda apuntado para no buscarla en cada sincronización. */
    @Test fun remembersNotFound() = runBlocking {
        addToLibrary("ext:1:y", "Obra rarísima", ReadingStatus.READING, System.currentTimeMillis())
        sync.syncAll()
        assertEquals(0, db.malLinkDao().get(w("ext:1:y"))!!.malId)
        searchResult = """{"data":[{"node":{"id":9,"title":"Obra rarísima"}}]}"""
        sync.syncAll()
        assertEquals(0, db.malLinkDao().get(w("ext:1:y"))!!.malId)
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

        assertEquals(45, db.libraryDao().getAll().size)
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
            val entry = lib(id) ?: error("Falta la obra $i ($id)")
            assertEquals(MalStatus.fromMal(statuses[i % 5])!!.name, entry.status)
            val link = db.malLinkDao().get(w(id))!!
            assertEquals(i, link.malId)
            assertEquals(8, link.malScore)
            assertEquals(5, link.malChaptersRead)
            // Lo leído en MyAnimeList ya se ve en la biblioteca (sin abrir la ficha).
            if (i <= 35) assertEquals(5, db.progressDao().completedFor(w(id)).size)
        }
        assertEquals("ko", lib(MalIds.of(40))!!.originalLanguage)
        assertEquals(null, lib(MalIds.of(40))!!.sourceId)
        assertTrue(patches.isEmpty())

        // Más tarde aparece una de las «Sin fuente» en la extensión: se le asigna conservándolo todo.
        providers.extension["Obra 40"] = listOf(work("ext:7:/obra40", "Obra 40"))
        providers.chapters["ext:7:/obra40"] = chapters("ext:7:/obra40", 10)
        val obra40 = w(MalIds.of(40))
        val worksBefore = db.workDao().allWorks().size
        val linksBefore = db.malLinkDao().all().size
        importer.importList()
        // Es la misma obra: ahora con fuente.
        assertEquals(obra40, w("ext:7:/obra40"))
        assertEquals("ext:7:/obra40", lib(MalIds.of(40))!!.sourceId)
        assertEquals(MalStatus.fromMal(statuses[0])!!.name, lib("ext:7:/obra40")!!.status)
        assertEquals(5, db.progressDao().completedFor(w("ext:7:/obra40")).size)
        assertEquals(45, db.libraryDao().getAll().size)
        // Prueba 16: importar y sincronizar otra vez no duplica obras ni vínculos.
        assertEquals(worksBefore, db.workDao().allWorks().size)
        assertEquals(linksBefore, db.malLinkDao().all().size)
        importer.importList()
        importer.syncAll()
        assertEquals(45, db.libraryDao().getAll().size)
        assertEquals(worksBefore, db.workDao().allWorks().size)
        assertEquals(linksBefore, db.malLinkDao().all().size)
    }

    /** Una obra importada de MangaDex sin capítulos en español pasa a la extensión que sí los tiene. */
    @Test fun movesZeroChapterMangaDexWork() = runBlocking {
        put(LibraryEntity("md-player", "Player", null, "ko", ReadingStatus.PAUSED.name, 5, 10))
        db.malLinkDao().upsert(MalLinkEntity(w("md-player"), 400, "Player", 12, 1, syncedStatus = "PAUSED"))
        myList = malList(malItem(400, "Player", "on_hold", read = 12))
        providers.readable["md-player"] = false
        providers.extension["Player"] = listOf(work("ext:7:/player", "Player"))
        providers.chapters["ext:7:/player"] = chapters("ext:7:/player", 20)

        importer.importList()

        val moved = lib("ext:7:/player")!!
        assertEquals(w("md-player"), moved.mangaId)
        assertEquals("ext:7:/player", moved.sourceId)
        assertEquals(ReadingStatus.PAUSED.name, moved.status)
        assertEquals(5L, moved.addedAt)
        assertEquals(400, db.malLinkDao().get(w("ext:7:/player"))!!.malId)
        assertEquals((1..12).toList(), db.progressDao().completedFor(w("ext:7:/player")).map { it.chapterNumber!!.toInt() }.sorted())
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
        assertEquals(30, db.progressDao().completedFor(w(id)).size)
        assertEquals(50, db.malLinkDao().get(w(id))!!.malChaptersRead)

        // Sincronizar no baja MyAnimeList a 30.
        importer.syncAll()
        assertTrue(patches.none { "num_chapters_read=30" in it })
        assertEquals(50, db.malLinkDao().get(w(id))!!.malChaptersRead)

        repository.setChaptersRead(listOf(chapters(id, 30)[4]), read = false)
        importer.applyProgress(id, chapters(id, 35))
        val read = db.progressDao().completedFor(w(id)).map { it.chapterNumber!!.toInt() }.sorted()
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
        assertEquals(null, lib("ext:7:/otro"))
        val placeholder = lib(MalIds.of(600))!!
        assertEquals(ReadingStatus.READING.name, placeholder.status)
        assertEquals(3, db.malLinkDao().get(w(MalIds.of(600)))!!.malChaptersRead)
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
        db.libraryDao().setOrigin(w("ext:7:/mago"), "ja")
        addToLibrary("md-japonesa", "Obra japonesa", ReadingStatus.READING, 1)
        db.libraryDao().setOrigin(w("md-japonesa"), "ja")
        repository.repairGuessedOrigins()
        assertEquals(null, lib("ext:7:/mago")!!.originalLanguage)
        assertEquals("ja", lib("md-japonesa")!!.originalLanguage)

        db.libraryDao().setOrigin(w("ext:7:/mago"), "ja")
        db.malLinkDao().upsert(MalLinkEntity(w("ext:7:/mago"), 500, "Mugeun-ui Mabeopsa", 0, 1))
        db.malLinkDao().upsert(MalLinkEntity(w("md-japonesa"), 501, "Obra japonesa", 0, 1))
        myList = malList(malItem(500, "Mugeun-ui Mabeopsa", "reading", 0), malItem(501, "Obra japonesa", "reading", 0, type = "manga"))
        sync.syncAll()
        assertEquals("ko", lib("ext:7:/mago")!!.originalLanguage)
        assertEquals("ja", lib("md-japonesa")!!.originalLanguage)
    }

    /** Desconectar la cuenta no borra el seguimiento: vínculos, capítulos leídos y valoración se quedan. */
    @Test fun disconnectKeepsTracking() = runBlocking {
        addToLibrary(MalIds.of(9), "Sin fuente", ReadingStatus.PAUSED, 1)
        db.malLinkDao().upsert(MalLinkEntity(w(MalIds.of(9)), 9, "Sin fuente", malChaptersRead = 40, checkedAt = 1, dirty = true, syncedStatus = "PAUSED", malScore = 7))
        sync.disconnect()
        // Se guarda en segundo plano: se espera a que termine.
        kotlinx.coroutines.withTimeout(5_000) {
            while (db.malLinkDao().get(w(MalIds.of(9)))!!.syncedStatus != null) kotlinx.coroutines.delay(20)
        }
        val link = db.malLinkDao().get(w(MalIds.of(9)))!!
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
        // Ecchi o romance no la hacen +18: su clasificación es desconocida y se muestra.
        assertEquals(com.mangamanhwa.app.data.extensions.AdultRating.UNKNOWN, again.extMeta.saved(adultWork.id)!!.rating)
        val hentai = work("ext:7:/h", "H").copy(genres = listOf("Hentai"), originalLanguage = "ja")
        repository.extMeta.record(hentai)
        assertTrue(again.extMeta.saved(hentai.id)!!.isAdult)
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
        db.malLinkDao().upsert(MalLinkEntity(w("m1"), 100, "Obra", 0, System.currentTimeMillis()))
        assertEquals(1, sync.syncAll())
        assertEquals(listOf("100 status=reading&num_chapters_read=2"), patches.toList())
        assertEquals(1, db.malLinkDao().get(w("m1"))!!.account)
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
        db.malLinkDao().upsert(MalLinkEntity(w("m1"), 100, "Obra", 5, 1, account = 1))
        db.malLinkDao().upsert(MalLinkEntity(w("m2"), 200, "Sin cuenta", 0, 1))
        val other = connectAs(2)
        assertEquals(0, other.syncAll())
        assertTrue("No se envía nada a la otra cuenta", patches.isEmpty())
        assertTrue(other.state.value.message!!.contains("otra cuenta"))
        assertEquals(1, db.malLinkDao().get(w("m1"))!!.account)
        assertEquals(null, db.malLinkDao().get(w("m2"))!!.account)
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
        assertEquals(2, db.malLinkDao().get(w("m1"))!!.account)
        assertEquals(2, db.malLinkDao().get(w("m2"))!!.account)
        assertTrue(patches.toString(), patches.any { it.startsWith("100 ") && "num_chapters_read=3" in it })
        assertTrue(patches.any { it.startsWith("200 ") && "status=on_hold" in it })
    }

    /** Al importar la lista de otra cuenta no se duplica una obra que ya sigue otra cuenta. */
    @Test fun importDoesNotDuplicateOtherAccountWorks() = runBlocking {
        addToLibrary("ext:7:/obra", "Obra", ReadingStatus.READING, 1)
        db.malLinkDao().upsert(MalLinkEntity(w("ext:7:/obra"), 100, "Obra", 5, 1, account = 1))
        myList = malList(malItem(100, "Obra", "reading", 9), malItem(300, "Nueva", "plan_to_read", 0))
        val other = connectAs(2)
        other.importList()
        assertEquals(null, lib(MalIds.of(100)))
        assertTrue(lib(MalIds.of(300)) != null)
        assertEquals(1, db.malLinkDao().get(w("ext:7:/obra"))!!.account)
        assertEquals(5, db.malLinkDao().get(w("ext:7:/obra"))!!.malChaptersRead)
        assertEquals(2, db.malLinkDao().get(w(MalIds.of(300)))!!.account)
    }

    /** «Revisar vínculos»: cuenta encontrados, no encontrados, obras quitadas y duplicados; no borra nada. */
    @Test fun reviewExplainsTheLinks() = runBlocking {
        addToLibrary("a", "Obra A", ReadingStatus.READING, 1)
        addToLibrary("b", "Obra B", ReadingStatus.READING, 1)
        addToLibrary("c", "Obra C", ReadingStatus.READING, 1)
        addToLibrary(MalIds.of(5), "Sin fuente", ReadingStatus.PLANNED, 1)
        addToLibrary("d", "Sin buscar", ReadingStatus.PLANNED, 1)
        db.malLinkDao().upsert(MalLinkEntity(w("a"), 1, "Uno", 0, 1, account = 1))
        db.malLinkDao().upsert(MalLinkEntity(w("b"), 1, "Uno", 0, 1, account = 1))
        db.malLinkDao().upsert(MalLinkEntity(w("c"), 0, "", 0, 1, account = 1))
        db.malLinkDao().upsert(MalLinkEntity(w(MalIds.of(5)), 5, "Sin fuente", 0, 1, account = 1))
        db.malLinkDao().upsert(MalLinkEntity(w("quitada"), 9, "Quitada", 0, 1, account = 1))
        // Quitadas que se parecen a una de la biblioteca: otra identidad (mismo número) o mismo título.
        db.malLinkDao().upsert(MalLinkEntity(w("antigua-a"), 1, "Uno", 0, 1, account = 1))
        db.malLinkDao().upsert(MalLinkEntity(w("otra-c"), 77, "Obra C", 0, 1, account = 1))
        val r = connectAs(1).review()
        assertEquals(listOf("Uno"), r.orphansSameMal)
        assertEquals(listOf("Obra C"), r.orphansSameTitle)
        assertEquals(7, r.total)
        assertEquals(1, r.notFound)
        assertEquals(3, r.inLibrary)
        assertEquals(1, r.withoutSource)
        assertEquals(1, r.libraryWithoutLink)
        assertEquals(listOf("Quitada"), r.orphans)
        assertEquals(listOf("Uno" to listOf("Obra A", "Obra B")), r.duplicates)
        assertEquals(6, r.thisAccount)
        assertEquals(0, r.foreignInLibrary)
        assertEquals(7, db.malLinkDao().all().size)
    }

    /** Una obra de MyAnimeList (manga/{id}) en el formato de su API. */
    private fun malNode(id: Int, title: String, en: String = "", nsfw: String = "white") =
        "{\"id\":$id,\"title\":\"$title\",\"alternative_titles\":{\"en\":\"$en\"},\"media_type\":\"manhwa\",\"nsfw\":\"$nsfw\"}"

    /** Bloque 3: el número o el enlace de MyAnimeList encuentra la obra exacta (aunque sea +18). */
    @Test fun findsByMalNumberOrLink() = runBlocking {
        byId[777] = malNode(777, "Choineungryeokja", en = "The Esper's Game", nsfw = "gray")
        val mode = com.mangamanhwa.app.data.mal.MalSearchMode.TITLE
        // Por título se reconocen solos los enlaces y "id:"/"mal:".
        for (text in listOf("id:777", "mal:777", "https://myanimelist.net/manga/777/Choineungryeokja", " myanimelist.net/manga/777 ")) {
            val found = sync.searchCandidates(text, mode = mode)
            assertEquals(text, listOf(777), found.map { it.entry.id })
        }
        // En la modalidad «Número», el número suelto; en «Enlace», el enlace.
        assertEquals(listOf(777), sync.searchCandidates("777", mode = com.mangamanhwa.app.data.mal.MalSearchMode.ID).map { it.entry.id })
        assertEquals(
            listOf(777),
            sync.searchCandidates("https://myanimelist.net/manga/777", mode = com.mangamanhwa.app.data.mal.MalSearchMode.LINK).map { it.entry.id },
        )
        val notLink = runCatching { sync.searchCandidates("777", mode = com.mangamanhwa.app.data.mal.MalSearchMode.LINK) }.exceptionOrNull()
        assertTrue(notLink?.message.orEmpty().startsWith("Eso no es un enlace"))
        assertEquals(null, com.mangamanhwa.app.data.mal.MalRefs.parse("Campo de Batalla Superhumano"))
        assertEquals(null, com.mangamanhwa.app.data.mal.MalRefs.parse("0"))
        // Un número que no existe: se avisa.
        val error = runCatching { sync.searchCandidates("999999", mode = com.mangamanhwa.app.data.mal.MalSearchMode.ID) }.exceptionOrNull()
        assertEquals("Esa obra no existe en MyAnimeList.", error?.message)
    }

    /** «86» es el título de una obra: por título se busca como título, no como el número 86. */
    @Test fun numericTitlesAreSearchedAsTitles() = runBlocking {
        // MyAnimeList no busca textos de menos de 3 letras: se encuentra por los títulos de MangaDex.
        byId[87216] = malNode(87216, "86", en = "86 -Eighty Six-")
        byId[86] = malNode(86, "Otra obra")
        sync = MalSync(context, MalClient(context, client, FakeTokenCipher()), db, repository, CoroutineScope(Dispatchers.Unconfined), providers, spacingMs = 0)
        providers.titles["86"] = listOf(MdLookup(work("md-86", "86 -Eighty Six-", malId = 87216), "safe", spanishTitles = listOf("86")))
        val found = sync.searchCandidates("86")
        assertEquals(listOf(87216), found.map { it.entry.id })
        assertTrue(sync.isAliasCandidate("1000 años"))
        assertFalse(sync.isAliasCandidate("id:154692"))
    }

    /** Sin MangaDex: los títulos que da la propia fuente de la obra también se buscan en MyAnimeList. */
    @Test fun usesTheSourceTitlesWithoutMangaDex() = runBlocking {
        searchByQuery["The Esper's Game"] = malList(malItem(777, "The Esper's Game", "reading", 0))
        addToLibrary("ext:7:/campo", "Campo de Batalla Superhumano", ReadingStatus.READING, 1)
        val found = sync.searchCandidates("Campo de Batalla Superhumano", "ext:7:/campo", knownTitles = listOf("The Esper's Game"))
        assertEquals(listOf(777), found.map { it.entry.id })
        assertEquals("Buscando «The Esper's Game»", found.single().via)
    }

    /**
     * Bloque 3: un título en español que MyAnimeList no conoce («Campo de Batalla Superhumano») se
     * encuentra a través de MangaDex (sus títulos en español y su número de MyAnimeList). Nada se
     * vincula solo: es una lista para elegir.
     */
    @Test fun findsSpanishTitlesThroughMangaDex() = runBlocking {
        byId[777] = malNode(777, "Choineungryeokja", en = "The Esper's Game")
        sync = MalSync(context, MalClient(context, client, FakeTokenCipher()), db, repository, CoroutineScope(Dispatchers.Unconfined), providers, spacingMs = 0)
        providers.titles["Campo de Batalla Superhumano"] = listOf(
            MdLookup(work("md-esper", "Superhuman Battlefield", malId = 777), "safe", spanishTitles = listOf("Campo de Batalla Superhumano")),
        )
        addToLibrary("ext:7:/campo", "Campo de Batalla Superhumano", ReadingStatus.READING, 1)
        val found = sync.searchCandidates("Campo de Batalla Superhumano", "ext:7:/campo")
        assertEquals(listOf(777), found.map { it.entry.id })
        assertTrue(found.single().via.startsWith("Vía MangaDex"))
        // Se buscó también en MyAnimeList directamente (sin resultado) y no se vinculó nada solo.
        assertTrue("Campo de Batalla Superhumano" in searches)
        assertEquals(null, db.malLinkDao().get(w("ext:7:/campo")))

        // El usuario la elige y guarda el título en español como alias: queda vinculada y el alias se usa luego.
        sync.link("ext:7:/campo", found.single().entry, alias = "Campo de Batalla Superhumano")
        assertEquals(777, db.malLinkDao().get(w("ext:7:/campo"))!!.malId)
        val titles = sync.titlesOf("ext:7:/campo")
        assertTrue(titles.any { it.kind == "USER" && it.title == "Campo de Batalla Superhumano" })
        assertTrue(titles.any { it.kind == "MAL" && it.title == "The Esper's Game" })
        // Un enlace o un "id:" no se guardan como alias (un número suelto sí: puede ser un título).
        sync.addAlias("ext:7:/campo", "https://myanimelist.net/manga/777", "x")
        sync.addAlias("ext:7:/campo", "id:777", "x")
        assertEquals(1, sync.titlesOf("ext:7:/campo").count { it.kind == "USER" })
    }

    /** Bloque 3: título con paréntesis, tildes y signos: se prueban sus variantes; el exacto va primero. */
    @Test fun normalizesTitlesForTheSearch() = runBlocking {
        assertEquals(
            listOf("Solo Leveling (Webtoon)", "Solo Leveling", "solo leveling", "Webtoon").map(com.mangamanhwa.app.data.works.TitleQueries::simple).distinct(),
            com.mangamanhwa.app.data.works.TitleQueries.variants("Solo Leveling (Webtoon)").map(com.mangamanhwa.app.data.works.TitleQueries::simple),
        )
        searchByQuery["Solo Leveling"] = malList(malItem(10, "Solo Leveling", "reading", 0))
        searchByQuery["Solo Leveling (Webtoon)"] = malList(malItem(11, "Solo Leveling: Ragnarok", "reading", 0))
        val found = sync.searchCandidates("Solo Leveling (Webtoon)")
        assertEquals(listOf(10, 11), found.map { it.entry.id })
    }

    /**
     * Bloque 3: la fuente activa se queda corta (8 capítulos y en MyAnimeList vas por el 100): se
     * busca otra y se PROPONE en la ficha; no se cambia sola. Al aceptarla se conserva todo y la
     * identidad no cambia.
     */
    @Test fun shortSourceGetsASuggestionNotASwitch() = runBlocking {
        put(LibraryEntity("ext:7:/corta", "Obra Corta", null, "ko", ReadingStatus.READING.name, 5, 10, latestChapter = 8.0, lastCheckedAt = 1))
        db.malLinkDao().upsert(MalLinkEntity(w("ext:7:/corta"), 500, "Obra Corta", 100, 1, syncedStatus = "READING", account = 1))
        myList = malList(malItem(500, "Obra Corta", "reading", read = 100))
        providers.extension["Obra Corta"] = listOf(work("ext:7:/corta", "Obra Corta"), work("ext:7:/larga", "Obra Corta"))
        providers.chapters["ext:7:/corta"] = chapters("ext:7:/corta", 8)
        providers.chapters["ext:7:/larga"] = chapters("ext:7:/larga", 120)
        val workId = w("ext:7:/corta")

        importer.importList()

        assertEquals("ext:7:/corta", lib("ext:7:/corta")!!.sourceId)
        val check = db.sourceCheckDao().get(workId)!!
        assertEquals("SUGGESTED", check.outcome)
        assertEquals("ext:7:/larga", check.suggestion!!.id)
        assertEquals(120.0, check.candidateLast!!, 0.0)

        // El usuario la acepta en la ficha.
        assertTrue(repository.moveToSource(workId, check.suggestion!!))
        assertEquals(workId, w("ext:7:/larga"))
        assertEquals("ext:7:/larga", db.libraryDao().get(workId)!!.sourceId)
        assertEquals(ReadingStatus.READING.name, db.libraryDao().get(workId)!!.status)
        assertEquals(500, db.malLinkDao().get(workId)!!.malId)
        assertEquals(null, db.sourceCheckDao().get(workId)!!.suggestion)
    }

    /**
     * Bloque 3: obra sin fuente que en MyAnimeList va por el 50: MangaDex solo tiene 10 capítulos, una
     * extensión tiene 60: se elige la que llega a donde va el usuario.
     */
    @Test fun prefersTheSourceThatReachesYourProgress() = runBlocking {
        myList = malList(malItem(600, "Obra P", "reading", read = 50))
        providers.mangaDex["Obra P"] = listOf(work("md-p", "Obra P", malId = 600))
        providers.chapters["md-p"] = chapters("md-p", 10)
        providers.extension["Obra P"] = listOf(work("ext:7:/p", "Obra P"))
        providers.chapters["ext:7:/p"] = chapters("ext:7:/p", 60)

        importer.importList()

        assertEquals("ext:7:/p", lib(MalIds.of(600))!!.sourceId)
        assertEquals("FOUND", db.sourceCheckDao().get(w(MalIds.of(600)))!!.outcome)
    }

    /** Bloque 3: con «Solo extensiones» no se usa MangaDex; lo no encontrado queda apuntado (en cuántos proveedores). */
    @Test fun extensionsOnlyNeverUsesMangaDex() = runBlocking {
        val only = MalSync(
            context, MalClient(context, client, FakeTokenCipher()), db, repository, CoroutineScope(Dispatchers.Unconfined), providers,
            spacingMs = 0, priorityOf = { SourcePriority.EXTENSIONS_ONLY },
        )
        myList = malList(malItem(700, "Solo MD", "reading", read = 1))
        providers.mangaDex["Solo MD"] = listOf(work("md-solo", "Solo MD", malId = 700))
        providers.chapters["md-solo"] = chapters("md-solo", 10)

        only.importList()

        assertEquals(null, lib(MalIds.of(700))!!.sourceId)
        val check = db.sourceCheckDao().get(w(MalIds.of(700)))!!
        assertEquals("NOT_FOUND", check.outcome)
        assertEquals(1, check.sourcesTried)
    }

    // ---- Etapa C.0 §3: preferencias, coincidencias dudosas y envíos pendientes ----

    private fun syncWith(options: MalOptions, onPending: () -> Unit = {}) = MalSync(
        context, MalClient(context, client, FakeTokenCipher()), db, repository, CoroutineScope(Dispatchers.Unconfined),
        spacingMs = 0, optionsOf = { options }, onPending = { onPending() },
    )

    /** Vincular no es añadir: con «Añadir obras nuevas» apagado, la obra se vincula pero no se manda a la lista. */
    @Test fun linkingIsNotAddingWhenAutoAddIsOff() = runBlocking {
        val noAdd = syncWith(MalOptions(autoAdd = false))
        addToLibrary("m1", "Obra única", ReadingStatus.READING, 1)
        completed("m1", "1", "2")
        searchResult = """{"data":[{"node":{"id":100,"title":"Obra única","media_type":"manhwa"}}]}"""
        noAdd.pushNow(w("m1"))
        assertEquals(100, db.malLinkDao().get(w("m1"))!!.malId)
        assertTrue(patches.isEmpty())
        // Al sincronizar tampoco se añade (no está en la lista de MyAnimeList).
        assertEquals(0, noAdd.syncAll())
        assertTrue(patches.isEmpty())
        // Con la opción encendida (lo predeterminado) sí se añade, con su estado.
        assertEquals(1, sync.syncAll())
        assertEquals(listOf("100 status=reading&num_chapters_read=2"), patches.toList())
    }

    /** Vincular a mano sí la añade aunque «Añadir obras nuevas» esté apagado: el usuario lo pidió. */
    @Test fun manualLinkAddsEvenWithAutoAddOff() = runBlocking {
        val noAdd = syncWith(MalOptions(autoAdd = false))
        addToLibrary("m1", "Obra", ReadingStatus.PLANNED, 1)
        noAdd.link("m1", com.mangamanhwa.app.data.mal.MalEntry(100, "Obra", emptyList(), null, 0))
        assertEquals(listOf("100 status=plan_to_read"), patches.toList())
    }

    /** Solo capítulos o solo estados: se envía únicamente lo elegido (una obra ya en la lista). */
    @Test fun sendsOnlyWhatIsEnabled() = runBlocking {
        addToLibrary("m1", "Obra", ReadingStatus.COMPLETED, 1)
        completed("m1", "1", "2", "3")
        myList = malList(malItem(100, "Obra", "reading", 1))
        db.malLinkDao().upsert(MalLinkEntity(w("m1"), 100, "Obra", 1, 1, account = 1, syncedStatus = "READING"))
        syncWith(MalOptions(statuses = false)).syncAll()
        assertEquals(listOf("100 num_chapters_read=3"), patches.toList())
        // Estado local sin traer el de MyAnimeList, ni enviarlo.
        assertEquals(ReadingStatus.COMPLETED.name, lib("m1")!!.status)
        patches.clear()
        myList = malList(malItem(100, "Obra", "reading", 1))
        db.malLinkDao().upsert(MalLinkEntity(w("m1"), 100, "Obra", 1, 1, account = 1, syncedStatus = "READING"))
        syncWith(MalOptions(chapters = false)).syncAll()
        assertEquals(listOf("100 status=completed"), patches.toList())
    }

    /** «Traer cambios» apagado: lo de MyAnimeList no cambia Shiori, y los capítulos allí nunca bajan. */
    @Test fun importOffKeepsShioriAsItIs() = runBlocking {
        addToLibrary("m1", "Obra", ReadingStatus.READING, 1)
        completed("m1", "1")
        myList = malList(malItem(100, "Obra", "dropped", 8))
        db.malLinkDao().upsert(MalLinkEntity(w("m1"), 100, "Obra", 1, 1, account = 1, syncedStatus = "READING"))
        syncWith(MalOptions(importRemote = false)).syncAll()
        assertEquals(ReadingStatus.READING.name, lib("m1")!!.status)
        // Se envía el estado de Shiori, pero no los capítulos (no se reducen de 8 a 1).
        assertEquals(listOf("100 status=reading"), patches.toList())
        // Abrir la ficha no marca los 8 capítulos de MyAnimeList.
        syncWith(MalOptions(importRemote = false)).applyProgress("m1", chapters("m1", 10))
        assertEquals(1, db.progressDao().completedFor(w("m1")).size)
    }

    /** Varias obras con el mismo título: se propone una, no se vincula ni se envía nada hasta confirmarla. */
    @Test fun ambiguousTitleAsksForConfirmation() = runBlocking {
        addToLibrary("m1", "Horizon", ReadingStatus.READING, 1)
        searchResult = """{"data":[{"node":{"id":104,"title":"Horizon","media_type":"manga"}},{"node":{"id":105,"title":"Horizon","media_type":"manga"}},{"node":{"id":106,"title":"Horizon","media_type":"light_novel"}}]}"""
        sync.pushNow(w("m1"))
        val link = db.malLinkDao().get(w("m1"))!!
        assertEquals(0, link.malId)
        assertEquals(104, link.proposedMalId)
        assertTrue(patches.isEmpty())
        assertEquals(listOf("Horizon"), sync.state.value.let { sync.refreshQueue(); sync.state.value.toConfirm })
        // El usuario confirma: se vincula y se añade a su lista.
        byId[104] = """{"id":104,"title":"Horizon","media_type":"manga"}"""
        assertTrue(sync.confirmProposal("m1"))
        assertEquals(104, db.malLinkDao().get(w("m1"))!!.malId)
        assertEquals(listOf("104 status=reading"), patches.toList())
    }

    @Test fun rejectedProposalIsNotOfferedAgain() = runBlocking {
        addToLibrary("m1", "Horizon", ReadingStatus.READING, 1)
        searchResult = """{"data":[{"node":{"id":104,"title":"Horizon","media_type":"manga"}},{"node":{"id":105,"title":"Horizon","media_type":"manga"}}]}"""
        sync.pushNow(w("m1"))
        sync.rejectProposal("m1")
        assertEquals(-104, db.malLinkDao().get(w("m1"))!!.proposedMalId)
        // Al volver a buscar (pasada una semana) no se propone la misma.
        db.malLinkDao().upsert(db.malLinkDao().get(w("m1"))!!.copy(checkedAt = 0))
        sync.pushNow(w("m1"))
        assertEquals(-104, db.malLinkDao().get(w("m1"))!!.proposedMalId)
        assertEquals(0, db.malLinkDao().get(w("m1"))!!.malId)
    }

    @Test fun titleMatchRules() {
        fun e(id: Int, title: String, type: String = "manga") = com.mangamanhwa.app.data.mal.MalEntry(id, title, emptyList(), null, 0, mediaType = type)
        val names = setOf(com.mangamanhwa.app.ui.explore.normalizeTitle("The Horizon"))
        assertTrue(MalSync.titleMatch(listOf(e(1, "The Horizon", "manhwa")), names, "ko") is com.mangamanhwa.app.data.mal.TitleMatch.Sure)
        // Origen desconocido: no contradice.
        assertTrue(MalSync.titleMatch(listOf(e(1, "The Horizon", "manhwa")), names, null) is com.mangamanhwa.app.data.mal.TitleMatch.Sure)
        // El tipo no cuadra con el país de origen: dudosa.
        assertTrue(MalSync.titleMatch(listOf(e(1, "The Horizon", "manga")), names, "ko") is com.mangamanhwa.app.data.mal.TitleMatch.Doubtful)
        // Las novelas no cuentan.
        assertEquals(com.mangamanhwa.app.data.mal.TitleMatch.None, MalSync.titleMatch(listOf(e(1, "The Horizon", "novel")), names, "ko"))
        assertTrue(MalSync.titleMatch(listOf(e(1, "The Horizon", "manhwa"), e(2, "The Horizon", "novel")), names, "ko") is com.mangamanhwa.app.data.mal.TitleMatch.Sure)
        // Dos cómics con el mismo título: dudosa.
        assertTrue(MalSync.titleMatch(listOf(e(1, "The Horizon", "manhwa"), e(2, "The Horizon", "manhwa")), names, "ko") is com.mangamanhwa.app.data.mal.TitleMatch.Doubtful)
        assertEquals(com.mangamanhwa.app.data.mal.TitleMatch.None, MalSync.titleMatch(listOf(e(1, "Otra")), names, "ko"))
    }

    /** Sin conexión: queda pendiente, se avisa para enviarlo al volver la conexión, y se envía una sola vez. */
    @Test fun failedPushStaysPendingAndIsSentLater() = runBlocking {
        var scheduled = 0
        val s = syncWith(MalOptions(), onPending = { scheduled++ })
        addToLibrary("m1", "Obra", ReadingStatus.READING, 1)
        completed("m1", "1", "2")
        db.malLinkDao().upsert(MalLinkEntity(w("m1"), 777, "Obra", 0, 1, account = 1))
        // MyAnimeList no responde para esta obra (el simulador da 503 a lo desconocido… aquí, a la obra 777).
        val failing = MalSync(
            context, MalClient(context, OkHttpClient.Builder().addInterceptor { chain ->
                if (chain.request().method == "PATCH") throw java.net.UnknownHostException("sin red")
                chain.proceed(chain.request())
            }.addInterceptor { chain -> client.newCall(chain.request()).execute() }.build(), FakeTokenCipher()),
            db, repository, CoroutineScope(Dispatchers.Unconfined), spacingMs = 0,
            optionsOf = { MalOptions() }, onPending = { scheduled++ },
        )
        failing.schedulePush(listOf(w("m1")))
        kotlinx.coroutines.delay(5_000)
        assertTrue(db.malLinkDao().get(w("m1"))!!.dirty)
        assertEquals(1, scheduled)
        assertEquals(1, failing.state.value.pending)
        assertTrue(failing.state.value.errors.single(), failing.state.value.errors.single().contains("sin conexión"))
        // Vuelve la conexión: se envía, y repetirlo no envía nada más.
        assertEquals(0, s.pushPending())
        assertEquals(listOf("777 status=reading&num_chapters_read=2"), patches.toList())
        assertEquals(0, s.pushPending())
        assertEquals(1, patches.size)
        assertEquals(0, s.state.value.pending)
    }

    /** Lo pendiente de otra cuenta nunca se envía a la conectada. */
    @Test fun pendingOfAnotherAccountIsNeverSent() = runBlocking {
        addToLibrary("m1", "Obra", ReadingStatus.READING, 1)
        completed("m1", "1")
        db.malLinkDao().upsert(MalLinkEntity(w("m1"), 100, "Obra", 0, 1, dirty = true, account = 2))
        assertEquals(0, sync.pushPending())
        sync.pushNow(w("m1"))
        assertTrue(patches.isEmpty())
        assertTrue(db.malLinkDao().get(w("m1"))!!.dirty)
    }

    /**
     * Auditoría v1.0.62 §8: al proponer una fuente mejor se comparan todas las candidatas y gana la mejor
     * según el comparador, no la del número más alto: «alta» llega al 125 pero solo tiene 11 capítulos y
     * no tiene el siguiente (101); «buena» tiene del 1 al 120.
     */
    @Test fun proposalUsesTheRankingNotTheHighestNumber() = runBlocking {
        put(LibraryEntity("ext:7:/corta", "Obra R", null, "ko", ReadingStatus.READING.name, 5, 10, latestChapter = 8.0, lastCheckedAt = 1))
        db.malLinkDao().upsert(MalLinkEntity(w("ext:7:/corta"), 510, "Obra R", 100, 1, syncedStatus = "READING", account = 1))
        myList = malList(malItem(510, "Obra R", "reading", read = 100))
        providers.extension["Obra R"] = listOf(work("ext:7:/corta", "Obra R"), work("ext:7:/alta", "Obra R"), work("ext:7:/buena", "Obra R"))
        providers.chapters["ext:7:/corta"] = chapters("ext:7:/corta", 8)
        providers.chapters["ext:7:/alta"] = chapters("ext:7:/alta", 10) +
            Chapter(id = "ext:7:/alta-125", mangaId = "ext:7:/alta", number = "125", title = null, volume = null, language = "es", pages = 10, publishedAt = null, groups = emptyList())
        providers.chapters["ext:7:/buena"] = chapters("ext:7:/buena", 120)

        importer.importList()

        val check = db.sourceCheckDao().get(w("ext:7:/corta"))!!
        assertEquals("SUGGESTED", check.outcome)
        assertEquals("ext:7:/buena", check.suggestion!!.id)
        assertTrue("comparó las dos", providers.chapterCalls.containsAll(listOf("ext:7:/alta", "ext:7:/buena")))
    }

    /** Sin fuente, se para en la primera que basta (no se piden más obras de las necesarias). */
    @Test fun quickLocationStopsAtTheFirstSufficientSource() = runBlocking {
        myList = malList(malItem(520, "Obra Q", "reading", read = 50))
        providers.extension["Obra Q"] = listOf(work("ext:7:/q1", "Obra Q"), work("ext:7:/q2", "Obra Q"))
        providers.chapters["ext:7:/q1"] = chapters("ext:7:/q1", 60)
        providers.chapters["ext:7:/q2"] = chapters("ext:7:/q2", 200)

        importer.importList()

        assertEquals("ext:7:/q1", lib(MalIds.of(520))!!.sourceId)
        assertFalse("no hizo falta comprobar la segunda", "ext:7:/q2" in providers.chapterCalls)
    }

    /** Auditoría v1.0.62 P0: la novela con el mismo título no se vincula aunque tenga más capítulos. */
    @Test fun novelIsNeverLinkedAsSource() = runBlocking {
        myList = malList(malItem(530, "Obra N", "reading", read = 5))
        providers.extension["Obra N"] = listOf(work("ext:7:/novela", "Obra N"))
        providers.details["ext:7:/novela"] = work("ext:7:/novela", "Obra N (Novela)")
        providers.chapters["ext:7:/novela"] = chapters("ext:7:/novela", 211)

        importer.importList()

        assertEquals(null, lib(MalIds.of(530))?.sourceId)
        assertFalse("ni se piden sus capítulos", "ext:7:/novela" in providers.chapterCalls)
    }
}

package com.mangamanhwa.app.data

import android.content.Context
import androidx.room.Room
import com.mangamanhwa.app.data.backup.BackupManager
import com.mangamanhwa.app.data.bookmarks.BookmarkEntity
import com.mangamanhwa.app.data.bookmarks.ChapterNoteEntity
import com.mangamanhwa.app.data.download.AutoDownloadEntity
import com.mangamanhwa.app.data.download.DownloadEntity
import com.mangamanhwa.app.data.download.DownloadManager
import com.mangamanhwa.app.data.extensions.ExtensionCatalog
import com.mangamanhwa.app.data.extensions.ExtensionManager
import com.mangamanhwa.app.data.extensions.ExtensionRepoClient
import com.mangamanhwa.app.data.extensions.SourceInfo
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.local.ChapterProgressEntity
import com.mangamanhwa.app.data.local.ChapterReadEntity
import com.mangamanhwa.app.data.local.HistoryEntity
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.data.mal.MalClient
import com.mangamanhwa.app.data.mal.MalLinkEntity
import com.mangamanhwa.app.data.mal.MalSync
import com.mangamanhwa.app.data.mal.ReadingProviders
import com.mangamanhwa.app.data.ratings.RatingStore
import com.mangamanhwa.app.data.remote.MangaDexApi
import com.mangamanhwa.app.data.reviews.ReviewStore
import com.mangamanhwa.app.data.reviews.WorkReviewEntity
import com.mangamanhwa.app.data.works.WorkRemoval
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Collections

/**
 * M3 §19–22 (pruebas de aceptación 22–30 de §24, en lo que toca a reseñas y a quitar obras): reseñas (crear,
 * editar, borrar, spoilers, fechas), quitar una obra de Shiori, de MyAnimeList o de los dos (con fallos de red
 * que no se dan por hechos, reintento y protección contra reimportaciones), borrar todos los datos de una
 * obra sin tocar las demás, copias de seguridad y migración. MyAnimeList es un servidor simulado (sin internet).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReviewsRemovalM3Test {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val json = Json { ignoreUnknownKeys = true }
    private lateinit var db: AppDatabase
    private lateinit var manager: ExtensionManager
    private lateinit var repository: MangaRepository
    private lateinit var settings: SettingsRepository
    private lateinit var downloads: DownloadManager
    private lateinit var sync: MalSync
    private lateinit var removal: WorkRemoval
    private var now = 1_000_000L

    /** Lo que se envió a MyAnimeList: "PATCH 42 status=…", "DELETE 42". */
    private val sent = Collections.synchronizedList(mutableListOf<String>())
    private var myList = """{"data":[]}"""

    /** MyAnimeList falla al quitar: 0 = responde bien; 503 = error del servidor; -1 = sin conexión. */
    private var deleteFails = 0

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val url = request.url
        fun reply(code: Int, body: String) = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code)
            .message(if (code == 200) "OK" else "No").body(body.toResponseBody("application/json".toMediaType())).build()
        when {
            request.method == "DELETE" -> {
                if (deleteFails == -1) throw java.net.UnknownHostException("sin red")
                if (deleteFails > 0) return@addInterceptor reply(deleteFails, "")
                sent += "DELETE ${url.pathSegments[2]}"
                reply(200, "")
            }
            request.method == "PATCH" -> {
                val form = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
                sent += "PATCH ${url.pathSegments[2]} $form"
                reply(200, "{}")
            }
            url.encodedPath.endsWith("/users/@me/mangalist") -> reply(200, myList)
            url.encodedPath.endsWith("/users/@me") -> reply(200, """{"id":1,"name":"lector"}""")
            url.host.contains("myanimelist") -> reply(200, """{"data":[]}""")
            else -> throw java.net.UnknownHostException("sin red")
        }
    }.build()

    /** Proveedores de lectura vacíos (no se busca dónde leer). */
    private class NoProviders : ReadingProviders {
        override suspend fun mangaDexSearch(title: String) = emptyList<Manga>()
        override suspend fun mangaDexReadable(ids: List<String>) = emptyMap<String, Boolean>()
        override suspend fun mangaDexLookup(titles: List<String>): MdLookup? = null
        override suspend fun mangaDexTitles(query: String) = emptyList<MdLookup>()
        override suspend fun extensionSources() = emptyList<SourceInfo>()
        override suspend fun searchSources(sources: List<SourceInfo>, query: String) = emptyList<Pair<SourceInfo, List<Manga>>>()
        override suspend fun details(manga: Manga) = manga
        override suspend fun chapters(manga: Manga): List<Chapter>? = null
    }

    @Before fun setUp() = runBlocking {
        runCatching {
            androidx.work.WorkManager.initialize(context, androidx.work.Configuration.Builder().setExecutor { }.setTaskExecutor { }.build())
        }
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        context.getSharedPreferences(MalClient.PREFS, Context.MODE_PRIVATE).edit()
            .putString("access", "a").putString("refresh", "r").putString("user", "lector")
            .putLong("expires", System.currentTimeMillis() + 3_600_000).commit()
        manager = ExtensionManager(context, ExtensionRepoClient(client, json), client).also { it.start() }
        withTimeout(20_000) { manager.ready.first { it } }
        downloads = DownloadManager(context, db)
        repository = MangaRepository(MangaDexApi(client, json), db, ExtensionCatalog(manager), downloads = downloads)
        settings = SettingsRepository(context)
        sync = MalSync(context, MalClient(context, client, FakeTokenCipher()), db, repository, CoroutineScope(Dispatchers.Unconfined), NoProviders(), spacingMs = 0)
        sync.client.accountId()
        removal = repository.removal(sync)
    }

    @After fun tearDown() {
        db.close()
        context.getSharedPreferences(MalClient.PREFS, Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun manga(id: String, title: String) = Manga(id, title, null, "", null, null, null, emptyList(), emptyList())

    /** Una obra de la Biblioteca con de todo: progreso, historial, estadísticas, valoración, reseña, marcadores, notas y descargas. */
    private suspend fun fullWork(source: String, title: String, malId: Int = 0): String {
        val work = repository.setStatus(manga(source, title), ReadingStatus.READING, notify = false)
        db.progressDao().upsertAll(
            listOf(
                ChapterProgressEntity("$source-1", work, "1", 9, 10, true, 1, sourceId = source),
                ChapterProgressEntity("$source-2", work, "2", 4, 10, false, 2, sourceId = source),
            ),
        )
        db.historyDao().upsert(HistoryEntity("$source-2", work, title, null, "ko", "2", 4, 10, 2, sourceId = source))
        db.statsDao().upsertRead(ChapterReadEntity("$source-1", work, 1, sourceId = source))
        repository.ratings.setQuick(work, 8.5)
        repository.reviews.save(work, "Mi opinión", "Me gustó mucho el final.", spoiler = true)
        db.bookmarkDao().upsert(BookmarkEntity("b-$source", work, source, "$source-2", "2", null, 3, 10, createdAt = 1))
        db.bookmarkDao().upsertNote(ChapterNoteEntity("$source-1", work, source, "1", null, "nota", 1))
        db.downloadDao().upsert(
            listOf(DownloadEntity("$source-1", work, title, null, "ko", "1", null, null, "es", "", null, "DONE", 10, 10, bytes = 2_000_000, createdAt = 1, sourceId = source)),
        )
        db.autoDownloadDao().upsert(listOf(AutoDownloadEntity(work, source, enabledAt = 1)))
        if (malId > 0) db.malLinkDao().upsert(MalLinkEntity(work, malId, title, 1, checkedAt = 5, syncedStatus = "READING", malScore = 7, account = 1))
        return work
    }

    private fun malItem(id: Int, title: String) =
        "{\"node\":{\"id\":$id,\"title\":\"$title\",\"media_type\":\"manhwa\",\"authors\":[]}," +
            "\"list_status\":{\"status\":\"reading\",\"num_chapters_read\":1,\"score\":7,\"updated_at\":\"2030-01-01T00:00:00+00:00\"}}"

    // ---- §24.22: reseñas (crear, editar, borrar) con fechas ----

    @Test fun t22_reviewsCreateEditDelete() = runBlocking {
        val store = ReviewStore(db) { now }
        val work = repository.works.ensure("md1", "Obra", null, "ko")
        val other = repository.works.ensure("md2", "Otra", null, "ko")
        // Sin texto no hay reseña (no se crea una vacía).
        assertFalse(store.save(work, "Título", "   ", spoiler = false))
        assertNull(store.get(work))
        // Crear: el título vacío queda sin título; se recortan los espacios. No hace falta haber terminado la obra.
        assertTrue(store.save(work, "  ", "  Buena obra.  ", spoiler = false))
        val created = store.get(work)!!
        assertNull(created.title)
        assertEquals("Buena obra.", created.text)
        assertEquals(1_000_000L, created.createdAt)
        assertEquals(created.createdAt, created.updatedAt)
        // Guardar sin cambios no toca la fecha de edición.
        now += 1000
        store.save(work, null, "Buena obra.", spoiler = false)
        assertEquals(1_000_000L, store.get(work)!!.updatedAt)
        // Editar: cambia la de edición y no la de creación.
        now += 60_000
        store.save(work, "Reseña", "Mejor de lo que esperaba.", spoiler = true)
        val edited = store.get(work)!!
        assertEquals("Reseña", edited.title)
        assertTrue(edited.spoiler)
        assertEquals(1_000_000L, edited.createdAt)
        assertEquals(now, edited.updatedAt)
        // Una por obra: la otra obra tiene la suya, y borrar una no toca la otra ni la valoración.
        store.save(other, null, "Otra reseña.", spoiler = false)
        repository.ratings.setQuick(work, 7.0)
        assertTrue(store.delete(work))
        assertNull(store.get(work))
        assertEquals("Otra reseña.", store.get(other)!!.text)
        assertEquals(7.0, repository.ratings.get(work)!!.quick!!, 0.0)
        assertFalse(store.delete(work))
    }

    // ---- §24.23 y §24.24: spoilers y sin conexión (todo local, nada se envía) ----

    @Test fun t23_t24_spoilerFlagIsKeptAndNothingIsSent() = runBlocking {
        val work = fullWork("md1", "Obra", malId = 42)
        sent.clear()
        repository.reviews.save(work, "Final", "El protagonista muere.", spoiler = true)
        assertTrue(repository.reviews.get(work)!!.spoiler)
        repository.reviews.save(work, "Final", "El protagonista muere.", spoiler = false)
        assertFalse(repository.reviews.get(work)!!.spoiler)
        // Escribir y cambiar reseñas no envía nada a MyAnimeList (ni marca el vínculo para enviar).
        assertTrue(sent.isEmpty())
        assertFalse(db.malLinkDao().get(work)!!.dirty)
    }

    // ---- §24.27: quitar solo de Shiori conserva todo y no se vuelve a importar ----

    @Test fun t27a_removeFromShioriKeepsEverythingAndBlocksReimport() = runBlocking {
        val work = fullWork("md1", "Obra de prueba", malId = 42)
        val before = removal.data(work)
        assertTrue(before.inLibrary)
        assertNotNull(before.mal)
        assertEquals(
            listOf(
                "2 capítulos con progreso (1 terminado)", "1 entrada del historial", "1 capítulo leído en tus estadísticas",
                "Tu valoración", "Tu reseña", "1 marcador", "1 nota de capítulo", "1 capítulo descargado (2.0 MB)", "Su descarga automática",
            ).map { it.replace("2.0", String.format(java.util.Locale.getDefault(), "%.1f", 2.0)) },
            before.personalLines(),
        )
        sent.clear()
        val result = removal.remove(work, shiori = true, fromMal = false)
        assertTrue(result.shiori)
        assertFalse(result.malRequested)
        assertFalse(result.partial)
        // Fuera de la Biblioteca; todo lo demás, igual.
        assertNull(db.libraryDao().get(work))
        val after = removal.data(work)
        assertEquals(before.copy(inLibrary = false, mal = after.mal), after)
        assertTrue(db.malLinkDao().get(work)!!.keptOut)
        // En MyAnimeList no se tocó nada.
        assertTrue(sent.isEmpty())

        // «Importar mi lista» no la vuelve a traer aunque siga en la lista de MyAnimeList, y lo dice.
        myList = "{\"data\":[${malItem(42, "Obra de prueba")}]}"
        sync.importList()
        assertNull(db.libraryDao().get(work))
        assertTrue(sync.state.value.message.orEmpty().contains("1 obra que quitaste de Shiori no se volvió a añadir"))

        // Si la añades tú, vuelve con todo, y la importación ya la trata como una más.
        repository.setStatus(manga("md1", "Obra de prueba"), ReadingStatus.READING, notify = false)
        assertFalse(db.malLinkDao().get(work)!!.keptOut)
        assertEquals(before.copy(mal = removal.data(work).mal), removal.data(work))
    }

    // ---- §24.27: quitar solo de MyAnimeList no cambia nada en Shiori ni se vuelve a añadir sola ----

    @Test fun t27b_removeFromMalOnlyKeepsShioriAndIsNotReAdded() = runBlocking {
        val work = fullWork("md1", "Obra", malId = 42)
        val before = removal.data(work)
        sent.clear()
        val result = removal.remove(work, shiori = false, fromMal = true)
        assertTrue(result.malDone)
        assertFalse(result.shiori)
        assertEquals(listOf("DELETE 42"), sent.toList())
        // En Shiori todo sigue igual (también en la Biblioteca).
        assertNotNull(db.libraryDao().get(work))
        assertEquals(before.copy(mal = null), removal.data(work).copy(mal = null))
        val link = db.malLinkDao().get(work)!!
        assertTrue(link.offList)
        assertNull(link.syncedStatus)
        assertFalse(link.keptOut)
        // Sincronizar (con «añadir a la lista» activado) no la vuelve a añadir.
        sent.clear()
        myList = """{"data":[]}"""
        sync.syncAll()
        repository.setStatus(manga("md1", "Obra"), ReadingStatus.COMPLETED, notify = false)
        sync.pushPending()
        assertTrue(sent.none { it.startsWith("PATCH 42") })
        // Si vuelve a tu lista (la añadiste en MyAnimeList), se olvida la marca.
        myList = "{\"data\":[${malItem(42, "Obra")}]}"
        sync.syncAll()
        assertFalse(db.malLinkDao().get(work)!!.offList)
    }

    // ---- §24.27: un fallo de MyAnimeList no se da por hecho; resultado parcial y reintento seguro ----

    @Test fun t27c_malFailureIsReportedAndCanBeRetried() = runBlocking {
        val work = fullWork("md1", "Obra", malId = 42)
        // Solo de MyAnimeList, sin conexión: falla, se dice y no se marca nada.
        deleteFails = -1
        val offline = removal.remove(work, shiori = false, fromMal = true)
        assertFalse(offline.malDone)
        assertNotNull(offline.malError)
        assertFalse(db.malLinkDao().get(work)!!.offList)
        assertEquals("READING", db.malLinkDao().get(work)!!.syncedStatus)
        // De los dos, con MyAnimeList caído: Shiori sí, MyAnimeList no → parcial, con el motivo.
        deleteFails = 503
        val both = removal.remove(work, shiori = true, fromMal = true)
        assertTrue(both.shiori)
        assertTrue(both.partial)
        assertTrue(both.malError!!.contains("503"))
        assertNull(db.libraryDao().get(work))
        assertFalse(db.malLinkDao().get(work)!!.offList)
        // Los datos personales siguen (no se pidió borrarlos).
        assertTrue(removal.data(work).hasPersonalData)
        // Reintentar solo MyAnimeList (lo de Shiori no se repite): ahora sí.
        deleteFails = 0
        sent.clear()
        assertTrue(removal.removeFromMal(work).isSuccess)
        assertEquals(listOf("DELETE 42"), sent.toList())
        assertTrue(db.malLinkDao().get(work)!!.offList)
        // Reintentar otra vez no hace daño (MyAnimeList responde que ya no está: 404 cuenta como quitada).
        assertTrue(removal.removeFromMal(work).isSuccess)
    }

    // ---- §24.27: borrar todos los datos de una obra (consentimiento aparte) no toca ninguna otra ----

    @Test fun t27d_eraseAllDeletesOnlyThatWork() = runBlocking {
        val work = fullWork("md1", "Obra", malId = 42)
        val other = fullWork("md2", "Otra", malId = 43)
        val otherBefore = removal.data(other)
        sent.clear()
        val result = removal.remove(work, shiori = true, fromMal = false, erase = true)
        assertTrue(result.erased)
        val after = removal.data(work)
        assertFalse(after.inLibrary)
        assertFalse(after.hasPersonalData)
        assertTrue(after.personalLines().isEmpty())
        assertTrue(db.downloadDao().forManga(work).isEmpty())
        // Se conservan su identidad y el vínculo con MyAnimeList (sin enviar nada), marcado para no reimportarla.
        assertEquals(work, repository.works.workIdOf("md1"))
        assertEquals(42, db.malLinkDao().get(work)!!.malId)
        assertTrue(db.malLinkDao().get(work)!!.keptOut)
        assertTrue(sent.isEmpty())
        // La otra obra, intacta.
        assertEquals(otherBefore, removal.data(other))
        assertNotNull(db.libraryDao().get(other))

        // Volver a añadirla es decisión tuya y empieza limpia: no reaparece nada borrado, tampoco los capítulos que
        // MyAnimeList ya tenía como leídos al borrar.
        assertEquals(1, db.malLinkDao().get(work)!!.appliedRead)
        repository.setStatus(manga("md1", "Obra"), ReadingStatus.READING, notify = false)
        sync.applyProgress("md1", listOf(Chapter("md1-1", "md1", "1", null, null, "es", emptyList(), 10, null)))
        assertTrue(db.progressDao().forManga(work).isEmpty())
        // Control: en la otra obra (no borrada, sin progreso) lo leído en MyAnimeList sí se marca: la ruta está activa.
        db.progressDao().deleteForManga(other)
        sync.applyProgress("md2", listOf(Chapter("md2-1", "md2", "1", null, null, "es", emptyList(), 10, null)))
        assertTrue(db.progressDao().forManga(other).any { it.chapterId == "md2-1" && it.completed })
        assertNull(repository.ratings.get(work))
        assertNull(repository.reviews.get(work))
        assertFalse(removal.data(work).hasPersonalData)
        assertFalse(db.malLinkDao().get(work)!!.keptOut)
    }

    // ---- §24.25: MyAnimeList no se toca al quitar solo de Shiori ni al borrar las descargas ----

    @Test fun t25_libraryBulkRemoveKeepsDataAndMal() = runBlocking {
        val a = fullWork("md1", "Obra", malId = 42)
        val b = fullWork("md2", "Otra")
        val beforeA = removal.data(a)
        sent.clear()
        repository.removeFromLibrary(listOf("md1", "md2"))
        assertNull(db.libraryDao().get(a))
        assertNull(db.libraryDao().get(b))
        assertEquals(beforeA.copy(inLibrary = false, mal = null), removal.data(a).copy(mal = null))
        assertTrue(removal.data(b).hasPersonalData)
        assertTrue(db.malLinkDao().get(a)!!.keptOut)
        assertTrue(sent.isEmpty())
    }

    // ---- §24.26: cambiar de proveedor conserva valoración y reseña ----

    @Test fun t26_providerChangeKeepsPersonalData() = runBlocking {
        val work = fullWork("md1", "Obra")
        assertTrue(repository.moveToSource("md1", manga("md2", "Obra"), notify = false))
        assertEquals(work, repository.works.workIdOf("md2"))
        assertEquals(8.5, repository.ratings.get(work)!!.quick!!, 0.0)
        assertEquals("Me gustó mucho el final.", repository.reviews.get(work)!!.text)
        assertEquals("md2", db.libraryDao().get(work)!!.sourceId)
    }

    // ---- §24.28 y §24.29: copias con reseñas; las anteriores se siguen leyendo ----

    @Test fun t28_t29_backupsKeepReviews() = runBlocking {
        val work = fullWork("md1", "Obra de prueba", malId = 42)
        removal.removeFromShiori(work)
        val backups = BackupManager(context, db, settings, manager)
        val text = backups.encode(backups.build(full = true))
        assertTrue(text.contains("\"reviews\""))
        val decoded = backups.decode(text)
        assertEquals(db.reviewDao().all(), decoded.reviews)
        // La marca «la quitaste de Shiori» viaja con el vínculo.
        assertTrue(decoded.malLinks.single().keptOut)

        val other = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        try {
            val report = BackupManager(context, other, settings, manager).restoreData(decoded)
            assertEquals(1, report.reviews)
            assertTrue(report.lines().any { it == "1 reseña tuya recuperada" })
            val there = other.workDao().ref("md1")!!.workId
            val restored = ReviewStore(other).get(there)!!
            assertEquals("Mi opinión", restored.title)
            assertTrue(restored.spoiler)
            assertEquals(repository.reviews.get(work)!!.createdAt, restored.createdAt)
            assertTrue(other.malLinkDao().get(there)!!.keptOut)
            // Restaurar otra vez no duplica; lo editado después en el móvil no lo pisa una copia más antigua.
            BackupManager(context, other, settings, manager).restoreData(decoded)
            assertEquals(1, other.reviewDao().all().size)
            ReviewStore(other) { restored.updatedAt + 10_000 }.save(there, "Nueva", "Cambiada.", spoiler = false)
            BackupManager(context, other, settings, manager).restoreData(decoded)
            assertEquals("Cambiada.", ReviewStore(other).get(there)!!.text)
        } finally {
            other.close()
        }

        // Una copia de antes (sin reseñas) se lee y no quita las del móvil.
        val old = text.replace(Regex(",\"reviews\":\\[.*?]"), "")
        assertFalse(old.contains("\"reviews\""))
        val legacy = backups.decode(old)
        assertTrue(legacy.reviews.isEmpty())
        assertEquals(0, backups.restoreData(legacy).reviews)
        assertNotNull(repository.reviews.get(work))
        // Reseñas sin texto se ignoran sin romper la restauración.
        val broken = decoded.copy(reviews = listOf(WorkReviewEntity("w:x", null, "  ", createdAt = 1)))
        assertEquals(0, backups.restoreData(broken).reviews)
        assertNull(repository.reviews.get("w:x"))
    }

    // ---- §24.28 (aprobación de M3-5): una copia antigua puede devolver una obra quitada, sin sorpresas ----

    @Test fun t28b_oldBackupBringsARemovedWorkBackWithoutSurprises() = runBlocking {
        val work = fullWork("md1", "Obra de prueba", malId = 42)
        val other = fullWork("md2", "Otra")
        val backups = BackupManager(context, db, settings, manager)
        // La copia es de cuando la obra estaba en la Biblioteca.
        val old = backups.decode(backups.encode(backups.build(full = true)))
        removal.removeFromShiori(work)
        // Después de la copia cambias cosas en el móvil (más recientes que la copia).
        val later = System.currentTimeMillis() + 60_000
        RatingStore(db) { later }.setQuick(other, 3.0)
        ReviewStore(db) { later }.save(work, "Nueva", "Cambiada después.", spoiler = false)
        val downloadsBefore = db.downloadDao().all()
        val autoBefore = db.autoDownloadDao().all()
        sent.clear()

        backups.restoreData(old)
        // La obra vuelve a la Biblioteca con lo que tenía en la copia.
        assertNotNull(db.libraryDao().get(work))
        assertTrue(db.progressDao().forManga(work).isNotEmpty())
        // Lo más reciente del móvil no se pisa.
        assertEquals(3.0, repository.ratings.get(other)!!.quick!!, 0.0)
        assertEquals("Cambiada después.", repository.reviews.get(work)!!.text)
        // Ni descargas nuevas ni envíos a MyAnimeList.
        assertEquals(downloadsBefore, db.downloadDao().all())
        assertEquals(autoBefore, db.autoDownloadDao().all())
        assertTrue(sent.isEmpty())

        // Repetirla no duplica nada.
        val counts = listOf(db.libraryDao().getAll().size, db.ratingDao().all().size, db.reviewDao().all().size, db.progressDao().getAllProgress().size)
        backups.restoreData(old)
        assertEquals(counts, listOf(db.libraryDao().getAll().size, db.ratingDao().all().size, db.reviewDao().all().size, db.progressDao().getAllProgress().size))
        assertTrue(sent.isEmpty())
    }

    // ---- §24.30: migración 24 → 25, sin tocar nada ----

    @Test fun t30_migration24To25AddsReviewsAndMarksWithoutTouchingData() = runBlocking {
        val name = "migration-v25-test.db"
        context.deleteDatabase(name)
        Room.databaseBuilder(context, AppDatabase::class.java, name).build().apply {
            openHelper.writableDatabase.apply {
                execSQL("DROP TABLE work_reviews")
                // Los vínculos como eran en la v24 (sin las dos marcas).
                execSQL("DROP TABLE mal_links")
                execSQL(
                    "CREATE TABLE IF NOT EXISTS `mal_links` (`mangaId` TEXT NOT NULL, `malId` INTEGER NOT NULL, `malTitle` TEXT NOT NULL, " +
                        "`malChaptersRead` INTEGER NOT NULL, `checkedAt` INTEGER NOT NULL, `dirty` INTEGER NOT NULL, " +
                        "`appliedRead` INTEGER NOT NULL DEFAULT 0, `syncedStatus` TEXT, `malScore` INTEGER NOT NULL DEFAULT 0, " +
                        "`account` INTEGER, `proposedMalId` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`mangaId`))",
                )
                execSQL("INSERT INTO mal_links (mangaId, malId, malTitle, malChaptersRead, checkedAt, dirty, syncedStatus, malScore, account) VALUES ('w:1', 42, 'Obra', 3, 5, 0, 'READING', 8, 1)")
                execSQL(
                    "INSERT INTO chapter_progress (chapterId, mangaId, chapterNumber, lastPage, totalPages, completed, updatedAt, sourceId, pageOffset) " +
                        "VALUES ('c1', 'w:1', '1', 3, 4, 1, 5, 'md1', 0)",
                )
                execSQL("INSERT INTO work_ratings (workId, quick, quickAt, `primary`, createdAt, updatedAt) VALUES ('w:1', 7.5, 1, 'QUICK', 1, 1)")
                version = 24
            }
            close()
        }
        val migrated = Room.databaseBuilder(context, AppDatabase::class.java, name).addMigrations(AppDatabase.MIGRATION_24_25).build()
        try {
            assertEquals(25, migrated.openHelper.readableDatabase.version)
            val link = migrated.malLinkDao().get("w:1")!!
            assertEquals(42, link.malId)
            assertEquals(8, link.malScore)
            assertFalse(link.keptOut)
            assertFalse(link.offList)
            assertTrue(migrated.progressDao().get("c1")!!.completed)
            assertEquals(7.5, RatingStore(migrated).get("w:1")!!.quick!!, 0.0)
            assertTrue(migrated.reviewDao().all().isEmpty())
            ReviewStore(migrated).save("w:1", null, "Texto", spoiler = false)
            assertEquals("Texto", migrated.reviewDao().get("w:1")!!.text)
        } finally {
            migrated.close()
            context.deleteDatabase(name)
        }
        // Repetir la migración sobre una base que ya tiene las columnas no falla (no se pierde nada).
        val again = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            AppDatabase.MIGRATION_24_25.migrate(again.openHelper.writableDatabase)
        } finally {
            again.close()
        }
    }
}

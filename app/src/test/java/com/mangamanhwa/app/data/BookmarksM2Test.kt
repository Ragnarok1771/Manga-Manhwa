package com.mangamanhwa.app.data

import android.os.Looper
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import com.mangamanhwa.app.data.backup.BackupManager
import com.mangamanhwa.app.data.bookmarks.BookmarkStore
import com.mangamanhwa.app.data.extensions.ExtensionCatalog
import com.mangamanhwa.app.data.extensions.ExtensionManager
import com.mangamanhwa.app.data.extensions.ExtensionRepoClient
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.remote.MangaDexApi
import com.mangamanhwa.app.ui.reader.ReaderViewModel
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * M2 §13-14 (pruebas de aceptación 19-22 y 26 de §23): marcadores y notas. Fuente simulada (ninguna petición
 * real); la obra tiene 5 capítulos de 4 páginas.
 */
@RunWith(RobolectricTestRunner::class)
class BookmarksM2Test {
    private val context = RuntimeEnvironment.getApplication()
    private val json = Json { ignoreUnknownKeys = true }
    private lateinit var db: AppDatabase
    private lateinit var repository: MangaRepository
    private lateinit var settings: SettingsRepository
    private lateinit var manager: ExtensionManager
    private val opened = mutableListOf<ReaderViewModel>()

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val url = chain.request().url
        val path = url.encodedPath
        val body = when {
            path.startsWith("/at-home/server/") ->
                """{"baseUrl":"https://img.test","chapter":{"hash":"${url.pathSegments.last()}","data":["1.jpg","2.jpg","3.jpg","4.jpg"]}}"""
            path.endsWith("/feed") -> {
                val items = (1..5).joinToString(",") { n -> """{"id":"c$n","attributes":{"chapter":"$n","title":"Título $n","translatedLanguage":"es","pages":4}}""" }
                """{"data":[$items],"total":5}"""
            }
            path.startsWith("/manga/") -> """{"data":{"id":"md1","attributes":{"title":{"es":"Obra de prueba"},"originalLanguage":"ko"}}}"""
            else -> "{}"
        }
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }.build()

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        manager = ExtensionManager(context, ExtensionRepoClient(client, json), client).also { it.start() }
        runBlocking { withTimeout(20_000) { manager.ready.first { it } } }
        repository = MangaRepository(MangaDexApi(client, json), db, ExtensionCatalog(manager))
        settings = SettingsRepository(context)
        runBlocking { settings.setCompletion(CompletionMode.AUTO) }
    }

    @After fun tearDown() {
        opened.forEach { vm ->
            runCatching { androidx.lifecycle.ViewModelStore().apply { put("reader", vm) }.clear() }
        }
        val until = System.currentTimeMillis() + 15_000
        while (com.mangamanhwa.app.ui.reader.ProgressWriter.inFlight.get() > 0 && System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        db.close()
    }

    private fun reader(chapter: String, page: Int? = null, offset: Int = 0) =
        ReaderViewModel("md1", chapter, repository, settings, advanceIfRead = false, saved = SavedStateHandle(), openAtPage = page, openAtOffset = offset)
            .also { opened += it }

    private fun waitFor(what: String, done: () -> Boolean) {
        val until = System.currentTimeMillis() + 15_000
        while (!done()) {
            shadowOf(Looper.getMainLooper()).idle()
            check(System.currentTimeMillis() < until) { "No llegó: $what" }
            Thread.sleep(10)
        }
    }

    private fun ReaderViewModel.awaitChapter(id: String) =
        waitFor("capítulo $id") { state.value.chapter?.id == id && !state.value.loading }

    private val store get() = repository.bookmarks

    private fun workId(): String = runBlocking { repository.works.workIdOf("md1") }!!

    // 19: crear, ver, ir, editar la nota y borrar uno a uno, sin tocar el progreso ni lo leído.
    @Test fun t19_bookmarksCrud() {
        val r = reader("c2")
        r.awaitChapter("c2")
        waitFor("progreso al abrir") { runBlocking { repository.progress("c2") } != null }
        r.onPageChanged(2, 0)
        val progressBefore = runBlocking { repository.progress("c2") }!!
        var said: String? = null
        r.toggleBookmark { said = it }
        waitFor("marcador creado") { r.state.value.bookmarks.size == 1 }
        assertEquals("Marcador en la página 3", said)
        val b = r.state.value.bookmarks.single()
        assertEquals(workId(), b.workId)
        assertEquals("md1", b.sourceId)
        assertEquals("c2", b.chapterId)
        assertEquals(2, b.page)
        assertEquals(4, b.totalPages)
        assertEquals("2", b.chapterNumber)
        assertNotNull(r.bookmarkHere())
        // No se duplica en la misma página.
        val same = runBlocking { store.add(b.workId, "md1", "c2", "2", null, 2, 4) }
        assertEquals(b.id, same.id)
        // Otro en el capítulo 4.
        runBlocking { store.add(b.workId, "md1", "c4", "4", null, 0, 4) }
        waitFor("dos marcadores") { r.state.value.bookmarks.size == 2 }
        // Nota del marcador: escribir, cambiar y quitar.
        r.setBookmarkNote(b.id, "  Aquí aparece el personaje  ")
        waitFor("nota") { r.state.value.bookmarks.first { it.id == b.id }.note == "Aquí aparece el personaje" }
        r.setBookmarkNote(b.id, "")
        waitFor("nota quitada") { r.state.value.bookmarks.first { it.id == b.id }.note == null }
        // Ir al del capítulo 4 (misma fuente): se abre aquí, en su página.
        assertTrue(r.openBookmark(r.state.value.bookmarks.first { it.chapterId == "c4" }))
        r.awaitChapter("c4")
        assertEquals(0, r.state.value.startPage)
        // Borrar solo uno: el otro sigue.
        r.deleteBookmark(b.id)
        waitFor("borrado") { r.state.value.bookmarks.size == 1 }
        assertEquals("c4", r.state.value.bookmarks.single().chapterId)
        // Nada de esto marcó como leído ni cambió el progreso del capítulo 2.
        val progressAfter = runBlocking { repository.progress("c2") }!!
        assertFalse(progressAfter.completed)
        assertEquals(progressBefore.completed, progressAfter.completed)
        assertNull(runBlocking { db.statsDao().getRead("c2") })
        // El texto con el que se ve en las listas.
        assertEquals("Cap. 4 · Página 1 de 4", BookmarkStore.describe(r.state.value.bookmarks.single()))
    }

    // 20: en una tira larga se guarda la altura dentro de la página y se vuelve a ella.
    @Test fun t20_bookmarkInsideALongImageKeepsItsHeight() {
        val r = reader("c3")
        r.awaitChapter("c3")
        r.onPageChanged(1, 640)
        r.toggleBookmark()
        waitFor("marcador") { r.state.value.bookmarks.size == 1 }
        val b = r.state.value.bookmarks.single()
        assertEquals(1, b.page)
        assertEquals(640, b.pageOffset)
        assertEquals("Cap. 3 · Página 2 de 4 (hacia el 64 % de la página)", BookmarkStore.describe(b))
        // Otro más abajo en la misma página es otro marcador; casi a la misma altura, el mismo.
        val lower = runBlocking { store.add(b.workId, "md1", "c3", "3", null, 1, 4, pageOffset = 900) }
        assertTrue(lower.id != b.id)
        val near = runBlocking { store.add(b.workId, "md1", "c3", "3", null, 1, 4, pageOffset = 660) }
        assertEquals(b.id, near.id)
        // Abrir desde la ficha (navegación nueva con la página y la altura del marcador).
        val fromDetail = reader("c3", page = b.page, offset = b.pageOffset)
        fromDetail.awaitChapter("c3")
        assertEquals(1, fromDetail.state.value.startPage)
        assertEquals(640, fromDetail.state.value.startOffset)
        // Desde el propio lector, también a su altura.
        r.onPageChanged(3, 0)
        assertTrue(r.openBookmark(b))
        waitFor("reabierto en el marcador") { r.state.value.chapter?.id == "c3" && !r.state.value.loading && r.state.value.startPage == 1 }
        assertEquals(640, r.state.value.startOffset)
    }

    // 21: cambiar de fuente no traslada los marcadores: siguen en la suya y se abren allí.
    @Test fun t21_providerChangeKeepsTheOriginal() {
        val r = reader("c1")
        r.awaitChapter("c1")
        r.toggleBookmark()
        waitFor("marcador") { r.state.value.bookmarks.size == 1 }
        val work = workId()
        // Un marcador hecho en otra fuente de la misma obra (p. ej. antes de cambiarla).
        val other = runBlocking { store.add(work, "ext:otra-fuente", "ext-cap-7", "7", null, 5, 20) }
        waitFor("dos marcadores") { r.state.value.bookmarks.size == 2 }
        // La obra pasa a leerse en otra fuente: los marcadores no cambian de fuente ni de capítulo.
        runBlocking { db.libraryDao().get(work)?.let { db.libraryDao().upsert(it.copy(sourceId = "ext:otra-fuente")) } }
        val all = runBlocking { store.forWork(work) }
        assertEquals(setOf("md1", "ext:otra-fuente"), all.map { it.sourceId }.toSet())
        assertEquals(setOf("c1", "ext-cap-7"), all.map { it.chapterId }.toSet())
        // Desde el lector de md1, el de la otra fuente no se abre aquí (lo abre la pantalla con su fuente)...
        assertFalse(r.openBookmark(other))
        assertEquals("c1", r.state.value.chapter?.id)
        // ...y el de md1 sí.
        assertTrue(r.openBookmark(all.first { it.sourceId == "md1" }))
    }

    // 22: notas del capítulo: crear, ver, cambiar y borrar; privadas y con un límite de largo.
    @Test fun t22_chapterNotesCrud() {
        val r = reader("c2")
        r.awaitChapter("c2")
        waitFor("obra") { r.state.value.chapter != null }
        r.setChapterNote("Releer este capítulo")
        waitFor("nota") { r.state.value.chapterNote?.text == "Releer este capítulo" }
        val note = r.state.value.chapterNote!!
        assertEquals("c2", note.chapterId)
        assertEquals("md1", note.sourceId)
        assertEquals("2", note.chapterNumber)
        r.setChapterNote("Cambiada")
        waitFor("cambiada") { r.state.value.chapterNote?.text == "Cambiada" }
        assertEquals(note.createdAt, r.state.value.chapterNote!!.createdAt)
        // Otro capítulo no tiene nota; la del 2 sigue en la lista de la obra.
        r.openChapter("c3")
        r.awaitChapter("c3")
        assertNull(r.state.value.chapterNote)
        assertEquals(listOf("c2"), r.state.value.notes.map { it.chapterId })
        // Cambiarla desde otra parte (la ficha) y borrarla.
        r.setNoteOf(r.state.value.notes.single(), "x".repeat(BookmarkStore.MAX_NOTE + 50))
        waitFor("larga") { r.state.value.notes.single().text.length == BookmarkStore.MAX_NOTE }
        r.setNoteOf(r.state.value.notes.single(), "   ")
        waitFor("borrada") { r.state.value.notes.isEmpty() }
        assertNull(runBlocking { store.note("c2") })
        // No cuenta como leído.
        assertNull(runBlocking { db.statsDao().getRead("c2") })
    }

    // 26: van en las copias de seguridad, se restauran sin duplicar y sin perder lo del móvil; las copias
    // anteriores (sin marcadores) se siguen pudiendo restaurar.
    @Test fun t26_backupsKeepBookmarksAndNotes() = runBlocking {
        val work = repository.works.ensure("md1", "Obra de prueba", null, "ko")
        val b = store.add(work, "md1", "c2", "2", "Título 2", 1, 4, pageOffset = 300, note = "Mi nota")
        store.setChapterNote(work, "md1", "c3", "3", null, "Nota del 3")
        val backups = BackupManager(context, db, settings, manager)
        val text = backups.encode(backups.build(full = true))
        val decoded = backups.decode(text)
        assertEquals(listOf(b), decoded.bookmarks)
        assertEquals("Nota del 3", decoded.chapterNotes.single().text)
        // Nada de credenciales ni datos de cuenta en lo que se añade: solo esto.
        assertTrue(text.contains("\"bookmarks\""))

        // Otro móvil (base vacía): se restaura todo, con la obra relacionada.
        val other = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        try {
            val report = BackupManager(context, other, settings, manager).restoreData(decoded)
            assertEquals(2, report.bookmarks)
            assertTrue(report.lines().any { it.contains("marcadores y notas recuperados") })
            val restored = other.bookmarkDao().all().single()
            assertEquals(b.copy(workId = restored.workId), restored)
            assertEquals(restored.workId, other.workDao().ref("md1")?.workId)
            // Restaurar otra vez no duplica nada.
            BackupManager(context, other, settings, manager).restoreData(decoded)
            assertEquals(1, other.bookmarkDao().all().size)
            assertEquals(1, other.bookmarkDao().allNotes().size)
            // Lo cambiado después en el móvil no lo pisa una copia más antigua.
            BookmarkStore(other) { b.updatedAt + 10_000 }.setNote(restored.id, "Más nueva")
            BackupManager(context, other, settings, manager).restoreData(decoded)
            assertEquals("Más nueva", other.bookmarkDao().get(restored.id)?.note)
        } finally {
            other.close()
        }
        // Una copia de antes de M2 (sin estos campos) se lee y se restaura igual.
        val old = text.replace(Regex(",\"bookmarks\":\\[.*?],\"chapterNotes\":\\[.*?]"), "")
        assertFalse(old.contains("bookmarks"))
        val legacy = backups.decode(old)
        assertTrue(legacy.bookmarks.isEmpty())
        backups.restoreData(legacy)
        assertEquals(1, db.bookmarkDao().all().size)
    }

    // 26 (y §22): los ajustes del lector, generales y de cada obra, van en las copias; los de una obra siguen a
    // su obra aunque en el otro móvil tenga otra identidad, y lo que ese móvil ya tenía para la obra se respeta.
    // Lo propio del móvil (caché del lector) no viaja.
    @Test fun t26_backupsKeepReaderSettings() = runBlocking {
        val work = repository.works.ensure("md1", "Obra de prueba", null, "ko")
        settings.setReaderOption(ReaderOption.ORIENTATION, ReaderOrientation.LANDSCAPE.name)
        settings.setReaderOption(ReaderOption.BRIGHTNESS, "0.4")
        settings.setReaderOption(ReaderOption.MODE, ReaderMode.PAGED_RTL.name, work)
        settings.setReaderOption(ReaderOption.FIT, PageFit.WIDTH.name, work)
        val backups = BackupManager(context, db, settings, manager)
        val text = backups.encode(backups.build(full = true))
        assertTrue(text.contains("\"reader_orientation\":\"LANDSCAPE\""))
        assertTrue(text.contains("\"reader_brightness\":\"0.4\""))
        assertTrue(text.contains("\"reader_mode_$work\":\"PAGED_RTL\""))
        assertFalse(text.contains("reader_cache_mb"))
        val decoded = backups.decode(text)

        // Otro móvil donde la obra ya existe con otra identidad y con su propio ajuste de página.
        settings.setReaderOption(ReaderOption.ORIENTATION, null)
        settings.setReaderOption(ReaderOption.MODE, null, work)
        settings.setReaderOption(ReaderOption.FIT, null, work)
        val other = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        try {
            val there = com.mangamanhwa.app.data.works.WorkStore(other).ensure("md1", "Obra de prueba", null, "ko")
            assertTrue(there != work)
            settings.setReaderOption(ReaderOption.FIT, PageFit.HEIGHT.name, there)
            BackupManager(context, other, settings, manager).restoreData(decoded)
            val layers = settings.readerLayers(listOf(there))
            assertEquals(ReaderMode.PAGED_RTL.name, layers.work[ReaderOption.MODE])
            assertEquals(PageFit.HEIGHT.name, layers.work[ReaderOption.FIT])
            assertEquals(ReaderOrientation.LANDSCAPE.name, layers.general[ReaderOption.ORIENTATION])
            assertEquals("0.4", layers.general[ReaderOption.BRIGHTNESS])
            // La clave con la identidad de la copia, que aquí no es de ninguna obra, no se queda suelta.
            assertTrue(settings.readerLayers(listOf(work)).work.isEmpty())
        } finally {
            other.close()
            ReaderOption.entries.forEach { settings.setReaderOption(it, null) }
        }
    }

    // Migración 22 → 23: solo añade las dos tablas; lo que había sigue igual.
    @Test fun migration22To23AddsTablesWithoutTouchingData() = runBlocking {
        val name = "migration-v23-test.db"
        context.deleteDatabase(name)
        Room.databaseBuilder(context, AppDatabase::class.java, name).build().apply {
            openHelper.writableDatabase.apply {
                execSQL("DROP TABLE bookmarks")
                execSQL("DROP TABLE chapter_notes")
                execSQL(
                    "INSERT INTO chapter_progress (chapterId, mangaId, chapterNumber, lastPage, totalPages, completed, updatedAt, sourceId, pageOffset) " +
                        "VALUES ('c1', 'w:1', '1', 3, 4, 1, 5, 'md1', 0)",
                )
                version = 22
            }
            close()
        }
        val migrated = Room.databaseBuilder(context, AppDatabase::class.java, name).addMigrations(AppDatabase.MIGRATION_22_23, AppDatabase.MIGRATION_23_24, AppDatabase.MIGRATION_24_25).build()
        try {
            assertEquals(25, migrated.openHelper.readableDatabase.version)
            assertTrue(migrated.progressDao().get("c1")!!.completed)
            assertTrue(migrated.bookmarkDao().all().isEmpty())
            BookmarkStore(migrated).add("w:1", "md1", "c1", "1", null, 2, 4)
            assertEquals(1, migrated.bookmarkDao().forWork("w:1").size)
        } finally {
            migrated.close()
            context.deleteDatabase(name)
        }
    }
}

package com.mangamanhwa.app.ui.library

import android.os.Looper
import androidx.room.Room
import com.mangamanhwa.app.data.MangaRepository
import com.mangamanhwa.app.data.ReadingStatus
import com.mangamanhwa.app.data.SettingsRepository
import com.mangamanhwa.app.data.Today
import com.mangamanhwa.app.data.WorkFormat
import com.mangamanhwa.app.data.bookmarks.BookmarkEntity
import com.mangamanhwa.app.data.bookmarks.ChapterNoteEntity
import com.mangamanhwa.app.data.download.DownloadEntity
import com.mangamanhwa.app.data.download.DownloadState
import com.mangamanhwa.app.data.extensions.ExtensionCatalog
import com.mangamanhwa.app.data.extensions.ExtensionManager
import com.mangamanhwa.app.data.extensions.ExtensionRepoClient
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.local.ChapterProgressEntity
import com.mangamanhwa.app.data.local.ChapterReadEntity
import com.mangamanhwa.app.data.local.HistoryEntity
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.data.remote.MangaDexApi
import com.mangamanhwa.app.data.works.WorkEntity
import com.mangamanhwa.app.data.works.WorkRefEntity
import com.mangamanhwa.app.data.works.WorkTitleEntity
import com.mangamanhwa.app.ui.explore.normalizeTitle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * M3 §11–§13 (pruebas de aceptación 10–13 de §24): historial por días con «Leído» según el registro real,
 * búsqueda y filtro; borrar el historial no toca nada más; lo descargado sin contar lo que no está terminado;
 * y un Resumen que cuenta cada obra una vez, con el mismo formato y los mismos pendientes que la Biblioteca,
 * sin convertir lo desconocido en 0, y con accesos a cada grupo. Base de datos real en memoria, sin red.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LibraryHistoryResumenM3Test {
    private val context = RuntimeEnvironment.getApplication()
    private lateinit var db: AppDatabase
    private lateinit var repository: MangaRepository
    private lateinit var settings: SettingsRepository
    private val collectors = mutableListOf<Job>()

    private val today = Today.day.value
    private fun at(daysAgo: Long, hour: Int) =
        today.date.minusDays(daysAgo).atTime(hour, 0).atZone(today.zone).toInstant().toEpochMilli()
    private val now = at(0, 12)

    private fun entry(id: String, title: String, status: ReadingStatus, language: String?, latest: Double?, genres: String = "") =
        LibraryEntity(
            mangaId = id, title = title, coverUrl = null, originalLanguage = language, status = status.name,
            addedAt = now, updatedAt = now, latestChapter = latest, genres = genres, sourceId = "md-$id",
        )

    private fun history(id: String, title: String, chapter: String, lastPage: Int, readAt: Long, source: String = "md-$id") =
        HistoryEntity(
            chapterId = "$id-$source-c$chapter", mangaId = id, title = title, coverUrl = null, originalLanguage = "ko",
            chapterNumber = chapter, lastPage = lastPage, totalPages = 20, readAt = readAt, sourceId = source,
        )

    private fun progress(h: HistoryEntity, completed: Boolean) =
        ChapterProgressEntity(h.chapterId, h.mangaId, h.chapterNumber, h.lastPage, h.totalPages, completed, h.readAt, h.sourceId)

    private fun download(id: String, chapter: String, state: DownloadState, bytes: Long, source: String = "md-$id") = DownloadEntity(
        chapterId = "$id-$source-c$chapter", mangaId = id, mangaTitle = id, coverUrl = null, originalLanguage = "ko",
        chapterNumber = chapter, chapterVolume = null, chapterTitle = null, language = "es", groups = "", publishedAt = null,
        state = state.name, pagesDone = 1, pageCount = 1, bytes = bytes, createdAt = now, sourceId = source,
    )

    // Torre: dos capítulos hoy (el último, abierto hasta la última página pero sin constar como leído), uno ayer.
    private val towerToday2 = history("w:tower", "Torre del Dios", "12", 19, at(0, 11))
    private val towerToday1 = history("w:tower", "Torre del Dios", "11", 19, at(0, 10))
    private val towerYesterday = history("w:tower", "Torre del Dios", "10", 19, at(1, 21))
    // Solo: terminado hoy desde otra fuente de la misma obra.
    private val soloToday = history("w:solo", "Solo Leveling", "150", 19, at(0, 9), source = "ac-solo")
    // Una obra que ya no está en la Biblioteca, hace 10 días, a medias.
    private val oldOne = history("w:gone", "Obra Antigua", "3", 4, at(10, 18))

    @Before fun setUp() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val offline = OkHttpClient.Builder().addInterceptor { throw java.net.UnknownHostException("sin red") }.build()
        val manager = ExtensionManager(context, ExtensionRepoClient(offline, Json), offline).also { it.start() }
        withTimeout(20_000) { manager.ready.first { it } }
        repository = MangaRepository(MangaDexApi(offline, Json), db, ExtensionCatalog(manager))
        settings = SettingsRepository(context)

        db.libraryDao().upsert(entry("w:solo", "Solo Leveling", ReadingStatus.READING, "ko", 200.0, "Acción|Fantasía"))
        db.libraryDao().upsert(entry("w:tower", "Torre del Dios", ReadingStatus.READING, "ko", 50.0, "acción|Misterio|Webtoon"))
        db.libraryDao().upsert(entry("w:north", "Ánimas del Norte", ReadingStatus.PLANNED, null, null, "Romance"))
        db.libraryDao().upsert(entry("w:done", "Capítulo Final", ReadingStatus.COMPLETED, "zh", 80.0))

        // Solo Leveling: una sola obra con dos fuentes y MyAnimeList (referencias vinculadas, no obras aparte).
        db.workDao().insertWork(WorkEntity("w:solo", "Solo Leveling", createdAt = now))
        listOf(
            WorkRefEntity("md-w:solo", "w:solo", "mangadex", "READ", addedAt = now),
            WorkRefEntity("ac-solo", "w:solo", "ext.ac", "READ", addedAt = now),
            WorkRefEntity("mal:1", "w:solo", "mal", "META", addedAt = now),
        ).forEach { db.workDao().insertRef(it) }
        db.workTitleDao().upsertAll(listOf(WorkTitleEntity("w:tower", normalizeTitle("Kami no Tō"), "Kami no Tō", WorkTitleEntity.USER, now)))

        listOf(towerToday2, towerToday1, towerYesterday, soloToday, oldOne).forEach { db.historyDao().upsert(it) }
        db.progressDao().upsertAll(
            listOf(
                progress(towerToday2, completed = false),
                progress(towerToday1, completed = true),
                progress(towerYesterday, completed = true),
                progress(soloToday, completed = true),
            ),
        )
        // Capítulo 80 de la completada: está al día.
        db.progressDao().upsertAll(listOf(ChapterProgressEntity("w:done-c80", "w:done", "80", 19, 20, true, now)))

        db.downloadDao().upsert(
            listOf(
                download("w:solo", "149", DownloadState.DONE, 3_000_000),
                download("w:solo", "150", DownloadState.DONE, 2_000_000, source = "ac-solo"),
                download("w:solo", "151", DownloadState.FAILED, 700_000),
                download("w:tower", "13", DownloadState.QUEUED, 0),
            ),
        )
    }

    @After fun tearDown() {
        collectors.forEach { it.cancel() }
        db.close()
    }

    private fun await(what: String, done: () -> Boolean) {
        val limit = System.nanoTime() + 20_000_000_000L
        while (!done()) {
            shadowOf(Looper.getMainLooper()).idle()
            if (System.nanoTime() > limit) throw AssertionError("No se cumplió: $what")
            Thread.sleep(2)
        }
    }

    private fun viewModel(): LibraryViewModel {
        val vm = LibraryViewModel(repository, settings)
        collectors += CoroutineScope(Dispatchers.Main).launch { vm.state.collect {} }
        collectors += CoroutineScope(Dispatchers.Main).launch { vm.history.collect {} }
        collectors += CoroutineScope(Dispatchers.Main).launch { vm.stats.collect {} }
        await("Biblioteca, historial y Resumen cargados") {
            vm.state.value.totalInLibrary == 4 && vm.history.value.total == 5 && vm.stats.value?.totalWorks == 4
        }
        return vm
    }

    private fun LibraryViewModel.historyIds() = history.value.days.flatMap { d -> d.entries.map { it.latest.chapterId } }

    // ---- §24.10 / §11 ----

    @Test fun t10_historyIsGroupedByLocalDayWithTheRealReadMark() = runBlocking {
        repository.formats.setManual("w:tower", WorkFormat.MANHUA)
        val vm = viewModel()
        await("formato manual aplicado") { vm.history.value.days.firstOrNull()?.entries?.any { it.format == "Manhua" } == true }
        val days = vm.history.value.days
        assertEquals(listOf("Hoy", "Ayer"), days.take(2).map { dayLabel(it.day, today.date) })
        assertEquals(3, days.size)

        val towerToday = days[0].entries.first { it.latest.mangaId == "w:tower" }
        assertEquals(towerToday2.chapterId, towerToday.latest.chapterId)
        assertEquals(2, towerToday.count)
        // Llegó a la última página pero no consta como leído: se dice la página, no «Leído».
        assertFalse(towerToday.latestCompleted)
        assertEquals("Capítulo 12 · Pág. 20/20", historyProgress(towerToday.latest, towerToday.latestCompleted))
        // El formato es el de la Biblioteca (aquí, el elegido a mano), no el deducido del idioma.
        assertEquals("Manhua", towerToday.format)

        val solo = days[0].entries.first { it.latest.mangaId == "w:solo" }
        assertTrue(solo.latestCompleted)
        assertEquals("Capítulo 150 · Leído", historyProgress(solo.latest, solo.latestCompleted))
        // Más reciente primero dentro del día.
        assertEquals(listOf("w:tower", "w:solo"), days[0].entries.map { it.latest.mangaId })

        // Marcarlo como leído (en el lector o a mano) cambia la marca al momento.
        db.progressDao().upsertAll(listOf(progress(towerToday2, completed = true)))
        await("Leído al momento") { vm.history.value.days[0].entries.first { it.latest.mangaId == "w:tower" }.latestCompleted }
    }

    @Test fun historySearchAndFilter() = runBlocking {
        val vm = viewModel()
        // Por un alias de la obra (no está en el título guardado en el historial), sin tildes ni mayúsculas.
        vm.setHistoryQuery("kami no to")
        await("búsqueda por alias") { vm.history.value.query == "kami no to" && vm.historyIds().toSet() == setOf(towerToday2.chapterId, towerYesterday.chapterId) }
        // Por el título guardado, también de obras que ya no están en la Biblioteca.
        vm.setHistoryQuery("ANTIGUA")
        await("búsqueda por título") { vm.historyIds() == listOf(oldOne.chapterId) }
        vm.setHistoryQuery("")

        vm.setHistoryFilter(HistoryFilter.COMPLETED)
        await("solo terminados") { vm.history.value.filter == HistoryFilter.COMPLETED && vm.historyIds().isNotEmpty() }
        assertEquals(setOf(towerToday1.chapterId, towerYesterday.chapterId, soloToday.chapterId), vm.historyIds().toSet())
        // El día de hoy de Torre muestra ahora su último capítulo terminado, con su marca.
        assertTrue(vm.history.value.days[0].entries.all { it.latestCompleted })

        vm.setHistoryFilter(HistoryFilter.IN_PROGRESS)
        await("solo a medias") { vm.history.value.filter == HistoryFilter.IN_PROGRESS }
        assertEquals(setOf(towerToday2.chapterId, oldOne.chapterId), vm.historyIds().toSet())

        vm.setHistoryQuery("nada que coincida")
        await("sin resultados") { vm.history.value.days.isEmpty() }
        // El historial no está vacío: hay entradas que no coinciden (la pantalla lo dice, no «aún no has leído»).
        assertEquals(5, vm.history.value.total)
    }

    // ---- §24.11 ----

    @Test fun t11_deletingHistoryKeepsProgressReadsBookmarksNotesAndDownloads() = runBlocking {
        db.statsDao().upsertRead(ChapterReadEntity(towerToday1.chapterId, "w:tower", towerToday1.readAt))
        db.bookmarkDao().upsert(BookmarkEntity("b1", "w:tower", "md-w:tower", towerToday2.chapterId, "12", null, 5, 20, createdAt = now))
        db.bookmarkDao().upsertNote(ChapterNoteEntity(towerToday2.chapterId, "w:tower", "md-w:tower", "12", null, "Nota privada", now))
        val vm = viewModel()
        val before = Snapshot.of(db)
        val readUpTo = vm.state.value.sections.flatMap { it.items }.associate { it.entry.mangaId to it.readUpTo }
        val chaptersRead = vm.stats.value!!.completedChapters

        // Quitar una entrada (todos los capítulos de esa obra ese día).
        vm.removeHistory(vm.history.value.days[0].entries.first { it.latest.mangaId == "w:tower" })
        await("entrada quitada") { vm.history.value.total == 3 }
        assertEquals(before, Snapshot.of(db))

        vm.clearHistory()
        await("historial vacío") { vm.history.value.total == 0 }
        assertEquals(before, Snapshot.of(db))
        assertEquals(1, db.statsDao().getAllReads().size)
        assertEquals("Nota privada", db.bookmarkDao().note(towerToday2.chapterId)?.text)
        // La Biblioteca y el Resumen siguen igual.
        assertEquals(readUpTo, vm.state.value.sections.flatMap { it.items }.associate { it.entry.mangaId to it.readUpTo })
        assertEquals(chaptersRead, vm.stats.value!!.completedChapters)
        assertEquals(4, vm.state.value.totalInLibrary)
    }

    private data class Snapshot(val progress: Int, val reads: Int, val bookmarks: Int, val notes: Int, val downloads: Int, val library: Int) {
        companion object {
            suspend fun of(db: AppDatabase) = Snapshot(
                db.progressDao().getAllProgress().size, db.statsDao().getAllReads().size, db.bookmarkDao().all().size,
                db.bookmarkDao().allNotes().size, db.downloadDao().observeAll().first().size, db.libraryDao().getAll().size,
            )
        }
    }

    // ---- M3 §21: quitar o borrar una obra deja Biblioteca, Historial, Descargas y Resumen coherentes ----

    @Test fun removingAndErasingAWorkKeepsTheTabsCoherent() = runBlocking {
        db.statsDao().upsertRead(ChapterReadEntity(soloToday.chapterId, "w:solo", soloToday.readAt))
        db.statsDao().upsertRead(ChapterReadEntity(towerToday1.chapterId, "w:tower", towerToday1.readAt))
        val vm = viewModel()
        val downloadsBefore = vm.stats.value!!.downloads
        val readBefore = vm.stats.value!!.completedChapters

        // Solo de Shiori: sale de la Biblioteca y del recuento del Resumen, pero su historial, sus descargas (en la
        // pestaña y en el Resumen) y sus capítulos leídos siguen, porque son tuyos y se conservan.
        repository.removal(null).removeFromShiori("w:solo")
        await("fuera de la Biblioteca y del Resumen") { vm.state.value.totalInLibrary == 3 && vm.stats.value?.totalWorks == 3 }
        assertEquals(5, vm.history.value.total)
        assertTrue(vm.historyIds().contains(soloToday.chapterId))
        assertEquals(downloadsBefore, vm.stats.value!!.downloads)
        assertEquals(mapOf("w:solo" to 2), repository.observeOfflineChapters().first())
        assertEquals(readBefore, vm.stats.value!!.completedChapters)

        // Borrar todos sus datos: desaparece también del historial, de las descargas y de los capítulos leídos;
        // las demás obras siguen igual.
        runCatching {
            androidx.work.WorkManager.initialize(context, androidx.work.Configuration.Builder().setExecutor { }.setTaskExecutor { }.build())
        }
        com.mangamanhwa.app.data.works.WorkRemoval(db, com.mangamanhwa.app.data.download.DownloadManager(context, db), null).eraseAll("w:solo")
        await("borrada del historial") { vm.history.value.total == 4 }
        // Su capítulo terminado (el 150) deja de contar; los de las demás, no.
        await("borrada del Resumen") { vm.stats.value?.downloads?.works == 0 && vm.stats.value?.completedChapters == readBefore - 1 }
        assertTrue(repository.observeOfflineChapters().first().isEmpty())
        assertEquals(3, vm.state.value.totalInLibrary)
        assertTrue(vm.historyIds().containsAll(listOf(towerToday2.chapterId, towerYesterday.chapterId, oldOne.chapterId)))
    }

    // ---- §24.12 / §12 ----

    @Test fun t12_downloadedSummaryCountsOnlyFinishedChapters() = runBlocking {
        val vm = viewModel()
        val d = vm.stats.value!!.downloads!!
        // Dos capítulos terminados de una misma obra (de dos fuentes); el fallido y el de la cola no cuentan.
        assertEquals(1, d.works)
        assertEquals(2, d.chapters)
        assertEquals(5_000_000L, d.bytes)
        // Los mismos números que la pestaña Descargas (que suma los capítulos terminados de cada obra).
        assertEquals(mapOf("w:solo" to 2), repository.observeOfflineChapters().first())
        // Al terminar el de la cola, cambia al momento.
        db.downloadDao().upsert(listOf(download("w:tower", "13", DownloadState.DONE, 1_000_000)))
        await("descarga nueva en el Resumen") { vm.stats.value?.downloads?.works == 2 }
        assertEquals(6_000_000L, vm.stats.value!!.downloads!!.bytes)
    }

    // ---- §24.13 / §13 ----

    @Test fun t13_resumenCountsEachWorkOnceAndMatchesTheLibrary() = runBlocking {
        repository.formats.setManual("w:tower", WorkFormat.MANHUA)
        val vm = viewModel()
        await("formato manual") { vm.stats.value?.byKind?.toMap()?.get("Manhua") == 2 }
        val s = vm.stats.value!!
        // Solo Leveling tiene dos fuentes y MyAnimeList: es una obra.
        assertEquals(4, s.totalWorks)
        assertEquals(vm.state.value.totalInLibrary, s.totalWorks)
        assertEquals(2, s.byStatus.toMap()[ReadingStatus.READING])
        // Formato: el mismo que la tarjeta y el filtro (Torre, corregida a mano a Manhua).
        assertEquals(listOf("Manhwa" to 1, "Manhua" to 2, "Otros" to 1), s.byKind)
        val counts = vm.state.value.counts
        s.byKind.forEach { (label, n) -> assertEquals(label, counts.byKind[KindFilter.entries.first { it.label == label }], n) }
        // Géneros sin formatos («Webtoon») ni repetidos por mayúsculas («acción» y «Acción»).
        assertEquals("Acción" to 2, s.topGenres.first())
        assertFalse(s.topGenres.any { it.first.equals("Webtoon", ignoreCase = true) })

        // Pendientes: Solo 200−150 = 50; Torre 50−11 = 39 (el 12 no consta como leído); Final al día; Norte sin dato.
        val p = s.pending!!
        assertEquals(89, p.chapters)
        assertEquals(2, p.works)
        assertEquals(1, p.upToDate)
        assertEquals(1, p.unknown)
        val sumOfCards = vm.state.value.sections.flatMap { it.items }.mapNotNull { it.pending }.sum()
        assertEquals(sumOfCards, p.chapters)
    }

    @Test fun resumenLinksOpenTheirGroupInTheLibrary() = runBlocking {
        val vm = viewModel()
        fun ids() = vm.state.value.sections.flatMap { s -> s.items.map { it.entry.mangaId } }.toSet()
        vm.setQuery("solo")
        vm.setDownloads(DownloadFilter.WITH_DOWNLOADS)

        vm.showGroup(LibraryGroup.Pending(PendingFilter.UNKNOWN))
        await("sin dato") { vm.state.value.filters.pending == PendingFilter.UNKNOWN }
        // Solo ese grupo: sin la búsqueda ni los filtros que hubiera.
        assertEquals("", vm.state.value.filters.query)
        assertEquals(DownloadFilter.ANY, vm.state.value.filters.downloads)
        assertEquals(setOf("w:north"), ids())

        vm.showGroup(LibraryGroup.Genre("ACCIÓN".lowercase()))
        await("género") { vm.state.value.filters.genres.isNotEmpty() }
        assertEquals(setOf("w:solo", "w:tower"), ids())

        vm.showGroup(LibraryGroup.Kind(KindFilter.OTHER))
        await("formato") { vm.state.value.filters.kind == KindFilter.OTHER }
        assertEquals(setOf("w:north"), ids())

        vm.showGroup(LibraryGroup.Status(ReadingStatus.COMPLETED))
        await("estado") { vm.state.value.filters.status == ReadingStatus.COMPLETED }
        assertEquals(setOf("w:done"), ids())

        vm.showGroup(LibraryGroup.Pending(PendingFilter.WITH_PENDING))
        await("con pendientes") { vm.state.value.filters.pending == PendingFilter.WITH_PENDING }
        assertEquals(vm.stats.value!!.pending!!.works, ids().size)
    }
}

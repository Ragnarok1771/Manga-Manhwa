package com.mangamanhwa.app.ui.library

import android.os.Looper
import androidx.room.Room
import com.mangamanhwa.app.data.LibraryLayout
import com.mangamanhwa.app.data.MangaRepository
import com.mangamanhwa.app.data.ReadingStatus
import com.mangamanhwa.app.data.SettingsRepository
import com.mangamanhwa.app.data.WorkFormat
import com.mangamanhwa.app.data.calendar.PubStatus
import com.mangamanhwa.app.data.calendar.WorkTrackingEntity
import com.mangamanhwa.app.data.download.DownloadEntity
import com.mangamanhwa.app.data.download.DownloadState
import com.mangamanhwa.app.data.extensions.ExtensionCatalog
import com.mangamanhwa.app.data.extensions.ExtensionManager
import com.mangamanhwa.app.data.extensions.ExtensionRepoClient
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.local.ChapterProgressEntity
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.data.remote.MangaDexApi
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
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * M3 §7–§10 (pruebas de aceptación 2–6 y 9 de §24, más el orden): estados con cantidades reales, búsqueda por
 * títulos alternativos, filtros combinables y su restablecimiento, orden con dirección que se recuerda (y va en
 * las copias), lo desconocido al final y no como 0, y la Biblioteca sin filtros de descubrimiento ni +18.
 * Con la base de datos real en memoria y el ViewModel de la pantalla (sin red: todo es local).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LibraryOrganizeM3Test {
    private val context = RuntimeEnvironment.getApplication()
    private lateinit var db: AppDatabase
    private lateinit var repository: MangaRepository
    private lateinit var settings: SettingsRepository
    private val collectors = mutableListOf<Job>()

    private val now = 1_760_000_000_000L
    private val day = 86_400_000L

    private fun entry(
        id: String,
        title: String,
        status: ReadingStatus,
        language: String? = "ko",
        latest: Double? = null,
        genres: String = "",
        addedAt: Long = now,
        lastChapterAt: Long? = null,
        source: String? = "md-$id",
    ) = LibraryEntity(
        mangaId = id, title = title, coverUrl = null, originalLanguage = language, status = status.name,
        addedAt = addedAt, updatedAt = addedAt, latestChapter = latest, genres = genres, lastChapterAt = lastChapterAt, sourceId = source,
    )

    private fun done(id: String, number: String, at: Long = now) =
        ChapterProgressEntity("$id-c$number", id, number, 19, 20, true, at)

    private fun downloaded(id: String, chapter: String) = DownloadEntity(
        chapterId = chapter, mangaId = id, mangaTitle = id, coverUrl = null, originalLanguage = "ko", chapterNumber = "1",
        chapterVolume = null, chapterTitle = null, language = "es", groups = "", publishedAt = null,
        state = DownloadState.DONE.name, pagesDone = 1, pageCount = 1, createdAt = now,
    )

    @Before fun setUp() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val offline = OkHttpClient.Builder().addInterceptor { throw java.net.UnknownHostException("sin red") }.build()
        val manager = ExtensionManager(context, ExtensionRepoClient(offline, Json), offline).also { it.start() }
        withTimeout(20_000) { manager.ready.first { it } }
        repository = MangaRepository(MangaDexApi(offline, Json), db, ExtensionCatalog(manager))
        settings = SettingsRepository(context)
        // Los ajustes viven en el mismo proceso que las demás pruebas: se parte del orden de siempre.
        settings.setLibrarySort(LibrarySort.UPDATED.name, false)
        settings.setLibraryLayout(LibraryLayout.GRID3)
        db.libraryDao().upsert(entry("w:solo", "Solo Leveling", ReadingStatus.READING, latest = 200.0, genres = "Acción|Fantasía", addedAt = now - 10 * day, lastChapterAt = now - day))
        db.libraryDao().upsert(entry("w:piece", "Pieza Única", ReadingStatus.READING, language = "ja", latest = 1100.0, genres = "Acción|Aventura", addedAt = now - 30 * day, lastChapterAt = now - 3 * day))
        db.libraryDao().upsert(entry("w:tower", "Torre del Dios", ReadingStatus.PAUSED, latest = 50.0, genres = "Fantasía|Misterio", addedAt = now - 5 * day))
        db.libraryDao().upsert(entry("w:mal", "Ánimas del Norte", ReadingStatus.PLANNED, language = null, latest = null, genres = "Romance", addedAt = now - 2 * day, source = null))
        db.libraryDao().upsert(entry("w:done", "Capítulo Final", ReadingStatus.COMPLETED, language = "zh", latest = 80.0, genres = "Romance|Drama", addedAt = now - 50 * day))
        db.progressDao().upsertAll(listOf(done("w:solo", "150", now - day), done("w:solo", "149", now - 2 * day), done("w:tower", "50", now - 7 * day), done("w:done", "80", now - 40 * day)))
        db.downloadDao().upsert(listOf(downloaded("w:tower", "t1"), downloaded("w:tower", "t2")))
    }

    @After fun tearDown() {
        collectors.forEach { it.cancel() }
        db.close()
    }

    /** Procesa la cola del hilo principal hasta que se cumpla [done]. */
    private fun await(what: String = "condición", done: () -> Boolean) {
        val limit = System.nanoTime() + 20_000_000_000L
        while (!done()) {
            shadowOf(Looper.getMainLooper()).idle()
            if (System.nanoTime() > limit) throw AssertionError("No se cumplió: $what")
            Thread.sleep(2)
        }
    }

    private fun viewModel(): LibraryViewModel {
        val vm = LibraryViewModel(repository, settings)
        // Como la pantalla abierta: alguien recoge el estado (si no, no se calcula).
        collectors += CoroutineScope(Dispatchers.Main).launch { vm.state.collect {} }
        collectors += CoroutineScope(Dispatchers.Main).launch { vm.stats.collect {} }
        await("Biblioteca cargada") { vm.state.value.loaded && vm.state.value.totalInLibrary == 5 }
        return vm
    }

    private fun LibraryViewModel.ids(): List<String> = state.value.sections.flatMap { s -> s.items.map { it.entry.mangaId } }

    private fun LibraryViewModel.item(id: String): LibraryItem = state.value.sections.flatMap { it.items }.first { it.entry.mangaId == id }

    // ---- §24.2 / §8: la Biblioteca es del usuario ----

    @Test fun t02_libraryKeepsEveryWorkWhatEverTheDiscoveryAndAdultFilters() = runBlocking {
        settings.setAdultFilter(com.mangamanhwa.app.data.AdultFilter.EXCLUDE)
        settings.setQuality(com.mangamanhwa.app.data.QualityFilters(hideNoCover = true, hideZeroChapters = true, hideUnchecked = true, hideUnknownFormat = true))
        db.libraryDao().upsert(entry("w:adult", "Obra para adultos", ReadingStatus.READING, genres = "Hentai"))
        val vm = LibraryViewModel(repository, settings)
        collectors += CoroutineScope(Dispatchers.Main).launch { vm.state.collect {} }
        await("seis obras") { vm.state.value.totalInLibrary == 6 }
        // Sin portada, sin formato conocido, sin capítulos, para adultos: todas siguen aquí.
        assertEquals(6, vm.state.value.resultCount)
        settings.setAdultFilter(com.mangamanhwa.app.data.AdultFilter.ALL)
        settings.setQuality(com.mangamanhwa.app.data.QualityFilters())
    }

    // ---- §24.3 / §7: estados con cantidades reales y al momento ----

    @Test fun t03_statusFilterWithRealCountsThatUpdateAtOnce() {
        val vm = viewModel()
        val counts = vm.state.value.counts.byStatus
        assertEquals(2, counts[ReadingStatus.READING])
        assertEquals(1, counts[ReadingStatus.PAUSED])
        assertEquals(1, counts[ReadingStatus.PLANNED])
        assertEquals(1, counts[ReadingStatus.COMPLETED])
        assertNull(counts[ReadingStatus.DROPPED])

        vm.setStatusFilter(ReadingStatus.READING)
        await { vm.state.value.filters.status == ReadingStatus.READING }
        assertEquals(setOf("w:solo", "w:piece"), vm.ids().toSet())

        // Cambiar el estado de una obra se ve al momento en la Biblioteca y en el Resumen.
        vm.setStatus("w:piece", ReadingStatus.DROPPED)
        await("estado cambiado") { vm.state.value.counts.byStatus[ReadingStatus.DROPPED] == 1 }
        assertEquals(listOf("w:solo"), vm.ids())
        await("Resumen al día") { vm.stats.value?.byStatus?.toMap()?.get(ReadingStatus.DROPPED) == 1 }
        assertEquals(1, vm.stats.value!!.byStatus.toMap()[ReadingStatus.READING])
    }

    // ---- §24.4: formatos y géneros ----

    @Test fun t04_formatFilterUsesTheFormatOnTheCardAndGenresNeedAllChosen() = runBlocking {
        val vm = viewModel()
        assertEquals("Manhwa", vm.item("w:solo").format)
        vm.setKind(KindFilter.MANGA)
        await { vm.state.value.filters.kind == KindFilter.MANGA }
        assertEquals(listOf("w:piece"), vm.ids())
        // Corregido a mano a manga: la tarjeta dice Manga y el filtro también la encuentra.
        repository.formats.setManual("w:solo", WorkFormat.MANGA)
        await("formato corregido") { vm.ids().toSet() == setOf("w:piece", "w:solo") }
        assertEquals("Manga", vm.item("w:solo").format)
        // Sin formato conocido: "Otros".
        vm.setKind(KindFilter.OTHER)
        await { vm.state.value.filters.kind == KindFilter.OTHER }
        assertEquals(listOf("w:mal"), vm.ids())
        vm.setKind(KindFilter.ALL)

        vm.setGenre("Acción", true)
        await { vm.state.value.filters.genres == setOf("Acción") }
        assertEquals(setOf("w:solo", "w:piece"), vm.ids().toSet())
        vm.setGenre("Fantasía", true)
        await { vm.state.value.filters.genres.size == 2 }
        assertEquals(listOf("w:solo"), vm.ids())
        // Los géneros del menú, de más a menos usados.
        assertEquals("Acción" to 2, vm.state.value.counts.genres.first())
    }

    // ---- §24.5: búsqueda por títulos alternativos y alias ----

    @Test fun t05_searchFindsAlternativeTitlesAndAliasesWithoutAccentsOrCase() = runBlocking {
        val vm = viewModel()
        db.workTitleDao().upsertAll(
            listOf(
                WorkTitleEntity("w:solo", normalizeTitle("Na Honjaman Level Up"), "Na Honjaman Level Up", WorkTitleEntity.MAL, now),
                WorkTitleEntity("w:tower", normalizeTitle("Kami no Tō"), "Kami no Tō", WorkTitleEntity.USER, now),
            ),
        )
        vm.setQuery("honjaman")
        await("alternativo") { vm.state.value.filters.query == "honjaman" && vm.ids() == listOf("w:solo") }
        vm.setQuery("KAMI NO TO")
        await("alias sin tildes ni mayúsculas") { vm.state.value.filters.query == "KAMI NO TO" && vm.ids() == listOf("w:tower") }
        vm.setQuery("animas")
        await("título principal sin tilde") { vm.state.value.filters.query == "animas" && vm.ids() == listOf("w:mal") }
        vm.setQuery("nada parecido")
        await { vm.state.value.filters.query == "nada parecido" }
        assertTrue(vm.ids().isEmpty())
    }

    // ---- §24.6: filtros combinados y restablecer ----

    @Test fun t06_filtersCombineAndClearingKeepsSearchAndSort() = runBlocking {
        val vm = viewModel()
        settings.setLibrarySort(LibrarySort.TITLE.name, true)
        vm.setQuery("o")
        vm.setStatusFilter(ReadingStatus.PAUSED)
        vm.setDownloads(DownloadFilter.WITH_DOWNLOADS)
        vm.setPending(PendingFilter.UP_TO_DATE)
        await { vm.state.value.filters.pending == PendingFilter.UP_TO_DATE && vm.state.value.filters.sort == LibrarySort.TITLE }
        assertEquals(listOf("w:tower"), vm.ids())
        assertEquals(2, vm.state.value.filters.extraCount)
        assertTrue(vm.state.value.filters.anyFilter)
        vm.setDownloads(DownloadFilter.WITHOUT_DOWNLOADS)
        await { vm.state.value.filters.downloads == DownloadFilter.WITHOUT_DOWNLOADS }
        assertTrue(vm.ids().isEmpty())

        vm.clearFilters()
        await { !vm.state.value.filters.anyFilter }
        val f = vm.state.value.filters
        assertEquals("o", f.query)
        assertEquals(LibrarySort.TITLE, f.sort)
        assertNull(f.status)
        assertEquals(DownloadFilter.ANY, f.downloads)
        assertEquals(PendingFilter.ANY, f.pending)
    }

    @Test fun publicationStatusFilterUsesTheSameStatusAsTheCalendar() = runBlocking {
        val vm = viewModel()
        assertEquals(PubStatus.UNKNOWN, vm.item("w:solo").pub)
        db.trackingDao().upsert(listOf(WorkTrackingEntity(workId = "w:solo", manualStatus = PubStatus.HIATUS.name)))
        await("estado de publicación") { vm.item("w:solo").pub == PubStatus.HIATUS }
        assertEquals(PubStatus.HIATUS, repository.tracking.pubStatus("w:solo"))
        vm.setPub(PubStatus.HIATUS)
        await { vm.state.value.filters.pub == PubStatus.HIATUS }
        assertEquals(listOf("w:solo"), vm.ids())
        assertEquals(1, vm.state.value.counts.byPub[PubStatus.HIATUS])
        assertEquals(4, vm.state.value.counts.byPub[PubStatus.UNKNOWN])
    }

    // ---- Capítulos pendientes, progreso y descargas (lo que se pinta en la tarjeta) ----

    @Test fun pendingProgressAndOfflineComeFromLocalDataAndUnknownIsNotZero() = runBlocking {
        val vm = viewModel()
        assertEquals(50, vm.item("w:solo").pending)
        assertEquals(0.75, vm.item("w:solo").progressFraction!!, 1e-9)
        assertEquals(0, vm.item("w:tower").pending)
        assertEquals(2, vm.item("w:tower").offlineChapters)
        assertEquals(1100, vm.item("w:piece").pending)
        // Sin fuente: no se sabe (no es 0).
        assertNull(vm.item("w:mal").pending)
        assertNull(vm.item("w:mal").progressFraction)
        // Lo leído en MyAnimeList cuenta si es más.
        val fromMal = LibraryItem(entry("x", "X", ReadingStatus.READING, latest = 30.0), null, malRead = 25, readInShiori = 10.0)
        assertEquals(5, fromMal.pending)
        // Terminar un capítulo se ve al momento.
        db.progressDao().upsert(done("w:solo", "151"))
        await("pendientes al día") { vm.item("w:solo").pending == 49 }
    }

    // ---- §9: orden ----

    private fun items(): List<LibraryItem> = listOf(
        LibraryItem(entry("a", "Beta", ReadingStatus.READING, latest = 10.0, addedAt = 3, lastChapterAt = 30), ChapterProgressEntity("a1", "a", "1", 0, 1, true, 100), readInShiori = 1.0),
        LibraryItem(entry("b", "alfa", ReadingStatus.READING, latest = null, addedAt = 1, lastChapterAt = null), null),
        LibraryItem(entry("c", "Gamma", ReadingStatus.READING, latest = 10.0, addedAt = 2, lastChapterAt = 10), ChapterProgressEntity("c9", "c", "9", 0, 1, true, 300), readInShiori = 9.0),
        LibraryItem(entry("d", "Álfa", ReadingStatus.READING, latest = 10.0, addedAt = 2, lastChapterAt = 10), null),
    )

    private fun order(sort: LibrarySort, ascending: Boolean? = null): List<String> =
        organizeLibrary(items(), LibraryFilters(sort = sort, ascending = ascending), ReadingStatus.DEFAULT_ORDER, LocalDate.of(2026, 1, 1), ZoneOffset.UTC)
            .flatMap { s -> s.items.map { it.entry.mangaId } }

    @Test fun sortHasBothDirectionsUnknownLastAndStableTies() {
        // Título: sin tildes ni mayúsculas; empate exacto ("alfa" y "Álfa"), por identidad.
        assertEquals(listOf("b", "d", "a", "c"), order(LibrarySort.TITLE))
        assertEquals(listOf("c", "a", "b", "d"), order(LibrarySort.TITLE, ascending = false))
        // Añadidas: empate (c y d el día 2), por título.
        assertEquals(listOf("a", "d", "c", "b"), order(LibrarySort.ADDED))
        assertEquals(listOf("b", "d", "c", "a"), order(LibrarySort.ADDED, ascending = true))
        // Última lectura: las nunca leídas siempre al final, en las dos direcciones.
        assertEquals(listOf("c", "a", "b", "d"), order(LibrarySort.LAST_READ))
        assertEquals(listOf("a", "c", "b", "d"), order(LibrarySort.LAST_READ, ascending = true))
        // Último capítulo conocido: sin fecha, al final.
        assertEquals(listOf("a", "d", "c", "b"), order(LibrarySort.LAST_RELEASE))
        assertEquals(listOf("d", "c", "a", "b"), order(LibrarySort.LAST_RELEASE, ascending = true))
        // Pendientes: d 10, a 9, c 1; b sin datos (no es 0), al final siempre.
        assertEquals(listOf("d", "a", "c", "b"), order(LibrarySort.PENDING))
        assertEquals(listOf("c", "a", "d", "b"), order(LibrarySort.PENDING, ascending = true))
        // Progreso: c 90 %, a 10 %, d 0 %; b sin datos, al final.
        assertEquals(listOf("c", "a", "d", "b"), order(LibrarySort.PROGRESS))
        assertEquals(listOf("d", "a", "c", "b"), order(LibrarySort.PROGRESS, ascending = true))
        // Textos de cada dirección.
        assertEquals("Título A–Z", LibraryFilters(sort = LibrarySort.TITLE).sortText)
        assertEquals("Título Z–A", LibraryFilters(sort = LibrarySort.TITLE, ascending = false).sortText)
        assertEquals("Actualizados recientemente", LibraryFilters().sortText)
    }

    // ---- §24.9: preferencias de presentación ----

    @Test fun t09_presentationAndSortAreRememberedAndGoInBackups() = runBlocking {
        val vm = viewModel()
        vm.setLayout(LibraryLayout.GRID4)
        vm.setSort(LibrarySort.PENDING)
        await("orden elegido") { vm.state.value.filters.sort == LibrarySort.PENDING }
        assertFalse(vm.state.value.filters.isAscending)
        vm.setAscending(true)
        await("dirección") { vm.state.value.filters.isAscending }
        // Dentro de Leyendo, de menos a más capítulos pendientes.
        assertEquals(listOf("w:solo", "w:piece"), vm.state.value.sections.first { it.status == ReadingStatus.READING }.items.map { it.entry.mangaId })

        // Otra vez abierta (otra pantalla, la app reiniciada): igual.
        collectors.forEach { it.cancel() }
        val again = viewModel()
        await("recordado") { again.state.value.filters.sort == LibrarySort.PENDING && again.layout.value == LibraryLayout.GRID4 }
        assertTrue(again.state.value.filters.isAscending)
        // Y va en la copia de seguridad, con la visualización.
        val exported = settings.exportAll()
        assertEquals("PENDING", exported["library_sort"]!!.jsonPrimitive.content)
        assertEquals("true", exported["library_sort_ascending"]!!.jsonPrimitive.content)
        assertEquals("GRID4", exported["library_layout"]!!.jsonPrimitive.content)
        // Los filtros no se guardan: al volver a abrir, se ve toda la Biblioteca.
        assertFalse(again.state.value.filters.anyFilter)
    }
}

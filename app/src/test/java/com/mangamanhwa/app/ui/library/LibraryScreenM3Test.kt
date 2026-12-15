package com.mangamanhwa.app.ui.library

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.room.Room
import com.mangamanhwa.app.data.LibraryLayout
import com.mangamanhwa.app.data.MangaRepository
import com.mangamanhwa.app.data.ReadingStatus
import com.mangamanhwa.app.data.SettingsRepository
import com.mangamanhwa.app.data.download.DownloadEntity
import com.mangamanhwa.app.data.download.DownloadManager
import com.mangamanhwa.app.data.download.DownloadState
import com.mangamanhwa.app.data.extensions.ExtensionCatalog
import com.mangamanhwa.app.data.extensions.ExtensionManager
import com.mangamanhwa.app.data.extensions.ExtensionRepoClient
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.local.ChapterProgressEntity
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.data.remote.MangaDexApi
import com.mangamanhwa.app.ui.downloads.DownloadsViewModel
import com.mangamanhwa.app.ui.theme.MangaTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * M3 §6, §8–§10 en la pantalla de verdad (pruebas 1, 6 y 9 de §24 en la interfaz): las cuatro pestañas dentro de
 * la Biblioteca, "Más filtros" con los filtros puestos a la vista y "Quitar filtros", el menú de orden con sus
 * dos direcciones, y las marcas nuevas de las tarjetas (por leer y descargados). Datos inventados.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class LibraryScreenM3Test {
    @get:Rule val rule = createComposeRule()
    private val context = RuntimeEnvironment.getApplication()
    private val outDir = System.getProperty("screenshots")?.let { File(it).apply { mkdirs() } }
    private lateinit var db: AppDatabase
    private lateinit var repository: MangaRepository
    private lateinit var settings: SettingsRepository
    private lateinit var downloads: DownloadManager

    private val now = System.currentTimeMillis()
    private val day = 86_400_000L

    private fun entry(id: String, title: String, status: ReadingStatus, language: String?, latest: Double?, genres: String, source: String? = "md-$id") =
        LibraryEntity(
            mangaId = id, title = title, coverUrl = null, originalLanguage = language, status = status.name, addedAt = now - day,
            updatedAt = now - day, latestChapter = latest, genres = genres, sourceId = source,
        )

    @Before fun setUp() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val offline = OkHttpClient.Builder().addInterceptor { throw java.net.UnknownHostException("sin red") }.build()
        val manager = ExtensionManager(context, ExtensionRepoClient(offline, Json), offline).also { it.start() }
        withTimeout(20_000) { manager.ready.first { it } }
        downloads = DownloadManager(context, db)
        repository = MangaRepository(MangaDexApi(offline, Json), db, ExtensionCatalog(manager), downloads = downloads)
        settings = SettingsRepository(context)
        settings.setLibrarySort(LibrarySort.UPDATED.name, false)
        settings.setLibraryLayout(LibraryLayout.GRID3)
        db.libraryDao().upsert(entry("w:luna", "La Espada de la Luna", ReadingStatus.READING, "ko", 120.0, "Acción|Fantasía"))
        db.libraryDao().upsert(entry("w:mar", "Cartas desde el Mar", ReadingStatus.READING, "ja", 40.0, "Romance|Drama"))
        db.libraryDao().upsert(entry("w:faro", "El Último Faro", ReadingStatus.PAUSED, "zh", 30.0, "Misterio|Fantasía"))
        db.libraryDao().upsert(entry("w:niebla", "Ciudad de Niebla", ReadingStatus.PLANNED, null, null, "Misterio", source = null))
        db.progressDao().upsertAll(
            listOf(
                ChapterProgressEntity("luna-100", "w:luna", "100", 19, 20, true, now - day),
                ChapterProgressEntity("mar-40", "w:mar", "40", 19, 20, true, now - 2 * day),
                ChapterProgressEntity("faro-12", "w:faro", "12", 19, 20, true, now - 3 * day),
            ),
        )
        db.downloadDao().upsert(
            listOf("13", "14", "15").map { n ->
                DownloadEntity(
                    chapterId = "faro-$n", mangaId = "w:faro", mangaTitle = "El Último Faro", coverUrl = null, originalLanguage = "zh",
                    chapterNumber = n, chapterVolume = null, chapterTitle = null, language = "es", groups = "", publishedAt = null,
                    state = DownloadState.DONE.name, pagesDone = 20, pageCount = 20, bytes = 3_000_000, createdAt = now, sourceId = "md-w:faro",
                )
            },
        )
    }

    @After fun tearDown() = db.close()

    private fun shot(name: String, tag: String? = null) {
        val dir = outDir ?: return
        val node = if (tag != null) rule.onNodeWithTag(tag) else rule.onAllNodes(isRoot())[0]
        val bitmap = node.captureToImage().asAndroidBitmap()
        File(dir, "biblioteca-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun show(): LibraryViewModel {
        val vm = LibraryViewModel(repository, settings)
        val dvm = DownloadsViewModel(downloads, settings, repository)
        rule.setContent { MangaTheme { androidx.compose.material3.Surface { LibraryScreen(vm, dvm, onOpenManga = {}, onRead = { _, _, _ -> }) } } }
        until(15_000) { vm.state.value.loaded && vm.state.value.totalInLibrary == 4 }
        rule.waitForIdle()
        return vm
    }

    /**
     * Espera a [condition] dejando trabajar al hilo principal: la consulta del árbol de la interfaz es la que hace
     * que la prueba procese su cola (si no, lo que el ViewModel hace en el hilo principal no avanza).
     */
    private fun until(timeout: Long = 5_000, condition: () -> Boolean) = rule.waitUntil(timeout) {
        rule.onAllNodes(isRoot()).fetchSemanticsNodes()
        condition()
    }

    /** Desplaza la lista de la Biblioteca hasta [tag] (la cuadrícula es perezosa). */
    private fun scrollTo(tag: String) {
        rule.onNode(hasTestTag(LIBRARY_GRID_TAG)).performScrollToNode(hasTestTag(tag))
    }

    @Test fun t01_fourTabsInsideTheLibrary() {
        show()
        listOf("Biblioteca", "Historial", "Descargas", "Resumen").forEach { rule.onNodeWithText(it).assertExists() }
        rule.onNodeWithText("Descargas").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag(com.mangamanhwa.app.ui.downloads.DOWNLOADED_WORK_TAG).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Historial").performClick()
        rule.onNodeWithText("Resumen").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Biblioteca").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag(MORE_FILTERS_TAG).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun cardsShowWhatIsLeftToReadAndWhatIsDownloaded() = runBlocking {
        show()
        // Por leer: Luna 20, Faro 18; Mar al día (nada) y Niebla sin fuente (no se sabe: nada, no "0").
        rule.waitUntil(5_000) { rule.onAllNodesWithTag(CARD_PENDING_TAG, useUnmergedTree = true).fetchSemanticsNodes().size == 2 }
        rule.onNodeWithText("20 por leer", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("18 por leer", useUnmergedTree = true).assertExists()
        rule.onAllNodesWithTag(CARD_OFFLINE_TAG, useUnmergedTree = true).fetchSemanticsNodes().let { assertEquals(1, it.size) }
        shot("tarjetas-cuadricula")
        settings.setLibraryLayout(LibraryLayout.LIST)
        rule.waitUntil(5_000) { rule.onAllNodesWithText("3 descargados", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(2, rule.onAllNodesWithTag(CARD_PENDING_TAG, useUnmergedTree = true).fetchSemanticsNodes().size)
        shot("tarjetas-lista")
        settings.setLibraryLayout(LibraryLayout.GRID3)
    }

    @Test fun t06_moreFiltersShowWhatIsOnAndClearAll() {
        val vm = show()
        rule.onNodeWithTag(MORE_FILTERS_TAG).performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag(MORE_FILTERS_SHEET_TAG).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Con capítulos descargados (1)").performClick()
        rule.onNodeWithText("Misterio (2)").performClick()
        until(5_000) { vm.state.value.resultCount == 1 }
        shot("mas-filtros", MORE_FILTERS_SHEET_TAG)
        rule.onNodeWithText("Ver 1 obra").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag(MORE_FILTERS_SHEET_TAG).fetchSemanticsNodes().isEmpty() }
        // Los filtros puestos se ven, cada uno con su X.
        rule.onNodeWithTag(ACTIVE_FILTERS_TAG).assertExists()
        rule.onNodeWithText("Con descargas").assertExists()
        rule.onNodeWithText("Más filtros (2)").assertExists()
        shot("filtros-puestos")
        rule.onNodeWithText("Misterio").performClick()
        until(5_000) { vm.state.value.filters.genres.isEmpty() }
        rule.onNodeWithTag(CLEAR_FILTERS_TAG).performClick()
        until(5_000) { vm.state.value.resultCount == 4 && !vm.state.value.filters.anyFilter }
        rule.onNodeWithText("Más filtros").assertExists()
    }

    @Test fun sortMenuHasBothDirectionsWithTheirText() {
        val vm = show()
        rule.onNodeWithTag("filter_sort").performClick()
        rule.onNodeWithText("Título").performClick()
        until(5_000) { vm.state.value.filters.sort == LibrarySort.TITLE }
        rule.onNodeWithText("Título A–Z").assertExists()
        rule.onNodeWithTag("filter_sort").performClick()
        rule.onNodeWithTag("sort_descending").assertExists()
        rule.onNodeWithTag("sort_descending").performClick()
        until(5_000) { !vm.state.value.filters.isAscending }
        rule.onNodeWithText("Título Z–A").assertExists()
        rule.onNodeWithTag("filter_status").performClick()
        // Los estados con sus cantidades reales.
        rule.onNode(hasText("Leyendo (2)")).assertExists()
        rule.onNode(hasText("Todos los estados (4)")).assertExists()
    }

    // ---- §11 y §13 en la pantalla ----

    private fun historyRow(chapterId: String, id: String, title: String, chapter: String, lastPage: Int, readAt: Long) =
        com.mangamanhwa.app.data.local.HistoryEntity(
            chapterId = chapterId, mangaId = id, title = title, coverUrl = null, originalLanguage = "ko",
            chapterNumber = chapter, lastPage = lastPage, totalPages = 20, readAt = readAt, sourceId = "md-$id",
        )

    @Test fun t10_historyTabShowsTheRealReadMarkSearchAndFilter() = runBlocking {
        db.historyDao().upsert(historyRow("luna-100", "w:luna", "La Espada de la Luna", "100", 19, now - 60_000))
        db.historyDao().upsert(historyRow("faro-13", "w:faro", "El Último Faro", "13", 6, now - 120_000))
        db.historyDao().upsert(historyRow("mar-40", "w:mar", "Cartas desde el Mar", "40", 19, now - day))
        val vm = show()
        rule.onNodeWithText("Historial").performClick()
        until(10_000) { rule.onAllNodesWithTag(HISTORY_ROW_TAG).fetchSemanticsNodes().size == 3 }
        rule.onNodeWithText("Hoy").assertExists()
        rule.onNodeWithText("Ayer").assertExists()
        rule.onNodeWithText("Capítulo 100 · Leído").assertExists()
        rule.onNodeWithText("Capítulo 13 · Pág. 7/20").assertExists()
        shot("historial")
        rule.onNodeWithText("A medias").performClick()
        until(5_000) { rule.onAllNodesWithTag(HISTORY_ROW_TAG).fetchSemanticsNodes().size == 1 }
        rule.onNodeWithText("Todo").performClick()
        rule.onNodeWithTag(HISTORY_SEARCH_TAG).performTextInput("cartas")
        until(5_000) { vm.history.value.query == "cartas" && rule.onAllNodesWithTag(HISTORY_ROW_TAG).fetchSemanticsNodes().size == 1 }
        rule.onNodeWithText("Capítulo 40 · Leído").assertExists()
        rule.onNodeWithTag(HISTORY_SEARCH_TAG).performTextReplacement("zzz")
        until(5_000) { rule.onAllNodesWithText("Nada coincide con la búsqueda o el filtro.").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun t13_resumenShowsLibraryFactsAndOpensEachGroup() {
        val vm = show()
        rule.onNodeWithText("Resumen").performClick()
        until(10_000) { rule.onAllNodesWithTag(STATS_PENDING_TAG).fetchSemanticsNodes().isNotEmpty() }
        // Luna 120−100 = 20 y Faro 30−12 = 18; Mar al día; Niebla sin fuente: sin dato (no 0).
        rule.onNode(hasTestTag(STATS_PENDING_TAG) and hasText("38 capítulos", substring = true)).assertExists()
        rule.onNode(hasTestTag(STATS_UP_TO_DATE_TAG) and hasText("1 obra", substring = true)).assertExists()
        rule.onNode(hasTestTag(STATS_UNKNOWN_TAG) and hasText("1 obra", substring = true)).assertExists()
        rule.onNode(hasTestTag(STATS_DOWNLOADS_TAG) and hasText("3 capítulos", substring = true)).assertExists()
        rule.onNode(hasTestTag(STATS_DOWNLOADS_TAG) and hasText("8.6 MB", substring = true)).assertExists()
        shot("resumen")
        rule.onNodeWithTag(STATS_UNKNOWN_TAG).performClick()
        until(5_000) { vm.state.value.filters.pending == PendingFilter.UNKNOWN && vm.state.value.resultCount == 1 }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag(ACTIVE_FILTERS_TAG).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Resumen").performClick()
        until(5_000) { rule.onAllNodesWithText("Fantasía").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag(STATS_SCROLL_TAG).performScrollToNode(hasText("Fantasía"))
        rule.onNodeWithText("Fantasía").performClick()
        until(5_000) { vm.state.value.filters.genres == setOf("Fantasía") && vm.state.value.resultCount == 2 }
        rule.onNodeWithText("Resumen").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(STATS_SCROLL_TAG).performScrollToNode(hasTestTag(STATS_DOWNLOADS_TAG))
        rule.onNodeWithTag(STATS_DOWNLOADS_TAG).performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag(com.mangamanhwa.app.ui.downloads.DOWNLOADED_WORK_TAG).fetchSemanticsNodes().isNotEmpty() }
    }
}

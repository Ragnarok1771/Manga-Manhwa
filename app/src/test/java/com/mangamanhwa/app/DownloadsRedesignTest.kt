package com.mangamanhwa.app

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.room.Room
import com.mangamanhwa.app.data.Chapter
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
import com.mangamanhwa.app.ui.detail.DetailState
import com.mangamanhwa.app.ui.downloads.DOWNLOADED_WORK_TAG
import com.mangamanhwa.app.ui.downloads.DownloadedWork
import com.mangamanhwa.app.ui.downloads.DownloadsContent
import com.mangamanhwa.app.ui.downloads.DownloadsViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
 * Etapa B.1 §8: Descargas en lista (por defecto) o cuadrícula, cada obra abre su ficha con solo lo
 * descargado, el progreso es el mismo que el de la Biblioteca y borrar descargas no toca nada más.
 * Con -Dscreenshots=/carpeta guarda capturas.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class DownloadsRedesignTest {
    @get:Rule val rule = createComposeRule()
    private val context = RuntimeEnvironment.getApplication()
    private val outDir = System.getProperty("screenshots")?.let { File(it).apply { mkdirs() } }
    private lateinit var db: AppDatabase
    private lateinit var downloads: DownloadManager
    private lateinit var repository: MangaRepository
    private lateinit var settings: SettingsRepository

    private fun row(work: String, chapter: String, number: String, title: String, source: String = "md-$work") = DownloadEntity(
        chapterId = chapter, mangaId = work, mangaTitle = title, coverUrl = null, originalLanguage = "ko",
        chapterNumber = number, chapterVolume = null, chapterTitle = null, language = "es", groups = "",
        publishedAt = null, state = DownloadState.DONE.name, pagesDone = 20, pageCount = 20, bytes = 4_500_000,
        createdAt = number.toDouble().toLong(), sourceId = source,
    )

    @Before fun setUp() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val offline = OkHttpClient.Builder().addInterceptor { throw java.net.UnknownHostException("sin red") }.build()
        val manager = ExtensionManager(context, ExtensionRepoClient(offline, Json), offline).also { it.start() }
        withTimeout(20_000) { manager.ready.first { it } }
        downloads = DownloadManager(context, db)
        repository = MangaRepository(MangaDexApi(offline, Json), db, ExtensionCatalog(manager), downloads = downloads)
        settings = SettingsRepository(context)
        db.downloadDao().upsert(
            listOf(
                row("w:a", "a3", "3", "Player que volvió"), row("w:a", "a4", "4", "Player que volvió"),
                row("w:a", "a20", "20", "Player que volvió"),
                row("w:b", "b1", "1", "Un título de manhwa bastante largo para dos líneas"),
            ),
        )
        db.libraryDao().upsert(LibraryEntity("w:a", "Player que volvió", null, "ko", ReadingStatus.READING.name, 1, 1, sourceId = "md-w:a"))
        db.progressDao().upsert(ChapterProgressEntity("a4", "w:a", "4", 5, 20, false, 10, sourceId = "md-w:a"))
    }

    @After fun tearDown() = db.close()

    private fun shot(name: String) {
        val dir = outDir ?: return
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        File(dir, "descargas-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun show(layout: LibraryLayout, onOpen: (String) -> Unit = {}): DownloadsViewModel {
        runBlocking { settings.setDownloadsLayout(layout) }
        val vm = DownloadsViewModel(downloads, settings, repository)
        rule.setContent { MaterialTheme { Surface { DownloadsContent(vm, onOpen) } } }
        rule.waitUntil(10_000) { vm.layout.value == layout && rule.onAllNodesWithTag(DOWNLOADED_WORK_TAG).fetchSemanticsNodes().size == 2 }
        return vm
    }

    @Test fun listIsTheDefaultAndIndependentFromTheLibrary() = runBlocking {
        settings.setLibraryLayout(LibraryLayout.GRID4)
        assertEquals(LibraryLayout.LIST, settings.current().downloadsLayout)
        settings.setDownloadsLayout(LibraryLayout.GRID2)
        assertEquals(LibraryLayout.GRID4, settings.current().libraryLayout)
        assertEquals(LibraryLayout.GRID2, settings.current().downloadsLayout)
    }

    @Test fun tappingAWorkOpensItsFicha() {
        var opened: String? = null
        show(LibraryLayout.LIST) { opened = it }
        shot("lista")
        rule.onAllNodesWithTag(DOWNLOADED_WORK_TAG).onFirst().performClick()
        rule.waitForIdle()
        // De la A a la Z: la primera es "Player...". Se abre su ficha (no un desplegable).
        assertEquals("w:a", opened)
    }

    private fun grid(layout: LibraryLayout) {
        show(layout)
        assertEquals(2, rule.onAllNodesWithTag(DOWNLOADED_WORK_TAG).fetchSemanticsNodes().size)
        shot(layout.name.lowercase())
    }

    @Test fun twoColumns() = grid(LibraryLayout.GRID2)

    @Test fun threeColumns() = grid(LibraryLayout.GRID3)

    @Test fun fourColumns() = grid(LibraryLayout.GRID4)

    @Test fun progressIsTheLibraryOne() {
        val work = DownloadedWork("w:a", "x", null, "ko", emptyList(), ChapterProgressEntity("a4", "w:a", "4", 5, 20, false, 1))
        assertEquals("Cap. 4 · pág. 6/20", work.progressText)
        assertEquals("Leído hasta el cap. 4", work.copy(progress = work.progress!!.copy(completed = true)).progressText)
        assertEquals("Sin empezar", work.copy(progress = null).progressText)
    }

    @Test fun fichaShowsOnlyDownloadedChaptersInTheChosenOrder() = runBlocking {
        val rows = db.downloadDao().forManga("w:a")
        // Online, la fuente tiene más capítulos; con el filtro solo se ven los descargados.
        val online = (1..25).map { Chapter("a$it", "md-w:a", "$it", null, null, "es", emptyList(), 20, null) }
        val state = DetailState(chapters = online, downloads = rows.associateBy { it.chapterId }, downloadedOnly = true)
        assertEquals(listOf("a20", "a4", "a3"), state.visibleChapters.map { it.id })
        assertEquals(listOf("a3", "a4", "a20"), state.copy(ascending = true).visibleChapters.map { it.id })
        // Sin el filtro, todos.
        assertEquals(25, state.copy(downloadedOnly = false).visibleChapters.size)
        // Sin internet ni lista de la fuente, "Continuar" sigue con lo descargado.
        val offline = DetailState(downloads = rows.associateBy { it.chapterId }, progress = mapOf("a4" to db.progressDao().get("a4")!!))
        assertEquals("a4", offline.continueTarget?.chapter?.id)
    }

    @Test fun deletingDownloadsKeepsProgressHistoryAndLibrary() = runBlocking {
        downloads.delete(listOf("a3", "a4", "a20"))
        assertEquals(emptyList<DownloadEntity>(), db.downloadDao().forManga("w:a"))
        assertNotNull(db.libraryDao().get("w:a"))
        assertNotNull(db.progressDao().get("a4"))
        assertEquals("a4", repository.observeLatestProgress().first()["w:a"]?.chapterId)
    }
}

package com.mangamanhwa.app.data

import android.os.Looper
import androidx.room.Room
import com.mangamanhwa.app.data.download.DownloadEntity
import com.mangamanhwa.app.data.download.DownloadManager
import com.mangamanhwa.app.data.download.DownloadState
import com.mangamanhwa.app.data.extensions.ExtensionCatalog
import com.mangamanhwa.app.data.extensions.ExtensionManager
import com.mangamanhwa.app.data.extensions.ExtensionRepoClient
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.data.remote.MangaDexApi
import com.mangamanhwa.app.ui.reader.ReaderViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Etapa B.1 §9: leer sin internet un capítulo descargado (como desde Descargas) guarda el progreso en
 * la misma obra de Shiori que usan la Biblioteca, el Historial y MyAnimeList.
 */
@RunWith(RobolectricTestRunner::class)
class OfflineProgressTest {
    private val context = RuntimeEnvironment.getApplication()
    private val json = Json { ignoreUnknownKeys = true }
    private lateinit var db: AppDatabase
    private lateinit var downloads: DownloadManager
    private lateinit var repository: MangaRepository
    private lateinit var workId: String

    /** Sin conexión: toda petición falla como sin red. */
    private val offline = OkHttpClient.Builder().addInterceptor { throw java.net.UnknownHostException("api.mangadex.org") }.build()

    @Before fun setUp() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val manager = ExtensionManager(context, ExtensionRepoClient(offline, json), offline).also { it.start() }
        withTimeout(20_000) { manager.ready.first { it } }
        downloads = DownloadManager(context, db)
        repository = MangaRepository(MangaDexApi(offline, json), db, ExtensionCatalog(manager), downloads = downloads)
        workId = repository.works.ensure("md1", "Player")
        db.libraryDao().upsert(LibraryEntity(workId, "Player", null, "ko", ReadingStatus.READING.name, 1, 1, sourceId = "md1"))
        listOf("3", "4").forEach { n -> download("c$n", n) }
    }

    @After fun tearDown() = db.close()

    /** Un capítulo descargado de 3 páginas. */
    private suspend fun download(chapterId: String, number: String) {
        val row = DownloadEntity(
            chapterId = chapterId, mangaId = workId, mangaTitle = "Player", coverUrl = null, originalLanguage = "ko",
            chapterNumber = number, chapterVolume = null, chapterTitle = null, language = "es", groups = "",
            publishedAt = null, state = DownloadState.DONE.name, pagesDone = 3, pageCount = 3, createdAt = 1, sourceId = "md1",
        )
        val file = downloads.fileFor(row).apply { parentFile!!.mkdirs() }
        ZipOutputStream(file.outputStream()).use { zip ->
            (1..3).forEach { zip.putNextEntry(ZipEntry("00$it.jpg")); zip.write(byteArrayOf(1, 2, 3)); zip.closeEntry() }
        }
        db.downloadDao().upsert(listOf(row))
    }

    private fun waitFor(what: String, done: () -> Boolean) {
        val until = System.currentTimeMillis() + 15_000
        while (!done()) {
            shadowOf(Looper.getMainLooper()).idle()
            check(System.currentTimeMillis() < until) { "No llegó: $what" }
            Thread.sleep(10)
        }
    }

    @Test fun readingADownloadOfflineMovesTheLibraryProgress() {
        // Desde Descargas se abre con la identidad de la obra, como desde la Biblioteca.
        val reader = ReaderViewModel(workId, "c4", repository, SettingsRepository(context), saved = androidx.lifecycle.SavedStateHandle())
        waitFor("capítulo descargado") { reader.state.value.chapter?.id == "c4" && !reader.state.value.loading }
        assertNull(reader.state.value.error)
        assertEquals(3, reader.state.value.pages.size)
        reader.onPageChanged(1)
        reader.onPause()
        waitFor("progreso") { runBlocking { repository.progress("c4") }?.lastPage == 1 }

        val latest = runBlocking { repository.observeLatestProgress().first() }
        // La Biblioteca ofrece seguir por el capítulo 4 de la misma obra.
        assertEquals("c4", latest[workId]?.chapterId)
        assertEquals(workId, runBlocking { repository.progress("c4") }!!.mangaId)
        // Y el historial también lo tiene.
        assertEquals(listOf("c4"), runBlocking { db.historyDao().observe().first() }.map { it.chapterId })
    }

    @Test fun offlineChapterListIsTheDownloadedOne() = runBlocking {
        assertEquals(listOf("c4", "c3"), repository.chapters(workId).map { it.id })
    }

    @Test fun chaptersFinishedOfflineCountForMyAnimeList() = runBlocking {
        val chapter = downloads.downloadedChapters("md1").first { it.id == "c4" }
        repository.saveProgress(chapter, 2, 3)
        // Lo que se enviará a MyAnimeList al recuperar la conexión sale de aquí.
        assertEquals(4.0, repository.readUpTo(workId), 0.0)
    }
}

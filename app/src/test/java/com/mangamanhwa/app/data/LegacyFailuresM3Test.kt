package com.mangamanhwa.app.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.mangamanhwa.app.data.download.AutoDownloadEntity
import com.mangamanhwa.app.data.download.DownloadErrors
import com.mangamanhwa.app.data.download.DownloadManager
import com.mangamanhwa.app.data.download.DownloadNotifier
import com.mangamanhwa.app.data.download.DownloadState
import com.mangamanhwa.app.data.local.AppDatabase
import kotlinx.coroutines.runBlocking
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
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

/**
 * M3 §4: capítulos que fallaron antes de M2 (sin motivo, sin fecha del intento y sin `nextRetryAt`).
 * - No se reactivan solos al actualizar: no entran en los reintentos automáticos ni se vuelven a poner en cola.
 * - Su detalle explica que hace falta un primer reintento manual (y ya no dice que la obra no tiene la
 *   descarga automática cuando sí la tiene).
 * - Un reintento manual los pasa al sistema de M2: si vuelven a fallar, se reintentan solos con esperas.
 * Con la cola real (Room en memoria) y una fuente simulada: no es una comprobación en el móvil.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LegacyFailuresM3Test {
    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()
    private lateinit var db: AppDatabase
    private lateinit var downloads: DownloadManager
    private val gone: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())

    @Before fun setUp() {
        DownloadNotifier.watchEnabled = false
        runCatching {
            androidx.work.WorkManager.initialize(context, androidx.work.Configuration.Builder().setExecutor { }.setTaskExecutor { }.build())
        }
        File(context.cacheDir, "descargas-parciales").deleteRecursively()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        downloads = DownloadManager(context, db).apply {
            pagesOf = { id -> List(4) { "https://img.test/$id/${it + 1}.jpg" } }
            bytesOf = { url ->
                if (url in gone) throw IOException("La página no se pudo descargar (error 404).")
                TestImages.jpeg(url)
            }
            cachedOf = { null }
            wifiOnlyOf = { false }
            unmetered = { true }
            online = { true }
            freeSpace = { 10L * 1024 * 1024 * 1024 }
        }
    }

    @After fun tearDown() {
        db.close()
        DownloadNotifier.watchEnabled = true
        File(context.cacheDir, "descargas-parciales").deleteRecursively()
    }

    private fun manga() = Manga("md-a", "Obra A", null, "", null, null, "ko", emptyList(), emptyList())
    private fun chapter(n: String) = Chapter("md-a-$n", "md-a", n, null, null, "es", listOf("g"), 4, null)
    private suspend fun row(id: String) = db.downloadDao().get(id)!!

    /** Deja [id] como lo dejaba una versión anterior a M2: «con error», con su texto y nada más. */
    private fun makeLegacy(id: String) {
        db.openHelper.writableDatabase.execSQL(
            "UPDATE downloads SET state = 'FAILED', error = 'Error HTTP 404', errorKind = NULL, errorCode = NULL, " +
                "failedPages = NULL, retries = 0, nextRetryAt = NULL, lastAttemptAt = NULL WHERE chapterId = ?",
            arrayOf(id),
        )
    }

    @Test fun legacyFailuresAreNotReactivatedOnTheirOwn() = runBlocking {
        val id = "md-a-1"
        gone += "https://img.test/$id/2.jpg"
        downloads.enqueue(manga(), listOf(chapter("1")), auto = true)
        val workId = row(id).mangaId
        db.autoDownloadDao().upsert(listOf(AutoDownloadEntity(workId, enabledAt = 1)))
        downloads.processQueue(wifiOnly = false) { false }
        makeLegacy(id)
        val legacy = row(id)
        assertTrue(DownloadErrors.isLegacyFailure(legacy))
        // Ni los reintentos automáticos (aunque pase mucho tiempo) ni el aviso programado la recogen.
        assertEquals(0, downloads.retryDue(System.currentTimeMillis() + 30L * 24 * DownloadErrors.HOUR))
        assertNull(db.downloadDao().earliestRetry())
        assertEquals(DownloadState.FAILED, row(id).downloadState)
        // El detalle lo explica (y no dice que la obra no tenga la descarga automática).
        val text = DownloadErrors.retryText(legacy)!!
        assertTrue(text, "versión anterior" in text && "Reinténtala una vez" in text)
        assertFalse(text, "ya no tiene la descarga automática" in text)
    }

    @Test fun aManualRetryMovesItIntoTheM2Retries() = runBlocking {
        val id = "md-a-2"
        gone += "https://img.test/$id/3.jpg"
        downloads.enqueue(manga(), listOf(chapter("2")), auto = true)
        db.autoDownloadDao().upsert(listOf(AutoDownloadEntity(row(id).mangaId, enabledAt = 1)))
        downloads.processQueue(wifiOnly = false) { false }
        makeLegacy(id)
        // Primer reintento, a mano: vuelve a fallar (la imagen sigue sin estar).
        downloads.retry(listOf(id))
        downloads.processQueue(wifiOnly = false) { false }
        val again = row(id)
        assertEquals(DownloadState.FAILED, again.downloadState)
        assertFalse(DownloadErrors.isLegacyFailure(again))
        assertEquals(listOf(3), again.missingPages)
        // Ya tiene su reintento automático programado, con espera.
        assertNotNull(again.nextRetryAt)
        assertTrue(DownloadErrors.retryText(again)!!.startsWith("Se volverá a intentar sola"))
        // Y si la imagen vuelve, el reintento automático lo completa.
        gone.clear()
        assertEquals(1, downloads.retryDue(again.nextRetryAt!!))
        downloads.processQueue(wifiOnly = false) { false }
        assertEquals(DownloadState.DONE, row(id).downloadState)
    }

    @Test fun aManualLegacyFailureKeepsSayingOnlyByHand() = runBlocking {
        val id = "md-a-3"
        gone += "https://img.test/$id/1.jpg"
        downloads.enqueue(manga(), listOf(chapter("3")), auto = false)
        downloads.processQueue(wifiOnly = false) { false }
        makeLegacy(id)
        assertNull(DownloadErrors.retryText(row(id)))
        assertEquals(0, downloads.retryDue(System.currentTimeMillis() + 30L * 24 * DownloadErrors.HOUR))
    }
}

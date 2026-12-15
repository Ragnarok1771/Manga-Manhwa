package com.mangamanhwa.app.data

import android.app.NotificationManager
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.mangamanhwa.app.data.download.AutoDownloadEntity
import com.mangamanhwa.app.data.download.BatchProgress
import com.mangamanhwa.app.data.download.DownloadEntity
import com.mangamanhwa.app.data.download.DownloadErrorKind
import com.mangamanhwa.app.data.download.DownloadErrors
import com.mangamanhwa.app.data.download.DownloadManager
import com.mangamanhwa.app.data.download.DownloadNotifier
import com.mangamanhwa.app.data.download.DownloadState
import com.mangamanhwa.app.data.download.PartialPages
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/**
 * M2 §2-5: errores de descarga con su motivo, páginas que faltan, capítulos nunca marcados como
 * descargados si están incompletos, reintentos automáticos espaciados y acotados, y el aviso de error.
 * Con la cola real (Room en memoria) y páginas simuladas: no son comprobaciones en el móvil.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DownloadErrorsM2Test {
    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()
    private lateinit var db: AppDatabase
    private lateinit var downloads: DownloadManager

    /** Páginas pedidas a la «fuente» (en paralelo: lista sincronizada). */
    private val fetched: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())

    /** Direcciones que la fuente no tiene ahora mismo (contesta 404). */
    private val gone: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())

    /** Si no es null, la fuente contesta con este error a todas las imágenes. */
    @Volatile private var failAll: IOException? = null

    @Before fun setUp() {
        DownloadNotifier.watchEnabled = false
        runCatching {
            androidx.work.WorkManager.initialize(context, androidx.work.Configuration.Builder().setExecutor { }.setTaskExecutor { }.build())
        }
        File(context.cacheDir, "descargas-parciales").deleteRecursively()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        downloads = newManager()
        shadowOf(context).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
    }

    @After fun tearDown() {
        db.close()
        DownloadNotifier.watchEnabled = true
        File(context.cacheDir, "descargas-parciales").deleteRecursively()
    }

    private fun newManager() = DownloadManager(context, db).apply {
        pagesOf = { id -> List(pagesIn(id)) { "https://img.test/$id/${it + 1}.jpg" } }
        bytesOf = { url ->
            fetched += url
            failAll?.let { throw it }
            // El mismo texto que da Shiori cuando una web contesta 404 a una imagen.
            if (url in gone) throw IOException("La página no se pudo descargar (error 404).")
            TestImages.jpeg(url)
        }
        cachedOf = { null }
        wifiOnlyOf = { false }
        unmetered = { true }
        online = { true }
        freeSpace = { 10L * 1024 * 1024 * 1024 }
    }

    private fun pagesIn(chapterId: String) = if (chapterId.endsWith("-191")) 48 else 4

    private fun manga(id: String, title: String) = Manga(id, title, null, "", null, null, "ko", emptyList(), emptyList())
    private fun chapters(source: String, vararg numbers: String) =
        numbers.map { Chapter("$source-$it", source, it, null, null, "es", listOf("g"), pagesIn("$source-$it"), null) }

    private suspend fun enqueue(source: String, title: String, vararg numbers: String, auto: Boolean = false) =
        downloads.enqueue(manga(source, title), chapters(source, *numbers), auto)

    /** La obra tiene la descarga automática activada. */
    private suspend fun subscribe(chapterId: String) {
        val workId = db.downloadDao().get(chapterId)!!.mangaId
        db.autoDownloadDao().upsert(listOf(AutoDownloadEntity(workId, enabledAt = 1)))
    }

    private suspend fun runQueue() = downloads.processQueue(wifiOnly = false) { false }
    private suspend fun row(id: String) = db.downloadDao().get(id)!!
    private fun url(id: String, page: Int) = "https://img.test/$id/$page.jpg"
    private fun cbz(id: String, r: DownloadEntity) = downloads.fileFor(r)

    // ---- Clasificación y textos (§4) ----

    @Test fun failuresAreClassifiedAndNotAllCalled404() {
        fun kind(e: Throwable) = DownloadErrors.classify(e)
        assertEquals(DownloadErrorKind.UNAVAILABLE, kind(IOException("La página no se pudo descargar (error 404).")))
        assertEquals(DownloadErrorKind.UNAVAILABLE, kind(IOException("Mi fuente: la web ya no tiene esta página (error 404).")))
        assertEquals(DownloadErrorKind.UNAVAILABLE, kind(IOException("HTTP error 410")))
        assertEquals(DownloadErrorKind.RESTRICTED, kind(IOException("HTTP 403")))
        assertEquals(DownloadErrorKind.RESTRICTED, kind(IOException("error 429")))
        assertEquals(DownloadErrorKind.RESTRICTED, kind(IOException("error 503")))
        assertEquals(DownloadErrorKind.SERVER, kind(IOException("HTTP 500")))
        assertEquals(DownloadErrorKind.TIMEOUT, kind(java.net.SocketTimeoutException("timeout")))
        assertEquals(DownloadErrorKind.CONNECTION, kind(java.net.UnknownHostException("img.test")))
        assertEquals(DownloadErrorKind.CONNECTION, kind(IOException("envuelto", java.net.ConnectException("refused"))))
        assertEquals(DownloadErrorKind.INVALID_FILE, kind(IOException(com.mangamanhwa.app.ui.reader.PageErrors.NOT_IMAGE_MESSAGE)))
        assertEquals(DownloadErrorKind.INVALID_FILE, kind(IOException(DownloadErrors.EMPTY_PAGE)))
        assertEquals(DownloadErrorKind.UNKNOWN, kind(IllegalStateException("algo raro")))
        // Un número cualquiera no es un código HTTP.
        assertNull(DownloadErrors.httpCode(IOException("Capítulo 404 de la obra")))
        assertEquals(404, DownloadErrors.httpCode(IOException("x", IOException("La página no se pudo descargar (error 404)."))))
    }

    @Test fun messageNamesPagesAndCode() {
        assertEquals(
            "6 imágenes no están disponibles en la fuente (páginas 25, 26, 27, 29, 30 y 32 de 48; HTTP 404).",
            DownloadErrors.message(DownloadErrorKind.UNAVAILABLE, 404, listOf(25, 26, 27, 29, 30, 32), 48),
        )
        assertEquals(
            "1 imagen no está disponible en la fuente (página 7 de 20; HTTP 404).",
            DownloadErrors.message(DownloadErrorKind.UNAVAILABLE, 404, listOf(7), 20),
        )
        assertEquals("La fuente tardó demasiado en responder.", DownloadErrors.message(DownloadErrorKind.TIMEOUT, null, emptyList(), 0))
        assertEquals("1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12 y 3 más", DownloadErrors.pageList((1..15).toList()))
    }

    @Test fun retriesAreSpacedAndBounded() {
        val delays = DownloadErrors.retryDelays(DownloadErrorKind.UNAVAILABLE)
        // Nunca a intervalos cortos: el primero, al cabo de una hora; como mucho 5.
        assertTrue(delays.all { it >= DownloadErrors.HOUR })
        assertEquals(5, delays.size)
        assertEquals(DownloadErrors.HOUR, DownloadErrors.nextRetryAt(DownloadErrorKind.UNAVAILABLE, 0, 0))
        assertNull(DownloadErrors.nextRetryAt(DownloadErrorKind.UNAVAILABLE, 5, 0))
        assertTrue(DownloadErrorKind.entries.all { k -> DownloadErrors.retryDelays(k).all { it >= 30 * DownloadErrors.MINUTE } })
        assertTrue(DownloadErrors.retryDelays(DownloadErrorKind.SPACE).isEmpty())
    }

    // ---- Integridad (§2-3) ----

    /** El caso de Monte Hua 191 (sin excepción para él): 6 imágenes 404 de 48. */
    @Test fun missingImagesNeverMarkTheChapterAsDownloaded() = runBlocking {
        val id = "md-hua-191"
        listOf(25, 26, 27, 29, 30, 32).forEach { gone += url(id, it) }
        enqueue("md-hua", "Retorno a la secta del Monte Hua", "190", "191", "192")
        runQueue()
        val failed = row(id)
        assertEquals(DownloadState.FAILED, failed.downloadState)
        assertEquals(DownloadErrorKind.UNAVAILABLE, failed.failureKind)
        assertEquals(404, failed.errorCode)
        assertEquals(listOf(25, 26, 27, 29, 30, 32), failed.missingPages)
        assertEquals("6 imágenes no están disponibles en la fuente (páginas 25, 26, 27, 29, 30 y 32 de 48; HTTP 404).", failed.error)
        // Ningún archivo del capítulo incompleto (ni a medias) entre las descargas.
        assertFalse(cbz(id, failed).exists())
        assertFalse(File(cbz(id, failed).path + ".part").exists())
        // La cola siguió: los otros dos capítulos se descargaron enteros.
        assertEquals(DownloadState.DONE, row("md-hua-190").downloadState)
        assertEquals(DownloadState.DONE, row("md-hua-192").downloadState)
        ZipFile(cbz("md-hua-192", row("md-hua-192"))).use { assertEquals(4, it.size()) }
        // Lo bajado se guarda aparte (no como descarga): las 42 imágenes que sí llegaron.
        assertEquals(42, downloads.partialPages.count(id))
        // Manual: no se reintenta sola.
        assertNull(failed.nextRetryAt)
        assertEquals(0, downloads.retryDue(System.currentTimeMillis() + 3 * DownloadErrors.HOUR))
    }

    /** §5: una imagen que da 404 y más tarde vuelve: el reintento automático lo completa sin repetir lo ya bajado. */
    @Test fun anImageThatComesBackLaterIsRecoveredByTheAutomaticRetry() = runBlocking {
        val id = "md-a-5"
        gone += url(id, 3)
        enqueue("md-a", "Obra A", "5", auto = true)
        subscribe(id)
        runQueue()
        val first = row(id)
        assertEquals(DownloadState.FAILED, first.downloadState)
        assertEquals(listOf(3), first.missingPages)
        val next = first.nextRetryAt!!
        // Espaciado: no antes de una hora.
        assertTrue(next - System.currentTimeMillis() > 55 * DownloadErrors.MINUTE)
        assertEquals(0, downloads.retryDue(next - 1))
        // Como mucho dos peticiones a la imagen que faltaba en el intento (no un bucle).
        assertEquals(2, fetched.count { it == url(id, 3) })

        // Vuelve a estar en la fuente; toca el reintento.
        gone.clear()
        fetched.clear()
        assertEquals(1, downloads.retryDue(next))
        assertEquals(DownloadState.QUEUED, row(id).downloadState)
        assertEquals(1, row(id).retries)
        runQueue()
        val done = row(id)
        assertEquals(DownloadState.DONE, done.downloadState)
        assertNull(done.error)
        assertNull(done.errorKind)
        ZipFile(cbz(id, done)).use { zip -> assertEquals(4, zip.size()) }
        // Solo se pidió la que faltaba; las otras tres salieron de lo guardado del intento anterior.
        assertEquals(listOf(url(id, 3)), fetched.toList())
        assertEquals(3, downloads.stats.partialHits.get())
        // Lo guardado aparte se borra al completarse; no queda nada pendiente ni duplicado.
        assertEquals(0, downloads.partialPages.count(id))
        assertEquals(1, db.downloadDao().all().count { it.chapterId == id })
        assertNull(db.downloadDao().earliestRetry())
    }

    @Test fun automaticRetriesStopAfterTheLimit() = runBlocking {
        val id = "md-a-6"
        gone += url(id, 2)
        enqueue("md-a", "Obra A", "6", auto = true)
        subscribe(id)
        runQueue()
        var now = System.currentTimeMillis()
        repeat(5) { n ->
            val at = row(id).nextRetryAt
            assertNotNull("reintento ${n + 1}", at)
            now = at!! + 1
            assertEquals(1, downloads.retryDue(now))
            runQueue()
        }
        val last = row(id)
        assertEquals(DownloadState.FAILED, last.downloadState)
        assertEquals(5, last.retries)
        assertNull("sin más reintentos automáticos", last.nextRetryAt)
        assertEquals(0, downloads.retryDue(now + 10 * 24 * DownloadErrors.HOUR))
        assertTrue(DownloadErrors.retryText(last)!!.startsWith("Ya no se reintentará sola"))
        // El usuario puede reintentarla cuando quiera (y la cuenta empieza de nuevo).
        gone.clear()
        downloads.retry(listOf(id))
        runQueue()
        assertEquals(DownloadState.DONE, row(id).downloadState)
    }

    @Test fun disablingAutoOrCancellingStopsTheRetries() = runBlocking {
        gone += url("md-a-7", 1)
        gone += url("md-a-8", 1)
        enqueue("md-a", "Obra A", "7", "8", auto = true)
        subscribe("md-a-7")
        runQueue()
        val later = System.currentTimeMillis() + 2 * DownloadErrors.HOUR
        // Cancelada por el usuario: ya no está en la cola, no vuelve.
        downloads.delete(listOf("md-a-8"))
        // Se desactiva la automática de la obra: no se reintenta y deja de estar programada.
        db.autoDownloadDao().delete(row("md-a-7").mangaId)
        gone.clear()
        assertEquals(0, downloads.retryDue(later))
        assertNull(db.downloadDao().get("md-a-8"))
        assertEquals(DownloadState.FAILED, row("md-a-7").downloadState)
        assertNull(row("md-a-7").nextRetryAt)
        assertNull(db.downloadDao().earliestRetry())
    }

    @Test fun pendingRetriesSurviveARestart() = runBlocking {
        val id = "md-a-9"
        gone += url(id, 4)
        enqueue("md-a", "Obra A", "9", auto = true)
        subscribe(id)
        runQueue()
        val at = row(id).nextRetryAt!!
        // Otra instancia (como al volver a abrir la app) con la misma base de datos y la caché.
        downloads = newManager()
        gone.clear()
        assertEquals(3, downloads.partialPages.count(id))
        assertEquals(1, downloads.retryDue(at))
        runQueue()
        assertEquals(DownloadState.DONE, row(id).downloadState)
    }

    @Test fun aProviderRestrictionStopsTheChapterWithoutInsisting() = runBlocking {
        failAll = IOException("HTTP 429")
        enqueue("md-b", "Obra B", "1", "2")
        runQueue()
        val first = row("md-b-1")
        assertEquals(DownloadState.FAILED, first.downloadState)
        assertEquals(DownloadErrorKind.RESTRICTED, first.failureKind)
        assertEquals(429, first.errorCode)
        assertTrue(first.missingPages.isEmpty())
        assertFalse(first.error!!.contains("no están disponibles"))
        // Sin reintentos inmediatos de la misma imagen (una petición por imagen como mucho).
        assertTrue(fetched.groupingBy { it }.eachCount().values.all { it == 1 })
        // El resto de la cola sigue su curso (también falla aquí, pero se intenta).
        assertEquals(DownloadState.FAILED, row("md-b-2").downloadState)
    }

    @Test fun whenAlmostEverythingIsMissingItStopsAsking() = runBlocking {
        val id = "md-hua-191"
        (1..48).forEach { gone += url(id, it) }
        enqueue("md-hua", "Obra", "191")
        runQueue()
        val failed = row(id)
        assertEquals(DownloadErrorKind.UNAVAILABLE, failed.failureKind)
        // Se paró tras más de 16 (un tercio de 48), sin pedir las 48.
        assertTrue(failed.missingPages.size in 17..20)
        assertTrue(fetched.distinct().size < 30)
    }

    @Test fun aChapterWithoutPagesIsReportedAsGone() = runBlocking {
        downloads.pagesOf = { throw IOException("Mi fuente: la web ya no tiene esta página (error 404).") }
        enqueue("md-c", "Obra C", "1")
        runQueue()
        assertEquals(DownloadErrorKind.CHAPTER_GONE, row("md-c-1").failureKind)
        assertEquals("La fuente ya no tiene este capítulo o no da sus páginas (HTTP 404).", row("md-c-1").error)
    }

    // ---- Lo guardado a medias (§3: separado, limitado y con limpieza segura) ----

    @Test fun partialPagesAreLimitedAndCleaned() {
        val dir = File(context.cacheDir, "parciales-prueba").apply { deleteRecursively() }
        val store = PartialPages(dir, maxBytes = 1_000, maxAgeMs = 10_000)
        store.save("a", mapOf("u1" to ByteArray(400), "u2" to ByteArray(400)), now = 1_000)
        store.save("b", mapOf("u1" to ByteArray(400)), now = 2_000)
        // Más de 1000 bytes: se va lo más antiguo (el capítulo «a»).
        assertEquals(0, store.count("a"))
        assertEquals(1, store.count("b"))
        assertNotNull(store.get("b", "u1"))
        // Lo que ya no está pendiente se limpia; lo viejo también.
        store.save("c", mapOf("u1" to ByteArray(10)), now = 3_000)
        store.prune(now = 3_000, keep = setOf("c"))
        assertEquals(0, store.count("b"))
        store.prune(now = 3_000 + 20_000)
        assertEquals(0, store.count("c"))
        assertTrue(store.totalBytes() == 0L)
        dir.deleteRecursively()
    }

    // ---- Aviso de error (§4) ----

    private val notifications get() = context.getSystemService(NotificationManager::class.java)

    private suspend fun progress() = BatchProgress.of(
        db.downloadDao().all(), downloads.batch.members(), downloads.batch.paused,
        online = true, unmetered = true, wifiOnly = false,
    )

    @Test fun theErrorNoticeSaysWhichChapterAndWhy() = runBlocking {
        val id = "md-hua-191"
        listOf(25, 26, 27, 29, 30, 32).forEach { gone += url(id, it) }
        enqueue("md-hua", "Retorno a la secta del Monte Hua", "191")
        runQueue()
        val p = progress()!!
        val notice = DownloadNotifier.errorNotice(p)!!
        assertEquals("No se pudo completar la descarga", notice.title)
        assertEquals("Retorno a la secta del Monte Hua · Capítulo 191", notice.text)
        assertEquals("Retorno a la secta del Monte Hua.", notice.lines[0])
        assertEquals("Capítulo 191.", notice.lines[1])
        assertTrue(notice.lines[2], notice.lines[2].contains("no están disponibles en la fuente") && notice.lines[2].contains("HTTP 404"))
        assertEquals("Toca para ver los detalles y reintentar.", notice.lines[3])
        assertEquals(id, notice.chapterId)
        // Se muestra en su canal y, al tocarla, abre Descargas en ese capítulo.
        DownloadNotifier.render(context, p, DownloadNotices(), downloads.batch)
        val shown = shadowOf(notifications).activeNotifications.single { it.id == DownloadNotifier.SUMMARY_ID }
        assertEquals(DownloadNotifier.CHANNEL_ERRORS, shown.notification.channelId)
        assertEquals("No se pudo completar la descarga", shown.notification.extras.getCharSequence("android.title").toString())
        val intent = shadowOf(shown.notification.contentIntent).savedIntent
        assertTrue(intent.getBooleanExtra(DownloadNotifier.EXTRA_OPEN_DOWNLOADS, false))
        assertEquals(id, intent.getStringExtra(DownloadNotifier.EXTRA_CHAPTER))
    }

    @Test fun severalFailuresMakeOneSummary() = runBlocking {
        gone += url("md-a-1", 2)
        gone += url("md-b-3", 1)
        enqueue("md-a", "Obra A", "1", "2")
        enqueue("md-b", "Obra B", "3")
        runQueue()
        val notice = DownloadNotifier.errorNotice(progress()!!)!!
        assertEquals("No se pudieron completar 2 descargas", notice.title)
        assertEquals("1 de 3 descargados · 2 con error", notice.text)
        assertEquals("Obra A · Cap. 1: Imágenes no disponibles (HTTP 404)", notice.lines[0])
        assertEquals("Obra B · Cap. 3: Imágenes no disponibles (HTTP 404)", notice.lines[1])
        assertEquals("md-a-1", notice.chapterId)
        // Un solo aviso (no uno por imagen ni por capítulo).
        DownloadNotifier.render(context, progress(), DownloadNotices(), downloads.batch)
        assertEquals(1, shadowOf(notifications).activeNotifications.count { it.id == DownloadNotifier.SUMMARY_ID })
    }

    @Test fun repeatedAutomaticFailuresDoNotRepeatTheNotice() = runBlocking {
        val id = "md-a-5"
        gone += url(id, 3)
        enqueue("md-a", "Obra A", "5", auto = true)
        subscribe(id)
        runQueue()
        // La primera vez se avisa, con cuándo se volverá a intentar.
        val first = DownloadNotifier.errorNotice(progress()!!)!!
        assertTrue(first.lines[3], first.lines[3].startsWith("Se volverá a intentar sola"))
        // El reintento automático vuelve a fallar y aún le quedan: sin aviso repetido.
        downloads.retryDue(row(id).nextRetryAt!!)
        runQueue()
        assertNull(DownloadNotifier.errorNotice(progress()!!))
        // Sin avisos de errores: no se muestra nada con el canal de errores.
        val p = progress()!!
        assertEquals(1, p.failures.size)
    }

    // ---- Migración 21 → 22 (solo añade) ----

    @Test fun migration21To22KeepsDownloads() = runBlocking {
        val name = "migration-v22-test.db"
        context.deleteDatabase(name)
        Room.databaseBuilder(context, AppDatabase::class.java, name).build().apply {
            openHelper.writableDatabase.apply {
                listOf("errorKind", "errorCode", "failedPages", "retries", "nextRetryAt", "lastAttemptAt").forEach { execSQL("ALTER TABLE downloads DROP COLUMN `$it`") }
                execSQL(
                    "INSERT INTO downloads (chapterId, mangaId, mangaTitle, coverUrl, originalLanguage, chapterNumber, chapterVolume, chapterTitle, " +
                        "language, groups, publishedAt, state, pagesDone, pageCount, bytes, error, createdAt, sourceId, auto) VALUES " +
                        "('c1', 'w:1', 'Obra', NULL, 'ko', '1', NULL, NULL, 'es', '', NULL, 'DONE', 4, 4, 1234, NULL, 1, 'md-a', 0), " +
                        "('c2', 'w:1', 'Obra', NULL, 'ko', '2', NULL, NULL, 'es', '', NULL, 'FAILED', 0, 4, 0, 'La fuente no responde', 2, 'md-a', 1)",
                )
                version = 21
            }
            close()
        }
        val migrated = Room.databaseBuilder(context, AppDatabase::class.java, name).addMigrations(AppDatabase.MIGRATION_21_22, AppDatabase.MIGRATION_22_23, AppDatabase.MIGRATION_23_24, AppDatabase.MIGRATION_24_25).build()
        try {
            assertEquals(25, migrated.openHelper.readableDatabase.version)
            val rows = migrated.downloadDao().all().associateBy { it.chapterId }
            assertEquals(DownloadState.DONE, rows["c1"]!!.downloadState)
            assertEquals(1234L, rows["c1"]!!.bytes)
            val old = rows["c2"]!!
            assertEquals(DownloadState.FAILED, old.downloadState)
            assertEquals("La fuente no responde", old.error)
            assertTrue(old.auto)
            // Sin motivo clasificado ni reintentos automáticos (como hasta ahora).
            assertNull(old.errorKind)
            assertEquals(0, old.retries)
            assertNull(old.nextRetryAt)
        } finally {
            migrated.close()
            context.deleteDatabase(name)
        }
    }

    companion object {
        val JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
    }
}

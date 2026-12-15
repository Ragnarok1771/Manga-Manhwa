package com.mangamanhwa.app.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.mangamanhwa.app.data.download.DownloadEntity
import com.mangamanhwa.app.data.download.DownloadErrorKind
import com.mangamanhwa.app.data.download.DownloadErrors
import com.mangamanhwa.app.data.download.DownloadManager
import com.mangamanhwa.app.data.download.DownloadNotifier
import com.mangamanhwa.app.data.download.DownloadState
import com.mangamanhwa.app.data.download.ImageCheck
import com.mangamanhwa.app.data.download.InvalidImage
import com.mangamanhwa.app.data.local.AppDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.ZipFile

/**
 * Complemento de M2 tras la auditoría de v1.0.120, §3-§5 (pruebas 5 a 12): antes de entrar en un
 * capítulo descargado, cada imagen se comprueba por su contenido (no por la cabecera HTTP). Con la cola
 * real (Room en memoria) y respuestas simuladas: no son comprobaciones en el móvil.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DownloadImagesM2Test {
    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()
    private lateinit var db: AppDatabase
    private lateinit var downloads: DownloadManager

    private val fetched: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())

    /** Lo que «contesta la fuente» a cada imagen (con 200); si no está, una imagen válida. */
    private val answers = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()

    /** Lo que hay en la caché de imágenes del lector. */
    private val cache = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()

    @Before fun setUp() {
        DownloadNotifier.watchEnabled = false
        runCatching {
            androidx.work.WorkManager.initialize(context, androidx.work.Configuration.Builder().setExecutor { }.setTaskExecutor { }.build())
        }
        File(context.cacheDir, "descargas-parciales").deleteRecursively()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        downloads = DownloadManager(context, db).apply {
            pagesOf = { id -> List(4) { url(id, it + 1) } }
            bytesOf = { url -> fetched += url; answers[url] ?: TestImages.jpeg(url) }
            cachedOf = { url -> cache[url] }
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

    private fun url(id: String, page: Int) = "https://img.test/$id/$page.jpg"
    private fun manga(id: String) = Manga(id, "Obra $id", null, "", null, null, "ko", emptyList(), emptyList())
    private fun chapters(source: String, vararg numbers: String) =
        numbers.map { Chapter("$source-$it", source, it, null, null, "es", listOf("g"), 4, null) }

    private suspend fun enqueue(source: String, vararg numbers: String) = downloads.enqueue(manga(source), chapters(source, *numbers), false)
    private suspend fun runQueue() = downloads.processQueue(wifiOnly = false) { false }
    private suspend fun row(id: String) = db.downloadDao().get(id)!!
    private fun entries(r: DownloadEntity) = ZipFile(downloads.fileFor(r)).use { zip -> zip.entries().toList().map { it.name } }

    /** El capítulo [id] terminó con error por la página [page], sin archivo descargado. */
    private suspend fun assertFailedOnPage(id: String, page: Int, reason: String) {
        val r = row(id)
        assertEquals(DownloadState.FAILED, r.downloadState)
        assertEquals(DownloadErrorKind.INVALID_FILE, r.failureKind)
        assertEquals(listOf(page), r.missingPages)
        assertFalse("sin capítulo descargado", downloads.fileFor(r).exists())
        assertFalse("sin archivo a medias", File(downloads.fileFor(r).path + ".part").exists())
        assertTrue(r.error, r.error.orEmpty().contains("página $page"))
        assertTrue(reason, ImageCheck.check(answers[url(id, page)]!!) is ImageCheck.Result.Invalid)
    }

    // 5
    @Test fun t05_http200WithAWebPageIsNotSavedAsAnImage() = runBlocking {
        answers[url("md-a-1", 2)] = "<!DOCTYPE html><html><body>Error 404</body></html>".toByteArray()
        answers[url("md-a-1", 3)] = """{"error":"not found"}""".toByteArray()
        enqueue("md-a", "1")
        runQueue()
        val r = row("md-a-1")
        assertEquals(DownloadState.FAILED, r.downloadState)
        assertEquals(DownloadErrorKind.INVALID_FILE, r.failureKind)
        assertEquals(listOf(2, 3), r.missingPages)
        assertFalse(downloads.fileFor(r).exists())
        assertEquals(ImageCheck.TEXT, (ImageCheck.check(answers[url("md-a-1", 2)]!!) as ImageCheck.Result.Invalid).reason)
        assertTrue(downloads.stats.invalidImages.get() >= 2)
    }

    // 6
    @Test fun t06_anEmptyImageIsAnError() = runBlocking {
        answers[url("md-a-2", 4)] = ByteArray(0)
        enqueue("md-a", "2")
        runQueue()
        assertFailedOnPage("md-a-2", 4, "vacía")
        assertEquals(ImageCheck.Result.Invalid(ImageCheck.EMPTY), ImageCheck.check(ByteArray(0)))
    }

    // 7
    @Test fun t07_truncatedOrCorruptImagesAreErrors() = runBlocking {
        val whole = TestImages.jpeg(ByteArray(5_000) { (it % 200).toByte() })
        answers[url("md-a-3", 1)] = whole.copyOf(whole.size / 2) // cortada a la mitad
        enqueue("md-a", "3")
        runQueue()
        assertFailedOnPage("md-a-3", 1, "cortada")
        assertEquals(ImageCheck.Result.Invalid(ImageCheck.TRUNCATED), ImageCheck.check(whole.copyOf(whole.size / 2)))
        // Cortadas o dañadas en cada formato.
        val png = TestImages.png(ByteArray(300) { 1 })
        assertEquals(ImageCheck.Result.Invalid(ImageCheck.TRUNCATED), ImageCheck.check(png.copyOf(png.size - 20)))
        val gif = TestImages.gif()
        assertEquals(ImageCheck.Result.Invalid(ImageCheck.TRUNCATED), ImageCheck.check(gif.copyOf(gif.size - 1)))
        val webp = TestImages.webp()
        assertEquals(ImageCheck.Result.Invalid(ImageCheck.TRUNCATED), ImageCheck.check(webp.copyOf(webp.size - 4)))
        val avif = TestImages.avif()
        assertEquals(ImageCheck.Result.Invalid(ImageCheck.TRUNCATED), ImageCheck.check(avif.copyOf(avif.size - 3)))
        // Cabecera rota: JPEG sin segmentos válidos y PNG sin IHDR.
        assertEquals(ImageCheck.Result.Invalid(ImageCheck.CORRUPT), ImageCheck.check(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0x00, 0x00, 0x00) + ByteArray(50)))
        val noHeader = png.copyOf().also { it[12] = 'X'.code.toByte() }
        assertEquals(ImageCheck.Result.Invalid(ImageCheck.CORRUPT), ImageCheck.check(noHeader))
        // Ruido sin formato conocido, o un formato que Android no abre.
        assertEquals(ImageCheck.Result.Invalid(ImageCheck.UNKNOWN), ImageCheck.check(ByteArray(2_000) { (it * 31).toByte() }))
    }

    // 8
    @Test fun t08_everySupportedFormatIsAccepted() = runBlocking {
        val formats = mapOf(
            1 to TestImages.png(ByteArray(100) { 3 }, 800, 1_200),
            2 to TestImages.webp(800, 1_200),
            3 to TestImages.gif(800, 1_200),
            4 to TestImages.avif(),
        )
        formats.forEach { (page, bytes) -> answers[url("md-a-4", page)] = bytes }
        enqueue("md-a", "4")
        runQueue()
        val r = row("md-a-4")
        assertEquals(r.error, DownloadState.DONE, r.downloadState)
        assertEquals(listOf("0001.png", "0002.webp", "0003.gif", "0004.avif"), entries(r))
        assertEquals(ImageCheck.Result.Valid(ImageCheck.Format.PNG, 800, 1_200), ImageCheck.check(formats[1]!!))
        assertEquals(ImageCheck.Result.Valid(ImageCheck.Format.WEBP, 800, 1_200), ImageCheck.check(formats[2]!!))
        assertEquals(ImageCheck.Result.Valid(ImageCheck.Format.GIF, 800, 1_200), ImageCheck.check(formats[3]!!))
        assertTrue(ImageCheck.check(TestImages.jpeg("x")) is ImageCheck.Result.Valid)
        // Un JPEG con relleno detrás de su final sigue siendo válido.
        assertTrue(ImageCheck.check(TestImages.jpeg("x") + ByteArray(30)) is ImageCheck.Result.Valid)
        // La cabecera HTTP no cuenta: lo que decide es el contenido.
        assertEquals("jpg", DownloadManager.extensionOf(TestImages.jpeg("y")))
    }

    // 9
    @Test fun t09_aValidImageFromTheCacheIsReusedAndABrokenOneIsNot() = runBlocking {
        cache[url("md-a-5", 1)] = TestImages.jpeg("de la caché")
        // Lo guardado en la caché de esta página es una página de error: no se usa, se pide a la fuente.
        cache[url("md-a-5", 2)] = "<html>captcha</html>".toByteArray()
        enqueue("md-a", "5")
        runQueue()
        val r = row("md-a-5")
        assertEquals(DownloadState.DONE, r.downloadState)
        assertFalse("la válida de la caché no se pide", url("md-a-5", 1) in fetched)
        assertTrue("la rota de la caché se pide", url("md-a-5", 2) in fetched)
        assertEquals(1, downloads.stats.cacheHits.get())
        ZipFile(downloads.fileFor(r)).use { zip ->
            val first = zip.getInputStream(zip.getEntry("0001.jpg")).readBytes()
            assertTrue(String(first, Charsets.ISO_8859_1).contains("de la cach"))
            val second = zip.getInputStream(zip.getEntry("0002.jpg")).readBytes()
            assertTrue(ImageCheck.isValid(second))
        }
    }

    // 10
    @Test fun t10_theChapterIsOnlyCompletedWhenEveryImageIsValid() = runBlocking {
        answers[url("md-a-6", 3)] = TestImages.jpeg("rota").let { it.copyOf(it.size - 2) }
        enqueue("md-a", "6")
        runQueue()
        assertFailedOnPage("md-a-6", 3, "cortada")
        // Lo válido se aprovecha al reintentar; la imagen ya llega bien y el capítulo se completa entero.
        answers.remove(url("md-a-6", 3))
        fetched.clear()
        downloads.retry(listOf("md-a-6"))
        runQueue()
        val r = row("md-a-6")
        assertEquals(DownloadState.DONE, r.downloadState)
        assertEquals(listOf(url("md-a-6", 3)), fetched.toList())
        ZipFile(downloads.fileFor(r)).use { zip ->
            assertEquals(4, zip.size())
            zip.entries().toList().forEach { e -> assertTrue(e.name, ImageCheck.isValid(zip.getInputStream(e).readBytes())) }
        }
    }

    // 11
    @Test fun t11_checkingAnImageDoesNotReadItWhole() {
        // Una imagen grande (8 MB): comprobarla solo lee su principio y su final. 300 comprobaciones
        // (un capítulo largo) en mucho menos de un segundo; antes no se comprobaba nada.
        val big = TestImages.jpeg(ByteArray(8 * 1024 * 1024) { (it % 251).toByte() })
        repeat(20) { ImageCheck.check(big) } // calentamiento
        val started = System.nanoTime()
        repeat(300) { assertTrue(ImageCheck.check(big) is ImageCheck.Result.Valid) }
        val ms = (System.nanoTime() - started) / 1_000_000
        assertTrue("300 comprobaciones de 8 MB en $ms ms", ms < 1_000)
        // El reparto en paralelo y los aciertos de caché siguen igual: ver DownloadBenchmark (perf).
        assertEquals(3, DownloadManager.PAGES_IN_PARALLEL)
    }

    // 12
    @Test fun t12_aFailedChapterDoesNotStopTheRestOfTheQueue() = runBlocking {
        answers[url("md-b-2", 2)] = "<html>bloqueado</html>".toByteArray()
        enqueue("md-b", "1", "2", "3")
        runQueue()
        assertEquals(DownloadState.DONE, row("md-b-1").downloadState)
        assertEquals(DownloadState.FAILED, row("md-b-2").downloadState)
        assertEquals(DownloadState.DONE, row("md-b-3").downloadState)
        assertEquals(DownloadErrorKind.INVALID_FILE, row("md-b-2").failureKind)
        // Se clasifica como archivo inválido (no como 404 ni error desconocido).
        assertEquals(DownloadErrorKind.INVALID_FILE, DownloadErrors.classify(InvalidImage(ImageCheck.TEXT)))
    }
}

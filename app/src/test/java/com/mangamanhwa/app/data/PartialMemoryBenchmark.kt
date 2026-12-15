package com.mangamanhwa.app.data

import androidx.room.Room
import com.mangamanhwa.app.data.download.DownloadManager
import com.mangamanhwa.app.data.download.DownloadNotifier
import com.mangamanhwa.app.data.download.DownloadState
import com.mangamanhwa.app.data.local.AppDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import kotlin.random.Random

/**
 * M3 §4 — Memoria al guardar aparte lo bajado de un capítulo que no se completó (keepPartial).
 *
 * Solo bajo demanda: `./gradlew :app:testDebugUnitTest --tests '*PartialMemoryBenchmark' -Dperf=<archivo.md>`.
 * Usa solo lo que ya existía en v1.0.132 (la cola real, Room en memoria y una fuente simulada sin red), para
 * poder ejecutarla igual con el código anterior y con el nuevo. Capítulos largos en los que la última imagen
 * da 404: se bajan todas las demás, el capítulo falla y lo bajado se guarda aparte.
 *
 * «Memoria viva pico»: un hilo aparte fuerza la recogida de basura y mide la memoria ocupada cada pocos
 * milisegundos mientras dura la descarga; así se mide lo que de verdad se retiene (no la basura pendiente).
 * Es una medición en el ordenador (JVM + Robolectric), no en un teléfono: sirve para comparar.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PartialMemoryBenchmark {
    private val context = RuntimeEnvironment.getApplication()

    private class Row(val name: String, val pages: Int, val pageKb: Int, val peakMb: Double, val kept: Int, val totalMs: Long)

    private fun measure(name: String, pages: Int, pageBytes: Int, failLast: Boolean = true): Row = runBlocking {
        File(context.cacheDir, "descargas-parciales").deleteRecursively()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val payload = Random(pages).nextBytes(pageBytes - 40)
        val id = "src-1"
        val downloads = DownloadManager(context, db).apply {
            pagesOf = { _ -> List(pages) { "https://img.test/$id/${it + 1}.jpg" } }
            bytesOf = { url ->
                if (failLast && url.endsWith("/$pages.jpg")) throw IOException("La página no se pudo descargar (error 404).")
                TestImages.jpeg(payload)
            }
            cachedOf = { null }
            wifiOnlyOf = { false }
            unmetered = { true }
            online = { true }
            freeSpace = { 10L * 1024 * 1024 * 1024 }
        }
        val manga = Manga("src", "Obra larga", null, "", null, null, "ko", emptyList(), emptyList())
        downloads.enqueue(manga, listOf(Chapter(id, "src", "1", null, null, "es", listOf("g"), pages, null)))
        val rt = Runtime.getRuntime()
        repeat(2) { System.gc(); Thread.sleep(50) }
        val base = rt.totalMemory() - rt.freeMemory()
        val running = java.util.concurrent.atomic.AtomicBoolean(true)
        val peakBytes = java.util.concurrent.atomic.AtomicLong(0)
        val sampler = Thread {
            while (running.get()) {
                System.gc()
                peakBytes.accumulateAndGet(rt.totalMemory() - rt.freeMemory() - base, ::maxOf)
                Thread.sleep(5)
            }
        }.apply { start() }
        val started = System.nanoTime()
        downloads.processQueue(wifiOnly = false) { false }
        val total = (System.nanoTime() - started) / 1_000_000
        running.set(false)
        sampler.join()
        val peak = peakBytes.get()
        val row = db.downloadDao().get(id)!!
        assertEquals(if (failLast) DownloadState.FAILED else DownloadState.DONE, row.downloadState)
        val kept = downloads.partialPages.count(id)
        if (failLast) assertEquals("$name: se guardan aparte todas las que llegaron", pages - 1, kept)
        db.close()
        File(context.filesDir, "downloads").deleteRecursively()
        File(context.cacheDir, "descargas-parciales").deleteRecursively()
        Row(name, pages, pageBytes / 1000, peak / (1024.0 * 1024.0), kept, total)
    }

    @Test fun benchmark() {
        val out = System.getProperty("perf")
        assumeTrue("Solo bajo demanda (-Dperf=<archivo.md>)", !out.isNullOrBlank())
        DownloadNotifier.watchEnabled = false
        runCatching {
            androidx.work.WorkManager.initialize(context, androidx.work.Configuration.Builder().setExecutor { }.setTaskExecutor { }.build())
        }
        measure("calentamiento", 20, 100_000)
        val rows = listOf(
            measure("Capítulo completo (referencia, sin fallo)", 120, 400_000, failLast = false),
            measure("Fallido · 40 imágenes", 40, 400_000),
            measure("Fallido · 120 imágenes", 120, 400_000),
            measure("Fallido · 240 imágenes", 240, 400_000),
            measure("Capítulo completo · 60 imágenes grandes (referencia)", 60, 1_500_000, failLast = false),
            measure("Fallido · 60 imágenes grandes", 60, 1_500_000),
        )
        val sb = StringBuilder()
        sb.appendLine("| Medición | Imágenes | kB por imagen | Memoria viva pico (MB) | Guardadas aparte | Tiempo total (ms) |")
        sb.appendLine("|---|---|---|---|---|---|")
        rows.forEach { r -> sb.appendLine("| ${r.name} | ${r.pages} | ${r.pageKb} | ${"%.1f".format(r.peakMb)} | ${r.kept} | ${r.totalMs} |") }
        File(out).apply { parentFile?.mkdirs() }.writeText(sb.toString())
        println(sb)
        DownloadNotifier.watchEnabled = true
    }
}

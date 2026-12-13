package com.mangamanhwa.app.data

import coil3.ColorImage
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.request.ImageRequest
import coil3.request.Options
import coil3.request.SuccessResult
import com.mangamanhwa.app.ui.reader.DiskOnlyDecoder
import com.mangamanhwa.app.ui.reader.FrameStats
import com.mangamanhwa.app.ui.reader.ReaderMetrics
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Anexo I §3, §4 y §9: fluidez del lector, prioridad de lo visible y precarga sin decodificar. */
@RunWith(RobolectricTestRunner::class)
class ReaderSmoothnessTest {
    @After fun reset() = ReaderPriority.reset()

    @Test fun frameStatsCountJankPercentilesAndWhatWasRunning() {
        val f = FrameStats(capacity = 100)
        f.budgetMs = 1000.0 / 120 // 120 Hz: plazo de 8,3 ms, tirón a partir de 16,7 ms
        repeat(90) { f.add(6.0) }
        repeat(8) { f.add(20.0, FrameStats.Context(visibleLoading = true)) }
        f.add(60.0, FrameStats.Context(prefetching = true, downloading = true))
        f.add(120.0)
        assertEquals(100, f.frames)
        assertEquals(10, f.janky)
        assertEquals(2, f.hitches)
        assertEquals(6.0, f.percentile(50)!!, 0.0)
        assertEquals(20.0, f.percentile(95)!!, 0.0)
        assertEquals(60.0, f.percentile(99)!!, 0.0)
        val text = f.describe()
        assertTrue(text, text.contains("Fotogramas: 100 (pantalla a 120 Hz)"))
        assertTrue(text, text.contains("Con tirón: 10 (10.0 %)"))
        assertTrue(text, text.contains("cargaba una página visible 8 · precargaba 1 · descargaba 1"))
    }

    @Test fun frameStatsKeepOnlyTheLastFramesForPercentilesButCountAll() {
        val f = FrameStats(capacity = 10)
        repeat(10) { f.add(100.0) }
        repeat(10) { f.add(5.0) }
        assertEquals(20, f.frames)
        assertEquals(5.0, f.percentile(99)!!, 0.0)
        assertTrue(FrameStats().describe().contains("Aún sin medir"))
    }

    @Test fun lowerPriorityWorkWaitsForVisiblePagesButNeverForever() = runBlocking {
        // Sin páginas visibles cargando no se espera nada.
        assertFalse(ReaderPriority.awaitReader())
        // Con una cargando, espera a que termine.
        ReaderPriority.visibleLoadStarted()
        val waited = async { val t = System.currentTimeMillis(); ReaderPriority.awaitReader(5_000); System.currentTimeMillis() - t }
        delay(150)
        ReaderPriority.visibleLoadFinished()
        val ms = waited.await()
        assertTrue("esperó $ms ms", ms in 100..2_000)
        // Si la página no termina nunca, la descarga sigue tras el tiempo máximo.
        ReaderPriority.visibleLoadStarted()
        val t = System.currentTimeMillis()
        assertTrue(ReaderPriority.awaitReader(200))
        assertTrue(System.currentTimeMillis() - t < 2_000)
        assertEquals(2, ReaderPriority.yields)
        ReaderPriority.visibleLoadFinished()
        ReaderPriority.visibleLoadFinished() // de más: nunca baja de cero
        assertEquals(0, ReaderPriority.visibleLoads)
    }

    private data class Probe(val id: String)

    /** La precarga guarda la imagen pero no la decodifica (antes se decodificaba entera y se tiraba). */
    @Test fun prefetchDoesNotDecodeTheImage() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        var read = false
        val fetcher = Fetcher.Factory<Probe> { data, options, _ ->
            Fetcher {
                SourceFetchResult(
                    source = ImageSource(Buffer().write(ByteArray(64) { 1 }), options.fileSystem),
                    mimeType = "image/jpeg",
                    dataSource = DataSource.NETWORK,
                ).also { read = data.id.isNotEmpty() }
            }
        }
        val loader = ImageLoader.Builder(context).components { add(fetcher) }.build()
        val result = loader.execute(
            ImageRequest.Builder(context).data(Probe("página")).decoderFactory(DiskOnlyDecoder).build(),
        )
        assertTrue(read)
        assertTrue("$result", result is SuccessResult)
        assertTrue("no debe haber imagen decodificada", (result as SuccessResult).image is ColorImage)
    }

    @Test fun metricsDescribeSmoothnessMemoryAndGarbageCollection() {
        val m = ReaderMetrics()
        val mb = 1024L * 1024
        m.markStart(ReaderMetrics.RuntimeSnapshot(nativeBytes = 50 * mb, gcCount = 10, gcBlockingCount = 1, gcTimeMs = 100))
        m.markStart(ReaderMetrics.RuntimeSnapshot(nativeBytes = 0, gcCount = 999, gcBlockingCount = 999, gcTimeMs = 999)) // solo la primera
        m.transition(300); m.transition(200)
        m.pageShown(100); m.pageShown(300)
        m.frames.add(5.0)
        val text = m.describe(
            40 * mb, 250 * mb, 120 * mb, 512 * mb,
            now = ReaderMetrics.RuntimeSnapshot(180 * mb, gcCount = 25, gcBlockingCount = 3, gcTimeMs = 400, imageMemoryBytes = 30 * mb, imageMemoryMaxBytes = 100 * mb),
        )
        assertTrue(text, text.contains("Páginas visibles cargadas: 2 (media 200 ms, P95 300 ms)"))
        assertTrue(text, text.contains("2 capítulos abiertos"))
        assertTrue(text, text.contains("Memoria nativa (imágenes): 180 MB"))
        assertTrue(text, text.contains("Imágenes en memoria: 30 MB de 100 MB"))
        assertTrue(text, text.contains("Recolector de basura en la sesión: 15 veces (2 bloqueantes), 300 ms"))
        assertTrue(text, text.contains("Fotogramas: 1"))
    }

    /** §4: mientras no se conoce una página se reserva el alto típico del capítulo (la lista no salta). */
    @Test fun unknownPagesReserveTheTypicalHeightOfTheChapter() {
        val pages = listOf(
            com.mangamanhwa.app.ui.reader.PageInfo(720, 2400),
            com.mangamanhwa.app.ui.reader.PageInfo(720, 2400),
            com.mangamanhwa.app.ui.reader.PageInfo(720, 2400),
            com.mangamanhwa.app.ui.reader.PageInfo(720, 600), // créditos finales, más cortos
        )
        val typical = com.mangamanhwa.app.ui.reader.PageLayout.typicalRatio(pages)
        assertEquals(0.3f, typical, 0.001f)
        assertEquals(typical, com.mangamanhwa.app.ui.reader.PageLayout.ratioFor(null, typical), 0f)
        assertEquals(com.mangamanhwa.app.ui.reader.PageLayout.DEFAULT_RATIO, com.mangamanhwa.app.ui.reader.PageLayout.typicalRatio(emptyList()), 0f)
    }

    @Test fun metricsSayWherePagesCameFromAndTheTemperature() {
        val m = ReaderMetrics()
        m.pageShown(50, "memoria"); m.pageShown(80, "disco (caché)"); m.pageShown(90, "disco (descarga)"); m.pageShown(900, "red")
        m.thermalMax = 3
        val text = m.describe(null, null, 1, 2, now = ReaderMetrics.RuntimeSnapshot(0, null, null, null, thermal = 1))
        assertTrue(text, text.contains("Desde: memoria 1 · disco 2 · red 1"))
        assertTrue(text, text.contains("Temperatura del móvil: algo caliente (llegó a muy caliente (baja el rendimiento))"))
    }
}

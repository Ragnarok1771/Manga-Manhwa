package com.mangamanhwa.app.data

import com.mangamanhwa.app.ui.reader.PrefetchPlan
import com.mangamanhwa.app.ui.reader.ReaderMetrics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Auditoría v1.0.62 §4: qué se precarga y cuándo (sin red). */
class ReaderPrefetchTest {
    private fun ch(n: String, title: String? = null) = Chapter("c$n-$title", "s", n, null, title, "es", listOf("g"), 0, null)

    @Test fun targetsSkipNoticesAndRespectCount() {
        val all = listOf(ch("11"), ch("12"), ch("12.5", "Aviso"), ch("13"), ch("14"))
        val current = all[0]
        assertEquals(emptyList<String>(), PrefetchPlan.targets(all, current, 0).map { it.numberValue })
        assertEquals(listOf(12.0), PrefetchPlan.targets(all, current, 1).map { it.numberValue })
        // El aviso entre el 12 y el 13 nunca se precarga.
        assertEquals(listOf(13.0, 14.0), PrefetchPlan.targets(all, all[1], 2).map { it.numberValue })
        // Al final no hay nada que precargar.
        assertEquals(emptyList<Double?>(), PrefetchPlan.targets(all, all.last(), 2).map { it.numberValue })
    }

    @Test fun nextChapterImagesWaitForTheCurrentOnes() {
        // 30 páginas y ventana de 6: hasta la 23 quedan páginas del actual sin pedir.
        assertFalse(PrefetchPlan.imagesAllowed(currentPage = 0, total = 30, ahead = 6))
        assertFalse(PrefetchPlan.imagesAllowed(currentPage = 22, total = 30, ahead = 6))
        assertTrue(PrefetchPlan.imagesAllowed(currentPage = 23, total = 30, ahead = 6))
        // Capítulo corto: ya están todas pedidas desde el principio.
        assertTrue(PrefetchPlan.imagesAllowed(currentPage = 0, total = 5, ahead = 6))
        assertFalse(PrefetchPlan.imagesAllowed(currentPage = 0, total = 0, ahead = 6))
    }

    @Test fun pageListsExpire() {
        val now = 1_000_000_000L
        assertTrue(PrefetchPlan.fresh(now - 60_000, now))
        assertFalse(PrefetchPlan.fresh(now - PrefetchPlan.PAGE_LIST_TTL_MS, now))
    }

    @Test fun metricsAreMeasuredSeparately() {
        val m = ReaderMetrics()
        m.pageList(320, fromPrefetch = false)
        m.transition(450)
        m.firstImage(800)
        m.imageLoaded(100); m.imageLoaded(300)
        m.prefetchedList(); m.prefetchedPage(); m.prefetchedPage()
        m.pending = 3
        val mb = 1024L * 1024
        val text = m.describe(40 * mb, 250 * mb, 120 * mb, 512 * mb)
        assertTrue(text, text.contains("Lista de páginas: 320 ms"))
        assertTrue(text, text.contains("Cambio de capítulo: 450 ms"))
        assertTrue(text, text.contains("Primera imagen: 800 ms"))
        assertTrue(text, text.contains("Carga media de imagen: 200 ms"))
        assertTrue(text, text.contains("pendientes: 3"))
        assertTrue(text, text.contains("1 listas de páginas, 2 imágenes"))
        assertTrue(text, text.contains("Caché temporal: 40 MB de 250 MB"))
        assertTrue(text, text.contains("Memoria: 120 MB de 512 MB"))
    }

    @Test fun defaultsAreOneChapterWifiOnly250Mb() {
        val d = PrefetchOptions()
        assertEquals(1, d.chapters)
        assertTrue(d.wifiOnly)
        assertEquals(250, d.cacheMb)
    }
}

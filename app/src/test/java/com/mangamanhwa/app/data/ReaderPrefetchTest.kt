package com.mangamanhwa.app.data

import com.mangamanhwa.app.ui.reader.PrefetchMemory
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

    /**
     * Auditoría v1.0.74 §6: en una sesión larga lo recordado de la precarga no crece con los capítulos
     * leídos. Simulación (sin red ni imágenes reales): 300 capítulos de 40 páginas leídos seguidos, con
     * 0, 1, 2 y 3 capítulos de precarga. Mide peticiones y el máximo recordado; no es una medida del móvil.
     */
    @Test fun longSessionMemoryStaysWithinTheWindow() {
        val chapters = (1..300).map { ch(it.toString()) }
        val pages = { c: Chapter -> (1..40).map { "https://img.test/${c.id}/$it.jpg" } }
        val report = StringBuilder("Sesión larga simulada (300 capítulos × 40 páginas):\n")
        for (count in 0..3) {
            val memory = PrefetchMemory()
            var listRequests = 0
            var imageRequests = 0
            var fromPrefetch = 0
            var maxLists = 0
            var maxUrls = 0
            var unbounded = 0 // Lo que se habría acumulado sin olvidar nada (versión anterior).
            for (current in chapters) {
                // Abrir el capítulo: su lista, de la precarga si la hay.
                // Precargado: sus imágenes ya están en el disco; si no, se piden al abrirlo.
                if (memory.take(current.id) != null) fromPrefetch++ else { listRequests++; imageRequests += 40 }
                val targets = PrefetchPlan.targets(chapters, current, count)
                memory.keepOnly(targets.mapTo(HashSet()) { it.id })
                for (t in targets) {
                    val list = memory.list(t.id) ?: pages(t).also { memory.put(t.id, it); listRequests++ }
                    for (url in list) if (memory.claim(url)) { imageRequests++; unbounded++ }
                }
                maxLists = maxOf(maxLists, memory.listCount)
                maxUrls = maxOf(maxUrls, memory.urlCount)
            }
            assertTrue("listas: $maxLists", maxLists <= count)
            assertTrue("imágenes: $maxUrls", maxUrls <= count * 40)
            if (count > 0) assertEquals(299, fromPrefetch) // Todos menos el primero, ya preparados.
            report.append("· Precarga $count: $listRequests listas y $imageRequests imágenes pedidas ($fromPrefetch capítulos ya preparados), ")
                .append("máximo recordado $maxLists listas y $maxUrls imágenes; sin acotar serían $unbounded\n")
        }
        println(report)
    }

    @Test fun releasedImagesCanBeRequestedAgain() {
        val memory = PrefetchMemory()
        memory.put("c2", listOf("a", "b"))
        memory.keepOnly(setOf("c2"))
        assertTrue(memory.claim("a"))
        assertFalse(memory.claim("a")) // Ya pedida: el lector mira si sigue en la caché.
        memory.release("a") // La caché la descartó (límite de espacio): se puede pedir otra vez.
        assertTrue(memory.claim("a"))
        // Al salir de la ventana se olvida todo lo de ese capítulo.
        memory.keepOnly(setOf("c3"))
        assertEquals(0, memory.listCount)
        assertEquals(0, memory.urlCount)
    }

    @Test fun stalePageListsAreNotReused() {
        var now = 1_000_000_000L
        val memory = PrefetchMemory { now }
        memory.put("c2", listOf("a"))
        assertEquals(listOf("a"), memory.list("c2"))
        now += PrefetchPlan.PAGE_LIST_TTL_MS
        assertEquals(null, memory.list("c2"))
        assertEquals(null, memory.take("c2"))
    }
}

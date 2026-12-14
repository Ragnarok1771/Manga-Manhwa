package com.mangamanhwa.app.ui.reader

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * M1.2, anexo definitivo del lector §6 y §12: la precarga prepara IMÁGENES de los capítulos siguientes,
 * pronto, sin repetir nada, sin cancelar lo aprovechable, saltando fallos y aprovechando lo ya guardado
 * aunque la lista caduque. Sin red ni Android: tiempo virtual y una fuente simulada.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReaderPrefetchImagesTest {
    private val stage = PrefetchPlan.Stage.ALL

    private fun target(id: String, n: Int) = PrefetchTarget("c0", id, (1..n).map { "https://img.test/$id/$it.jpg" })

    @Test fun stageStartsWithTheFirstImageAndGrowsAtHalf() {
        assertEquals(PrefetchPlan.Stage.NONE, PrefetchPlan.stage(firstImageSeen = false, currentPage = 25, total = 30, ahead = 6))
        assertEquals(PrefetchPlan.Stage.HEAD, PrefetchPlan.stage(true, 0, 30, 6))
        assertEquals(PrefetchPlan.Stage.HEAD, PrefetchPlan.stage(true, 14, 30, 6))
        assertEquals(PrefetchPlan.Stage.ALL, PrefetchPlan.stage(true, 15, 30, 6))
        assertEquals(PrefetchPlan.Stage.ALL, PrefetchPlan.stage(true, 0, 5, 6)) // Capítulo corto.
        assertEquals(PrefetchPlan.Stage.NONE, PrefetchPlan.stage(true, 0, 0, 6))
    }

    @Test fun staleListKeepsTheImagesAlreadyOnDisk() {
        val old = listOf("old/1", "old/2", "old/3")
        val fresh = listOf("new/1", "new/2", "new/3")
        assertEquals(listOf("old/1", "new/2", "old/3"), PrefetchPlan.merge(old, fresh) { it == "old/1" || it == "old/3" })
        // Otro número de páginas: la lista nueva sin más (no se mezclan capítulos distintos).
        assertEquals(listOf("new/1"), PrefetchPlan.merge(old, listOf("new/1")) { true })
    }

    @Test fun staleListIsStillHandedOverToOpenTheChapter() {
        var now = 1_000_000L
        val memory = PrefetchMemory { now }
        memory.put("c2", listOf("a", "b"))
        assertEquals(PreparedList(listOf("a", "b"), fresh = true), memory.anyList("c2"))
        now += PrefetchPlan.PAGE_LIST_TTL_MS
        assertEquals(PreparedList(listOf("a", "b"), fresh = false), memory.takeAny("c2"))
        assertNull(memory.takeAny("c2")) // Se saca una sola vez.
    }

    /** Pruebas del bucle con una fuente controlada. */
    private class Rig(scope: TestScope, var allowed: Boolean = true, val failing: Set<String> = emptySet(), val fetchMs: Long = 100) {
        val memory = PrefetchMemory()
        val status = PrefetchStatus()
        val cache = HashSet<String>()
        val requested = ArrayList<String>()
        var turns = 0
        val input = MutableStateFlow(ImagePrefetcher.Input(PrefetchPlan.Stage.NONE, emptyList()))
        val prefetcher = ImagePrefetcher(
            memory, status,
            fetch = { url ->
                requested += url
                delay(fetchMs)
                if (url in failing) false else { cache += url; true }
            },
            inCache = { it in cache },
            allowedNow = { allowed },
            awaitTurn = { turns++ },
            clock = { scope.testScheduler.currentTime },
        )
    }

    @Test fun preparesEveryImageOnceInReadingOrder() = runTest {
        val rig = Rig(this)
        val job = launch { rig.prefetcher.run(rig.input) }
        rig.input.value = ImagePrefetcher.Input(stage, listOf(target("c1", 5), target("c2", 3)))
        advanceUntilIdle()
        assertEquals((1..5).map { "https://img.test/c1/$it.jpg" } + (1..3).map { "https://img.test/c2/$it.jpg" }, rig.requested)
        // Lo que se lee va antes: se espera el turno antes de cada imagen.
        assertEquals(8, rig.turns)
        // Volver a recibir los mismos capítulos no repite nada.
        rig.input.value = ImagePrefetcher.Input(stage, listOf(target("c1", 5), target("c2", 3), target("c3", 1)))
        advanceUntilIdle()
        assertEquals(9, rig.requested.size)
        assertTrue(rig.status.describe(), rig.status.describe().contains("5 de 5 imágenes preparadas"))
        job.cancel()
    }

    @Test fun headStageOnlyPreparesTheFirstPages() = runTest {
        val rig = Rig(this)
        val job = launch { rig.prefetcher.run(rig.input) }
        rig.input.value = ImagePrefetcher.Input(PrefetchPlan.Stage.HEAD, listOf(target("c1", 30)))
        advanceUntilIdle()
        assertEquals(PrefetchPlan.HEAD_PAGES, rig.requested.size)
        rig.input.value = ImagePrefetcher.Input(PrefetchPlan.Stage.ALL, listOf(target("c1", 30)))
        advanceUntilIdle()
        assertEquals(30, rig.requested.size)
        assertEquals(30, rig.requested.toSet().size)
        job.cancel()
    }

    @Test fun aNewTargetDoesNotCancelTheImageInFlight() = runTest {
        val rig = Rig(this, fetchMs = 1_000)
        val job = launch { rig.prefetcher.run(rig.input) }
        rig.input.value = ImagePrefetcher.Input(stage, listOf(target("c1", 2)))
        runCurrent()
        testScheduler.advanceTimeBy(500) // A medias de la primera imagen llega la lista del siguiente.
        rig.input.value = ImagePrefetcher.Input(stage, listOf(target("c1", 2), target("c2", 2)))
        advanceUntilIdle()
        // Antes el efecto se reiniciaba: la primera imagen se cancelaba y se pedía otra vez.
        assertEquals(4, rig.requested.size)
        assertEquals(4, rig.requested.toSet().size)
        assertEquals(4, rig.cache.size)
        job.cancel()
    }

    @Test fun failedImagesAreSkippedAndThreeInARowStop() = runTest {
        val t = target("c1", 10)
        // Una que falla: se salta y se sigue (antes se paraba toda la precarga).
        val one = Rig(this, failing = setOf(t.pages[1]))
        val job1 = launch { one.prefetcher.run(one.input) }
        one.input.value = ImagePrefetcher.Input(stage, listOf(t))
        advanceUntilIdle()
        assertEquals(10, one.requested.size)
        assertEquals(9, one.cache.size)
        assertTrue(one.memory.claim(t.pages[1])) // Liberada: se pedirá al abrir el capítulo.
        job1.cancel()
        // Tres seguidas: la fuente limita o no responde; se para y queda el motivo en el diagnóstico.
        val three = Rig(this, failing = t.pages.subList(2, 5).toSet())
        val job2 = launch { three.prefetcher.run(three.input) }
        three.input.value = ImagePrefetcher.Input(stage, listOf(t))
        advanceUntilIdle()
        assertEquals(5, three.requested.size)
        assertTrue(job2.isCompleted)
        assertTrue(three.status.describe(), three.status.describe().contains("Detenida: 3 imágenes seguidas no cargaron"))
    }

    @Test fun withoutAllowedNetworkNothingIsRequested() = runTest {
        val rig = Rig(this, allowed = false)
        val job = launch { rig.prefetcher.run(rig.input) }
        rig.input.value = ImagePrefetcher.Input(stage, listOf(target("c1", 3)))
        testScheduler.advanceTimeBy(ImagePrefetcher.NETWORK_RECHECK_MS * 3)
        runCurrent()
        assertEquals(0, rig.requested.size)
        assertTrue(rig.status.describe(), rig.status.describe().contains("en pausa por la red"))
        assertTrue(rig.memory.claim("https://img.test/c1/1.jpg")) // Nada queda retenido.
        rig.memory.release("https://img.test/c1/1.jpg")
        // Vuelve el Wi-Fi sin pasar de página: a la siguiente comprobación sigue donde iba.
        rig.allowed = true
        testScheduler.advanceTimeBy(ImagePrefetcher.NETWORK_RECHECK_MS + 1_000)
        runCurrent()
        assertEquals(3, rig.requested.size)
        job.cancel()
    }

    @Test fun cancellingReleasesTheImageInFlight() = runTest {
        val rig = Rig(this, fetchMs = 1_000)
        val job = launch { rig.prefetcher.run(rig.input) }
        val t = target("c1", 2)
        rig.input.value = ImagePrefetcher.Input(stage, listOf(t))
        runCurrent()
        testScheduler.advanceTimeBy(500)
        job.cancel() // Se cambió de capítulo.
        advanceUntilIdle()
        assertTrue(rig.memory.claim(t.pages[0]))
    }

    @Test fun imagesEvictedFromTheCacheAreRequestedAgain() = runTest {
        val rig = Rig(this)
        val t = target("c1", 3)
        t.pages.forEach { rig.memory.claim(it) } // Pedidas al leer el capítulo anterior.
        rig.cache += t.pages[0]
        rig.cache += t.pages[2] // La 2 la descartó la caché por su límite.
        val job = launch { rig.prefetcher.run(rig.input) }
        rig.input.value = ImagePrefetcher.Input(stage, listOf(t))
        advanceUntilIdle()
        assertEquals(listOf(t.pages[1]), rig.requested)
        assertTrue(rig.status.describe(), rig.status.describe().contains("3 de 3 imágenes preparadas"))
        job.cancel()
    }

    @Test fun waitsForTheReaderBeforeEachImage() = runTest {
        val gate = CompletableDeferred<Unit>()
        val requested = ArrayList<String>()
        val prefetcher = ImagePrefetcher(
            PrefetchMemory(), PrefetchStatus(),
            fetch = { requested += it; true },
            inCache = { false },
            allowedNow = { true },
            awaitTurn = { gate.await() },
        )
        val input = MutableStateFlow(ImagePrefetcher.Input(stage, listOf(target("c1", 2))))
        val job = launch { prefetcher.run(input) }
        advanceUntilIdle()
        assertEquals(0, requested.size) // La página visible aún se está cargando.
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(2, requested.size)
        job.cancel()
    }

    // ---------------------------------------------------------------------------------------------
    // Simulación: antes frente a ahora (M1.2, anexo §12). Capítulos de 30 páginas, imagen en 400 ms,
    // lista en 300 ms. No es una medida del móvil: compara las dos políticas con la misma fuente.
    // ---------------------------------------------------------------------------------------------

    private data class Scenario(
        val name: String,
        val paceMs: Long,
        val chapters: Int = 1,
        val rotatingUrls: Boolean = false,
        val failSecondPage: Boolean = false,
    )

    private data class Outcome(
        val firstImageReady: Int,
        val opens: Int,
        val pagesReady: Int,
        val imageRequests: Int,
        val duplicateRequests: Int,
        val maxLists: Int,
    ) {
        override fun toString() =
            "primera imagen lista al abrir $firstImageReady de $opens; páginas ya en el disco al abrir $pagesReady de ${opens * PAGES}; " +
                "imágenes pedidas $imageRequests (repetidas $duplicateRequests); listas recordadas como máximo $maxLists"
    }

    private class Source(val rotating: Boolean) {
        private var version = 0
        val cache = HashSet<String>()
        val requested = ArrayList<String>()
        fun list(chapter: Int): List<String> {
            if (rotating) version++
            return (1..PAGES).map { "https://img.test/$chapter/$it.jpg?v=$version" }
        }
    }

    private suspend fun TestScope.simulate(s: Scenario, newPolicy: Boolean, chaptersRead: Int = 6): Outcome {
        val source = Source(s.rotatingUrls)
        val memory = PrefetchMemory { testScheduler.currentTime }
        var firstReady = 0
        var pagesReady = 0
        var maxLists = 0
        fun fails(url: String) = s.failSecondPage && url.contains("/2.jpg")
        suspend fun fetch(url: String): Boolean {
            source.requested += url
            delay(IMAGE_MS)
            return if (fails(url)) false else { source.cache += url; true }
        }
        for (chapter in 1..chaptersRead) {
            // Abrir el capítulo (lo de la lectura del anterior ya está en el disco o no).
            val pages: List<String> = if (newPolicy) {
                val prepared = memory.takeAny(chapter.toString())
                when {
                    prepared == null -> { delay(LIST_MS); source.list(chapter) }
                    prepared.fresh -> prepared.pages
                    else -> { delay(LIST_MS); PrefetchPlan.merge(prepared.pages, source.list(chapter)) { it in source.cache } }
                }
            } else {
                memory.take(chapter.toString()) ?: run { delay(LIST_MS); source.list(chapter) }
            }
            if (chapter > 1) {
                if (pages[0] in source.cache) firstReady++
                pagesReady += pages.count { it in source.cache }
            }
            if (pages[0] !in source.cache) fetch(pages[0]) // La primera imagen del actual.
            // Listas de los siguientes (como el ViewModel).
            val targets = (chapter + 1..chapter + s.chapters).filter { it <= chaptersRead }
            memory.keepOnly(targets.mapTo(HashSet()) { it.toString() })
            val prepared = targets.map { next ->
                val known = memory.anyList(next.toString())
                val list = when {
                    known != null && known.fresh -> known.pages
                    known != null && newPolicy -> { delay(LIST_MS); PrefetchPlan.merge(known.pages, source.list(next)) { it in source.cache } }
                    else -> { delay(LIST_MS); source.list(next) }
                }
                memory.put(next.toString(), list)
                PrefetchTarget(chapter.toString(), next.toString(), list)
            }
            maxLists = maxOf(maxLists, memory.listCount)
            val page = MutableStateFlow(0)
            val job = if (newPolicy) {
                val input = MutableStateFlow(ImagePrefetcher.Input(PrefetchPlan.Stage.NONE, prepared))
                launch { page.collect { input.value = ImagePrefetcher.Input(PrefetchPlan.stage(true, it, PAGES, 6), prepared) } }.let { watcher ->
                    launch {
                        try {
                            ImagePrefetcher(memory, PrefetchStatus(), ::fetch, { it in source.cache }, { true }, {}).run(input)
                        } finally {
                            watcher.cancel()
                        }
                    }
                }
            } else {
                // La política anterior (v1.0.97): solo con las 6 últimas páginas y se para al primer fallo.
                launch {
                    page.first { PrefetchPlan.imagesAllowed(it, PAGES, 6) }
                    for (t in prepared) for (url in t.pages) {
                        if (!memory.claim(url) && url in source.cache) continue
                        if (!fetch(url)) { memory.release(url); return@launch }
                    }
                }
            }
            for (p in 1 until PAGES) { delay(s.paceMs); page.value = p }
            delay(s.paceMs)
            job.cancel()
            // Un poco de margen para que la cancelación termine antes de abrir el siguiente.
            runCurrent()
        }
        val duplicates = source.requested.size - source.requested.toSet().size
        return Outcome(firstReady, chaptersRead - 1, pagesReady, source.requested.size, duplicates, maxLists)
    }

    @Test fun simulatedReadingBeforeAndAfter() = runTest {
        val scenarios = listOf(
            Scenario("lector normal (4 s por página)", 4_000),
            Scenario("lector rápido (0,4 s por página)", 400),
            Scenario("lector lento (25 s por página; la lista caduca y la fuente cambia las direcciones)", 25_000, rotatingUrls = true),
            Scenario("una página de cada capítulo falla", 4_000, failSecondPage = true),
            Scenario("precarga de 2 capítulos, lector normal", 4_000, chapters = 2),
            Scenario("precarga desactivada", 4_000, chapters = 0),
        )
        val report = StringBuilder("Precarga simulada (6 capítulos × $PAGES páginas; imagen $IMAGE_MS ms, lista $LIST_MS ms):\n")
        for (s in scenarios) {
            val before = simulate(s, newPolicy = false)
            val after = simulate(s, newPolicy = true)
            report.append("· ${s.name}\n    antes: $before\n    ahora: $after\n")
            assertEquals(s.name, 0, after.duplicateRequests) // Nada se descarga dos veces.
            assertTrue(s.name, after.pagesReady >= before.pagesReady)
            assertTrue(s.name, after.maxLists <= s.chapters)
            if (s.chapters == 0) {
                assertEquals(0, after.pagesReady)
                assertEquals(6, after.imageRequests) // Solo la primera imagen de cada capítulo al abrirlo.
            } else {
                assertEquals(s.name, after.opens, after.firstImageReady) // «Siguiente»: la primera imagen ya está.
            }
        }
        val fast = scenarios[1]
        assertTrue(simulate(fast, true).pagesReady > simulate(fast, false).pagesReady)
        val slow = scenarios[2]
        assertTrue(simulate(slow, true).pagesReady > simulate(slow, false).pagesReady)
        val failing = scenarios[3]
        assertTrue(simulate(failing, true).pagesReady > simulate(failing, false).pagesReady)
        println(report)
    }

    @Test fun statusIsReadableAndHasNoAddresses() = runTest {
        val rig = Rig(this)
        val job = launch { rig.prefetcher.run(rig.input) }
        advanceUntilIdle()
        assertTrue(rig.status.describe().contains("esperando a la primera imagen"))
        rig.input.value = ImagePrefetcher.Input(stage, listOf(target("c1", 4)))
        advanceUntilIdle()
        rig.status.opened("lista precargada, 4 de 4 imágenes ya en el disco")
        val text = rig.status.describe()
        assertFalse(text, text.contains("http"))
        assertTrue(text, text.contains("Siguiente 1: 4 de 4 imágenes preparadas"))
        job.cancel()
    }

    private companion object {
        const val PAGES = 30
        const val IMAGE_MS = 400L
        const val LIST_MS = 300L
    }
}

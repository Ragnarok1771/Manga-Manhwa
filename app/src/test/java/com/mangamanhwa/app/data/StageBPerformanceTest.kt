package com.mangamanhwa.app.data

import com.mangamanhwa.app.data.extensions.OnDemand
import com.mangamanhwa.app.data.extensions.SourceInfo
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Random
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.ceil

/**
 * Medición simulada (etapa B, punto 12) del arranque y de Explorar con 5, 10, 25, 50, 100 y ~210
 * extensiones, antes y después de los cambios. Corre con tiempo virtual: cada fuente simulada tarda lo
 * que se le asigna (rápidas, lentas y que no responden, siempre las mismas con la misma semilla) y cada
 * extensión cuesta [INIT_MS] en cargarse. No toca ningún proveedor real.
 *
 * "Antes" reproduce el algoritmo anterior (todas las extensiones cargadas al abrir, incluidas las
 * desactivadas, y "Todas las fuentes" esperando a todo el grupo de 8 antes de mostrar nada); "después"
 * usa el código nuevo ([fanOut], [OnDemand], [SourcePlan]). Las cifras son orientativas: dependen del
 * móvil, de la red y de cada fuente.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class StageBPerformanceTest {
    private data class Sim(val sources: List<SourceInfo>, val latency: Map<Long, Long>, val disabled: Int)

    /** Fuentes simuladas: 70 % rápidas (0,3–1,5 s), 20 % lentas (3–7 s) y 10 % que no responden. */
    private fun simulate(n: Int): Sim {
        val random = Random(42L + n)
        val sources = (1..n).map { SourceInfo(it.toLong(), "Fuente %03d".format(it)) }
        val latency = sources.associate { src ->
            val r = random.nextDouble()
            src.id to when {
                r < 0.7 -> 300L + random.nextInt(1_200)
                r < 0.9 -> 3_000L + random.nextInt(4_000)
                else -> NEVER
            }
        }
        // Una de cada cinco desactivada por el usuario (antes también se cargaban).
        return Sim(sources, latency, disabled = n / 5)
    }

    private class Meter {
        val running = AtomicInteger()
        var peak = 0
        var firstResult: Long? = null
        val initialized = HashSet<Long>()

        suspend fun <T> call(latency: Long, block: () -> T): T {
            peak = maxOf(peak, running.incrementAndGet())
            try {
                delay(latency)
                return block()
            } finally {
                running.decrementAndGet()
            }
        }
    }

    private data class Row(
        val n: Int,
        val startupInits: Int,
        val startupMs: Long,
        val firstResultMs: Long,
        val totalMs: Long,
        val peak: Int,
        val initialized: Int,
    )

    // ---- Antes ----

    /** Antes: al abrir se cargaban todas (4 hilos), y Explorar esperaba a que terminaran. */
    private fun legacyStartup(sim: Sim): Pair<Int, Long> {
        val all = sim.sources.size
        return all to (ceil(all / 4.0).toLong() * INIT_MS)
    }

    /**
     * Antes, "Todas las fuentes" sin búsqueda: MangaDex y un grupo de 8 fuentes a la vez; no se mostraba
     * nada hasta que respondían todas o pasaban 12 s (y si faltaban obras, otro grupo más).
     */
    private suspend fun TestScope.legacyBrowse(sim: Sim, meter: Meter): Long = coroutineScope {
        val start = currentTime
        val healthy = sim.sources.filter { it.id !in disabledIds(sim) }
        val group = healthy.take(8)
        val md = async { meter.call(MANGADEX_MS) { 20 } }
        val gate = Semaphore(8)
        val results = HashMap<Long, Int>()
        val jobs = group.map { src ->
            launch {
                gate.withPermit {
                    val got = withTimeoutOrNull(10_000) { meter.call(sim.latency.getValue(src.id)) { 20 } }
                    if (got != null) results[src.id] = got
                }
            }
        }
        withTimeoutOrNull(12_000) { jobs.joinAll() }
        jobs.forEach { it.cancel() }
        md.await()
        meter.firstResult = currentTime - start
        currentTime - start
    }

    /** Antes, buscando en todas: todas las sanas a la vez (8 en paralelo), hasta 30 s. */
    private suspend fun TestScope.legacySearch(sim: Sim, meter: Meter): Long = coroutineScope {
        val start = currentTime
        val healthy = sim.sources.filter { it.id !in disabledIds(sim) }
        val md = launch { meter.call(MANGADEX_MS) { 1 }; meter.firstResult = meter.firstResult ?: (currentTime - start) }
        val gate = Semaphore(8)
        val jobs = healthy.map { src ->
            launch {
                gate.withPermit {
                    val got = withTimeoutOrNull(10_000) { meter.call(sim.latency.getValue(src.id)) { 1 } }
                    if (got != null && meter.firstResult == null) meter.firstResult = currentTime - start
                }
            }
        }
        withTimeoutOrNull(30_000) { jobs.joinAll() }
        jobs.forEach { it.cancel() }
        md.join()
        currentTime - start
    }

    // ---- Después (código nuevo) ----

    /** Fuentes que se usan: se cargan la primera vez (como mucho 3 a la vez), las demás nunca. */
    private fun TestScope.engine(meter: Meter) = OnDemand<Long, Long>(backgroundScope, parallel = 3) { id ->
        delay(INIT_MS)
        meter.initialized += id
        id
    }

    private suspend fun TestScope.newBrowse(sim: Sim, meter: Meter): Long = coroutineScope {
        val start = currentTime
        val lazy = engine(meter)
        val usable = sim.sources.filter { it.id !in disabledIds(sim) }
        val targets = SourcePlan.targets(usable, emptyMap(), SearchMode.EXTENDED, rank = { 0 }).take(8)
        launch { meter.call(MANGADEX_MS) { 20 }; meter.firstResult = meter.firstResult ?: (currentTime - start) }
        fanOut(
            targets.map { it.id },
            parallel = 6,
            perSourceMs = { 8_000 },
            totalMs = 10_000,
            isEmpty = { items: Int -> items == 0 },
            call = { id ->
                lazy.get(id)
                meter.call(sim.latency.getValue(id)) { 20 }
            },
        ) { _, outcome, _ ->
            if (outcome is SourceOutcome.Ok && meter.firstResult == null) meter.firstResult = currentTime - start
        }
        currentTime - start
    }

    private suspend fun TestScope.newSearch(sim: Sim, meter: Meter, mode: SearchMode): Long = coroutineScope {
        val start = currentTime
        val lazy = engine(meter)
        val usable = sim.sources.filter { it.id !in disabledIds(sim) }
        val targets = SourcePlan.targets(usable, emptyMap(), mode, rank = { 0 })
        val md = launch { meter.call(MANGADEX_MS) { 1 }; meter.firstResult = meter.firstResult ?: (currentTime - start) }
        val exhaustive = mode == SearchMode.EXHAUSTIVE
        fanOut(
            targets.map { it.id },
            parallel = if (exhaustive) 8 else 6,
            perSourceMs = { 10_000 },
            totalMs = if (exhaustive) 60_000 else 30_000,
            isEmpty = { items: Int -> items == 0 },
            call = { id ->
                lazy.get(id)
                meter.call(sim.latency.getValue(id)) { 1 }
            },
        ) { _, outcome, _ ->
            if (outcome is SourceOutcome.Ok && meter.firstResult == null) meter.firstResult = currentTime - start
        }
        md.join()
        currentTime - start
    }

    private fun disabledIds(sim: Sim) = sim.sources.takeLast(sim.disabled).map { it.id }.toSet()

    @Test fun measureBeforeAndAfter() = runTest {
        val sizes = listOf(5, 10, 25, 50, 100, 210)
        val report = StringBuilder()
        report.appendLine("Medición simulada de la etapa B (tiempo virtual; carga de una extensión = $INIT_MS ms, MangaDex = $MANGADEX_MS ms).")
        report.appendLine("Explorar = «Todas las fuentes» sin búsqueda. Tiempos en ms desde abrir la app (antes: tras cargar todas).")
        report.appendLine()
        report.appendLine("| Ext. | Arranque antes (cargadas / ms) | Arranque después | 1.er resultado Explorar antes | después | Explorar completo antes | después | Simultáneas antes / después | Cargadas al abrir Explorar antes / después |")
        report.appendLine("|---|---|---|---|---|---|---|---|---|")
        val search = StringBuilder()
        search.appendLine()
        search.appendLine("| Ext. | Búsqueda antes: 1.er resultado / total (ms) | Ampliada: 1.er / total | Exhaustiva: 1.er / total | Fuentes consultadas antes / ampliada / exhaustiva | Cargadas exhaustiva |")
        search.appendLine("|---|---|---|---|---|---|")
        for (n in sizes) {
            val sim = simulate(n)
            val (oldInits, oldStartup) = legacyStartup(sim)
            val oldBrowse = Meter()
            val oldBrowseTotal = legacyBrowse(sim, oldBrowse)
            val newBrowseMeter = Meter()
            val newBrowseTotal = newBrowse(sim, newBrowseMeter)
            val before = Row(n, oldInits, oldStartup, oldStartup + oldBrowse.firstResult!!, oldStartup + oldBrowseTotal, oldBrowse.peak, oldInits)
            val after = Row(n, 0, INDEX_READ_MS, INDEX_READ_MS + newBrowseMeter.firstResult!!, INDEX_READ_MS + newBrowseTotal, newBrowseMeter.peak, newBrowseMeter.initialized.size)
            report.appendLine(
                "| $n | ${before.startupInits} / ${before.startupMs} | 0 / ${after.startupMs} | ${before.firstResultMs} | ${after.firstResultMs} | " +
                    "${before.totalMs} | ${after.totalMs} | ${before.peak} / ${after.peak} | ${before.initialized} / ${after.initialized} |",
            )
            // Lo que se pide al cambiar: la interfaz aparece enseguida y el primer resultado no espera a todas.
            assertTrue("n=$n: el primer resultado llega antes", after.firstResultMs < before.firstResultMs)
            assertTrue("n=$n: no se cargan todas al abrir", after.initialized <= 8)
            assertTrue("n=$n: concurrencia limitada", after.peak <= 7)

            val oldSearch = Meter()
            val oldSearchTotal = legacySearch(sim, oldSearch)
            val ext = Meter()
            val extTotal = newSearch(sim, ext, SearchMode.EXTENDED)
            val all = Meter()
            val allTotal = newSearch(sim, all, SearchMode.EXHAUSTIVE)
            val usable = n - sim.disabled
            search.appendLine(
                "| $n | ${oldStartup + oldSearch.firstResult!!} / ${oldStartup + oldSearchTotal} | " +
                    "${INDEX_READ_MS + ext.firstResult!!} / ${INDEX_READ_MS + extTotal} | ${INDEX_READ_MS + all.firstResult!!} / ${INDEX_READ_MS + allTotal} | " +
                    "$usable / ${minOf(usable, SourcePlan.EXTENDED_FALLBACK)} / $usable | ${all.initialized.size} |",
            )
            assertTrue(all.peak <= 9)
        }
        val text = report.toString() + search.toString()
        println(text)
        File("build/reports").mkdirs()
        File("build/reports/rendimiento-etapa-b.md").writeText(text)
    }

    @Test fun disabledExtensionsAreNeverInitialized() = runTest {
        val meter = Meter()
        val lazy = engine(meter)
        val sim = simulate(210)
        val disabled = disabledIds(sim)
        val usable = sim.sources.filter { it.id !in disabled }
        SourcePlan.targets(usable, emptyMap(), SearchMode.EXHAUSTIVE, rank = { 0 }).map { src -> async { lazy.get(src.id) } }.awaitAll()
        assertTrue(meter.initialized.none { it in disabled })
        assertTrue(meter.initialized.size == usable.size)
    }

    private companion object {
        const val NEVER = 120_000L
        /** Coste orientativo de cargar una extensión (leer el archivo y crear sus clases) en un móvil de gama media. */
        const val INIT_MS = 150L
        const val MANGADEX_MS = 1_500L
        /** Leer el índice de extensiones (un archivo pequeño). */
        const val INDEX_READ_MS = 30L
    }
}

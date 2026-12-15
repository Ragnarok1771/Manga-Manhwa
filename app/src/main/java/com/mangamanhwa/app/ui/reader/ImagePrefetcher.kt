package com.mangamanhwa.app.ui.reader

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Prepara al disco las imágenes de los capítulos siguientes (M1.2, anexo definitivo del lector §6).
 *
 * Antes lo hacía un efecto de la pantalla que se reiniciaba cada vez que llegaba la lista de otro
 * capítulo (cancelando la imagen a medias), solo empezaba en las últimas páginas del actual y se paraba
 * del todo con el primer fallo. Ahora:
 * - un solo bucle por capítulo abierto que sigue los cambios ([Input]) sin cancelar lo que está pidiendo;
 * - de una en una, y antes de cada una espera su turno ([awaitTurn]: página visible y ventana del actual);
 * - nada se pide dos veces ([PrefetchMemory.claim]); lo ya pedido solo se repite si la caché lo descartó;
 * - una imagen que falla se salta (se pedirá al abrir el capítulo) y tras [PrefetchPlan.MAX_FAILURES_IN_A_ROW]
 *   fallos seguidos se para: la fuente limita o no responde, y no se la castiga;
 * - sin red permitida (p. ej. se perdió el Wi-Fi con «solo Wi-Fi») no pide nada; lo vuelve a mirar cada
 *   [NETWORK_RECHECK_MS] (o con el siguiente cambio).
 */
class ImagePrefetcher(
    private val memory: PrefetchMemory,
    private val status: PrefetchStatus,
    /** Pide la imagen al disco; true si quedó guardada. */
    private val fetch: suspend (String) -> Boolean,
    /** ¿Está ya en la caché de disco? */
    private val inCache: suspend (String) -> Boolean,
    /** ¿Permite la red precargar ahora? */
    private val allowedNow: () -> Boolean,
    /** Espera a que lo que se lee (página visible y ventana del capítulo actual) termine. */
    private val awaitTurn: suspend () -> Unit,
    private val metrics: ReaderMetrics? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Hasta dónde se puede preparar ([stage]) y de qué capítulos ([targets], en orden de lectura). */
    data class Input(val stage: PrefetchPlan.Stage, val targets: List<PrefetchTarget>)

    companion object {
        const val NETWORK_RECHECK_MS = 30_000L
    }

    private val done = HashSet<String>()
    private val failed = HashSet<String>()
    private val checked = HashSet<String>()

    suspend fun run(input: Flow<Input>) = coroutineScope {
        val wake = Channel<Unit>(Channel.CONFLATED)
        var latest = Input(PrefetchPlan.Stage.NONE, emptyList())
        val watcher = launch {
            input.collect {
                latest = it
                wake.trySend(Unit)
            }
        }
        try {
            var failuresInARow = 0
            while (true) {
                val current = latest
                status.stage = current.stage
                status.targets(current.targets)
                val next = nextUrl(current)
                if (next == null) {
                    if (current.stage == PrefetchPlan.Stage.NONE) status.waiting("esperando a la primera imagen del capítulo")
                    else if (current.targets.isEmpty()) status.waiting("sin capítulos siguientes que preparar")
                    else status.waiting(null)
                    wake.receive()
                    continue
                }
                val (target, url) = next
                if (!allowedNow()) {
                    memory.release(url)
                    status.waiting("en pausa por la red")
                    // Vuelve a mirar la red cada poco (o antes, si cambia algo): al volver el Wi-Fi sigue sola.
                    withTimeoutOrNull(NETWORK_RECHECK_MS) { wake.receive() }
                    continue
                }
                awaitTurn()
                status.waiting(null)
                val started = clock()
                val ok = try {
                    fetch(url)
                } catch (e: CancellationException) {
                    memory.release(url) // A medias: se podrá pedir otra vez.
                    throw e
                } catch (_: Exception) {
                    false
                }
                if (ok) {
                    failuresInARow = 0
                    done += url
                    status.prepared(target.chapterId)
                    metrics?.prefetchedPage()
                    metrics?.imageLoaded(clock() - started)
                } else {
                    failed += url
                    memory.release(url) // Se pedirá al abrir el capítulo.
                    status.failed(target.chapterId)
                    if (++failuresInARow >= PrefetchPlan.MAX_FAILURES_IN_A_ROW) {
                        status.stopped("$failuresInARow imágenes seguidas no cargaron (la fuente limita o no responde)")
                        return@coroutineScope
                    }
                }
            }
        } finally {
            watcher.cancel()
        }
    }

    /** La siguiente imagen por preparar, en orden de capítulo y de página; null si no queda nada. */
    private suspend fun nextUrl(input: Input): Pair<PrefetchTarget, String>? {
        if (input.stage == PrefetchPlan.Stage.NONE) return null
        for (target in input.targets) {
            val pages = if (input.stage == PrefetchPlan.Stage.HEAD) target.pages.take(PrefetchPlan.HEAD_PAGES) else target.pages
            for (url in pages) {
                if (url in done || url in failed) continue
                if (memory.claim(url)) return target to url
                // Ya pedida (en este capítulo o al leer el anterior): solo se repite si la caché la descartó.
                if (url in checked) continue
                checked += url
                if (inCache(url)) {
                    done += url
                    status.reused(target.chapterId)
                } else {
                    memory.release(url)
                    if (memory.claim(url)) return target to url
                }
            }
        }
        return null
    }
}

/**
 * Qué está haciendo la precarga (para el diagnóstico, M1.2 anexo del lector §15). Solo números y
 * motivos; ninguna dirección ni dato personal.
 */
class PrefetchStatus {
    @Volatile var stage: PrefetchPlan.Stage = PrefetchPlan.Stage.NONE
    @Volatile var waitingFor: String? = null
        private set
    @Volatile var stopReason: String? = null
        private set
    @Volatile var lastOpen: String? = null
        private set

    private class Counts(val total: Int) {
        var prepared = 0
        var failed = 0
    }

    private val chapters = LinkedHashMap<String, Counts>()

    @Synchronized fun targets(targets: List<PrefetchTarget>) {
        val ids = targets.mapTo(HashSet()) { it.chapterId }
        chapters.keys.retainAll(ids)
        targets.forEach { chapters.getOrPut(it.chapterId) { Counts(it.pages.size) } }
    }

    @Synchronized fun prepared(chapterId: String) {
        chapters[chapterId]?.let { it.prepared++ }
    }

    @Synchronized fun reused(chapterId: String) = prepared(chapterId)

    /** Imágenes preparadas de verdad (en el disco) del capítulo [chapterId] y su total, si se está preparando. */
    @Synchronized fun progressOf(chapterId: String): Pair<Int, Int>? = chapters[chapterId]?.let { it.prepared to it.total }

    @Synchronized fun failed(chapterId: String) {
        chapters[chapterId]?.let { it.failed++ }
    }

    fun waiting(reason: String?) {
        waitingFor = reason
    }

    fun stopped(reason: String) {
        stopReason = reason
    }

    /** Lo que se aprovechó al abrir un capítulo (p. ej. «lista precargada, 24 de 30 imágenes ya en el disco»). */
    fun opened(text: String) {
        lastOpen = text
    }

    /** Al abrir otro capítulo empieza de nuevo (lo de [lastOpen] se conserva: es de esa apertura). */
    @Synchronized fun reset() {
        chapters.clear()
        stage = PrefetchPlan.Stage.NONE
        waitingFor = null
        stopReason = null
    }

    @Synchronized fun describe(): String = buildString {
        append("Precarga de imágenes: ")
        append(
            when (stage) {
                PrefetchPlan.Stage.NONE -> "aún no"
                PrefetchPlan.Stage.HEAD -> "primeras ${PrefetchPlan.HEAD_PAGES} páginas de los siguientes"
                PrefetchPlan.Stage.ALL -> "capítulos siguientes completos"
            },
        )
        if (chapters.isEmpty()) append("; ningún capítulo en preparación")
        chapters.values.forEachIndexed { i, c ->
            append("\n· Siguiente ${i + 1}: ${c.prepared} de ${c.total} imágenes preparadas")
            if (c.failed > 0) append(", ${c.failed} no cargaron")
        }
        waitingFor?.let { append("\n· Ahora: $it") }
        stopReason?.let { append("\n· Detenida: $it") }
        lastOpen?.let { append("\n· Al abrir este capítulo: $it") }
    }
}

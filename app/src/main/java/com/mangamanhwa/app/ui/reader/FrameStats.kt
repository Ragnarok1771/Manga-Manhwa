package com.mangamanhwa.app.ui.reader

import kotlin.math.ceil

/**
 * Fluidez del lector medida en el propio móvil (Anexo I §3-4): la duración de cada fotograma dibujado
 * (la da Android con FrameMetrics) y, para cada uno, qué otro trabajo había a la vez. Sin Android, para
 * las pruebas. Guarda los últimos [capacity] fotogramas para los percentiles y cuenta todos los demás.
 */
class FrameStats(private val capacity: Int = 3_000) {
    /** Qué más pasaba mientras se dibujaba un fotograma. */
    data class Context(val visibleLoading: Boolean = false, val prefetching: Boolean = false, val downloading: Boolean = false)

    private val recent = DoubleArray(capacity)
    private var next = 0
    private var filled = 0
    var frames = 0L
        private set
    var janky = 0L
        private set
    var hitches = 0L
        private set
    private var jankyLoading = 0L
    private var jankyPrefetch = 0L
    private var jankyDownload = 0L

    /** Duración de un fotograma a la frecuencia de la pantalla (16,7 ms a 60 Hz; 8,3 ms a 120 Hz). */
    @Volatile var budgetMs: Double = 1000.0 / 60

    @Synchronized fun add(durationMs: Double, context: Context = Context()) {
        recent[next] = durationMs
        next = (next + 1) % capacity
        if (filled < capacity) filled++
        frames++
        // Con tirón: tardó más del doble de lo que dura un fotograma (el mismo criterio que JankStats).
        if (durationMs > budgetMs * JANK_FACTOR) {
            janky++
            if (context.visibleLoading) jankyLoading++
            if (context.prefetching) jankyPrefetch++
            if (context.downloading) jankyDownload++
        }
        if (durationMs >= HITCH_MS) hitches++
    }

    /** Percentil [p] (0-100) de los últimos fotogramas, en ms; null sin datos. */
    @Synchronized fun percentile(p: Int): Double? {
        if (filled == 0) return null
        val sorted = recent.copyOf(filled).also { it.sort() }
        val rank = ceil(p / 100.0 * filled).toInt().coerceIn(1, filled)
        return sorted[rank - 1]
    }

    @Synchronized fun clear() {
        next = 0; filled = 0; frames = 0; janky = 0; hitches = 0
        jankyLoading = 0; jankyPrefetch = 0; jankyDownload = 0
    }

    /** Texto para el diagnóstico (en español). */
    @Synchronized fun describe(): String = buildString {
        appendLine("Fluidez (fotogramas medidos en este móvil):")
        if (frames == 0L) {
            append("· Aún sin medir (se mide al desplazar).")
            return@buildString
        }
        fun ms(v: Double?) = v?.let { "%.1f ms".format(java.util.Locale.ROOT, it) } ?: "—"
        val hz = kotlin.math.round(1000.0 / budgetMs).toInt()
        appendLine("· Fotogramas: $frames (pantalla a $hz Hz)")
        appendLine("· Con tirón: $janky (${pct(janky, frames)}) · muy lentos (≥ ${HITCH_MS.toInt()} ms): $hitches")
        appendLine("· Duración P50 ${ms(percentile(50))} · P95 ${ms(percentile(95))} · P99 ${ms(percentile(99))}")
        append("· Tirones mientras: cargaba una página visible $jankyLoading · precargaba $jankyPrefetch · descargaba $jankyDownload")
    }

    private fun pct(part: Long, total: Long) = "%.1f %%".format(java.util.Locale.ROOT, part * 100.0 / total.coerceAtLeast(1))

    companion object {
        const val JANK_FACTOR = 2.0
        const val HITCH_MS = 50.0
    }
}

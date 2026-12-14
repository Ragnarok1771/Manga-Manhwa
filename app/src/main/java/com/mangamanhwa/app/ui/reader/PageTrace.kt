package com.mangamanhwa.app.ui.reader

/**
 * Registro de lo que le pasa a cada página del lector (M1.2, anexo «páginas negras» §7): cuántas veces se
 * pidió, se canceló al salir de la pantalla, se mostró, de dónde llegó, sus tamaños y el último error. Así,
 * si una página vuelve a verse negra, el diagnóstico dice en qué estado está y por qué.
 *
 * Solo números y textos cortos (nada de direcciones completas ni contenido): cuesta lo mismo que contar.
 */
class PageTrace {
    class Entry {
        var state: String = "sin pedir"
        var loads = 0
        var cancellations = 0
        var shown = 0
        var reused = 0
        var failures = 0
        var lastMs: Long? = null
        var origin: String? = null
        var info: PageInfo? = null
        var lastError: String? = null
        var updatedAt = 0L
    }

    private val entries = LinkedHashMap<Int, Entry>()
    private val events = ArrayDeque<String>()
    private val started = System.currentTimeMillis()

    @Synchronized private fun entry(index: Int): Entry = entries.getOrPut(index) { Entry() }.also {
        it.updatedAt = System.currentTimeMillis()
        // Como mucho las páginas de un capítulo muy largo.
        if (entries.size > MAX_PAGES) entries.remove(entries.keys.first())
    }

    @Synchronized private fun event(text: String) {
        val seconds = (System.currentTimeMillis() - started) / 1000
        events.addLast("${seconds}s $text")
        if (events.size > MAX_EVENTS) events.removeFirst()
    }

    /** Capítulo nuevo: lo anterior ya no explica nada de lo que se ve. */
    @Synchronized fun reset() {
        entries.clear()
        event("capítulo nuevo")
    }

    @Synchronized fun started(index: Int, @Suppress("UNUSED_PARAMETER") url: String) {
        val e = entry(index)
        e.loads++
        e.state = PageLoad.STAGE_LOADING
    }

    @Synchronized fun stage(index: Int, stage: String) {
        entry(index).state = stage
    }

    @Synchronized fun cancelled(index: Int) {
        val e = entry(index)
        e.cancellations++
        e.state = "cancelada (salió de la pantalla antes de estar lista; se vuelve a pedir al volver)"
        event("p${index + 1} cancelada")
    }

    @Synchronized fun ready(index: Int, info: PageInfo, ms: Long) {
        val e = entry(index)
        e.shown++
        if (info.origin == PreparedPages.ORIGIN_PREPARED || info.origin == "memoria") e.reused++
        e.state = "mostrada"
        e.origin = info.origin
        e.info = info
        e.lastMs = ms
        if (e.shown > 1) event("p${index + 1} vuelve a verse · ${info.origin ?: "?"} · $ms ms")
    }

    @Synchronized fun failed(index: Int, error: Throwable?, ms: Long) {
        val e = entry(index)
        e.failures++
        val failure = PageErrors.describe(error)
        e.lastError = failure.kind.label + (failure.detail?.let { " ($it)" } ?: "")
        e.state = "error"
        e.lastMs = ms
        event("p${index + 1} error: ${failure.kind.label}")
    }

    /** Líneas del diagnóstico de la página [index] (y los últimos sucesos del lector). */
    @Synchronized fun describe(index: Int): String = buildString {
        val e = entries[index]
        appendLine("Estado de la página ${index + 1}: ${e?.state ?: "aún no se ha pedido en esta sesión"}")
        if (e != null) {
            appendLine(
                "Pedida ${e.loads} ${if (e.loads == 1) "vez" else "veces"} · mostrada ${e.shown} · " +
                    "canceladas ${e.cancellations} · reutilizada de la memoria ${e.reused} · errores ${e.failures}",
            )
            e.lastMs?.let { appendLine("Última carga: $it ms" + (e.origin?.let { o -> " · desde $o" } ?: "")) }
            e.info?.let { i ->
                val original = if (i.originalWidth != null && i.originalHeight != null) "${i.originalWidth}×${i.originalHeight}" else "?"
                appendLine("Tamaño original $original px · preparada ${i.loadedWidth}×${i.loadedHeight} px en ${i.slices} ${if (i.slices == 1) "trozo" else "trozos"}")
            }
            e.lastError?.let { appendLine("Último error: $it") }
        }
        if (events.isNotEmpty()) {
            appendLine("Últimos sucesos del lector:")
            events.takeLast(12).forEach { appendLine("  $it") }
        }
    }.trimEnd()

    /** Páginas que se pidieron más de una vez (salieron de la pantalla y volvieron) y cómo volvieron. */
    @Synchronized fun summary(): String {
        val back = entries.values.filter { it.shown > 1 }
        val reused = back.sumOf { it.reused }
        val cancelled = entries.values.sumOf { it.cancellations }
        val errors = entries.values.sumOf { it.failures }
        return "Páginas que volvieron a verse: ${back.size} (reutilizadas de la memoria $reused veces) · " +
            "cancelaciones $cancelled · errores $errors"
    }

    private companion object {
        const val MAX_PAGES = 400
        const val MAX_EVENTS = 60
    }
}

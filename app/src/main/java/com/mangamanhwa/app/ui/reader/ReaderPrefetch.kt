package com.mangamanhwa.app.ui.reader

import com.mangamanhwa.app.data.Chapter
import com.mangamanhwa.app.data.remote.Chapters
import com.mangamanhwa.app.data.works.ChapterClassifier

/**
 * Precarga de los capítulos siguientes (auditoría v1.0.62 §4). Reglas:
 * - Solo capítulos de la historia: los avisos, anuncios y créditos se saltan (nunca se precargan).
 * - Primero la lista de páginas del siguiente (una petición); sus imágenes, solo cuando ya están pedidas
 *   todas las que quedan del capítulo actual: las del actual tienen siempre prioridad absoluta.
 * - De una en una, al disco (nunca un capítulo entero en la memoria), sin repetir ninguna.
 * - Se cancela al cambiar de capítulo, de obra, de fuente o de modo de lectura.
 */
object PrefetchPlan {
    /** Cuánto dura una lista de páginas precargada (algunas fuentes dan direcciones que caducan). */
    const val PAGE_LIST_TTL_MS = 10 * 60 * 1000L

    /** Los [count] capítulos de la historia que siguen a [current] (sin avisos), en orden de lectura. */
    fun targets(all: List<Chapter>, current: Chapter, count: Int): List<Chapter> {
        if (count <= 0) return emptyList()
        val out = ArrayList<Chapter>(count)
        var from = current
        var guard = 0
        while (out.size < count && guard++ < count + 8) {
            val next = Chapters.next(all, from) ?: break
            if (!ChapterClassifier.isExcluded(next)) out += next
            from = next
        }
        return out
    }

    /**
     * Ya se pueden pedir imágenes del capítulo siguiente: las que quedan del actual (desde [currentPage])
     * caben en la ventana de precarga [ahead], así que ya están todas pedidas.
     */
    fun imagesAllowed(currentPage: Int, total: Int, ahead: Int): Boolean =
        total > 0 && currentPage + ahead >= total - 1

    /** ¿Sirve aún una lista de páginas pedida en [fetchedAt]? */
    fun fresh(fetchedAt: Long, now: Long = System.currentTimeMillis()): Boolean = now - fetchedAt < PAGE_LIST_TTL_MS
}

/**
 * Mediciones del lector, por separado (§4: investigar la lentitud que va creciendo): lista de páginas,
 * primera imagen, cambio de capítulo, peticiones pendientes, caché y memoria. Solo en memoria; se ven
 * en el diagnóstico de la página.
 */
class ReaderMetrics {
    @Volatile var pageListMs: Long? = null
        private set
    @Volatile var pageListFromPrefetch: Boolean = false
        private set
    @Volatile var transitionMs: Long? = null
        private set
    @Volatile var firstImageMs: Long? = null
        private set
    private val loads = ArrayList<Long>()
    @Volatile var prefetchedPages: Int = 0
        private set
    @Volatile var prefetchedLists: Int = 0
        private set
    @Volatile var pending: Int = 0

    fun pageList(ms: Long, fromPrefetch: Boolean) {
        pageListMs = ms
        pageListFromPrefetch = fromPrefetch
    }

    fun transition(ms: Long) {
        transitionMs = ms
    }

    fun firstImage(ms: Long) {
        firstImageMs = ms
    }

    @Synchronized fun imageLoaded(ms: Long) {
        loads += ms
        if (loads.size > 50) loads.removeAt(0)
    }

    fun prefetchedPage() {
        prefetchedPages++
    }

    fun prefetchedList() {
        prefetchedLists++
    }

    @Synchronized fun averageLoadMs(): Long? = if (loads.isEmpty()) null else loads.sum() / loads.size

    /** Texto para el diagnóstico (en español, sin datos personales). */
    fun describe(cacheBytes: Long?, cacheMaxBytes: Long?, usedMemory: Long, maxMemory: Long): String = buildString {
        fun ms(v: Long?) = v?.let { "$it ms" } ?: "sin medir"
        appendLine("Rendimiento del lector:")
        appendLine("· Lista de páginas: ${ms(pageListMs)}${if (pageListFromPrefetch) " (ya estaba precargada)" else ""}")
        appendLine("· Cambio de capítulo: ${ms(transitionMs)}")
        appendLine("· Primera imagen: ${ms(firstImageMs)}")
        appendLine("· Carga media de imagen: ${ms(averageLoadMs())}")
        appendLine("· Peticiones de precarga pendientes: $pending")
        appendLine("· Precargado: $prefetchedLists listas de páginas, $prefetchedPages imágenes")
        if (cacheBytes != null && cacheMaxBytes != null) appendLine("· Caché temporal: ${mb(cacheBytes)} de ${mb(cacheMaxBytes)}")
        append("· Memoria: ${mb(usedMemory)} de ${mb(maxMemory)}")
    }

    private fun mb(bytes: Long) = "${bytes / (1024 * 1024)} MB"
}

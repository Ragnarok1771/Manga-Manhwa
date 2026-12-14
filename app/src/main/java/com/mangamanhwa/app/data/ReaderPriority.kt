package com.mangamanhwa.app.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Orden de prioridad del trabajo con imágenes (Anexo I §9): primero lo que se ve en el lector; después
 * las páginas siguientes del capítulo actual; después la precarga de los capítulos siguientes; y al final
 * las descargas. Lo de menos prioridad no se detiene: espera un momento (acotado) mientras el lector
 * carga una página que se está viendo, y sigue.
 */
object ReaderPriority {
    private val visible = MutableStateFlow(0)

    /** Espera máxima de cada paso de menos prioridad (luego sigue, para no quedarse parado nunca). */
    const val MAX_WAIT_MS = 3_000L

    /** Páginas visibles del lector cargándose ahora mismo. */
    val visibleLoads: Int get() = visible.value

    private val openReaders = java.util.concurrent.atomic.AtomicInteger()

    /** Hay un lector abierto: las descargas piden menos imágenes a la vez (M1.2). */
    val readerOpen: Boolean get() = openReaders.get() > 0

    fun readerOpened() { openReaders.incrementAndGet() }

    fun readerClosed() { openReaders.updateAndGet { (it - 1).coerceAtLeast(0) } }

    /** Una descarga está en marcha (para el diagnóstico de fluidez). */
    @Volatile var downloading: Boolean = false

    /** La precarga de los capítulos siguientes está pidiendo imágenes (para el diagnóstico). */
    @Volatile var prefetching: Boolean = false

    /** Veces que una descarga o la precarga cedió el paso al lector (para el diagnóstico). */
    @Volatile var yields: Int = 0
        private set

    fun visibleLoadStarted() = visible.update { it + 1 }

    fun visibleLoadFinished() = visible.update { (it - 1).coerceAtLeast(0) }

    /**
     * Cede el paso al lector: si está cargando una página que se ve, espera a que termine (como mucho
     * [maxWaitMs]). Devuelve true si tuvo que esperar.
     */
    suspend fun awaitReader(maxWaitMs: Long = MAX_WAIT_MS): Boolean {
        if (visible.value == 0) return false
        yields++
        withTimeoutOrNull(maxWaitMs) { visible.first { it == 0 } }
        return true
    }

    /** Solo para las pruebas. */
    internal fun reset() {
        visible.value = 0
        openReaders.set(0)
        downloading = false
        prefetching = false
        yields = 0
    }
}

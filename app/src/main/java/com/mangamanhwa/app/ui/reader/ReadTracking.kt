package com.mangamanhwa.app.ui.reader

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

/**
 * Cómo se llegó al final de un capítulo (Anexo I de la autorización de M1, §5-6). Se separa:
 * - leer hasta el final (pasando páginas o deslizando, a la velocidad que sea) → [Arrival.NATURAL];
 * - llegar de un salto (barra de páginas) o abrirlo ya en el final → [Arrival.JUMP].
 *
 * Lo que cuenta es lo que hace el usuario, no qué página «empieza» arriba de la pantalla: en la lectura
 * vertical el final es ver el borde inferior de la última página (con varias páginas cortas a la vista
 * a la vez, o con una sola imagen muy larga, la última página nunca es la primera visible).
 */
class ChapterReadTracker(private val total: Int) {
    enum class Arrival { NATURAL, JUMP }

    private val lastIndex get() = total - 1

    /** Última página visible en la observación anterior (null: aún no se ha visto nada). */
    private var previous: Int? = null

    /** Se pidió un salto con la barra de páginas a esta página y aún no se ha visto llegar. */
    private var seekTarget: Int? = null

    /** Página en la que aterrizó el último salto (desde ahí hay que avanzar leyendo). */
    private var landedAt: Int? = null

    /** Ahora mismo se ve el final (para avisar una sola vez por llegada). */
    private var atEnd = false

    /** Se ha llegado al final leyendo, en esta apertura del capítulo. */
    var reachedNaturally = false
        private set

    /** La última página se ha visto (aunque no su borde inferior) avanzando sin saltos. */
    var sawLastPage = false
        private set

    /** Salto pedido con la barra de páginas hacia [page]. */
    fun onSeek(page: Int) {
        seekTarget = page
    }

    /**
     * Lo que se ve ahora: [lastVisible] es la última página visible, [endVisible] si se ve su final
     * (lectura por páginas: estar en la última). [userDriven]: el movimiento lo hizo el usuario
     * (deslizar o pasar página), no la app (restaurar la posición o un salto pedido). [continuous]:
     * lectura vertical (se desliza sin saltar páginas); por páginas, avanzar de golpe más de unas pocas
     * páginas sin la barra también cuenta como salto (por seguridad).
     * [firstVisible]: la primera página visible (en vertical, el salto coloca arriba la página pedida y
     * debajo se ven otras: antes solo se miraba la última visible y el salto quedaba pendiente, de modo
     * que al volver a pasar por esa página más tarde contaba como un salto; revisión v1.0.89 §11).
     * Devuelve cómo se llegó al final si se acaba de llegar; null si no.
     */
    fun onView(
        lastVisible: Int,
        endVisible: Boolean,
        userDriven: Boolean,
        continuous: Boolean = false,
        firstVisible: Int = lastVisible,
    ): Arrival? {
        val page = lastVisible.coerceIn(0, lastIndex.coerceAtLeast(0))
        val first = firstVisible.coerceIn(0, page)
        val before = previous
        previous = page
        // Lectura vertical recién abierta y aún sin tocar: lo que se ve al colocarse no es llegar a
        // ningún sitio (si ya cabe el final, contará en cuanto el usuario deslice).
        if (before == null && continuous && !userDriven) return null
        val seek = seekTarget
        val bySeek = seek != null && (seek in first..page || (endVisible && seek >= lastIndex))
        if (seek != null && bySeek) {
            seekTarget = null
            landedAt = first
        }
        // Tras un salto, volver atrás a mano y leer desde ahí: se cuenta desde donde se retoma (antes
        // contaba siempre desde el salto, y llegar al final leyendo seguía siendo «un salto»).
        landedAt?.let { if (userDriven && !bySeek && first < it) landedAt = first }
        val advancedEnough = landedAt?.let { lastIndex - it >= minAfterJump(total) } ?: true
        // Se mide desde la primera página que se ve ahora (en doble página se ven dos a la vez; con una sola
        // página es la misma).
        val step = continuous || before == null || first - before <= EndOfChapter.maxStep(total)
        val natural = before != null && userDriven && !bySeek && page >= before && advancedEnough && step
        if (page >= lastIndex && natural) sawLastPage = true
        if (!endVisible) {
            atEnd = false
            return null
        }
        if (atEnd) return null
        atEnd = true
        return if (natural) {
            reachedNaturally = true
            Arrival.NATURAL
        } else {
            Arrival.JUMP
        }
    }

    /** Lectura por páginas: se intentó pasar más allá de la última (el gesto de «he terminado»). */
    fun onPastEnd(): Arrival? {
        if (total <= 0) return null
        val bySeek = landedAt == lastIndex
        if (reachedNaturally) return null
        return if (!bySeek) {
            reachedNaturally = true
            Arrival.NATURAL
        } else {
            Arrival.JUMP
        }
    }

    companion object {
        /** Tras un salto, páginas que hay que avanzar leyendo para que llegar al final cuente como leer. */
        fun minAfterJump(total: Int): Int = EndOfChapter.maxStep(total)
    }
}

/** Últimos pasos del lector (cambios de capítulo, llegadas al final, guardados), acotados. */
class ReadLog(private val max: Int = 12) {
    private val items = ArrayDeque<String>()

    @Synchronized fun add(line: String) {
        val time = java.time.LocalTime.now().withNano(0)
        items.addLast("$time $line")
        while (items.size > max) items.removeFirst()
    }

    @Synchronized fun lines(): List<String> = items.toList()

    companion object {
        /** Un identificador de capítulo acortado (sin direcciones completas ni datos de la cuenta). */
        fun short(id: String): String = id.substringAfterLast('/').substringAfterLast(':').take(16)
    }
}

/**
 * Guardados del progreso en orden y fuera de la pantalla (Anexo I §7): cada escritura se encola y se
 * hace una tras otra, en un ámbito que sobrevive al lector (cerrar justo después de cambiar de capítulo
 * no pierde nada). Así una escritura tardía nunca adelanta a otra posterior.
 */
class ProgressWriter(scope: CoroutineScope) {
    private val queue = Channel<Pair<String, suspend () -> Unit>>(Channel.UNLIMITED)
    private val waiting = AtomicInteger()
    private val idle = kotlinx.coroutines.flow.MutableStateFlow(true)

    @Volatile var lastError: String? = null
        private set

    @Volatile var lastWrite: String? = null
        private set

    /** Escrituras pendientes (para el diagnóstico). */
    val pending: Int get() = waiting.get()

    init {
        scope.launch {
            for ((label, write) in queue) {
                try {
                    testDelayMs.takeIf { it > 0 }?.let { kotlinx.coroutines.delay(it) }
                    write()
                    lastWrite = label
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastError = "$label: ${e.javaClass.simpleName}"
                } finally {
                    inFlight.decrementAndGet()
                    if (waiting.decrementAndGet() == 0) idle.value = true
                }
            }
        }
    }

    fun submit(label: String, write: suspend () -> Unit) {
        idle.value = false
        waiting.incrementAndGet()
        inFlight.incrementAndGet()
        if (queue.trySend(label to write).isFailure) {
            inFlight.decrementAndGet()
            if (waiting.decrementAndGet() == 0) idle.value = true
        }
    }

    /** Espera a que se haya escrito todo lo encolado (como mucho [timeoutMs]). */
    suspend fun awaitIdle(timeoutMs: Long = 5_000) {
        kotlinx.coroutines.withTimeoutOrNull(timeoutMs) { idle.first { it } }
    }

    /** No se aceptan más escrituras; las encoladas se terminan igualmente. */
    fun close() {
        queue.close()
    }

    companion object {
        /** Solo pruebas: retraso artificial de cada escritura (persistencia lenta). */
        @Volatile internal var testDelayMs = 0L

        /** Escrituras pendientes de todos los lectores (las pruebas esperan a que acaben antes de cerrar la base de datos). */
        internal val inFlight = AtomicInteger()
    }
}

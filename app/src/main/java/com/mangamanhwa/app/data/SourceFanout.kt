package com.mangamanhwa.app.data

import com.mangamanhwa.app.data.extensions.SourceInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Recuento de una consulta a muchas fuentes, para mostrarlo mientras llegan los resultados. Que una
 * fuente no responda a tiempo no significa que no tenga la obra.
 */
data class FanoutCount(
    val total: Int = 0,
    val withResults: Int = 0,
    val empty: Int = 0,
    val failed: Int = 0,
    val timedOut: Int = 0,
) {
    val finished: Int get() = withResults + empty + failed + timedOut
    val pending: Int get() = (total - finished).coerceAtLeast(0)
    val running: Boolean get() = total > 0 && pending > 0

    operator fun plus(other: FanoutCount) = FanoutCount(
        total + other.total, withResults + other.withResults, empty + other.empty, failed + other.failed, timedOut + other.timedOut,
    )

    /** "12 con resultados · 3 sin resultados · 2 con error · 1 sin respuesta · 5 pendientes". */
    fun describe(): String = buildList {
        add("$withResults con resultados")
        if (empty > 0) add("$empty sin resultados")
        if (failed > 0) add("$failed con error")
        if (timedOut > 0) add("$timedOut sin respuesta a tiempo")
        if (pending > 0) add("$pending pendientes")
    }.joinToString(" · ")
}

/** Cómo terminó la consulta a una fuente. */
sealed interface SourceOutcome<out T> {
    data class Ok<T>(val value: T) : SourceOutcome<T>
    data class Failed(val error: Exception) : SourceOutcome<Nothing>
    /** No respondió a tiempo (no es "sin resultados"). */
    data object TimedOut : SourceOutcome<Nothing>
}

/**
 * Pide lo mismo a muchas fuentes, como mucho [parallel] a la vez y cada una con su tiempo máximo
 * ([perSourceMs]). Cada respuesta se entrega en cuanto llega ([onEach], de una en una y en orden de
 * llegada) con el recuento al momento. Termina cuando han respondido todas o al pasar [totalMs]: las que
 * no llegaron cuentan como "sin respuesta a tiempo". Si quien la llamó se cancela (otra búsqueda), se
 * cancelan todas las consultas pendientes.
 */
suspend fun <T> fanOut(
    ids: List<Long>,
    parallel: Int,
    perSourceMs: (Long) -> Long,
    totalMs: Long,
    isEmpty: (T) -> Boolean,
    call: suspend (Long) -> T,
    onEach: suspend (Long, SourceOutcome<T>, FanoutCount) -> Unit = { _, _, _ -> },
): FanoutCount = coroutineScope {
    val gate = Semaphore(parallel.coerceAtLeast(1))
    val lock = Mutex()
    var count = FanoutCount(total = ids.size)
    val jobs = ids.map { id ->
        launch {
            gate.withPermit {
                val outcome: SourceOutcome<T> = try {
                    withTimeoutOrNull(perSourceMs(id)) { SourceOutcome.Ok(call(id)) } ?: SourceOutcome.TimedOut
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    SourceOutcome.Failed(e)
                }
                lock.withLock {
                    count = when (outcome) {
                        is SourceOutcome.Ok -> if (isEmpty(outcome.value)) count.copy(empty = count.empty + 1) else count.copy(withResults = count.withResults + 1)
                        is SourceOutcome.Failed -> count.copy(failed = count.failed + 1)
                        SourceOutcome.TimedOut -> count.copy(timedOut = count.timedOut + 1)
                    }
                    onEach(id, outcome, count)
                }
            }
        }
    }
    withTimeoutOrNull(totalMs) { jobs.joinAll() }
    jobs.forEach { it.cancel() }
    lock.withLock { count.copy(timedOut = count.timedOut + count.pending) }
}

/**
 * Qué fuentes de extensión se consultan en cada modalidad de búsqueda (MangaDex se consulta siempre).
 * Nunca las excluidas a mano ni las que [skip] descarta (suspendidas o que fallan en esta sesión).
 * Si el usuario no eligió proveedores principales o secundarios, se usan las que mejor responden.
 */
object SourcePlan {
    const val QUICK_FALLBACK = 6
    const val EXTENDED_FALLBACK = 20

    fun targets(
        all: List<SourceInfo>,
        tiers: Map<Long, SourceTier>,
        mode: SearchMode,
        rank: (SourceInfo) -> Long,
        skip: (SourceInfo) -> Boolean = { false },
    ): List<SourceInfo> {
        val candidates = all.filter { tiers[it.id] != SourceTier.EXCLUDED && !skip(it) }
        val ordered = candidates.sortedWith(
            compareBy<SourceInfo> { tierOrder(tiers[it.id]) }.thenBy(rank).thenBy { it.name.lowercase() },
        )
        fun inTiers(vararg wanted: SourceTier) = ordered.filter { tiers[it.id] in wanted }
        return when (mode) {
            SearchMode.QUICK -> inTiers(SourceTier.PRIMARY).ifEmpty { ordered.take(QUICK_FALLBACK) }
            SearchMode.EXTENDED -> inTiers(SourceTier.PRIMARY, SourceTier.SECONDARY).ifEmpty { ordered.take(EXTENDED_FALLBACK) }
            SearchMode.EXHAUSTIVE -> ordered
        }
    }

    /** Hay proveedores principales o secundarios elegidos (si no, se usan los que mejor responden). */
    fun configured(tiers: Map<Long, SourceTier>): Boolean =
        tiers.values.any { it == SourceTier.PRIMARY || it == SourceTier.SECONDARY }

    private fun tierOrder(tier: SourceTier?) = when (tier) {
        SourceTier.PRIMARY -> 0
        SourceTier.SECONDARY -> 1
        else -> 2
    }
}

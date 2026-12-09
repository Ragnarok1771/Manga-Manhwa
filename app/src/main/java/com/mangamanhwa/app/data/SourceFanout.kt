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
        val candidates = all.filter { tiers[it.id]?.skipped != true && !skip(it) }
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

/** Extensiones y fuentes instaladas, sin contar preferencias ni suspensiones (ver [SourceBreakdown]). */
data class SourceSummary(
    val extensions: Int = 0,
    val disabled: Int = 0,
    /** Activadas pero incompatibles, bloqueadas, en pausa o que no se pudieron cargar. */
    val unavailable: Int = 0,
    /** Utilizables sin ninguna fuente en español. */
    val noSpanish: Int = 0,
    /** Extensiones +18 sin haber confirmado la edad (no se usan). */
    val adultExtensions: Int = 0,
    /** Fuentes en español de las extensiones utilizables. */
    val spanishSources: Int = 0,
    /** De ellas, de la variante de español que no se usa (Ajustes → idiomas). */
    val otherVariant: Int = 0,
    /** Fuentes cuyas extensiones aún no se han cargado en esta sesión (se consultan igual). */
    val notLoaded: Set<Long> = emptySet(),
)

/**
 * Por qué la búsqueda exhaustiva consulta las fuentes que consulta. Las extensiones y las fuentes son
 * cosas distintas (una extensión puede traer varias fuentes, o ninguna en español). MangaDex se consulta
 * aparte y no está en estos números.
 */
data class SourceBreakdown(
    val summary: SourceSummary,
    /** Fuentes de extensiones +18 ocultas con el botón +18 apagado. */
    val hiddenAdult: Int,
    val excluded: Int,
    /** Marcadas por ti como de formato incompatible (solo cómics occidentales o novelas). */
    val incompatible: Int = 0,
    val suspended: Int,
    val eligible: Int,
    /** De las elegibles, las que aún no se han cargado (se cargan al consultarlas). */
    val eligibleNotLoaded: Int,
) {
    fun lines(): List<String> = buildList {
        val s = summary
        val usable = s.extensions - s.disabled - s.unavailable
        add("${s.extensions} extensiones instaladas: $usable utilizables, ${s.disabled} desactivadas por ti y ${s.unavailable} incompatibles o que no se pudieron cargar.")
        if (s.noSpanish > 0) add("${s.noSpanish} utilizables no traen fuentes en español.")
        if (s.adultExtensions > 0) add("${s.adultExtensions} son +18 y no se usan sin confirmar la edad (Ajustes).")
        add("Fuentes en español registradas: ${s.spanishSources} (una extensión puede traer varias).")
        if (s.otherVariant > 0) add("Excluidas por idioma (variante que no usas): ${s.otherVariant}.")
        if (hiddenAdult > 0) add("Ocultas por el botón +18 apagado: $hiddenAdult.")
        if (excluded > 0) add("Excluidas por ti (Fuentes de búsqueda): $excluded.")
        if (incompatible > 0) add("Marcadas por ti como de formato incompatible (cómics occidentales o novelas): $incompatible.")
        if (suspended > 0) add("Suspendidas un rato por fallos seguidos: $suspended.")
        add("Elegibles para la búsqueda exhaustiva: $eligible" + if (eligibleNotLoaded > 0) " (de ellas, $eligibleNotLoaded aún sin cargar: se cargan al consultarlas)." else ".")
        add("MangaDex se consulta aparte y no está en estos números.")
    }

    companion object {
        fun of(
            summary: SourceSummary,
            visible: List<SourceInfo>,
            all: List<SourceInfo>,
            tiers: Map<Long, SourceTier>,
            suspended: (Long) -> Boolean,
        ): SourceBreakdown {
            val notExcluded = visible.filter { tiers[it.id]?.skipped != true }
            val eligible = notExcluded.filterNot { suspended(it.id) }
            return SourceBreakdown(
                summary = summary,
                hiddenAdult = (all.size - visible.size).coerceAtLeast(0),
                excluded = visible.count { tiers[it.id] == SourceTier.EXCLUDED },
                incompatible = visible.count { tiers[it.id] == SourceTier.INCOMPATIBLE },
                suspended = notExcluded.size - eligible.size,
                eligible = eligible.size,
                eligibleNotLoaded = eligible.count { it.id in summary.notLoaded },
            )
        }
    }
}

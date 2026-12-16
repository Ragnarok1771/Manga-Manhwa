package com.mangamanhwa.app.data.works

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import com.mangamanhwa.app.data.Chapter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout

/**
 * Lo que tiene una fuente de una obra, en cada momento de la comprobación. Nunca se enseña "0
 * capítulos" si no se ha comprobado o si falló: eso es [Checking], [Unknown], [Failed] o [TimedOut].
 */
sealed interface CoverageState {
    /** Aún no se ha comprobado (no se sabe). */
    data object Unknown : CoverageState

    /** Comprobándose ahora. */
    data object Checking : CoverageState

    /** Comprobada: [coverage] (puede ser 0 de verdad: [isZero]). */
    data class Counted(val coverage: Coverage, val checkedAt: Long, val tookMs: Long = 0) : CoverageState {
        /** Cero confirmado: ni capítulos de la historia ni entradas sin clasificar (que podrían serlo). */
        val isZero: Boolean get() = coverage.narrative == 0 && coverage.unknown == 0
    }

    /** La fuente dio error: no se sabe cuántos tiene. */
    data class Failed(val message: String, val checkedAt: Long) : CoverageState

    /** No respondió a tiempo: no se sabe cuántos tiene (no es lo mismo que no tenerla). */
    data class TimedOut(val checkedAt: Long) : CoverageState
}

/** Lo comprobado de una fuente de una obra (se guarda para no repetir consultas y para dar la fecha). */
@Entity(tableName = "provider_coverage")
data class ProviderCoverageEntity(
    @PrimaryKey val ref: String,
    /** COUNTED, ERROR o TIMEOUT. */
    val state: String,
    val narrative: Int = 0,
    val first: Double? = null,
    val last: Double? = null,
    /** Huecos "12-14,20-20". */
    val gaps: String = "",
    val extras: Int = 0,
    val excluded: Int = 0,
    val duplicates: Int = 0,
    val unknown: Int = 0,
    val languages: String = "",
    /** Números de la historia separados por comas (para saber si tiene un capítulo concreto). */
    val numbers: String = "",
    val message: String? = null,
    val tookMs: Long = 0,
    val checkedAt: Long,
) {
    fun toState(): CoverageState = when (state) {
        COUNTED -> CoverageState.Counted(
            Coverage(
                narrative = narrative,
                first = first,
                last = last,
                gaps = gaps.split(",").mapNotNull { g ->
                    val (a, b) = g.split("-").takeIf { it.size == 2 } ?: return@mapNotNull null
                    val x = a.toIntOrNull() ?: return@mapNotNull null
                    val y = b.toIntOrNull() ?: return@mapNotNull null
                    x..y
                },
                extras = extras,
                excluded = excluded,
                duplicates = duplicates,
                unknown = unknown,
                languages = languages.split(",").filter { it.isNotEmpty() }.toSet(),
                storyNumbers = numbers.split(",").mapNotNull { it.toDoubleOrNull() }.toSet(),
                incompleteSplits = extra("inc")?.split(" ")?.mapNotNull { it.toIntOrNull() }?.toSet().orEmpty(),
                ineligible = extra("inel")?.toIntOrNull() ?: 0,
                restartedNumbering = extra("restart") == "1",
                textChapters = extra("txt")?.toIntOrNull() ?: 0,
            ),
            checkedAt,
            tookMs,
        )
        TIMEOUT -> CoverageState.TimedOut(checkedAt)
        else -> CoverageState.Failed(message ?: "Error", checkedAt)
    }

    /**
     * Datos de cobertura añadidos en la v1.0.62 (partes que faltan, idiomas no legibles, numeración por
     * volumen), guardados en [message] de las comprobadas («inc=140 141;inel=3;restart=1»): sin migrar
     * la base de datos. Las comprobaciones anteriores no los tienen (se completan al volver a comprobar).
     */
    private fun extra(key: String): String? =
        if (state != COUNTED) null else message?.split(';')?.firstOrNull { it.startsWith("$key=") }?.substringAfter('=')

    companion object {
        const val COUNTED = "COUNTED"
        const val ERROR = "ERROR"
        const val TIMEOUT = "TIMEOUT"

        fun of(ref: String, state: CoverageState): ProviderCoverageEntity? = when (state) {
            is CoverageState.Counted -> state.coverage.let { c ->
                ProviderCoverageEntity(
                    ref = ref,
                    state = COUNTED,
                    narrative = c.narrative,
                    first = c.first,
                    last = c.last,
                    gaps = c.gaps.joinToString(",") { "${it.first}-${it.last}" },
                    extras = c.extras,
                    excluded = c.excluded,
                    duplicates = c.duplicates,
                    unknown = c.unknown,
                    languages = c.languages.sorted().joinToString(","),
                    numbers = c.storyNumbers.sorted().joinToString(",") { n -> if (n % 1.0 == 0.0) n.toLong().toString() else n.toString() },
                    message = buildList {
                        if (c.incompleteSplits.isNotEmpty()) add("inc=" + c.incompleteSplits.sorted().joinToString(" "))
                        if (c.ineligible > 0) add("inel=${c.ineligible}")
                        if (c.restartedNumbering) add("restart=1")
                        if (c.textChapters > 0) add("txt=${c.textChapters}")
                    }.joinToString(";").ifEmpty { null },
                    tookMs = state.tookMs,
                    checkedAt = state.checkedAt,
                )
            }
            is CoverageState.Failed -> ProviderCoverageEntity(ref, ERROR, message = state.message, checkedAt = state.checkedAt)
            is CoverageState.TimedOut -> ProviderCoverageEntity(ref, TIMEOUT, checkedAt = state.checkedAt)
            else -> null
        }
    }
}

/** Ver [ProviderCoverageDao.observeActive]. */
data class ActiveCoverageRow(val workId: String, val ref: String, val numbers: String, val lastNumber: Double?, val checkedAt: Long)

@Dao
interface ProviderCoverageDao {
    @Query("SELECT * FROM provider_coverage WHERE ref IN (:refs)")
    suspend fun get(refs: List<String>): List<ProviderCoverageEntity>

    /** M4 §7: lo contado de la fuente activa de cada obra de la Biblioteca (solo recuentos buenos). */
    @Query(
        "SELECT l.mangaId AS workId, c.ref AS ref, c.numbers AS numbers, c.`last` AS lastNumber, c.checkedAt AS checkedAt " +
            "FROM library l JOIN provider_coverage c ON c.ref = l.sourceId WHERE c.state = 'COUNTED'",
    )
    fun observeActive(): kotlinx.coroutines.flow.Flow<List<ActiveCoverageRow>>

    @Upsert
    suspend fun upsert(entity: ProviderCoverageEntity)
}

/** Una fuente candidata para comparar: su referencia y si es otra edición (color, remasterizada...). */
data class ProviderCandidate(
    val ref: String,
    val state: CoverageState,
    /** Fallos seguidos recientes de la fuente (estabilidad). */
    val failures: Int = 0,
    /** Otra edición que la actual (no se compara de igual a igual). */
    val otherEdition: Boolean = false,
    /** Si es la misma obra con pruebas (ver [ProviderEligibility]). Las incompatibles nunca se recomiendan. */
    val level: MatchLevel = MatchLevel.CONFIRMED,
)

/**
 * La recomendación: la mejor de las comprobadas y si la comparación está completa. [confirmed] = false:
 * ninguna candidata está confirmada como la misma obra y [best] es solo la que más cubre de las pendientes
 * de confirmar (no se presenta como equivalente).
 */
data class Recommendation(val best: String?, val complete: Boolean, val text: String, val confirmed: Boolean = true)

/**
 * Qué fuente es mejor para leer una obra (reglas en docs/capitulos.md). En orden:
 * 1. tener el capítulo que le toca al usuario ([next]);
 * 2. ser la misma edición;
 * 3. más capítulos distintos de la historia (no entradas: avisos, repetidos y traducciones no suman);
 * 4. el último capítulo de la historia más alto;
 * 5. menos huecos;
 * 6. más estable (menos fallos) y más rápida;
 * 7. más extras.
 * A igualdad, se queda la activa: nunca se cambia por cambiar. Ni el número de entradas ni el
 * capítulo más alto deciden solos.
 */
object ProviderRanking {
    fun comparator(next: Double?, active: String?): Comparator<ProviderCandidate> =
        compareBy<ProviderCandidate> { it.level.ordinal }
            .thenByDescending { c -> next != null && c.coverage()?.hasComplete(next) == true }
            .thenByDescending { c -> next != null && c.coverage()?.has(next) == true }
            .thenBy { it.otherEdition }
            .thenByDescending { it.coverage()?.narrative ?: -1 }
            .thenByDescending { it.coverage()?.last ?: -1.0 }
            .thenBy { it.coverage()?.missing ?: Int.MAX_VALUE }
            .thenBy { it.coverage()?.incompleteSplits?.size ?: Int.MAX_VALUE }
            .thenBy { it.failures }
            .thenBy { (it.state as? CoverageState.Counted)?.tookMs ?: Long.MAX_VALUE }
            .thenByDescending { it.coverage()?.extras ?: 0 }
            .thenByDescending { it.ref == active }

    /** Las comprobadas primero (de mejor a peor), luego las que faltan, las que fallaron y las que no tienen nada. */
    fun sorted(candidates: List<ProviderCandidate>, next: Double?, active: String?): List<ProviderCandidate> =
        candidates.sortedWith(compareBy<ProviderCandidate> { rank(it) }.then(comparator(next, active)))

    /**
     * La mejor entre las confirmadas como la misma obra (y la fuente activa). Las incompatibles (novelas,
     * cómics occidentales, otra obra en MyAnimeList) nunca se recomiendan, tengan los capítulos que tengan.
     * Si ninguna candidata está confirmada, se dice cuál cubre más de las pendientes de confirmar, sin
     * presentarla como la misma obra ([Recommendation.confirmed] = false).
     */
    fun recommend(candidates: List<ProviderCandidate>, next: Double?, active: String?): Recommendation {
        val usable = candidates.filter { it.level != MatchLevel.INCOMPATIBLE }
        val confirmed = usable.filter { it.level == MatchLevel.CONFIRMED }
        val uncertain = usable.size - confirmed.size
        val excluded = candidates.size - usable.size
        fun checked(list: List<ProviderCandidate>) = list.filter { (it.state as? CoverageState.Counted)?.isZero == false }
        val open = confirmed.count { it.state is CoverageState.Checking || it.state is CoverageState.Unknown }
        val failed = confirmed.count { it.state is CoverageState.Failed || it.state is CoverageState.TimedOut }
        val complete = open == 0 && failed == 0
        val best = checked(confirmed).sortedWith(comparator(next, active)).firstOrNull()
        val pendingText = buildList {
            if (open > 0) add("faltan $open por comprobar")
            if (failed > 0) add("$failed no ${if (failed == 1) "respondió" else "respondieron"}")
        }.joinToString(" y ")
        val notes = buildList {
            if (uncertain > 0) add("$uncertain pendiente${if (uncertain == 1) "" else "s"} de confirmar que ${if (uncertain == 1) "es" else "son"} la misma obra")
            if (excluded > 0) add("$excluded descartada${if (excluded == 1) "" else "s"} por formato u obra distinta")
        }.joinToString("; ").let { if (it.isEmpty()) "" else " ($it)." }
        if (best == null && open == 0) {
            // Ninguna confirmada con capítulos: se dice cuál cubre más de las dudosas, sin recomendarla.
            val loose = checked(usable).sortedWith(comparator(next, active)).firstOrNull()
            if (loose != null) {
                return Recommendation(
                    loose.ref, complete = false, confirmed = false,
                    text = "Ninguna está confirmada como la misma obra: la que más cubre está pendiente de confirmar. Revísala antes de usarla$notes",
                )
            }
        }
        val text = when {
            best == null && open > 0 -> "Comprobando fuentes…"
            best == null -> "Ninguna de las comprobadas tiene capítulos de la historia.$notes"
            best.ref == active && complete -> "Tu fuente actual es la mejor de las confirmadas.$notes"
            best.ref == active -> "Tu fuente actual es la mejor de las comprobadas (comparación incompleta: $pendingText).$notes"
            complete -> "Recomendada: la que más cubre de las confirmadas como la misma obra.$notes"
            else -> "Mejor de las comprobadas (comparación incompleta: $pendingText).$notes"
        }
        return Recommendation(best?.ref, complete, text)
    }

    private fun rank(c: ProviderCandidate): Int = when (val s = c.state) {
        is CoverageState.Counted -> if (s.isZero) 4 else 0
        CoverageState.Checking -> 1
        CoverageState.Unknown -> 2
        is CoverageState.Failed, is CoverageState.TimedOut -> 3
    }

    private fun ProviderCandidate.coverage(): Coverage? = (state as? CoverageState.Counted)?.coverage
}

/**
 * Comprueba los capítulos de las fuentes candidatas: pocas a la vez ([parallel]), con un tiempo
 * máximo por fuente y guardando el resultado ([ttlMs]: mientras sea reciente no se vuelve a pedir).
 * [fetch] da los capítulos de una referencia (lanza si falla).
 */
class CoverageChecker(
    private val dao: ProviderCoverageDao?,
    private val fetch: suspend (String) -> List<Chapter>,
    parallel: Int = 3,
    private val timeoutMs: Long = 20_000,
    private val ttlMs: Long = 6 * 60 * 60 * 1000L,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val gate = Semaphore(parallel)
    private val memory = object : LinkedHashMap<String, CoverageState>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CoverageState>?) = size > 300
    }

    /** Lo guardado de cada referencia (sin consultar la red). */
    suspend fun cached(refs: List<String>): Map<String, CoverageState> {
        val out = HashMap<String, CoverageState>()
        synchronized(memory) { refs.forEach { r -> memory[r]?.let { out[r] = it } } }
        val missing = refs.filter { it !in out }
        val store = dao
        if (missing.isNotEmpty() && store != null) {
            runCatching { store.get(missing) }.getOrDefault(emptyList()).forEach { e -> out[e.ref] = e.toState() }
        }
        return out
    }

    /** Lo guardado es reciente y fiable (un error o un tiempo agotado se vuelven a intentar). */
    fun isFresh(state: CoverageState?): Boolean =
        state is CoverageState.Counted && now() - state.checkedAt < ttlMs

    /** Comprueba [ref] (si [force] o si lo guardado no es reciente). */
    suspend fun check(ref: String, force: Boolean = false): CoverageState {
        if (!force) cached(listOf(ref))[ref]?.takeIf(::isFresh)?.let { return it }
        val state = gate.withPermit {
            val start = now()
            try {
                val chapters = withTimeout(timeoutMs) { fetch(ref) }
                CoverageState.Counted(Coverage.of(chapters), now(), now() - start)
            } catch (_: TimeoutCancellationException) {
                CoverageState.TimedOut(now())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CoverageState.Failed(e.message?.take(120) ?: e.javaClass.simpleName, now())
            }
        }
        remember(ref, state)
        return state
    }

    /** Guarda lo sabido de [ref] (p. ej. los capítulos ya cargados de la fuente activa). */
    suspend fun remember(ref: String, state: CoverageState) {
        synchronized(memory) { memory[ref] = state }
        ProviderCoverageEntity.of(ref, state)?.let { e -> runCatching { dao?.upsert(e) } }
    }
}

/** Ediciones que no se comparan de igual a igual por el título ("(Color)", "Remastered"...). */
object Editions {
    private val TAGS = listOf(
        "color" to Regex("(?<![\\p{L}])(?:full ?colou?r|a color|colou?r(?:ed|eado)?|en color)(?![\\p{L}])", RegexOption.IGNORE_CASE),
        "remasterizada" to Regex("(?<![\\p{L}])(?:remaster(?:ed|izad[oa])?)(?![\\p{L}])", RegexOption.IGNORE_CASE),
        "novela" to Regex("(?<![\\p{L}])(?:novela ligera|light novel|web ?novel|\\(novela\\)|\\(novel\\)|\\bln\\b|\\bwn\\b)", RegexOption.IGNORE_CASE),
        "remake" to Regex("(?<![\\p{L}])(?:remake|reboot|reinicio)(?![\\p{L}])", RegexOption.IGNORE_CASE),
        "spin-off" to Regex("(?<![\\p{L}])(?:spin[- ]?off|side stor(?:y|ies)|gaiden|historia paralela|historias? secundarias?)(?![\\p{L}])", RegexOption.IGNORE_CASE),
    )

    fun of(title: String): String? = TAGS.firstOrNull { (_, r) -> r.containsMatchIn(title) }?.first

    fun differ(a: String, b: String): Boolean = of(a) != of(b)

    /**
     * El título dice que es la novela: «(Novela)», «[Novel]», «Light Novel», «Web novel», «LN», o
     * «Título - Novela» al final. No cuenta «Novela gráfica» ni «Adaptación de la novela».
     */
    fun isNovel(title: String): Boolean =
        TAGS.first { it.first == "novela" }.second.containsMatchIn(title) || NOVEL_SUFFIX.containsMatchIn(title)

    private val NOVEL_SUFFIX = Regex("(?:[-–—|:]\\s*|[\\[(]\\s*)novel(?:a)?\\s*[\\])]?\\s*$", RegexOption.IGNORE_CASE)
}

package com.mangamanhwa.app.data.ratings

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import com.mangamanhwa.app.data.local.AppDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Criterios de la valoración avanzada (M3 §16) con sus pesos originales (suman 100). La [key] es la que se
 * guarda en la base de datos y en las copias: no cambia aunque cambie el nombre que se muestra.
 */
enum class RatingCriterion(val key: String, val label: String, val defaultWeight: Int, val hint: String) {
    STORY("historia", "Historia", 25, "La trama y lo que cuenta"),
    CHARACTERS("personajes", "Personajes", 20, "Cómo están escritos y cómo cambian"),
    NARRATIVE("desarrollo", "Desarrollo narrativo", 15, "Cómo se cuenta: estructura, giros, coherencia"),
    ART("arte", "Arte", 15, "Dibujo, color y composición"),
    WORLD("mundo", "Construcción del mundo", 10, "El lugar, sus reglas y su ambiente"),
    PACING("ritmo", "Ritmo", 10, "Si avanza bien o se hace lento o atropellado"),
    IMPACT("impacto", "Impacto emocional", 5, "Lo que te hace sentir"),
    ;

    companion object {
        fun fromKey(key: String): RatingCriterion? = entries.firstOrNull { it.key == key }
    }
}

/**
 * Los pesos (en %) de cada criterio. Solo valen si suman exactamente 100 y cada uno está entre 0 y 100; un
 * criterio con peso 0 no cuenta en la nota.
 */
data class RatingWeights(val values: Map<RatingCriterion, Int>) {
    fun of(c: RatingCriterion): Int = values[c] ?: 0
    val sum: Int get() = RatingCriterion.entries.sumOf { of(it) }
    val isValid: Boolean get() = sum == 100 && RatingCriterion.entries.all { of(it) in 0..100 }
    val isDefault: Boolean get() = RatingCriterion.entries.all { of(it) == it.defaultWeight }

    /** Los criterios que cuentan (peso mayor que 0), en su orden. */
    val counted: List<RatingCriterion> get() = RatingCriterion.entries.filter { of(it) > 0 }

    fun with(c: RatingCriterion, weight: Int) = RatingWeights(values + (c to weight.coerceIn(0, 100)))

    /** "historia=25,personajes=20,…" (todos los criterios, en su orden). */
    fun encode(): String = RatingCriterion.entries.joinToString(",") { "${it.key}=${of(it)}" }

    companion object {
        val DEFAULT = RatingWeights(RatingCriterion.entries.associateWith { it.defaultWeight })

        /** Lee [encode]; null si falta, no se entiende o no suma 100 (entonces valen los originales). */
        fun decode(raw: String?): RatingWeights? {
            if (raw.isNullOrBlank()) return null
            val map = HashMap<RatingCriterion, Int>()
            raw.split(',').forEach { part ->
                val (k, v) = part.split('=').takeIf { it.size == 2 } ?: return null
                val c = RatingCriterion.fromKey(k.trim()) ?: return@forEach
                map[c] = v.trim().toIntOrNull() ?: return null
            }
            return RatingWeights(RatingCriterion.entries.associateWith { map[it] ?: 0 }).takeIf { it.isValid }
        }
    }
}

/** Qué valoración se usa como la de la obra (en la Biblioteca, el orden, los filtros y el Resumen). */
enum class RatingMode(val label: String) {
    QUICK("Rápida"),
    ADVANCED("Avanzada"),
    ;

    companion object {
        fun from(raw: String?): RatingMode = entries.firstOrNull { it.name == raw } ?: QUICK
    }
}

/**
 * La valoración propia de una obra en Shiori (M3 §14–18): solo de este móvil y de sus copias; nunca se envía a
 * MyAnimeList ni a ninguna fuente, y no es la nota de MyAnimeList ni la de la comunidad.
 *
 * - [quick]: de 1 a 10 en medios puntos; null = sin valoración rápida.
 * - [scores]: puntuación de cada criterio de la avanzada ("historia=8.5,arte=7"); los que faltan están sin
 *   puntuar (que no es 0). [weights]: los pesos con los que se hizo (cambiar los pesos generales no la cambia).
 * - [primary]: cuál de las dos es la de la obra. Nunca se suman ni se promedian.
 */
@Serializable
@Entity(tableName = "work_ratings")
data class WorkRatingEntity(
    @PrimaryKey val workId: String,
    val quick: Double? = null,
    val quickAt: Long? = null,
    val scores: String? = null,
    val weights: String? = null,
    val advancedAt: Long? = null,
    val primary: String = RatingMode.QUICK.name,
    val createdAt: Long,
    val updatedAt: Long = createdAt,
)

@Dao
interface RatingDao {
    @Query("SELECT * FROM work_ratings")
    fun observeAll(): Flow<List<WorkRatingEntity>>

    @Query("SELECT * FROM work_ratings WHERE workId = :workId")
    fun observe(workId: String): Flow<WorkRatingEntity?>

    @Query("SELECT * FROM work_ratings WHERE workId = :workId")
    suspend fun get(workId: String): WorkRatingEntity?

    @Query("SELECT * FROM work_ratings")
    suspend fun all(): List<WorkRatingEntity>

    @Upsert
    suspend fun upsert(entity: WorkRatingEntity)

    @Upsert
    suspend fun upsertAll(entities: List<WorkRatingEntity>)

    @Query("DELETE FROM work_ratings WHERE workId = :workId")
    suspend fun delete(workId: String): Int
}

/** El resultado de la valoración avanzada con unos pesos. */
data class AdvancedResult(
    /** La nota (2 decimales) si están puntuados todos los criterios que cuentan; si no, null (borrador). */
    val score: Double?,
    /** Criterios que cuentan y aún no tienen puntuación. */
    val missing: List<RatingCriterion>,
    /** Se ha puntuado algo. */
    val started: Boolean,
) {
    val complete: Boolean get() = score != null
}

/** Cuentas de las valoraciones: siempre iguales, en la ficha, la Biblioteca y el Resumen. */
object RatingMath {
    /** De 1 a 10 en pasos de 0,5. */
    fun isValidScore(value: Double): Boolean = value in 1.0..10.0 && (value * 2) % 1.0 == 0.0

    /**
     * Media ponderada de los criterios que cuentan (peso > 0), con los pesos en % (suman 100). Se redondea a
     * 2 decimales, la mitad hacia arriba (8,345 → 8,35). Si falta alguno, es un borrador y no hay nota: un
     * criterio sin puntuar nunca cuenta como 0.
     */
    fun advanced(scores: Map<RatingCriterion, Double>, weights: RatingWeights): AdvancedResult {
        val counted = weights.counted
        val missing = counted.filter { scores[it] == null }
        val started = scores.isNotEmpty()
        if (missing.isNotEmpty() || counted.isEmpty() || !weights.isValid) return AdvancedResult(null, missing, started)
        // Puntuaciones en medios puntos y pesos enteros: la suma es exacta.
        val total = counted.fold(BigDecimal.ZERO) { acc, c ->
            acc + BigDecimal.valueOf(scores.getValue(c)).multiply(BigDecimal(weights.of(c)))
        }
        val score = total.divide(BigDecimal(100), 2, RoundingMode.HALF_UP).toDouble()
        return AdvancedResult(score, missing, started)
    }

    fun encodeScores(scores: Map<RatingCriterion, Double>): String? =
        RatingCriterion.entries.mapNotNull { c -> scores[c]?.let { "${c.key}=$it" } }.joinToString(",").takeIf { it.isNotEmpty() }

    fun decodeScores(raw: String?): Map<RatingCriterion, Double> {
        if (raw.isNullOrBlank()) return emptyMap()
        return raw.split(',').mapNotNull { part ->
            val pieces = part.split('=')
            if (pieces.size != 2) return@mapNotNull null
            val c = RatingCriterion.fromKey(pieces[0].trim()) ?: return@mapNotNull null
            val v = pieces[1].trim().toDoubleOrNull()?.takeIf { isValidScore(it) } ?: return@mapNotNull null
            c to v
        }.toMap()
    }
}

/** "8", "8,5", "8,35": hasta dos decimales, con coma y sin ceros de más. */
fun formatScore(value: Double): String =
    BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString().replace('.', ',')

/** Una valoración ya leída, con sus cuentas hechas. */
data class WorkRating(val entity: WorkRatingEntity) {
    val workId: String get() = entity.workId
    val quick: Double? get() = entity.quick
    val scores: Map<RatingCriterion, Double> = RatingMath.decodeScores(entity.scores)
    /** Los pesos con los que se hizo la avanzada (los originales si es antigua o no se entienden). */
    val weights: RatingWeights = RatingWeights.decode(entity.weights) ?: RatingWeights.DEFAULT
    val advanced: AdvancedResult = RatingMath.advanced(scores, weights)
    val primary: RatingMode = RatingMode.from(entity.primary)

    /** Hay avanzada (aunque sea un borrador). */
    val hasAdvanced: Boolean get() = scores.isNotEmpty()

    /**
     * La nota de la obra: la de la modalidad principal. Si esa no tiene nota (la rápida se quitó o la avanzada
     * es un borrador), la otra, si la tiene; si ninguna, la obra está sin valorar. Nunca se mezclan.
     */
    val effectiveMode: RatingMode? = when (primary) {
        RatingMode.QUICK -> if (quick != null) RatingMode.QUICK else if (advanced.complete) RatingMode.ADVANCED else null
        RatingMode.ADVANCED -> if (advanced.complete) RatingMode.ADVANCED else if (quick != null) RatingMode.QUICK else null
    }

    val effective: Double? = when (effectiveMode) {
        RatingMode.QUICK -> quick
        RatingMode.ADVANCED -> advanced.score
        null -> null
    }
}

/**
 * Valoraciones propias. Todo es local: sin red ni cuentas, y sin tocar MyAnimeList (ni su nota) ni ninguna otra
 * obra. Cada cambio guarda la fecha, para que al restaurar una copia gane el más reciente.
 */
class RatingStore(private val db: AppDatabase, private val clock: () -> Long = System::currentTimeMillis) {
    private val dao get() = db.ratingDao()

    fun observe(workId: String): Flow<WorkRating?> = dao.observe(workId).map { it?.let(::WorkRating) }

    /** Todas, en bloque (para la Biblioteca y el Resumen: ninguna consulta por tarjeta). */
    fun observeAll(): Flow<Map<String, WorkRating>> = dao.observeAll().map { rows -> rows.associate { it.workId to WorkRating(it) } }

    suspend fun get(workId: String): WorkRating? = dao.get(workId)?.let(::WorkRating)

    /** Pone o cambia la valoración rápida (1–10 en medios puntos). La primera valoración de la obra es la principal. */
    suspend fun setQuick(workId: String, value: Double) {
        require(RatingMath.isValidScore(value)) { "La valoración va de 1 a 10 en medios puntos" }
        val now = clock()
        val current = dao.get(workId)
        dao.upsert(
            current?.copy(quick = value, quickAt = now, updatedAt = now)
                ?: WorkRatingEntity(workId = workId, quick = value, quickAt = now, primary = RatingMode.QUICK.name, createdAt = now),
        )
    }

    /**
     * Guarda la avanzada (puntuaciones de los criterios; las que falten quedan sin puntuar). Si la obra no tenía
     * avanzada, se hace con [currentWeights] (los generales); si ya la tenía, conserva sus pesos. Sin ninguna
     * puntuación, se quita la avanzada.
     */
    suspend fun setAdvanced(workId: String, scores: Map<RatingCriterion, Double>, currentWeights: RatingWeights) {
        require(scores.values.all { RatingMath.isValidScore(it) }) { "Cada criterio va de 1 a 10 en medios puntos" }
        if (scores.isEmpty()) {
            clearAdvanced(workId)
            return
        }
        val now = clock()
        val current = dao.get(workId)
        val weights = current?.weights?.takeIf { current.scores != null && RatingWeights.decode(it) != null }
            ?: currentWeights.takeIf { it.isValid }?.encode() ?: RatingWeights.DEFAULT.encode()
        dao.upsert(
            current?.copy(scores = RatingMath.encodeScores(scores), weights = weights, advancedAt = now, updatedAt = now)
                ?: WorkRatingEntity(
                    workId = workId, scores = RatingMath.encodeScores(scores), weights = weights, advancedAt = now,
                    primary = RatingMode.ADVANCED.name, createdAt = now,
                ),
        )
    }

    /** Recalcula la avanzada de esta obra con otros pesos (solo cuando se pide; las demás obras no cambian). */
    suspend fun applyWeights(workId: String, weights: RatingWeights): Boolean {
        if (!weights.isValid) return false
        val current = dao.get(workId)?.takeIf { it.scores != null } ?: return false
        val now = clock()
        dao.upsert(current.copy(weights = weights.encode(), advancedAt = now, updatedAt = now))
        return true
    }

    /** Elige la valoración principal (no cambia ninguna de las dos). */
    suspend fun setPrimary(workId: String, mode: RatingMode) {
        val current = dao.get(workId) ?: return
        dao.upsert(current.copy(primary = mode.name, updatedAt = clock()))
    }

    /** Quita la rápida; si queda la avanzada, pasa a ser la principal. Sin ninguna, la obra queda sin valorar. */
    suspend fun clearQuick(workId: String) {
        val current = dao.get(workId) ?: return
        if (current.scores == null) {
            dao.delete(workId)
            return
        }
        dao.upsert(current.copy(quick = null, quickAt = null, primary = RatingMode.ADVANCED.name, updatedAt = clock()))
    }

    /** Quita la avanzada; si queda la rápida, pasa a ser la principal. Sin ninguna, la obra queda sin valorar. */
    suspend fun clearAdvanced(workId: String) {
        val current = dao.get(workId) ?: return
        if (current.quick == null) {
            dao.delete(workId)
            return
        }
        dao.upsert(current.copy(scores = null, weights = null, advancedAt = null, primary = RatingMode.QUICK.name, updatedAt = clock()))
    }

    /** Quita las dos valoraciones de la obra (solo de esta obra). */
    suspend fun delete(workId: String): Boolean = dao.delete(workId) > 0

    suspend fun all(): List<WorkRatingEntity> = dao.all()

    /**
     * Restaura las valoraciones de una copia, con la obra de cada una ya relacionada con la de este móvil
     * ([workOf]). Se añaden las que falten y, de las que ya están, gana la que se cambió más tarde. Las
     * puntuaciones que no se entienden se ignoran. Devuelve cuántas se añadieron o actualizaron.
     */
    suspend fun restore(ratings: List<WorkRatingEntity>, workOf: (String) -> String): Int {
        val current = dao.all().associateBy { it.workId }
        val newer = ratings
            .map { r -> r.copy(workId = workOf(r.workId), quick = r.quick?.takeIf { RatingMath.isValidScore(it) }) }
            .filter { r -> r.quick != null || RatingMath.decodeScores(r.scores).isNotEmpty() }
            .groupBy { it.workId }.values.map { same -> same.maxBy { it.updatedAt } }
            .filter { r -> current[r.workId].let { it == null || r.updatedAt > it.updatedAt } }
        dao.upsertAll(newer)
        return newer.size
    }
}

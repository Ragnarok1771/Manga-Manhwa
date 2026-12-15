package com.mangamanhwa.app.data.works

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Query
import androidx.room.Upsert
import com.mangamanhwa.app.data.Manga
import com.mangamanhwa.app.ui.explore.normalizeTitle
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.text.Normalizer

/**
 * Otros títulos de una obra de Shiori: los alias que escribe el usuario y los que se conocen de
 * MyAnimeList o de los proveedores. Sirven para buscarla (vincular con MyAnimeList, buscar fuente).
 * [norm]: el título normalizado (sin mayúsculas, tildes ni signos), para no repetirlo.
 */
@Serializable
@Entity(tableName = "work_titles", primaryKeys = ["workId", "norm"], indices = [Index("norm")])
data class WorkTitleEntity(
    val workId: String,
    val norm: String,
    val title: String,
    /** USER (alias escrito por el usuario), MAL o PROVIDER. */
    val kind: String,
    val addedAt: Long,
) {
    companion object {
        const val USER = "USER"
        const val MAL = "MAL"
        const val PROVIDER = "PROVIDER"
    }
}

@Dao
interface WorkTitleDao {
    @Query("SELECT * FROM work_titles WHERE workId = :workId ORDER BY CASE kind WHEN 'USER' THEN 0 WHEN 'MAL' THEN 1 ELSE 2 END, addedAt")
    suspend fun of(workId: String): List<WorkTitleEntity>

    @Query("SELECT * FROM work_titles")
    suspend fun all(): List<WorkTitleEntity>

    /** M3 §8: todos los títulos alternativos y alias, para buscar en la Biblioteca sin una consulta por obra. */
    @Query("SELECT * FROM work_titles")
    fun observeAll(): kotlinx.coroutines.flow.Flow<List<WorkTitleEntity>>

    @Upsert
    suspend fun upsert(title: WorkTitleEntity)

    @Upsert
    suspend fun upsertAll(titles: List<WorkTitleEntity>)

    @Query("DELETE FROM work_titles WHERE workId = :workId AND norm = :norm")
    suspend fun delete(workId: String, norm: String)
}

/**
 * Lo último que se averiguó sobre dónde leer una obra: el resultado de la última búsqueda de
 * proveedor y, si hay una fuente con más capítulos que la activa, cuál es (se propone; nunca se
 * cambia sola). No va en las copias de seguridad: se vuelve a averiguar.
 */
@Entity(tableName = "source_checks")
data class SourceCheckEntity(
    @androidx.room.PrimaryKey val workId: String,
    /** Ver [SearchOutcome]. */
    val outcome: String,
    /** La obra propuesta (JSON de [Manga]) cuando hay una fuente mejor que confirmar. */
    val candidate: String? = null,
    /** Último capítulo en español de la propuesta. */
    val candidateLast: Double? = null,
    /** En cuántas fuentes se buscó la última vez. */
    val sourcesTried: Int = 0,
    val checkedAt: Long,
    /** La última revisión de capítulos de su fuente activa falló (epoch ms); null si fue bien. */
    val updateFailedAt: Long? = null,
) {
    val suggestion: Manga?
        get() = candidate?.let { runCatching { CANDIDATE_JSON.decodeFromString(Manga.serializer(), it) }.getOrNull() }

    companion object {
        val CANDIDATE_JSON = Json { ignoreUnknownKeys = true }

        fun encode(manga: Manga): String = CANDIDATE_JSON.encodeToString(Manga.serializer(), manga)
    }
}

/** Resultado de la última búsqueda de proveedor de una obra. */
object SearchOutcome {
    /** Se le asignó una fuente comprobada. */
    const val FOUND = "FOUND"

    /** Hay una fuente con más capítulos que la activa: se propone en su ficha. */
    const val SUGGESTED = "SUGGESTED"

    /** No se encontró ninguna fuente que sea esa obra con seguridad. */
    const val NOT_FOUND = "NOT_FOUND"

    /** Se buscó y no hay ninguna mejor que la que ya tiene. */
    const val NO_BETTER = "NO_BETTER"

    /** Solo la revisión de capítulos (sin búsqueda de proveedor). */
    const val NONE = "NONE"
}

@Dao
interface SourceCheckDao {
    @Query("SELECT * FROM source_checks WHERE workId = :workId")
    suspend fun get(workId: String): SourceCheckEntity?

    @Query("SELECT * FROM source_checks WHERE workId = :workId")
    fun observe(workId: String): Flow<SourceCheckEntity?>

    @Query("SELECT * FROM source_checks")
    fun observeAll(): Flow<List<SourceCheckEntity>>

    @Query("SELECT * FROM source_checks")
    suspend fun all(): List<SourceCheckEntity>

    @Upsert
    suspend fun upsert(check: SourceCheckEntity)

    @Query("UPDATE source_checks SET updateFailedAt = :at WHERE workId = :workId")
    suspend fun setUpdateFailed(workId: String, at: Long?): Int

    @Query("UPDATE source_checks SET candidate = NULL, candidateLast = NULL, outcome = :outcome WHERE workId = :workId")
    suspend fun clearSuggestion(workId: String, outcome: String = SearchOutcome.NONE)
}

/** Si una obra se puede seguir leyendo en su fuente activa (lo que se ve en la ficha y la biblioteca). */
enum class Availability(val label: String) {
    CONTINUE("Disponible para continuar"),
    UP_TO_DATE("Al día"),
    INCOMPLETE("Traducción incompleta"),
    NO_SPANISH("Sin capítulos en español"),
    NO_SOURCE("Sin proveedor"),
    UNCHECKED("Sin comprobar"),
    ERROR("Error de consulta"),
    ;

    /** Hace falta buscar otra fuente (o no la tiene, o la que tiene no llega a donde va el usuario). */
    val needsSource: Boolean get() = this == NO_SOURCE || this == INCOMPLETE || this == NO_SPANISH

    companion object {
        /**
         * [latest]: último capítulo en español de la fuente activa según la última revisión (null =
         * ninguno); [checked]: se revisó alguna vez; [failed]: la última revisión dio error;
         * [progress]: hasta dónde ha leído el usuario (en Shiori o en MyAnimeList).
         */
        fun of(hasSource: Boolean, latest: Double?, checked: Boolean, failed: Boolean, progress: Double): Availability = when {
            !hasSource -> NO_SOURCE
            failed -> ERROR
            !checked -> UNCHECKED
            latest == null || latest <= 0.0 -> NO_SPANISH
            latest < progress -> INCOMPLETE
            latest > progress -> CONTINUE
            else -> UP_TO_DATE
        }
    }
}

/** Variantes de un título para buscarlo: sin paréntesis, lo que va entre paréntesis, sin signos. */
object TitleQueries {
    private val PARENS = Regex("[(\\[（【]([^)\\]）】]*)[)\\]）】]")

    fun variants(title: String): List<String> {
        val t = title.trim()
        if (t.isEmpty()) return emptyList()
        val inside = PARENS.findAll(t).map { it.groupValues[1].trim() }.filter { it.length >= 3 }.toList()
        val outside = PARENS.replace(t, " ").replace(Regex("\\s+"), " ").trim()
        // Sin apóstrofos ni signos ("The Esper's Game" → "The Espers Game"): algunas webs no encuentran nada con ellos.
        val noSigns = outside.replace(Regex("['’`´]"), "").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
        // El título tal cual siempre (aunque sea corto o un número: «86» es un título); las variantes, con 3 letras o más.
        return (listOf(t) + (listOf(outside, noSigns) + inside).filter { it.length >= 3 }).distinctBy { it.lowercase() }
    }

    /**
     * Consultas para buscar una obra por sus títulos (etapa C.1 §11), las mismas en la búsqueda de una obra
     * («Buscar en otras fuentes») y en la masiva (importar de MyAnimeList, «Buscar fuente»): por orden, las
     * [perTitle] primeras variantes de cada título de [titles] (original, en español, internacional,
     * romanizado, alias…), sin repetir las que son iguales sin tildes ni signos, y como mucho [max].
     */
    fun plan(titles: List<String>, max: Int, perTitle: Int = 2): List<String> =
        titles.flatMap { variants(it).take(perTitle) }.filter { it.isNotBlank() }.distinctBy(::simple).take(max)

    /** Sin tildes ni signos, en minúsculas y con los espacios (MyAnimeList busca por palabras). */
    fun simple(text: String): String =
        Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    fun norm(text: String): String = normalizeTitle(text)
}

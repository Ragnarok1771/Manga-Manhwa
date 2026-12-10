package com.mangamanhwa.app.data.works

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import com.mangamanhwa.app.data.FormatClassifier
import com.mangamanhwa.app.data.WorkFormat
import com.mangamanhwa.app.data.local.AppDatabase

/**
 * Lo que dice **cada fuente** de sí misma (auditoría v1.0.74 §2), aparte de la identidad de la obra:
 * su propio título, sus etiquetas, el formato que se deduce solo de ellas ([format], null si no lo
 * dicen), el número de MyAnimeList que da la propia fuente y lo que dijo el usuario de ella
 * ([userVerdict]: CONFIRMED «sí es esta obra», INCOMPATIBLE «no es esta obra»). Una vinculación
 * antigua, el formato guardado en la identidad o lo que dio MangaDex al buscar por el título no son
 * pruebas de que esta fuente sea el cómic. Lo contado de sus capítulos está en [ProviderCoverageEntity].
 */
@Entity(tableName = "ref_meta")
data class RefMetaEntity(
    @PrimaryKey val ref: String,
    val title: String,
    /** Separados por "|". */
    val genres: String,
    val format: String?,
    val malId: Int?,
    val userVerdict: String?,
    val checkedAt: Long,
) {
    val ownFormat: WorkFormat? get() = WorkFormat.from(format)?.takeIf { it.known }
    val verdict: MatchLevel? get() = MatchLevel.entries.firstOrNull { it.name == userVerdict }
}

@Dao
interface RefMetaDao {
    @Query("SELECT * FROM ref_meta WHERE ref = :ref")
    suspend fun get(ref: String): RefMetaEntity?

    @Query("SELECT * FROM ref_meta WHERE ref IN (:refs)")
    suspend fun of(refs: List<String>): List<RefMetaEntity>

    @Query("SELECT * FROM ref_meta WHERE userVerdict IS NOT NULL")
    suspend fun withVerdict(): List<RefMetaEntity>

    @Upsert
    suspend fun upsert(entity: RefMetaEntity)
}

/** Lectura y registro de [RefMetaEntity]. */
class RefMetaStore(private val db: AppDatabase) {
    private val dao get() = db.refMetaDao()

    suspend fun get(ref: String): RefMetaEntity? = dao.get(ref)

    suspend fun of(refs: List<String>): Map<String, RefMetaEntity> =
        if (refs.isEmpty()) emptyMap() else refs.distinct().chunked(500).flatMap { dao.of(it) }.associateBy { it.ref }

    /**
     * Apunta la ficha de una fuente (su título y etiquetas, tal cual los da). [mangaDex]: las obras de
     * MangaDex son siempre cómics y su país ([origin]) y número de MyAnimeList son suyos; el formato de una
     * extensión sale solo de sus etiquetas, y su número de MyAnimeList no se toma (las extensiones no lo dan:
     * el que se ve viene de buscar el título).
     */
    suspend fun recordDetails(ref: String, title: String, genres: List<String>, malId: Int?, mangaDex: Boolean, origin: String? = null) {
        if (title.isBlank() && genres.isEmpty()) return
        val previous = dao.get(ref)
        val own = if (mangaDex) WorkFormat.ofOrigin(origin) else FormatClassifier.classify(null, genres)
        dao.upsert(
            RefMetaEntity(
                ref = ref,
                title = title.ifBlank { previous?.title.orEmpty() },
                genres = genres.joinToString("|").ifEmpty { previous?.genres.orEmpty() },
                format = own?.takeIf { it.known }?.name ?: previous?.format,
                malId = (if (mangaDex) malId else null) ?: previous?.malId,
                userVerdict = previous?.userVerdict,
                checkedAt = System.currentTimeMillis(),
            ),
        )
    }

    /** «Sí es esta obra» / «No es esta obra» dicho por el usuario; null lo quita. No borra nada más. */
    suspend fun setVerdict(ref: String, verdict: MatchLevel?) {
        val previous = dao.get(ref) ?: RefMetaEntity(ref, "", "", null, null, null, 0)
        dao.upsert(previous.copy(userVerdict = verdict?.name))
    }

    /** Correcciones del usuario (para la copia de seguridad). */
    suspend fun verdicts(): Map<String, String> = dao.withVerdict().associate { it.ref to it.userVerdict!! }

    /** Recupera las correcciones de una copia sin pisar las que ya hay en el móvil. */
    suspend fun mergeVerdicts(fromBackup: Map<String, String>): Int {
        var n = 0
        fromBackup.forEach { (ref, v) ->
            val verdict = MatchLevel.entries.firstOrNull { it.name == v } ?: return@forEach
            if (dao.get(ref)?.userVerdict != null) return@forEach
            setVerdict(ref, verdict)
            n++
        }
        return n
    }
}

package com.mangamanhwa.app.data.works

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import androidx.room.withTransaction
import com.mangamanhwa.app.data.MalIds
import com.mangamanhwa.app.data.extensions.ExtIds
import com.mangamanhwa.app.data.local.AppDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.Serializable

/**
 * Identidad propia de cada obra en Shiori: "w:<uuid>". Nunca cambia (ni al cambiar de fuente, ni al
 * quitar una extensión, ni al desconectar MyAnimeList, ni al cambiar el título o la portada).
 */
object WorkIds {
    const val PREFIX = "w:"

    fun isWork(id: String) = id.startsWith(PREFIX)

    fun new() = PREFIX + java.util.UUID.randomUUID().toString()
}

/** Proveedores y servicios de una referencia (ver [WorkRefEntity]). */
object Providers {
    const val MANGADEX = "mangadex"
    const val MAL = "mal"

    /** "mangadex", "ext:<fuente>" o "mal", según el identificador de la obra en ese proveedor. */
    fun of(ref: String): String = when {
        MalIds.isMal(ref) -> MAL
        ExtIds.isExt(ref) -> "ext:" + (ExtIds.sourceId(ref) ?: 0)
        else -> MANGADEX
    }

    fun kindOf(ref: String): String = if (MalIds.isMal(ref)) RefKind.TRACK else RefKind.READ
}

/** READ: fuente de lectura (MangaDex, extensiones). TRACK: servicio de seguimiento (MyAnimeList). */
object RefKind {
    const val READ = "READ"
    const val TRACK = "TRACK"
}

/** Una obra de Shiori: su identidad y los datos generales con los que se creó o se vio por última vez. */
@Serializable
@Entity(tableName = "works")
data class WorkEntity(
    @PrimaryKey val id: String,
    val title: String,
    val coverUrl: String? = null,
    val originalLanguage: String? = null,
    val createdAt: Long,
    /** Formato comprobado de la obra (ver [com.mangamanhwa.app.data.WorkFormat]); se conserva al cambiar de fuente. */
    val format: String? = null,
    /** [format] lo eligió el usuario: ninguna clasificación automática lo cambia. */
    @androidx.room.ColumnInfo(defaultValue = "0") val formatManual: Boolean = false,
)

/**
 * Una referencia externa de una obra: su identificador en un proveedor (UUID de MangaDex,
 * "ext:<fuente>:<url>") o en un servicio de seguimiento ("mal:<número>"). Cada referencia es de una
 * sola obra; una obra puede tener varias. [priority]: la fuente preferida es la de mayor prioridad.
 * [confirmed] = false: coincidencia dudosa, pendiente de confirmar (no se usa sola).
 */
@Serializable
@Entity(tableName = "work_refs", indices = [Index("workId")])
data class WorkRefEntity(
    @PrimaryKey val ref: String,
    val workId: String,
    val provider: String,
    val kind: String,
    val priority: Int = 0,
    val confirmed: Boolean = true,
    val addedAt: Long,
)

/** Ver [WorkDao.observeMalStatuses]. */
data class MalStatusRow(val workId: String, val priority: Int, val addedAt: Long, val status: String?, val fetchedAt: Long?)

@Dao
interface WorkDao {
    @Query("SELECT * FROM works WHERE id = :id")
    suspend fun work(id: String): WorkEntity?

    @Query("SELECT * FROM works")
    suspend fun allWorks(): List<WorkEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertWork(work: WorkEntity): Long

    @Upsert
    suspend fun upsertWork(work: WorkEntity)

    @Query("SELECT * FROM work_refs WHERE ref = :ref")
    suspend fun ref(ref: String): WorkRefEntity?

    @Query("SELECT workId FROM work_refs WHERE ref = :ref")
    fun observeWorkIdOf(ref: String): Flow<String?>

    @Query("SELECT * FROM work_refs WHERE workId = :workId ORDER BY priority DESC, addedAt ASC")
    suspend fun refsOf(workId: String): List<WorkRefEntity>

    @Query("SELECT * FROM work_refs")
    suspend fun allRefs(): List<WorkRefEntity>

    /**
     * M3 §8: las referencias de MyAnimeList de todas las obras con el estado de publicación que dio
     * MyAnimeList (null si aún no se ha consultado), para el estado de publicación de toda la Biblioteca.
     */
    @Query(
        "SELECT r.workId AS workId, r.priority AS priority, r.addedAt AS addedAt, m.status AS status, m.fetchedAt AS fetchedAt " +
            "FROM work_refs r LEFT JOIN mal_meta m ON r.ref = 'mal:' || m.malId WHERE r.provider = 'mal'",
    )
    fun observeMalStatuses(): Flow<List<MalStatusRow>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertRef(ref: WorkRefEntity): Long

    @Upsert
    suspend fun upsertRef(ref: WorkRefEntity)

    @Query("SELECT COALESCE(MAX(priority), 0) FROM work_refs WHERE workId = :workId")
    suspend fun maxPriority(workId: String): Int

    /** Identificadores de las obras de la biblioteca y de todas sus referencias. */
    @Query("SELECT mangaId FROM library UNION SELECT r.ref FROM work_refs r JOIN library l ON l.mangaId = r.workId")
    fun observeLibraryIds(): Flow<List<String>>
}

/**
 * Traduce entre la identidad de Shiori y las referencias de los proveedores. Las pantallas pueden
 * usar cualquiera de los dos identificadores: lo que se guarda (biblioteca, progreso, historial,
 * descargas, MyAnimeList) siempre cuelga de la identidad.
 */
class WorkStore(private val db: AppDatabase) {
    private val dao get() = db.workDao()

    /** La obra de Shiori de [id] (una identidad o una referencia); null si aún no existe. */
    suspend fun workIdOf(id: String): String? = if (WorkIds.isWork(id)) id else dao.ref(id)?.workId

    /** Todas las referencias ya vinculadas y su obra (para agrupar resultados de búsqueda sin consultar una a una). */
    suspend fun refIndex(): Map<String, String> = dao.allRefs().associate { it.ref to it.workId }

    fun observeWorkId(id: String): Flow<String?> = if (WorkIds.isWork(id)) flowOf(id) else dao.observeWorkIdOf(id)

    /**
     * La obra de [id]; si es una referencia que aún no tiene obra, se crea (con [title] y la
     * referencia). Nunca crea dos obras para la misma referencia.
     */
    suspend fun ensure(id: String, title: String, coverUrl: String? = null, originalLanguage: String? = null): String =
        db.withTransaction {
            val now = System.currentTimeMillis()
            if (WorkIds.isWork(id)) {
                dao.insertWork(WorkEntity(id, title, coverUrl, originalLanguage, now))
                return@withTransaction id
            }
            dao.ref(id)?.let { return@withTransaction it.workId }
            val workId = WorkIds.new()
            dao.insertWork(WorkEntity(workId, title.ifBlank { id }, coverUrl, originalLanguage, now))
            dao.insertRef(WorkRefEntity(id, workId, Providers.of(id), Providers.kindOf(id), 0, true, now))
            workId
        }

    /**
     * Añade [ref] a la obra (o la marca como preferida con [prefer]). Si la referencia es de otra
     * obra, no se toca y devuelve false.
     */
    suspend fun attach(workId: String, ref: String, prefer: Boolean = false, confirmed: Boolean = true): Boolean =
        db.withTransaction {
            val existing = dao.ref(ref)
            if (existing != null && existing.workId != workId) return@withTransaction false
            val priority = if (prefer) dao.maxPriority(workId) + 1 else existing?.priority ?: 0
            dao.upsertRef(
                existing?.copy(priority = priority, confirmed = existing.confirmed || confirmed)
                    ?: WorkRefEntity(ref, workId, Providers.of(ref), Providers.kindOf(ref), priority, confirmed, System.currentTimeMillis()),
            )
            true
        }

    /**
     * Pasa [ref] a [workId] aunque sea de otra obra (solo al cambiar de fuente, si esa otra obra no
     * está en la biblioteca). La otra obra conserva todos sus datos; solo deja de usar esa referencia.
     */
    suspend fun reassign(workId: String, ref: String) = db.withTransaction {
        val existing = dao.ref(ref) ?: return@withTransaction
        dao.upsertRef(existing.copy(workId = workId, priority = dao.maxPriority(workId) + 1))
    }

    /**
     * Separa [ref] de su obra a una obra nueva (solo cuando el usuario lo pide: una asociación
     * equivocada, como una novela). No borra nada: la obra original conserva estado, capítulos
     * leídos, historial, descargas y vínculos; la referencia separada empieza sin datos propios.
     * No separa la única fuente de lectura de la obra. Devuelve la obra nueva o null si no se pudo.
     */
    suspend fun detach(ref: String, title: String): String? = db.withTransaction {
        val existing = dao.ref(ref) ?: return@withTransaction null
        val reading = dao.refsOf(existing.workId).count { it.kind == RefKind.READ }
        if (existing.kind == RefKind.READ && reading <= 1) return@withTransaction null
        val workId = WorkIds.new()
        dao.insertWork(WorkEntity(workId, title.ifBlank { ref }, createdAt = System.currentTimeMillis()))
        dao.upsertRef(existing.copy(workId = workId, priority = 0, confirmed = true))
        workId
    }

    suspend fun refs(workId: String): List<WorkRefEntity> = dao.refsOf(workId)

    /** La fuente de lectura preferida de la obra (null = sin fuente). */
    suspend fun readRef(workId: String): String? =
        dao.refsOf(workId).firstOrNull { it.kind == RefKind.READ && it.confirmed }?.ref

    /** Su número de MyAnimeList como referencia de la obra (no depende de ninguna cuenta). */
    suspend fun malRef(workId: String): Int? =
        dao.refsOf(workId).firstNotNullOfOrNull { if (it.kind == RefKind.TRACK) MalIds.parse(it.ref) else null }

    suspend fun work(workId: String): WorkEntity? = dao.work(workId)

    /** Actualiza los datos generales (título, portada, país) sin tocar la identidad. */
    suspend fun updateInfo(workId: String, title: String?, coverUrl: String?, originalLanguage: String?) {
        val work = dao.work(workId) ?: return
        val updated = work.copy(
            title = title?.takeIf { it.isNotBlank() } ?: work.title,
            coverUrl = coverUrl ?: work.coverUrl,
            originalLanguage = originalLanguage ?: work.originalLanguage,
        )
        if (updated != work) dao.upsertWork(updated)
    }

    fun observeLibraryIds(): Flow<List<String>> = dao.observeLibraryIds()
}

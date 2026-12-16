package com.mangamanhwa.app.data.collections

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import androidx.room.withTransaction
import com.mangamanhwa.app.data.local.AppDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/*
 * M4 §12–28: colecciones. Son organización del usuario, aparte de los estados de lectura: una obra puede estar en
 * varias, añadir o quitar una obra no cambia nada más de ella (estado, valoración, reseña, progreso, historial,
 * fuente, descargas ni MyAnimeList) y borrar una colección solo borra la colección. Todo cuelga de la identidad
 * permanente de la obra ("w:<uuid>"), así que cambiar de fuente no las toca.
 */

object CollectionIds {
    const val PREFIX = "c:"

    fun new() = PREFIX + java.util.UUID.randomUUID().toString()
}

/** Manual: tú eliges las obras. Inteligente: entran y salen solas según sus condiciones. */
enum class CollectionKind(val label: String) {
    MANUAL("Manual"),
    SMART("Inteligente"),
    ;

    companion object {
        fun from(raw: String?): CollectionKind = entries.firstOrNull { it.name == raw } ?: MANUAL
    }
}

/**
 * Una colección. [rules]: las condiciones de una inteligente (JSON de [SmartRules]); [position]: su lugar en el
 * orden personalizado de la lista de colecciones; [sort]/[ascending]: cómo se ordenan sus obras (un criterio de
 * la Biblioteca o [CUSTOM_SORT], el orden puesto a mano en las manuales); null = el de siempre.
 */
@Serializable
@Entity(tableName = "collections")
data class CollectionEntity(
    @PrimaryKey val id: String,
    val name: String,
    val description: String = "",
    val kind: String = CollectionKind.MANUAL.name,
    /** Nombre del icono elegido (ver [CollectionIcons]); null = el de su tipo. */
    val icon: String? = null,
    /** Color elegido (ARGB); null = el del tema. */
    val color: Long? = null,
    val rules: String = "",
    val position: Int = 0,
    val sort: String? = null,
    val ascending: Boolean? = null,
    val createdAt: Long,
    val updatedAt: Long,
) {
    val kindOf: CollectionKind get() = CollectionKind.from(kind)

    val smartRules: SmartRules get() = SmartRules.parse(rules)

    companion object {
        const val CUSTOM_SORT = "CUSTOM"
    }
}

/** Una obra de una colección manual ([position]: su lugar en el orden personalizado). */
@Serializable
@Entity(tableName = "collection_works", primaryKeys = ["collectionId", "workId"], indices = [Index("workId")])
data class CollectionWorkEntity(
    val collectionId: String,
    val workId: String,
    val position: Int,
    val addedAt: Long,
)

/** Una obra que el usuario sacó a propósito de una colección inteligente (aunque cumpla las condiciones). */
@Serializable
@Entity(tableName = "collection_exclusions", primaryKeys = ["collectionId", "workId"], indices = [Index("workId")])
data class CollectionExclusionEntity(
    val collectionId: String,
    val workId: String,
    val excludedAt: Long,
)

/** Iconos que se pueden poner a una colección (los nombres se guardan; el dibujo lo pone la pantalla). */
object CollectionIcons {
    val ALL = listOf("folder", "star", "heart", "bookmark", "fire", "trophy", "moon", "bolt", "leaf", "flag")
}

// ---- Condiciones de las colecciones inteligentes (M4 §17–19) ----

/**
 * Qué dato de la obra mira una condición. Todo es de lo guardado en el móvil (lo mismo que usan los filtros de la
 * Biblioteca): ninguna condición pregunta a internet.
 */
enum class RuleField(val label: String) {
    STATUS("Estado de lectura"),
    FORMAT("Formato"),
    GENRE("Géneros"),
    PUB("Estado de publicación"),
    RATING("Tu valoración"),
    RATED("Valorada o sin valorar"),
    PENDING("Capítulos pendientes"),
    UP_TO_DATE("Al día"),
    NO_CHAPTER_DATA("Sin datos de capítulos"),
    PROGRESS("Progreso de lectura"),
    STARTED("Empezada o sin empezar"),
    DOWNLOADS("Descargas"),
    ;

    companion object {
        fun from(raw: String?): RuleField? = entries.firstOrNull { it.name == raw }
    }
}

/**
 * Una condición. Según [type]: [values] (estados, formatos, géneros, estados de publicación, o "yes"/"no"),
 * [min]/[max] (incluidos: valoración, capítulos pendientes, progreso en %). [exclude]: la obra NO debe cumplirla.
 * Lo que no se sabe de una obra (sin valorar, sin datos de capítulos…) nunca cumple una condición ni su
 * contraria: no saber no es un sí ni un no.
 */
@Serializable
data class RuleCondition(
    val type: String,
    val values: List<String> = emptyList(),
    val min: Double? = null,
    val max: Double? = null,
    val exclude: Boolean = false,
) {
    val fieldOf: RuleField? get() = RuleField.from(type)
}

/** Las condiciones de una colección inteligente y si hay que cumplir todas ([matchAll]) o cualquiera. */
@Serializable
data class SmartRules(
    val matchAll: Boolean = true,
    val conditions: List<RuleCondition> = emptyList(),
) {
    /** Las condiciones que se pueden evaluar (las de un dato que esta versión no conoce se ignoran). */
    val valid: List<RuleCondition> get() = conditions.filter { it.fieldOf != null && it.isComplete() }

    fun encode(): String = JSON.encodeToString(serializer(), this)

    companion object {
        private val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = false }

        fun parse(raw: String?): SmartRules =
            raw?.takeIf { it.isNotBlank() }?.let { runCatching { JSON.decodeFromString(serializer(), it) }.getOrNull() } ?: SmartRules()
    }
}

/** La condición tiene lo que necesita para evaluarse (p. ej. al menos un estado elegido, o un mínimo o máximo). */
fun RuleCondition.isComplete(): Boolean = when (fieldOf) {
    RuleField.STATUS, RuleField.FORMAT, RuleField.GENRE, RuleField.PUB, RuleField.RATED, RuleField.STARTED, RuleField.DOWNLOADS ->
        values.isNotEmpty()
    RuleField.RATING, RuleField.PENDING, RuleField.PROGRESS -> min != null || max != null
    RuleField.UP_TO_DATE, RuleField.NO_CHAPTER_DATA -> true
    null -> false
}

// ---- Base de datos ----

/** Ver [CollectionDao.observeCounts]. */
data class CollectionCount(val collectionId: String, val works: Int)

@Dao
interface CollectionDao {
    @Query("SELECT * FROM collections ORDER BY position, createdAt")
    fun observeAll(): Flow<List<CollectionEntity>>

    @Query("SELECT * FROM collections ORDER BY position, createdAt")
    suspend fun all(): List<CollectionEntity>

    @Query("SELECT * FROM collections WHERE id = :id")
    suspend fun get(id: String): CollectionEntity?

    @Query("SELECT * FROM collections WHERE id = :id")
    fun observe(id: String): Flow<CollectionEntity?>

    @Upsert
    suspend fun upsert(entity: CollectionEntity)

    @Query("DELETE FROM collections WHERE id = :id")
    suspend fun delete(id: String)

    @Query("SELECT COALESCE(MAX(position), -1) FROM collections")
    suspend fun maxPosition(): Int

    // Obras de las manuales

    @Query("SELECT * FROM collection_works")
    fun observeAllWorks(): Flow<List<CollectionWorkEntity>>

    @Query("SELECT * FROM collection_works")
    suspend fun allWorks(): List<CollectionWorkEntity>

    @Query("SELECT * FROM collection_works WHERE collectionId = :collectionId ORDER BY position")
    suspend fun worksOf(collectionId: String): List<CollectionWorkEntity>

    @Query("SELECT * FROM collection_works WHERE workId = :workId")
    suspend fun collectionsOf(workId: String): List<CollectionWorkEntity>

    @Query("SELECT * FROM collection_works WHERE workId = :workId")
    fun observeCollectionsOf(workId: String): Flow<List<CollectionWorkEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertWork(entity: CollectionWorkEntity): Long

    @Upsert
    suspend fun upsertWorks(entities: List<CollectionWorkEntity>)

    @Query("DELETE FROM collection_works WHERE collectionId = :collectionId AND workId IN (:workIds)")
    suspend fun removeWorks(collectionId: String, workIds: List<String>)

    @Query("DELETE FROM collection_works WHERE collectionId = :collectionId")
    suspend fun clearWorks(collectionId: String)

    @Query("SELECT COALESCE(MAX(position), -1) FROM collection_works WHERE collectionId = :collectionId")
    suspend fun maxWorkPosition(collectionId: String): Int

    @Query("DELETE FROM collection_works WHERE workId = :workId")
    suspend fun forgetWork(workId: String): Int

    // Exclusiones de las inteligentes

    @Query("SELECT * FROM collection_exclusions")
    fun observeAllExclusions(): Flow<List<CollectionExclusionEntity>>

    @Query("SELECT * FROM collection_exclusions")
    suspend fun allExclusions(): List<CollectionExclusionEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertExclusion(entity: CollectionExclusionEntity): Long

    @Query("DELETE FROM collection_exclusions WHERE collectionId = :collectionId AND workId IN (:workIds)")
    suspend fun removeExclusions(collectionId: String, workIds: List<String>)

    @Query("DELETE FROM collection_exclusions WHERE collectionId = :collectionId")
    suspend fun clearExclusions(collectionId: String)

    @Query("DELETE FROM collection_exclusions WHERE workId = :workId")
    suspend fun forgetExclusions(workId: String): Int

    @Query("SELECT COUNT(*) FROM collection_works WHERE workId = :workId")
    suspend fun countManualOf(workId: String): Int

    @Query("SELECT COUNT(*) FROM collection_exclusions WHERE workId = :workId")
    suspend fun countExclusionsOf(workId: String): Int
}

/**
 * Lo que se puede hacer con las colecciones. Ninguna operación toca nada de las obras fuera de las tablas de
 * colecciones, ni envía nada a MyAnimeList, ni descarga nada.
 */
class CollectionStore(private val db: AppDatabase, private val now: () -> Long = System::currentTimeMillis) {
    private val dao get() = db.collectionDao()

    fun observeAll(): Flow<List<CollectionEntity>> = dao.observeAll()
    fun observe(id: String): Flow<CollectionEntity?> = dao.observe(id)
    fun observeWorks(): Flow<List<CollectionWorkEntity>> = dao.observeAllWorks()
    fun observeExclusions(): Flow<List<CollectionExclusionEntity>> = dao.observeAllExclusions()
    fun observeCollectionsOf(workId: String): Flow<List<CollectionWorkEntity>> = dao.observeCollectionsOf(workId)

    suspend fun get(id: String): CollectionEntity? = dao.get(id)
    suspend fun all(): List<CollectionEntity> = dao.all()

    /** Crea una colección (al final del orden personalizado). Devuelve su id. El nombre es obligatorio. */
    suspend fun create(
        name: String,
        kind: CollectionKind,
        description: String = "",
        icon: String? = null,
        color: Long? = null,
        rules: SmartRules? = null,
    ): String {
        val clean = name.trim()
        require(clean.isNotEmpty()) { "La colección necesita un nombre." }
        val id = CollectionIds.new()
        val t = now()
        db.withTransaction {
            dao.upsert(
                CollectionEntity(
                    id = id,
                    name = clean.take(MAX_NAME),
                    description = description.trim().take(MAX_DESCRIPTION),
                    kind = kind.name,
                    icon = icon,
                    color = color,
                    rules = if (kind == CollectionKind.SMART) (rules ?: SmartRules()).encode() else "",
                    position = dao.maxPosition() + 1,
                    sort = if (kind == CollectionKind.MANUAL) CollectionEntity.CUSTOM_SORT else null,
                    createdAt = t,
                    updatedAt = t,
                ),
            )
        }
        return id
    }

    /** Cambia nombre, descripción, icono, color o reglas (sin crear otra colección ni tocar sus obras). */
    suspend fun edit(
        id: String,
        name: String? = null,
        description: String? = null,
        icon: String? = null,
        color: Long? = null,
        clearIcon: Boolean = false,
        clearColor: Boolean = false,
        rules: SmartRules? = null,
    ) {
        val c = dao.get(id) ?: return
        val clean = name?.trim()
        require(clean == null || clean.isNotEmpty()) { "La colección necesita un nombre." }
        dao.upsert(
            c.copy(
                name = clean?.take(MAX_NAME) ?: c.name,
                description = description?.trim()?.take(MAX_DESCRIPTION) ?: c.description,
                icon = if (clearIcon) null else icon ?: c.icon,
                color = if (clearColor) null else color ?: c.color,
                rules = if (c.kindOf == CollectionKind.SMART && rules != null) rules.encode() else c.rules,
                updatedAt = now(),
            ),
        )
    }

    /** Cómo se ordenan las obras de la colección (se recuerda). */
    suspend fun setSort(id: String, sort: String, ascending: Boolean) {
        val c = dao.get(id) ?: return
        dao.upsert(c.copy(sort = sort, ascending = ascending, updatedAt = now()))
    }

    /**
     * Borra la colección: solo ella, sus obras asociadas y sus exclusiones (las obras siguen en la Biblioteca con
     * todos sus datos). M4 §16.
     */
    suspend fun delete(id: String) = db.withTransaction {
        dao.clearWorks(id)
        dao.clearExclusions(id)
        dao.delete(id)
    }

    /** Orden personalizado de la lista de colecciones: [ids] en ese orden. */
    suspend fun reorder(ids: List<String>) = db.withTransaction {
        val byId = dao.all().associateBy { it.id }
        ids.forEachIndexed { i, id -> byId[id]?.takeIf { it.position != i }?.let { dao.upsert(it.copy(position = i)) } }
    }

    /**
     * Añade obras a una colección manual (al final, sin repetir: una obra que ya está se queda donde estaba).
     * Devuelve cuántas se añadieron. A una inteligente no se añade nada a mano (M4 §22: su contenido lo deciden
     * sus condiciones).
     */
    suspend fun addWorks(collectionId: String, workIds: Collection<String>): Int = db.withTransaction {
        val c = dao.get(collectionId) ?: return@withTransaction 0
        if (c.kindOf != CollectionKind.MANUAL) return@withTransaction 0
        var next = dao.maxWorkPosition(collectionId) + 1
        var added = 0
        val t = now()
        workIds.distinct().forEach { w ->
            if (dao.insertWork(CollectionWorkEntity(collectionId, w, next, t)) != -1L) {
                next++
                added++
            }
        }
        if (added > 0) dao.upsert(c.copy(updatedAt = t))
        added
    }

    suspend fun removeWorks(collectionId: String, workIds: Collection<String>) = db.withTransaction {
        if (workIds.isEmpty()) return@withTransaction
        dao.removeWorks(collectionId, workIds.toList())
        dao.get(collectionId)?.let { dao.upsert(it.copy(updatedAt = now())) }
    }

    /** Pone las colecciones manuales de una obra: está en [ids] y en ninguna otra manual. */
    suspend fun setCollectionsOf(workId: String, ids: Set<String>) = db.withTransaction {
        val current = dao.collectionsOf(workId).map { it.collectionId }.toSet()
        (current - ids).forEach { dao.removeWorks(it, listOf(workId)) }
        (ids - current).forEach { addWorks(it, listOf(workId)) }
    }

    /** Orden personalizado de las obras de una colección manual ([workIds] en ese orden; las demás, detrás). */
    suspend fun reorderWorks(collectionId: String, workIds: List<String>) = db.withTransaction {
        val current = dao.worksOf(collectionId)
        val wanted = workIds.distinct().filter { id -> current.any { it.workId == id } }
        val rest = current.map { it.workId }.filter { it !in wanted }
        val order = (wanted + rest).withIndex().associate { (i, id) -> id to i }
        dao.upsertWorks(current.map { it.copy(position = order.getValue(it.workId)) })
    }

    suspend fun exclude(collectionId: String, workIds: Collection<String>) = db.withTransaction {
        val t = now()
        workIds.distinct().forEach { dao.insertExclusion(CollectionExclusionEntity(collectionId, it, t)) }
    }

    suspend fun restoreExcluded(collectionId: String, workIds: Collection<String>) {
        if (workIds.isNotEmpty()) dao.removeExclusions(collectionId, workIds.toList())
    }

    /** M4 §26: al borrar todos los datos de una obra se quitan también sus asociaciones y exclusiones. */
    suspend fun forgetWork(workId: String): Pair<Int, Int> = db.withTransaction { dao.forgetWork(workId) to dao.forgetExclusions(workId) }

    /** En cuántas colecciones manuales está la obra y de cuántas inteligentes se excluyó (para avisar antes de borrar). */
    suspend fun usage(workId: String): Pair<Int, Int> = dao.countManualOf(workId) to dao.countExclusionsOf(workId)

    // ---- Copias de seguridad (M4 §28) ----

    data class Snapshot(
        val collections: List<CollectionEntity>,
        val works: List<CollectionWorkEntity>,
        val exclusions: List<CollectionExclusionEntity>,
    )

    suspend fun export(): Snapshot = Snapshot(dao.all(), dao.allWorks(), dao.allExclusions())

    /**
     * Restaura colecciones de una copia sin borrar las del móvil: cada colección por su id (gana la que se cambió
     * más tarde), y sus obras y exclusiones se añaden pasando cada obra a su identidad en este móvil ([ids]); las
     * que ya estaban no se repiten, así que restaurar la misma copia varias veces no duplica nada. Las obras que no
     * existen en este móvil no se asocian. Devuelve cuántas colecciones se crearon o actualizaron.
     */
    suspend fun restore(snapshot: Snapshot, ids: Map<String, String>, workExists: suspend (String) -> Boolean): Int = db.withTransaction {
        var changed = 0
        val existing = dao.all().associateBy { it.id }
        var nextPosition = (existing.values.maxOfOrNull { it.position } ?: -1) + 1
        // Solo las que vienen de la copia o en la copia son más recientes reciben sus obras y exclusiones: si la del
        // móvil se cambió después (p. ej. se quitó una obra), la copia no la deshace.
        val fromBackup = HashSet<String>()
        snapshot.collections.forEach { c ->
            val mine = existing[c.id]
            when {
                mine == null -> {
                    dao.upsert(c.copy(position = nextPosition++))
                    fromBackup += c.id
                    changed++
                }
                c.updatedAt > mine.updatedAt -> {
                    dao.upsert(c.copy(position = mine.position))
                    fromBackup += c.id
                    changed++
                }
            }
        }
        val known = dao.all().associateBy { it.id }.filterKeys { it in fromBackup }
        snapshot.works.forEach { w ->
            val c = known[w.collectionId] ?: return@forEach
            if (c.kindOf != CollectionKind.MANUAL) return@forEach
            val workId = ids[w.workId] ?: w.workId
            if (!workExists(workId)) return@forEach
            dao.insertWork(w.copy(workId = workId, position = maxOf(w.position, 0)))
        }
        snapshot.exclusions.forEach { e ->
            if (known[e.collectionId] == null) return@forEach
            val workId = ids[e.workId] ?: e.workId
            if (!workExists(workId)) return@forEach
            dao.insertExclusion(e.copy(workId = workId))
        }
        changed
    }

    companion object {
        const val MAX_NAME = 60
        const val MAX_DESCRIPTION = 300
    }
}

package com.mangamanhwa.app.data.reviews

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import com.mangamanhwa.app.data.local.AppDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

/**
 * Tu reseña de una obra (M3 §19): privada y solo de este móvil y de tus copias; no se envía a ningún sitio.
 * Una por obra, colgada de su identidad de Shiori (no de la fuente). [title] es opcional; [spoiler] la oculta
 * hasta que se pida verla. No hace falta haber terminado la obra.
 */
@Serializable
@Entity(tableName = "work_reviews")
data class WorkReviewEntity(
    @PrimaryKey val workId: String,
    val title: String? = null,
    val text: String,
    val spoiler: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long = createdAt,
)

@Dao
interface ReviewDao {
    @Query("SELECT * FROM work_reviews WHERE workId = :workId")
    fun observe(workId: String): Flow<WorkReviewEntity?>

    @Query("SELECT * FROM work_reviews WHERE workId = :workId")
    suspend fun get(workId: String): WorkReviewEntity?

    @Query("SELECT * FROM work_reviews")
    suspend fun all(): List<WorkReviewEntity>

    @Query("SELECT workId FROM work_reviews")
    fun observeIds(): Flow<List<String>>

    @Upsert
    suspend fun upsert(entity: WorkReviewEntity)

    @Upsert
    suspend fun upsertAll(entities: List<WorkReviewEntity>)

    @Query("DELETE FROM work_reviews WHERE workId = :workId")
    suspend fun delete(workId: String): Int
}

/** Reseñas: todo local, sin cuentas ni red. Borrar una no toca ninguna otra obra ni ningún otro dato. */
class ReviewStore(private val db: AppDatabase, private val clock: () -> Long = System::currentTimeMillis) {
    private val dao get() = db.reviewDao()

    fun observe(workId: String): Flow<WorkReviewEntity?> = dao.observe(workId)

    suspend fun get(workId: String): WorkReviewEntity? = dao.get(workId)

    /**
     * Crea o cambia la reseña. El texto es obligatorio (sin texto no hay reseña: para quitarla, [delete]); el
     * título vacío se guarda como «sin título». Conserva la fecha de creación y cambia la de edición solo si
     * cambió algo. Devuelve false si no había texto.
     */
    suspend fun save(workId: String, title: String?, text: String, spoiler: Boolean): Boolean {
        val body = text.trim()
        if (body.isEmpty()) return false
        val heading = title?.trim()?.takeIf { it.isNotEmpty() }
        val now = clock()
        val current = dao.get(workId)
        if (current != null && current.title == heading && current.text == body && current.spoiler == spoiler) return true
        dao.upsert(
            current?.copy(title = heading, text = body, spoiler = spoiler, updatedAt = now)
                ?: WorkReviewEntity(workId, heading, body, spoiler, createdAt = now),
        )
        return true
    }

    suspend fun delete(workId: String): Boolean = dao.delete(workId) > 0

    suspend fun all(): List<WorkReviewEntity> = dao.all()

    /**
     * Restaura las reseñas de una copia, con la obra de cada una ya relacionada con la de este móvil ([workOf]).
     * Se añaden las que falten y, de las que ya están, gana la editada más tarde. Ninguna se borra. Devuelve
     * cuántas se añadieron o actualizaron.
     */
    suspend fun restore(reviews: List<WorkReviewEntity>, workOf: (String) -> String): Int {
        val current = dao.all().associateBy { it.workId }
        val newer = reviews
            .filter { it.text.isNotBlank() }
            .map { it.copy(workId = workOf(it.workId)) }
            .groupBy { it.workId }.values.map { same -> same.maxBy { it.updatedAt } }
            .filter { r -> current[r.workId].let { it == null || r.updatedAt > it.updatedAt } }
        dao.upsertAll(newer)
        return newer.size
    }
}

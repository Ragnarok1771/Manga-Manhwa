package com.mangamanhwa.app.data.update

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.serialization.Serializable

/**
 * Un capítulo nuevo detectado de una obra de la biblioteca (auditoría v1.0.74 §3), venga de donde
 * venga la detección (la revisión periódica, la manual o abrir la ficha). Uno por obra y capítulo de
 * la historia ([chapterKey]: las partes de un capítulo partido y otras traducciones son el mismo).
 * Estados: PENDING (detectado, sin avisar), DELIVERED (avisado), SEEN (el usuario ya lo vio en la
 * ficha: no hace falta avisar), SKIPPED (avisos desactivados o sin permiso).
 */
@Serializable
@Entity(
    tableName = "publication_events",
    indices = [Index("workId"), Index("state")],
)
data class PublicationEventEntity(
    /** "workId|chapterKey". */
    @PrimaryKey val id: String,
    val workId: String,
    val title: String,
    val chapterKey: String,
    val chapterNumber: Double?,
    val publishedAt: Long?,
    val detectedAt: Long,
    /** PERIODIC, MANUAL o DETAIL. */
    val via: String,
    val state: String,
    val deliveredAt: Long?,
    /** Por qué no se avisó (avisos desactivados, sin permiso, obra no seguida, lo estabas leyendo...). */
    val note: String? = null,
    /** Se encontró primero en otra fuente vinculada (su nombre); null = en la fuente activa. */
    val foundIn: String? = null,
)

@Dao
interface PublicationEventDao {
    @Query("SELECT * FROM publication_events WHERE id IN (:ids)")
    suspend fun byIds(ids: List<String>): List<PublicationEventEntity>

    @Query("SELECT * FROM publication_events WHERE state = :state ORDER BY detectedAt")
    suspend fun inState(state: String): List<PublicationEventEntity>

    @Query("SELECT * FROM publication_events WHERE workId = :workId AND state IN (:states) ORDER BY chapterNumber")
    suspend fun ofWork(workId: String, states: List<String>): List<PublicationEventEntity>

    @Query("SELECT * FROM publication_events ORDER BY detectedAt DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<PublicationEventEntity>

    @Upsert
    suspend fun upsertAll(events: List<PublicationEventEntity>)

    @Query("UPDATE publication_events SET state = :state WHERE workId = :workId AND state IN (:from)")
    suspend fun setStateForWork(workId: String, from: List<String>, state: String): Int

    @Query("UPDATE publication_events SET state = :state, note = :note WHERE workId = :workId AND chapterNumber = :number AND state IN (:from)")
    suspend fun setStateForNumber(workId: String, number: Double, from: List<String>, state: String, note: String?): Int

    @Query("UPDATE publication_events SET state = :state, deliveredAt = :at, note = :note WHERE id IN (:ids)")
    suspend fun setState(ids: List<String>, state: String, at: Long?, note: String? = null)

    @Query("SELECT * FROM publication_events WHERE workId = :workId ORDER BY detectedAt DESC LIMIT :limit")
    suspend fun latestOf(workId: String, limit: Int): List<PublicationEventEntity>

    @Query("SELECT * FROM publication_events")
    suspend fun all(): List<PublicationEventEntity>

    /** Limpieza de los ya resueltos y antiguos (no toca los pendientes). */
    @Query("DELETE FROM publication_events WHERE state != 'PENDING' AND detectedAt < :before")
    suspend fun pruneResolved(before: Long): Int
}

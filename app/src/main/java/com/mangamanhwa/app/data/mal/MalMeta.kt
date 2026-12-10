package com.mangamanhwa.app.data.mal

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert

/**
 * Metadatos de una obra en MyAnimeList (auditoría v1.0.74 §4), guardados para no repetir peticiones:
 * tipo, títulos alternativos, autores, géneros, clasificación (nsfw), capítulos, estado de
 * publicación y cuándo se pidieron. Listas separadas por "|". No cambian el recuento de capítulos en
 * español de cada fuente: solo informan.
 */
@Entity(tableName = "mal_meta")
data class MalMetaEntity(
    @PrimaryKey val malId: Int,
    val title: String,
    val altTitles: String,
    val mediaType: String?,
    val genres: String,
    /** white, gray o black (como lo da MyAnimeList). */
    val nsfw: String?,
    val authors: String,
    val numChapters: Int,
    /** finished, currently_publishing, on_hiatus, discontinued, not_yet_published. */
    val status: String?,
    val fetchedAt: Long,
) {
    val genreList: List<String> get() = genres.split('|').filter { it.isNotBlank() }
    val altTitleList: List<String> get() = altTitles.split('|').filter { it.isNotBlank() }
    val authorList: List<String> get() = authors.split('|').filter { it.isNotBlank() }
}

@Dao
interface MalMetaDao {
    @Query("SELECT * FROM mal_meta WHERE malId = :malId")
    suspend fun get(malId: Int): MalMetaEntity?

    @Query("SELECT * FROM mal_meta WHERE malId IN (:ids)")
    suspend fun of(ids: List<Int>): List<MalMetaEntity>

    @Upsert
    suspend fun upsert(entity: MalMetaEntity)
}

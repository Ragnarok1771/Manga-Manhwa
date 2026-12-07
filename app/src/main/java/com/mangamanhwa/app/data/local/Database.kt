package com.mangamanhwa.app.data.local

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** Obra guardada en la biblioteca con su estado (Leyendo, Terminado, ...). */
@Entity(tableName = "library")
data class LibraryEntity(
    @PrimaryKey val mangaId: String,
    val title: String,
    val coverUrl: String?,
    val originalLanguage: String?,
    val status: String,
    val addedAt: Long,
    val updatedAt: Long,
)

/** Progreso de lectura de cada capítulo: última página vista y si se terminó. */
@Entity(tableName = "chapter_progress", indices = [Index("mangaId")])
data class ChapterProgressEntity(
    @PrimaryKey val chapterId: String,
    val mangaId: String,
    val chapterNumber: String?,
    val lastPage: Int,
    val totalPages: Int,
    val completed: Boolean,
    val updatedAt: Long,
)

@Dao
interface LibraryDao {
    @Query("SELECT * FROM library ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<LibraryEntity>>

    @Query("SELECT * FROM library WHERE mangaId = :mangaId")
    fun observe(mangaId: String): Flow<LibraryEntity?>

    @Query("SELECT * FROM library WHERE mangaId = :mangaId")
    suspend fun get(mangaId: String): LibraryEntity?

    @Upsert
    suspend fun upsert(entity: LibraryEntity)

    @Query("UPDATE library SET updatedAt = :time WHERE mangaId = :mangaId")
    suspend fun touch(mangaId: String, time: Long)

    @Query("DELETE FROM library WHERE mangaId = :mangaId")
    suspend fun delete(mangaId: String)
}

@Dao
interface ProgressDao {
    @Query("SELECT * FROM chapter_progress WHERE mangaId = :mangaId")
    fun observeForManga(mangaId: String): Flow<List<ChapterProgressEntity>>

    @Query("SELECT * FROM chapter_progress WHERE chapterId = :chapterId")
    suspend fun get(chapterId: String): ChapterProgressEntity?

    @Upsert
    suspend fun upsert(entity: ChapterProgressEntity)

    @Upsert
    suspend fun upsertAll(entities: List<ChapterProgressEntity>)

    @Query("DELETE FROM chapter_progress WHERE chapterId IN (:chapterIds)")
    suspend fun deleteAll(chapterIds: List<String>)
}

@Database(
    entities = [LibraryEntity::class, ChapterProgressEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun libraryDao(): LibraryDao
    abstract fun progressDao(): ProgressDao
}

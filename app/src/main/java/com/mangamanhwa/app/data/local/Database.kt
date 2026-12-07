package com.mangamanhwa.app.data.local

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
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
    /** Último capítulo (número) que el usuario ya ha visto en la lista. */
    val knownChapter: Double? = null,
    /** Último capítulo en español publicado según la última revisión. */
    val latestChapter: Double? = null,
    /** Capítulos nuevos desde la última vez que se abrió la obra (etiqueta "NUEVO"). */
    @ColumnInfo(defaultValue = "0") val newCount: Int = 0,
    /** Día estimado de actualización (1 = lunes … 7 = domingo) o null si no hay día fijo. */
    val updateDay: Int? = null,
    /** Ritmo estimado: WEEKLY, BIWEEKLY, IRREGULAR, INACTIVE o null si aún no se ha revisado. */
    val updatePattern: String? = null,
    /** Fecha (epoch ms) del capítulo más reciente en español. */
    val lastChapterAt: Long? = null,
    @ColumnInfo(defaultValue = "0") val lastCheckedAt: Long = 0,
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

/** Caché de cuántos capítulos en español se pueden leer de cada obra (ver Readability). */
@Entity(tableName = "readability")
data class ReadabilityEntity(
    @PrimaryKey val mangaId: String,
    val chapters: Int,
    val firstChapter: Double?,
    val lastChapter: Double?,
    val checkedAt: Long,
)

@Dao
interface ReadabilityDao {
    @Query("SELECT * FROM readability WHERE mangaId IN (:ids)")
    suspend fun get(ids: List<String>): List<ReadabilityEntity>

    @Upsert
    suspend fun upsertAll(entities: List<ReadabilityEntity>)
}

@Dao
interface LibraryDao {
    @Query("SELECT * FROM library ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<LibraryEntity>>

    @Query("SELECT * FROM library")
    suspend fun getAll(): List<LibraryEntity>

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

    /** Al abrir la obra, los capítulos nuevos pasan a "vistos" y desaparece la etiqueta. */
    @Query("UPDATE library SET knownChapter = latestChapter, newCount = 0 WHERE mangaId = :mangaId")
    suspend fun markSeen(mangaId: String)

    /** Igual que [markSeen], pero con el último capítulo que se acaba de ver en la lista. */
    @Query(
        "UPDATE library SET latestChapter = MAX(COALESCE(latestChapter, :number), :number), " +
            "knownChapter = MAX(COALESCE(latestChapter, :number), :number), newCount = 0 WHERE mangaId = :mangaId",
    )
    suspend fun markSeenUpTo(mangaId: String, number: Double)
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

    /** El último capítulo leído de cada obra, de la lectura más reciente a la más antigua. */
    @Query(
        "SELECT * FROM chapter_progress p WHERE updatedAt = " +
            "(SELECT MAX(updatedAt) FROM chapter_progress q WHERE q.mangaId = p.mangaId) " +
            "ORDER BY updatedAt DESC LIMIT :limit",
    )
    fun observeLastRead(limit: Int): Flow<List<ChapterProgressEntity>>

    @Query("DELETE FROM chapter_progress WHERE chapterId IN (:chapterIds)")
    suspend fun deleteAll(chapterIds: List<String>)
}

@Database(
    entities = [LibraryEntity::class, ChapterProgressEntity::class, ReadabilityEntity::class],
    version = 3,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun libraryDao(): LibraryDao
    abstract fun progressDao(): ProgressDao
    abstract fun readabilityDao(): ReadabilityDao

    companion object {
        /** v2: datos para la etiqueta "NUEVO" y el calendario de actualizaciones. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                listOf(
                    "knownChapter REAL",
                    "latestChapter REAL",
                    "newCount INTEGER NOT NULL DEFAULT 0",
                    "updateDay INTEGER",
                    "updatePattern TEXT",
                    "lastChapterAt INTEGER",
                    "lastCheckedAt INTEGER NOT NULL DEFAULT 0",
                ).forEach { db.execSQL("ALTER TABLE library ADD COLUMN $it") }
            }
        }

        /** v3: caché de capítulos legibles por obra. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `readability` (`mangaId` TEXT NOT NULL, `chapters` INTEGER NOT NULL, " +
                        "`firstChapter` REAL, `lastChapter` REAL, `checkedAt` INTEGER NOT NULL, PRIMARY KEY(`mangaId`))",
                )
            }
        }
    }
}

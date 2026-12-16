package com.mangamanhwa.app.data.local

import kotlinx.serialization.Serializable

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

/**
 * Obra guardada en la biblioteca con su estado (Leyendo, Completado, ...). [mangaId] es la identidad
 * de Shiori ("w:<uuid>", ver WorkIds); [sourceId], la fuente con la que se lee ahora (null = sin fuente).
 */
@Serializable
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
    /** Capítulos sin ver en la lista desde la última vez que se abrió la obra (la etiqueta es [newMarkAt]). */
    @ColumnInfo(defaultValue = "0") val newCount: Int = 0,
    /** Día estimado de actualización (1 = lunes … 7 = domingo) o null si no hay día fijo. */
    val updateDay: Int? = null,
    /** Ritmo estimado: WEEKLY, BIWEEKLY, IRREGULAR, INACTIVE o null si aún no se ha revisado. */
    val updatePattern: String? = null,
    /** Fecha (epoch ms) del capítulo más reciente en español. */
    val lastChapterAt: Long? = null,
    @ColumnInfo(defaultValue = "0") val lastCheckedAt: Long = 0,
    /** Géneros separados por "|" (para las estadísticas). */
    @ColumnInfo(defaultValue = "") val genres: String = "",
    /** Fuente de lectura activa (identificador de la obra en MangaDex o en una extensión); null = sin fuente. */
    val sourceId: String? = null,
    /**
     * Etiqueta "NUEVO" (v15, ver NewLabel): cuándo salieron los capítulos nuevos (fecha de publicación
     * fiable o primera detección) y cuántos. Dura hasta la medianoche local; abrir la ficha no la quita.
     */
    val newMarkAt: Long? = null,
    @ColumnInfo(defaultValue = "0") val newMarkCount: Int = 0,
) {
    val genreList: List<String> get() = genres.split('|').filter { it.isNotBlank() }
}

/**
 * Historial: cada capítulo abierto, con la última vez que se leyó. Guarda título y portada para que
 * funcione sin internet y aunque la obra se quite de la biblioteca.
 */
@Serializable
@Entity(tableName = "history", indices = [Index("mangaId"), Index("readAt")])
data class HistoryEntity(
    @PrimaryKey val chapterId: String,
    val mangaId: String,
    val title: String,
    val coverUrl: String?,
    val originalLanguage: String?,
    val chapterNumber: String?,
    val lastPage: Int,
    val totalPages: Int,
    val readAt: Long,
    /** La obra en la fuente de ese capítulo ([mangaId] es la identidad de Shiori). */
    val sourceId: String? = null,
)

/** Capítulo terminado y cuándo (la primera vez): para el mapa de actividad. */
@Serializable
@Entity(tableName = "chapter_reads", indices = [Index("readAt")])
data class ChapterReadEntity(
    @PrimaryKey val chapterId: String,
    val mangaId: String,
    val readAt: Long,
    val sourceId: String? = null,
)

/** Tiempo de lectura por día (día = días desde 1970 en la zona horaria local). */
@Serializable
@Entity(tableName = "reading_time")
data class ReadingTimeEntity(
    @PrimaryKey val day: Long,
    val millis: Long,
)

/** Progreso de lectura de cada capítulo: última página vista y si se terminó. */
@Serializable
@Entity(tableName = "chapter_progress", indices = [Index("mangaId")])
data class ChapterProgressEntity(
    @PrimaryKey val chapterId: String,
    val mangaId: String,
    val chapterNumber: String?,
    val lastPage: Int,
    val totalPages: Int,
    val completed: Boolean,
    val updatedAt: Long,
    /** La obra en la fuente de ese capítulo ([mangaId] es la identidad de Shiori). */
    val sourceId: String? = null,
    /**
     * Posición dentro de la página [lastPage] en milésimas de su alto (lectura vertical: una página de
     * manhwa puede medir varias pantallas). 0 = el principio de la página.
     */
    @androidx.room.ColumnInfo(defaultValue = "0") val pageOffset: Int = 0,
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
interface HistoryDao {
    @Query("SELECT * FROM history ORDER BY readAt DESC LIMIT :limit")
    fun observe(limit: Int = 1000): Flow<List<HistoryEntity>>

    @Upsert
    suspend fun upsert(entity: HistoryEntity)

    @Query("SELECT * FROM history WHERE chapterId = :chapterId")
    suspend fun get(chapterId: String): HistoryEntity?

    @Query("DELETE FROM history WHERE chapterId = :chapterId")
    suspend fun delete(chapterId: String)

    @Query("DELETE FROM history WHERE mangaId = :mangaId")
    suspend fun deleteForManga(mangaId: String)

    @Query("SELECT COUNT(*) FROM history WHERE mangaId = :mangaId")
    suspend fun countForManga(mangaId: String): Int

    @Query("DELETE FROM history")
    suspend fun clear()

    @Query("SELECT * FROM history")
    suspend fun getAll(): List<HistoryEntity>
}

@Dao
interface StatsDao {
    @Query("SELECT readAt FROM chapter_reads")
    fun observeReadTimes(): Flow<List<Long>>

    @Query("SELECT * FROM chapter_reads")
    suspend fun getAllReads(): List<ChapterReadEntity>

    @Query("SELECT COUNT(*) FROM chapter_reads WHERE mangaId = :mangaId")
    suspend fun countReadsFor(mangaId: String): Int

    @Query("DELETE FROM chapter_reads WHERE mangaId = :mangaId")
    suspend fun deleteReadsFor(mangaId: String): Int

    @Query("SELECT * FROM reading_time")
    suspend fun getAllReadingTime(): List<ReadingTimeEntity>

    @Upsert
    suspend fun upsertDay(entity: ReadingTimeEntity)

    @Query("SELECT * FROM chapter_reads WHERE chapterId = :chapterId")
    suspend fun getRead(chapterId: String): ChapterReadEntity?

    @Upsert
    suspend fun upsertRead(entity: ChapterReadEntity)

    @Query("SELECT * FROM reading_time")
    fun observeReadingTime(): Flow<List<ReadingTimeEntity>>

    @Query("INSERT OR IGNORE INTO reading_time (day, millis) VALUES (:day, 0)")
    suspend fun ensureDay(day: Long)

    @Query("UPDATE reading_time SET millis = millis + :millis WHERE day = :day")
    suspend fun addToDay(day: Long, millis: Long)

    @Query("DELETE FROM chapter_reads WHERE chapterId IN (:chapterIds)")
    suspend fun deleteReads(chapterIds: List<String>)

    @Query("SELECT COUNT(*) FROM chapter_progress WHERE completed = 1")
    fun observeCompletedChapters(): Flow<Int>
}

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

    @Query("DELETE FROM library WHERE mangaId IN (:mangaIds)")
    suspend fun deleteAll(mangaIds: List<String>)

    @Query("UPDATE library SET status = :status, updatedAt = :time WHERE mangaId IN (:mangaIds)")
    suspend fun setStatus(mangaIds: List<String>, status: String, time: Long)

    @Query("UPDATE library SET genres = :genres WHERE mangaId = :mangaId")
    suspend fun setGenres(mangaId: String, genres: String)

    @Query("UPDATE library SET originalLanguage = :language WHERE mangaId = :mangaId")
    suspend fun setOrigin(mangaId: String, language: String)

    /** Obras de extensiones marcadas como manga: se vuelven a comprobar (ver repairGuessedOrigins). */
    @Query("UPDATE library SET originalLanguage = NULL WHERE sourceId LIKE 'ext:%' AND originalLanguage = 'ja'")
    suspend fun forgetJapaneseExtOrigins(): Int

    @Query("UPDATE library SET newMarkAt = :at, newMarkCount = :count WHERE mangaId = :mangaId")
    suspend fun setNewMark(mangaId: String, at: Long?, count: Int)

    /** Al abrir la obra, los capítulos nuevos pasan a "vistos" (la etiqueta "NUEVO" sigue hasta medianoche). */
    @Query("UPDATE library SET knownChapter = latestChapter, newCount = 0 WHERE mangaId = :mangaId")
    suspend fun markSeen(mangaId: String)

    /** Igual que [markSeen], pero con el último capítulo que se acaba de ver en la lista. */
    @Query(
        "UPDATE library SET latestChapter = MAX(COALESCE(latestChapter, :number), :number), " +
            "knownChapter = MAX(COALESCE(latestChapter, :number), :number), newCount = 0 WHERE mangaId = :mangaId",
    )
    suspend fun markSeenUpTo(mangaId: String, number: Double)
}

/** Un capítulo terminado: de qué obra y qué número tiene (texto, como lo da la fuente). */
data class CompletedNumber(val mangaId: String, val chapterNumber: String?)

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

    @Query("SELECT * FROM chapter_progress WHERE mangaId = :mangaId")
    suspend fun forManga(mangaId: String): List<ChapterProgressEntity>

    @Query("DELETE FROM chapter_progress WHERE mangaId = :mangaId")
    suspend fun deleteForManga(mangaId: String): Int

    @Query("SELECT * FROM chapter_progress WHERE mangaId = :mangaId AND completed = 1")
    suspend fun completedFor(mangaId: String): List<ChapterProgressEntity>

    /** M3: el número de cada capítulo terminado, de todas las obras a la vez (no una consulta por tarjeta). */
    @Query("SELECT mangaId, chapterNumber FROM chapter_progress WHERE completed = 1")
    fun observeCompletedNumbers(): Flow<List<CompletedNumber>>

    /** M3 §11: capítulos del historial que constan como terminados (el registro real, no la última página vista). */
    @Query("SELECT h.chapterId FROM history h JOIN chapter_progress p ON p.chapterId = h.chapterId WHERE p.completed = 1")
    fun observeCompletedInHistory(): Flow<List<String>>

    @Query("SELECT * FROM chapter_progress")
    suspend fun getAllProgress(): List<ChapterProgressEntity>

    /** Último capítulo leído de cada obra (para "Cap. X · Pág. Y" en la biblioteca). */
    @Query(
        "SELECT * FROM chapter_progress p WHERE updatedAt = " +
            "(SELECT MAX(updatedAt) FROM chapter_progress q WHERE q.mangaId = p.mangaId)",
    )
    fun observeLatestPerManga(): Flow<List<ChapterProgressEntity>>
}

/**
 * Versión de la base de datos. Una sola constante para Room y para la copia previa a cada migración
 * ([PreMigrationCopy]): hasta M4 la copia usaba un número propio que se quedó en 21, así que las migraciones de
 * M2 y M3 (22 a 25) se hicieron sin copia previa (siguieron protegidas por su transacción).
 */
const val DATABASE_VERSION = 26

@Database(
    entities = [
        LibraryEntity::class,
        ChapterProgressEntity::class,
        ReadabilityEntity::class,
        HistoryEntity::class,
        ChapterReadEntity::class,
        ReadingTimeEntity::class,
        com.mangamanhwa.app.data.download.DownloadEntity::class,
        com.mangamanhwa.app.data.mal.MalLinkEntity::class,
        com.mangamanhwa.app.data.extensions.ExtMetaEntity::class,
        com.mangamanhwa.app.data.works.WorkEntity::class,
        com.mangamanhwa.app.data.works.WorkRefEntity::class,
        com.mangamanhwa.app.data.works.WorkTitleEntity::class,
        com.mangamanhwa.app.data.works.SourceCheckEntity::class,
        com.mangamanhwa.app.data.FormatOverrideEntity::class,
        com.mangamanhwa.app.data.works.ProviderCoverageEntity::class,
        com.mangamanhwa.app.data.works.RefMetaEntity::class,
        com.mangamanhwa.app.data.mal.MalMetaEntity::class,
        com.mangamanhwa.app.data.update.PublicationEventEntity::class,
        com.mangamanhwa.app.data.download.AutoDownloadEntity::class,
        com.mangamanhwa.app.data.download.DownloadExclusionEntity::class,
        com.mangamanhwa.app.data.calendar.WorkTrackingEntity::class,
        com.mangamanhwa.app.data.calendar.ReleaseEntity::class,
        com.mangamanhwa.app.data.meta.ExternalMetaEntity::class,
        com.mangamanhwa.app.data.calendar.DateSourceEntity::class,
        com.mangamanhwa.app.data.bookmarks.BookmarkEntity::class,
        com.mangamanhwa.app.data.bookmarks.ChapterNoteEntity::class,
        com.mangamanhwa.app.data.ratings.WorkRatingEntity::class,
        com.mangamanhwa.app.data.reviews.WorkReviewEntity::class,
        com.mangamanhwa.app.data.covers.WorkCoverEntity::class,
        com.mangamanhwa.app.data.collections.CollectionEntity::class,
        com.mangamanhwa.app.data.collections.CollectionWorkEntity::class,
        com.mangamanhwa.app.data.collections.CollectionExclusionEntity::class,
    ],
    version = DATABASE_VERSION,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun libraryDao(): LibraryDao
    abstract fun progressDao(): ProgressDao
    abstract fun readabilityDao(): ReadabilityDao
    abstract fun historyDao(): HistoryDao
    abstract fun statsDao(): StatsDao
    abstract fun downloadDao(): com.mangamanhwa.app.data.download.DownloadDao
    abstract fun malLinkDao(): com.mangamanhwa.app.data.mal.MalLinkDao
    abstract fun extMetaDao(): com.mangamanhwa.app.data.extensions.ExtMetaDao
    abstract fun workDao(): com.mangamanhwa.app.data.works.WorkDao
    abstract fun workTitleDao(): com.mangamanhwa.app.data.works.WorkTitleDao
    abstract fun sourceCheckDao(): com.mangamanhwa.app.data.works.SourceCheckDao
    abstract fun formatDao(): com.mangamanhwa.app.data.FormatDao
    abstract fun providerCoverageDao(): com.mangamanhwa.app.data.works.ProviderCoverageDao
    abstract fun refMetaDao(): com.mangamanhwa.app.data.works.RefMetaDao
    abstract fun malMetaDao(): com.mangamanhwa.app.data.mal.MalMetaDao
    abstract fun publicationEventDao(): com.mangamanhwa.app.data.update.PublicationEventDao
    abstract fun autoDownloadDao(): com.mangamanhwa.app.data.download.AutoDownloadDao
    abstract fun trackingDao(): com.mangamanhwa.app.data.calendar.TrackingDao
    abstract fun externalMetaDao(): com.mangamanhwa.app.data.meta.ExternalMetaDao
    abstract fun dateSourceDao(): com.mangamanhwa.app.data.calendar.DateSourceDao
    abstract fun bookmarkDao(): com.mangamanhwa.app.data.bookmarks.BookmarkDao
    abstract fun ratingDao(): com.mangamanhwa.app.data.ratings.RatingDao
    abstract fun reviewDao(): com.mangamanhwa.app.data.reviews.ReviewDao
    abstract fun coverDao(): com.mangamanhwa.app.data.covers.CoverDao
    abstract fun collectionDao(): com.mangamanhwa.app.data.collections.CollectionDao

    companion object {
        /** Todas las migraciones, de la v1 a la actual (la app y la recuperación de copias protegidas). */
        val ALL_MIGRATIONS: Array<Migration> by lazy {
            arrayOf(
                MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7,
                MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13,
                MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18,
                MIGRATION_18_19, MIGRATION_19_20, MIGRATION_20_21, MIGRATION_21_22,
                MIGRATION_22_23, MIGRATION_23_24, MIGRATION_24_25, MIGRATION_25_26,
            )
        }

        /**
         * v26 (solo añade; M4): no cambia ni borra ningún dato que ya hubiera.
         * - `work_covers`: de dónde sale la portada de cada obra, si la elegiste tú y qué direcciones no sirven
         *   (M4 §3–6). Empieza vacía: las portadas de la Biblioteca siguen como estaban.
         * - `mal_meta.picture` / `pictureChecked`: la portada pública de MyAnimeList (vacías hasta que se pidan).
         * - `collections`, `collection_works`, `collection_exclusions`: las colecciones manuales e inteligentes, sus
         *   obras (por la identidad permanente) y las obras excluidas de las inteligentes (M4 §12–28). Vacías.
         */
        val MIGRATION_25_26 = object : Migration(25, 26) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `work_covers` (`workId` TEXT NOT NULL, `url` TEXT, `origin` TEXT NOT NULL, " +
                        "`originRef` TEXT, `manual` INTEGER NOT NULL DEFAULT 0, `updatedAt` INTEGER NOT NULL, `failed` TEXT NOT NULL, " +
                        "`checkedAt` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`workId`))",
                )
                addColumnIfMissing(db, "mal_meta", "picture", "TEXT")
                addColumnIfMissing(db, "mal_meta", "pictureChecked", "INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `collections` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `description` TEXT NOT NULL, " +
                        "`kind` TEXT NOT NULL, `icon` TEXT, `color` INTEGER, `rules` TEXT NOT NULL, `position` INTEGER NOT NULL, " +
                        "`sort` TEXT, `ascending` INTEGER, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `collection_works` (`collectionId` TEXT NOT NULL, `workId` TEXT NOT NULL, " +
                        "`position` INTEGER NOT NULL, `addedAt` INTEGER NOT NULL, PRIMARY KEY(`collectionId`, `workId`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_collection_works_workId` ON `collection_works` (`workId`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `collection_exclusions` (`collectionId` TEXT NOT NULL, `workId` TEXT NOT NULL, " +
                        "`excludedAt` INTEGER NOT NULL, PRIMARY KEY(`collectionId`, `workId`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_collection_exclusions_workId` ON `collection_exclusions` (`workId`)")
            }
        }

        /**
         * v25 (solo añade; M3 §19 y §21): la tabla de reseñas y dos marcas en los vínculos con MyAnimeList, las dos
         * a 0 para todo lo que ya había (nada cambia de comportamiento):
         * - `keptOut`: la quitaste de Shiori a propósito y sigue en tu lista de MyAnimeList; «Importar mi lista» no
         *   la vuelve a traer (hasta que la añadas tú).
         * - `offList`: la quitaste de tu lista de MyAnimeList desde Shiori; la sincronización no la vuelve a
         *   añadir allí sola (hasta que la añadas tú, aquí o en MyAnimeList).
         */
        val MIGRATION_24_25 = object : Migration(24, 25) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `work_reviews` (`workId` TEXT NOT NULL, `title` TEXT, `text` TEXT NOT NULL, " +
                        "`spoiler` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`workId`))",
                )
                addColumnIfMissing(db, "mal_links", "keptOut", "INTEGER NOT NULL DEFAULT 0")
                addColumnIfMissing(db, "mal_links", "offList", "INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** Añade una columna solo si no está (repetir la migración no falla ni cambia nada). */
        private fun addColumnIfMissing(db: SupportSQLiteDatabase, table: String, column: String, definition: String) {
            val present = db.query("PRAGMA table_info(`$table`)").use { c ->
                val name = c.getColumnIndex("name")
                generateSequence { if (c.moveToNext()) c.getString(name) else null }.any { it == column }
            }
            if (!present) db.execSQL("ALTER TABLE `$table` ADD COLUMN `$column` $definition")
        }

        /**
         * v24 (solo añade una tabla; M3 §14–18): valoraciones propias de cada obra (rápida y avanzada, con los pesos
         * usados y cuál es la principal). No cambia ningún dato.
         */
        val MIGRATION_23_24 = object : Migration(23, 24) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `work_ratings` (`workId` TEXT NOT NULL, `quick` REAL, `quickAt` INTEGER, " +
                        "`scores` TEXT, `weights` TEXT, `advancedAt` INTEGER, `primary` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL, PRIMARY KEY(`workId`))",
                )
            }
        }

        /**
         * v23 (solo añade dos tablas; M2 §13-14): marcadores y notas de capítulo. No cambia ningún dato.
         */
        val MIGRATION_22_23 = object : Migration(22, 23) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `bookmarks` (`id` TEXT NOT NULL, `workId` TEXT NOT NULL, `sourceId` TEXT NOT NULL, " +
                        "`chapterId` TEXT NOT NULL, `chapterNumber` TEXT, `chapterTitle` TEXT, `page` INTEGER NOT NULL, " +
                        "`totalPages` INTEGER NOT NULL, `pageOffset` INTEGER NOT NULL, `note` TEXT, `createdAt` INTEGER NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_bookmarks_workId` ON `bookmarks` (`workId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_bookmarks_chapterId` ON `bookmarks` (`chapterId`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `chapter_notes` (`chapterId` TEXT NOT NULL, `workId` TEXT NOT NULL, `sourceId` TEXT NOT NULL, " +
                        "`chapterNumber` TEXT, `chapterTitle` TEXT, `text` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL, PRIMARY KEY(`chapterId`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_chapter_notes_workId` ON `chapter_notes` (`workId`)")
            }
        }

        /**
         * v22 (solo añade columnas; M2 §4-5): en cada descarga, el motivo del último fallo, el código HTTP,
         * las páginas que faltaban, los reintentos automáticos hechos, cuándo toca el siguiente y cuándo fue el
         * último intento fallido. Las filas
         * existentes quedan sin motivo y sin reintentos automáticos (como hasta ahora). No cambia ningún dato.
         */
        val MIGRATION_21_22 = object : Migration(21, 22) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE downloads ADD COLUMN `errorKind` TEXT")
                db.execSQL("ALTER TABLE downloads ADD COLUMN `errorCode` INTEGER")
                db.execSQL("ALTER TABLE downloads ADD COLUMN `failedPages` TEXT")
                db.execSQL("ALTER TABLE downloads ADD COLUMN `retries` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE downloads ADD COLUMN `nextRetryAt` INTEGER")
                db.execSQL("ALTER TABLE downloads ADD COLUMN `lastAttemptAt` INTEGER")
            }
        }

        /**
         * v21 (solo añade una columna; cierre de M1.2): la modalidad de descarga automática elegida para
         * cada obra (null = la general de Ajustes, como hasta ahora). No cambia ningún dato.
         */
        val MIGRATION_20_21 = object : Migration(20, 21) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE auto_downloads ADD COLUMN `mode` TEXT")
            }
        }

        /**
         * v20 (solo añade; revisión de la v1.0.89): la precisión de cada fecha del historial de publicaciones
         * y su día civil (las fechas sin hora conservan su día en cualquier zona); en el seguimiento, cuándo
         * se revisaron las fechas con el modelo nuevo, el estado y los reintentos de la importación del
         * historial y la última búsqueda ampliada; y lo consultado en cada fuente para buscar fechas. Las
         * fechas guardadas no se cambian aquí: se vuelven a leer de la fuente en la revisión prioritaria.
         */
        val MIGRATION_19_20 = object : Migration(19, 20) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE release_history ADD COLUMN `datePrecision` TEXT")
                db.execSQL("ALTER TABLE release_history ADD COLUMN `publishedDate` INTEGER")
                db.execSQL("ALTER TABLE work_tracking ADD COLUMN `datesReviewedAt` INTEGER")
                db.execSQL("ALTER TABLE work_tracking ADD COLUMN `historyStatus` TEXT")
                db.execSQL("ALTER TABLE work_tracking ADD COLUMN `historyAttempts` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE work_tracking ADD COLUMN `historyRetryAt` INTEGER")
                db.execSQL("ALTER TABLE work_tracking ADD COLUMN `extendedAt` INTEGER")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `date_sources` (`workId` TEXT NOT NULL, `ref` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                        "`checkedAt` INTEGER NOT NULL, `result` TEXT NOT NULL, `dates` INTEGER NOT NULL DEFAULT 0, `note` TEXT, " +
                        "PRIMARY KEY(`workId`, `ref`))",
                )
            }
        }

        /**
         * v17 (solo añade dos tablas y una columna, sin tocar los datos; M1): obras con descarga automática,
         * capítulos que el usuario quitó a mano (no se vuelven a bajar solos) y qué descargas puso en
         * cola la automática. Las descargas que ya había quedan como manuales.
         */
        /**
         * v18 (solo añade; M1.1): seguimiento de cada obra (estado de publicación, ritmo, traducción y
         * correcciones del usuario), historial de publicaciones para el ritmo, y en el registro de avisos
         * por qué no se avisó y en qué fuente se encontró. Ningún dato se borra ni se cambia.
         */
        /**
         * v19 (solo añade; cierre de M1.1): el día que calculaba la versión anterior (provisional) y la
         * importación del historial en el seguimiento de cada obra; qué fecha es cada una del historial
         * de publicaciones y de qué fuente sale; y la caché de catálogos públicos (MangaUpdates). Ningún
         * dato se borra ni se cambia.
         */
        val MIGRATION_18_19 = object : Migration(18, 19) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE work_tracking ADD COLUMN `prevFrequency` TEXT")
                db.execSQL("ALTER TABLE work_tracking ADD COLUMN `prevDays` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE work_tracking ADD COLUMN `prevAt` INTEGER")
                db.execSQL("ALTER TABLE work_tracking ADD COLUMN `prevSource` TEXT")
                db.execSQL("ALTER TABLE work_tracking ADD COLUMN `historyImportedAt` INTEGER")
                db.execSQL("ALTER TABLE work_tracking ADD COLUMN `historyNote` TEXT")
                db.execSQL("ALTER TABLE release_history ADD COLUMN `dateKind` TEXT")
                db.execSQL("ALTER TABLE release_history ADD COLUMN `dateSource` TEXT")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `external_meta` (`workId` TEXT NOT NULL, `service` TEXT NOT NULL, `externalId` TEXT, " +
                        "`url` TEXT, `title` TEXT, `type` TEXT, `year` INTEGER, `status` TEXT, `statusText` TEXT, `totalChapters` INTEGER, " +
                        "`authors` TEXT NOT NULL, `altTitles` TEXT NOT NULL, `identity` TEXT NOT NULL, `matchNote` TEXT, " +
                        "`dataUpdatedAt` INTEGER, `fetchedAt` INTEGER NOT NULL, `error` TEXT, PRIMARY KEY(`workId`, `service`))",
                )
            }
        }

        val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `work_tracking` (`workId` TEXT NOT NULL, `sourceStatus` TEXT, `sourceOrigin` TEXT, " +
                        "`sourceStatusAt` INTEGER, `manualStatus` TEXT, `manualStatusAt` INTEGER, `scheduleManual` INTEGER NOT NULL DEFAULT 0, " +
                        "`manualFrequency` TEXT, `manualDays` INTEGER NOT NULL DEFAULT 0, `manualReference` INTEGER, `frequency` TEXT, " +
                        "`days` INTEGER NOT NULL DEFAULT 0, `confidence` TEXT, `scheduleOrigin` TEXT, `samples` INTEGER NOT NULL DEFAULT 0, " +
                        "`scheduleReason` TEXT, `lastRelease` INTEGER, `computedAt` INTEGER, `zone` TEXT, `translation` TEXT, " +
                        "`translationDetail` TEXT, `altSource` TEXT, `altChapter` REAL, `altCheckedAt` INTEGER NOT NULL DEFAULT 0, " +
                        "PRIMARY KEY(`workId`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `release_history` (`id` TEXT NOT NULL, `workId` TEXT NOT NULL, `chapterKey` TEXT NOT NULL, " +
                        "`chapterNumber` REAL, `publishedAt` INTEGER, `detectedAt` INTEGER NOT NULL, `bulk` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_release_history_workId` ON `release_history` (`workId`)")
                db.execSQL("ALTER TABLE publication_events ADD COLUMN `note` TEXT")
                db.execSQL("ALTER TABLE publication_events ADD COLUMN `foundIn` TEXT")
            }
        }

        val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `auto_downloads` (`workId` TEXT NOT NULL, `sourceId` TEXT, `enabledAt` INTEGER NOT NULL, PRIMARY KEY(`workId`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `download_exclusions` (`chapterId` TEXT NOT NULL, `workId` TEXT NOT NULL, `excludedAt` INTEGER NOT NULL, PRIMARY KEY(`chapterId`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_download_exclusions_workId` ON `download_exclusions` (`workId`)")
                db.execSQL("ALTER TABLE downloads ADD COLUMN `auto` INTEGER NOT NULL DEFAULT 0")
            }
        }

        /**
         * v16 (solo añade tablas, sin tocar los datos; auditoría v1.0.74): lo que dice cada fuente de sí
         * misma (título, etiquetas, formato propio y lo que dijo el usuario de ella), los metadatos de MyAnimeList
         * guardados y los capítulos nuevos detectados pendientes de avisar.
         */
        val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `ref_meta` (`ref` TEXT NOT NULL, `title` TEXT NOT NULL, `genres` TEXT NOT NULL, " +
                        "`format` TEXT, `malId` INTEGER, `userVerdict` TEXT, `checkedAt` INTEGER NOT NULL, PRIMARY KEY(`ref`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `mal_meta` (`malId` INTEGER NOT NULL, `title` TEXT NOT NULL, `altTitles` TEXT NOT NULL, " +
                        "`mediaType` TEXT, `genres` TEXT NOT NULL, `nsfw` TEXT, `authors` TEXT NOT NULL, `numChapters` INTEGER NOT NULL, " +
                        "`status` TEXT, `fetchedAt` INTEGER NOT NULL, PRIMARY KEY(`malId`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `publication_events` (`id` TEXT NOT NULL, `workId` TEXT NOT NULL, `title` TEXT NOT NULL, " +
                        "`chapterKey` TEXT NOT NULL, `chapterNumber` REAL, `publishedAt` INTEGER, `detectedAt` INTEGER NOT NULL, " +
                        "`via` TEXT NOT NULL, `state` TEXT NOT NULL, `deliveredAt` INTEGER, PRIMARY KEY(`id`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_publication_events_workId` ON `publication_events` (`workId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_publication_events_state` ON `publication_events` (`state`)")
                db.execSQL("ALTER TABLE ext_meta ADD COLUMN `malRated` INTEGER NOT NULL DEFAULT 0")
            }
        }

        /**
         * v15 (solo añade dos columnas, sin tocar los datos): la etiqueta "NUEVO" hasta medianoche
         * (auditoría v1.0.62 §9). Las obras empiezan sin etiqueta; la siguiente revisión la pone.
         */
        val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE library ADD COLUMN `newMarkAt` INTEGER")
                db.execSQL("ALTER TABLE library ADD COLUMN `newMarkCount` INTEGER NOT NULL DEFAULT 0")
            }
        }

        /**
         * v14 (solo añade una tabla): lo comprobado de cada fuente de una obra (capítulos de la historia,
         * último, huecos, avisos excluidos y la fecha), para comparar fuentes sin repetir consultas.
         */
        val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `provider_coverage` (`ref` TEXT NOT NULL, `state` TEXT NOT NULL, " +
                        "`narrative` INTEGER NOT NULL, `first` REAL, `last` REAL, `gaps` TEXT NOT NULL, `extras` INTEGER NOT NULL, " +
                        "`excluded` INTEGER NOT NULL, `duplicates` INTEGER NOT NULL, `unknown` INTEGER NOT NULL, " +
                        "`languages` TEXT NOT NULL, `numbers` TEXT NOT NULL, `message` TEXT, `tookMs` INTEGER NOT NULL, " +
                        "`checkedAt` INTEGER NOT NULL, PRIMARY KEY(`ref`))",
                )
            }
        }

        /**
         * v13 (solo añade): en los vínculos con MyAnimeList, la entrada propuesta cuando la coincidencia
         * es dudosa (no se envía nada hasta que el usuario la confirme).
         */
        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE mal_links ADD COLUMN `proposedMalId` INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** v12 (solo añade): posición dentro de la página en el progreso de cada capítulo. */
        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE chapter_progress ADD COLUMN `pageOffset` INTEGER NOT NULL DEFAULT 0")
            }
        }

        /**
         * v11 (solo añade): formato de cada obra (manga, manhwa, manhua, incompatible) con las correcciones
         * del usuario, y en las obras de extensiones lo que se supo de MangaDex y cuántos capítulos tienen.
         */
        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE ext_meta ADD COLUMN `mdOrigin` TEXT")
                db.execSQL("ALTER TABLE ext_meta ADD COLUMN `mdChecked` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE ext_meta ADD COLUMN `mdCover` TEXT")
                db.execSQL("ALTER TABLE ext_meta ADD COLUMN `chapters` INTEGER NOT NULL DEFAULT -1")
                db.execSQL("ALTER TABLE ext_meta ADD COLUMN `chaptersAt` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE works ADD COLUMN `format` TEXT")
                db.execSQL("ALTER TABLE works ADD COLUMN `formatManual` INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `format_overrides` (`mangaId` TEXT NOT NULL, `format` TEXT NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL, PRIMARY KEY(`mangaId`))",
                )
            }
        }

        /**
         * v10 (solo añade): otros títulos y alias de cada obra, lo averiguado sobre dónde leerla y la
         * clasificación +18 de tres estados de las obras de extensiones (-1 = desconocida).
         */
        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `work_titles` (`workId` TEXT NOT NULL, `norm` TEXT NOT NULL, " +
                        "`title` TEXT NOT NULL, `kind` TEXT NOT NULL, `addedAt` INTEGER NOT NULL, PRIMARY KEY(`workId`, `norm`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_work_titles_norm` ON `work_titles` (`norm`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `source_checks` (`workId` TEXT NOT NULL, `outcome` TEXT NOT NULL, " +
                        "`candidate` TEXT, `candidateLast` REAL, `sourcesTried` INTEGER NOT NULL, `checkedAt` INTEGER NOT NULL, " +
                        "`updateFailedAt` INTEGER, PRIMARY KEY(`workId`))",
                )
                db.execSQL("ALTER TABLE ext_meta ADD COLUMN `rating` INTEGER NOT NULL DEFAULT -1")
            }
        }

        /** v9: identidad propia de cada obra (ver IdentityMigration). */
        val MIGRATION_8_9: Migration = IdentityMigration


        /** v8: a qué cuenta de MyAnimeList pertenece cada vínculo (para no mezclar cuentas). */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE mal_links ADD COLUMN `account` INTEGER")
            }
        }

        /** v7: lo comprobado de cada obra de extensión (+18, país, géneros) y la valoración de MyAnimeList. */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE mal_links ADD COLUMN `malScore` INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `ext_meta` (`mangaId` TEXT NOT NULL, `adult` INTEGER NOT NULL, " +
                        "`originalLanguage` TEXT, `genres` TEXT NOT NULL, `malId` INTEGER, `checkedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`mangaId`))",
                )
            }
        }

        /** v6: qué obra de MyAnimeList corresponde a cada obra de la biblioteca. */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `mal_links` (`mangaId` TEXT NOT NULL, `malId` INTEGER NOT NULL, " +
                        "`malTitle` TEXT NOT NULL, `malChaptersRead` INTEGER NOT NULL, `checkedAt` INTEGER NOT NULL, " +
                        "`dirty` INTEGER NOT NULL, `appliedRead` INTEGER NOT NULL DEFAULT 0, `syncedStatus` TEXT, PRIMARY KEY(`mangaId`))",
                )
            }
        }

        /** v5: capítulos descargados para leer sin conexión. */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `downloads` (`chapterId` TEXT NOT NULL, `mangaId` TEXT NOT NULL, " +
                        "`mangaTitle` TEXT NOT NULL, `coverUrl` TEXT, `originalLanguage` TEXT, `chapterNumber` TEXT, " +
                        "`chapterVolume` TEXT, `chapterTitle` TEXT, `language` TEXT NOT NULL, `groups` TEXT NOT NULL, " +
                        "`publishedAt` TEXT, `state` TEXT NOT NULL, `pagesDone` INTEGER NOT NULL, " +
                        "`pageCount` INTEGER NOT NULL, `bytes` INTEGER NOT NULL, `error` TEXT, " +
                        "`createdAt` INTEGER NOT NULL, PRIMARY KEY(`chapterId`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_downloads_mangaId` ON `downloads` (`mangaId`)")
            }
        }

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

        /**
         * v4: historial, capítulos leídos por día, tiempo de lectura y géneros de cada obra.
         * Lo ya leído se copia al historial y al mapa de actividad (con la fecha de la última lectura).
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE library ADD COLUMN `genres` TEXT NOT NULL DEFAULT ''")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `history` (`chapterId` TEXT NOT NULL, `mangaId` TEXT NOT NULL, " +
                        "`title` TEXT NOT NULL, `coverUrl` TEXT, `originalLanguage` TEXT, `chapterNumber` TEXT, " +
                        "`lastPage` INTEGER NOT NULL, `totalPages` INTEGER NOT NULL, `readAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`chapterId`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_history_mangaId` ON `history` (`mangaId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_history_readAt` ON `history` (`readAt`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `chapter_reads` (`chapterId` TEXT NOT NULL, `mangaId` TEXT NOT NULL, " +
                        "`readAt` INTEGER NOT NULL, PRIMARY KEY(`chapterId`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_chapter_reads_readAt` ON `chapter_reads` (`readAt`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `reading_time` (`day` INTEGER NOT NULL, `millis` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`day`))",
                )
                db.execSQL(
                    "INSERT OR IGNORE INTO history (chapterId, mangaId, title, coverUrl, originalLanguage, chapterNumber, " +
                        "lastPage, totalPages, readAt) SELECT p.chapterId, p.mangaId, l.title, l.coverUrl, l.originalLanguage, " +
                        "p.chapterNumber, p.lastPage, p.totalPages, p.updatedAt FROM chapter_progress p " +
                        "JOIN library l ON l.mangaId = p.mangaId",
                )
                db.execSQL(
                    "INSERT OR IGNORE INTO chapter_reads (chapterId, mangaId, readAt) " +
                        "SELECT chapterId, mangaId, updatedAt FROM chapter_progress WHERE completed = 1",
                )
            }
        }
    }
}

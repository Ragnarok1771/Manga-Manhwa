package com.mangamanhwa.app.data

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import org.robolectric.RuntimeEnvironment
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.local.HistoryEntity
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.ui.library.activityLevel
import com.mangamanhwa.app.ui.library.computeStats
import com.mangamanhwa.app.ui.library.dayLabel
import com.mangamanhwa.app.ui.library.formatDuration
import com.mangamanhwa.app.ui.library.groupHistory
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
class LibraryTest {

    /** La base de datos de la versión anterior (v3) se actualiza sin perder nada y rellena el historial. */
    @Test fun migratesFromVersion3() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val file = context.getDatabasePath("migracion.db").apply { parentFile?.mkdirs(); delete() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `library` (`mangaId` TEXT NOT NULL, `title` TEXT NOT NULL, `coverUrl` TEXT, " +
                    "`originalLanguage` TEXT, `status` TEXT NOT NULL, `addedAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, " +
                    "`knownChapter` REAL, `latestChapter` REAL, `newCount` INTEGER NOT NULL DEFAULT 0, `updateDay` INTEGER, " +
                    "`updatePattern` TEXT, `lastChapterAt` INTEGER, `lastCheckedAt` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`mangaId`))",
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `chapter_progress` (`chapterId` TEXT NOT NULL, `mangaId` TEXT NOT NULL, " +
                    "`chapterNumber` TEXT, `lastPage` INTEGER NOT NULL, `totalPages` INTEGER NOT NULL, `completed` INTEGER NOT NULL, " +
                    "`updatedAt` INTEGER NOT NULL, PRIMARY KEY(`chapterId`))",
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_chapter_progress_mangaId` ON `chapter_progress` (`mangaId`)")
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `readability` (`mangaId` TEXT NOT NULL, `chapters` INTEGER NOT NULL, " +
                    "`firstChapter` REAL, `lastChapter` REAL, `checkedAt` INTEGER NOT NULL, PRIMARY KEY(`mangaId`))",
            )
            db.execSQL("INSERT INTO library (mangaId, title, coverUrl, originalLanguage, status, addedAt, updatedAt) VALUES ('m1', 'Obra', 'c.jpg', 'ko', 'READING', 1, 2)")
            db.execSQL("INSERT INTO chapter_progress VALUES ('c1', 'm1', '1', 9, 10, 1, 1000)")
            db.execSQL("INSERT INTO chapter_progress VALUES ('c2', 'm1', '2', 3, 10, 0, 2000)")
            db.version = 3
        }

        val room = Room.databaseBuilder(context, AppDatabase::class.java, "migracion.db")
            .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3, AppDatabase.MIGRATION_3_4, AppDatabase.MIGRATION_4_5, AppDatabase.MIGRATION_5_6, AppDatabase.MIGRATION_6_7, AppDatabase.MIGRATION_7_8, AppDatabase.MIGRATION_8_9, AppDatabase.MIGRATION_9_10, AppDatabase.MIGRATION_10_11, AppDatabase.MIGRATION_11_12, AppDatabase.MIGRATION_12_13, AppDatabase.MIGRATION_13_14, AppDatabase.MIGRATION_14_15, AppDatabase.MIGRATION_15_16, AppDatabase.MIGRATION_16_17, AppDatabase.MIGRATION_17_18, AppDatabase.MIGRATION_18_19, AppDatabase.MIGRATION_19_20, AppDatabase.MIGRATION_20_21, AppDatabase.MIGRATION_21_22, AppDatabase.MIGRATION_22_23, AppDatabase.MIGRATION_23_24, AppDatabase.MIGRATION_24_25)
            .allowMainThreadQueries()
            .build()
        try {
            val entry = room.libraryDao().getAll().single()
            assertEquals("Obra", entry.title)
            // v9: la obra tiene identidad propia y su id antiguo es la fuente.
            assertTrue(entry.mangaId.startsWith("w:"))
            assertEquals("m1", entry.sourceId)
            assertEquals("", entry.genres)
            // v15: sin etiqueta "NUEVO" hasta la siguiente revisión.
            assertEquals(null, entry.newMarkAt)
            assertEquals(0, entry.newMarkCount)
            val history = room.historyDao().observe().first()
            assertEquals(listOf("c2", "c1"), history.map { it.chapterId })
            assertEquals("c.jpg", history.first().coverUrl)
            assertEquals(listOf(1000L), room.statsDao().observeReadTimes().first())
            assertEquals(1, room.statsDao().observeCompletedChapters().first())

            room.statsDao().ensureDay(5)
            room.statsDao().addToDay(5, 100)
            room.statsDao().ensureDay(5)
            room.statsDao().addToDay(5, 50)
            assertEquals(150L, room.statsDao().observeReadingTime().first().single().millis)

            val latest = room.progressDao().observeLatestPerManga().first()
            assertEquals(listOf("c2"), latest.map { it.chapterId })
            // v8: los vínculos con MyAnimeList guardan la cuenta (los de antes quedan "sin cuenta").
            room.malLinkDao().upsert(com.mangamanhwa.app.data.mal.MalLinkEntity(entry.mangaId, 7, "Obra", 3, 1))
            assertEquals(null, room.malLinkDao().get(entry.mangaId)!!.account)
            // v17 (M1): ninguna obra con descarga automática tras actualizar; las tablas nuevas funcionan y
            // las descargas que había quedan como manuales.
            assertTrue(room.autoDownloadDao().all().isEmpty())
            room.autoDownloadDao().exclude(listOf(com.mangamanhwa.app.data.download.DownloadExclusionEntity("c1", entry.mangaId, 1)))
            assertEquals(listOf("c1"), room.autoDownloadDao().excluded(entry.mangaId))
            room.query(androidx.sqlite.db.SimpleSQLiteQuery("PRAGMA table_info(downloads)")).use { c ->
                var found = false
                while (c.moveToNext()) {
                    if (c.getString(1) == "auto") {
                        found = true
                        assertEquals("0", c.getString(4)) // valor por defecto: manual
                    }
                }
                assertTrue(found)
            }
        } finally {
            room.close()
        }
    }

    @Test fun statusOrderIsCompletedWithDefaults() {
        assertEquals(ReadingStatus.DEFAULT_ORDER, ReadingStatus.parseOrder(null))
        assertEquals(
            listOf(ReadingStatus.COMPLETED, ReadingStatus.READING, ReadingStatus.PAUSED, ReadingStatus.PLANNED, ReadingStatus.DROPPED),
            ReadingStatus.parseOrder("COMPLETED,X,READING,COMPLETED"),
        )
    }

    @Test fun statsCountStreaksAndCompletion() {
        val zone = ZoneOffset.UTC
        val today = LocalDate.of(2026, 11, 22)
        fun at(day: LocalDate, hour: Int = 12) = day.atTime(hour, 0).toInstant(zone).toEpochMilli()
        fun entry(id: String, status: ReadingStatus, lang: String?, genres: String = "") = LibraryEntity(
            mangaId = id, title = id, coverUrl = null, originalLanguage = lang, status = status.name,
            addedAt = 0, updatedAt = 0, genres = genres,
        )
        val library = listOf(
            entry("a", ReadingStatus.READING, "ko", "Acción|Manhwa|Fantasía"),
            entry("b", ReadingStatus.COMPLETED, "ja", "acción|Romance"),
            entry("c", ReadingStatus.DROPPED, "zh"),
            entry("d", ReadingStatus.PLANNED, null),
        )
        val reads = listOf(today, today, today.minusDays(1), today.minusDays(5), today.minusDays(6), today.minusDays(7))
            .map { at(it) }
        val stats = computeStats(
            library = library,
            stats = ReadingStats(completedChapters = 40, readTimes = reads, timeByDay = mapOf(today.minusDays(2).toEpochDay() to 60_000L)),
            order = ReadingStatus.DEFAULT_ORDER,
            installedAt = at(today.minusDays(9)),
            today = today,
            zone = zone,
        )
        assertEquals(4, stats.totalWorks)
        assertEquals(10, stats.daysWithApp)
        // Empezadas: leyendo, completada y abandonada; terminada 1 de 3.
        assertEquals(33, stats.completionRate)
        // Días: hoy, ayer, anteayer (solo tiempo), -5, -6, -7.
        assertEquals(6, stats.readingDays)
        assertEquals(3, stats.currentStreak)
        assertEquals(3, stats.bestStreak)
        assertEquals(2, stats.chaptersByDay[today])
        assertEquals(listOf("Acción" to 2, "Fantasía" to 1, "Romance" to 1), stats.topGenres)
        assertEquals(listOf("Manga" to 1, "Manhwa" to 1, "Manhua" to 1, "Otros" to 1), stats.byKind)
        assertEquals(ReadingStatus.READING to 1, stats.byStatus.first())
        // El 22/11/2026 es domingo: la semana empieza el lunes 16 (hoy x2, ayer, el 17 y el 16).
        assertEquals(5, stats.chaptersThisWeek)
        assertEquals(6, stats.chaptersThisMonth)
    }

    @Test fun noStartedWorksMeansNoCompletionRate() {
        val stats = computeStats(emptyList(), ReadingStats(0, emptyList(), emptyMap()), ReadingStatus.DEFAULT_ORDER, null)
        assertNull(stats.completionRate)
        assertEquals(0, stats.currentStreak)
    }

    @Test fun historyIsGroupedByDayAndWork() {
        val zone = ZoneOffset.UTC
        fun h(chapter: String, manga: String, day: Int, hour: Int) = HistoryEntity(
            chapterId = chapter, mangaId = manga, title = manga, coverUrl = null, originalLanguage = null,
            chapterNumber = chapter, lastPage = 0, totalPages = 10,
            readAt = LocalDate.of(2026, 11, day).atTime(hour, 0).toInstant(zone).toEpochMilli(),
        )
        val days = groupHistory(
            listOf(h("1", "A", 18, 10), h("2", "A", 18, 11), h("9", "B", 18, 9), h("3", "A", 19, 8)),
            zone,
        )
        assertEquals(listOf(19, 18), days.map { it.day.dayOfMonth })
        val wednesday = days[1].entries
        assertEquals(listOf("A", "B"), wednesday.map { it.latest.mangaId })
        assertEquals("2", wednesday.first().latest.chapterId)
        assertEquals(2, wednesday.first().count)
    }

    @Test fun labelsAndLevels() {
        val today = LocalDate.of(2026, 11, 22)
        assertEquals("Hoy", dayLabel(today, today))
        assertEquals("Ayer", dayLabel(today.minusDays(1), today))
        assertEquals("Miércoles 18 de noviembre", dayLabel(LocalDate.of(2026, 11, 18), today))
        assertEquals("1 h 5 min", formatDuration(65 * 60_000L))
        assertEquals("45 min", formatDuration(45 * 60_000L))
        assertEquals(0, activityLevel(0))
        assertEquals(4, activityLevel(99))
    }
}

package com.mangamanhwa.app.data

import androidx.room.Room
import com.mangamanhwa.app.data.local.AppDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * M1.1: la migración 17 → 18 solo añade (dos tablas y dos columnas de los avisos). Una base de datos v17
 * con avisos y biblioteca los conserva igual y empieza sin seguimiento (se calcula en la primera revisión).
 */
@RunWith(RobolectricTestRunner::class)
class MigrationV18Test {
    private val context = RuntimeEnvironment.getApplication()

    @Test fun migrating17To18KeepsEverything() = runBlocking {
        val name = "migration-v18-test.db"
        context.deleteDatabase(name)
        // Base de datos v18 de Room, devuelta a como era en la v17 (sin lo que añade la migración).
        Room.databaseBuilder(context, AppDatabase::class.java, name).build().apply {
            openHelper.writableDatabase.apply {
                // downloads como antes de la v22 (sin el motivo del fallo ni los reintentos).
                listOf("errorKind", "errorCode", "failedPages", "retries", "nextRetryAt", "lastAttemptAt").forEach { execSQL("ALTER TABLE downloads DROP COLUMN `$it`") }
                // auto_downloads como antes de la v21 (sin la modalidad de cada obra).
                execSQL("DROP TABLE auto_downloads")
                execSQL("CREATE TABLE IF NOT EXISTS `auto_downloads` (`workId` TEXT NOT NULL, `sourceId` TEXT, `enabledAt` INTEGER NOT NULL, PRIMARY KEY(`workId`))")
                execSQL("INSERT INTO auto_downloads VALUES ('w:1', NULL, 7)")
                execSQL("DROP TABLE work_tracking")
                execSQL("DROP TABLE release_history")
                execSQL("DROP TABLE publication_events")
                execSQL(
                    "CREATE TABLE IF NOT EXISTS `publication_events` (`id` TEXT NOT NULL, `workId` TEXT NOT NULL, `title` TEXT NOT NULL, " +
                        "`chapterKey` TEXT NOT NULL, `chapterNumber` REAL, `publishedAt` INTEGER, `detectedAt` INTEGER NOT NULL, " +
                        "`via` TEXT NOT NULL, `state` TEXT NOT NULL, `deliveredAt` INTEGER, PRIMARY KEY(`id`))",
                )
                execSQL("CREATE INDEX IF NOT EXISTS `index_publication_events_workId` ON `publication_events` (`workId`)")
                execSQL("CREATE INDEX IF NOT EXISTS `index_publication_events_state` ON `publication_events` (`state`)")
                execSQL("INSERT INTO publication_events VALUES ('w:1|12', 'w:1', 'Obra', '12', 12.0, NULL, 1000, 'PERIODIC', 'PENDING', NULL)")
                execSQL(
                    "INSERT INTO library (mangaId, title, coverUrl, originalLanguage, status, addedAt, updatedAt, sourceId, latestChapter, lastCheckedAt, newCount) " +
                        "VALUES ('w:1', 'Obra', NULL, 'ko', 'READING', 1, 1, 'md-a', 12.0, 5, 0)",
                )
                version = 17
            }
            close()
        }
        val db = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(AppDatabase.MIGRATION_17_18, AppDatabase.MIGRATION_18_19, AppDatabase.MIGRATION_19_20, AppDatabase.MIGRATION_20_21, AppDatabase.MIGRATION_21_22, AppDatabase.MIGRATION_22_23, AppDatabase.MIGRATION_23_24, AppDatabase.MIGRATION_24_25)
            .build()
        try {
            assertEquals(25, db.openHelper.readableDatabase.version)
            // v21: la obra sigue con descarga automática y sigue la modalidad general.
            assertNull(db.autoDownloadDao().get("w:1")!!.mode)
            val event = db.publicationEventDao().all().single()
            assertEquals("PENDING", event.state)
            assertNull(event.note)
            assertNull(event.foundIn)
            assertEquals(12.0, db.libraryDao().get("w:1")!!.latestChapter!!, 0.0)
            assertTrue(db.trackingDao().all().isEmpty())
            assertTrue(db.trackingDao().allReleases().isEmpty())
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }
}

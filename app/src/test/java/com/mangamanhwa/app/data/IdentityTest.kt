package com.mangamanhwa.app.data

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import com.mangamanhwa.app.data.download.DownloadManager
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.local.ChapterProgressEntity
import com.mangamanhwa.app.data.local.PreMigrationCopy
import com.mangamanhwa.app.data.works.RefKind
import com.mangamanhwa.app.data.works.WorkIds
import com.mangamanhwa.app.data.works.WorkStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.security.MessageDigest

/**
 * Identidad propia de las obras (base de datos v9): migración desde la v8 con datos parecidos a los
 * de una biblioteca real (inventados, sin datos personales), migración fallida, copia previa y
 * equivalencia de capítulos al cambiar de fuente.
 */
@RunWith(RobolectricTestRunner::class)
class IdentityTest {
    private val context = RuntimeEnvironment.getApplication()

    private val mdA = "0f1e2d3c-0000-4000-8000-00000000000a"
    private val extA = "ext:7:/obra-a"
    private val extB = "ext:7:/obra-b"
    private val malC = "mal:300"
    private val extD = "ext:9:/obra-d"
    private val mdX = "0f1e2d3c-0000-4000-8000-0000000000ff"
    private val mdY = "0f1e2d3c-0000-4000-8000-0000000000ee"

    @Before fun clean() {
        File(context.filesDir, PreMigrationCopy.FOLDER).deleteRecursively()
        File(context.filesDir, "downloads").deleteRecursively()
    }

    /**
     * Una base de datos v8 (creada en v3 y actualizada con las migraciones reales) con:
     * - Biblioteca: una obra de MangaDex, dos de una extensión con el mismo título que la de MangaDex
     *   («Obra A», no deben unirse), una «Sin fuente» importada de MyAnimeList y una de otra extensión.
     * - Progreso (terminados y a medias), historial, capítulos leídos por día y tiempo de lectura.
     * - Una obra quitada de la biblioteca que conserva historial y su vínculo (huérfano).
     * - Vínculos con MyAnimeList con cuenta y valoración, uno de otra cuenta, uno «no encontrado»
     *   y dos obras vinculadas al mismo número de MyAnimeList.
     * - Una descarga con su archivo.
     */
    private fun createV8(name: String, extra: (SupportSQLiteDatabase) -> Unit = {}) {
        val file = context.getDatabasePath(name).apply { parentFile?.mkdirs(); delete() }
        File(file.path + "-wal").delete()
        File(file.path + "-shm").delete()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL(
                "CREATE TABLE `library` (`mangaId` TEXT NOT NULL, `title` TEXT NOT NULL, `coverUrl` TEXT, " +
                    "`originalLanguage` TEXT, `status` TEXT NOT NULL, `addedAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, " +
                    "`knownChapter` REAL, `latestChapter` REAL, `newCount` INTEGER NOT NULL DEFAULT 0, `updateDay` INTEGER, " +
                    "`updatePattern` TEXT, `lastChapterAt` INTEGER, `lastCheckedAt` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`mangaId`))",
            )
            db.execSQL(
                "CREATE TABLE `chapter_progress` (`chapterId` TEXT NOT NULL, `mangaId` TEXT NOT NULL, " +
                    "`chapterNumber` TEXT, `lastPage` INTEGER NOT NULL, `totalPages` INTEGER NOT NULL, `completed` INTEGER NOT NULL, " +
                    "`updatedAt` INTEGER NOT NULL, PRIMARY KEY(`chapterId`))",
            )
            db.execSQL("CREATE INDEX `index_chapter_progress_mangaId` ON `chapter_progress` (`mangaId`)")
            db.execSQL(
                "CREATE TABLE `readability` (`mangaId` TEXT NOT NULL, `chapters` INTEGER NOT NULL, " +
                    "`firstChapter` REAL, `lastChapter` REAL, `checkedAt` INTEGER NOT NULL, PRIMARY KEY(`mangaId`))",
            )
            db.version = 3
        }
        val config = SupportSQLiteOpenHelper.Configuration.builder(context).name(name)
            .callback(object : SupportSQLiteOpenHelper.Callback(8) {
                override fun onCreate(db: SupportSQLiteDatabase) = error("Ya existe")
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                    listOf(
                        AppDatabase.MIGRATION_3_4, AppDatabase.MIGRATION_4_5, AppDatabase.MIGRATION_5_6,
                        AppDatabase.MIGRATION_6_7, AppDatabase.MIGRATION_7_8,
                    ).forEach { it.migrate(db) }
                }
            }).build()
        FrameworkSQLiteOpenHelperFactory().create(config).use { helper ->
            val db = helper.writableDatabase
            fun lib(id: String, title: String, status: String, added: Long, genres: String = "") = db.execSQL(
                "INSERT INTO library (mangaId, title, coverUrl, originalLanguage, status, addedAt, updatedAt, knownChapter, genres) " +
                    "VALUES (?, ?, ?, 'ko', ?, ?, ?, 12, ?)",
                arrayOf<Any?>(id, title, "https://portadas.test/$title.jpg", status, added, added + 1000, genres),
            )
            lib(mdA, "Obra A", "READING", 1_000, "Acción|Drama")
            lib(extA, "Obra A", "PLANNED", 2_000)
            lib(extB, "Obra B", "PAUSED", 3_000)
            lib(malC, "Obra C", "COMPLETED", 4_000)
            lib(extD, "Obra D", "DROPPED", 5_000)

            fun progress(chapter: String, manga: String, number: String, page: Int, total: Int, done: Boolean, at: Long) = db.execSQL(
                "INSERT INTO chapter_progress VALUES (?, ?, ?, ?, ?, ?, ?)",
                arrayOf<Any?>(chapter, manga, number, page, total, if (done) 1 else 0, at),
            )
            progress("c-a1", mdA, "1", 19, 20, true, 10_000)
            progress("c-a2", mdA, "2", 7, 20, false, 11_000)
            progress("c-b1", extB, "1", 30, 30, true, 12_000)
            progress("c-x1", mdX, "1", 4, 25, false, 9_000)

            fun history(chapter: String, manga: String, title: String, number: String, page: Int, at: Long) = db.execSQL(
                "INSERT INTO history (chapterId, mangaId, title, coverUrl, originalLanguage, chapterNumber, lastPage, totalPages, readAt) " +
                    "VALUES (?, ?, ?, NULL, 'ko', ?, ?, 20, ?)",
                arrayOf<Any?>(chapter, manga, title, number, page, at),
            )
            history("c-a2", mdA, "Obra A", "2", 7, 11_000)
            history("c-b1", extB, "Obra B", "1", 30, 12_000)
            history("c-x1", mdX, "Obra X", "1", 4, 9_000)

            fun read(chapter: String, manga: String, at: Long) =
                db.execSQL("INSERT INTO chapter_reads VALUES (?, ?, ?)", arrayOf<Any?>(chapter, manga, at))
            read("c-a1", mdA, 10_000)
            read("c-b1", extB, 12_000)
            db.execSQL("INSERT INTO reading_time VALUES (20000, 120000)")
            db.execSQL("INSERT INTO reading_time VALUES (20001, 45000)")

            db.execSQL(
                "INSERT INTO downloads VALUES ('c-a1', ?, 'Obra A', NULL, 'ko', '1', NULL, NULL, 'es', 'Grupo', NULL, 'DONE', 20, 20, 4096, NULL, 10500)",
                arrayOf<Any?>(mdA),
            )

            fun link(manga: String, malId: Int, title: String, read: Int, at: Long, score: Int, account: Int?) = db.execSQL(
                "INSERT INTO mal_links (mangaId, malId, malTitle, malChaptersRead, checkedAt, dirty, appliedRead, syncedStatus, malScore, account) " +
                    "VALUES (?, ?, ?, ?, ?, 0, ?, 'READING', ?, ?)",
                arrayOf<Any?>(manga, malId, title, read, at, read, score, account),
            )
            link(mdA, 100, "Obra A", 1, 100, 8, 1)
            link(extA, 100, "Obra A", 0, 200, 0, 1)
            link(extB, 200, "Obra B", 1, 300, 7, 1)
            link(malC, 300, "Obra C", 12, 400, 9, 1)
            link(extD, 0, "Obra D", 0, 500, 0, 1)
            link(mdX, 400, "Obra X", 3, 600, 6, 1)
            link(mdY, 500, "Obra Y", 5, 700, 10, 2)

            db.execSQL("INSERT INTO readability VALUES (?, 12, 1, 12, 1)", arrayOf<Any?>(mdA))
            db.execSQL("INSERT INTO ext_meta VALUES (?, 0, 'ko', 'Drama', 200, 1)", arrayOf<Any?>(extB))
            extra(db)
        }
    }

    private fun openRoom(name: String) = Room.databaseBuilder(context, AppDatabase::class.java, name)
        .addMigrations(AppDatabase.MIGRATION_8_9, AppDatabase.MIGRATION_9_10, AppDatabase.MIGRATION_10_11, AppDatabase.MIGRATION_11_12, AppDatabase.MIGRATION_12_13, AppDatabase.MIGRATION_13_14, AppDatabase.MIGRATION_14_15, AppDatabase.MIGRATION_15_16, AppDatabase.MIGRATION_16_17, AppDatabase.MIGRATION_17_18, AppDatabase.MIGRATION_18_19, AppDatabase.MIGRATION_19_20, AppDatabase.MIGRATION_20_21, AppDatabase.MIGRATION_21_22, AppDatabase.MIGRATION_22_23, AppDatabase.MIGRATION_23_24, AppDatabase.MIGRATION_24_25)
        .allowMainThreadQueries()
        .build()

    private fun sha(text: String) =
        MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }.take(20)

    private fun count(db: AppDatabase, table: String) =
        db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM `$table`").use { it.moveToFirst(); it.getInt(0) }

    /**
     * Pruebas 1–9, 12 y 13: la migración 8 → 9 conserva todo (biblioteca, estados, valoraciones,
     * progreso con su página, historial, estadísticas, vínculos con su cuenta, huérfanos, obras «Sin
     * fuente» y descargas con su archivo), da una identidad a cada obra y no une ni duplica nada.
     */
    @Test fun migratesVersion8KeepingEverything() = runBlocking {
        createV8("v8.db")
        // Archivo de la descarga donde lo dejó la versión anterior: downloads/<hash obra>/<hash capítulo>.cbz
        val cbz = File(context.filesDir, "downloads/${sha(mdA)}/${sha("c-a1")}.cbz").apply {
            parentFile?.mkdirs()
            java.util.zip.ZipOutputStream(outputStream()).use { zip ->
                listOf("001.jpg", "002.jpg").forEach { zip.putNextEntry(java.util.zip.ZipEntry(it)); zip.write(byteArrayOf(1, 2)); zip.closeEntry() }
            }
        }
        val db = openRoom("v8.db")
        try {
            val works = WorkStore(db)
            // Bloque 3 (v10, solo añade): tablas nuevas vacías y la clasificación +18 desconocida.
            assertEquals(25, db.openHelper.readableDatabase.version)
            // M1 (v17, solo añade): la descarga que había se conserva como manual; ninguna obra automática.
            assertEquals(1, db.downloadDao().all().size)
            assertTrue(db.downloadDao().all().none { it.auto })
            assertEquals(0, count(db, "auto_downloads"))
            assertEquals(0, count(db, "download_exclusions"))
            // Etapa C.2 (v14, solo añade): la tabla de lo comprobado de cada fuente, vacía y usable.
            assertTrue(db.providerCoverageDao().get(listOf("x")).isEmpty())
            // Etapa B.1 (v12, solo añade): la posición dentro de la página empieza en 0 y no se pierde nada.
            assertTrue(db.progressDao().getAllProgress().isNotEmpty())
            assertTrue(db.progressDao().getAllProgress().all { it.pageOffset == 0 })
            // Etapa B (v11, solo añade): sin correcciones de formato y sin recuentos inventados.
            assertEquals(0, count(db, "format_overrides"))
            assertEquals(-1, db.extMetaDao().get(extB)!!.chapters)
            assertEquals(false, db.extMetaDao().get(extB)!!.mdChecked)
            assertTrue(db.workDao().allWorks().all { it.format == null && !it.formatManual })
            assertEquals(0, count(db, "work_titles"))
            assertEquals(0, count(db, "source_checks"))
            assertEquals(-1, db.extMetaDao().get(extB)!!.rating)
            assertEquals(com.mangamanhwa.app.data.extensions.AdultRating.UNKNOWN, db.extMetaDao().get(extB)!!.toMeta().rating)
            val ids = listOf(mdA, extA, extB, malC, extD, mdX, mdY).associateWith { works.workIdOf(it) }
            // Una obra por identificador antiguo, todas distintas (las dos «Obra A» no se unen).
            ids.values.forEach { assertTrue(it != null && WorkIds.isWork(it)) }
            assertEquals(7, ids.values.toSet().size)
            assertEquals(7, db.workDao().allWorks().size)
            // 7 antiguos + mal:100, 200, 400 y 500 (mal:300 ya era el id antiguo de «Obra C»).
            assertEquals(11, db.workDao().allRefs().size)
            assertEquals(ids[malC], works.workIdOf("mal:300"))
            assertEquals(ids[mdY], works.workIdOf("mal:500"))

            // Mismo número de filas en todo.
            mapOf(
                "library" to 5, "chapter_progress" to 4, "history" to 3, "chapter_reads" to 2,
                "reading_time" to 2, "downloads" to 1, "mal_links" to 7, "readability" to 1, "ext_meta" to 1,
            ).forEach { (table, n) -> assertEquals(table, n, count(db, table)) }

            // Biblioteca: identidad, fuente (null en «Sin fuente»), estado, fechas y géneros.
            val library = db.libraryDao().getAll().associateBy { it.mangaId }
            val a = library.getValue(ids[mdA]!!)
            assertEquals(mdA, a.sourceId)
            assertEquals("READING", a.status)
            assertEquals(1_000L, a.addedAt)
            assertEquals("Acción|Drama", a.genres)
            assertEquals(12.0, a.knownChapter!!, 0.0)
            assertEquals(extA, library.getValue(ids[extA]!!).sourceId)
            assertEquals("PAUSED", library.getValue(ids[extB]!!).status)
            val c = library.getValue(ids[malC]!!)
            assertNull(c.sourceId)
            assertEquals("COMPLETED", c.status)
            assertEquals("Obra C", db.workDao().work(ids[malC]!!)!!.title)
            assertNull(works.readRef(ids[malC]!!))
            assertEquals(300, works.malRef(ids[malC]!!))
            assertEquals(mdA, works.readRef(ids[mdA]!!))

            // Progreso con su página exacta y la fuente de cada capítulo.
            val a2 = db.progressDao().get("c-a2")!!
            assertEquals(ids[mdA], a2.mangaId)
            assertEquals(mdA, a2.sourceId)
            assertEquals(7, a2.lastPage)
            assertEquals(20, a2.totalPages)
            assertFalse(a2.completed)
            assertTrue(db.progressDao().get("c-a1")!!.completed)
            assertEquals(ids[mdX], db.progressDao().get("c-x1")!!.mangaId)

            // Historial (también el de la obra quitada) y estadísticas.
            val history = db.historyDao().getAll().associateBy { it.chapterId }
            assertEquals(ids[mdX], history.getValue("c-x1").mangaId)
            assertEquals(mdX, history.getValue("c-x1").sourceId)
            assertEquals("Obra X", db.workDao().work(ids[mdX]!!)!!.title)
            assertEquals(extB, history.getValue("c-b1").sourceId)
            assertEquals(listOf(extB, mdA).sorted(), db.statsDao().getAllReads().map { it.sourceId!! }.sorted())
            assertEquals(165_000L, db.statsDao().getAllReadingTime().sumOf { it.millis })

            // MyAnimeList: cuenta, valoración, capítulos y estado; huérfanos y «no encontrado» incluidos.
            val links = db.malLinkDao().all().associateBy { it.mangaId }
            assertEquals(7, links.size)
            links.getValue(ids[mdA]!!).let {
                assertEquals(100, it.malId); assertEquals(8, it.malScore); assertEquals(1, it.account); assertEquals("READING", it.syncedStatus)
            }
            assertEquals(100, links.getValue(ids[extA]!!).malId)
            assertEquals(12, links.getValue(ids[malC]!!).malChaptersRead)
            assertEquals(0, links.getValue(ids[extD]!!).malId)
            links.getValue(ids[mdX]!!).let { assertEquals(400, it.malId); assertEquals(6, it.malScore) }
            links.getValue(ids[mdY]!!).let { assertEquals(500, it.malId); assertEquals(2, it.account) }
            assertNull(library[ids[mdX]!!])
            assertNull(library[ids[mdY]!!])
            // El número 100 es referencia de una sola obra (la primera vinculada): nunca se unen.
            assertEquals(ids[mdA], works.workIdOf("mal:100"))
            assertNull(works.malRef(ids[extA]!!))
            assertEquals(RefKind.TRACK, db.workDao().ref("mal:100")!!.kind)
            assertEquals(RefKind.READ, db.workDao().ref(extB)!!.kind)
            assertEquals("ext:7", db.workDao().ref(extB)!!.provider)

            // Descarga: misma obra, su fuente y el mismo archivo de antes.
            val row = db.downloadDao().get("c-a1")!!
            assertEquals(ids[mdA], row.mangaId)
            assertEquals(mdA, row.sourceId)
            val downloads = DownloadManager(context, db)
            assertEquals(cbz, downloads.fileFor(row))
            assertTrue(cbz.exists())
            // Se sigue pudiendo leer sin internet, por la obra o por su fuente.
            assertEquals(2, downloads.localPages("c-a1")!!.size)
            assertEquals(listOf("c-a1"), downloads.downloadedChapters(ids[mdA]!!).map { it.id })
            assertEquals(listOf("c-a1"), downloads.downloadedChapters(mdA).map { it.id })
            assertEquals(mdA, downloads.downloadedChapters(ids[mdA]!!).single().mangaId)

            // Lo guardado por proveedor no cambia.
            assertEquals(1, db.readabilityDao().get(listOf(mdA)).size)
            assertNotNull(db.extMetaDao().get(extB))
        } finally {
            db.close()
        }
    }

    /**
     * Prueba 15: si la migración no puede terminar, no se aplica nada. Se simula una base de datos con
     * un estado inesperado (ya hay una referencia con el id de una obra): la migración falla, se
     * deshace entera y la base de datos queda en la versión 8 con todos sus datos, sin borrar nada.
     */
    @Test fun failedMigrationLeavesVersion8Intact() {
        createV8("fallida.db") { db ->
            db.execSQL(
                "CREATE TABLE `work_refs` (`ref` TEXT NOT NULL, `workId` TEXT NOT NULL, `provider` TEXT NOT NULL, " +
                    "`kind` TEXT NOT NULL, `priority` INTEGER NOT NULL, `confirmed` INTEGER NOT NULL, `addedAt` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`ref`))",
            )
            db.execSQL("INSERT INTO work_refs VALUES (?, 'w:otra', 'mangadex', 'READ', 0, 1, 1)", arrayOf<Any?>(mdA))
        }
        val room = openRoom("fallida.db")
        try {
            room.openHelper.writableDatabase
            fail("La migración debía fallar")
        } catch (_: Exception) {
            // Esperado.
        } finally {
            room.close()
        }
        SQLiteDatabase.openDatabase(context.getDatabasePath("fallida.db").path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            assertEquals(8, db.version)
            db.rawQuery("SELECT mangaId FROM library ORDER BY addedAt", null).use { c ->
                val ids = generateSequence { if (c.moveToNext()) c.getString(0) else null }.toList()
                assertEquals(listOf(mdA, extA, extB, malC, extD), ids)
            }
            fun count(table: String) = db.rawQuery("SELECT COUNT(*) FROM `$table`", null).use { it.moveToFirst(); it.getInt(0) }
            assertEquals(4, count("chapter_progress"))
            assertEquals(3, count("history"))
            assertEquals(7, count("mal_links"))
            assertEquals(1, count("downloads"))
            assertEquals(1, count("work_refs"))
            db.rawQuery("SELECT name FROM sqlite_master WHERE name = 'works'", null).use { assertFalse(it.moveToFirst()) }
            db.rawQuery("PRAGMA table_info(library)", null).use { c ->
                val columns = generateSequence { if (c.moveToNext()) c.getString(1) else null }.toList()
                assertFalse("sourceId" in columns)
            }
        }
    }

    /** Antes de migrar se guarda una copia exacta de la v8; con la v9 ya hecha (o sin base de datos), no. */
    @Test fun copiesTheDatabaseBeforeMigrating() {
        assertNull(PreMigrationCopy.copyIfNeeded(context, "no-existe.db", 9))
        createV8("copia.db")
        val copy = PreMigrationCopy.copyIfNeeded(context, "copia.db", 9)!!
        assertTrue(copy.name.startsWith("copia-v8-"))
        assertEquals(listOf(copy), PreMigrationCopy.list(context))
        SQLiteDatabase.openDatabase(copy.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            assertEquals(8, db.version)
            db.rawQuery("SELECT COUNT(*) FROM library", null).use { it.moveToFirst(); assertEquals(5, it.getInt(0)) }
        }
        openRoom("copia.db").apply { openHelper.writableDatabase; close() }
        assertNull(PreMigrationCopy.copyIfNeeded(context, "copia.db", 9))
        assertEquals(1, PreMigrationCopy.list(context).size)
    }

    /**
     * Etapa C (copia protegida que no se podía restaurar): los datos de una copia protegida de la v8 se
     * recuperan uniéndolos con los actuales; la copia no se toca y no se borra nada de lo actual.
     */
    @Test fun recoversDataFromAProtectedCopy() = runBlocking {
        createV8("vieja.db")
        val copy = PreMigrationCopy.copyIfNeeded(context, "vieja.db", 14)!!
        val before = copy.readBytes().contentHashCode()
        val current = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        try {
            // Lo que ya hay en el móvil no se pierde.
            val mine = WorkStore(current).ensure("md-propia", "Mía")
            current.libraryDao().upsert(com.mangamanhwa.app.data.local.LibraryEntity(mine, "Mía", null, "ko", "READING", 1, 1, sourceId = "md-propia"))
            val client = okhttp3.OkHttpClient()
            val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
            val backups = com.mangamanhwa.app.data.backup.BackupManager(
                context, current, SettingsRepository(context),
                com.mangamanhwa.app.data.extensions.ExtensionManager(context, com.mangamanhwa.app.data.extensions.ExtensionRepoClient(client, json), client),
            )
            val data = backups.readDatabaseCopy(copy)
            assertNull("ni ajustes ni extensiones", data.settings)
            assertEquals(5, data.library.size)
            val report = backups.restoreData(data)
            assertEquals(5, report.library.added)
            assertEquals(6, current.libraryDao().getAll().size)
            assertNotNull(current.libraryDao().get(mine))
            assertEquals("la copia protegida no cambia", before, copy.readBytes().contentHashCode())
            assertTrue("no queda el duplicado temporal", context.databaseList().none { it.startsWith("recuperar-") })
        } finally {
            current.close()
        }
    }

    /** Una referencia nunca da dos obras, y añadir otra de otra obra no la mueve (no se une nada). */
    @Test fun oneIdentityManyProviders() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        try {
            val works = WorkStore(db)
            val a = works.ensure(mdA, "Obra A")
            assertEquals(a, works.ensure(mdA, "Otro título"))
            assertTrue(works.attach(a, extA))
            assertTrue(works.attach(a, "mal:100"))
            assertEquals(a, works.workIdOf(extA))
            // La de mayor prioridad es la preferida para leer; MyAnimeList no es una fuente de lectura.
            assertEquals(mdA, works.readRef(a))
            assertTrue(works.attach(a, extA, prefer = true))
            assertEquals(extA, works.readRef(a))
            assertEquals(100, works.malRef(a))
            // Otra obra no puede quedarse con una referencia ajena.
            val b = works.ensure(extB, "Obra B")
            assertFalse(works.attach(b, extA))
            assertEquals(a, works.workIdOf(extA))
            assertEquals(2, db.workDao().allWorks().size)
            // Cambiar título o portada no cambia la identidad.
            works.updateInfo(a, "Título nuevo", "https://portadas.test/nueva.jpg", null)
            assertEquals(a, works.workIdOf(mdA))
            assertEquals("Título nuevo", works.work(a)!!.title)
        } finally {
            db.close()
        }
    }

    private fun chapter(id: String, number: String?, volume: String?) =
        Chapter(id = id, mangaId = "src", number = number, title = null, volume = volume, language = "es", pages = 10, publishedAt = null, groups = emptyList())

    private fun done(id: String, number: String?, completed: Boolean = true, page: Int = 9) =
        ChapterProgressEntity(id, "w:x", number, page, 10, completed, 1, sourceId = "old")

    /**
     * Prueba 11 (equivalencia): al cambiar de fuente solo se marca lo seguro. Mismo número sin
     * volúmenes contradictorios: sí. Volumen distinto, número repetido en varios volúmenes, capítulos
     * sin número o a medias: no (lo leído a medias nunca se da por terminado ni se copia su página).
     */
    @Test fun chapterEquivalenceOnlyWhenClear() {
        val doneRows = listOf(
            done("o1", "1"), done("o2", "2"), done("o3", "3"), done("o4", "4", completed = false, page = 5),
            done("o5", null), done("o6", "6"), done("o7", "7"),
        )
        val oldVolumes = mapOf("o1" to "1", "o2" to "1", "o6" to null, "o7" to "2")
        val target = listOf(
            chapter("n1", "1", "1"),
            chapter("n2", "2", "2"), // otro volumen: dudoso
            chapter("n3a", "3", "1"), chapter("n3b", "3", "2"), // el 3 en dos volúmenes: dudoso
            chapter("n4", "4", null),
            chapter("n5", null, null),
            chapter("n6a", "6", null), chapter("n6b", "6", null), // dos versiones del mismo capítulo
            chapter("n7", "7", null),
        )
        val marked = ChapterMatch.sameChapters(doneRows, target, oldVolumes).map { it.id }
        assertEquals(listOf("n1", "n6a", "n6b", "n7"), marked)
        // Sin capítulos de la nueva fuente (no se pudieron leer), no se marca nada.
        assertTrue(ChapterMatch.sameChapters(doneRows, emptyList(), oldVolumes).isEmpty())
    }

    /** El modo de lectura elegido antes de la identidad (guardado con la fuente) se sigue usando. */
    @Test fun readerModeFallsBackToTheOldKey() = runBlocking {
        val settings = SettingsRepository(context)
        settings.setMangaReaderMode(mdA, ReaderMode.PAGED_LTR)
        assertEquals(ReaderMode.PAGED_LTR, settings.mangaReaderMode(listOf("w:nueva", mdA)))
        settings.setMangaReaderMode("w:nueva", ReaderMode.PAGED_RTL)
        assertEquals(ReaderMode.PAGED_RTL, settings.mangaReaderMode(listOf("w:nueva", mdA)))
        assertNotEquals(null, settings.mangaReaderMode(listOf(mdA)))
    }
}

package com.mangamanhwa.app.data

import androidx.room.Room
import com.mangamanhwa.app.data.backup.BackupManager
import com.mangamanhwa.app.data.collections.CollectionKind
import com.mangamanhwa.app.data.collections.CollectionStore
import com.mangamanhwa.app.data.collections.RuleCondition
import com.mangamanhwa.app.data.collections.RuleField
import com.mangamanhwa.app.data.collections.SmartRules
import com.mangamanhwa.app.data.covers.CoverOrigin
import com.mangamanhwa.app.data.covers.WorkCoverEntity
import com.mangamanhwa.app.data.extensions.ExtensionCatalog
import com.mangamanhwa.app.data.extensions.ExtensionManager
import com.mangamanhwa.app.data.extensions.ExtensionRepoClient
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.local.DATABASE_VERSION
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.data.remote.MangaDexApi
import com.mangamanhwa.app.data.works.WorkStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * M4 §28–29 (pruebas de aceptación 39–41 de §30 y la migración 25 → 26): las copias guardan colecciones, reglas,
 * exclusiones, orden y portadas elegidas a mano; se restauran en otro móvil pasando cada obra a su identidad allí,
 * sin borrar ni duplicar nada y sin pisar lo cambiado después; las copias de antes de M4 se siguen leyendo.
 * Bases de datos reales en memoria, sin red y con obras inventadas.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BackupM4Test {
    private val context = RuntimeEnvironment.getApplication()
    private lateinit var db: AppDatabase
    private lateinit var manager: ExtensionManager
    private lateinit var settings: SettingsRepository
    private var now = 1_000_000L

    @Before fun setUp() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val offline = OkHttpClient.Builder().addInterceptor { throw java.net.UnknownHostException("sin red") }.build()
        manager = ExtensionManager(context, ExtensionRepoClient(offline, Json), offline).also { it.start() }
        withTimeout(20_000) { manager.ready.first { it } }
        MangaRepository(MangaDexApi(offline, Json), db, ExtensionCatalog(manager))
        settings = SettingsRepository(context)
    }

    @After fun tearDown() {
        db.close()
    }

    private suspend fun work(db: AppDatabase, ref: String, title: String): String {
        val id = WorkStore(db).ensure(ref, title, null, "ko")
        db.libraryDao().upsert(LibraryEntity(id, title, null, "ko", ReadingStatus.READING.name, 1, 1, latestChapter = 10.0, sourceId = ref))
        return id
    }

    private fun cond(field: RuleField, vararg values: String, min: Double? = null) = RuleCondition(field.name, values.toList(), min, null, false)

    /** Un móvil con dos manuales (una ordenada a mano), una inteligente con una exclusión y una portada elegida. */
    private suspend fun phone(): Map<String, String> {
        val a = work(db, "md1", "Obra Uno")
        val b = work(db, "md2", "Obra Dos")
        val c = work(db, "md3", "Obra Tres")
        val store = CollectionStore(db) { now }
        val fav = store.create("Favoritas", CollectionKind.MANUAL, "Para releer", icon = "heart", color = 0xFFE57373)
        store.addWorks(fav, listOf(a, b, c))
        store.reorderWorks(fav, listOf(c, a, b))
        val other = store.create("Para después", CollectionKind.MANUAL)
        store.addWorks(other, listOf(b))
        val smart = store.create("Las mejores", CollectionKind.SMART, rules = SmartRules(false, listOf(cond(RuleField.RATING, min = 8.0), cond(RuleField.FORMAT, "Manhwa"))))
        store.exclude(smart, listOf(b))
        store.setSort(smart, "TITLE", true)
        db.coverDao().upsert(WorkCoverEntity(a, "https://example.org/portada-uno.jpg", CoverOrigin.USER.name, manual = true, updatedAt = now))
        return mapOf("a" to a, "b" to b, "c" to c, "fav" to fav, "other" to other, "smart" to smart)
    }

    // ---- 40: copia y restauración de colecciones, reglas, exclusiones, orden y portadas ----

    @Test fun t40_backupRestoresCollectionsAndRules() = runBlocking {
        val ids = phone()
        val backups = BackupManager(context, db, settings, manager)
        val text = backups.encode(backups.build(full = true))
        assertTrue(text.contains("\"collections\""))
        assertTrue(text.contains("\"collectionWorks\""))
        assertTrue(text.contains("\"collectionExclusions\""))
        assertTrue(text.contains("\"manualCovers\""))
        val decoded = backups.decode(text)

        // Otro móvil donde «Obra Dos» ya existe con otra identidad: la copia la reconoce por su referencia.
        val other = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        try {
            val there = work(other, "md2", "Obra Dos")
            val report = BackupManager(context, other, settings, manager).restoreData(decoded)
            assertEquals(3, report.collections)
            assertEquals(1, report.covers)
            assertTrue(report.lines().contains("3 colecciones recuperadas"))
            assertTrue(report.lines().contains("1 portada elegida por ti recuperada"))
            val a = other.workDao().ref("md1")!!.workId
            val c = other.workDao().ref("md3")!!.workId
            val dao = other.collectionDao()
            val store = CollectionStore(other)
            // Mismo nombre, descripción, icono, color y reglas; mismo orden manual, con la identidad de este móvil.
            val fav = store.get(ids.getValue("fav"))!!
            assertEquals("Para releer", fav.description)
            assertEquals("heart", fav.icon)
            assertEquals(0xFFE57373, fav.color)
            assertEquals(listOf(c, a, there), dao.worksOf(fav.id).sortedBy { it.position }.map { it.workId })
            assertEquals(listOf(there), dao.worksOf(ids.getValue("other")).map { it.workId })
            val smart = store.get(ids.getValue("smart"))!!
            assertEquals(CollectionStore(db).get(ids.getValue("smart"))!!.smartRules, smart.smartRules)
            assertEquals("TITLE", smart.sort)
            assertEquals(listOf(there), dao.allExclusions().map { it.workId })
            assertEquals(listOf("Favoritas", "Para después", "Las mejores"), store.all().map { it.name })
            // La portada elegida vuelve como elegida (y la Biblioteca la muestra).
            val cover = other.coverDao().get(a)!!
            assertTrue(cover.manual)
            assertEquals("https://example.org/portada-uno.jpg", other.libraryDao().get(a)!!.coverUrl)
        } finally {
            other.close()
        }
    }

    // ---- 41: sin duplicados, sin borrar y sin pisar lo más reciente ----

    @Test fun t41_restoreNeverDuplicatesNorOverwritesNewer() = runBlocking {
        val ids = phone()
        val backups = BackupManager(context, db, settings, manager)
        val decoded = backups.decode(backups.encode(backups.build(full = true)))
        val store = CollectionStore(db) { now }
        // Restaurar en el mismo móvil: nada se duplica.
        backups.restoreData(decoded)
        backups.restoreData(decoded)
        assertEquals(3, store.all().size)
        assertEquals(3, db.collectionDao().worksOf(ids.getValue("fav")).size)
        assertEquals(1, db.collectionDao().allExclusions().size)
        // Después de la copia: se quita una obra, se recupera la excluida y se crea otra colección.
        now += 60_000
        store.removeWorks(ids.getValue("fav"), listOf(ids.getValue("a")))
        store.restoreExcluded(ids.getValue("smart"), listOf(ids.getValue("b")))
        store.edit(ids.getValue("fav"), name = "Favoritas 2026")
        store.create("Nueva", CollectionKind.MANUAL)
        db.coverDao().upsert(WorkCoverEntity(ids.getValue("a"), "https://example.org/otra.jpg", CoverOrigin.USER.name, manual = true, updatedAt = now))
        val report = backups.restoreData(decoded)
        assertEquals(0, report.collections)
        assertEquals(0, report.covers)
        // La copia (más antigua) no deshace lo cambiado ni borra la colección nueva.
        assertEquals("Favoritas 2026", store.get(ids.getValue("fav"))!!.name)
        assertEquals(listOf(ids.getValue("c"), ids.getValue("b")), db.collectionDao().worksOf(ids.getValue("fav")).sortedBy { it.position }.map { it.workId })
        assertTrue(db.collectionDao().allExclusions().isEmpty())
        assertEquals(4, store.all().size)
        assertEquals("https://example.org/otra.jpg", db.coverDao().get(ids.getValue("a"))!!.url)
        // Una copia sobre una colección que existe en el móvil y es más nueva en la copia: se actualiza sin repetir.
        val newer = decoded.copy(collections = decoded.collections.map { if (it.id == ids.getValue("other")) it.copy(name = "Para después (copia)", updatedAt = now + 99_000) else it })
        assertEquals(1, backups.restoreData(newer).collections)
        assertEquals("Para después (copia)", store.get(ids.getValue("other"))!!.name)
        assertEquals(1, db.collectionDao().worksOf(ids.getValue("other")).size)
        assertEquals(4, store.all().size)
    }

    // ---- 39: copias de antes de M4 ----

    @Test fun t39_oldBackupsStillRestore() = runBlocking {
        val ids = phone()
        val backups = BackupManager(context, db, settings, manager)
        val text = backups.encode(backups.build(full = true))
        // Una copia de antes de M4: la misma, sin ninguno de los campos nuevos.
        val m4 = setOf("collections", "collectionWorks", "collectionExclusions", "manualCovers")
        val json = kotlinx.serialization.json.Json.parseToJsonElement(text) as kotlinx.serialization.json.JsonObject
        val old = kotlinx.serialization.json.JsonObject(json.filterKeys { it !in m4 }).toString()
        assertFalse(old.contains("\"collections\""))
        assertFalse(old.contains("\"manualCovers\""))
        val legacy = backups.decode(old)
        assertTrue(legacy.collections.isEmpty())
        // En este móvil: no quita ninguna colección.
        val report = backups.restoreData(legacy)
        assertEquals(0, report.collections)
        assertEquals(3, CollectionStore(db).all().size)
        assertNotNull(db.coverDao().get(ids.getValue("a")))
        // En un móvil nuevo: restaura la Biblioteca y no inventa colecciones.
        val other = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        try {
            BackupManager(context, other, settings, manager).restoreData(legacy)
            assertNotNull(other.workDao().ref("md1"))
            assertTrue(other.collectionDao().all().isEmpty())
        } finally {
            other.close()
        }
    }

    // ---- Migración 25 → 26: solo añade ----

    @Test fun migration25To26OnlyAdds() = runBlocking {
        val name = "migration-v26-test.db"
        context.deleteDatabase(name)
        Room.databaseBuilder(context, AppDatabase::class.java, name).build().apply {
            libraryDao().upsert(LibraryEntity("w:1", "Obra Uno", "https://example.org/c.jpg", "ko", ReadingStatus.READING.name, 1, 1))
            progressDao().upsert(com.mangamanhwa.app.data.local.ChapterProgressEntity("c1", "w:1", "1", 3, 4, true, 5))
            openHelper.writableDatabase.apply {
                execSQL("DROP TABLE work_covers")
                execSQL("DROP TABLE collections")
                execSQL("DROP TABLE collection_works")
                execSQL("DROP TABLE collection_exclusions")
                version = 25
            }
            close()
        }
        val migrated = Room.databaseBuilder(context, AppDatabase::class.java, name).addMigrations(AppDatabase.MIGRATION_25_26).build()
        try {
            assertEquals(DATABASE_VERSION, migrated.openHelper.readableDatabase.version)
            assertEquals(26, DATABASE_VERSION)
            assertEquals("https://example.org/c.jpg", migrated.libraryDao().get("w:1")!!.coverUrl)
            assertTrue(migrated.progressDao().get("c1")!!.completed)
            assertTrue(migrated.collectionDao().all().isEmpty())
            assertTrue(migrated.coverDao().manual().isEmpty())
            val id = CollectionStore(migrated).create("Prueba", CollectionKind.MANUAL)
            assertEquals(1, CollectionStore(migrated).addWorks(id, listOf("w:1")))
        } finally {
            migrated.close()
            context.deleteDatabase(name)
        }
    }
}

package com.mangamanhwa.app.data

import androidx.room.Room
import com.mangamanhwa.app.data.backup.BackupManager
import com.mangamanhwa.app.data.backup.ShioriBackup
import com.mangamanhwa.app.data.extensions.AvailableExtension
import com.mangamanhwa.app.data.extensions.ExtensionManager
import com.mangamanhwa.app.data.extensions.ExtensionRecord
import com.mangamanhwa.app.data.extensions.ExtensionRepoClient
import com.mangamanhwa.app.data.extensions.RepoState
import com.mangamanhwa.app.data.extensions.SavedRepo
import com.mangamanhwa.app.data.extensions.SourcesConfig
import com.mangamanhwa.app.data.extensions.SpanishVariant
import com.mangamanhwa.app.data.extensions.mergeAvailable
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.backup.mergeMalLink
import com.mangamanhwa.app.data.local.ChapterProgressEntity
import com.mangamanhwa.app.data.local.HistoryEntity
import com.mangamanhwa.app.data.mal.MalClient
import com.mangamanhwa.app.data.mal.MalLinkEntity
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.data.local.ReadingTimeEntity
import com.mangamanhwa.app.data.works.WorkStore
import com.mangamanhwa.app.data.backup.BackupFrequency
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class BackupTest {
    private val context = RuntimeEnvironment.getApplication()
    private lateinit var db: AppDatabase
    private val json = Json { ignoreUnknownKeys = true }

    /** Repositorios falsos: "buena" firma con la llave aaaa, "cambiada" ahora firma con otra. */
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val url = chain.request().url.toString()
        val body = when {
            url.endsWith("/index.pb") -> null
            url.endsWith("/index.min.json") ->
                """[{"name":"Tachiyomi: Fuente","pkg":"eu.kanade.tachiyomi.extension.es.fuente","apk":"fuente.apk",
                    "code":3,"version":"1.4.3","nsfw":0,"sources":[{"id":"1","name":"Fuente","lang":"es","baseUrl":"https://x"}]}]"""
            url.endsWith("/repo.json") && "cambiada" in url ->
                """{"meta":{"name":"Cambiada","signingKeyFingerprint":"bbbb"}}"""
            url.endsWith("/repo.json") -> """{"meta":{"name":"Buena","signingKeyFingerprint":"AA:AA"}}"""
            else -> null
        }
        Response.Builder()
            .request(chain.request())
            .protocol(Protocol.HTTP_1_1)
            .code(if (body == null) 404 else 200)
            .message("")
            .body((body ?: "").toResponseBody("application/json".toMediaType()))
            .build()
    }.build()

    private fun manager() = ExtensionManager(context, ExtensionRepoClient(client, json), client)

    @Before fun setUp() {
        context.getSharedPreferences("extensions", 0).edit().clear().commit()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    }

    @After fun tearDown() = db.close()

    @Test fun reposAreSavedWithFavoritesAndSurviveRestart() = runBlocking {
        val first = manager()
        first.addRepo("https://repo.buena.test/index.min.json")
        first.setFavorite("https://repo.buena.test", true)
        first.setVariants(setOf(SpanishVariant.LATAM))

        // Otra instancia = Shiori reiniciada o actualizada: todo sigue ahí.
        val second = manager()
        val repo = second.repos.value.single()
        assertEquals("https://repo.buena.test", repo.url)
        assertEquals("Buena", repo.info?.name)
        assertTrue(repo.favorite)
        assertEquals(setOf(SpanishVariant.LATAM), second.variants.value)
        assertFalse(second.allowsLang("es"))
        assertTrue(second.allowsLang("es-419"))

        val config = second.exportConfig()
        assertEquals(listOf(SavedRepo("https://repo.buena.test", "Buena", "aaaa", favorite = true)), config.repos)
        assertEquals(listOf("LATAM"), config.variants)
    }

    @Test fun oldSingleRepoSettingIsKept() {
        context.getSharedPreferences("extensions", 0).edit().putString("repo_url", "https://viejo.test").commit()
        assertEquals(listOf("https://viejo.test"), manager().repos.value.map { it.url })
    }

    @Test fun importChecksTheRepositoryKey() = runBlocking {
        val manager = manager()
        val report = manager.importConfig(
            SourcesConfig(
                repos = listOf(
                    SavedRepo("https://repo.buena.test", "Buena", "aaaa", favorite = true),
                    // Al hacer la copia firmaba con "aaaa"; ahora con "bbbb": no se añade.
                    SavedRepo("https://repo.cambiada.test", "Cambiada", "aaaa"),
                ),
                extensions = listOf(ExtensionRecord("no.existe", "Inexistente", "https://repo.buena.test")),
                variants = listOf("SPAIN"),
            ),
        )
        assertEquals(1, report.reposAdded)
        assertEquals(listOf("Cambiada"), report.untrustedRepos)
        assertEquals(listOf("Inexistente"), report.notFound)
        assertEquals(listOf("https://repo.buena.test"), manager.repos.value.map { it.url })
        assertTrue(manager.repos.value.single().favorite)
        assertEquals(setOf(SpanishVariant.SPAIN), manager.variants.value)
        assertTrue(report.summary.contains("llave de firma cambió"))
    }

    @Test fun favoriteRepoWinsOnTies() {
        fun ext(repo: String, code: Long) = AvailableExtension("X", "pkg.x", "u", null, "1.4", code, "1.4.$code", false, emptyList(), repo)
        val normal = RepoState(url = "a", available = listOf(ext("a", 2)))
        val favorite = RepoState(url = "b", available = listOf(ext("b", 2)), favorite = true)
        assertEquals("b", mergeAvailable(listOf(normal, favorite)).single().repoUrl)
        val newer = RepoState(url = "c", available = listOf(ext("c", 5)))
        assertEquals("c", mergeAvailable(listOf(favorite, newer)).single().repoUrl)
    }

    @Test fun backupRoundTripAndMerge() = runBlocking {
        val backups = BackupManager(context, db, SettingsRepository(context), manager())
        db.libraryDao().upsert(entry("m1", updatedAt = 10, status = "READING"))
        db.progressDao().upsert(progress("c1", page = 5, completed = false, at = 100))
        db.statsDao().upsertDay(ReadingTimeEntity(1, 5_000))

        val copy = backups.decode(backups.encode(backups.build(full = true)))
        assertTrue(copy.isFull)
        assertEquals(1, copy.library.size)

        // En el móvil ya había cosas: se queda lo más reciente de cada lado.
        db.clearAllTables()
        db.libraryDao().upsert(entry("m1", updatedAt = 50, status = "COMPLETED"))
        db.progressDao().upsert(progress("c1", page = 1, completed = true, at = 50))
        db.statsDao().upsertDay(ReadingTimeEntity(1, 1_000))
        backups.restoreData(copy)

        assertEquals("COMPLETED", db.libraryDao().get(w("m1"))!!.status)
        val p = db.progressDao().get("c1")!!
        assertEquals(5, p.lastPage)
        assertTrue(p.completed)
        assertEquals(5_000L, db.statsDao().getAllReadingTime().single().millis)
    }

    /** Las correcciones manuales de formato van en la copia (también de obras fuera de la biblioteca). */
    @Test fun formatCorrectionsTravelInTheBackup() = runBlocking {
        val backups = BackupManager(context, db, SettingsRepository(context), manager())
        db.formatDao().upsert(listOf(
            FormatOverrideEntity("ext:1:/comic", "INCOMPATIBLE", 10),
            FormatOverrideEntity("ext:1:/obra", "MANHWA", 10),
        ))
        val copy = backups.decode(backups.encode(backups.build(full = true)))
        assertEquals(2, copy.formatOverrides.size)

        // En el móvil, la corrección que ya había manda; la que falta se añade.
        db.clearAllTables()
        db.formatDao().upsert(listOf(FormatOverrideEntity("ext:1:/obra", "MANGA", 50)))
        backups.restoreData(copy)
        val now = db.formatDao().overrides().associate { it.mangaId to it.format }
        assertEquals(mapOf("ext:1:/comic" to "INCOMPATIBLE", "ext:1:/obra" to "MANGA"), now)

        // Una copia de antes (sin el campo) se sigue leyendo.
        val tree = kotlinx.serialization.json.JsonObject(json.parseToJsonElement(backups.encode(copy)).let { it as kotlinx.serialization.json.JsonObject } - "formatOverrides")
        val old = backups.decode(tree.toString())
        assertTrue(old.formatOverrides.isEmpty())
    }

    /**
     * Auditoría v1.0.74 §8: los tipos de capítulo corregidos a mano y el «Sí es» / «No es» de cada fuente
     * van en la copia. Al restaurar se añaden los que faltan (los del móvil mandan) y una copia de antes,
     * sin esos campos, se sigue restaurando igual.
     */
    @Test fun chapterAndSourceCorrectionsTravelInTheBackup() = runBlocking {
        val kinds = com.mangamanhwa.app.data.works.ChapterKindOverrides
        val refs = com.mangamanhwa.app.data.works.RefMetaStore(db)
        context.getSharedPreferences("chapter_kind_overrides", 0).edit().clear().commit()
        kinds.init(context)
        val backups = BackupManager(context, db, SettingsRepository(context), manager())
        kinds.set("ext:1:/cap-142", com.mangamanhwa.app.data.works.ChapterKind.TEXT)
        kinds.set("ext:1:/aviso", com.mangamanhwa.app.data.works.ChapterKind.NOTICE)
        refs.setVerdict("ext:2:/novela", com.mangamanhwa.app.data.works.MatchLevel.INCOMPATIBLE)
        refs.setVerdict("ext:3:/comic", com.mangamanhwa.app.data.works.MatchLevel.CONFIRMED)
        val copy = backups.decode(backups.encode(backups.build(full = true)))
        assertEquals(mapOf("ext:1:/cap-142" to "TEXT", "ext:1:/aviso" to "NOTICE"), copy.chapterKinds)
        assertEquals(mapOf("ext:2:/novela" to "INCOMPATIBLE", "ext:3:/comic" to "CONFIRMED"), copy.sourceVerdicts)

        // Otro móvil: ya tiene una corrección propia de ese aviso y de esa fuente (mandan las suyas).
        db.clearAllTables()
        context.getSharedPreferences("chapter_kind_overrides", 0).edit().clear().commit()
        kinds.init(context)
        kinds.set("ext:1:/aviso", com.mangamanhwa.app.data.works.ChapterKind.NARRATIVE)
        refs.setVerdict("ext:3:/comic", com.mangamanhwa.app.data.works.MatchLevel.UNCERTAIN)
        val report = backups.restoreData(copy)
        assertEquals(com.mangamanhwa.app.data.works.ChapterKind.TEXT, kinds.of("ext:1:/cap-142"))
        assertEquals(com.mangamanhwa.app.data.works.ChapterKind.NARRATIVE, kinds.of("ext:1:/aviso"))
        assertEquals(mapOf("ext:2:/novela" to "INCOMPATIBLE", "ext:3:/comic" to "UNCERTAIN"), refs.verdicts())
        assertEquals(2, report.corrections)
        assertTrue(report.lines().toString(), report.lines().any { it.startsWith("2 correcciones tuyas") })
        // Persisten al reiniciar (se releen del móvil).
        kinds.init(context)
        assertEquals(com.mangamanhwa.app.data.works.ChapterKind.TEXT, kinds.of("ext:1:/cap-142"))

        // Restaurarla otra vez no cambia nada; una copia de antes (sin los campos) se sigue leyendo.
        assertEquals(0, backups.restoreData(copy).corrections)
        val tree = kotlinx.serialization.json.JsonObject(
            (json.parseToJsonElement(backups.encode(copy)) as kotlinx.serialization.json.JsonObject) - "chapterKinds" - "sourceVerdicts",
        )
        val old = backups.decode(tree.toString())
        assertTrue(old.chapterKinds.isEmpty() && old.sourceVerdicts.isEmpty())
        assertEquals(0, backups.restoreData(old).corrections)
        context.getSharedPreferences("chapter_kind_overrides", 0).edit().clear().commit()
        kinds.init(context)
    }

    /**
     * Prueba 14: una copia nueva (formato 3, con identidades) en un móvil donde la obra ya existe con
     * otra identidad: se reconoce por sus referencias, sin duplicar; restaurarla dos veces no cambia
     * nada. Una copia de una versión futura se rechaza sin tocar nada.
     */
    @Test fun restoresNewFormatOntoExistingWorks() = runBlocking {
        val other = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val copy = try {
            val ws = WorkStore(other)
            val a = ws.ensure("m1", "Obra A")
            ws.attach(a, "ext:7:/a", prefer = true)
            ws.attach(a, "mal:100")
            val c = ws.ensure("mal:300", "Obra C")
            other.libraryDao().upsert(LibraryEntity(a, "Obra A", null, "ko", "READING", 1, 100, sourceId = "ext:7:/a"))
            other.libraryDao().upsert(LibraryEntity(c, "Obra C", null, "ko", "COMPLETED", 1, 100))
            other.progressDao().upsert(ChapterProgressEntity("e1", a, "1", 4, 10, false, 100, sourceId = "ext:7:/a"))
            other.progressDao().upsert(ChapterProgressEntity("c1", a, "1", 10, 10, true, 50, sourceId = "m1"))
            other.malLinkDao().upsert(MalLinkEntity(a, 100, "Obra A", 1, 1, malScore = 8, account = 1))
            other.malLinkDao().upsert(MalLinkEntity(c, 300, "Obra C", 12, 1, malScore = 9, account = 1))
            // Bloque 3: un alias del usuario viaja con la copia.
            other.workTitleDao().upsert(com.mangamanhwa.app.data.works.WorkTitleEntity(a, "obraalfa", "Obra Alfa", "USER", 1))
            BackupManager(context, other, SettingsRepository(context), manager()).build(full = true)
        } finally {
            other.close()
        }
        val backups = BackupManager(context, db, SettingsRepository(context), manager())
        val decoded = backups.decode(backups.encode(copy))
        assertEquals(ShioriBackup.FORMAT, decoded.format)

        // En este móvil "m1" ya es una obra, con otra identidad.
        val mine = w("m1")
        db.libraryDao().upsert(entry("m1", updatedAt = 10, status = "PLANNED"))
        val first = backups.restoreData(decoded)
        val second = backups.restoreData(decoded)
        // Lo examinado no se presenta como restaurado: la segunda vez todo estaba ya al día.
        assertEquals(decoded.library.size, first.library.found)
        assertEquals(decoded.library.size, first.library.added + first.library.updated)
        assertEquals(0, second.library.added + second.library.updated)
        assertEquals(decoded.library.size, second.library.upToDate)
        assertEquals(0, second.progress.added + second.progress.updated)
        assertTrue(second.lines().first().endsWith("ya estaban al día"))

        val works = WorkStore(db)
        assertEquals(2, db.workDao().allWorks().size)
        assertEquals(2, db.libraryDao().getAll().size)
        val a = db.libraryDao().get(mine)!!
        assertEquals("READING", a.status)
        assertEquals("ext:7:/a", a.sourceId)
        assertEquals(mine, works.workIdOf("ext:7:/a"))
        assertEquals(mine, works.workIdOf("mal:100"))
        db.progressDao().get("e1")!!.let {
            assertEquals(mine, it.mangaId); assertEquals("ext:7:/a", it.sourceId); assertEquals(4, it.lastPage)
        }
        assertEquals("m1", db.progressDao().get("c1")!!.sourceId)
        db.malLinkDao().get(mine)!!.let { assertEquals(8, it.malScore); assertEquals(1, it.account) }
        val c = works.workIdOf("mal:300")!!
        assertEquals(null, db.libraryDao().get(c)!!.sourceId)
        assertEquals(12, db.malLinkDao().get(c)!!.malChaptersRead)
        // El alias queda en la obra de este móvil, una sola vez aunque se restaure dos veces.
        assertEquals(listOf("Obra Alfa"), db.workTitleDao().of(mine).map { it.title })

        val future = backups.encode(copy.copy(format = ShioriBackup.FORMAT + 1))
        try {
            backups.decode(future)
            fail("Una copia de una versión más nueva no se restaura")
        } catch (e: java.io.IOException) {
            assertTrue(e.message!!.contains("más nueva"))
        }
    }

    /**
     * Bloque 3: el botón +18 está apagado al empezar, se recuerda (y va en las copias como ajuste), y
     * no puede encenderse sin la edad confirmada; al retirar el permiso se apaga.
     */
    @Test fun adultButtonIsRemembered() = runBlocking {
        val settings = SettingsRepository(context)
        try {
            assertFalse(settings.current().showAdult)
            settings.setShowAdult(true)
            assertFalse(settings.current().showAdult)
            settings.setAdultContent(true)
            settings.setShowAdult(true)
            // Otra sesión (la app reiniciada) lo lee igual.
            assertTrue(SettingsRepository(context).current().showAdult)
            assertTrue(settings.exportAll().containsKey("show_adult"))
            settings.setAdultContent(false)
            assertFalse(settings.current().showAdult)
            assertFalse(ContentPrefs.showAdult.value)
        } finally {
            settings.setAdultContent(false)
            ContentPrefs.adult.value = false
            ContentPrefs.showAdult.value = false
        }
    }

    /** Copia antigua (formato 2, sin identidades) en un móvil que ya tiene esa obra: es la misma. */
    @Test fun oldFormatMapsToTheExistingWork() = runBlocking {
        val mine = w("m1")
        db.libraryDao().upsert(entry("m1", updatedAt = 10, status = "PLANNED"))
        val old = """{"app":"${ShioriBackup.APP_ID}","format":2,"createdAt":1,"appVersion":"1.0.45",
            "library":[{"mangaId":"m1","title":"m1","coverUrl":null,"originalLanguage":"ko","status":"COMPLETED","addedAt":1,"updatedAt":99}],
            "progress":[{"chapterId":"c9","mangaId":"m1","chapterNumber":"9","lastPage":3,"totalPages":10,"completed":false,"updatedAt":5}],
            "malLinks":[{"mangaId":"m1","malId":7,"malTitle":"m1","malChaptersRead":3,"checkedAt":1}]}"""
        val backups = BackupManager(context, db, SettingsRepository(context), manager())
        backups.restoreData(backups.decode(old))
        assertEquals(1, db.workDao().allWorks().size)
        assertEquals("COMPLETED", db.libraryDao().get(mine)!!.status)
        assertEquals("m1", db.libraryDao().get(mine)!!.sourceId)
        assertEquals(mine, db.progressDao().get("c9")!!.mangaId)
        assertEquals("m1", db.progressDao().get("c9")!!.sourceId)
        assertEquals(7, db.malLinkDao().get(mine)!!.malId)
        assertEquals(mine, WorkStore(db).workIdOf("mal:7"))
    }

    /**
     * Retención: al escribir una copia automática se conservan las N más recientes (según Ajustes) y
     * solo se borran automáticas. Manuales, archivos guardados a mano, sin clasificar y copias previas a
     * una migración no se tocan. Nunca dos automáticas del mismo día.
     */
    @Test fun keepsOnlyTheNewestAutomaticBackups() = runBlocking {
        val dir = java.io.File(context.filesDir, "backups").apply { deleteRecursively(); mkdirs() }
        val dbCopies = java.io.File(context.filesDir, com.mangamanhwa.app.data.local.PreMigrationCopy.FOLDER).apply { deleteRecursively(); mkdirs() }
        val day = 86_400_000L
        val old = System.currentTimeMillis() - 30 * day
        (1..5).forEach { i -> java.io.File(dir, "shiori-auto-viejo-$i.json").apply { writeText("{}"); setLastModified(old + i * day) } }
        val others = listOf("shiori-manual-a.json", "shiori-copia-b.json", "shiori-otra-cosa.json").map {
            java.io.File(dir, it).apply { writeText("{}"); setLastModified(old) }
        }
        val preMigration = java.io.File(dbCopies, "manga-v8-1.db").apply { writeText("db"); setLastModified(old) }
        // Un archivo que no es de Shiori en la misma carpeta: nunca se toca.
        val foreign = java.io.File(dir, "foto.jpg").apply { writeText("x"); setLastModified(old) }
        val settings = SettingsRepository(context)
        settings.setBackupKeep(3)
        settings.setBackupFrequency(com.mangamanhwa.app.data.backup.BackupFrequency.DAILY)
        db.libraryDao().upsert(entry("m1", updatedAt = 10, status = "READING"))
        val backups = BackupManager(context, db, settings, manager())

        val written = backups.runScheduled()!!
        assertEquals(com.mangamanhwa.app.data.backup.BackupKind.AUTO, written.kind)
        val autos = backups.listBackups().filter { it.kind == com.mangamanhwa.app.data.backup.BackupKind.AUTO }.map { it.name }
        assertEquals(listOf(written.name, "shiori-auto-viejo-5.json", "shiori-auto-viejo-4.json"), autos)
        others.forEach { assertTrue(it.name, it.exists()) }
        assertTrue(preMigration.exists())
        assertTrue(foreign.exists())
        // Ya hay una de hoy: no se hace otra.
        assertEquals(null, backups.runScheduled())
        // Las manuales se hacen siempre y no cuentan para la retención.
        val manual = backups.write(com.mangamanhwa.app.data.backup.BackupKind.MANUAL)!!
        val listed = backups.listBackups()
        assertEquals(3, listed.count { it.kind == com.mangamanhwa.app.data.backup.BackupKind.AUTO })
        listed.first { it.name == manual.name }.let {
            assertEquals(com.mangamanhwa.app.data.backup.BackupKind.MANUAL, it.kind)
            assertEquals(ShioriBackup.FORMAT, it.format)
        }
        listed.first { it.name == preMigration.name }.let {
            assertEquals(com.mangamanhwa.app.data.backup.BackupKind.PRE_MIGRATION, it.kind)
            assertFalse(it.restorable)
        }
        assertEquals(com.mangamanhwa.app.data.backup.BackupKind.UNKNOWN, listed.first { it.name == "shiori-otra-cosa.json" }.kind)
        dbCopies.deleteRecursively()
        Unit
    }

    /** Una por día, semana o mes; el ajuste antiguo «cada tantas horas» pasa a la frecuencia más parecida. */
    @Test fun backupFrequencyPeriods() {
        val r = com.mangamanhwa.app.data.backup.BackupRetention
        val zone = java.time.ZoneOffset.UTC
        fun at(date: String) = java.time.LocalDate.parse(date).atTime(12, 0).toInstant(zone).toEpochMilli()
        assertTrue(r.isDue(BackupFrequency.DAILY, null, at("2026-12-08"), zone))
        assertFalse(r.isDue(BackupFrequency.DAILY, at("2026-12-08"), at("2026-12-08") + 3_600_000, zone))
        assertTrue(r.isDue(BackupFrequency.DAILY, at("2026-12-07"), at("2026-12-08"), zone))
        assertFalse(r.isDue(BackupFrequency.WEEKLY, at("2026-12-07"), at("2026-12-13"), zone)) // lunes y domingo de la misma semana
        assertTrue(r.isDue(BackupFrequency.WEEKLY, at("2026-12-13"), at("2026-12-14"), zone))
        assertFalse(r.isDue(BackupFrequency.MONTHLY, at("2026-12-01"), at("2026-12-31"), zone))
        assertTrue(r.isDue(BackupFrequency.MONTHLY, at("2026-11-30"), at("2026-12-01"), zone))
        assertFalse(r.isDue(BackupFrequency.OFF, null, at("2026-12-08"), zone))
        assertEquals(BackupFrequency.DAILY, BackupFrequency.from(null, null))
        assertEquals(BackupFrequency.OFF, BackupFrequency.from(null, 0))
        assertEquals(BackupFrequency.DAILY, BackupFrequency.from(null, 12))
        assertEquals(BackupFrequency.WEEKLY, BackupFrequency.from(null, 168))
        assertEquals(BackupFrequency.MONTHLY, BackupFrequency.from("MONTHLY", 12))
        assertEquals("1.0.47" to 3, r.header("""{"app":"Shiori","format":3,"createdAt":1,"appVersion":"1.0.47","settings":{}"""))
    }

    @Test fun rejectsOtherFiles() {
        val backups = BackupManager(context, db, SettingsRepository(context), manager())
        for (text in listOf("hola", """{"app":"OtraApp"}""", """{"app":"Shiori","format":99}""")) {
            try {
                backups.decode(text)
                fail("Debía rechazar: $text")
            } catch (e: java.io.IOException) {
                // bien
            }
        }
        assertFalse(backups.decode("""{"app":"Shiori","sources":{"repos":[]}}""").isFull)
        assertEquals(ShioriBackup.FORMAT, backups.decode("""{"app":"Shiori"}""").format)
    }

    /**
     * Copia completa y restauración en un móvil vacío (simulado): vuelven la biblioteca, el progreso
     * local, el historial y el seguimiento importado de MyAnimeList. Las llaves de la cuenta nunca van.
     */
    @Test fun restoresLocalProgressAndMalTracking() = runBlocking {
        context.getSharedPreferences(MalClient.PREFS, 0).edit()
            .putString("access_sealed", "secreto-acceso").putString("refresh_sealed", "secreto-renovar").commit()
        val backups = BackupManager(context, db, SettingsRepository(context), manager())
        db.libraryDao().upsert(entry("m1", updatedAt = 10, status = "READING"))
        db.libraryDao().upsert(entry(MalIds.of(42), updatedAt = 10, status = "PAUSED"))
        db.progressDao().upsert(progress("c1", page = 9, completed = true, at = 100))
        db.historyDao().upsert(HistoryEntity("c1", w("m1"), "m1", null, "ko", "1", 9, 10, 100))
        db.malLinkDao().upsert(MalLinkEntity(w("m1"), 7, "Obra", malChaptersRead = 12, checkedAt = 5, appliedRead = 10, syncedStatus = "READING", malScore = 8))
        db.malLinkDao().upsert(MalLinkEntity(w(MalIds.of(42)), 42, "Sin fuente", malChaptersRead = 30, checkedAt = 5, syncedStatus = "PAUSED", malScore = 9))

        val text = backups.encode(backups.build(full = true))
        assertFalse("La copia no debe llevar llaves", "secreto" in text)
        val copy = backups.decode(text)
        assertEquals(ShioriBackup.FORMAT, copy.format)

        db.clearAllTables()
        backups.restoreData(copy)

        assertEquals("READING", db.libraryDao().get(w("m1"))!!.status)
        assertEquals("PAUSED", db.libraryDao().get(w(MalIds.of(42)))!!.status)
        assertTrue(db.progressDao().get("c1")!!.completed)
        assertEquals(1, db.historyDao().getAll().size)
        val link = db.malLinkDao().get(w("m1"))!!
        assertEquals(7, link.malId)
        assertEquals(12, link.malChaptersRead)
        assertEquals(10, link.appliedRead)
        assertEquals("READING", link.syncedStatus)
        assertEquals(8, link.malScore)
        assertEquals(30, db.malLinkDao().get(w(MalIds.of(42)))!!.malChaptersRead)
        context.getSharedPreferences(MalClient.PREFS, 0).edit().clear().commit()
        Unit
    }

    /** Una copia hecha con una versión anterior (formato 1, sin MyAnimeList) se sigue restaurando. */
    @Test fun restoresOldFormatWithoutMalLinks() = runBlocking {
        val backups = BackupManager(context, db, SettingsRepository(context), manager())
        db.malLinkDao().upsert(MalLinkEntity(w("m1"), 7, "Obra", malChaptersRead = 12, checkedAt = 5))
        val old = """{"app":"Shiori","format":1,"settings":{},"library":[{"mangaId":"m1","title":"m1","coverUrl":null,
            "originalLanguage":"ko","status":"READING","addedAt":1,"updatedAt":10}]}"""
        val copy = backups.decode(old)
        assertTrue(copy.malLinks.isEmpty())
        backups.restoreData(copy)
        assertEquals("READING", db.libraryDao().get(w("m1"))!!.status)
        // Lo que ya había en el móvil no se toca.
        assertEquals(12, db.malLinkDao().get(w("m1"))!!.malChaptersRead)
    }

    /** Al unir con lo que ya hay, nada de MyAnimeList baja ni se pierde. */
    @Test fun malLinkMergeNeverLosesProgress() {
        val current = MalLinkEntity("m1", 7, "Obra", malChaptersRead = 20, checkedAt = 100, appliedRead = 20, syncedStatus = "READING", malScore = 0)
        val older = MalLinkEntity("m1", 7, "Obra", malChaptersRead = 15, checkedAt = 50, appliedRead = 15, syncedStatus = "PAUSED", malScore = 9)
        val merged = mergeMalLink(current, older)!!
        assertEquals(20, merged.malChaptersRead)
        assertEquals(20, merged.appliedRead)
        assertEquals("READING", merged.syncedStatus)
        assertEquals(9, merged.malScore)
        // Un vínculo encontrado gana a "no encontrado" (malId = 0).
        val notFound = current.copy(malId = 0, malTitle = "", checkedAt = 200)
        assertEquals(7, mergeMalLink(notFound, current)!!.malId)
        // Igual que lo que hay: nada que cambiar.
        assertEquals(null, mergeMalLink(current, current))
    }

    /** El seguimiento de cuentas distintas no se mezcla al restaurar; la cuenta viaja en la copia. */
    @Test fun malLinkMergeKeepsAccountsApart() {
        val mine = MalLinkEntity("m1", 7, "Obra", malChaptersRead = 5, checkedAt = 100, account = 1)
        val other = mine.copy(malChaptersRead = 50, checkedAt = 200, account = 2)
        assertEquals(null, mergeMalLink(mine, other))
        assertEquals(null, mergeMalLink(mine, other.copy(account = null)))
        // Si en el móvil no se encontró, se toma el de la copia (con su cuenta).
        assertEquals(2, mergeMalLink(mine.copy(malId = 0, account = null), other)!!.account)
        val text = kotlinx.serialization.json.Json.encodeToString(MalLinkEntity.serializer(), other)
        assertEquals(2, kotlinx.serialization.json.Json.decodeFromString(MalLinkEntity.serializer(), text).account)
        // Copias anteriores (sin cuenta): se leen como "sin cuenta".
        val old = """{"mangaId":"m1","malId":7,"malTitle":"Obra","malChaptersRead":3,"checkedAt":1}"""
        assertEquals(null, kotlinx.serialization.json.Json { ignoreUnknownKeys = true }.decodeFromString(MalLinkEntity.serializer(), old).account)
    }

    /** La obra de Shiori de una referencia (se crea si no existe, como al leerla o guardarla). */
    private suspend fun w(id: String): String =
        com.mangamanhwa.app.data.works.WorkStore(db).let { it.workIdOf(id) ?: it.ensure(id, id) }

    private suspend fun entry(id: String, updatedAt: Long, status: String) = LibraryEntity(
        mangaId = w(id), title = id, coverUrl = null, originalLanguage = "ko", status = status,
        addedAt = 1, updatedAt = updatedAt, genres = "Acción", sourceId = id.takeIf { hasReadingSource(it) },
    )

    private suspend fun progress(id: String, page: Int, completed: Boolean, at: Long) =
        ChapterProgressEntity(id, w("m1"), "1", page, 10, completed, at, sourceId = "m1")

    /** El mensaje de restaurar: un punto al final de cada línea, nunca dos. */
    @Test fun restoreMessageHasSinglePeriods() {
        val text = com.mangamanhwa.app.data.backup.restoreMessage(
            listOf("Obras de la biblioteca: 45 en la copia · 0 nuevas", "Repositorios y extensiones: ya estaban todos; no había nada nuevo que añadir."),
        )
        assertFalse(text.contains(".."))
        assertEquals(2, text.lines().size)
        assertTrue(text.lines().all { it.endsWith(".") })
    }
}

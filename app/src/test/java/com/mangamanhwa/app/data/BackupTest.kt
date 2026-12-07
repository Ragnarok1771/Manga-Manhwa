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
import com.mangamanhwa.app.data.local.ChapterProgressEntity
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.data.local.ReadingTimeEntity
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

        assertEquals("COMPLETED", db.libraryDao().get("m1")!!.status)
        val p = db.progressDao().get("c1")!!
        assertEquals(5, p.lastPage)
        assertTrue(p.completed)
        assertEquals(5_000L, db.statsDao().getAllReadingTime().single().millis)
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

    private fun entry(id: String, updatedAt: Long, status: String) = LibraryEntity(
        mangaId = id, title = id, coverUrl = null, originalLanguage = "ko", status = status,
        addedAt = 1, updatedAt = updatedAt, genres = "Acción",
    )

    private fun progress(id: String, page: Int, completed: Boolean, at: Long) =
        ChapterProgressEntity(id, "m1", "1", page, 10, completed, at)
}

package com.mangamanhwa.app.data

import androidx.room.Room
import com.mangamanhwa.app.data.extensions.ExtensionCatalog
import com.mangamanhwa.app.data.extensions.ExtensionManager
import com.mangamanhwa.app.data.extensions.ExtensionRepoClient
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.data.remote.MangaDexApi
import com.mangamanhwa.app.data.works.Coverage
import com.mangamanhwa.app.data.works.CoverageState
import com.mangamanhwa.app.data.works.MatchLevel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Auditoría v1.0.74 §2 con la base de datos: una novela vinculada por error a un manhwa de la biblioteca
 * no hereda su formato, queda pendiente (o incompatible) en vez de confirmada, lo que dice el usuario se
 * guarda, y separarla no borra nada.
 */
@RunWith(RobolectricTestRunner::class)
class NovelRefsRepoTest {
    private val context = RuntimeEnvironment.getApplication()
    private val json = Json { ignoreUnknownKeys = true }
    private lateinit var db: AppDatabase
    private lateinit var repository: MangaRepository

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(404).message("No")
            .body("{}".toResponseBody("application/json".toMediaType())).build()
    }.build()

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val manager = ExtensionManager(context, ExtensionRepoClient(client, json), client).also { it.start() }
        runBlocking { withTimeout(20_000) { manager.ready.first { it } } }
        repository = MangaRepository(MangaDexApi(client, json), db, ExtensionCatalog(manager))
    }

    @After fun tearDown() = db.close()

    private fun counted(last: Int) = CoverageState.Counted(
        Coverage(last, 1.0, last.toDouble(), emptyList(), 0, 0, 0, 0, setOf("es"), (1..last).map { it.toDouble() }.toSet()), 1,
    )

    @Test fun linkedNovelIsJudgedByItsOwnData() = runBlocking {
        val title = "Yo maté al jugador de la academia"
        val workId = repository.works.ensure("md-comic", title)
        db.libraryDao().upsert(LibraryEntity(workId, title, null, "ko", ReadingStatus.READING.name, 1, 1, sourceId = "md-comic"))
        repository.works.attach(workId, "ext:9:novela")
        // El usuario marcó la obra como manhwa: se copia a todas sus fuentes (también a la novela).
        repository.formats.setManual(workId, WorkFormat.MANHWA)
        assertEquals(WorkFormat.MANHWA, repository.formats.resolve("ext:9:novela", null))
        repository.refMeta.recordDetails("md-comic", title, emptyList(), null, mangaDex = true, origin = "ko")
        repository.refMeta.recordDetails("ext:9:novela", title, listOf("Fantasía", "Acción"), malId = 99, mangaDex = false)
        repository.coverage.remember("md-comic", counted(140))
        repository.coverage.remember("ext:9:novela", counted(211))

        val facts = repository.ownFacts(listOf("md-comic", "ext:9:novela"), linked = setOf("md-comic", "ext:9:novela"), active = "md-comic")
        // Sin heredar: la novela no dice su formato; su número de MyAnimeList (de una extensión) no se toma.
        assertNull(facts["ext:9:novela"]!!.format)
        assertNull(facts["ext:9:novela"]!!.malId)
        assertEquals(WorkFormat.MANHWA, facts["md-comic"]!!.format)
        var judged = repository.judgeLinked(workId)
        assertEquals(MatchLevel.CONFIRMED, judged["md-comic"]!!.level)
        assertEquals(MatchLevel.UNCERTAIN, judged["ext:9:novela"]!!.level)

        // «No es esta obra»: incompatible, y se guarda.
        repository.setRefVerdict("ext:9:novela", MatchLevel.INCOMPATIBLE)
        judged = repository.judgeLinked(workId)
        assertEquals(MatchLevel.INCOMPATIBLE, judged["ext:9:novela"]!!.level)
        assertEquals(mapOf("ext:9:novela" to "INCOMPATIBLE"), repository.refMeta.verdicts())
        // Otra ficha leída después no borra lo que dijo el usuario.
        repository.refMeta.recordDetails("ext:9:novela", title, listOf("Novela"), null, mangaDex = false)
        assertEquals(MatchLevel.INCOMPATIBLE, repository.refMeta.get("ext:9:novela")!!.verdict)
        assertEquals(WorkFormat.INCOMPATIBLE, repository.ownFacts(listOf("ext:9:novela"))["ext:9:novela"]!!.format)

        // Separarla: deja de ser fuente de la obra, sin tocar la biblioteca.
        val moved = repository.works.detach("ext:9:novela", title)
        assertEquals(true, moved != null)
        assertEquals(listOf("md-comic"), repository.works.refs(workId).map { it.ref }.filter { hasReadingSource(it) })
        assertEquals("md-comic", db.libraryDao().get(workId)!!.sourceId)
    }

    @Test fun verdictsFromABackupDoNotOverwrite() = runBlocking {
        repository.setRefVerdict("ext:1:a", MatchLevel.CONFIRMED)
        val added = repository.refMeta.mergeVerdicts(mapOf("ext:1:a" to "INCOMPATIBLE", "ext:2:b" to "INCOMPATIBLE", "ext:3:c" to "RARO"))
        assertEquals(1, added)
        assertEquals(mapOf("ext:1:a" to "CONFIRMED", "ext:2:b" to "INCOMPATIBLE"), repository.refMeta.verdicts())
    }
}

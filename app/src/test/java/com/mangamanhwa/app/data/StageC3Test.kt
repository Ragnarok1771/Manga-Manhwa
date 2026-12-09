package com.mangamanhwa.app.data

import androidx.room.Room
import com.mangamanhwa.app.data.backup.BackupManager
import com.mangamanhwa.app.data.backup.ShioriBackup
import com.mangamanhwa.app.data.extensions.ExtensionCatalog
import com.mangamanhwa.app.data.extensions.ExtensionManager
import com.mangamanhwa.app.data.extensions.ExtensionRepoClient
import com.mangamanhwa.app.data.extensions.SearchTimeoutException
import com.mangamanhwa.app.data.extensions.SourceInfo
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.data.remote.MangaDexApi
import com.mangamanhwa.app.data.works.AlternativeChapters
import com.mangamanhwa.app.data.works.ChapterClassifier
import com.mangamanhwa.app.data.works.Coverage
import com.mangamanhwa.app.data.works.SourceDiagnostics
import com.mangamanhwa.app.data.works.WorkEntity
import com.mangamanhwa.app.data.works.WorkRefEntity
import com.mangamanhwa.app.data.works.WorkStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.IOException

/**
 * Etapa C.3: capítulo alternativo (§10), diagnóstico (§12), copias (§14) y el caso real de
 * «I Killed the Main Player» (el 141 era una reseña y el 140.1 un aviso).
 */
@RunWith(RobolectricTestRunner::class)
class StageC3Test {
    private val context = RuntimeEnvironment.getApplication()
    private val json = Json { ignoreUnknownKeys = true }
    private lateinit var db: AppDatabase
    private lateinit var repository: MangaRepository
    private lateinit var manager: ExtensionManager

    /** Capítulos de cada obra de MangaDex (número → título); null = la fuente da error. */
    private val feeds = HashMap<String, List<Pair<String, String?>>?>()

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val url = chain.request().url
        val id = url.pathSegments.getOrNull(1).orEmpty()
        val list = feeds[id]
        if (list == null && id in feeds) {
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(500).message("Error")
                .body("{}".toResponseBody("application/json".toMediaType())).build()
        } else {
            val items = list.orEmpty().joinToString(",") { (n, title) ->
                val t = title?.let { ""","title":"$it"""" } ?: ""
                """{"id":"$id-$n","attributes":{"chapter":"$n"$t,"translatedLanguage":"es","pages":20,"readableAt":"2030-01-01T00:00:00+00:00"}}"""
            }
            val body = if (url.pathSegments.lastOrNull() == "feed") """{"data":[$items],"total":${list.orEmpty().size}}""" else "{}"
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }
    }.build()

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        manager = ExtensionManager(context, ExtensionRepoClient(client, json), client).also { it.start() }
        runBlocking { withTimeout(20_000) { manager.ready.first { it } } }
        repository = MangaRepository(MangaDexApi(client, json), db, ExtensionCatalog(manager))
    }

    @After fun tearDown() = db.close()

    private fun ch(n: String?, title: String? = null, src: String = "a", lang: String = "es", volume: String? = null) =
        Chapter("$src-$n-$title-$lang", src, n, volume, title, lang, emptyList(), 0, null)

    // ---- Caso real ----

    @Test fun iKilledTheMainPlayerReviewAndNoticeAreNotChapters() {
        // Lo que devolvió Mangas.in en el diagnóstico del móvil (v1.0.51): «Capítulo 141: Reseña» y
        // «Capítulo 140.1: Aviso» (el título ya sin "Capítulo N:").
        val list = (1..140).map { ch("$it") } + ch("140.1", "Aviso") + ch("141", "Reseña")
        val c = Coverage.of(list)
        assertEquals(140.0, c.last)
        assertEquals(140, c.narrative)
        assertEquals(2, c.excluded)
        assertEquals(140.0, ChapterClassifier.narrativeNumbers(list).maxOrNull())
    }

    // ---- §10: capítulo alternativo ----

    @Test fun alternativeMustBeTheSameChapterAndStructure() {
        val failed = ch("12", src = "a")
        // Mismo número en otra fuente: sí; se prefiere el mismo idioma.
        assertEquals("b-12-null-es", AlternativeChapters.pick(failed, listOf(ch("12", src = "b", lang = "es-la"), ch("12", src = "b")))?.id)
        // Un aviso con ese número no es el capítulo.
        assertNull(AlternativeChapters.pick(failed, listOf(ch("12", "Aviso", src = "b"))))
        // Otro volumen: no.
        assertNull(AlternativeChapters.pick(ch("12", volume = "2"), listOf(ch("12", src = "b", volume = "3"))))
        // Allí está partido: solo la misma parte; si el que falló era entero, no se mezclan partes.
        val parts = listOf(ch("12", "Parte 1", src = "b"), ch("12", "Parte 2", src = "b"))
        assertNull(AlternativeChapters.pick(failed, parts))
        assertEquals("b-12-Parte 2-es", AlternativeChapters.pick(ch("12", "Parte 2"), parts)?.id)
        // Se prefiere el capítulo entero aunque el que falló fuera una parte.
        assertEquals("b-12-null-es", AlternativeChapters.pick(ch("12", "Parte 1"), parts + ch("12", src = "b"))?.id)
        // Sin número no se puede comprobar: no se ofrece.
        assertNull(AlternativeChapters.pick(ch(null, "Oneshot"), listOf(ch(null, "Oneshot", src = "b"))))
    }

    @Test fun alternativesComeOnlyFromLinkedSourcesOfTheSameWork() = runBlocking {
        val works = WorkStore(db)
        val workId = works.ensure("md-a", "Obra")
        works.attach(workId, "md-b")
        works.attach(workId, "md-c")
        works.ensure("md-z", "Otra obra")
        feeds["md-b"] = (1..20).map { "$it" to null }
        feeds["md-c"] = null // no responde: no se ofrece, sin fallar
        feeds["md-z"] = (1..20).map { "$it" to null }
        val failed = Chapter("md-a-12", "md-a", "12", null, null, "es", emptyList(), 20, null)
        val found = repository.alternativesFor(failed)
        assertEquals(listOf("md-b"), found.map { it.ref })
        assertEquals("12", found.single().chapter.number)
        assertEquals("MangaDex", found.single().sourceName)
        // No cambia nada: la fuente activa sigue igual.
        assertEquals(workId, works.workIdOf("md-a"))
    }

    // ---- §12: diagnóstico ----

    private fun src(id: Long, name: String) = SourceInfo(id, name)
    private fun manga(id: String, title: String) = Manga(id, title, null, "", null, null, "ko", emptyList(), emptyList())

    @Test fun diagnosticsSeparatesActiveSourceAlternativesAndUnknowns() {
        val names = setOf(com.mangamanhwa.app.ui.explore.normalizeTitle("I Killed the Main Player"))
        val active = "ext:1:/obra"
        val searches = listOf(
            src(1, "Mangas.in") to listOf("I Killed the Main Player" to Result.success(listOf(manga(active, "I Killed the Main Player")))),
            src(2, "Otra") to listOf("I Killed the Main Player" to Result.success(emptyList<Manga>())),
            src(3, "Lenta") to listOf("I Killed the Main Player" to Result.failure<List<Manga>>(SearchTimeoutException("no respondió en 15 s"))),
            src(4, "Rota") to listOf("I Killed the Main Player" to Result.failure<List<Manga>>(IOException("HTTP 500"))),
        )
        val f = SourceDiagnostics.conclude(active, searches, names, notConsulted = listOf("Quinta"))
        assertTrue(f.activeFound)
        assertTrue(f.alternatives.isEmpty())
        val text = f.summary().joinToString("\n")
        // Si la fuente activa la encontró, no se dice que "ninguna extensión" la encontró.
        assertFalse(text, text.contains("Ninguna extensión devolvió"))
        assertTrue(text, text.contains("Ninguna otra extensión"))
        assertEquals(listOf("Lenta"), f.timedOut)
        assertEquals(listOf("Rota"), f.failed)
        assertEquals(listOf("Otra"), f.empty)
        assertTrue(text, text.contains("sin consultar 1"))

        // Otra extensión con la obra: es una alternativa (con su fuente, no la activa).
        val more = searches + (src(5, "Buena") to listOf("x" to Result.success(listOf(manga("ext:5:/o", "I Killed the Main Player")))))
        val g = SourceDiagnostics.conclude(active, more, names)
        assertEquals(listOf("Buena"), g.alternatives.map { it.first.name })
        // La misma fuente activa con otra dirección no es "otra extensión".
        val dup = listOf(src(1, "Mangas.in") to listOf("x" to Result.success(listOf(manga("ext:1:/obra-2", "I Killed the Main Player")))))
        val h = SourceDiagnostics.conclude(active, dup, names)
        assertTrue(h.alternatives.isEmpty())
        assertEquals(listOf("ext:1:/obra-2"), h.activeOther.map { it.id })
    }

    // ---- §14: copias ----

    @Test fun conflictingReferencesInABackupNeverMergeTwoWorks() = runBlocking {
        val works = WorkStore(db)
        // En el móvil, "md-x" y "md-y" son dos obras distintas.
        val x = works.ensure("md-x", "Obra X")
        val y = works.ensure("md-y", "Obra Y")
        db.libraryDao().upsert(LibraryEntity(x, "Obra X", null, "ko", "READING", 1, 1, sourceId = "md-x"))
        db.libraryDao().upsert(LibraryEntity(y, "Obra Y", null, "ko", "READING", 1, 1, sourceId = "md-y"))
        // En la copia: una obra con las dos referencias, y dos obras que comparten la referencia "md-s".
        val backup = ShioriBackup(
            works = listOf(
                WorkEntity("work:both", "Ambas", createdAt = 1),
                WorkEntity("work:s1", "S1", createdAt = 1),
                WorkEntity("work:s2", "S2", createdAt = 1),
            ),
            workRefs = listOf(
                WorkRefEntity("md-x", "work:both", "mangadex", "READ", addedAt = 1),
                WorkRefEntity("md-y", "work:both", "mangadex", "READ", addedAt = 1),
                WorkRefEntity("md-s", "work:s1", "mangadex", "READ", addedAt = 1),
                WorkRefEntity("md-s", "work:s2", "mangadex", "READ", addedAt = 1),
            ),
            library = listOf(
                LibraryEntity("work:both", "Ambas", null, "ko", "COMPLETED", 1, 5, sourceId = "md-x"),
                LibraryEntity("work:s1", "S1", null, "ko", "READING", 1, 5, sourceId = "md-s"),
                LibraryEntity("work:s2", "S2", null, "ko", "PLANNED", 1, 5, sourceId = "md-s"),
            ),
        )
        val report = BackupManager(context, db, SettingsRepository(context), manager).restoreData(backup)
        // X e Y siguen siendo dos obras (no se unen por la copia).
        assertNotEquals(works.workIdOf("md-x"), works.workIdOf("md-y"))
        // S1 y S2 no se juntan en una sola obra.
        assertNotEquals(db.libraryDao().get("work:s1")?.mangaId, db.libraryDao().get("work:s2")?.mangaId)
        assertTrue(db.libraryDao().get("work:s1") != null && db.libraryDao().get("work:s2") != null)
        assertEquals(3, report.separated)
        assertTrue(report.lines().last(), report.lines().last().contains("se mantuvieron separadas"))
        // Restaurar otra vez la misma copia no crea más obras ni más conflictos nuevos.
        val before = db.workDao().allWorks().size
        BackupManager(context, db, SettingsRepository(context), manager).restoreData(backup)
        assertEquals(before, db.workDao().allWorks().size)
    }

    @Test fun newPreferencesTravelInBackups() = runBlocking {
        val settings = SettingsRepository(context)
        try {
            settings.setCompletion(CompletionMode.entries.last())
            settings.setMal(settings.current().mal.copy(autoAdd = false, scores = false))
            val exported = settings.exportAll()
            assertEquals(JsonPrimitive(CompletionMode.entries.last().name), exported["chapter_completion"])
            assertEquals(JsonPrimitive(false), exported["mal_auto_add"])
            assertEquals(JsonPrimitive(false), exported["mal_import_score"])
            settings.setCompletion(CompletionMode.AUTO)
            settings.setMal(MalOptions())
            settings.importAll(exported)
            assertEquals(CompletionMode.entries.last(), settings.current().completion)
            assertFalse(settings.current().mal.autoAdd)
        } finally {
            settings.setCompletion(CompletionMode.AUTO)
            settings.setMal(MalOptions())
        }
    }

    /** §14: la retención solo borra copias automáticas de la misma carpeta; nunca manuales, protegidas ni de archivo. */
    @Test fun retentionOnlyRemovesAutomaticCopies() {
        fun f(name: String, t: Long, private: Boolean = true) =
            com.mangamanhwa.app.data.backup.BackupFile(name, android.net.Uri.parse("file:///c/$name"), 1, t, private)
        val autos = (1..6).map { f("shiori-auto-$it.json", it * 1000L) }
        val others = listOf(
            f("shiori-manual-1.json", 1), f("shiori-copia-1.json", 2), f("shiori-fuentes-1.json", 3),
            f("shiori-v8-20261201.db", 4).copy(kind = com.mangamanhwa.app.data.backup.BackupKind.PRE_MIGRATION), f("shiori-auto-otra-carpeta.json", 5, private = false),
        )
        val newest = autos.last()
        val gone = com.mangamanhwa.app.data.backup.BackupRetention.toDelete(autos + others, 3, newest)
        assertEquals(listOf("shiori-auto-3.json", "shiori-auto-2.json", "shiori-auto-1.json"), gone.map { it.name })
        assertTrue(gone.none { it in others })
        assertTrue(com.mangamanhwa.app.data.backup.BackupRetention.toDelete(autos, 10, newest).isEmpty())
    }
}

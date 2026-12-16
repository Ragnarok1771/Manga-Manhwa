package com.mangamanhwa.app.data

import androidx.room.Room
import com.mangamanhwa.app.data.covers.CoverCandidate
import com.mangamanhwa.app.data.covers.CoverCheck
import com.mangamanhwa.app.data.covers.CoverCompat
import com.mangamanhwa.app.data.covers.CoverErrors
import com.mangamanhwa.app.data.covers.CoverOrigin
import com.mangamanhwa.app.data.covers.CoverOutcome
import com.mangamanhwa.app.data.covers.CoverResolver
import com.mangamanhwa.app.data.covers.CoverSources
import com.mangamanhwa.app.data.covers.CoverUrls
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.local.ChapterProgressEntity
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.data.works.WorkEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * M4 §3–6 (pruebas de aceptación 1–7 de §30): recuperar portadas sin cambiar la fuente de lectura, detectar las
 * que no sirven, respetar la elegida a mano, rechazar otras adaptaciones, sin conexión y sin consultas en masa.
 * Base de datos real en memoria; las fuentes y la comprobación de imágenes son simuladas (sin red).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CoversM4Test {
    private val context = RuntimeEnvironment.getApplication()
    private lateinit var db: AppDatabase
    private var now = 1_000_000L
    private var online = true

    /** Lo que da cada paso para cada obra, y cuántas veces se le preguntó. */
    private val active = HashMap<String, String?>()
    private val mal = HashMap<String, String?>()
    private val linked = HashMap<String, List<String>>()
    private val mangaDex = HashMap<String, List<String>>()
    private var calls = 0
    private val checks = HashMap<String, CoverCheck>()
    private var verifications = 0

    private val sources = object : CoverSources {
        override suspend fun active(workId: String) = active[workId]?.let { calls++; CoverCandidate(it, CoverOrigin.READ, "ext:1:$workId", "Fuente A") }.also { if (it == null) calls++ }
        override suspend fun mal(workId: String) = mal[workId]?.let { CoverCandidate(it, CoverOrigin.MAL, "mal:1") }.also { calls++ }
        override suspend fun linked(workId: String) = linked[workId].orEmpty().map { CoverCandidate(it, CoverOrigin.LINKED, "ext:2:$workId", "Fuente B") }.also { calls++ }
        override suspend fun mangaDex(workId: String, broad: Boolean) = mangaDex[workId].orEmpty().map { CoverCandidate(it, CoverOrigin.MANGADEX) }.also { calls++ }
    }

    private lateinit var resolver: CoverResolver

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        resolver = CoverResolver(db, sources, verify = { url -> verifications++; checks[url] ?: CoverCheck.VALID }, online = { online }, now = { now })
    }

    @After fun tearDown() = db.close()

    private suspend fun work(id: String, cover: String?, source: String = "ext:1:$id", latest: Double = 104.0) {
        db.workDao().insertWork(WorkEntity(id, "Obra $id", cover, "ko", 1))
        db.libraryDao().upsert(
            LibraryEntity(id, "Obra $id", cover, "ko", ReadingStatus.READING.name, 1, 1, latestChapter = latest, sourceId = source),
        )
    }

    // ---- 1: recuperar la portada de otra procedencia ----

    @Test fun t01_coverRecoveredFromAnotherOrigin() = runBlocking {
        work("w:1", null)
        active["w:1"] = null // la fuente de lectura no tiene portada
        mal["w:1"] = "https://cdn.myanimelist.net/images/manga/1/1.jpg"
        assertEquals(CoverOutcome.CHANGED, resolver.resolve("w:1"))
        assertEquals("https://cdn.myanimelist.net/images/manga/1/1.jpg", db.libraryDao().get("w:1")!!.coverUrl)
        val row = resolver.get("w:1")!!
        assertEquals(CoverOrigin.MAL, row.originKind)
        assertEquals("mal:1", row.originRef)
        assertFalse(row.manual)
        // Con portada válida guardada, abrir otra vez la Biblioteca no vuelve a buscar.
        val before = calls
        assertEquals(CoverOutcome.KEPT, resolver.resolve("w:1"))
        assertEquals(before, calls)
    }

    // ---- 2: la fuente de lectura, los capítulos y el progreso no cambian ----

    @Test fun t02_readingSourceIsKept() = runBlocking {
        work("w:1", null, source = "ext:1:w:1", latest = 104.0)
        db.progressDao().upsert(ChapterProgressEntity("c83", "w:1", "83", 3, 20, false, 5))
        linked["w:1"] = listOf("https://fuente-b.example/portada.jpg")
        resolver.resolve("w:1")
        val entry = db.libraryDao().get("w:1")!!
        assertEquals("https://fuente-b.example/portada.jpg", entry.coverUrl)
        assertEquals("ext:1:w:1", entry.sourceId)
        assertEquals(104.0, entry.latestChapter!!, 0.0)
        assertEquals(ReadingStatus.READING.name, entry.status)
        assertEquals("83", db.progressDao().get("c83")!!.chapterNumber)
        assertEquals(CoverOrigin.LINKED, resolver.get("w:1")!!.originKind)
    }

    // ---- 3: portadas nulas, vacías, con error o que no son imágenes ----

    @Test fun t03_invalidCoversAreDetected() = runBlocking {
        listOf(null, "", "  ", "null", "about:blank", "https://x y.jpg").forEach { assertFalse("$it", CoverUrls.usable(it)) }
        assertTrue(CoverUrls.usable("https://ejemplo.example/a.jpg"))
        assertTrue(CoverUrls.usable("shiori-ext://123/abc"))
        // Un 404 o «no es una imagen» no sirve; un corte de red no se sabe (no se da por mala).
        assertEquals(CoverCheck.UNREACHABLE, CoverErrors.classify(java.net.SocketTimeoutException()))
        assertEquals(CoverCheck.UNREACHABLE, CoverErrors.classify(java.net.UnknownHostException()))
        assertEquals(CoverCheck.INVALID, CoverErrors.classify(IllegalStateException("not an image")))

        work("w:1", "https://roto.example/404.jpg")
        checks["https://roto.example/404.jpg"] = CoverCheck.INVALID
        checks["https://fuente.example/html"] = CoverCheck.INVALID
        active["w:1"] = "https://fuente.example/html"
        mangaDex["w:1"] = listOf("https://uploads.mangadex.org/covers/x/y.jpg")
        assertEquals(CoverOutcome.CHANGED, resolver.reportBroken("w:1", "https://roto.example/404.jpg", null))
        assertEquals("https://uploads.mangadex.org/covers/x/y.jpg", db.libraryDao().get("w:1")!!.coverUrl)
        val failed = resolver.get("w:1")!!.failedUrls
        assertTrue(failed.contains("https://roto.example/404.jpg"))
        assertTrue(failed.contains("https://fuente.example/html"))

        // Ninguna sirve: imagen genérica (sin dirección), no una rota.
        work("w:2", "https://roto.example/2.jpg")
        checks["https://roto.example/2.jpg"] = CoverCheck.INVALID
        resolver.markFailed("w:2", "https://roto.example/2.jpg")
        assertEquals(CoverOutcome.NONE, resolver.resolve("w:2", force = true))
        assertNull(db.libraryDao().get("w:2")!!.coverUrl)
        assertEquals(CoverOrigin.NONE, resolver.get("w:2")!!.originKind)
    }

    // ---- 4: una portada elegida a mano no se sustituye sola ----

    @Test fun t04_manualCoverIsKept() = runBlocking {
        work("w:1", "https://fuente.example/a.jpg")
        resolver.choose("w:1", CoverCandidate("https://mi.example/elegida.jpg", CoverOrigin.LINKED, "ext:2:x"))
        assertTrue(resolver.isManual("w:1"))
        mal["w:1"] = "https://cdn.myanimelist.net/otra.jpg"
        assertEquals(CoverOutcome.KEPT_MANUAL, resolver.resolve("w:1", force = true))
        resolver.noteFromSource("w:1", "https://fuente.example/nueva.jpg", "ext:1:w:1")
        repeat(2) { resolver.repairMissing(mapOf("w:1" to null)) }
        assertEquals("https://mi.example/elegida.jpg", db.libraryDao().get("w:1")!!.coverUrl)
        assertEquals(CoverOrigin.USER, resolver.get("w:1")!!.originKind)
        // Aunque deje de cargar, no se cambia sola.
        checks["https://mi.example/elegida.jpg"] = CoverCheck.INVALID
        assertEquals(CoverOutcome.KEPT_MANUAL, resolver.reportBroken("w:1", "https://mi.example/elegida.jpg", null))
        assertEquals("https://mi.example/elegida.jpg", db.libraryDao().get("w:1")!!.coverUrl)
        // «Volver a la automática»: deja de ser suya y se busca por el orden normal.
        resolver.clearManual("w:1")
        assertFalse(resolver.isManual("w:1"))
        assertEquals("https://cdn.myanimelist.net/otra.jpg", db.libraryDao().get("w:1")!!.coverUrl)
        // Las elegidas a mano son las que van en las copias.
        resolver.choose("w:1", CoverCandidate("https://mi.example/elegida.jpg", CoverOrigin.MAL))
        assertEquals(listOf("w:1"), resolver.exportManual().map { it.workId })
    }

    // ---- 5: nunca la portada de otra adaptación ----

    @Test fun t05_incompatibleAdaptationIsRejected() {
        assertFalse(CoverCompat.malAccepts("light_novel"))
        assertFalse(CoverCompat.malAccepts("novel"))
        assertTrue(CoverCompat.malAccepts("manhwa"))
        assertTrue(CoverCompat.malAccepts(null)) // tipo desconocido: no se descarta por eso
        fun m(title: String, malId: Int?, lang: String? = "ko") =
            Manga("md-$title", title, "https://uploads.mangadex.org/c/${title.hashCode()}.jpg", "", null, null, lang, emptyList(), emptyList(), malId = malId)
        val norm = com.mangamanhwa.app.ui.explore.normalizeTitle("Obra de prueba")
        val asian = setOf("ja", "ko", "zh")
        // Mismo número de MyAnimeList: sí.
        assertNotNull(CoverCompat.mangaDex(m("Obra de prueba", 10), 10, norm, broad = false, asianOrigins = asian))
        // Otra obra según MyAnimeList (secuela, remake…): nunca.
        assertNull(CoverCompat.mangaDex(m("Obra de prueba", 11), 10, norm, broad = true, asianOrigins = asian))
        // La novela: nunca.
        assertNull(CoverCompat.mangaDex(m("Obra de prueba (Novel)", 10), 10, norm, broad = true, asianOrigins = asian))
        // Un cómic no asiático con el mismo título: nunca.
        assertNull(CoverCompat.mangaDex(m("Obra de prueba", null, "en"), null, norm, broad = true, asianOrigins = asian))
        // Solo el mismo título: solo para elegir a mano, y avisando.
        assertNull(CoverCompat.mangaDex(m("Obra de prueba", null), null, norm, broad = false, asianOrigins = asian))
        val broad = CoverCompat.mangaDex(m("Obra de prueba", null), null, norm, broad = true, asianOrigins = asian)!!
        assertTrue(broad.note!!.contains("comprueba"))
    }

    // ---- 6: sin conexión no se cambia nada ----

    @Test fun t06_offlineChangesNothing() = runBlocking {
        work("w:1", null)
        mal["w:1"] = "https://cdn.myanimelist.net/a.jpg"
        online = false
        assertEquals(CoverOutcome.OFFLINE, resolver.resolve("w:1", force = true))
        assertEquals(0, resolver.repairMissing(mapOf("w:1" to null)))
        assertNull(db.libraryDao().get("w:1")!!.coverUrl)
        assertEquals(0, calls)
        // Una imagen que no carga por la red no se da por mala.
        work("w:2", "https://ok.example/a.jpg")
        assertNull(resolver.reportBroken("w:2", "https://ok.example/a.jpg", java.net.UnknownHostException()))
        assertEquals("https://ok.example/a.jpg", db.libraryDao().get("w:2")!!.coverUrl)
        assertEquals(0, verifications)
    }

    // ---- 7: sin consultas en masa ni en bucle ----

    @Test fun t07_noMassQueries() = runBlocking {
        val ids = (1..200).map { "w:$it" }
        ids.forEach { work(it, null) }
        resolver.repairMissing(ids.associateWith { null })
        // Como mucho MAX_AUTOMATIC obras por sesión, y 4 pasos por obra.
        assertEquals(CoverResolver.MAX_AUTOMATIC, resolver.automaticThisSession)
        assertTrue(resolver.lookups <= CoverResolver.MAX_AUTOMATIC * 4)
        val after = resolver.lookups
        // Repetirlo (otra apertura de la Biblioteca) no vuelve a preguntar.
        resolver.repairMissing(ids.associateWith { null })
        assertEquals(after, resolver.lookups)
        // Las que no tenían portada no se vuelven a buscar hasta pasados unos días (en otra sesión).
        val fresh = CoverResolver(db, sources, verify = { CoverCheck.VALID }, online = { true }, now = { now })
        fresh.repairMissing(ids.take(CoverResolver.MAX_AUTOMATIC).associateWith { null })
        assertEquals(0, fresh.lookups)
        // Un fallo de la misma imagen se comprueba una sola vez por sesión.
        work("w:x", "https://roto.example/x.jpg")
        checks["https://roto.example/x.jpg"] = CoverCheck.INVALID
        resolver.reportBroken("w:x", "https://roto.example/x.jpg", null)
        val v = verifications
        repeat(5) { assertNull(resolver.reportBroken("w:x", "https://roto.example/x.jpg", null)) }
        assertEquals(v, verifications)
    }
}

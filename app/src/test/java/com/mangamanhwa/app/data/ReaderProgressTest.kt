package com.mangamanhwa.app.data

import android.os.Looper
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import com.mangamanhwa.app.data.extensions.ExtensionCatalog
import com.mangamanhwa.app.data.extensions.ExtensionManager
import com.mangamanhwa.app.data.extensions.ExtensionRepoClient
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.remote.MangaDexApi
import com.mangamanhwa.app.ui.reader.EndOfChapter
import com.mangamanhwa.app.ui.reader.PageErrors
import com.mangamanhwa.app.ui.reader.PageFailureKind
import com.mangamanhwa.app.ui.reader.PageRetry
import com.mangamanhwa.app.ui.detail.endedUnmarked
import com.mangamanhwa.app.ui.reader.ChapterReadTracker
import com.mangamanhwa.app.ui.reader.ProgressWriter
import com.mangamanhwa.app.ui.reader.ReaderViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * Anexo I de la autorización de M1 (§5-8): integridad del progreso. Terminar un capítulo y pulsar
 * «Siguiente» lo deja leído; en vertical, el final es ver el borde inferior de la última página; nada
 * se pierde con guardados lentos, cierres inmediatos o toques repetidos; los saltos y abandonos no
 * cuentan. Antes (etapa B.1 §2): el lector vuelve al capítulo y la posición por los que se iba aunque Android cierre la
 * app en segundo plano (se simula reconstruyendo el ViewModel con el estado que Android guarda), no al
 * capítulo con el que se abrió; abrir un capítulo o saltar a su final no lo da por leído.
 * Etapa C.0 §2: sin tiempo mínimo; tres modos (automático, preguntar tras un salto, manual).
 */
@RunWith(RobolectricTestRunner::class)
class ReaderProgressTest {
    private val context = RuntimeEnvironment.getApplication()
    private val json = Json { ignoreUnknownKeys = true }
    private lateinit var db: AppDatabase
    private lateinit var repository: MangaRepository
    private lateinit var settings: SettingsRepository
    private val opened = mutableListOf<ReaderViewModel>()
    private val atHome = java.util.concurrent.atomic.AtomicInteger()

    /** MangaDex simulado: una obra con 5 capítulos de 4 páginas. */
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val url = chain.request().url
        val path = url.encodedPath
        val body = when {
            path.startsWith("/at-home/server/") -> {
                val chapter = url.pathSegments.last()
                // Cada consulta da direcciones nuevas (como los enlaces que caducan).
                val hash = "$chapter-${atHome.incrementAndGet()}"
                """{"baseUrl":"https://img.test","chapter":{"hash":"$hash","data":["1.jpg","2.jpg","3.jpg","4.jpg"]}}"""
            }
            path.endsWith("/feed") -> {
                val items = (1..5).joinToString(",") { n ->
                    """{"id":"c$n","attributes":{"chapter":"$n","translatedLanguage":"es","pages":4}}"""
                }
                """{"data":[$items],"total":5}"""
            }
            path.startsWith("/manga/") ->
                """{"data":{"id":"md1","attributes":{"title":{"es":"Player"},"originalLanguage":"ko"}}}"""
            else -> "{}"
        }
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }.build()

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val manager = ExtensionManager(context, ExtensionRepoClient(client, json), client).also { it.start() }
        runBlocking { withTimeout(20_000) { manager.ready.first { it } } }
        repository = MangaRepository(MangaDexApi(client, json), db, ExtensionCatalog(manager))
        settings = SettingsRepository(context)
        runBlocking { settings.setCompletion(CompletionMode.AUTO) }
    }

    @After fun tearDown() {
        opened.forEach { it.viewModelStore() }
        // Antes de cerrar la base de datos, que acaben los guardados encolados (también los de un lector
        // ya cerrado): cerrarla con una escritura lenta a medias podía dejar la prueba colgada.
        val until = System.currentTimeMillis() + 15_000
        while (ProgressWriter.inFlight.get() > 0 && System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        ProgressWriter.testDelayMs = 0
        db.close()
    }

    private fun ReaderViewModel.viewModelStore() = runCatching {
        // onCleared es protegido: se cierra como lo haría Android.
        val store = androidx.lifecycle.ViewModelStore()
        store.put("reader", this)
        store.clear()
    }

    private fun reader(chapter: String, saved: SavedStateHandle = SavedStateHandle()) =
        ReaderViewModel("md1", chapter, repository, settings, advanceIfRead = false, saved = saved).also { opened += it }

    /** Deja correr el hilo principal (donde trabaja el ViewModel) hasta que se cumpla [done]. */
    private fun waitFor(what: String, done: () -> Boolean) {
        val until = System.currentTimeMillis() + 15_000
        while (!done()) {
            shadowOf(Looper.getMainLooper()).idle()
            check(System.currentTimeMillis() < until) { "No llegó: $what" }
            Thread.sleep(10)
        }
    }

    private fun ReaderViewModel.awaitChapter(id: String) =
        waitFor("capítulo $id") { state.value.chapter?.id == id && !state.value.loading }

    /** Lo que Android guardaría al pasar la app a segundo plano (solo tipos que caben en un Bundle). */
    private fun SavedStateHandle.afterProcessDeath(): SavedStateHandle =
        SavedStateHandle(keys().associateWith { get<Any>(it) })

    private fun completed(id: String) = runBlocking { repository.progress(id) }?.completed == true

    /** Lectura vertical: la lista se coloca (sin tocar) y luego el usuario desliza hasta el fondo. */
    private fun ReaderViewModel.scrollVerticallyToBottom(lastShortPages: Boolean = true) {
        onPageChanged(0, 0, lastVisible = 0, endVisible = false, userDriven = false)
        onPageChanged(0, 400, lastVisible = 1, endVisible = false, userDriven = true)
        onPageChanged(1, 200, lastVisible = 2, endVisible = false, userDriven = true)
        // Con varias páginas cortas a la vista, la primera visible no es la última: antes contaba como salto.
        if (lastShortPages) onPageChanged(3, 0, lastVisible = 3, endVisible = true, userDriven = true)
        else onPageChanged(3, 900, lastVisible = 3, endVisible = true, userDriven = true)
    }

    private fun idle(ms: Long = 200) {
        val until = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < until) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }
    }

    @After fun resetDelay() {
        ProgressWriter.testDelayMs = 0
    }

    /** 1 y 2. Terminar y pulsar «Siguiente», varios capítulos seguidos: todos quedan leídos. */
    @Test fun finishingAndPressingNextMarksEachChapter() {
        val r = reader("c1")
        for (n in 1..4) {
            r.awaitChapter("c$n")
            r.scrollVerticallyToBottom()
            assertEquals(null, r.state.value.endOffer) // En el modo automático no se pregunta nada.
            r.openNext()
        }
        r.awaitChapter("c5")
        waitFor("c1-c4 leídos") { (1..4).all { completed("c$it") } }
        assertFalse(completed("c5"))
    }

    /** El caso del informe: varias páginas cortas a la vista al llegar al fondo ya no salen como «salto». */
    @Test fun verticalEndWithShortPagesIsNaturalNotAJump() {
        val r = reader("c2")
        r.awaitChapter("c2")
        r.scrollVerticallyToBottom(lastShortPages = true)
        waitFor("leído") { completed("c2") }
        assertEquals(null, r.state.value.endOffer)
    }

    /** 5. Imagen muy larga: se ve la última página pero aún no su final; «Siguiente» la da por leída. */
    @Test fun nextAfterSeeingTheLastLongPageCompletes() {
        val r = reader("c3")
        r.awaitChapter("c3")
        r.onPageChanged(0, 0, lastVisible = 0, endVisible = false, userDriven = false)
        r.onPageChanged(1, 0, lastVisible = 2, endVisible = false, userDriven = true)
        r.onPageChanged(2, 500, lastVisible = 3, endVisible = false, userDriven = true)
        assertFalse(completed("c3"))
        r.openNext()
        r.awaitChapter("c4")
        waitFor("c3 leído") { completed("c3") }
    }

    /** 11. Saltar al final con la barra de páginas y pulsar «Siguiente»: no cuenta como leído. */
    @Test fun jumpingToTheEndThenNextDoesNotComplete() {
        val r = reader("c2")
        r.awaitChapter("c2")
        r.onPageChanged(0, 0, lastVisible = 0, endVisible = false, userDriven = false)
        r.onSeek(3)
        r.onPageChanged(3, 0, lastVisible = 3, endVisible = true, userDriven = false)
        waitFor("oferta") { r.state.value.endOffer != null }
        r.openNext()
        r.awaitChapter("c3")
        idle()
        assertFalse(completed("c2"))
    }

    /** 12. Cambiar de capítulo (selector o «Anterior») sin terminarlo: no se marca. */
    @Test fun leavingAChapterUnfinishedDoesNotComplete() {
        val r = reader("c2")
        r.awaitChapter("c2")
        r.onPageChanged(0, 0, lastVisible = 0, endVisible = false, userDriven = false)
        r.onPageChanged(1, 0, lastVisible = 1, endVisible = false, userDriven = true)
        r.openNext() // Desde la mitad: no se había visto la última página.
        r.awaitChapter("c3")
        r.onPageChanged(0, 0, lastVisible = 0, endVisible = false, userDriven = false)
        r.onPageChanged(2, 0, lastVisible = 3, endVisible = false, userDriven = true)
        r.openChapter("c5") // Con el selector: aunque se viera la última, no es «Siguiente».
        r.awaitChapter("c5")
        idle()
        assertFalse(completed("c2"))
        assertFalse(completed("c3"))
        assertTrue(runBlocking { repository.progress("c2") } != null) // La posición sí se guarda.
    }

    /** 13. Toques repetidos en «Siguiente»: un solo cambio, sin saltarse capítulos ni duplicar nada. */
    @Test fun repeatedNextTapsOpenOnlyTheNextChapter() {
        val r = reader("c1")
        r.awaitChapter("c1")
        r.scrollVerticallyToBottom()
        repeat(5) { r.openNext() }
        r.awaitChapter("c2")
        idle()
        assertEquals("c2", r.state.value.chapter?.id)
        waitFor("c1 leído") { completed("c1") }
        assertFalse(completed("c2"))
    }

    /** 6 y guardados lentos: se termina, «Siguiente» y se cierra el lector al instante; no se pierde. */
    @Test fun slowPersistenceAndImmediateCloseLoseNothing() {
        ProgressWriter.testDelayMs = 400
        val r = reader("c1")
        r.awaitChapter("c1")
        r.scrollVerticallyToBottom()
        r.openNext()
        r.awaitChapter("c2")
        r.onPageChanged(0, 0, lastVisible = 0, endVisible = false, userDriven = false)
        r.onPageChanged(1, 300, lastVisible = 1, endVisible = false, userDriven = true)
        // Se cierra el lector sin esperar a nada.
        opened.remove(r)
        r.viewModelStore()
        waitFor("todo escrito") { completed("c1") && runBlocking { repository.progress("c2") }?.lastPage == 1 }
        assertFalse(completed("c2"))
    }

    /** 14. Modo manual: ni el final ni «Siguiente» lo marcan solos. */
    @Test fun manualModeNeverCompletesOnNext() {
        runBlocking { settings.setCompletion(CompletionMode.MANUAL) }
        val r = reader("c1")
        r.awaitChapter("c1")
        r.scrollVerticallyToBottom()
        waitFor("oferta") { r.state.value.endOffer != null }
        r.openNext()
        r.awaitChapter("c2")
        idle()
        assertFalse(completed("c1"))
    }

    /** Páginas que no cargaron: no se da por leído solo; se dice y se deja decidir. */
    @Test fun missingPagesAreNotASuccessfulRead() {
        val r = reader("c1")
        r.awaitChapter("c1")
        r.onPageFailed(2, java.io.IOException("reset"))
        r.scrollVerticallyToBottom()
        waitFor("oferta") { r.state.value.endOffer != null }
        assertTrue(r.state.value.endOffer!!.reason.contains("no cargó"))
        r.openNext()
        r.awaitChapter("c2")
        idle()
        assertFalse(completed("c1"))
    }

    /** 17. MyAnimeList no disponible: el leído se guarda en el móvil igualmente (antes que MyAnimeList). */
    @Test fun completionIsSavedLocallyEvenIfMyAnimeListFails() {
        repository.onLibraryChanged = { throw IllegalStateException("MyAnimeList caído") }
        val r = reader("c1")
        r.awaitChapter("c1")
        r.scrollVerticallyToBottom()
        waitFor("leído") { completed("c1") }
    }

    /** 10. Releer un capítulo leído no lo desmarca, ni al pasar por él ni al cambiar de capítulo. */
    @Test fun rereadingKeepsTheChapterRead() {
        val r = reader("c1")
        r.awaitChapter("c1")
        r.scrollVerticallyToBottom()
        waitFor("leído") { completed("c1") }
        r.openChapter("c1")
        r.awaitChapter("c1")
        r.onPageChanged(0, 0, lastVisible = 0, endVisible = false, userDriven = false)
        r.onPageChanged(1, 0, lastVisible = 1, endVisible = false, userDriven = true)
        r.openChapter("c3")
        r.awaitChapter("c3")
        idle()
        assertTrue(completed("c1"))
    }

    /** Guardados cruzados del mismo capítulo: el que no da por leído nunca pisa al que sí. */
    @Test fun concurrentSavesNeverUndoACompletion() = runBlocking {
        val chapter = Chapter("c9", "md1", "9", null, null, "es", emptyList(), 4, null)
        kotlinx.coroutines.coroutineScope {
            (0 until 40).forEach { i ->
                launch(kotlinx.coroutines.Dispatchers.IO) {
                    if (i == 20) repository.saveProgress(chapter, 3, 4)
                    else repository.saveProgress(chapter, i % 3, 4, canComplete = false)
                }
            }
        }
        assertTrue(repository.progress("c9")!!.completed)
    }

    /** Las reglas del final, sin Android. */
    @Test fun trackerRules() {
        // Una sola imagen muy larga: abrirla no es llegar; deslizar hasta su borde inferior, sí.
        val single = ChapterReadTracker(1)
        assertEquals(null, single.onView(0, endVisible = false, userDriven = false, continuous = true))
        assertEquals(ChapterReadTracker.Arrival.NATURAL, single.onView(0, endVisible = true, userDriven = true, continuous = true))
        // Abierto ya en el final en vertical: no cuenta hasta que el usuario desliza.
        val fits = ChapterReadTracker(2)
        assertEquals(null, fits.onView(1, endVisible = true, userDriven = false, continuous = true))
        assertEquals(ChapterReadTracker.Arrival.NATURAL, fits.onView(1, endVisible = true, userDriven = true, continuous = true))
        // Por páginas, abrir en la última es un salto; pasar más allá de ella después, también.
        val paged = ChapterReadTracker(4)
        assertEquals(ChapterReadTracker.Arrival.JUMP, paged.onView(3, endVisible = true, userDriven = false))
        // Por páginas, pasar de una en una hasta la última es leer.
        val pages = ChapterReadTracker(8)
        assertEquals(null, pages.onView(0, endVisible = false, userDriven = false))
        (1..6).forEach { assertEquals(null, pages.onView(it, endVisible = false, userDriven = true)) }
        assertEquals(ChapterReadTracker.Arrival.NATURAL, pages.onView(7, endVisible = true, userDriven = true))
        // Salto con la barra justo antes del final y un paso: no basta para contar como leído.
        val seek = ChapterReadTracker(40)
        seek.onView(0, endVisible = false, userDriven = false, continuous = true)
        seek.onSeek(38)
        assertEquals(null, seek.onView(38, endVisible = false, userDriven = false, continuous = true))
        assertEquals(ChapterReadTracker.Arrival.JUMP, seek.onView(39, endVisible = true, userDriven = true, continuous = true))
        // Llegar dos veces al final avisa una sola vez por llegada.
        val twice = ChapterReadTracker(3)
        twice.onView(0, endVisible = false, userDriven = false, continuous = true)
        assertEquals(ChapterReadTracker.Arrival.NATURAL, twice.onView(2, endVisible = true, userDriven = true, continuous = true))
        assertEquals(null, twice.onView(2, endVisible = true, userDriven = true, continuous = true))
        // Pasar más allá de la última página (por páginas) tras leer: nada nuevo; sin haber llegado, cuenta.
        assertEquals(null, twice.onPastEnd())
        val past = ChapterReadTracker(1)
        assertEquals(ChapterReadTracker.Arrival.NATURAL, past.onPastEnd())
    }

    /** Corrección voluntaria: solo los capítulos leídos hasta su última página que no constan leídos. */
    @Test fun endedButUnmarkedChaptersAreOfferedOnly() {
        fun ch(n: String, title: String? = null) = Chapter("e$n", "md1", n, null, title, "es", emptyList(), 4, null)
        fun p(id: String, last: Int, done: Boolean) = com.mangamanhwa.app.data.local.ChapterProgressEntity(
            chapterId = id, mangaId = "w", chapterNumber = null, lastPage = last, totalPages = 4, completed = done, updatedAt = 0,
        )
        val chapters = listOf(ch("1"), ch("2"), ch("3"), ch("4"), ch("5", "Aviso"))
        val state = com.mangamanhwa.app.ui.detail.DetailState(
            chapters = chapters,
            progress = mapOf(
                "e1" to p("e1", 3, true), // leído
                "e2" to p("e2", 3, false), // llegó al final, sin marcar → se ofrece
                "e3" to p("e3", 1, false), // a medias → no
                "e5" to p("e5", 3, false), // aviso → no
            ),
        )
        assertEquals(listOf("e2"), state.endedUnmarked().map { it.id })
    }

    /**
     * Anexo I §3: desplazarse dentro de una página larga no cambia el estado de la pantalla (antes se
     * repintaba todo el lector a cada paso de 1 %), pero la posición se sigue guardando y se conserva al
     * cambiar de modo de lectura.
     */
    @Test fun scrollingInsideAPageDoesNotRecomposeTheReaderButIsSaved() {
        val r = reader("c1")
        r.awaitChapter("c1")
        r.onPageChanged(1, 0, lastVisible = 1, endVisible = false, userDriven = true)
        val before = r.state.value
        for (offset in 10..600 step 10) r.onPageChanged(1, offset, lastVisible = 1, endVisible = false, userDriven = true)
        assertTrue("el estado no debe cambiar al desplazarse dentro de la página", before === r.state.value)
        // El guardado espera a que se deje de mover (el reloj del hilo principal no corre solo en la prueba).
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
        waitFor("posición guardada") { runBlocking { repository.progress("c1") }?.pageOffset == 600 }
        r.setMode(com.mangamanhwa.app.data.ReaderMode.VERTICAL)
        assertEquals(1, r.state.value.startPage)
        assertEquals(600, r.state.value.startOffset)
        val text = r.progressDiagnosis()
        assertTrue(text, text.contains("Shiori "))
        assertTrue(text, text.contains("Modo de lectura: Scroll vertical"))
        assertTrue(text, text.contains("Páginas que no cargaron: 0"))
        assertTrue(text, text.contains("Precarga:"))
    }

    // ---- Revisión de v1.0.89 §11: capítulos que no constaban como leídos ----

    /** Escrituras lentas y cambios de capítulo seguidos (sin esperar a que se guarde nada): todos leídos. */
    @Test fun v1089_slowWritesAndConsecutiveChapterChanges() {
        ProgressWriter.testDelayMs = 300
        val r = reader("c1")
        for (n in 1..4) {
            r.awaitChapter("c$n")
            r.scrollVerticallyToBottom()
            r.openNext()
        }
        r.awaitChapter("c5")
        waitFor("c1-c4 leídos con escrituras lentas") { (1..4).all { completed("c$it") } }
        // Cada uno guardado en su final (no «a medias de una relectura»).
        (1..4).forEach { assertEquals("c$it", 3, runBlocking { repository.progress("c$it") }!!.lastPage) }
        assertFalse(completed("c5"))
    }

    /**
     * Terminar, volver un poco atrás (para ver la última viñeta o por el rebote del final) y salir: antes
     * se guardaba esa posición y el capítulo quedaba «a medias de una relectura»: «Continuar» lo volvía a
     * abrir en vez del siguiente. Ahora sigue leído y en su final; «Continuar» abre el siguiente.
     */
    @Test fun v1089_scrollingBackAfterFinishingKeepsTheChapterFinished() {
        val r = reader("c1")
        r.awaitChapter("c1")
        r.scrollVerticallyToBottom()
        r.onPageChanged(2, 600, lastVisible = 3, endVisible = false, userDriven = true)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(3))
        opened.remove(r)
        r.viewModelStore()
        waitFor("c1 leído") { completed("c1") }
        idle(500)
        assertEquals(3, runBlocking { repository.progress("c1") }!!.lastPage)
        val continued = ReaderViewModel("md1", "c1", repository, settings, advanceIfRead = true, saved = SavedStateHandle()).also { opened += it }
        continued.awaitChapter("c2")
    }

    /** Releer de verdad (reabrirlo y dejarlo a medias) sigue guardando por dónde se iba. */
    @Test fun v1089_realRereadStillSavesItsPosition() {
        val r = reader("c1")
        r.awaitChapter("c1")
        r.scrollVerticallyToBottom()
        waitFor("leído") { completed("c1") }
        r.openChapter("c2")
        r.awaitChapter("c2")
        r.openChapter("c1")
        r.awaitChapter("c1")
        r.onPageChanged(0, 0, lastVisible = 0, endVisible = false, userDriven = false)
        r.onPageChanged(1, 500, lastVisible = 2, endVisible = false, userDriven = true)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(3))
        waitFor("posición de la relectura") { runBlocking { repository.progress("c1") }?.lastPage == 1 }
        assertTrue(completed("c1"))
    }

    /**
     * Un salto con la barra que deja la página pedida arriba y otras debajo ya no queda pendiente: antes,
     * al volver atrás y leer de nuevo hasta el final, pasar por esa página contaba como «aterrizar» del
     * salto y el final ya no era «leyendo».
     */
    @Test fun v1089_aSeekThatLandedIsNotPendingForever() {
        val t = ChapterReadTracker(40)
        t.onView(0, endVisible = false, userDriven = false, continuous = true)
        t.onSeek(37)
        // Aterriza con la 37 arriba y la 38 visible debajo (sin ver el final).
        assertEquals(null, t.onView(38, endVisible = false, userDriven = false, continuous = true, firstVisible = 37))
        // Vuelve atrás y lee de nuevo hasta el final.
        assertEquals(null, t.onView(20, endVisible = false, userDriven = true, continuous = true, firstVisible = 19))
        (21..38).forEach { assertEquals(null, t.onView(it, endVisible = false, userDriven = true, continuous = true, firstVisible = it - 1)) }
        assertEquals(ChapterReadTracker.Arrival.NATURAL, t.onView(39, endVisible = true, userDriven = true, continuous = true, firstVisible = 38))
    }

    /**
     * Un capítulo leído en otra fuente (alternativa abierta desde una página que no cargaba) cuenta para
     * la obra que se leía: deja leído también el capítulo de la fuente activa y no crea otra obra en la
     * biblioteca.
     */
    @Test fun v1089_alternativeChapterCountsForTheWorkBeingRead() {
        val r = reader("c3")
        r.awaitChapter("c3")
        val workId = runBlocking { repository.works.workIdOf("md1") }!!
        val alt = Chapter("alt3", "md-otra", "3", null, null, "es", emptyList(), 4, null)
        r.openAlternative(com.mangamanhwa.app.data.works.AlternativeChapter("md-otra", "Otra fuente", alt, confirmed = false))
        r.awaitChapter("alt3")
        r.scrollVerticallyToBottom()
        waitFor("alternativa y original leídos") { completed("alt3") && completed("c3") }
        assertEquals(workId, runBlocking { repository.progress("alt3") }!!.mangaId)
        val library = runBlocking { db.libraryDao().observeAll().first() }
        assertEquals(listOf(workId), library.map { it.mangaId })
        assertTrue(r.progressDiagnosis().contains("Capítulo de otra fuente"))
    }

    /** «Siguiente» sin marcar deja dicho el motivo en el diagnóstico. */
    @Test fun v1089_nextWithoutMarkingExplainsWhy() {
        val r = reader("c2")
        r.awaitChapter("c2")
        r.onPageChanged(0, 0, lastVisible = 0, endVisible = false, userDriven = false)
        r.onPageChanged(1, 0, lastVisible = 1, endVisible = false, userDriven = true)
        r.openNext()
        r.awaitChapter("c3")
        val text = r.progressDiagnosis()
        assertTrue(text, text.contains("sin marcar (no se llegó leyendo a la última página)"))
    }
}

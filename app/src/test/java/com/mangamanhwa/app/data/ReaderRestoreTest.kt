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
import com.mangamanhwa.app.ui.reader.ReaderViewModel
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * Etapa B.1 §2: el lector vuelve al capítulo y la posición por los que se iba aunque Android cierre la
 * app en segundo plano (se simula reconstruyendo el ViewModel con el estado que Android guarda), no al
 * capítulo con el que se abrió; abrir un capítulo o saltar a su final no lo da por leído.
 * Etapa C.0 §2: sin tiempo mínimo; tres modos (automático, preguntar tras un salto, manual).
 */
@RunWith(RobolectricTestRunner::class)
class ReaderRestoreTest {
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
        // Que acaben los guardados encolados antes de cerrar la base de datos (ver ReaderProgressTest).
        val until = System.currentTimeMillis() + 15_000
        while (com.mangamanhwa.app.ui.reader.ProgressWriter.inFlight.get() > 0 && System.currentTimeMillis() < until) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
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

    @Test fun restoredReaderReopensTheChapterBeingReadNotTheOriginalOne() {
        val handle = SavedStateHandle()
        val first = reader("c1", handle)
        first.awaitChapter("c1")
        waitFor("progreso del 1") { runBlocking { repository.progress("c1") } != null }
        // Se avanza hasta el capítulo 3, página 3, a mitad de la página.
        first.openChapter("c3")
        first.awaitChapter("c3")
        first.onPageChanged(2, 500)
        assertEquals(2, first.state.value.currentPage)

        // Android cierra la app: el argumento de navegación sigue siendo el capítulo 1.
        val again = reader("c1", handle.afterProcessDeath())
        again.awaitChapter("c3")
        assertEquals(2, again.state.value.startPage)
        assertEquals(500, again.state.value.startOffset)
        // Volver no reescribe el progreso del capítulo 1 (Continuar seguiría en el 3).
        waitFor("progreso del 3") { runBlocking { repository.progress("c3") } != null }
        val c1 = runBlocking { repository.progress("c1") }!!
        val c3 = runBlocking { repository.progress("c3") }!!
        assertTrue(c3.updatedAt >= c1.updatedAt)
    }

    @Test fun freshNavigationStillOpensTheChapterTheUserChose() {
        val handle = SavedStateHandle()
        val first = reader("c3", handle)
        first.awaitChapter("c3")
        // El usuario vuelve a la ficha y abre a mano un capítulo anterior: es una navegación nueva.
        val manual = reader("c1")
        manual.awaitChapter("c1")
        assertEquals(0, manual.state.value.startPage)
    }

    @Test fun pagePositionIsSavedAndReused() {
        val first = reader("c2")
        first.awaitChapter("c2")
        first.onPageChanged(1, 300)
        first.onPause() // al salir se guarda al momento
        waitFor("página guardada") { runBlocking { repository.progress("c2") }?.lastPage == 1 }
        assertEquals(300, runBlocking { repository.progress("c2") }!!.pageOffset)

        // Abrirlo otra vez (sin estado de Android: p. ej. tras cerrar la app) sigue en esa página.
        val again = reader("c2")
        again.awaitChapter("c2")
        assertEquals(1, again.state.value.startPage)
        assertEquals(300, again.state.value.startOffset)
    }

    private fun completed(id: String) = runBlocking { repository.progress(id) }?.completed == true

    @Test fun jumpingStraightToTheEndDoesNotMarkTheChapterRead() {
        val r = reader("c4")
        r.awaitChapter("c4")
        r.onPageChanged(3)
        waitFor("aviso al final") { r.state.value.endOffer != null }
        // Modo automático: un salto no lo marca; se ofrece marcarlo sin interrumpir.
        assertFalse(r.state.value.endOffer!!.ask)
        // El guardado va en orden, fuera de la pantalla: se espera a que esté escrito.
        waitFor("posición guardada") { runBlocking { repository.progress("c4") }?.lastPage == 3 }
        assertFalse(completed("c4"))
        assertEquals(0, runBlocking { db.statsDao().observeCompletedChapters().first() })
        // El usuario acepta: queda leído.
        r.markOfferedRead()
        waitFor("marcado a mano") { completed("c4") }
        assertEquals(null, r.state.value.endOffer)
    }

    /** Sin tiempo mínimo: pasar las páginas hasta el final, aunque sea deprisa, lo da por leído. */
    @Test fun readingPageByPageCompletesWithoutWaiting() {
        val r = reader("c4")
        r.awaitChapter("c4")
        (1..3).forEach { r.onPageChanged(it) }
        waitFor("leído") { completed("c4") }
        assertEquals(null, r.state.value.endOffer)
    }

    @Test fun usingThePageBarToReachTheEndIsAJump() {
        val r = reader("c4")
        r.awaitChapter("c4")
        r.onPageChanged(1)
        r.onPageChanged(2)
        // Desde la penúltima página, pero con la barra de páginas.
        r.onSeek(3)
        r.onPageChanged(3)
        waitFor("aviso al final") { r.state.value.endOffer != null }
        assertFalse(completed("c4"))
    }

    @Test fun confirmModeAsksOnlyAfterAJump() {
        runBlocking { settings.setCompletion(CompletionMode.CONFIRM) }
        val jump = reader("c4")
        jump.awaitChapter("c4")
        jump.onPageChanged(3)
        waitFor("pregunta") { jump.state.value.endOffer != null }
        assertTrue(jump.state.value.endOffer!!.ask)
        jump.dismissOffer()
        assertFalse(completed("c4"))
        // Pasando páginas no pregunta nada.
        val normal = reader("c3")
        normal.awaitChapter("c3")
        (1..3).forEach { normal.onPageChanged(it) }
        waitFor("leído") { completed("c3") }
        assertEquals(null, normal.state.value.endOffer)
    }

    @Test fun manualModeNeverMarksOnItsOwn() {
        runBlocking { settings.setCompletion(CompletionMode.MANUAL) }
        val r = reader("c4")
        r.awaitChapter("c4")
        (1..3).forEach { r.onPageChanged(it) }
        waitFor("oferta") { r.state.value.endOffer != null }
        assertFalse(r.state.value.endOffer!!.ask)
        assertFalse(completed("c4"))
        // Volver atrás quita el aviso.
        r.onPageChanged(2)
        assertEquals(null, r.state.value.endOffer)
    }

    @Test fun endOfChapterRules() {
        // En capítulos cortos solo cuenta pasar de una en una; en largos, hasta 3 de golpe.
        assertTrue(EndOfChapter.natural(from = 2, to = 3, total = 4))
        assertFalse(EndOfChapter.natural(from = 0, to = 3, total = 4))
        assertTrue(EndOfChapter.natural(from = 37, to = 40, total = 41))
        assertFalse(EndOfChapter.natural(from = 30, to = 40, total = 41))
        assertFalse(EndOfChapter.natural(from = 5, to = 3, total = 41))
        assertTrue(EndOfChapter.natural(from = 0, to = 1, total = 2))
        val d = EndOfChapter::decide
        assertEquals(EndOfChapter.Decision.COMPLETE, d(CompletionMode.AUTO, true, false))
        assertEquals(EndOfChapter.Decision.OFFER, d(CompletionMode.AUTO, false, false))
        assertEquals(EndOfChapter.Decision.COMPLETE, d(CompletionMode.CONFIRM, true, false))
        assertEquals(EndOfChapter.Decision.ASK, d(CompletionMode.CONFIRM, false, false))
        assertEquals(EndOfChapter.Decision.OFFER, d(CompletionMode.MANUAL, true, false))
        // Releer uno ya leído no vuelve a preguntar ni lo toca.
        CompletionMode.entries.forEach { assertEquals(EndOfChapter.Decision.NOTHING, d(it, false, true)) }
        assertEquals(CompletionMode.AUTO, CompletionMode.from(null))
        assertEquals(CompletionMode.AUTO, CompletionMode.from("raro"))
        assertEquals(CompletionMode.MANUAL, CompletionMode.from("MANUAL"))
    }

    @Test fun completedChapterStaysCompletedWhenReread() = runBlocking {
        val chapter = Chapter("c5", "md1", "5", null, null, "es", emptyList(), 4, null)
        repository.saveProgress(chapter, 3, 4)
        assertTrue(repository.progress("c5")!!.completed)
        // Releer desde el principio no lo desmarca ni reduce lo leído.
        repository.saveProgress(chapter, 0, 4, canComplete = false)
        assertTrue(repository.progress("c5")!!.completed)
        assertEquals(0, repository.progress("c5")!!.lastPage)
    }

    /** Releer un capítulo ya leído: al volver se sigue por donde se iba y "Continuar" no salta al siguiente. */
    @Test fun aRereadResumesWhereItWasLeft() {
        val chapter = Chapter("c2", "md1", "2", null, null, "es", emptyList(), 4, null)
        runBlocking {
            repository.saveProgress(chapter, 3, 4)
            repository.saveProgress(chapter, 1, 4, pageOffset = 300, canComplete = false)
        }
        val continued = ReaderViewModel("md1", "c2", repository, settings, advanceIfRead = true, saved = SavedStateHandle()).also { opened += it }
        continued.awaitChapter("c2")
        assertEquals(1, continued.state.value.startPage)
        assertEquals(300, continued.state.value.startOffset)
        assertTrue(runBlocking { repository.progress("c2") }!!.completed)
        // Leído hasta el final (sin relectura a medias): "Continuar" abre el siguiente, desde el principio.
        runBlocking { repository.saveProgress(chapter, 3, 4) }
        val next = ReaderViewModel("md1", "c2", repository, settings, advanceIfRead = true, saved = SavedStateHandle()).also { opened += it }
        next.awaitChapter("c3")
        assertEquals(0, next.state.value.startPage)
    }

    @Test fun retryingAPageEscalatesAndNeverLoops() {
        val r = reader("c2")
        r.awaitChapter("c2")
        val before = r.state.value.pages
        val consultas = atHome.get()
        // Falla la página 3 por un error de conexión cualquiera.
        r.onPageFailed(2, java.io.IOException("reset"))
        assertEquals(PageFailureKind.UNKNOWN, r.pageRetry[2]!!.failure!!.kind)

        // Primer intento: solo se vuelve a pedir la imagen (sin caché); no se consulta a la fuente.
        r.retryPage(2)
        waitFor("primer intento") { r.pageRetry[2]?.token == 1 }
        assertEquals(consultas, atHome.get())
        assertEquals(before, r.state.value.pages)
        // Mientras se intenta, otro toque no lanza otro intento.
        r.retryPage(2)
        assertEquals(1, r.pageRetry[2]!!.attempts)

        // Sigue fallando: el segundo intento vuelve a consultar el capítulo y cambia solo esa página.
        r.onPageFailed(2, java.io.IOException("reset"))
        r.retryPage(2)
        waitFor("segundo intento") { r.pageRetry[2]?.token == 2 }
        assertEquals(consultas + 1, atHome.get())
        val after = r.state.value.pages
        assertTrue(after[2] != before[2])
        assertEquals(before.filterIndexed { i, _ -> i != 2 }, after.filterIndexed { i, _ -> i != 2 })
        assertEquals("La fuente dio una dirección nueva para esta página.", r.pageRetry[2]!!.note)

        // Carga bien: desaparece el aviso.
        r.onPageLoaded(2)
        assertEquals(null, r.pageRetry[2])
    }

    @Test fun pageErrorsAreExplained() {
        assertEquals(PageFailureKind.NOT_FOUND, PageErrors.describe(java.io.IOException("HTTP error 404")).kind)
        assertEquals(PageFailureKind.FORBIDDEN, PageErrors.describe(java.io.IOException("HTTP 403")).kind)
        assertEquals(PageFailureKind.SERVER, PageErrors.describe(java.io.IOException("HTTP error 503")).kind)
        assertEquals(PageFailureKind.OFFLINE, PageErrors.describe(java.net.UnknownHostException("x")).kind)
        assertEquals(PageFailureKind.TIMEOUT, PageErrors.describe(java.net.SocketTimeoutException("t")).kind)
        assertEquals(PageFailureKind.NOT_IMAGE, PageErrors.describe(java.io.IOException(PageErrors.NOT_IMAGE_MESSAGE)).kind)
        assertEquals(PageFailureKind.DECODE, PageErrors.describe(IllegalStateException("Failed to decode")).kind)
        assertEquals(PageFailureKind.LOCAL, PageErrors.describe(null, local = true).kind)
        // Una dirección caducada se arregla consultando de nuevo el capítulo.
        assertTrue(PageErrors.describe(java.io.IOException("HTTP error 404")).refreshHelps)
        assertTrue(PageErrors.looksLikeText("  <!DOCTYPE html>".toByteArray()))
        assertTrue(!PageErrors.looksLikeText(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1)))
        // El diagnóstico no lleva direcciones.
        val text = PageErrors.diagnosis(PageRetry(attempts = 2, failure = PageErrors.describe(java.io.IOException("HTTP error 404")), lastAction = "x"))!!
        assertTrue(text, text.contains("HTTP 404") && text.contains("Reintentos: 2") && !text.contains("http"))
    }

    /**
     * Auditoría v1.0.62 §4: con Wi-Fi se precarga la lista de páginas del siguiente capítulo; al pasar a
     * él no se vuelve a pedir (el cambio de capítulo no espera a la fuente). Sin Wi-Fi, con «solo Wi-Fi»,
     * no se precarga nada.
     */
    @Test fun nextChapterPageListIsPrefetchedOnUnmeteredNetworkAndReused() {
        runBlocking { settings.setPrefetchChapters(1); settings.setPrefetchWifiOnly(true) }
        val vm = reader("c1")
        vm.unmetered = { true }
        vm.awaitChapter("c1")
        val before = atHome.get()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(2_000))
        waitFor("precarga del capítulo 2") { vm.prefetch.value.any { it.chapterId == "c2" } }
        assertEquals("una sola petición de la lista de páginas del siguiente", before + 1, atHome.get())
        assertEquals(1, vm.prefetch.value.size)
        vm.openChapter("c2")
        vm.awaitChapter("c2")
        assertTrue("usa la lista precargada", vm.metrics.pageListFromPrefetch)
        assertEquals("no se vuelve a pedir", before + 1, atHome.get())
        assertTrue(vm.metrics.transitionMs != null)
    }

    @Test fun nothingIsPrefetchedOnMeteredNetworkWithWifiOnly() {
        runBlocking { settings.setPrefetchChapters(2); settings.setPrefetchWifiOnly(true) }
        val vm = reader("c1")
        vm.unmetered = { false }
        vm.awaitChapter("c1")
        val before = atHome.get()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(3_000))
        repeat(20) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }
        assertEquals(before, atHome.get())
        assertTrue(vm.prefetch.value.isEmpty())
        // Desactivada: tampoco con Wi-Fi.
        runBlocking { settings.setPrefetchChapters(0) }
        val off = reader("c3")
        off.unmetered = { true }
        off.awaitChapter("c3")
        val count = atHome.get()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(3_000))
        repeat(20) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }
        assertEquals(count, atHome.get())
        runBlocking { settings.setPrefetchChapters(1) }
    }

    /** Anexo del lector §7/§15: un capítulo ya descargado se lee del archivo; la precarga no pide nada de él. */
    @Test fun downloadedChaptersAreNotPrefetched() {
        val downloads = com.mangamanhwa.app.data.download.DownloadManager(context, db)
        repository = MangaRepository(MangaDexApi(client, json), db, repository.extensions, downloads = downloads)
        runBlocking {
            val row = com.mangamanhwa.app.data.download.DownloadEntity(
                chapterId = "c2", mangaId = "md1", mangaTitle = "Player", coverUrl = null, originalLanguage = "ko",
                chapterNumber = "2", chapterVolume = null, chapterTitle = null, language = "es", groups = "",
                publishedAt = null, state = com.mangamanhwa.app.data.download.DownloadState.DONE.name, pagesDone = 2,
                pageCount = 2, createdAt = 1, sourceId = "md1",
            )
            val file = downloads.fileFor(row).apply { parentFile!!.mkdirs() }
            java.util.zip.ZipOutputStream(file.outputStream()).use { zip ->
                (1..2).forEach { zip.putNextEntry(java.util.zip.ZipEntry("00$it.jpg")); zip.write(byteArrayOf(1, 2, 3)); zip.closeEntry() }
            }
            db.downloadDao().upsert(listOf(row))
            settings.setPrefetchChapters(2); settings.setPrefetchWifiOnly(false)
        }
        val vm = reader("c1")
        vm.awaitChapter("c1")
        val before = atHome.get()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(3_000))
        waitFor("precarga del capítulo 3") { vm.prefetch.value.any { it.chapterId == "c3" } }
        assertEquals("solo la lista del capítulo 3, no la del 2 descargado", before + 1, atHome.get())
        assertTrue(vm.prefetch.value.none { it.chapterId == "c2" })
        // Al abrirlo, sus páginas salen del archivo descargado, sin pedir nada.
        vm.openChapter("c2")
        vm.awaitChapter("c2")
        assertEquals(before + 1, atHome.get())
        assertTrue(vm.state.value.pages.all { it.startsWith(com.mangamanhwa.app.data.download.DownloadedPageFetcher.SCHEME) })
        runBlocking { settings.setPrefetchChapters(1) }
    }

    /** Con 2 capítulos se preparan los dos siguientes; al cambiar de capítulo se cancela lo anterior. */
    @Test fun twoChaptersAreQueuedAndChangingChapterCancels() {
        runBlocking { settings.setPrefetchChapters(2); settings.setPrefetchWifiOnly(false) }
        val vm = reader("c1")
        vm.awaitChapter("c1")
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(2_000))
        // Entre una lista y la siguiente hay una pausa (no se castiga a la fuente).
        waitFor("dos capítulos") { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(200)); vm.prefetch.value.size == 2 }
        assertEquals(listOf("c2", "c3"), vm.prefetch.value.map { it.chapterId })
        vm.openChapter("c4")
        assertTrue("lo del capítulo anterior se descarta al instante", vm.prefetch.value.isEmpty())
        vm.awaitChapter("c4")
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(2_000))
        waitFor("siguiente de c4") { vm.prefetch.value.isNotEmpty() }
        assertEquals(listOf("c5"), vm.prefetch.value.map { it.chapterId })
        assertTrue(vm.prefetch.value.all { it.forChapter == "c4" })
        runBlocking { settings.setPrefetchChapters(1); settings.setPrefetchWifiOnly(true) }
    }

    /**
     * §5: «Buscar alternativa» desde una página. Sin otras fuentes termina diciendo que no hay; un
     * resultado que llega tarde no toca un capítulo abierto entretanto (se descarta).
     */
    @Test fun pageAlternativeSearchEndsAndIsDiscardedWhenChapterChanges() {
        val vm = reader("c1")
        vm.awaitChapter("c1")
        vm.findPageAlternative(2)
        waitFor("búsqueda terminada") { vm.state.value.pageAlternative?.searching == false }
        val done = vm.state.value.pageAlternative!!
        assertEquals("c1", done.chapterId)
        assertEquals(2, done.page)
        assertTrue(done.linked.orEmpty().isEmpty() && done.extended.orEmpty().isEmpty())
        // Se busca otra vez y se cambia de capítulo antes de que termine: no queda nada del anterior.
        vm.findPageAlternative(3)
        vm.openChapter("c2")
        assertEquals(null, vm.state.value.pageAlternative)
        vm.awaitChapter("c2")
        repeat(20) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }
        assertEquals(null, vm.state.value.pageAlternative)
    }
}

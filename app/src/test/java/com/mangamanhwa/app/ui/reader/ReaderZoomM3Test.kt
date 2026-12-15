package com.mangamanhwa.app.ui.reader

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.compose.ui.geometry.Offset
import com.mangamanhwa.app.data.ReaderOption
import com.mangamanhwa.app.data.ReaderPrefs
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.mangamanhwa.app.data.MangaRepository
import com.mangamanhwa.app.data.CompletionMode
import com.mangamanhwa.app.data.ReaderMode
import com.mangamanhwa.app.data.SettingsRepository
import com.mangamanhwa.app.data.extensions.ExtensionCatalog
import com.mangamanhwa.app.data.extensions.ExtensionManager
import com.mangamanhwa.app.data.extensions.ExtensionRepoClient
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.remote.MangaDexApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Path.Companion.toOkioPath
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * M3 §2-3 (pruebas 31 y 32) con la interfaz real (`ReaderScreen` + `ReaderViewModel`) y una fuente simulada:
 * «Quitar zoom» en derecha a izquierda, izquierda a derecha y doble página (también con el menú oculto), y el
 * arrastre de una página ampliada, que mueve la imagen y solo pasa de página con un gesto nuevo e
 * intencionado desde el borde. Sin peticiones reales.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h640dp-xhdpi")
class ReaderZoomM3Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val context = RuntimeEnvironment.getApplication()
    private val json = Json { ignoreUnknownKeys = true }

    private val pagesPerChapter = 5
    private val imageRequests = ConcurrentHashMap<String, AtomicInteger>()
    private val images = ConcurrentHashMap<String, ByteArray>()
    private lateinit var cacheDir: File

    private fun color(c: Int, p: Int): Int = android.graphics.Color.HSVToColor(floatArrayOf(((c * pagesPerChapter + p) * 37f) % 360f, 0.8f, 0.9f))

    private fun image(c: Int, p: Int): ByteArray = images.getOrPut("$c/$p") {
        val bitmap = Bitmap.createBitmap(720, 1000, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawRect(0f, 0f, 720f, 1000f, Paint().apply { color = color(c, p) })
        ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray().also { bitmap.recycle() }
    }

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val url = chain.request().url
        val path = url.encodedPath
        if (url.host == "img.test") {
            imageRequests.getOrPut(url.toString()) { AtomicInteger() }.incrementAndGet()
            Thread.sleep(20)
            // /data/c<N>/<p>.png
            val c = url.pathSegments[1].removePrefix("c").toInt()
            val p = url.pathSegments[2].removeSuffix(".png").toInt()
            return@addInterceptor Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(image(c, p).toResponseBody("image/png".toMediaType())).build()
        }
        Thread.sleep(30)
        val body = when {
            path.startsWith("/at-home/server/") -> {
                val chapter = url.pathSegments.last()
                val files = (0 until pagesPerChapter).joinToString(",") { "\"$it.png\"" }
                """{"baseUrl":"https://img.test","chapter":{"hash":"$chapter","data":[$files]}}"""
            }
            path.endsWith("/feed") -> {
                val items = (1..3).joinToString(",") { n -> """{"id":"c$n","attributes":{"chapter":"$n","title":"Capítulo $n","translatedLanguage":"es","pages":$pagesPerChapter}}""" }
                """{"data":[$items],"total":3}"""
            }
            path.startsWith("/manga/") -> """{"data":{"id":"md1","attributes":{"title":{"es":"Obra de prueba"},"originalLanguage":"ja"}}}"""
            else -> "{}"
        }
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }.build()

    private lateinit var db: AppDatabase
    private lateinit var repository: MangaRepository
    private lateinit var settings: SettingsRepository

    @Before fun setUp() {
        NativeGraphics.warmUp()
        cacheDir = File(context.cacheDir, "zoom-m3-${System.nanoTime()}").apply { mkdirs() }
        val loader = ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { client })) }
            .memoryCache { MemoryCache.Builder().maxSizeBytes(24L * 1024 * 1024).build() }
            .diskCache { DiskCache.Builder().directory(cacheDir.toOkioPath()).maxSizeBytes(64L * 1024 * 1024).build() }
            .build()
        SingletonImageLoader.setUnsafe(loader)
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val manager = ExtensionManager(context, ExtensionRepoClient(client, json), client).also { it.start() }
        runBlocking { withTimeout(20_000) { manager.ready.first { it } } }
        repository = MangaRepository(MangaDexApi(client, json), db, ExtensionCatalog(manager))
        settings = SettingsRepository(context)
        runBlocking {
            settings.setReaderMode(ReaderMode.PAGED_RTL)
            settings.setReaderOption(ReaderOption.DOUBLE_PAGE, null)
            // Los ajustes (DataStore) se conservan entre pruebas del mismo proceso: cada una parte del de serie.
            settings.setCompletion(CompletionMode.AUTO)
        }
    }

    @After fun tearDown() {
        if (!::db.isInitialized) return
        @OptIn(coil3.annotation.DelicateCoilApi::class) SingletonImageLoader.reset()
        val until = System.currentTimeMillis() + 15_000
        while (ProgressWriter.inFlight.get() > 0 && System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        db.close()
        cacheDir.deleteRecursively()
    }

    private var synced = System.currentTimeMillis()

    /** El reloj de Android en Robolectric no avanza solo: se adelanta lo mismo que el tiempo real. */
    private fun syncClock() {
        val now = System.currentTimeMillis()
        val elapsed = now - synced
        synced = now
        if (elapsed > 0) shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(elapsed))
    }

    private fun waitFor(ms: Long, what: String, done: () -> Boolean) {
        val until = System.currentTimeMillis() + ms
        while (!done()) {
            check(System.currentTimeMillis() < until) { "No llegó: $what" }
            rule.mainClock.advanceTimeBy(16)
            Thread.sleep(8)
            syncClock()
        }
    }

    private fun open(chapterId: String): ReaderViewModel {
        val vm = ReaderViewModel("md1", chapterId, repository, settings, advanceIfRead = false, saved = SavedStateHandle())
        synced = System.currentTimeMillis()
        rule.setContent { ReaderScreen(vm, onBack = {}) }
        waitFor(30_000, "capítulo $chapterId") { vm.state.value.chapter?.id == chapterId && vm.state.value.pages.isNotEmpty() }
        settle()
        return vm
    }

    private fun settle() {
        repeat(20) { rule.mainClock.advanceTimeBy(50); Thread.sleep(10); syncClock() }
        rule.waitForIdle()
    }

    private fun resetShown() = rule.onAllNodesWithTag("quitar-zoom").fetchSemanticsNodes().isNotEmpty()

    /** Pellizco abriendo los dedos en el centro de la pantalla. */
    private fun zoomIn() {
        rule.onRoot().performTouchInput {
            pinch(center - Offset(40f, 0f), center - Offset(260f, 0f), center + Offset(40f, 0f), center + Offset(260f, 0f), durationMillis = 400)
        }
        settle()
        waitFor(5_000, "zoom") { resetShown() }
    }

    /** Un dedo de [from] a [to] (en proporción al ancho), a media altura. */
    private fun drag(from: Float, to: Float, ms: Long = 500) {
        rule.onRoot().performTouchInput {
            swipe(Offset(width * from, height * 0.5f), Offset(width * to, height * 0.5f), durationMillis = ms)
        }
        settle()
    }

    private fun page(vm: ReaderViewModel) = vm.state.value.currentPage

    private fun resetKeepsPageAndProgress(mode: ReaderMode) {
        runBlocking { settings.setReaderMode(mode) }
        val vm = open("c1")
        assertEquals(mode, vm.state.value.mode)
        assertFalse("sin zoom no hay botón", resetShown())
        zoomIn()
        val before = page(vm)
        // Con el menú oculto sigue a mano.
        rule.onRoot().performTouchInput { click(center) }
        settle()
        rule.onNodeWithTag("quitar-zoom").assertIsDisplayed()
        rule.onNodeWithText("Quitar zoom", substring = true).assertExists()
        rule.onNodeWithTag("quitar-zoom").performClick()
        settle()
        waitFor(5_000, "sin zoom") { !resetShown() }
        assertEquals("no cambia de página ($mode)", before, page(vm))
        assertEquals("c1", vm.state.value.chapter?.id)
        assertFalse("no marca nada", vm.state.value.chapterRead)
        // Sin zoom, el paginador vuelve a pasar de página con el gesto de siempre.
        val forward = if (mode == ReaderMode.PAGED_RTL) 0.2f to 0.8f else 0.8f to 0.2f
        drag(forward.first, forward.second, ms = 250)
        waitFor(5_000, "página siguiente sin zoom ($mode)") { page(vm) == before + 1 }
    }

    @Test fun t31_resetButtonRightToLeft() = resetKeepsPageAndProgress(ReaderMode.PAGED_RTL)

    @Test fun t31_resetButtonLeftToRight() = resetKeepsPageAndProgress(ReaderMode.PAGED_LTR)

    @Test fun t31_resetButtonInDoublePage() {
        runBlocking { settings.setReaderOption(ReaderOption.DOUBLE_PAGE, "ALWAYS") }
        val vm = open("c1")
        // La portada va sola: se pasa al primer par (derecha a izquierda: el dedo hacia la derecha).
        drag(0.2f, 0.8f, ms = 250)
        waitFor(5_000, "primer par") { page(vm) == 2 }
        zoomIn()
        rule.onNodeWithTag("quitar-zoom").performClick()
        settle()
        waitFor(5_000, "sin zoom") { !resetShown() }
        assertEquals("sigue en el mismo par", 2, page(vm))
    }

    @Test fun t32_panningAZoomedPageMovesTheImageAndTurnsOnlyWithAnIntentionalSwipe() {
        val vm = open("c1")
        drag(0.2f, 0.8f, ms = 250)
        waitFor(5_000, "página 2") { page(vm) == 1 }
        zoomIn()
        // Un arrastre corto mueve la imagen, no la página.
        drag(0.5f, 0.35f)
        assertEquals(1, page(vm))
        assertTrue(resetShown())
        // Un arrastre largo que llega al borde a mitad de camino tampoco pasa de página.
        drag(0.9f, 0.1f, ms = 900)
        assertEquals("llegar al borde a mitad de gesto no pasa de página", 1, page(vm))
        assertTrue("la imagen sigue ampliada", resetShown())
        // Desde el borde, un gesto corto no basta.
        drag(0.55f, 0.45f, ms = 300)
        assertEquals(1, page(vm))
        // Ni uno corto que acaba en la zona de toque del borde: con la imagen en el borde nadie usaba el
        // movimiento y al soltar contaba como tocar el borde (el cambio de página accidental de v1.0.132).
        drag(0.45f, 0.28f, ms = 300)
        assertEquals("un arrastre no es un toque en el borde", 1, page(vm))
        assertTrue(resetShown())
        // Un gesto nuevo y claro desde el borde sí: dedo a la izquierda, en derecha a izquierda, es atrás.
        drag(0.8f, 0.2f, ms = 400)
        waitFor(5_000, "página anterior") { page(vm) == 0 }
        // Lo que se deja atrás vuelve a su tamaño: no hay dos zooms a la vez.
        waitFor(5_000, "sin zoom en la nueva") { !resetShown() }
        assertEquals("c1", vm.state.value.chapter?.id)
    }

    @Test fun t32_aZoomedLastPageNeverChangesChapter() {
        val vm = open("c1")
        // A la última página.
        repeat(pagesPerChapter - 1) { drag(0.2f, 0.8f, ms = 250) }
        waitFor(5_000, "última") { page(vm) == pagesPerChapter - 1 }
        zoomIn()
        // Hasta el borde de «adelante» (derecha a izquierda: el izquierdo) y un gesto claro: va a la tarjeta del final.
        drag(0.1f, 0.9f, ms = 900)
        drag(0.2f, 0.8f, ms = 400)
        settle()
        assertEquals("sigue en el capítulo 1", "c1", vm.state.value.chapter?.id)
        waitFor(5_000, "tarjeta del final") { rule.onAllNodesWithTag("fin-capitulo", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun brightnessDefaultsToTheSystemOneAndIsNeverPerWork() {
        // M3 §3: sin elegir nada, el brillo es el del sistema; y no hay brillo por obra que sobrescribir.
        assertEquals(null, ReaderPrefs.resolve(emptyMap()).brightness)
        assertFalse(ReaderOption.BRIGHTNESS.perWork)
        assertEquals(null, ReaderPrefs.brightnessOf(ReaderPrefs.SYSTEM_BRIGHTNESS))
    }
}

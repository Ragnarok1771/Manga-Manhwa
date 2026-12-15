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
 * Prueba 13 de M2 §23 con la interfaz real (`ReaderScreen` + `ReaderViewModel`, lector vertical): tras la
 * última imagen aparece la tarjeta «Fin del capítulo» sin tapar la última página; leer hasta ella marca el
 * capítulo (modo automático); los toques en los bordes no cambian de capítulo; «Siguiente capítulo» abre el
 * siguiente; en el último se dice que se está al día; en modo manual, «Marcar como leído» lo marca.
 * Fuente simulada, sin peticiones reales.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h640dp-xhdpi")
class ReaderEndCardM2Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val context = RuntimeEnvironment.getApplication()
    private val json = Json { ignoreUnknownKeys = true }

    private val pagesPerChapter = 3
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
            path.startsWith("/manga/") -> """{"data":{"id":"md1","attributes":{"title":{"es":"Obra de prueba"},"originalLanguage":"ko"}}}"""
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
        cacheDir = File(context.cacheDir, "endcard-${System.nanoTime()}").apply { mkdirs() }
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
            settings.setReaderMode(ReaderMode.VERTICAL)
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

    // La lista vertical es tocable y une la semántica de su contenido: se mira el árbol sin unir.
    private fun cardShown() = rule.onAllNodesWithTag("fin-capitulo", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /** Desliza hacia arriba, como al leer, hasta que la tarjeta del final está entera en la pantalla. */
    private fun readToTheEnd() {
        var swipes = 0
        while (!cardShown() && swipes < 40) {
            rule.onNodeWithTag("lista-vertical").performTouchInput { swipeUp(durationMillis = 300) }
            rule.waitForIdle()
            syncClock()
            swipes++
        }
        assertTrue("la tarjeta del final aparece tras la última imagen", cardShown())
        repeat(3) {
            rule.onNodeWithTag("lista-vertical").performTouchInput { swipeUp(durationMillis = 300) }
            rule.waitForIdle()
            syncClock()
        }
        rule.onNodeWithTag("fin-capitulo", useUnmergedTree = true).assertIsDisplayed()
    }

    private fun open(chapterId: String): ReaderViewModel {
        val vm = ReaderViewModel("md1", chapterId, repository, settings, advanceIfRead = false, saved = SavedStateHandle())
        synced = System.currentTimeMillis()
        rule.setContent { ReaderScreen(vm, onBack = {}) }
        waitFor(30_000, "capítulo $chapterId") { vm.state.value.chapter?.id == chapterId && vm.state.value.pages.isNotEmpty() }
        return vm
    }

    @Test fun t13_verticalEndCardMarksOffersNextAndNeverChangesChapterByItself() {
        val vm = open("c1")
        readToTheEnd()
        rule.onNodeWithText("Fin del capítulo", useUnmergedTree = true).assertIsDisplayed()
        // Leer hasta el final (modo automático) lo marca, y la tarjeta lo dice.
        runCatching { waitFor(10_000, "capítulo 1 leído") { vm.state.value.chapterRead } }
            .onFailure { throw AssertionError("no consta como leído: ${vm.readLog.lines()} oferta=${vm.state.value.endOffer} página=${vm.state.value.currentPage}", it) }
        rule.onNodeWithText("✓ Leído", useUnmergedTree = true).assertIsDisplayed()
        waitFor(10_000, "guardado") { runBlocking { repository.progress("c1")?.completed == true } }
        rule.onNodeWithText("Siguiente: Capítulo 2", substring = true, useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Volver a la ficha", useUnmergedTree = true).assertExists()
        assertTrue(rule.onAllNodesWithText("Capítulo anterior", useUnmergedTree = true).fetchSemanticsNodes().isEmpty())

        // Tocar los bordes, o seguir deslizando, no cambia de capítulo.
        rule.onNodeWithTag("lista-vertical").performTouchInput { click(centerLeft.copy(x = 10f)) }
        rule.onNodeWithTag("lista-vertical").performTouchInput { click(centerRight.copy(x = width - 10f)) }
        repeat(3) { rule.onNodeWithTag("lista-vertical").performTouchInput { swipeUp(durationMillis = 200) } }
        rule.waitForIdle()
        syncClock()
        assertEquals("c1", vm.state.value.chapter?.id)

        // «Siguiente capítulo» abre el 2, sin marcarlo.
        rule.onNodeWithText("Siguiente capítulo", useUnmergedTree = true).performScrollTo().performClick()
        waitFor(30_000, "capítulo 2") { vm.state.value.chapter?.id == "c2" && vm.state.value.pages.isNotEmpty() }
        assertFalse(vm.state.value.chapterRead)
        assertTrue(runBlocking { repository.progress("c2")?.completed != true })
    }

    @Test fun t13_lastChapterSaysUpToDateAndManualModeMarksOnlyWithTheButton() {
        runBlocking { settings.setCompletion(CompletionMode.MANUAL) }
        val vm = open("c3")
        readToTheEnd()
        // El último de la fuente: no hay siguiente y se dice que se está al día (la obra no consta como finalizada).
        rule.onNodeWithText("Estás al día: no hay más capítulos en esta fuente por ahora.", useUnmergedTree = true).assertExists()
        assertTrue(rule.onAllNodesWithText("Siguiente capítulo", useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        rule.onNodeWithText("Capítulo anterior", useUnmergedTree = true).assertExists()
        // Manual: llegar al final no lo marca; el botón sí.
        rule.waitForIdle()
        syncClock()
        assertFalse(vm.state.value.chapterRead)
        rule.onNodeWithText("Marcar como leído", useUnmergedTree = true).performScrollTo().performClick()
        waitFor(10_000, "marcado a mano") { vm.state.value.chapterRead }
        rule.onNodeWithText("✓ Leído", useUnmergedTree = true).assertExists()
        waitFor(10_000, "guardado") { runBlocking { repository.progress("c3")?.completed == true } }
        assertEquals("c3", vm.state.value.chapter?.id)
    }
}

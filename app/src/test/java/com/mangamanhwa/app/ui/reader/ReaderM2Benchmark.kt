package com.mangamanhwa.app.ui.reader

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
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
import org.junit.Assume.assumeTrue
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
 * Medición del lector vertical real (`ReaderScreen` + `ReaderViewModel`) para comparar versiones (M2 §24).
 * El mismo archivo compila con v1.0.120 y con M2: solo usa lo que existe en las dos.
 *
 * Simulado: JVM + Robolectric, fuente simulada (datos 150 ms, cada imagen 60 ms, 720×2000 px, 3 capítulos
 * de 16 páginas). Los tiempos son de este entorno y sirven para comparar versiones entre sí, no para saber
 * cuánto tarda en el teléfono. Ninguna petición real.
 *
 * Solo bajo demanda: `./gradlew :app:testDebugUnitTest --tests '*ReaderM2Benchmark' -Dperf=<archivo.md>`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h640dp-xhdpi")
class ReaderM2Benchmark {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val context = RuntimeEnvironment.getApplication()
    private val json = Json { ignoreUnknownKeys = true }

    private val pagesPerChapter = 16
    private val imageRequests = ConcurrentHashMap<String, AtomicInteger>()
    private val decodes = AtomicInteger()
    private val images = ConcurrentHashMap<String, ByteArray>()
    private lateinit var cacheDir: File

    /** Color único de cada página (capítulo c, página p): así se sabe qué página se ve y si está en negro. */
    private fun color(c: Int, p: Int): Int = android.graphics.Color.HSVToColor(floatArrayOf(((c * pagesPerChapter + p) * 7f) % 360f, 0.8f, 0.9f))

    private fun image(c: Int, p: Int): ByteArray = images.getOrPut("$c/$p") {
        val bitmap = Bitmap.createBitmap(720, 2000, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawRect(0f, 0f, 720f, 2000f, Paint().apply { color = color(c, p) })
        ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray().also { bitmap.recycle() }
    }

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val url = chain.request().url
        val path = url.encodedPath
        if (url.host == "img.test") {
            imageRequests.getOrPut(url.toString()) { AtomicInteger() }.incrementAndGet()
            Thread.sleep(60)
            // /data/c<N>/<p>.png
            val c = url.pathSegments[1].removePrefix("c").toInt()
            val p = url.pathSegments[2].removeSuffix(".png").toInt()
            return@addInterceptor Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(image(c, p).toResponseBody("image/png".toMediaType())).build()
        }
        Thread.sleep(150)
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
        assumeTrue("Solo bajo demanda (-Dperf=<archivo.md>)", !System.getProperty("perf").isNullOrBlank())
        Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).apply {
            copyPixelsToBuffer(java.nio.ByteBuffer.allocate(4))
            recycle()
        }
        cacheDir = File(context.cacheDir, "bench-${System.nanoTime()}").apply { mkdirs() }
        val loader = ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { client })) }
            .memoryCache { MemoryCache.Builder().maxSizeBytes(48L * 1024 * 1024).build() }
            .diskCache { DiskCache.Builder().directory(cacheDir.toOkioPath()).maxSizeBytes(256L * 1024 * 1024).build() }
            .eventListener(object : coil3.EventListener() {
                override fun decodeEnd(request: coil3.request.ImageRequest, decoder: coil3.decode.Decoder, options: coil3.request.Options, result: coil3.decode.DecodeResult?) {
                    decodes.incrementAndGet()
                }
            })
            .build()
        SingletonImageLoader.setUnsafe(loader)
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val manager = ExtensionManager(context, ExtensionRepoClient(client, json), client).also { it.start() }
        runBlocking { withTimeout(20_000) { manager.ready.first { it } } }
        repository = MangaRepository(MangaDexApi(client, json), db, ExtensionCatalog(manager))
        settings = SettingsRepository(context)
        runBlocking {
            settings.setReaderMode(ReaderMode.VERTICAL)
            // La red simulada no es Wi-Fi: sin esto la precarga (solo Wi-Fi de serie) no actuaría.
            settings.setPrefetchWifiOnly(false)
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

    /** Qué página se ve en el centro de la pantalla: (capítulo, página), o null si está en negro o es otra cosa. */
    private fun centerPage(): Pair<Int, Int>? {
        val shot = rule.onRoot().captureToImage().asAndroidBitmap()
        val pixel = shot.getPixel(shot.width / 2, shot.height / 2)
        for (c in 1..3) for (p in 0 until pagesPerChapter) if (pixel == color(c, p)) return c to p
        return null
    }

    private fun heapMb(): Long {
        System.gc()
        val r = Runtime.getRuntime()
        return (r.totalMemory() - r.freeMemory()) / (1024 * 1024)
    }

    private data class Run(
        val openMs: Long,
        val swipes: Int,
        val blankAfterSwipe: Int,
        val readMs: Long,
        val nextMs: Long,
        val nextPrefetched: Int,
        val restoreMs: Long,
        val restoredPage: Int,
        val requests: Int,
        val repeated: Int,
        val decodes: Int,
        val heapMb: Long,
    )

    private var synced = System.currentTimeMillis()

    /**
     * El reloj de Android en Robolectric no avanza solo: sin esto, las esperas de la app (como la de 1,5 s
     * antes de empezar la precarga) no terminarían nunca. Se adelanta lo mismo que el tiempo real.
     */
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

    private fun measure(): Run {
        val vm = mutableStateOf<ReaderViewModel?>(ReaderViewModel("md1", "c1", repository, settings, advanceIfRead = false, saved = SavedStateHandle()))
        synced = System.currentTimeMillis()
        val t0 = System.nanoTime()
        rule.setContent { vm.value?.let { ReaderScreen(it, onBack = {}) } }
        // 1. Abrir: hasta ver la primera página.
        waitFor(30_000, "primera página") { centerPage()?.first == 1 }
        val openMs = (System.nanoTime() - t0) / 1_000_000

        // 2. Leer el capítulo 1 deslizando hasta su última página; tras cada gesto, ¿se ve una página o negro?
        var swipes = 0
        var blank = 0
        val t1 = System.nanoTime()
        while (swipes < 120) {
            val seen = centerPage()
            if (seen == 1 to pagesPerChapter - 1 || seen?.first == 2) break
            rule.onRoot().performTouchInput { swipeUp(durationMillis = 300) }
            swipes++
            rule.waitForIdle()
            syncClock()
            if (centerPage() == null) {
                blank++
                // Se espera a que aparezca (como haría quien lee) antes del siguiente gesto.
                runCatching { waitFor(10_000, "página tras deslizar") { centerPage() != null } }
            }
        }
        val readMs = (System.nanoTime() - t1) / 1_000_000

        // 3. Siguiente capítulo: imágenes del 2 ya pedidas (precarga) y tiempo hasta ver su primera página.
        val prefetched = imageRequests.keys.count { it.contains("/c2/") }
        val t2 = System.nanoTime()
        vm.value!!.openNext()
        waitFor(30_000, "capítulo 2") { centerPage()?.first == 2 }
        val nextMs = (System.nanoTime() - t2) / 1_000_000

        // Leer un poco del 2 y salir (como al cerrar el lector).
        repeat(6) {
            rule.onRoot().performTouchInput { swipeUp(durationMillis = 300) }
            rule.waitForIdle()
            syncClock()
            runCatching { waitFor(10_000, "página del 2") { centerPage() != null } }
        }
        val leftAt = centerPage()?.second ?: -1
        vm.value!!.onPause()
        vm.value = null
        rule.waitForIdle()
        waitFor(15_000, "guardado") {
            shadowOf(Looper.getMainLooper()).idle()
            ProgressWriter.inFlight.get() == 0
        }

        // 4. Volver a abrir el capítulo 2: tiempo hasta ver la página en la que se dejó.
        val t3 = System.nanoTime()
        vm.value = ReaderViewModel("md1", "c2", repository, settings, advanceIfRead = false, saved = SavedStateHandle())
        waitFor(30_000, "restaurar") { centerPage()?.first == 2 && (centerPage()?.second ?: 0) > 0 }
        val restoreMs = (System.nanoTime() - t3) / 1_000_000
        val restoredPage = centerPage()?.second ?: -1
        println("BENCH dejado en ${leftAt + 1}, reabierto en ${restoredPage + 1}")

        val requests = imageRequests.values.sumOf { it.get() }
        val repeated = imageRequests.values.sumOf { (it.get() - 1).coerceAtLeast(0) }
        println("BENCH repetidas: " + imageRequests.filter { it.value.get() > 1 }.map { "${it.key}×${it.value.get()}" }.sorted())
        return Run(openMs, swipes, blank, readMs, nextMs, prefetched, restoreMs, restoredPage, requests, repeated, decodes.get(), heapMb())
    }

    @Test fun benchmark() {
        val r = measure()
        val line = "| ${r.openMs} | ${r.swipes} | ${r.blankAfterSwipe} | ${r.readMs} | ${r.nextPrefetched} de $pagesPerChapter | ${r.nextMs} | " +
            "${r.restoreMs} (página ${r.restoredPage + 1}) | ${r.requests} | ${r.repeated} | ${r.decodes} | ${r.heapMb} |"
        println("BENCH $line")
        File(System.getProperty("perf")!!).appendText(line + "\n")
    }
}

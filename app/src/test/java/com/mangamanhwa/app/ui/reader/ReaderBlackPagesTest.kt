package com.mangamanhwa.app.ui.reader

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.ImageRequest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Path.Companion.toOkioPath
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * P0 de M1.2 (anexo «páginas negras»): una página que ya se vio y sale de la pantalla tiene que volver a
 * verse al regresar a ella. Se comprueba lo que se DIBUJA (el color de la página), no solo que la
 * petición terminó. Páginas de colores distintos servidas por un servidor simulado (ninguna petición real).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h640dp-mdpi")
class ReaderBlackPagesTest {
    @get:Rule val rule = createComposeRule()
    private val context = RuntimeEnvironment.getApplication()

    private val palette = listOf(
        0xFFE53935.toInt(), 0xFF43A047.toInt(), 0xFF1E88E5.toInt(), 0xFFFDD835.toInt(),
        0xFF8E24AA.toInt(), 0xFF00ACC1.toInt(), 0xFFFB8C00.toInt(), 0xFF6D4C41.toInt(),
        0xFFD81B60.toInt(), 0xFF7CB342.toInt(), 0xFF3949AB.toInt(), 0xFFC0CA33.toInt(),
    )
    private val images = ConcurrentHashMap<String, ByteArray>()
    private val requests = ConcurrentHashMap<String, AtomicInteger>()
    @Volatile private var offline = false
    private lateinit var cacheDir: File
    private lateinit var loader: ImageLoader

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val url = chain.request().url.toString()
        requests.getOrPut(url) { AtomicInteger() }.incrementAndGet()
        if (offline) throw java.io.IOException("Sin conexión (simulada)")
        val bytes = images[url]
        val builder = Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
        if (bytes == null) builder.code(404).message("No").body("".toResponseBody(null)).build()
        else builder.code(200).message("OK").body(bytes.toResponseBody("image/png".toMediaType())).build()
    }.build()

    @Before fun setUp() {
        cacheDir = File(context.cacheDir, "black-pages-${System.nanoTime()}").apply { mkdirs() }
        loader = ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { client })) }
            .memoryCache { MemoryCache.Builder().maxSizeBytes(MEMORY_BYTES).build() }
            .diskCache { DiskCache.Builder().directory(cacheDir.toOkioPath()).maxSizeBytes(64L * 1024 * 1024).build() }
            .build()
        SingletonImageLoader.setUnsafe(loader)
        com.mangamanhwa.app.data.ReaderPriority.reset()
    }

    @After fun tearDown() {
        cacheDir.deleteRecursively()
    }

    /** Una página de color liso (PNG) de [w]×[h], servida en una dirección propia. */
    private fun page(i: Int, w: Int = 720, h: Int = 1_000): String {
        val url = "https://img.test/c1/p$i.png"
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply { color = palette[i % palette.size] })
        images[url] = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        bitmap.recycle()
        return url
    }

    private fun show(urls: List<String>) {
        val infos = mutableStateMapOf<String, PageInfo>()
        rule.setContent {
            LazyColumn(Modifier.fillMaxSize().background(Color.Black).testTag(LIST)) {
                itemsIndexed(urls, key = { index, _ -> index }) { index, url ->
                    VerticalPage(url, index, WIDTH, infos[url], onInfo = { infos[url] = it })
                }
            }
        }
    }

    /** Lleva la página [i] arriba del todo y comprueba que se ve con su color (no negra). */
    private fun assertShown(i: Int, what: String) {
        rule.onNodeWithTag(LIST).performScrollToIndex(i)
        rule.waitUntil(15_000) {
            rule.onAllNodes(androidx.compose.ui.test.hasTestTag("$PAGE_READY_TAG$i")).fetchSemanticsNodes().isNotEmpty() ||
                rule.onAllNodes(androidx.compose.ui.test.hasTestTag("$PAGE_FAILED_TAG$i")).fetchSemanticsNodes().isNotEmpty()
        }
        rule.waitForIdle()
        val failed = rule.onAllNodes(androidx.compose.ui.test.hasTestTag("$PAGE_FAILED_TAG$i")).fetchSemanticsNodes().isNotEmpty()
        assertTrue("$what: la página ${i + 1} quedó en error", !failed)
        val shot = rule.onNodeWithTag("$PAGE_READY_TAG$i").captureToImage().asAndroidBitmap()
        val pixel = shot.getPixel(shot.width / 2, minOf(shot.height - 1, 20))
        assertEquals("$what: color de la página ${i + 1}", Integer.toHexString(palette[i % palette.size]), Integer.toHexString(pixel))
    }

    private fun scrollThrough(n: Int, what: String) {
        for (i in 0 until n) assertShown(i, "$what (bajando)")
        for (i in n - 1 downTo 0) assertShown(i, "$what (subiendo)")
    }

    // 1, 2, 3, 4: bajar y volver, subir y volver, varias veces.
    @Test fun pagesComeBackAfterScrollingAwayInBothDirections() {
        val urls = (0 until 10).map { page(it) }
        show(urls)
        repeat(3) { scrollThrough(urls.size, "vuelta ${it + 1}") }
        // Lo que ya se vio no se vuelve a pedir a la red (está en la caché).
        assertTrue(urls.all { (requests[it]?.get() ?: 0) == 1 })
    }

    // 5, 6: tiras muy largas (troceadas y por partes) y tamaños distintos.
    @Test fun tallAndMixedPagesComeBack() {
        val urls = listOf(
            page(0), page(1, 720, 9_000), page(2, 600, 900), page(3, 720, 40_000), page(4, 1_080, 1_600), page(5),
        )
        show(urls)
        repeat(2) { scrollThrough(urls.size, "vuelta ${it + 1}") }
    }

    // 11: la caché de memoria se vacía (Android pide memoria): se recupera del disco.
    @Test fun pagesComeBackAfterTheMemoryCacheIsCleared() {
        val urls = (0 until 8).map { page(it) }
        show(urls)
        scrollThrough(urls.size, "antes")
        loader.memoryCache?.clear()
        scrollThrough(urls.size, "sin caché de memoria")
        assertTrue(urls.all { (requests[it]?.get() ?: 0) == 1 })
    }

    // 12 y 19: sin memoria ni disco, se vuelve a pedir; sin conexión, error con acciones (nunca negro).
    @Test fun pagesComeBackAfterBothCachesAreCleared() {
        val urls = (0 until 6).map { page(it) }
        show(urls)
        scrollThrough(urls.size, "antes")
        loader.memoryCache?.clear()
        loader.diskCache?.clear()
        scrollThrough(urls.size, "sin cachés")
    }

    // 13: la precarga del lector (al disco, sin decodificar) de las mismas páginas no deja negras las vistas.
    @Test fun prefetchOfTheSamePagesDoesNotBlankThem() {
        val urls = (0 until 8).map { page(it) }
        show(urls)
        scrollThrough(urls.size, "antes")
        kotlinx.coroutines.runBlocking {
            urls.forEach { url ->
                loader.execute(
                    ImageRequest.Builder(context).data(url)
                        .memoryCachePolicy(coil3.request.CachePolicy.DISABLED)
                        .decoderFactory(DiskOnlyDecoder)
                        .build(),
                )
            }
        }
        scrollThrough(urls.size, "tras la precarga")
    }

    companion object {
        private const val LIST = "reader-list"
        private const val WIDTH = 360
        /** Caché de memoria pequeña, como en un móvil con varias páginas grandes: obliga a expulsar. */
        private const val MEMORY_BYTES = 6L * 1024 * 1024
    }
}

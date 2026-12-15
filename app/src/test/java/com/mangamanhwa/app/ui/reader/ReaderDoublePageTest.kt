package com.mangamanhwa.app.ui.reader

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.mangamanhwa.app.data.ReaderMode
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
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * M2 §8 y §11 con el lector de páginas real, en horizontal: dos páginas a la vez en el orden del manga
 * (la primera a la derecha), la portada y las panorámicas solas, sin deformarlas, sin pedir imágenes de
 * más; la tarjeta del final es una página más y no tapa la última; al volver a una página sola se sigue
 * en la misma página.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w640dp-h360dp-mdpi")
class ReaderDoublePageTest {
    @get:Rule val rule = createComposeRule()
    private val context = RuntimeEnvironment.getApplication()

    private val palette = listOf(0xFFE53935.toInt(), 0xFF43A047.toInt(), 0xFF1E88E5.toInt(), 0xFFFDD835.toInt(), 0xFF8E24AA.toInt(), 0xFF00ACC1.toInt())
    private val images = ConcurrentHashMap<String, ByteArray>()
    private val requests = ConcurrentHashMap<String, AtomicInteger>()
    private lateinit var cacheDir: File
    private lateinit var loader: ImageLoader

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val url = chain.request().url.toString()
        requests.getOrPut(url) { AtomicInteger() }.incrementAndGet()
        val bytes = images[url]
        val builder = Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
        if (bytes == null) builder.code(404).message("No").body("".toResponseBody(null)).build()
        else builder.code(200).message("OK").body(bytes.toResponseBody("image/png".toMediaType())).build()
    }.build()

    @Before fun setUp() {
        NativeGraphics.warmUp()
        cacheDir = File(context.cacheDir, "double-${System.nanoTime()}").apply { mkdirs() }
        loader = ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { client })) }
            .memoryCache { MemoryCache.Builder().maxSizeBytes(6L * 1024 * 1024).build() }
            .diskCache { DiskCache.Builder().directory(cacheDir.toOkioPath()).maxSizeBytes(64L * 1024 * 1024).build() }
            .build()
        SingletonImageLoader.setUnsafe(loader)
    }

    @After fun tearDown() {
        @OptIn(coil3.annotation.DelicateCoilApi::class) SingletonImageLoader.reset()
        cacheDir.deleteRecursively()
    }

    /** Una página de un color; [wide]: panorámica (más ancha que alta). */
    private fun page(i: Int, wide: Boolean = false): String {
        val url = "https://img.test/doble/p$i.png"
        val (w, h) = if (wide) 1_400 to 1_000 else 700 to 1_000
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply { color = palette[i % palette.size] })
        images[url] = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        bitmap.recycle()
        return url
    }

    private fun pixel(fx: Float): Int {
        val shot = rule.onNodeWithTag("paged").captureToImage().asAndroidBitmap()
        return shot.getPixel((shot.width * fx).toInt(), shot.height / 2)
    }

    private fun hex(c: Int) = Integer.toHexString(c)

    @Test fun pairsInMangaOrderPanoramaAloneAndEndCard() {
        // 0 portada, 1-2 par, 3 panorámica (sola), 4-5 par.
        val urls = (0 until 6).map { page(it, wide = it == 3) }
        val jump = mutableStateOf<Int?>(null)
        val double = mutableStateOf(true)
        val shown = CopyOnWriteArrayList<Pair<Int, Int>>()
        val single = CopyOnWriteArrayList<Int>()
        var pastEnd = 0
        var onCard = false
        val state = ReaderState(pages = urls, mode = ReaderMode.PAGED_RTL, loading = false)
        rule.setContent {
            Box(Modifier.fillMaxSize().background(Color.Black).testTag("paged")) {
                PagedReader(
                    state = state,
                    pageRetry = emptyMap(),
                    onPageFailed = { _, _ -> },
                    onPageLoaded = {},
                    onRetryPage = {},
                    rightToLeft = true,
                    jumpRequest = jump.value,
                    onJumpHandled = { jump.value = null },
                    onPageChanged = { single += it },
                    onToggleOverlay = {},
                    onPastEnd = { pastEnd++ },
                    double = double.value,
                    onSpreadShown = { first, last -> if (double.value) shown += first to last else single += last },
                    onEndCardShown = { onCard = it },
                    endCard = { Text("Fin del capítulo", color = Color.White) },
                )
            }
        }

        // El par 1-2: en manga la 1 va a la derecha y la 2 a la izquierda.
        jump.value = 1
        rule.waitUntil(15_000) { pixel(0.75f) == palette[1] && pixel(0.25f) == palette[2] }
        assertEquals(hex(palette[1]), hex(pixel(0.75f)))
        assertEquals(hex(palette[2]), hex(pixel(0.25f)))
        rule.waitUntil(5_000) { shown.lastOrNull() == (1 to 2) }

        // La 3 es panorámica: al saberlo (al cargarla), va sola y se ve entera en el centro.
        jump.value = 3
        rule.waitUntil(15_000) { pixel(0.5f) == palette[3] && shown.lastOrNull() == (3 to 3) }

        // El último par (4-5) y, pasando hacia delante (en manga, toque a la izquierda), la tarjeta del final.
        jump.value = 4
        rule.waitUntil(15_000) { pixel(0.75f) == palette[4] && pixel(0.25f) == palette[5] }
        assertEquals(4 to 5, shown.last())
        rule.onNodeWithTag("paged").performTouchInput { click(centerLeft.copy(x = 20f)) }
        rule.waitUntil(10_000) { onCard }
        rule.onNodeWithText("Fin del capítulo").assertExists()
        assertEquals(1, pastEnd)

        // De vuelta al último par y a una página: se sigue en la 4 (la primera del par), no en otra.
        rule.onNodeWithTag("paged").performTouchInput { click(centerRight.copy(x = width - 20f)) }
        rule.waitUntil(10_000) { !onCard && pixel(0.75f) == palette[4] }
        double.value = false
        rule.waitUntil(10_000) { pixel(0.5f) == palette[4] }
        rule.waitForIdle()
        assertEquals(4, single.last())

        // Ninguna imagen se pidió dos veces a la red.
        assertTrue(requests.entries.joinToString { "${it.key}=${it.value}" }, requests.values.all { it.get() == 1 })
    }

    /**
     * Pruebas 1 y 2 de §23: una página a la vez. De derecha a izquierda (manga), se avanza con un toque a la
     * izquierda o deslizando hacia la derecha; de izquierda a derecha, al revés. El otro lado retrocede.
     */
    private fun directionWorks(rightToLeft: Boolean) {
        val urls = (0 until 4).map { page(it) }
        val jump = mutableStateOf<Int?>(null)
        val pages = CopyOnWriteArrayList<Int>()
        val state = ReaderState(pages = urls, mode = if (rightToLeft) ReaderMode.PAGED_RTL else ReaderMode.PAGED_LTR, loading = false)
        rule.setContent {
            Box(Modifier.fillMaxSize().background(Color.Black).testTag("paged")) {
                PagedReader(
                    state = state,
                    pageRetry = emptyMap(),
                    onPageFailed = { _, _ -> },
                    onPageLoaded = {},
                    onRetryPage = {},
                    rightToLeft = rightToLeft,
                    jumpRequest = jump.value,
                    onJumpHandled = { jump.value = null },
                    onPageChanged = { pages += it },
                    onToggleOverlay = {},
                    onPastEnd = {},
                    double = false,
                )
            }
        }
        val node = rule.onNodeWithTag("paged")
        fun on(i: Int) {
            rule.waitUntil(15_000) { pixel(0.5f) == palette[i] }
            rule.waitForIdle()
            assertEquals(i, pages.last())
        }
        on(0)
        // Toque en el lado de avanzar.
        node.performTouchInput { if (rightToLeft) click(centerLeft.copy(x = 20f)) else click(centerRight.copy(x = width - 20f)) }
        on(1)
        // Deslizar en el sentido de avanzar.
        node.performTouchInput { if (rightToLeft) swipeRight() else swipeLeft() }
        on(2)
        // El otro lado retrocede.
        node.performTouchInput { if (rightToLeft) click(centerRight.copy(x = width - 20f)) else click(centerLeft.copy(x = 20f)) }
        on(1)
        node.performTouchInput { if (rightToLeft) swipeLeft() else swipeRight() }
        on(0)
    }

    @Test fun t01_rightToLeftTapsAndSwipes() = directionWorks(rightToLeft = true)

    @Test fun t02_leftToRightTapsAndSwipes() = directionWorks(rightToLeft = false)
}

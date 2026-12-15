package com.mangamanhwa.app.ui.reader

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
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
import java.util.concurrent.atomic.AtomicInteger

/**
 * Prueba 7 del anexo del lector: manga en el modo de páginas (derecha a izquierda), con el lector de
 * páginas real. Ir hacia delante y volver: cada página se vuelve a DIBUJAR con su color (no negra), y lo
 * ya visto no se pide otra vez a la red, también tras vaciar la caché de memoria.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h640dp-mdpi")
class ReaderPagedPagesTest {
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
        cacheDir = File(context.cacheDir, "paged-${System.nanoTime()}").apply { mkdirs() }
        loader = ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { client })) }
            .memoryCache { MemoryCache.Builder().maxSizeBytes(6L * 1024 * 1024).build() }
            .diskCache { DiskCache.Builder().directory(cacheDir.toOkioPath()).maxSizeBytes(64L * 1024 * 1024).build() }
            .build()
        SingletonImageLoader.setUnsafe(loader)
    }

    @After fun tearDown() {
        // El cargador de imágenes de Coil es de todo el proceso: no se deja a las pruebas siguientes.
        @OptIn(coil3.annotation.DelicateCoilApi::class) SingletonImageLoader.reset()
        cacheDir.deleteRecursively()
    }

    private fun page(i: Int): String {
        val url = "https://img.test/manga/p$i.png"
        val bitmap = Bitmap.createBitmap(700, 1_000, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawRect(0f, 0f, 700f, 1_000f, Paint().apply { color = palette[i % palette.size] })
        images[url] = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        bitmap.recycle()
        return url
    }

    @Test fun mangaPagesComeBackInPagedMode() {
        val urls = (0 until 6).map { page(it) }
        val jump = mutableStateOf<Int?>(null)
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
                    onPageChanged = {},
                    onToggleOverlay = {},
                    onPastEnd = {},
                )
            }
        }
        fun assertShown(i: Int, what: String) {
            jump.value = i
            rule.waitUntil(15_000) {
                val shot = rule.onNodeWithTag("paged").captureToImage().asAndroidBitmap()
                shot.getPixel(shot.width / 2, shot.height / 2) == palette[i % palette.size]
            }
            val shot = rule.onNodeWithTag("paged").captureToImage().asAndroidBitmap()
            assertEquals("$what: página ${i + 1}", Integer.toHexString(palette[i % palette.size]), Integer.toHexString(shot.getPixel(shot.width / 2, shot.height / 2)))
        }
        repeat(2) { round ->
            for (i in urls.indices) assertShown(i, "vuelta ${round + 1}, hacia delante")
            for (i in urls.indices.reversed()) assertShown(i, "vuelta ${round + 1}, hacia atrás")
        }
        loader.memoryCache?.clear()
        for (i in urls.indices) assertShown(i, "sin caché de memoria")
        assertTrue(urls.all { (requests[it]?.get() ?: 0) == 1 })
    }
}

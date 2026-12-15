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
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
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
import kotlinx.coroutines.launch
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
    // API v2 de pruebas de Compose: las corrutinas vuelven siempre al hilo de la prueba. Con la v1, una
    // página que volvía de cargar en un hilo de fondo podía seguir allí y hacer el fotograma fuera del hilo
    // principal (CalledFromWrongThreadException, M2 complemento §6; ver docs/m2-lector-avanzado.md §5).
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
    @Volatile private var delayMs = 0L
    /** Si no es null, el servidor retiene las respuestas hasta que se abra o se cancele la petición (una página que no llega). */
    @Volatile private var hold: java.util.concurrent.CountDownLatch? = null
    private lateinit var cacheDir: File
    private lateinit var loader: ImageLoader

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val url = chain.request().url.toString()
        requests.getOrPut(url) { AtomicInteger() }.incrementAndGet()
        if (offline) throw java.io.IOException("Sin conexión (simulada)")
        if (delayMs > 0) Thread.sleep(delayMs)
        // Como una conexión real: si se cancela la petición (el límite de 45 s), deja de esperar.
        hold?.let { h ->
            while (!h.await(20, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                if (chain.call().isCanceled()) throw java.io.IOException("Canceled")
            }
        }
        val bytes = images[url]
        val builder = Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
        if (bytes == null) builder.code(404).message("No").body("".toResponseBody(null)).build()
        else builder.code(200).message("OK").body(bytes.toResponseBody("image/png".toMediaType())).build()
    }.build()

    @Before fun setUp() {
        NativeGraphics.warmUp()
        cacheDir = File(context.cacheDir, "black-pages-${System.nanoTime()}").apply { mkdirs() }
        loader = ImageLoader.Builder(context)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { client }))
                add(com.mangamanhwa.app.data.download.DownloadedPageFetcher.Factory())
            }
            .memoryCache { MemoryCache.Builder().maxSizeBytes(MEMORY_BYTES).build() }
            .diskCache { DiskCache.Builder().directory(cacheDir.toOkioPath()).maxSizeBytes(64L * 1024 * 1024).build() }
            .build()
        SingletonImageLoader.setUnsafe(loader)
        com.mangamanhwa.app.data.ReaderPriority.reset()
        // El reloj de la prueba corre más que el real mientras gira el indicador de carga: con el límite
        // de 45 s, una página que tarda unas décimas de segundo reales en decodificarse podía darse por
        // caducada. Una página que de verdad no llegue sigue fallando (por la espera de 15 s de la prueba).
        pageTimeoutMs = Long.MAX_VALUE
    }

    @After fun tearDown() {
        hold?.countDown()
        hold = null
        pageTimeoutMs = PAGE_TIMEOUT_MS
        // El cargador de imágenes de Coil es de todo el proceso: no se deja a las pruebas siguientes.
        @OptIn(coil3.annotation.DelicateCoilApi::class) SingletonImageLoader.reset()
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

    /** Si se ve el lector (false: la app pasó a segundo plano y Android se llevó la pantalla). */
    private val visible = androidx.compose.runtime.mutableStateOf(true)
    /** Reintentos pedidos con «Reintentar página», como los lleva el lector. */
    private val retries = mutableStateMapOf<Int, PageRetry>()
    /** El último error de cada página (para decir por qué falló, si una prueba falla). */
    private val errors = ConcurrentHashMap<Int, String>()

    private fun show(urls: List<String>) {
        val infos = mutableStateMapOf<String, PageInfo>()
        rule.setContent {
            if (visible.value) {
                LazyColumn(Modifier.fillMaxSize().background(Color.Black).testTag(LIST)) {
                    itemsIndexed(urls, key = { index, _ -> index }) { index, url ->
                        VerticalPage(
                            url, index, WIDTH, infos[url], onInfo = { infos[url] = it },
                            retry = retries[index],
                            onFailed = { errors[index] = it?.let { e -> "${e::class.simpleName}: ${e.message}" } ?: "sin detalle" },
                            onRetry = { retries[index] = PageRetry(token = (retries[index]?.token ?: 0) + 1) },
                        )
                    }
                }
            }
        }
    }

    private fun inPage(i: Int, text: String) = rule.onNode(
        androidx.compose.ui.test.hasText(text) and
            androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag("$PAGE_FAILED_TAG$i")),
    )

    private fun exists(tag: String) =
        rule.onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    /** Lleva la página [i] arriba y espera a que quede en error: con sus acciones a la vista, nunca negra. */
    private fun assertFailedWithActions(i: Int, what: String) {
        rule.onNodeWithTag(LIST).performScrollToIndex(i)
        rule.waitUntil(15_000) { exists("$PAGE_FAILED_TAG$i") || exists("$PAGE_READY_TAG$i") }
        rule.waitForIdle()
        assertTrue("$what: la página ${i + 1} debía quedar en error", exists("$PAGE_FAILED_TAG$i"))
        listOf("No cargó la página ${i + 1}", "Reintentar página", "Buscar alternativa", "Diagnóstico").forEach {
            inPage(i, it).assertExists()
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
        assertTrue("$what: la página ${i + 1} quedó en error (${errors[i]})", !failed)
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

    // 4 y 25: lento y rápido. Con una red lenta se baja de golpe hasta el final (las páginas que se
    // estaban cargando se cancelan al salir) y se vuelve: cada una se vuelve a pedir y se ve.
    @Test fun fastScrollCancelsLoadsThatComeBackLater() {
        val urls = (0 until 12).map { page(it) }
        delayMs = 400
        show(urls)
        rule.onNodeWithTag(LIST).performScrollToIndex(urls.lastIndex)
        rule.onNodeWithTag(LIST).performScrollToIndex(0)
        rule.onNodeWithTag(LIST).performScrollToIndex(urls.lastIndex)
        for (i in urls.indices.reversed()) assertShown(i, "red lenta, volviendo tras bajar deprisa")
        delayMs = 0
        scrollThrough(urls.size, "red rápida")
        // Las cancelaciones no dejan pedidas de más: como mucho una vez por cada vez que se cargó la página.
        assertTrue(urls.all { (requests[it]?.get() ?: 0) in 1..3 })
    }

    // 12 y 23: se pierde la conexión con el capítulo ya leído: lo visto sigue saliendo del disco; lo que
    // no está en ningún sitio queda en error con sus acciones (no negro) y vuelve al recuperar la conexión.
    @Test fun losingAndRecoveringTheConnection() {
        val urls = (0 until 6).map { page(it) }
        show(urls)
        scrollThrough(urls.size, "con conexión")
        offline = true
        loader.memoryCache?.clear()
        scrollThrough(urls.size, "sin conexión, desde el disco")
        loader.memoryCache?.clear()
        loader.diskCache?.clear()
        assertFailedWithActions(urls.lastIndex, "sin conexión ni copia")
        offline = false
        inPage(urls.lastIndex, "Reintentar página").performClick()
        assertShown(urls.lastIndex, "al recuperar la conexión y reintentar")
        // Las que siguen a la vista en error se recuperan con su «Reintentar página» (no hay reintentos
        // solos); las que salieron de la pantalla vuelven solas al pasar por ellas otra vez.
        for (i in urls.lastIndex - 1 downTo 0) {
            rule.onNodeWithTag(LIST).performScrollToIndex(i)
            rule.waitForIdle()
            if (exists("$PAGE_FAILED_TAG$i")) inPage(i, "Reintentar página").performClick()
            assertShown(i, "al recuperar la conexión")
        }
    }

    // 24: una imagen dañada (no se puede decodificar) es un error con sus acciones, sin bucles de reintentos.
    // Una página que no llega nunca no se queda en negro: a los 45 s es un error con sus acciones. El reloj
    // se lleva a mano (sin avance automático), para que no dependa de lo rápido que vaya el equipo.
    @Test fun aPageThatNeverArrivesBecomesAnErrorAfterTheLimit() {
        pageTimeoutMs = PAGE_TIMEOUT_MS
        val urls = listOf(page(0))
        // La página no llega mientras dura la prueba (antes, 4 s reales: con el equipo muy cargado podía
        // llegar antes de mirar). Y el reloj solo se adelanta cuando la petición ya está en marcha.
        hold = java.util.concurrent.CountDownLatch(1)
        rule.mainClock.autoAdvance = false
        show(urls)
        val started = System.currentTimeMillis()
        while ((requests[urls[0]]?.get() ?: 0) == 0 && System.currentTimeMillis() - started < 20_000) {
            rule.mainClock.advanceTimeByFrame()
            Thread.sleep(10)
        }
        assertTrue("la página se ha pedido", (requests[urls[0]]?.get() ?: 0) > 0)
        rule.mainClock.advanceTimeBy(PAGE_TIMEOUT_MS / 2)
        assertTrue("a mitad del límite sigue cargando", !exists("${PAGE_FAILED_TAG}0") && !exists("${PAGE_READY_TAG}0"))
        rule.mainClock.advanceTimeBy(PAGE_TIMEOUT_MS / 2 + 1_000)
        // El límite ya pasó; la petición cancelada puede terminar de soltarse en otro hilo justo después del
        // último fotograma avanzado y, con el reloj parado, la pantalla no se redibuja sola (fallo
        // intermitente de la prueba, revisión de M2 §6). Se avanzan fotogramas, sin adelantar el límite.
        val waited = System.currentTimeMillis()
        while (!exists("${PAGE_FAILED_TAG}0") && System.currentTimeMillis() - waited < 5_000) {
            rule.mainClock.advanceTimeByFrame()
            Thread.sleep(10)
        }
        assertTrue("pasado el límite, en error", exists("${PAGE_FAILED_TAG}0"))
        assertTrue(errors[0].orEmpty().contains(PageErrors.TIMEOUT_MESSAGE))
        listOf("No cargó la página 1", "Reintentar página", "Buscar alternativa", "Diagnóstico").forEach {
            inPage(0, it).assertExists()
        }
    }

    @Test fun aBrokenImageIsAnErrorNotABlankPage() {
        val urls = (0 until 4).map { page(it) }
        images[urls[2]] = ByteArray(2_000) { (it * 31).toByte() }
        show(urls)
        assertShown(0, "antes de la dañada")
        assertShown(1, "antes de la dañada")
        assertFailedWithActions(2, "imagen dañada")
        assertShown(3, "después de la dañada")
        Thread.sleep(1_000)
        rule.waitForIdle()
        assertTrue("sin reintentos solos", (requests[urls[2]]?.get() ?: 0) <= 2)
        // Al volver a ella, se intenta otra vez (una vez) y sigue en error, nunca negra.
        assertShown(0, "volviendo arriba")
        assertFailedWithActions(2, "imagen dañada al volver")
        assertTrue((requests[urls[2]]?.get() ?: 0) <= 4)
    }

    // 11 y offline total: un capítulo descargado (CBZ) se lee sin red, incluso sin cachés; nada se pide.
    @Test fun downloadedChapterIsShownWithoutAnyNetwork() {
        offline = true
        val cbz = File(cacheDir, "capitulo.cbz")
        val urls = java.util.zip.ZipOutputStream(cbz.outputStream()).use { zip ->
            (0 until 6).map { i ->
                val bytes = images.remove(page(i))!!
                zip.putNextEntry(java.util.zip.ZipEntry("%03d.png".format(i)))
                zip.write(bytes)
                zip.closeEntry()
                com.mangamanhwa.app.data.download.DownloadedPageFetcher.uri(cbz, "%03d.png".format(i))
            }
        }
        show(urls)
        scrollThrough(urls.size, "descargado, sin conexión")
        loader.memoryCache?.clear()
        loader.diskCache?.clear()
        scrollThrough(urls.size, "descargado, sin cachés")
        assertTrue("ninguna petición a la red", requests.isEmpty())
    }

    // 21: la app pasa a segundo plano (Android se lleva la pantalla y libera memoria) y se vuelve.
    @Test fun pagesComeBackAfterReturningFromTheBackground() {
        val urls = (0 until 8).map { page(it) }
        show(urls)
        scrollThrough(urls.size, "antes")
        visible.value = false
        rule.waitForIdle()
        loader.memoryCache?.clear()
        visible.value = true
        rule.waitForIdle()
        scrollThrough(urls.size, "al volver")
        assertTrue(urls.all { (requests[it]?.get() ?: 0) == 1 })
    }

    // 18 y 19: mientras se lee, otras imágenes se bajan a la vez (descargas y precarga): lo visible se ve.
    @Test fun pagesAreShownWhileOtherImagesAreBeingFetched() {
        val urls = (0 until 8).map { page(it) }
        val others = (20 until 50).map { page(it) }
        delayMs = 50
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO)
        val jobs = others.chunked(10).map { chunk ->
            scope.launch {
                chunk.forEach { url ->
                    loader.execute(
                        ImageRequest.Builder(context).data(url)
                            .memoryCachePolicy(coil3.request.CachePolicy.DISABLED)
                            .decoderFactory(DiskOnlyDecoder).build(),
                    )
                }
            }
        }
        show(urls)
        repeat(2) { scrollThrough(urls.size, "con otras imágenes bajando, vuelta ${it + 1}") }
        kotlinx.coroutines.runBlocking { jobs.forEach { it.join() } }
        assertTrue(others.all { (requests[it]?.get() ?: 0) == 1 })
    }

    companion object {
        private const val LIST = "reader-list"
        private const val WIDTH = 360
        /** Caché de memoria pequeña, como en un móvil con varias páginas grandes: obliga a expulsar. */
        private const val MEMORY_BYTES = 6L * 1024 * 1024
    }
}

package com.mangamanhwa.app.ui.reader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import coil3.asImage
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.decode.DataSource
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.request.maxBitmapSize
import coil3.size.Dimension
import coil3.size.Precision
import coil3.size.Scale
import coil3.size.Size
import coil3.toBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * Lo que se sabe de una página ya cargada: su tamaño original (el que entrega la fuente) y el que
 * Shiori decodificó para mostrarla. Con él se reserva su alto exacto al volver a ella (el scroll no
 * salta) y se explica la calidad en el diagnóstico.
 */
data class PageInfo(
    val loadedWidth: Int,
    val loadedHeight: Int,
    val originalWidth: Int? = null,
    val originalHeight: Int? = null,
    /** Trozos en que se dibuja (las tiras muy altas no caben en una sola textura). */
    val slices: Int = 1,
    /** De dónde llegó: red, disco, memoria. */
    val origin: String? = null,
    /** Tira muy larga decodificada por partes ([LongImage]). */
    val byParts: Boolean = false,
    /** Aun por partes no cabía en el límite de memoria y se redujo un poco. */
    val reducedForMemory: Boolean = false,
) {
    /** Ancho / alto: se usa para reservar el hueco de la página aunque se haya liberado su imagen. */
    val ratio: Float get() = loadedWidth.toFloat() / loadedHeight.coerceAtLeast(1)
}

/** Cálculos del lector vertical, sin Android (para las pruebas). */
object PageLayout {
    /** Alto máximo de cada trozo: cabe como textura en cualquier móvil (el mínimo habitual es 4096). */
    const val MAX_SLICE = 4096

    /** Mientras no se sabe el tamaño de una página, se reserva una proporción de página típica. */
    const val DEFAULT_RATIO = 0.7f

    /**
     * Tamaño máximo al decodificar: el ancho se limita al de la pantalla (no se amplía nunca) y el alto
     * permite tiras largas sin reducirlas (antes, Coil limitaba a 4096 px por lado y una tira de 720×10000
     * se veía a 295 px de ancho, borrosa). Más alto que esto se reduce, para no agotar la memoria.
     */
    const val MAX_HEIGHT = 16_384

    /** Cortes (desde, alto) para dibujar una imagen de [height] px en trozos de como mucho [max] px. */
    fun slices(height: Int, max: Int = MAX_SLICE): List<Pair<Int, Int>> {
        if (height <= max) return listOf(0 to height)
        val count = (height + max - 1) / max
        val step = (height + count - 1) / count
        return (0 until count).map { i -> (i * step) to minOf(step, height - i * step) }.filter { it.second > 0 }
    }

    /** El hueco que ocupa la página (ancho / alto) aunque no esté cargada. */
    fun ratioFor(info: PageInfo?, fallback: Float = DEFAULT_RATIO): Float = info?.ratio?.takeIf { it > 0f } ?: fallback

    /**
     * Proporción típica de las páginas ya cargadas del capítulo (la mediana): se reserva para las que aún
     * no se conocen, en vez de una página de manga genérica. En un manhwa casi todas las páginas miden lo
     * mismo, así que al cargarse apenas cambia el alto y la lista no se recoloca (Anexo I §4).
     */
    fun typicalRatio(known: Collection<PageInfo>): Float {
        val ratios = known.map { it.ratio }.filter { it > 0f }.sorted()
        return if (ratios.isEmpty()) DEFAULT_RATIO else ratios[ratios.size / 2]
    }

    /**
     * Texto del diagnóstico de calidad de una página, sin datos sensibles (solo la web de la fuente, no
     * la dirección completa). [screenWidth]: ancho de la pantalla en px.
     */
    fun diagnosis(
        source: String?,
        chapter: String?,
        page: Int,
        total: Int,
        info: PageInfo?,
        host: String?,
        screenWidth: Int,
    ): String = buildString {
        appendLine("Fuente: ${source ?: "desconocida"}" + (host?.let { " ($it)" } ?: ""))
        chapter?.let { appendLine("Capítulo: $it") }
        appendLine("Página: ${page + 1} de $total")
        if (info == null) {
            append("Esta página aún no se ha cargado en el modo vertical.")
            return@buildString
        }
        val original = if (info.originalWidth != null && info.originalHeight != null) "${info.originalWidth}×${info.originalHeight} px" else "desconocido"
        appendLine("Tamaño original (el que entrega la fuente): $original")
        appendLine("Tamaño mostrado: ${info.loadedWidth}×${info.loadedHeight} px" + if (info.slices > 1) " en ${info.slices} trozos" else "")
        appendLine("Pantalla: $screenWidth px de ancho")
        info.origin?.let { appendLine("Cargada desde: $it") }
        if (info.byParts) appendLine("Tira muy larga: decodificada por partes" + if (info.reducedForMemory) ", reducida para no pasar del límite de memoria" else ", sin reducir")
        val ow = info.originalWidth
        append(
            when {
                ow != null && ow < screenWidth * 0.75 ->
                    "La fuente entrega esta página con poca resolución: Shiori la muestra tal cual (ampliarla no añade detalle)."
                ow != null && info.loadedWidth < minOf(ow, screenWidth) * 0.9 ->
                    "Shiori la redujo para no agotar la memoria (es una imagen muy grande)."
                else -> "Se muestra con la mejor calidad disponible."
            },
        )
    }
}

internal sealed interface PageLoad {
    /** Pidiéndose o preparándose; [stage] lo dice en pantalla (y en el diagnóstico). */
    data class Loading(val stage: String = STAGE_LOADING) : PageLoad
    class Failed(val error: Throwable?) : PageLoad
    class Ready(val slices: List<ImageBitmap>, val info: PageInfo) : PageLoad

    companion object {
        const val STAGE_LOADING = "Cargando la página…"
        const val STAGE_DECODING = "Preparando la imagen…"
    }
}

/**
 * Páginas troceadas (tiras altas) ya preparadas, guardadas en la caché de memoria de Coil con su propio
 * límite (el mismo de siempre): al volver a una página que se vio hace poco se muestra al momento, sin
 * decodificarla otra vez desde el disco (M1.2, anexo «páginas negras»: desde la v1.0.8x se quitaban de la
 * memoria y cada vuelta exigía decodificarlas de nuevo; mientras tanto el hueco se veía negro).
 */
internal object PreparedPages {
    private fun key(url: String, widthPx: Int, part: Int) =
        coil3.memory.MemoryCache.Key("shiori-page|$widthPx|$part|$url")

    fun get(loader: coil3.ImageLoader, url: String, widthPx: Int): PageLoad.Ready? {
        val cache = loader.memoryCache ?: return null
        val first = cache[key(url, widthPx, 0)] ?: return null
        val info = first.extras[EXTRA_INFO] as? PageInfo ?: return null
        val bitmaps = ArrayList<ImageBitmap>(info.slices)
        for (i in 0 until info.slices) {
            val value = if (i == 0) first else cache[key(url, widthPx, i)] ?: return null
            val bitmap = (value.image as? coil3.BitmapImage)?.bitmap ?: return null
            if (bitmap.isRecycled) return null
            bitmaps += bitmap.asImageBitmap()
        }
        return PageLoad.Ready(bitmaps, info.copy(origin = ORIGIN_PREPARED))
    }

    /** Solo si cabe con holgura (una tira enorme no echa de la memoria todo lo demás). */
    fun put(loader: coil3.ImageLoader, url: String, widthPx: Int, page: PageLoad.Ready) {
        val cache = loader.memoryCache ?: return
        val bytes = page.slices.sumOf { it.width.toLong() * it.height * 4 }
        if (bytes > cache.maxSize / 3) return
        page.slices.forEachIndexed { i, slice ->
            val extras = if (i == 0) mapOf(EXTRA_INFO to page.info) else emptyMap()
            cache[key(url, widthPx, i)] = coil3.memory.MemoryCache.Value(slice.asAndroidBitmap().asImage(), extras)
        }
    }

    fun remove(loader: coil3.ImageLoader, url: String, widthPx: Int, parts: Int = 64) {
        val cache = loader.memoryCache ?: return
        for (i in 0 until parts) if (!cache.remove(key(url, widthPx, i)) && i > 0) break
    }

    const val ORIGIN_PREPARED = "memoria (página ya preparada)"
    private const val EXTRA_INFO = "shiori.pageInfo"
}

/** Tiempo máximo esperando una página: después se muestra un error con sus acciones (nunca negro sin fin). */
internal const val PAGE_TIMEOUT_MS = 45_000L

/**
 * El límite que se aplica: siempre [PAGE_TIMEOUT_MS] en la app. Solo las pruebas de pantalla lo cambian,
 * porque en ellas el reloj de Compose avanza fotograma a fotograma mientras gira el indicador de carga y
 * puede «pasar» 45 s en menos de un segundo real, con la imagen todavía decodificándose en otro hilo.
 */
@Volatile internal var pageTimeoutMs = PAGE_TIMEOUT_MS

/**
 * Una página del lector vertical. Su hueco tiene siempre el alto de la página (el que se midió al
 * cargarla, o uno típico mientras no se sabe), aunque su imagen se libere al salir de la pantalla: así
 * el scroll no salta ni aparecen zonas negras al volver rápido. La imagen se decodifica al ancho de la
 * pantalla (sin ampliar) y, si es una tira muy alta, se dibuja en trozos.
 */
@Composable
fun VerticalPage(
    url: String,
    index: Int,
    widthPx: Int,
    info: PageInfo?,
    onInfo: (PageInfo) -> Unit,
    retry: PageRetry? = null,
    fallbackRatio: Float = PageLayout.DEFAULT_RATIO,
    onFailed: (Throwable?) -> Unit = {},
    onLoaded: () -> Unit = {},
    onRetry: () -> Unit = {},
) {
    val context = LocalContext.current
    val token = retry?.token ?: 0
    val metrics = LocalReaderMetrics.current
    val load by produceState<PageLoad>(PageLoad.Loading(), url, token, widthPx) {
        // Una página que se ve tiene prioridad: mientras carga, la precarga y las descargas esperan
        // (Anexo I §9). Se mide cuánto tarda en estar lista para el diagnóstico de fluidez.
        val started = System.currentTimeMillis()
        // Al reintentar (o al volver a una que falló) se ve que se está cargando, no el error anterior.
        if (value is PageLoad.Failed) value = PageLoad.Loading()
        metrics?.trace?.started(index, url)
        com.mangamanhwa.app.data.ReaderPriority.visibleLoadStarted()
        value = try {
            // Nunca un hueco negro sin fin: si tarda demasiado, error con «Reintentar página».
            kotlinx.coroutines.withTimeoutOrNull(pageTimeoutMs) {
                loadPage(context, url, widthPx, fresh = token > 0) { stage -> value = PageLoad.Loading(stage); metrics?.trace?.stage(index, stage) }
            } ?: PageLoad.Failed(java.io.InterruptedIOException(PageErrors.TIMEOUT_MESSAGE))
        } catch (e: CancellationException) {
            // Salió de la pantalla antes de estar lista: al volver se pide otra vez.
            metrics?.trace?.cancelled(index)
            throw e
        } catch (e: Exception) {
            PageLoad.Failed(e)
        } catch (e: OutOfMemoryError) {
            PageLoad.Failed(java.io.IOException(PageErrors.MEMORY_MESSAGE, e))
        } finally {
            com.mangamanhwa.app.data.ReaderPriority.visibleLoadFinished()
        }
        val ms = System.currentTimeMillis() - started
        when (val v = value) {
            is PageLoad.Ready -> metrics?.trace?.ready(index, v.info, ms)
            is PageLoad.Failed -> metrics?.trace?.failed(index, v.error, ms)
            else -> Unit
        }
        (value as? PageLoad.Ready)?.let { metrics?.pageShown(ms, it.info.origin) }
        when (val v = value) {
            is PageLoad.Ready -> { onInfo(v.info); onLoaded() }
            is PageLoad.Failed -> onFailed(v.error)
            is PageLoad.Loading -> Unit
        }
    }
    val ratio = when (val l = load) {
        is PageLoad.Ready -> l.info.ratio
        else -> PageLayout.ratioFor(info, fallbackRatio)
    }
    when (val l = load) {
        is PageLoad.Ready -> Column(Modifier.fillMaxWidth().aspectRatio(ratio).testTag("$PAGE_READY_TAG$index")) {
            l.slices.forEach { slice ->
                Image(
                    slice,
                    contentDescription = if (l.slices.size == 1) "Página ${index + 1}" else null,
                    contentScale = ContentScale.FillWidth,
                    modifier = Modifier.fillMaxWidth().aspectRatio(slice.width.toFloat() / slice.height.coerceAtLeast(1)),
                )
            }
        }
        is PageLoad.Loading -> Box(Modifier.fillMaxWidth().aspectRatio(ratio).testTag("$PAGE_LOADING_TAG$index")) {
            // En una página alta el centro puede quedar muy lejos de lo que se ve: el aviso se repite arriba,
            // en medio y abajo, para que nunca parezca un hueco negro sin más.
            val tall = ratio < TALL_RATIO
            val text = retry?.working ?: l.stage
            val alignments = if (tall) listOf(Alignment.TopCenter, Alignment.Center, Alignment.BottomCenter) else listOf(Alignment.Center)
            alignments.forEach { alignment ->
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.align(alignment).padding(vertical = if (tall) 96.dp else 0.dp),
                ) {
                    CircularProgressIndicator(color = Color.White.copy(alpha = 0.5f))
                    Text("${index + 1} · $text", color = Color.LightGray, modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
        is PageLoad.Failed -> Box(
            // Sin tamaño conocido, un hueco fijo (no el de una página entera, que dejaría mucho negro).
            (if (info != null) Modifier.fillMaxWidth().aspectRatio(ratio) else Modifier.fillMaxWidth().height(320.dp)).testTag("$PAGE_FAILED_TAG$index"),
            contentAlignment = Alignment.Center,
        ) {
            PageFailedBox(index, retry, onRetry)
        }
    }
}

/** Acciones de una página que no cargó, además de reintentarla (las da el lector). */
class PageActions(val findAlternative: (Int) -> Unit = {}, val diagnose: (Int) -> Unit = {})

val LocalPageActions = androidx.compose.runtime.staticCompositionLocalOf { PageActions() }

/** Mediciones del lector abierto (null fuera del lector, p. ej. en las pruebas de una sola página). */
val LocalReaderMetrics = androidx.compose.runtime.staticCompositionLocalOf<ReaderMetrics?> { null }

internal const val PAGE_READY_TAG = "page-ready-"
internal const val PAGE_LOADING_TAG = "page-loading-"
internal const val PAGE_FAILED_TAG = "page-failed-"
internal const val PAGE_FIND_ALTERNATIVE_TAG = "page-find-alternative"
internal const val PAGE_DIAGNOSE_TAG = "page-diagnose"

/**
 * Página que no cargó (modo vertical y por páginas): el motivo, qué se está haciendo y tres acciones
 * (auditoría v1.0.62 §5): «Reintentar página» (siempre hace algo), «Buscar alternativa» (el mismo
 * capítulo en otra fuente) y «Diagnóstico».
 */
@Composable
internal fun PageFailedBox(index: Int, retry: PageRetry?, onRetry: () -> Unit) {
    val actions = LocalPageActions.current
    val buttonColors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
    val border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.7f))
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
        Text("No cargó la página ${index + 1}", color = Color.White, style = androidx.compose.material3.MaterialTheme.typography.titleSmall)
        Text(
            PageErrors.userText(retry),
            color = Color.LightGray,
            style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.padding(top = 4.dp),
        )
        retry?.note?.let {
            Text(
                it,
                color = Color.LightGray,
                style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        val working = retry?.working
        if (working != null) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                Text(working, color = Color.White, modifier = Modifier.padding(start = 8.dp))
            }
        } else {
            androidx.compose.material3.OutlinedButton(
                onClick = onRetry,
                // Blanco sobre el fondo negro del lector (el color del tema apenas se veía).
                colors = buttonColors,
                border = border,
                modifier = Modifier.padding(top = 8.dp),
            ) { Text("Reintentar página") }
        }
        Row(Modifier.padding(top = 4.dp)) {
            androidx.compose.material3.TextButton(
                onClick = { actions.findAlternative(index) },
                modifier = Modifier.testTag(PAGE_FIND_ALTERNATIVE_TAG),
            ) { Text("Buscar alternativa", color = Color.White) }
            androidx.compose.material3.TextButton(
                onClick = { actions.diagnose(index) },
                modifier = Modifier.testTag(PAGE_DIAGNOSE_TAG),
            ) { Text("Diagnóstico", color = Color.LightGray) }
        }
    }
}

/** Más alta que esto (ancho / alto), el aviso de carga se repite a lo largo de la página. */
private const val TALL_RATIO = 0.35f

private suspend fun loadPage(
    context: android.content.Context,
    url: String,
    widthPx: Int,
    fresh: Boolean,
    onStage: (String) -> Unit = {},
): PageLoad {
    val loader = SingletonImageLoader.get(context)
    if (fresh) {
        PreparedPages.remove(loader, url, widthPx)
        withContext(Dispatchers.IO) { runCatching { loader.diskCache?.remove(url) } }
    } else {
        // Vista hace poco y ya troceada: al momento, sin decodificarla otra vez.
        PreparedPages.get(loader, url, widthPx)?.let { return it }
    }
    val request = ImageRequest.Builder(context)
        .data(url)
        // Al reintentar no se usa nada guardado (podía ser una copia rota); lo nuevo sí se guarda.
        .apply {
            if (fresh) {
                memoryCachePolicy(coil3.request.CachePolicy.WRITE_ONLY)
                diskCachePolicy(coil3.request.CachePolicy.WRITE_ONLY)
            }
        }
        // Al ancho de la pantalla como mucho (INEXACT: nunca se amplía); el alto, el que corresponda.
        .size(Size(Dimension(widthPx.coerceAtLeast(1)), Dimension.Undefined))
        .precision(Precision.INEXACT)
        .scale(Scale.FIT)
        .maxBitmapSize(Size(PageLayout.MAX_SLICE, PageLayout.MAX_HEIGHT))
        // En memoria normal (no de la GPU): así se puede trocear una tira alta.
        .allowHardware(false)
        .build()
    // Una tira muy larga que ya está en el disco (descargada o vista antes): directamente por partes.
    if (!fresh) longPage(loader, null, url, widthPx, origin = if (isLocal(url)) "disco (descarga)" else "disco (caché)", onStage)
        ?.let { return it.also { PreparedPages.put(loader, url, widthPx, it) } }
    val result = when (val r = loader.execute(request)) {
        is SuccessResult -> r
        is coil3.request.ErrorResult -> return PageLoad.Failed(r.throwable)
    }
    // Una imagen vacía (sin píxeles) nunca se da por buena: se pide otra vez una vez, sin cachés; si
    // sigue igual, es un error con sus acciones (no un hueco negro).
    if (result.image !is coil3.BitmapImage || result.image.width <= 1 || result.image.height <= 1) {
        result.memoryCacheKey?.let { loader.memoryCache?.remove(it) }
        if (!fresh) return loadPage(context, url, widthPx, fresh = true, onStage)
        return PageLoad.Failed(IllegalStateException(PageErrors.EMPTY_IMAGE_MESSAGE))
    }
    val origin = when (result.dataSource) {
        DataSource.NETWORK -> "red"
        DataSource.DISK -> "disco (caché o descarga)"
        DataSource.MEMORY_CACHE, DataSource.MEMORY -> "memoria"
    }
    val original = originalSize(loader, result, url)
    if (original != null && LongImage.needed(original.first, original.second, widthPx)) {
        // Coil la redujo para que cupiera de una vez: se libera y se decodifica por partes, sin reducir.
        result.memoryCacheKey?.let { loader.memoryCache?.remove(it) }
        longPage(loader, result, url, widthPx, origin, onStage)?.let { return it.also { PreparedPages.put(loader, url, widthPx, it) } }
    }
    val page = withContext(Dispatchers.Default) { wholePage(result.image.toBitmap(), original, origin) }
    // Troceada, lo que se dibuja son copias: la imagen entera ya no hace falta en la memoria (ocupaba lo
    // mismo otra vez y echaba de la caché las páginas normales, Anexo I §3). Los trozos sí se guardan (con
    // el mismo límite de memoria): así, al volver a ella, se ve al momento.
    if (page.slices.size > 1) {
        result.memoryCacheKey?.let { loader.memoryCache?.remove(it) }
        PreparedPages.put(loader, url, widthPx, page)
    }
    return page
}

private fun wholePage(bitmap: Bitmap, original: Pair<Int, Int>?, origin: String): PageLoad.Ready {
    val cuts = PageLayout.slices(bitmap.height)
    val slices = if (cuts.size == 1) {
        listOf(bitmap.also { it.prepareToDraw() }.asImageBitmap())
    } else {
        cuts.map { (top, h) -> Bitmap.createBitmap(bitmap, 0, top, bitmap.width, h).also { it.prepareToDraw() }.asImageBitmap() }
    }
    return PageLoad.Ready(
        slices,
        PageInfo(
            loadedWidth = bitmap.width,
            loadedHeight = bitmap.height,
            originalWidth = original?.first,
            originalHeight = original?.second,
            slices = slices.size,
            origin = origin,
        ),
    )
}

/** La página por partes ([LongImage]) si es una tira muy larga y su archivo está en el disco; null si no. */
private suspend fun longPage(
    loader: coil3.ImageLoader,
    result: SuccessResult?,
    url: String,
    widthPx: Int,
    origin: String,
    onStage: (String) -> Unit = {},
): PageLoad.Ready? =
    withContext(Dispatchers.IO) {
        val scope = this
        withPageFile(loader, result, url) { path ->
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, opts)
            if (!LongImage.needed(opts.outWidth, opts.outHeight, widthPx)) return@withPageFile null
            onStage(PageLoad.STAGE_DECODING)
            val plan = LongImage.plan(opts.outWidth, opts.outHeight, widthPx)
            val strips = LongImage.decode(path, plan) { scope.isActive } ?: return@withPageFile null
            PageLoad.Ready(
                strips.map { it.prepareToDraw(); it.asImageBitmap() },
                PageInfo(
                    loadedWidth = plan.outWidth,
                    loadedHeight = strips.sumOf { it.height },
                    originalWidth = opts.outWidth,
                    originalHeight = opts.outHeight,
                    slices = strips.size,
                    origin = origin,
                    byParts = true,
                    reducedForMemory = plan.reducedForMemory,
                ),
            )
        }
    }

private fun isLocal(url: String) = url.startsWith("/") || url.startsWith("file://")

/**
 * Da a [block] la ruta del archivo de la página: la descarga, o su copia en la caché de disco (que no se
 * borra mientras se usa). Null si no está en el disco.
 */
private fun <T> withPageFile(loader: coil3.ImageLoader, result: SuccessResult?, url: String, block: (String) -> T?): T? = runCatching {
    when {
        url.startsWith("/") -> block(url)
        url.startsWith("file://") -> block(url.removePrefix("file://"))
        else -> {
            val cache = loader.diskCache ?: return@runCatching null
            val snapshot = (result?.diskCacheKey ?: url).let { cache.openSnapshot(it) } ?: return@runCatching null
            snapshot.use { block(it.data.toFile().path) }
        }
    }
}.getOrNull()

/** Tamaño de la imagen tal como la entrega la fuente (leyendo solo su cabecera). */
private suspend fun originalSize(loader: coil3.ImageLoader, result: SuccessResult, url: String): Pair<Int, Int>? =
    withContext(Dispatchers.IO) {
        withPageFile(loader, result, url) { path ->
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, opts)
            if (opts.outWidth > 0 && opts.outHeight > 0) opts.outWidth to opts.outHeight else null
        }
    }

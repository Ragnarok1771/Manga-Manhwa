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
import androidx.compose.ui.graphics.asImageBitmap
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

private sealed interface PageLoad {
    data object Loading : PageLoad
    class Failed(val error: Throwable?) : PageLoad
    class Ready(val slices: List<ImageBitmap>, val info: PageInfo) : PageLoad
}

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
    val load by produceState<PageLoad>(PageLoad.Loading, url, token, widthPx) {
        // Una página que se ve tiene prioridad: mientras carga, la precarga y las descargas esperan
        // (Anexo I §9). Se mide cuánto tarda en estar lista para el diagnóstico de fluidez.
        val started = System.currentTimeMillis()
        com.mangamanhwa.app.data.ReaderPriority.visibleLoadStarted()
        value = try {
            loadPage(context, url, widthPx, fresh = token > 0)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PageLoad.Failed(e)
        } finally {
            com.mangamanhwa.app.data.ReaderPriority.visibleLoadFinished()
        }
        (value as? PageLoad.Ready)?.let { metrics?.pageShown(System.currentTimeMillis() - started, it.info.origin) }
        when (val v = value) {
            is PageLoad.Ready -> { onInfo(v.info); onLoaded() }
            is PageLoad.Failed -> onFailed(v.error)
            PageLoad.Loading -> Unit
        }
    }
    val ratio = when (val l = load) {
        is PageLoad.Ready -> l.info.ratio
        else -> PageLayout.ratioFor(info, fallbackRatio)
    }
    when (val l = load) {
        is PageLoad.Ready -> Column(Modifier.fillMaxWidth().aspectRatio(ratio)) {
            l.slices.forEach { slice ->
                Image(
                    slice,
                    contentDescription = if (l.slices.size == 1) "Página ${index + 1}" else null,
                    contentScale = ContentScale.FillWidth,
                    modifier = Modifier.fillMaxWidth().aspectRatio(slice.width.toFloat() / slice.height.coerceAtLeast(1)),
                )
            }
        }
        PageLoad.Loading -> Box(Modifier.fillMaxWidth().aspectRatio(ratio), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = Color.White.copy(alpha = 0.5f))
                retry?.working?.let { Text(it, color = Color.LightGray, modifier = Modifier.padding(top = 8.dp)) }
            }
        }
        is PageLoad.Failed -> Box(
            // Sin tamaño conocido, un hueco fijo (no el de una página entera, que dejaría mucho negro).
            if (info != null) Modifier.fillMaxWidth().aspectRatio(ratio) else Modifier.fillMaxWidth().height(320.dp),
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

private suspend fun loadPage(context: android.content.Context, url: String, widthPx: Int, fresh: Boolean): PageLoad {
    val loader = SingletonImageLoader.get(context)
    if (fresh) withContext(Dispatchers.IO) { runCatching { loader.diskCache?.remove(url) } }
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
    if (!fresh) longPage(loader, null, url, widthPx, origin = if (isLocal(url)) "disco (descarga)" else "disco (caché)")?.let { return it }
    val result = when (val r = loader.execute(request)) {
        is SuccessResult -> r
        is coil3.request.ErrorResult -> return PageLoad.Failed(r.throwable)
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
        longPage(loader, result, url, widthPx, origin)?.let { return it }
    }
    val page = withContext(Dispatchers.Default) { wholePage(result.image.toBitmap(), original, origin) }
    // Troceada, lo que se dibuja son copias: la imagen entera ya no hace falta en la memoria (ocupaba lo
    // mismo otra vez y echaba de la caché las páginas normales, Anexo I §3).
    if (page.slices.size > 1) result.memoryCacheKey?.let { loader.memoryCache?.remove(it) }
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
private suspend fun longPage(loader: coil3.ImageLoader, result: SuccessResult?, url: String, widthPx: Int, origin: String): PageLoad.Ready? =
    withContext(Dispatchers.IO) {
        val scope = this
        withPageFile(loader, result, url) { path ->
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, opts)
            if (!LongImage.needed(opts.outWidth, opts.outHeight, widthPx)) return@withPageFile null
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

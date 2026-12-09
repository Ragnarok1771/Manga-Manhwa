package com.mangamanhwa.app.ui.reader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
    fun ratioFor(info: PageInfo?): Float = info?.ratio?.takeIf { it > 0f } ?: DEFAULT_RATIO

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
    data object Failed : PageLoad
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
) {
    val context = LocalContext.current
    var attempt by remember { mutableIntStateOf(0) }
    val load by produceState<PageLoad>(PageLoad.Loading, url, attempt, widthPx) {
        value = try {
            loadPage(context, url, widthPx)?.also { onInfo(it.info) } ?: PageLoad.Failed
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            PageLoad.Failed
        }
    }
    val ratio = when (val l = load) {
        is PageLoad.Ready -> l.info.ratio
        else -> PageLayout.ratioFor(info)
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
            CircularProgressIndicator(color = Color.White.copy(alpha = 0.5f))
        }
        PageLoad.Failed -> Box(
            // Sin tamaño conocido, un hueco fijo (no el de una página entera, que dejaría mucho negro).
            if (info != null) Modifier.fillMaxWidth().aspectRatio(ratio) else Modifier.fillMaxWidth().height(320.dp),
            contentAlignment = Alignment.Center,
        ) {
            TextButton(onClick = { attempt++ }) { Text("No cargó la página ${index + 1}. Reintentar") }
        }
    }
}

private suspend fun loadPage(context: android.content.Context, url: String, widthPx: Int): PageLoad.Ready? {
    val loader = SingletonImageLoader.get(context)
    val request = ImageRequest.Builder(context)
        .data(url)
        // Al ancho de la pantalla como mucho (INEXACT: nunca se amplía); el alto, el que corresponda.
        .size(Size(Dimension(widthPx.coerceAtLeast(1)), Dimension.Undefined))
        .precision(Precision.INEXACT)
        .scale(Scale.FIT)
        .maxBitmapSize(Size(PageLayout.MAX_SLICE, PageLayout.MAX_HEIGHT))
        // En memoria normal (no de la GPU): así se puede trocear una tira alta.
        .allowHardware(false)
        .build()
    val result = loader.execute(request) as? SuccessResult ?: return null
    val bitmap = result.image.toBitmap()
    return withContext(Dispatchers.Default) {
        val cuts = PageLayout.slices(bitmap.height)
        val slices = if (cuts.size == 1) {
            listOf(bitmap.asImageBitmap())
        } else {
            cuts.map { (top, h) -> Bitmap.createBitmap(bitmap, 0, top, bitmap.width, h).asImageBitmap() }
        }
        val original = originalSize(loader, result, url)
        PageLoad.Ready(
            slices,
            PageInfo(
                loadedWidth = bitmap.width,
                loadedHeight = bitmap.height,
                originalWidth = original?.first,
                originalHeight = original?.second,
                slices = slices.size,
                origin = when (result.dataSource) {
                    DataSource.NETWORK -> "red"
                    DataSource.DISK -> "disco (caché o descarga)"
                    DataSource.MEMORY_CACHE, DataSource.MEMORY -> "memoria"
                },
            ),
        )
    }
}

/** Tamaño de la imagen tal como la entrega la fuente (leyendo solo su cabecera). */
private suspend fun originalSize(loader: coil3.ImageLoader, result: SuccessResult, url: String): Pair<Int, Int>? =
    withContext(Dispatchers.IO) {
        runCatching {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            val key = result.diskCacheKey
            val cache = loader.diskCache
            when {
                key != null && cache != null -> cache.openSnapshot(key)?.use { BitmapFactory.decodeFile(it.data.toFile().path, opts) }
                url.startsWith("/") -> BitmapFactory.decodeFile(url, opts)
                url.startsWith("file://") -> BitmapFactory.decodeFile(url.removePrefix("file://"), opts)
                else -> return@runCatching null
            }
            if (opts.outWidth > 0 && opts.outHeight > 0) opts.outWidth to opts.outHeight else null
        }.getOrNull()
    }

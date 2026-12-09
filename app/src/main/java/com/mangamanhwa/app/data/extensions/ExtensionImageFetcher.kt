package com.mangamanhwa.app.data.extensions

import coil3.ImageLoader
import coil3.Uri
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.Buffer
import java.io.IOException

/**
 * Carga en Coil las portadas y páginas de las extensiones: las pide con el cliente y las cabeceras de la
 * propia fuente (muchas webs exigen su "Referer") y las guarda en la caché de disco de Coil.
 */
class ExtensionImageFetcher(
    private val data: String,
    private val options: Options,
    private val imageLoader: ImageLoader,
    private val catalog: ExtensionCatalog,
) : Fetcher {

    override suspend fun fetch(): FetchResult {
        val diskCache = imageLoader.diskCache
        val fileSystem = diskCache?.fileSystem ?: options.fileSystem
        // Al reintentar una página no se lee la caché: podría tener guardada una copia rota.
        if (options.diskCachePolicy.readEnabled) diskCache?.openSnapshot(data)?.let { snapshot ->
            return SourceFetchResult(
                source = ImageSource(file = snapshot.data, fileSystem = fileSystem, closeable = snapshot),
                mimeType = null,
                dataSource = DataSource.DISK,
            )
        }

        val bytes = catalog.imageBytes(data)
        if (bytes.isEmpty()) throw IOException("La imagen llegó vacía")
        // Una página de error, de protección o un JSON no se guarda como si fuera la imagen.
        if (com.mangamanhwa.app.ui.reader.PageErrors.looksLikeText(bytes)) {
            throw IOException(com.mangamanhwa.app.ui.reader.PageErrors.NOT_IMAGE_MESSAGE)
        }

        if (options.diskCachePolicy.writeEnabled) diskCache?.openEditor(data)?.let { editor ->
            try {
                fileSystem.write(editor.data) { write(bytes) }
                editor.commitAndOpenSnapshot()?.let { snapshot ->
                    return SourceFetchResult(
                        source = ImageSource(file = snapshot.data, fileSystem = fileSystem, closeable = snapshot),
                        mimeType = null,
                        dataSource = DataSource.NETWORK,
                    )
                }
            } catch (e: Exception) {
                runCatching { editor.abort() }
            }
        }
        return SourceFetchResult(
            source = ImageSource(source = Buffer().write(bytes), fileSystem = fileSystem),
            mimeType = null,
            dataSource = DataSource.NETWORK,
        )
    }

    class Factory(private val catalog: () -> ExtensionCatalog) : Fetcher.Factory<Uri> {
        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
            if (data.scheme != ExtImages.SCHEME) return null
            return ExtensionImageFetcher(data.toString(), options, imageLoader, catalog())
        }
    }
}

/** Descarga una portada o página de extensión ("shiori-ext://...") con el cliente y cabeceras de su fuente. */
suspend fun ExtensionCatalog.imageBytes(data: String): ByteArray {
    val uri = android.net.Uri.parse(data)
    val sourceId = uri.pathSegments.firstOrNull()?.toLongOrNull() ?: throw IOException("Imagen no válida")
    val source = source(sourceId) as? HttpSource
        ?: throw IOException("La fuente de esta imagen no está disponible")
    return guarded(sourceId, ExtOp.IMAGE, "La fuente no pudo cargar la imagen") { imageResponse(source, uri) }
}

private suspend fun imageResponse(source: HttpSource, uri: android.net.Uri): ByteArray =
    withContext(Dispatchers.IO) {
        val response = when (uri.authority) {
            "page" -> {
                val page = Page(
                    index = uri.getQueryParameter("i")?.toIntOrNull() ?: 0,
                    url = uri.getQueryParameter("p").orEmpty(),
                    imageUrl = uri.getQueryParameter("u")?.takeIf { it.isNotEmpty() },
                )
                if (page.imageUrl.isNullOrEmpty()) page.imageUrl = source.getImageUrl(page)
                source.getImage(page)
            }
            else -> {
                val url = uri.getQueryParameter("u") ?: throw IOException("Imagen no válida")
                source.client.newCall(GET(url, source.headers)).awaitSuccess()
            }
        }
        response.use { it.body.bytes() }
    }

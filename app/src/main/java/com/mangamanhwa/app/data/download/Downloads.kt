package com.mangamanhwa.app.data.download

import android.content.Context
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import coil3.ImageLoader
import coil3.Uri
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import com.mangamanhwa.app.appContainer
import com.mangamanhwa.app.data.Chapter
import com.mangamanhwa.app.data.Manga
import com.mangamanhwa.app.data.extensions.ExtImages
import com.mangamanhwa.app.data.extensions.imageBytes
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.remote.Chapters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.withContext
import okhttp3.Request
import okio.Buffer
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Estado de una descarga. */
enum class DownloadState { QUEUED, RUNNING, DONE, FAILED }

/**
 * Un capítulo descargado (o en cola). Guarda lo necesario para mostrar la obra y el capítulo
 * sin internet. Las páginas van en un único archivo comprimido (.cbz) dentro de la app.
 */
@Entity(tableName = "downloads", indices = [Index("mangaId")])
data class DownloadEntity(
    @PrimaryKey val chapterId: String,
    val mangaId: String,
    val mangaTitle: String,
    val coverUrl: String?,
    val originalLanguage: String?,
    val chapterNumber: String?,
    val chapterVolume: String?,
    val chapterTitle: String?,
    val language: String,
    /** Grupos separados por "|". */
    val groups: String,
    val publishedAt: String?,
    val state: String,
    val pagesDone: Int = 0,
    val pageCount: Int = 0,
    val bytes: Long = 0,
    val error: String? = null,
    val createdAt: Long,
    /** La obra en la fuente del capítulo ([mangaId] es la identidad de Shiori). Da también su carpeta. */
    val sourceId: String? = null,
) {
    val downloadState: DownloadState get() = DownloadState.entries.firstOrNull { it.name == state } ?: DownloadState.FAILED

    val progress: Float get() = if (pageCount > 0) pagesDone.toFloat() / pageCount else 0f

    /** La obra en su fuente (las filas de antes de la identidad propia no tienen [sourceId]). */
    val source: String get() = sourceId ?: mangaId

    fun toChapter() = Chapter(
        id = chapterId,
        mangaId = source,
        number = chapterNumber,
        volume = chapterVolume,
        title = chapterTitle,
        language = language,
        groups = groups.split('|').filter { it.isNotBlank() },
        pages = pageCount,
        publishedAt = publishedAt,
    )

    fun toManga() = Manga(
        id = source,
        title = mangaTitle,
        coverUrl = coverUrl,
        description = "",
        status = null,
        year = null,
        originalLanguage = originalLanguage,
        genres = emptyList(),
        authors = emptyList(),
    )
}

@Dao
interface DownloadDao {
    @Query("SELECT * FROM downloads ORDER BY mangaTitle COLLATE NOCASE, createdAt")
    fun observeAll(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE mangaId = :mangaId")
    fun observeManga(mangaId: String): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE mangaId = :mangaId")
    suspend fun forManga(mangaId: String): List<DownloadEntity>

    @Query("SELECT * FROM downloads WHERE sourceId = :sourceId")
    suspend fun forSource(sourceId: String): List<DownloadEntity>

    @Query("SELECT * FROM downloads WHERE chapterId = :chapterId")
    suspend fun get(chapterId: String): DownloadEntity?

    @Query("SELECT * FROM downloads WHERE chapterId IN (:ids)")
    suspend fun get(ids: List<String>): List<DownloadEntity>

    @Query("SELECT * FROM downloads WHERE state = 'QUEUED' ORDER BY createdAt LIMIT 1")
    suspend fun nextQueued(): DownloadEntity?

    @Query("SELECT * FROM downloads")
    suspend fun all(): List<DownloadEntity>

    @Upsert
    suspend fun upsert(items: List<DownloadEntity>)

    @Query("UPDATE downloads SET state = :state, pagesDone = :done, pageCount = :total, error = :error WHERE chapterId = :chapterId")
    suspend fun setState(chapterId: String, state: String, done: Int, total: Int, error: String?)

    @Query("UPDATE downloads SET state = 'DONE', pagesDone = pageCount, bytes = :bytes, error = NULL WHERE chapterId = :chapterId")
    suspend fun setDone(chapterId: String, bytes: Long)

    @Query("UPDATE downloads SET state = 'QUEUED', error = NULL, pagesDone = 0 WHERE state IN ('FAILED', 'RUNNING')")
    suspend fun requeueUnfinished()

    @Query("DELETE FROM downloads WHERE chapterId IN (:ids)")
    suspend fun delete(ids: List<String>)
}

/**
 * Descargas de capítulos para leer sin conexión. Se guardan en la carpeta privada de la app
 * (nadie más las ve y se borran al desinstalarla), un archivo comprimido por capítulo.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class DownloadManager(private val context: Context, private val db: AppDatabase) {
    private val dao get() = db.downloadDao()
    private val works = com.mangamanhwa.app.data.works.WorkStore(db)
    private val root = File(context.filesDir, "downloads")

    fun observeAll(): Flow<List<DownloadEntity>> = dao.observeAll()

    /** Descargas de la obra [id] (identidad o referencia), de cualquiera de sus fuentes. */
    fun observeManga(id: String): Flow<List<DownloadEntity>> = works.observeWorkId(id).flatMapLatest { workId ->
        workId?.let { dao.observeManga(it) } ?: kotlinx.coroutines.flow.flowOf(emptyList())
    }

    /** Pone en cola los capítulos que aún no están descargados ni en cola. */
    suspend fun enqueue(manga: Manga, chapters: List<Chapter>) {
        if (chapters.isEmpty()) return
        val workId = works.ensure(manga.id, manga.title, manga.coverUrl, manga.originalLanguage)
        val existing = dao.get(chapters.map { it.id }).associateBy { it.chapterId }
        val now = System.currentTimeMillis()
        // Se descargan en orden de lectura (del primero al último).
        val ordered = chapters.sortedWith(Chapters.descending).asReversed()
        val rows = ordered.mapIndexedNotNull { index, c ->
            val old = existing[c.id]
            if (old != null && old.downloadState != DownloadState.FAILED) return@mapIndexedNotNull null
            DownloadEntity(
                chapterId = c.id,
                mangaId = workId,
                sourceId = c.mangaId,
                mangaTitle = manga.title,
                coverUrl = manga.coverUrl,
                originalLanguage = manga.originalLanguage,
                chapterNumber = c.number,
                chapterVolume = c.volume,
                chapterTitle = c.title,
                language = c.language,
                groups = c.groups.joinToString("|"),
                publishedAt = c.publishedAt,
                state = DownloadState.QUEUED.name,
                createdAt = now + index,
            )
        }
        if (rows.isEmpty()) return
        dao.upsert(rows)
        DownloadWorker.start(context)
    }

    /** Vuelve a intentar las que fallaron. */
    suspend fun retryFailed() {
        dao.requeueUnfinished()
        DownloadWorker.start(context)
    }

    /** Quita de la cola o borra lo descargado. */
    suspend fun delete(chapterIds: List<String>) {
        if (chapterIds.isEmpty()) return
        val rows = dao.get(chapterIds)
        dao.delete(chapterIds)
        withContext(Dispatchers.IO) {
            rows.forEach { row ->
                val file = fileFor(row)
                forgetCachedPages(file)
                file.delete()
            }
            rows.map { it.source }.distinct().forEach { id -> mangaDir(id).takeIf { it.list().isNullOrEmpty() }?.delete() }
        }
    }

    /** Quita de la caché de imágenes las páginas de un capítulo descargado (por si se vuelve a bajar). */
    private fun forgetCachedPages(file: File) {
        if (!file.exists()) return
        val cache = runCatching { coil3.SingletonImageLoader.get(context).diskCache }.getOrNull() ?: return
        runCatching {
            ZipFile(file).use { zip ->
                zip.entries().asSequence().forEach { cache.remove(DownloadedPageFetcher.uri(file, it.name)) }
            }
        }
    }

    suspend fun deleteAll() {
        val ids = dao.all().map { it.chapterId }
        dao.delete(ids)
        withContext(Dispatchers.IO) { root.deleteRecursively() }
    }

    /** Filas de la obra [id]: de una fuente si es una referencia, de todas si es una identidad de Shiori. */
    private suspend fun rowsOf(id: String): List<DownloadEntity> =
        if (com.mangamanhwa.app.data.works.WorkIds.isWork(id)) dao.forManga(id)
        else dao.forSource(id) + dao.forManga(id).filter { it.sourceId == null }

    /** Capítulos descargados de una obra en una fuente (para leerla sin internet). */
    suspend fun downloadedChapters(mangaId: String): List<Chapter> =
        rowsOf(mangaId).filter { it.downloadState == DownloadState.DONE }
            .map { it.toChapter() }
            .sortedWith(Chapters.descending)

    /** Datos básicos de una obra con descargas (sin internet). */
    suspend fun downloadedManga(mangaId: String): Manga? = rowsOf(mangaId).firstOrNull()?.toManga()

    /** Páginas de un capítulo descargado, o null si no lo está (o se borró su archivo). */
    suspend fun localPages(chapterId: String): List<String>? {
        val row = dao.get(chapterId)?.takeIf { it.downloadState == DownloadState.DONE } ?: return null
        val file = fileFor(row)
        return withContext(Dispatchers.IO) {
            if (!file.exists()) return@withContext null
            runCatching {
                ZipFile(file).use { zip ->
                    zip.entries().asSequence().map { it.name }.filterNot { it.endsWith("/") }.sorted()
                        .map { DownloadedPageFetcher.uri(file, it) }.toList()
                }
            }.getOrNull()?.takeIf { it.isNotEmpty() }
        }
    }

    internal fun mangaDir(mangaId: String) = File(root, hash(mangaId))

    internal fun fileFor(mangaId: String, chapterId: String) = File(mangaDir(mangaId), "${hash(chapterId)}.cbz")

    /**
     * Archivo de un capítulo descargado. La carpeta sale del identificador de la obra en su fuente,
     * igual que antes de la identidad propia: los archivos ya descargados no se mueven.
     */
    internal fun fileFor(row: DownloadEntity) = fileFor(row.source, row.chapterId)

    /** Descarga un capítulo de la cola. Devuelve false si se canceló mientras tanto. */
    internal suspend fun download(row: DownloadEntity, isStopped: () -> Boolean): Boolean {
        val container = context.appContainer
        val dataSaver = container.settings.current().dataSaver
        val urls = container.repository.remotePageUrls(row.chapterId, dataSaver)
        if (urls.isEmpty()) throw IOException("El capítulo no tiene páginas.")
        dao.setState(row.chapterId, DownloadState.RUNNING.name, 0, urls.size, null)
        val target = fileFor(row)
        val partial = File(target.parentFile, target.name + ".part")
        com.mangamanhwa.app.data.ReaderPriority.downloading = true
        try {
            withContext(Dispatchers.IO) {
                target.parentFile?.mkdirs()
                ZipOutputStream(partial.outputStream().buffered()).use { zip ->
                    urls.forEachIndexed { index, url ->
                        if (isStopped() || dao.get(row.chapterId) == null) return@withContext
                        // Si el lector está cargando una página que se ve, la descarga le cede el paso un
                        // momento (Anexo I §9): no se detiene, solo espera a que termine esa página.
                        com.mangamanhwa.app.data.ReaderPriority.awaitReader()
                        val bytes = fetchWithRetry(url)
                        zip.putNextEntry(ZipEntry("%04d.%s".format(index + 1, extensionOf(bytes))))
                        zip.write(bytes)
                        zip.closeEntry()
                        dao.setState(row.chapterId, DownloadState.RUNNING.name, index + 1, urls.size, null)
                    }
                }
            }
        } finally {
            com.mangamanhwa.app.data.ReaderPriority.downloading = false
        }
        // Cancelada (borrada) o detenida a medias: no queda nada a medio guardar.
        if (isStopped() || dao.get(row.chapterId) == null) {
            partial.delete()
            return false
        }
        target.delete()
        if (!partial.renameTo(target)) throw IOException("No se pudo guardar el capítulo.")
        dao.setDone(row.chapterId, target.length())
        return true
    }

    private suspend fun fetchWithRetry(url: String): ByteArray {
        var last: Exception? = null
        repeat(3) { attempt ->
            try {
                val bytes = fetch(url)
                if (bytes.isNotEmpty()) return bytes
                last = IOException("Una página llegó vacía.")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                last = e
            }
            delay(1_000L * (attempt + 1))
        }
        throw last ?: IOException("No se pudo descargar una página.")
    }

    private suspend fun fetch(url: String): ByteArray {
        val container = context.appContainer
        if (url.startsWith("${ExtImages.SCHEME}://")) return container.extensionCatalog.imageBytes(url)
        return withContext(Dispatchers.IO) {
            container.httpClient.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) throw IOException("La página no se pudo descargar (error ${response.code}).")
                response.body.bytes()
            }
        }
    }

    /** Si al abrir la app quedó algo a medias (se cerró descargando), sigue con la cola. */
    suspend fun resume() {
        val all = dao.all()
        // Tras restaurar una copia en otro móvil quedan filas "descargadas" sin su archivo: se quitan.
        val missing = withContext(Dispatchers.IO) {
            all.filter { it.downloadState == DownloadState.DONE && !fileFor(it).exists() }
        }
        if (missing.isNotEmpty()) missing.map { it.chapterId }.chunked(500).forEach { dao.delete(it) }
        if (all.any { it.downloadState == DownloadState.QUEUED || it.downloadState == DownloadState.RUNNING }) {
            DownloadWorker.start(context)
        }
    }

    private companion object {
        fun hash(text: String): String =
            MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }.take(20)

        fun extensionOf(bytes: ByteArray): String = when {
            bytes.size > 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() -> "jpg"
            bytes.size > 3 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() -> "png"
            bytes.size > 11 && String(bytes, 8, 4, Charsets.US_ASCII) == "WEBP" -> "webp"
            bytes.size > 3 && String(bytes, 0, 3, Charsets.US_ASCII) == "GIF" -> "gif"
            else -> "img"
        }
    }
}

/** Va bajando la cola de descargas de una en una (solo con internet). */
class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = applicationContext.appContainer
        val manager = container.downloads
        val dao = container.database.downloadDao()
        // Lo que quedó "descargando" de una vez anterior vuelve a la cola.
        dao.all().filter { it.downloadState == DownloadState.RUNNING }
            .forEach { dao.setState(it.chapterId, DownloadState.QUEUED.name, 0, it.pageCount, null) }
        while (!isStopped) {
            val row = dao.nextQueued() ?: break
            try {
                manager.download(row) { isStopped }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (dao.get(row.chapterId) != null) {
                    val message = (e as? IOException)?.message ?: "No se pudo descargar."
                    dao.setState(row.chapterId, DownloadState.FAILED.name, 0, row.pageCount, message)
                }
            }
        }
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "downloads"

        fun start(context: Context) {
            val request = OneTimeWorkRequestBuilder<DownloadWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            // Si ya hay una en marcha, esta va detrás y recoge lo que se haya añadido a la cola.
            WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }
    }
}

/** Carga en Coil una página guardada dentro de un capítulo descargado ("shiori-dl://page?f=…&e=…"). */
class DownloadedPageFetcher(
    private val data: android.net.Uri,
    private val options: Options,
    private val imageLoader: ImageLoader,
) : Fetcher {
    override suspend fun fetch(): FetchResult = withContext(Dispatchers.IO) {
        // Igual que las páginas de internet: se sirven desde un archivo de la caché de imágenes
        // (así el zoom del lector carga la página por partes y no se gasta memoria de más).
        val key = data.toString()
        val diskCache = imageLoader.diskCache
        val fileSystem = diskCache?.fileSystem ?: options.fileSystem
        diskCache?.openSnapshot(key)?.let { snapshot ->
            return@withContext SourceFetchResult(
                source = ImageSource(file = snapshot.data, fileSystem = fileSystem, closeable = snapshot),
                mimeType = null,
                dataSource = DataSource.DISK,
            )
        }
        val file = File(data.getQueryParameter("f") ?: throw IOException("Página no válida"))
        val entry = data.getQueryParameter("e") ?: throw IOException("Página no válida")
        val bytes = ZipFile(file).use { zip ->
            val e = zip.getEntry(entry) ?: throw IOException("Falta una página de la descarga")
            zip.getInputStream(e).use { it.readBytes() }
        }
        diskCache?.openEditor(key)?.let { editor ->
            try {
                fileSystem.write(editor.data) { write(bytes) }
                editor.commitAndOpenSnapshot()?.let { snapshot ->
                    return@withContext SourceFetchResult(
                        source = ImageSource(file = snapshot.data, fileSystem = fileSystem, closeable = snapshot),
                        mimeType = null,
                        dataSource = DataSource.DISK,
                    )
                }
            } catch (e: Exception) {
                runCatching { editor.abort() }
            }
        }
        SourceFetchResult(
            source = ImageSource(source = Buffer().write(bytes), fileSystem = fileSystem),
            mimeType = null,
            dataSource = DataSource.DISK,
        )
    }

    class Factory : Fetcher.Factory<Uri> {
        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
            if (data.scheme != SCHEME) return null
            return DownloadedPageFetcher(android.net.Uri.parse(data.toString()), options, imageLoader)
        }
    }

    companion object {
        const val SCHEME = "shiori-dl"

        fun uri(file: File, entry: String): String =
            android.net.Uri.Builder().scheme(SCHEME).authority("page")
                .appendQueryParameter("f", file.absolutePath)
                .appendQueryParameter("e", entry)
                .build().toString()
    }
}

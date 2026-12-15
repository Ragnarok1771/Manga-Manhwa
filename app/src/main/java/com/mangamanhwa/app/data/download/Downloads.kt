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
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import okio.Buffer
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Estado de una descarga. PAUSED_NETWORK: esperando una red permitida (sin conexión, o sin Wi-Fi con
 * «solo Wi-Fi» en las automáticas). PAUSED_SPACE: el móvil se quedaba sin espacio.
 */
enum class DownloadState(val label: String) {
    QUEUED("Pendiente"),
    RUNNING("Descargando"),
    DONE("Completada"),
    FAILED("Error"),
    PAUSED_NETWORK("Pausada: esperando conexión"),
    PAUSED_SPACE("Pausada: falta espacio"),
    /** M1.2: la pausó el usuario (Pausar en el aviso o en Descargas). Sigue en cola hasta Reanudar. */
    PAUSED_USER("En pausa"),
}

/**
 * Contadores de las descargas (M1.2): para medir la velocidad con datos simulados y para el diagnóstico.
 * Solo cuentan; no cambian nada de lo que se descarga.
 */
class DownloadStats {
    val pageListNanos = java.util.concurrent.atomic.AtomicLong()
    val fetchNanos = java.util.concurrent.atomic.AtomicLong()
    val writeNanos = java.util.concurrent.atomic.AtomicLong()
    val requests = java.util.concurrent.atomic.AtomicInteger()
    val retries = java.util.concurrent.atomic.AtomicInteger()
    val spaceChecks = java.util.concurrent.atomic.AtomicInteger()
    val progressWrites = java.util.concurrent.atomic.AtomicInteger()
    val bytes = java.util.concurrent.atomic.AtomicLong()
    val cacheHits = java.util.concurrent.atomic.AtomicInteger()
    val listsAhead = java.util.concurrent.atomic.AtomicInteger()
    /** M2 §3: imágenes reaprovechadas de un intento anterior que no terminó. */
    val partialHits = java.util.concurrent.atomic.AtomicInteger()
    /** Complemento de M2 §3: lo recibido como imagen que no lo era (o estaba cortado o dañado). */
    val invalidImages = java.util.concurrent.atomic.AtomicInteger()

    fun reset() {
        listOf(pageListNanos, fetchNanos, writeNanos, bytes).forEach { it.set(0) }
        listOf(requests, retries, spaceChecks, progressWrites, cacheHits, listsAhead, partialHits, invalidImages).forEach { it.set(0) }
    }
}

/** Una descarga se detiene a medias y queda pausada (no es un error): se reanuda sola. */
internal class DownloadPaused(val state: DownloadState) : Exception(state.label)

/**
 * Un capítulo descargado (o en cola). Guarda lo necesario para mostrar la obra y el capítulo
 * sin internet. Las páginas van en un único archivo comprimido (.cbz) dentro de la app.
 */
/** Cuántos capítulos de una obra cumplen algo (ver [DownloadDao.observeDoneCounts]). */
data class MangaCount(val mangaId: String, val count: Int, val bytes: Long = 0)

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
    /** La puso en cola la descarga automática de la obra (M1), no el usuario. */
    @androidx.room.ColumnInfo(defaultValue = "0") val auto: Boolean = false,
    /** M2 §4: por qué falló la última vez ([DownloadErrorKind]); se conserva mientras espera un reintento. */
    val errorKind: String? = null,
    /** Código HTTP que dio la fuente en el último fallo, si lo dio. */
    val errorCode: Int? = null,
    /** Páginas (desde 1) que faltaban en el último intento, separadas por comas. */
    val failedPages: String? = null,
    /** M2 §5: reintentos automáticos ya hechos desde el último intento pedido por el usuario. */
    @androidx.room.ColumnInfo(defaultValue = "0") val retries: Int = 0,
    /** Cuándo se reintentará sola (solo automáticas con la suscripción activa); null: no se reintentará sola. */
    val nextRetryAt: Long? = null,
    /** Complemento de M2 §2: cuándo fue el último intento que falló (null: no ha fallado). */
    val lastAttemptAt: Long? = null,
) {
    val failureKind: DownloadErrorKind? get() = DownloadErrorKind.of(errorKind)

    val missingPages: List<Int> get() = DownloadErrors.decodePages(failedPages)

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

    /** Las que pidió el usuario van antes que las automáticas (que siguen en cuanto acaban esas). */
    @Query("SELECT * FROM downloads WHERE state = 'QUEUED' ORDER BY auto, createdAt LIMIT 1")
    suspend fun nextQueued(): DownloadEntity?

    /** La que irá después de [chapterId] (para preparar su lista de páginas mientras tanto). */
    @Query("SELECT * FROM downloads WHERE state = 'QUEUED' AND chapterId != :chapterId ORDER BY auto, createdAt LIMIT 1")
    suspend fun nextQueuedAfter(chapterId: String): DownloadEntity?

    @Query("SELECT * FROM downloads")
    suspend fun all(): List<DownloadEntity>

    /** M3: capítulos descargados y listos para leer sin conexión, por obra (una sola consulta para la Biblioteca). */
    @Query("SELECT mangaId, COUNT(*) AS count, COALESCE(SUM(bytes), 0) AS bytes FROM downloads WHERE state = 'DONE' GROUP BY mangaId")
    fun observeDoneCounts(): Flow<List<MangaCount>>

    /** Pausa del usuario (M1.2): lo pendiente queda en pausa (lo descargado y lo fallido, igual). */
    @Query("UPDATE downloads SET state = 'PAUSED_USER', pagesDone = 0 WHERE state IN ('QUEUED', 'RUNNING', 'PAUSED_NETWORK', 'PAUSED_SPACE')")
    suspend fun pauseQueue(): Int

    @Upsert
    suspend fun upsert(items: List<DownloadEntity>)

    @Query("UPDATE downloads SET state = :state, pagesDone = :done, pageCount = :total, error = :error WHERE chapterId = :chapterId")
    suspend fun setState(chapterId: String, state: String, done: Int, total: Int, error: String?)

    @Query(
        "UPDATE downloads SET state = 'DONE', pagesDone = pageCount, bytes = :bytes, error = NULL, errorKind = NULL, " +
            "errorCode = NULL, failedPages = NULL, retries = 0, nextRetryAt = NULL, lastAttemptAt = NULL WHERE chapterId = :chapterId",
    )
    suspend fun setDone(chapterId: String, bytes: Long)

    /** M2 §4-5: el capítulo no se pudo completar; queda con el motivo y, si toca, el siguiente reintento. */
    @Query(
        "UPDATE downloads SET state = 'FAILED', pagesDone = 0, pageCount = :total, error = :error, errorKind = :kind, " +
            "errorCode = :code, failedPages = :pages, nextRetryAt = :nextRetryAt, lastAttemptAt = :at WHERE chapterId = :chapterId",
    )
    suspend fun setFailed(chapterId: String, total: Int, error: String, kind: String, code: Int?, pages: String?, nextRetryAt: Long?, at: Long)

    /** Reintento pedido por el usuario: vuelve a la cola desde cero (también la cuenta de reintentos automáticos). */
    @Query(
        "UPDATE downloads SET state = 'QUEUED', error = NULL, pagesDone = 0, errorKind = NULL, errorCode = NULL, " +
            "failedPages = NULL, retries = 0, nextRetryAt = NULL WHERE state IN ('FAILED', 'RUNNING')",
    )
    suspend fun requeueUnfinished()

    /** Lo mismo para unos capítulos concretos. */
    @Query(
        "UPDATE downloads SET state = 'QUEUED', error = NULL, pagesDone = 0, errorKind = NULL, errorCode = NULL, " +
            "failedPages = NULL, retries = 0, nextRetryAt = NULL WHERE state = 'FAILED' AND chapterId IN (:ids)",
    )
    suspend fun requeueFailed(ids: List<String>): Int

    /** Fallidas a las que ya les toca el reintento automático. */
    @Query("SELECT * FROM downloads WHERE state = 'FAILED' AND nextRetryAt IS NOT NULL AND nextRetryAt <= :now")
    suspend fun dueRetries(now: Long): List<DownloadEntity>

    /** El próximo reintento automático pendiente (null: ninguno). */
    @Query("SELECT MIN(nextRetryAt) FROM downloads WHERE state = 'FAILED' AND nextRetryAt IS NOT NULL")
    suspend fun earliestRetry(): Long?

    /** Reintento automático: vuelve a la cola (conserva el motivo anterior y suma un reintento). */
    @Query(
        "UPDATE downloads SET state = 'QUEUED', pagesDone = 0, retries = retries + 1, nextRetryAt = NULL " +
            "WHERE state = 'FAILED' AND chapterId IN (:ids)",
    )
    suspend fun requeueForRetry(ids: List<String>): Int

    /** Ya no se reintentará sola (se desactivó la automática de la obra, por ejemplo). */
    @Query("UPDATE downloads SET nextRetryAt = NULL WHERE chapterId IN (:ids)")
    suspend fun clearRetry(ids: List<String>)

    @Query("DELETE FROM downloads WHERE chapterId IN (:ids)")
    suspend fun delete(ids: List<String>)

    /** Lo pausado por [state] vuelve a la cola. */
    @Query("UPDATE downloads SET state = 'QUEUED', error = NULL WHERE state = :state")
    suspend fun resume(state: String): Int
}

/** Lo que hizo un borrado: capítulos descargados quitados, espacio liberado y suscripciones desactivadas. */
data class DeleteResult(val chapters: Int, val bytes: Long, val disabledAuto: Int)

/** Lo que borraría «Borrar todas las descargas» (para confirmarlo). */
data class DeleteAllSummary(val downloaded: Int, val queued: Int, val works: Int, val bytes: Long, val autoWorks: Int)

/**
 * Descargas de capítulos para leer sin conexión. Se guardan en la carpeta privada de la app
 * (nadie más las ve y se borran al desinstalarla), un archivo comprimido por capítulo.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class DownloadManager(private val context: Context, private val db: AppDatabase) {
    private val dao get() = db.downloadDao()
    private val works = com.mangamanhwa.app.data.works.WorkStore(db)
    private val root = File(context.filesDir, "downloads")

    /** M2 §3: imágenes de capítulos a medias, fuera de las descargas (en la caché de la app). */
    internal val partialPages = PartialPages(File(context.cacheDir, "descargas-parciales"))

    /** Contadores para medir (pruebas y diagnóstico). */
    val stats = DownloadStats()

    /** El lote en curso y la pausa del usuario (M1.2: aviso de progreso y acciones). */
    val batch = DownloadBatch(context)

    /**
     * Cerrojo de las operaciones sobre la cola, las exclusiones y las suscripciones automáticas (cierre de
     * M1.2 §8): poner en cola, borrar y reconciliar no se mezclan. Solo dura lo que tardan la base de datos
     * y los archivos: nunca se tiene mientras se pide algo a la red.
     */
    internal val ops = kotlinx.coroutines.sync.Mutex()

    /** Páginas que se están reintentando ahora (para mostrar «Reintentando»). */
    private val retryingNow = java.util.concurrent.atomic.AtomicInteger()
    val retrying: Boolean get() = retryingNow.get() > 0

    /** ¿Queda algo pendiente del lote actual? (si no, lo siguiente que se pida empieza otro lote). */
    private suspend fun batchActive(): Boolean {
        val members = batch.members()
        if (members.isEmpty()) return false
        return rowsFor(members).any { it.downloadState in DownloadBatch.ACTIVE }
    }

    fun observeAll(): Flow<List<DownloadEntity>> = dao.observeAll()

    /** Las filas de [ids], por tandas (SQLite limita cuántos valores caben en una consulta). */
    private suspend fun rowsFor(ids: Collection<String>): List<DownloadEntity> =
        if (ids.size <= DELETE_CHUNK) dao.get(ids.toList()) else ids.toList().chunked(DELETE_CHUNK).flatMap { dao.get(it) }

    /** Descargas de la obra [id] (identidad o referencia), de cualquiera de sus fuentes. */
    fun observeManga(id: String): Flow<List<DownloadEntity>> = works.observeWorkId(id).flatMapLatest { workId ->
        workId?.let { dao.observeManga(it) } ?: kotlinx.coroutines.flow.flowOf(emptyList())
    }

    /**
     * Pone en cola los capítulos que aún no están descargados ni en cola. [auto]: los pide la descarga
     * automática; si los pide el usuario, dejan de estar excluidos de la automática.
     */
    suspend fun enqueue(manga: Manga, chapters: List<Chapter>, auto: Boolean = false) {
        if (chapters.isEmpty()) return
        ops.withLock { enqueueLocked(manga, chapters, auto) }
    }

    /** [enqueue] con [ops] ya tomado. */
    internal suspend fun enqueueLocked(manga: Manga, chapters: List<Chapter>, auto: Boolean = false) {
        if (chapters.isEmpty()) return
        val workId = works.ensure(manga.id, manga.title, manga.coverUrl, manga.originalLanguage)
        if (!auto) chapters.map { it.id }.chunked(DELETE_CHUNK).forEach { db.autoDownloadDao().unexclude(it) }
        val existing = rowsFor(chapters.map { it.id }).associateBy { it.chapterId }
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
                // En pausa por el usuario: lo nuevo espera también (no empieza solo).
                state = if (batch.paused) DownloadState.PAUSED_USER.name else DownloadState.QUEUED.name,
                createdAt = now + index,
                // Reintentar a mano una automática que falló la deja como automática (sigue su suscripción).
                auto = auto || old?.auto == true,
            )
        }
        if (rows.isEmpty()) return
        cancelled.removeAll(rows.map { it.chapterId }.toSet())
        batch.add(rows.map { it.chapterId }, batchActive())
        dao.upsert(rows)
        DownloadWorker.start(context)
    }

    /** Vuelve a intentar las que fallaron (vuelven al lote; si estaba en pausa, se reanuda). */
    suspend fun retryFailed() {
        val ids = dao.all().filter { it.downloadState == DownloadState.FAILED }.map { it.chapterId }
        if (ids.isNotEmpty()) batch.add(ids, batchActive())
        if (batch.paused) resumeAll()
        dao.requeueUnfinished()
        DownloadWorker.start(context)
        scheduleRetries()
    }

    /**
     * Pausar (M1.2 §11): la cola real queda en pausa, también lo que se añada después, hasta Reanudar.
     * El capítulo a medias se deja sin guardar (vuelve a empezar al reanudar); los completados no se
     * tocan. No cambia las descargas automáticas de ninguna obra (siguen activadas).
     */
    suspend fun pauseAll() {
        batch.setPaused(true) // Primero: la descarga en curso lo ve enseguida.
        dao.pauseQueue()
    }

    /** Reanudar: lo pausado vuelve a la cola y sigue (lo que espere red o espacio, vuelve a esperar). */
    suspend fun resumeAll() {
        batch.setPaused(false)
        if (dao.resume(DownloadState.PAUSED_USER.name) > 0) DownloadWorker.start(context)
    }

    /**
     * Cancelar el lote (M1.2 §11): quita de la cola lo pendiente del lote (y lo que falló). Lo ya
     * descargado se conserva y lo de otros lotes no se toca. Como cualquier capítulo quitado a mano,
     * lo cancelado no lo vuelve a bajar la descarga automática hasta que se pida otra vez.
     */
    suspend fun cancelBatch(): Int {
        return ops.withLock {
            val ids = rowsFor(batch.members()).filter { it.downloadState != DownloadState.DONE }.map { it.chapterId }
            deleteLocked(ids, byUser = true)
            if (dao.all().none { it.downloadState == DownloadState.PAUSED_USER }) batch.setPaused(false)
            ids.size
        }
    }

    /**
     * Quita de la cola o borra lo descargado. [byUser]: lo pide el usuario; si la obra tiene descarga
     * automática (o la fila la puso ella), esos capítulos quedan excluidos de la automática hasta que el
     * usuario vuelva a pedirlos (si no, se volverían a bajar enseguida).
     */
    suspend fun delete(chapterIds: List<String>, byUser: Boolean = true) {
        if (chapterIds.isEmpty()) return
        ops.withLock { deleteLocked(chapterIds, byUser) }
    }

    /**
     * Borrar todo lo de una obra (cierre de M1.2 §4): [chapterIds] son sus capítulos descargados o en cola
     * que se borran. Quedan excluidos de la descarga automática (no se vuelven a bajar solos). Con
     * [disableAuto], además se desactiva su descarga automática y se quitan sus automáticas pendientes.
     * El progreso, el historial, la Biblioteca y lo demás de la obra no se tocan.
     */
    suspend fun deleteWork(workId: String, chapterIds: List<String>, disableAuto: Boolean): DeleteResult = ops.withLock {
        val rows = dao.get(chapterIds)
        val wasAuto = db.autoDownloadDao().get(workId) != null
        // Primero, con la suscripción aún activa: todo lo borrado queda excluido (si un día se vuelve a
        // activar, el usuario elige si lo recupera).
        deleteLocked(chapterIds, byUser = true)
        if (disableAuto && wasAuto) {
            db.autoDownloadDao().delete(workId)
            val unfinished = dao.forManga(workId).filter { it.auto && it.downloadState != DownloadState.DONE }
            deleteLocked(unfinished.map { it.chapterId }, byUser = false)
        }
        DeleteResult(rows.size, rows.sumOf { it.bytes }, if (disableAuto && wasAuto) 1 else 0)
    }

    /** [delete] con [ops] ya tomado. */
    internal suspend fun deleteLocked(chapterIds: List<String>, byUser: Boolean = true) {
        if (chapterIds.isEmpty()) return
        // Por tandas: SQLite limita cuántos valores caben en una consulta (999 en Android 8-11).
        if (chapterIds.size > DELETE_CHUNK) {
            chapterIds.distinct().chunked(DELETE_CHUNK).forEach { deleteLocked(it, byUser) }
            return
        }
        val rows = dao.get(chapterIds)
        // La descarga en curso lo ve enseguida, sin preguntar a la base de datos en cada página.
        cancelled.addAll(chapterIds)
        if (byUser) {
            val autoWorks = db.autoDownloadDao().all().mapTo(HashSet()) { it.workId }
            val now = System.currentTimeMillis()
            val excluded = rows.filter { it.auto || it.mangaId in autoWorks }.map { DownloadExclusionEntity(it.chapterId, it.mangaId, now) }
            if (excluded.isNotEmpty()) db.autoDownloadDao().exclude(excluded)
        }
        dao.delete(chapterIds)
        partialPages.forget(chapterIds)
        // Al liberar sitio, lo pausado por falta de espacio sigue.
        if (byUser && hasSpace() && dao.resume(DownloadState.PAUSED_SPACE.name) > 0) DownloadWorker.start(context)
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

    /**
     * Espacio que se puede usar en la carpeta de las descargas, contando la caché que Android puede liberar
     * (se puede cambiar en las pruebas). Si no se puede saber, no se bloquea nada.
     */
    @Volatile var freeSpace: () -> Long = {
        runCatching {
            val storage = context.getSystemService(android.os.storage.StorageManager::class.java)
            storage.getAllocatableBytes(storage.getUuidForPath(context.filesDir))
        }.getOrElse { runCatching { context.filesDir.usableSpace }.getOrDefault(Long.MAX_VALUE) }
    }

    /** Queda sitio para seguir descargando sin llenar el móvil. */
    fun hasSpace(): Boolean {
        stats.spaceChecks.incrementAndGet()
        return freeSpace() >= MIN_FREE_BYTES
    }

    /** Si hay ahora una red sin límite de datos (Wi-Fi); se puede cambiar en las pruebas. */
    @Volatile var unmetered: () -> Boolean = {
        runCatching {
            val manager = context.getSystemService(android.net.ConnectivityManager::class.java)
            manager?.getNetworkCapabilities(manager.activeNetwork)
                ?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
        }.getOrDefault(false)
    }

    @Volatile var online: () -> Boolean = { com.mangamanhwa.app.data.Network.isOnline(context) }

    /** Solo para las pruebas: de dónde salen las páginas, sus bytes y la preferencia «solo Wi-Fi». */
    @Volatile internal var pagesOf: (suspend (String) -> List<String>)? = null
    @Volatile internal var bytesOf: (suspend (String) -> ByteArray)? = null
    @Volatile internal var wifiOnlyOf: (suspend () -> Boolean)? = null
    /** Solo para las pruebas: la caché de imágenes del lector (null = la de Coil). */
    @Volatile internal var cachedOf: ((String) -> ByteArray?)? = null

    /** Capítulos quitados mientras se descargaban (la descarga en curso para enseguida). */
    private val cancelled: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /**
     * Qué toca borrar todas las descargas (para la confirmación): capítulos, obras, espacio y obras con
     * descarga automática que tienen algo descargado o en cola (las demás no cambian).
     */
    suspend fun deleteAllSummary(): DeleteAllSummary {
        val rows = dao.all()
        val works = rows.mapTo(HashSet()) { it.mangaId }
        val auto = db.autoDownloadDao().all().count { it.workId in works }
        val done = rows.filter { it.downloadState == DownloadState.DONE }
        return DeleteAllSummary(done.size, rows.size - done.size, works.size, done.sumOf { it.bytes }, auto)
    }

    /**
     * Borrar todas las descargas de Shiori (cierre de M1.2 §7): la misma política que al borrar una obra.
     * Lo borrado queda excluido de la descarga automática; con [disableAuto] se desactiva además la de las
     * obras que tenían algo descargado o en cola (las demás obras con descarga automática no cambian).
     * No toca el progreso, el historial, la Biblioteca, las preferencias ni la caché temporal de imágenes.
     */
    suspend fun deleteAll(disableAuto: Boolean = true): DeleteResult = ops.withLock {
        val rows = dao.all()
        val works = rows.mapTo(HashSet()) { it.mangaId }
        val autoWorks = db.autoDownloadDao().all().map { it.workId }.filter { it in works }
        deleteLocked(rows.map { it.chapterId }, byUser = true)
        if (disableAuto) autoWorks.forEach { db.autoDownloadDao().delete(it) }
        // Lo que pudiera quedar en la carpeta sin fila (p. ej. de una versión anterior): fuera también.
        withContext(Dispatchers.IO) { root.listFiles()?.forEach { it.deleteRecursively() } }
        // No queda nada: ni pausa pendiente ni un resumen de capítulos que ya no existen.
        batch.setPaused(false)
        runCatching { androidx.core.app.NotificationManagerCompat.from(context).cancel(DownloadNotifier.SUMMARY_ID) }
        DeleteResult(rows.count { it.downloadState == DownloadState.DONE }, rows.sumOf { it.bytes }, if (disableAuto) autoWorks.size else 0)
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
     * Descarga la cola, capítulo a capítulo, hasta vaciarla o hasta [isStopped]. Lo que no puede seguir
     * queda pausado (sin red permitida o sin espacio), no fallido. Devuelve si hay que esperar a una red.
     *
     * M1.2: mientras se baja un capítulo se prepara la lista de páginas del siguiente (una petición que
     * se haría igual), para no esperarla entre capítulo y capítulo.
     */
    internal suspend fun processQueue(wifiOnly: Boolean, isStopped: () -> Boolean): Boolean = coroutineScope {
        var waitNetwork = false
        var ahead: ListAhead? = null
        try {
            while (!isStopped() && !batch.paused) {
                val row = dao.nextQueued() ?: break
                val prepared = ahead?.takeIf { it.chapterId == row.chapterId && it.fresh() }
                if (ahead != null && ahead !== prepared) ahead.job.cancel()
                ahead = null
                try {
                    // Automática con «solo Wi-Fi» sin Wi-Fi: espera, sin gastar datos móviles (ni pedir la lista).
                    if (row.auto && wifiOnly && !unmetered()) throw DownloadPaused(DownloadState.PAUSED_NETWORK)
                    if (!hasSpace()) throw DownloadPaused(DownloadState.PAUSED_SPACE)
                    val finished = download(row, isStopped, prepared?.let { p -> { p.job.await() } }) { current ->
                        // La lista del siguiente se pide mientras se baja este (solo si se podría bajar ya).
                        val next = dao.nextQueuedAfter(current.chapterId)
                        if (next != null && !(next.auto && wifiOnly && !unmetered()) && online()) {
                            ahead = ListAhead(next.chapterId, System.currentTimeMillis(), async { runCatching { pageList(next) }.getOrNull() })
                            stats.listsAhead.incrementAndGet()
                        }
                    }
                    // Se paró por la pausa del usuario: el capítulo queda en pausa (sin nada a medias).
                    if (!finished && batch.paused && dao.get(row.chapterId) != null) {
                        dao.setState(row.chapterId, DownloadState.PAUSED_USER.name, 0, row.pageCount, null)
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: DownloadPaused) {
                    if (dao.get(row.chapterId) != null) dao.setState(row.chapterId, e.state.name, 0, row.pageCount, null)
                    if (e.state == DownloadState.PAUSED_NETWORK) waitNetwork = true
                    // Sin sitio no se sigue con ninguna: se reanuda cuando vuelva a haber espacio.
                    if (e.state == DownloadState.PAUSED_SPACE) {
                        dao.all().filter { it.downloadState == DownloadState.QUEUED }
                            .forEach { dao.setState(it.chapterId, DownloadState.PAUSED_SPACE.name, 0, it.pageCount, null) }
                    }
                } catch (e: Exception) {
                    if (dao.get(row.chapterId) != null) {
                        if (!online()) {
                            // Se cortó la conexión: espera a que vuelva (no es un error), sea automática o no.
                            dao.setState(row.chapterId, DownloadState.PAUSED_NETWORK.name, 0, row.pageCount, null)
                            waitNetwork = true
                        } else {
                            recordFailure(row, e)
                        }
                    }
                }
            }
        } finally {
            ahead?.job?.cancel()
        }
        waitNetwork
    }

    /** Lista de páginas pedida por adelantado para el capítulo [chapterId]. */
    private class ListAhead(val chapterId: String, val at: Long, val job: Deferred<List<String>?>) {
        /** Las direcciones de algunas fuentes caducan: si pasó mucho rato, se vuelve a pedir. */
        fun fresh() = System.currentTimeMillis() - at < LIST_AHEAD_MAX_AGE_MS
    }

    private suspend fun pageList(row: DownloadEntity): List<String> {
        val started = System.nanoTime()
        try {
            return pagesOf?.invoke(row.chapterId) ?: run {
                val container = context.appContainer
                container.repository.remotePageUrls(row.chapterId, container.settings.current().dataSaver)
            }
        } finally {
            stats.pageListNanos.addAndGet(System.nanoTime() - started)
        }
    }

    /**
     * Archivo de un capítulo descargado. La carpeta sale del identificador de la obra en su fuente,
     * igual que antes de la identidad propia: los archivos ya descargados no se mueven.
     */
    internal fun fileFor(row: DownloadEntity) = fileFor(row.source, row.chapterId)

    /** Imágenes que se piden a la vez dentro de un capítulo (con el lector abierto, menos: va primero). */
    private fun parallelPages(): Int = if (com.mangamanhwa.app.data.ReaderPriority.readerOpen) PAGES_WITH_READER else PAGES_IN_PARALLEL

    /**
     * Descarga un capítulo de la cola. Devuelve false si se canceló mientras tanto.
     *
     * M1.2: se piden hasta [PAGES_IN_PARALLEL] imágenes a la vez (en orden: se guardan en el archivo en
     * el orden del capítulo), el progreso se guarda como mucho cada [PROGRESS_EVERY_MS], el espacio libre
     * se comprueba cada [SPACE_CHECK_BYTES] y las imágenes se guardan sin volver a comprimirlas (ya lo
     * están). [preparedList]: la lista de páginas, si ya se pidió; [onStarted]: el capítulo ya empezó.
     */
    internal suspend fun download(
        row: DownloadEntity,
        isStopped: () -> Boolean,
        preparedList: (suspend () -> List<String>?)? = null,
        onStarted: suspend (DownloadEntity) -> Unit = {},
    ): Boolean {
        // M2 §5: la lista de páginas se pide otra vez en cada intento (las direcciones pueden cambiar).
        val urls = try {
            preparedList?.invoke() ?: pageList(row)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            val kind = DownloadErrors.classify(e)
            // Sin la lista, un 404 es del capítulo entero (no de una imagen).
            throw DownloadFailure(if (kind == DownloadErrorKind.UNAVAILABLE) DownloadErrorKind.CHAPTER_GONE else kind, DownloadErrors.httpCode(e), cause = e)
        }
        if (urls.isEmpty()) throw DownloadFailure(DownloadErrorKind.CHAPTER_GONE)
        if (row.chapterId in cancelled || dao.get(row.chapterId) == null) return false
        dao.setState(row.chapterId, DownloadState.RUNNING.name, 0, urls.size, null)
        onStarted(row)
        val target = fileFor(row)
        val partial = File(target.parentFile, target.name + ".part")
        val autoWifiOnly = row.auto && (wifiOnlyOf?.invoke() ?: context.appContainer.settings.current().autoDownloadWifiOnly)
        com.mangamanhwa.app.data.ReaderPriority.downloading = true
        var completed = false
        // M2 §3: páginas que la fuente no tiene (o que no son imágenes): se siguen bajando las demás para
        // saber cuáles faltan, y el capítulo nunca se da por descargado.
        val missing = ArrayList<Int>()
        var missingKind: DownloadErrorKind? = null
        var missingCode: Int? = null
        // Complemento de M2 §4: qué le pasaba a la primera imagen no válida (vacía, cortada, una web...).
        var invalidReason: String? = null
        try {
            withContext(Dispatchers.IO) {
                target.parentFile?.mkdirs()
                ZipOutputStream(partial.outputStream().buffered(256 * 1024)).use { zip ->
                    coroutineScope {
                        val pending = ArrayDeque<Deferred<Result<ByteArray>>>()
                        var next = 0
                        var sinceSpaceCheck = 0L
                        var lastProgress = System.nanoTime()
                        try {
                            for (index in urls.indices) {
                                // Se lanzan las siguientes (las que quepan); la actual siempre.
                                while (next < urls.size && (next == index || pending.size < parallelPages())) {
                                    if (stopRequested(row, isStopped)) return@coroutineScope
                                    // Sin sitio, o una automática con «solo Wi-Fi» que perdió el Wi-Fi: se pausa
                                    // (nunca datos móviles sin permiso) y no queda nada a medias.
                                    if (sinceSpaceCheck >= SPACE_CHECK_BYTES) {
                                        sinceSpaceCheck = 0
                                        if (!hasSpace()) throw DownloadPaused(DownloadState.PAUSED_SPACE)
                                    }
                                    if (autoWifiOnly && !unmetered()) throw DownloadPaused(DownloadState.PAUSED_NETWORK)
                                    // Si el lector está cargando una página que se ve, la descarga le cede el paso
                                    // un momento (Anexo I §9): no se detiene, solo espera a que termine esa página.
                                    com.mangamanhwa.app.data.ReaderPriority.awaitReader()
                                    val url = urls[next]
                                    pending.addLast(
                                        async {
                                            try {
                                                Result.success(fetchWithRetry(row.chapterId, url))
                                            } catch (e: kotlinx.coroutines.CancellationException) {
                                                throw e
                                            } catch (e: Exception) {
                                                Result.failure(e)
                                            }
                                        },
                                    )
                                    next++
                                }
                                val result = pending.removeFirst().await()
                                // También al recibir cada una: con varias a la vez, el Wi-Fi pudo perderse entretanto,
                                // o el usuario pudo pausar o cancelar (se para ya, sin dejar nada a medias).
                                if (stopRequested(row, isStopped)) return@coroutineScope
                                if (autoWifiOnly && !unmetered()) throw DownloadPaused(DownloadState.PAUSED_NETWORK)
                                val bytes = result.getOrElse { e ->
                                    val kind = DownloadErrors.classify(e)
                                    // Conexión, protección, servidor...: se para el capítulo (no se insiste).
                                    if (!DownloadErrors.pageOnly(kind)) throw DownloadFailure(kind, DownloadErrors.httpCode(e), total = urls.size, cause = e)
                                    missing += index + 1
                                    if (missingKind == null || kind == DownloadErrorKind.UNAVAILABLE) missingKind = kind
                                    missingCode = DownloadErrors.httpCode(e) ?: missingCode
                                    if (invalidReason == null) invalidReason = generateSequence(e) { it.cause }.filterIsInstance<InvalidImage>().firstOrNull()?.reason?.let(::sentence)
                                    // Si falta casi todo, la fuente no está dando este capítulo: no se pide el resto.
                                    if (missing.size > maxOf(MISSING_KEEP_GOING, urls.size / 3)) {
                                        throw DownloadFailure(missingKind!!, missingCode, missing.toList(), urls.size, detail = invalidReason.takeIf { missingKind == DownloadErrorKind.INVALID_FILE })
                                    }
                                    null
                                } ?: continue
                                val writeStarted = System.nanoTime()
                                // Guardadas tal cual (STORED): las imágenes ya vienen comprimidas.
                                val entry = ZipEntry("%04d.%s".format(index + 1, extensionOf(bytes))).apply {
                                    method = ZipEntry.STORED
                                    size = bytes.size.toLong()
                                    compressedSize = bytes.size.toLong()
                                    crc = java.util.zip.CRC32().apply { update(bytes) }.value
                                }
                                zip.putNextEntry(entry)
                                zip.write(bytes)
                                zip.closeEntry()
                                stats.writeNanos.addAndGet(System.nanoTime() - writeStarted)
                                sinceSpaceCheck += bytes.size
                                val now = System.nanoTime()
                                if (index < urls.lastIndex && now - lastProgress >= PROGRESS_EVERY_MS * 1_000_000) {
                                    lastProgress = now
                                    // Ya no está en la cola (se quitó por otro camino): se para.
                                    if (dao.get(row.chapterId) == null || stopRequested(row, isStopped)) return@coroutineScope
                                    stats.progressWrites.incrementAndGet()
                                    dao.setState(row.chapterId, DownloadState.RUNNING.name, index + 1, urls.size, null)
                                }
                            }
                            completed = missing.isEmpty()
                        } finally {
                            pending.forEach { it.cancel() }
                        }
                    }
                }
            }
        } catch (e: DownloadPaused) {
            keepPartial(row, urls, partial)
            throw e
        } catch (e: kotlinx.coroutines.CancellationException) {
            partial.delete()
            throw e
        } catch (e: DownloadFailure) {
            keepPartial(row, urls, partial)
            throw e
        } catch (e: Exception) {
            keepPartial(row, urls, partial)
            // Lo que falle al escribir el archivo es del almacenamiento del móvil, no de la fuente.
            throw if (e is IOException && DownloadErrors.classify(e) == DownloadErrorKind.UNKNOWN) DownloadFailure(DownloadErrorKind.STORAGE, cause = e) else e
        } finally {
            com.mangamanhwa.app.data.ReaderPriority.downloading = false
        }
        // Faltan imágenes: el capítulo no se da por descargado (ni queda un archivo incompleto como válido).
        if (missing.isNotEmpty() && !isStopped() && row.chapterId !in cancelled && !batch.paused) {
            keepPartial(row, urls, partial)
            throw DownloadFailure(
                missingKind ?: DownloadErrorKind.UNAVAILABLE, missingCode, missing.toList(), urls.size,
                detail = invalidReason.takeIf { missingKind == DownloadErrorKind.INVALID_FILE },
            )
        }
        // Cancelada (borrada) o detenida a medias: no queda nada a medio guardar.
        if (!completed || isStopped() || row.chapterId in cancelled || dao.get(row.chapterId) == null) {
            partial.delete()
            return false
        }
        target.delete()
        if (!partial.renameTo(target)) {
            partial.delete()
            throw DownloadFailure(DownloadErrorKind.STORAGE)
        }
        // Se borró justo mientras se guardaba: no queda un archivo sin fila (el borrado ya pasó por aquí).
        if (row.chapterId in cancelled || dao.get(row.chapterId) == null) {
            target.delete()
            return false
        }
        dao.setDone(row.chapterId, target.length())
        partialPages.forget(listOf(row.chapterId))
        return true
    }

    /**
     * Guarda aparte las imágenes ya bajadas de un intento que no terminó (M2 §3), copiándolas del archivo a
     * medias una a una (M3 §4: sin cargar todas en memoria), y lo borra: nunca queda como descarga. Si algo
     * falla aquí, lo que no llegó a copiarse simplemente no se guarda.
     */
    private fun keepPartial(row: DownloadEntity, urls: List<String>, partial: File) {
        try {
            if (!partial.exists() || row.chapterId in cancelled) return
            partialPages.saveFromZip(row.chapterId, partial) { name ->
                name.substringBefore('.').toIntOrNull()?.minus(1)?.let(urls::getOrNull)
            }
        } finally {
            partial.delete()
        }
    }

    /**
     * Anota por qué no se completó [row] (M2 §4) y, si es de una descarga automática con la suscripción
     * activa, cuándo se reintentará sola (M2 §5, espaciado y acotado).
     */
    internal suspend fun recordFailure(row: DownloadEntity, e: Throwable) {
        val failure = e as? DownloadFailure
        val kind = failure?.kind ?: DownloadErrors.classify(e).let { if (it == DownloadErrorKind.UNAVAILABLE) DownloadErrorKind.CHAPTER_GONE else it }
        val code = failure?.httpCode ?: DownloadErrors.httpCode(e)
        val pages = failure?.pages.orEmpty()
        val total = failure?.total?.takeIf { it > 0 } ?: row.pageCount
        val message = failure?.message ?: DownloadErrors.message(kind, code, pages, total)
        val now = System.currentTimeMillis()
        val next = if (row.auto && db.autoDownloadDao().get(row.mangaId) != null) DownloadErrors.nextRetryAt(kind, row.retries, now) else null
        dao.setFailed(row.chapterId, total, message, kind.name, code, DownloadErrors.encodePages(pages), next, now)
        if (next != null) scheduleRetries()
    }

    /**
     * Los reintentos automáticos que ya tocan (M2 §5): solo descargas automáticas de obras que siguen con
     * la descarga automática activada; lo que el usuario quitó o canceló ya no está en la cola y no vuelve.
     * Vuelven a la cola sin pasar por delante de nada y con la lista de páginas pedida de nuevo.
     */
    suspend fun retryDue(now: Long = System.currentTimeMillis()): Int {
        val count = ops.withLock {
            val due = dao.dueRetries(now)
            if (due.isEmpty()) return@withLock 0
            val active = db.autoDownloadDao().all().mapTo(HashSet()) { it.workId }
            val (eligible, stale) = due.partition { it.auto && it.mangaId in active }
            if (stale.isNotEmpty()) dao.clearRetry(stale.map { it.chapterId })
            if (eligible.isEmpty()) return@withLock 0
            val ids = eligible.map { it.chapterId }
            cancelled.removeAll(ids.toSet())
            batch.add(ids, batchActive())
            dao.requeueForRetry(ids)
        }
        if (count > 0) DownloadWorker.start(context)
        scheduleRetries()
        return count
    }

    /** Programa el siguiente reintento automático (uno solo, el más próximo; sobrevive a reinicios). */
    suspend fun scheduleRetries() {
        val earliest = dao.earliestRetry()
        runCatching {
            val work = WorkManager.getInstance(context)
            if (earliest == null) {
                work.cancelUniqueWork(DownloadRetryWorker.NAME)
            } else {
                val delay = (earliest - System.currentTimeMillis()).coerceAtLeast(0)
                work.enqueueUniqueWork(
                    DownloadRetryWorker.NAME,
                    androidx.work.ExistingWorkPolicy.REPLACE,
                    androidx.work.OneTimeWorkRequestBuilder<DownloadRetryWorker>()
                        .setInitialDelay(delay, java.util.concurrent.TimeUnit.MILLISECONDS)
                        .setConstraints(androidx.work.Constraints.Builder().setRequiredNetworkType(androidx.work.NetworkType.CONNECTED).build())
                        .build(),
                )
            }
        }
    }

    /** Reintento pedido por el usuario de unos capítulos concretos (desde Descargas o la ficha). */
    suspend fun retry(chapterIds: List<String>) {
        if (chapterIds.isEmpty()) return
        ops.withLock {
            cancelled.removeAll(chapterIds.toSet())
            batch.add(chapterIds, batchActive())
            if (batch.paused) {
                batch.setPaused(false)
                dao.resume(DownloadState.PAUSED_USER.name)
            }
            dao.requeueFailed(chapterIds)
        }
        DownloadWorker.start(context)
        scheduleRetries()
    }

    private fun stopRequested(row: DownloadEntity, isStopped: () -> Boolean) = isStopped() || row.chapterId in cancelled || batch.paused

    private suspend fun fetchWithRetry(chapterId: String, url: String): ByteArray {
        // Lo ya bajado en un intento anterior que no terminó (M2 §3) y lo que ya vio el lector.
        // Se comprueba también lo guardado: nunca entra en el archivo algo que no sea una imagen válida.
        partialPages.get(chapterId, url)?.takeIf { ImageCheck.isValid(it) }?.let {
            stats.partialHits.incrementAndGet()
            return it
        }
        cached(url)?.let {
            stats.cacheHits.incrementAndGet()
            return it
        }
        var last: Exception? = null
        for (attempt in 0 until FETCH_ATTEMPTS) {
            // M2 §5: una imagen que la fuente dice que no tiene se pide como mucho dos veces; si la fuente
            // pone límites o protección, no se insiste.
            if (attempt > 0) {
                val kind = DownloadErrors.classify(last)
                if (kind == DownloadErrorKind.RESTRICTED) break
                if (kind == DownloadErrorKind.UNAVAILABLE && attempt >= 2) break
            }
            if (attempt > 0) {
                stats.retries.incrementAndGet()
                retryingNow.incrementAndGet()
                try {
                    delay(1_000L * attempt) // 1 s y 2 s; tras el último intento no se espera.
                } finally {
                    retryingNow.decrementAndGet()
                }
            }
            try {
                stats.requests.incrementAndGet()
                val started = System.nanoTime()
                val bytes = try { fetch(url) } finally { stats.fetchNanos.addAndGet(System.nanoTime() - started) }
                stats.bytes.addAndGet(bytes.size.toLong())
                // Complemento de M2 §3: solo una imagen válida de verdad (por su contenido, no por la cabecera
                // HTTP): una página web, un JSON de error, nada, algo cortado o dañado no se guarda como imagen.
                when (val check = ImageCheck.check(bytes)) {
                    is ImageCheck.Result.Valid -> return bytes
                    is ImageCheck.Result.Invalid -> {
                        stats.invalidImages.incrementAndGet()
                        last = InvalidImage(check.reason)
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: IOException("No se pudo descargar una página.")
    }

    /** «La web devolvió…» → «La web devolvió….» (los motivos se muestran como una frase). */
    private fun sentence(text: String) = if (text.endsWith(".")) text else "$text."

    private suspend fun fetch(url: String): ByteArray {
        bytesOf?.let { return it(url) }
        val container = context.appContainer
        if (url.startsWith("${ExtImages.SCHEME}://")) return container.extensionCatalog.imageBytes(url)
        return withContext(Dispatchers.IO) {
            container.httpClient.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) throw IOException("La página no se pudo descargar (error ${response.code}).")
                response.body.bytes()
            }
        }
    }

    /**
     * La página ya está en la caché de imágenes (el lector la mostró o la precargó): se usa esa copia en
     * vez de pedirla otra vez. Solo si es una imagen reconocible (nunca una página de error guardada).
     */
    private fun cached(url: String): ByteArray? {
        val bytes = cachedOf?.let { return it(url)?.takeIf { b -> ImageCheck.isValid(b) } } ?: runCatching {
            val cache = coil3.SingletonImageLoader.get(context).diskCache ?: return null
            cache.openSnapshot(url)?.use { snapshot -> cache.fileSystem.read(snapshot.data) { readByteArray() } }
        }.getOrNull()
        return bytes?.takeIf { ImageCheck.isValid(it) }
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
        // Las pausadas por la conexión esperan a una red permitida (Android avisa cuando la hay).
        if (all.any { it.downloadState == DownloadState.PAUSED_NETWORK }) {
            AutoDownloads.scheduleResumeFor(context, db, context.appContainer.settings.current().autoDownloadWifiOnly)
        }
        // M2: lo guardado de capítulos a medias que ya no están pendientes se limpia; los reintentos
        // automáticos que tocaron mientras la app estaba cerrada se hacen ahora y se programa el siguiente.
        withContext(Dispatchers.IO) {
            partialPages.prune(keep = all.filter { it.downloadState != DownloadState.DONE }.mapTo(HashSet()) { it.chapterId })
        }
        retryDue()
    }

    companion object {
        /** Se deja siempre libre al menos esto (no se llena el móvil con descargas). */
        const val MIN_FREE_BYTES = 300L * 1024 * 1024

        /** Imágenes de un capítulo pedidas a la vez (pocas: no se fuerza a las fuentes, que tienen sus límites). */
        const val PAGES_IN_PARALLEL = 3
        /** Con el lector abierto, las descargas dejan sitio a lo que se está leyendo. */
        const val PAGES_WITH_READER = 1
        const val FETCH_ATTEMPTS = 3

        /**
         * Imágenes que pueden faltar en un capítulo antes de dejar de pedir el resto (o un tercio, si es
         * más): con más, la fuente no está dando el capítulo y no se insiste.
         */
        const val MISSING_KEEP_GOING = 8
        const val PROGRESS_EVERY_MS = 750L
        const val SPACE_CHECK_BYTES = 8L * 1024 * 1024
        const val LIST_AHEAD_MAX_AGE_MS = 5 * 60_000L
        /** Capítulos por tanda al borrar (límite de valores de SQLite en Android 8-11). */
        const val DELETE_CHUNK = 400

        fun hash(text: String): String =
            MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }.take(20)

        fun extensionOf(bytes: ByteArray): String = ImageCheck.extensionOf(bytes)
    }
}

/** M2 §5: toca un reintento automático de una descarga que falló (programado por [DownloadManager.scheduleRetries]). */
class DownloadRetryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        runCatching { applicationContext.appContainer.downloads.retryDue() }
        return Result.success()
    }

    companion object {
        const val NAME = "download-retries"
    }
}

/** Va bajando la cola de descargas de una en una (solo con internet). */
class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = applicationContext.appContainer
        val manager = container.downloads
        val dao = container.database.downloadDao()
        synchronized(lock) {
            active = true
            rescan = false
        }
        var again = false
        try {
            // Lo que quedó "descargando" de una vez anterior vuelve a la cola.
            dao.all().filter { it.downloadState == DownloadState.RUNNING }
                .forEach { dao.setState(it.chapterId, DownloadState.QUEUED.name, 0, it.pageCount, null) }
            // En pausa por el usuario (también tras reiniciar): no se baja nada hasta Reanudar.
            if (manager.batch.paused) {
                dao.pauseQueue()
                return Result.success()
            }
            while (true) {
                val wifiOnly = container.settings.current().autoDownloadWifiOnly
                val waitNetwork = manager.processQueue(wifiOnly) { isStopped }
                if (waitNetwork) AutoDownloads.scheduleResumeFor(applicationContext, container.database, wifiOnly)
                // Se añadió algo mientras tanto: se sigue aquí mismo, sin pedir otro trabajo a Android.
                val more = synchronized(lock) { rescan.also { rescan = false } }
                if (!more || isStopped) {
                    again = more
                    break
                }
            }
        } finally {
            synchronized(lock) {
                active = false
                again = again || rescan
                rescan = false
            }
        }
        if (again) start(applicationContext)
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "downloads"
        private val lock = Any()
        private var active = false
        private var rescan = false

        /** Trabajos pedidos a Android (para medir; ver [DownloadStats]). */
        internal val requested = java.util.concurrent.atomic.AtomicInteger()

        /**
         * Pide a Android que baje la cola. Si ya hay uno bajándola en esta app, no se pide otro: ese
         * vuelve a mirar la cola al terminar (antes cada petición se ponía en fila detrás de la anterior).
         */
        fun start(context: Context) {
            synchronized(lock) {
                if (active) {
                    rescan = true
                    return
                }
            }
            requested.incrementAndGet()
            val request = OneTimeWorkRequestBuilder<DownloadWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            // Si hay uno pedido que aún no empezó, este va detrás y recoge lo que se haya añadido a la cola.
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

package com.mangamanhwa.app.data.mal

import android.content.Context
import com.mangamanhwa.app.data.Chapter
import com.mangamanhwa.app.data.ComicKind
import com.mangamanhwa.app.data.Manga
import com.mangamanhwa.app.data.MangaRepository
import com.mangamanhwa.app.data.ReadingStatus
import com.mangamanhwa.app.data.SortOrder
import com.mangamanhwa.app.data.extensions.ExtIds
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.ui.explore.normalizeTitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.floor

/** Cómo va una sincronización o importación (para mostrarlo en Ajustes). */
data class MalSyncState(
    val running: Boolean = false,
    val progress: String? = null,
    /** Resultado de la última vez ("12 obras sincronizadas", o el error). */
    val message: String? = null,
    val lastSync: Long = 0,
    val autoSync: Boolean = true,
    /** Obras de la lista de MyAnimeList que no se encontraron al importar (para enseñarlas). */
    val notFound: List<String> = emptyList(),
)

/**
 * Sincronización en los dos sentidos entre la biblioteca de Shiori y la lista de MyAnimeList:
 * - Lo que cambia en Shiori (estado, capítulos leídos) se envía a MyAnimeList a los pocos segundos.
 * - Al sincronizar, lo que se cambió más tarde en MyAnimeList pasa a Shiori, y los capítulos
 *   leídos allí se marcan al abrir la ficha de la obra. Los capítulos leídos solo avanzan.
 */
class MalSync(
    context: Context,
    val client: MalClient,
    private val db: AppDatabase,
    private val repository: MangaRepository,
    private val scope: CoroutineScope,
) {
    private val dao get() = db.malLinkDao()
    private val prefs = context.getSharedPreferences(MalClient.PREFS, Context.MODE_PRIVATE)
    private val lock = Mutex()
    private val pending = LinkedHashSet<String>()
    private var pushJob: Job? = null

    private val _state = MutableStateFlow(
        MalSyncState(lastSync = prefs.getLong(KEY_LAST_SYNC, 0), autoSync = prefs.getBoolean(KEY_AUTO, true)),
    )
    val state: StateFlow<MalSyncState> = _state.asStateFlow()

    /** Sincronizar sola cada pocas horas (al abrir la app y con la revisión de novedades). */
    var autoSync: Boolean
        get() = prefs.getBoolean(KEY_AUTO, true)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTO, value).apply()
            _state.update { it.copy(autoSync = value) }
        }

    fun observeLink(mangaId: String): Flow<MalLinkEntity?> = dao.observe(mangaId)

    /**
     * Shiori cambió estas obras: se envían a MyAnimeList a los pocos segundos, agrupadas (marcar diez
     * capítulos seguidos es un solo envío). Sin internet quedan pendientes para la próxima sincronización.
     */
    fun schedulePush(mangaIds: Collection<String>) {
        if (!client.connected || mangaIds.isEmpty()) return
        synchronized(pending) {
            pending += mangaIds
            pushJob?.cancel()
            pushJob = scope.launch {
                delay(PUSH_DELAY_MS)
                val ids = synchronized(pending) { pending.toList().also { pending.clear() } }
                // Una vez sacadas de la cola se envían sí o sí, aunque llegue otro cambio entretanto.
                withContext(NonCancellable) {
                    lock.withLock {
                        ids.forEach { id ->
                            runCatching { push(id) }.onFailure { runCatching { dao.setDirty(id, true) } }
                            delay(REQUEST_SPACING_MS)
                        }
                    }
                }
            }
        }
    }

    /** Vincula a mano una obra con su entrada de MyAnimeList y le envía su estado. */
    suspend fun link(mangaId: String, entry: MalEntry) {
        dao.upsert(MalLinkEntity(mangaId, entry.id, entry.title, entry.chaptersRead, System.currentTimeMillis(), dirty = true))
        runCatching { lock.withLock { push(mangaId) } }
    }

    suspend fun search(query: String): List<MalEntry> = client.search(query)

    /** "Sincronizar ahora": sigue aunque se salga de la pantalla. */
    fun syncNow() {
        if (_state.value.running) return
        scope.launch { runCatching { syncAll() } }
    }

    /** "Importar mi lista": sigue aunque se salga de la pantalla. */
    fun importNow() {
        if (_state.value.running) return
        scope.launch { runCatching { importList() } }
    }

    fun clearNotFound() = _state.update { it.copy(notFound = emptyList()) }

    /**
     * Sincroniza toda la biblioteca. Las obras sin vincular se buscan en MyAnimeList (primero por el
     * número que da MangaDex, luego por título); las que no se encuentran se vuelven a probar en una semana.
     */
    suspend fun syncAll(): Int = lock.withLock {
        if (!client.connected) return@withLock 0
        _state.update { it.copy(running = true, progress = "Leyendo tu lista de MyAnimeList…", message = null) }
        var message = "No se pudo sincronizar."
        try {
            val remote = client.myList().associateBy { it.id }
            val library = db.libraryDao().getAll()
            val links = dao.all().associateBy { it.mangaId }
            var synced = 0
            library.forEachIndexed { index, entry ->
                _state.update { it.copy(progress = "Sincronizando ${index + 1} de ${library.size}…") }
                val link = links[entry.mangaId]?.takeUnless { it.malId == 0 && stale(it) }
                    ?: resolve(entry)
                    ?: return@forEachIndexed
                if (link.malId == 0) return@forEachIndexed
                // Una obra que falla (p. ej. MyAnimeList la quitó) no detiene las demás.
                runCatching { if (syncOne(entry, link, remote[link.malId])) synced++ }
                    .onFailure { if (it is CancellationException) throw it else dao.setDirty(entry.mangaId, true) }
            }
            val now = System.currentTimeMillis()
            prefs.edit().putLong(KEY_LAST_SYNC, now).apply()
            _state.update { it.copy(lastSync = now) }
            message = when (synced) {
                0 -> "Todo estaba al día."
                1 -> "1 obra sincronizada."
                else -> "$synced obras sincronizadas."
            }
            synced
        } catch (e: Exception) {
            if (e !is CancellationException) message = "No se pudo sincronizar: ${e.message}"
            throw e
        } finally {
            _state.update { it.copy(running = false, progress = null, message = message) }
        }
    }

    /** Sincroniza si hace más de [maxAgeMs] de la última vez (al abrir la app y en segundo plano). */
    suspend fun syncIfDue(maxAgeMs: Long = AUTO_SYNC_MS) {
        if (!client.connected || _state.value.running) return
        if (System.currentTimeMillis() - prefs.getLong(KEY_LAST_SYNC, 0) < maxAgeMs) return
        runCatching { syncAll() }
    }

    /**
     * Añade a la biblioteca las obras de la lista de MyAnimeList que aún no están en Shiori,
     * buscándolas en MangaDex. Las que ya estaban en la biblioteca solo se vinculan (no se les
     * cambia el estado). Devuelve los títulos que no se encontraron.
     */
    suspend fun importList(): List<String> = lock.withLock {
        if (!client.connected) return@withLock emptyList()
        _state.update { it.copy(running = true, progress = "Leyendo tu lista de MyAnimeList…", message = null, notFound = emptyList()) }
        val notFound = mutableListOf<String>()
        var message = "No se pudo importar."
        try {
            val linked = dao.all().filter { it.malId > 0 }.mapTo(HashSet()) { it.malId }
            val missing = client.myList().filter { it.id !in linked && it.status != null }
            var added = 0
            missing.forEachIndexed { index, entry ->
                _state.update { it.copy(progress = "Importando ${index + 1} de ${missing.size}: ${entry.title}") }
                val manga = runCatching { findOnMangaDex(entry) }.getOrElse { if (it is CancellationException) throw it else null }
                if (manga == null) {
                    notFound += entry.title
                } else {
                    val now = System.currentTimeMillis()
                    if (db.libraryDao().get(manga.id) == null) {
                        repository.setStatus(manga, entry.status!!, notify = false)
                        added++
                    }
                    dao.upsert(
                        MalLinkEntity(manga.id, entry.id, entry.title, entry.chaptersRead, now, syncedStatus = entry.status?.name),
                    )
                }
                delay(REQUEST_SPACING_MS)
            }
            message = buildString {
                append(
                    when {
                        missing.isEmpty() -> "Tu lista de MyAnimeList ya estaba en Shiori."
                        added == 1 -> "1 obra añadida a tu biblioteca."
                        else -> "$added obras añadidas a tu biblioteca."
                    },
                )
                if (notFound.isNotEmpty()) append(" ${notFound.size} no se encontraron en MangaDex.")
            }
            notFound
        } catch (e: Exception) {
            if (e !is CancellationException) message = "No se pudo importar: ${e.message}"
            throw e
        } finally {
            _state.update { it.copy(running = false, progress = null, message = message, notFound = notFound.toList()) }
        }
    }

    /** Al abrir una obra: marca como leídos los capítulos que MyAnimeList dice que ya se leyeron. */
    suspend fun applyProgress(mangaId: String, chapters: List<Chapter>) {
        val link = dao.get(mangaId) ?: return
        if (link.malId == 0 || link.malChaptersRead <= link.appliedRead) return
        val target = link.malChaptersRead
        val done = db.progressDao().completedFor(mangaId).mapTo(HashSet()) { it.chapterId }
        val toMark = chapters.filter { c ->
            val n = c.numberValue ?: return@filter false
            n > 0 && n <= target && c.id !in done
        }
        if (toMark.isNotEmpty()) repository.setChaptersRead(toMark, read = true, notify = false)
        dao.upsert(link.copy(appliedRead = target))
    }

    fun disconnect() {
        synchronized(pending) {
            pushJob?.cancel()
            pending.clear()
        }
        client.logout()
        scope.launch { runCatching { dao.clear() } }
        _state.value = MalSyncState()
    }

    /** Termina la conexión con lo que devuelve MyAnimeList y sincroniza la biblioteca. */
    suspend fun finishLogin(uri: android.net.Uri) {
        client.handleCallback(uri)
        _state.update { it.copy(message = "Conectado como ${client.account.value?.name}.") }
        syncNow()
    }

    // ---- Internos ----

    internal companion object Merge {
        private const val KEY_LAST_SYNC = "last_sync"
        private const val KEY_AUTO = "auto_sync"
        private const val PUSH_DELAY_MS = 4_000L
        private const val REQUEST_SPACING_MS = 350L
        private const val AUTO_SYNC_MS = 6 * 60 * 60 * 1000L
        private const val RETRY_NOT_FOUND_MS = 7 * 24 * 60 * 60 * 1000L

        /** ¿Gana el estado de MyAnimeList? (ver [syncOne]). */
        fun pickRemote(
            link: MalLinkEntity,
            local: ReadingStatus,
            remote: ReadingStatus,
            localUpdatedAt: Long,
            remoteUpdatedAt: Long,
        ): Boolean {
            val synced = ReadingStatus.entries.firstOrNull { it.name == link.syncedStatus }
            val localChanged = synced == null || local != synced || link.dirty
            val remoteChanged = synced == null || remote != synced
            return when {
                !localChanged -> true
                !remoteChanged -> false
                else -> !link.dirty && remoteUpdatedAt > localUpdatedAt
            }
        }
    }

    private fun stale(link: MalLinkEntity) = System.currentTimeMillis() - link.checkedAt > RETRY_NOT_FOUND_MS

    /** Envía a MyAnimeList el estado y los capítulos leídos de una obra de la biblioteca. */
    private suspend fun push(mangaId: String) {
        if (!client.connected) return
        val entry = db.libraryDao().get(mangaId) ?: return
        val link = dao.get(mangaId)?.takeUnless { it.malId == 0 && stale(it) } ?: resolve(entry) ?: return
        if (link.malId == 0) return
        val localRead = localChaptersRead(mangaId)
        val read = maxOf(localRead, link.malChaptersRead)
        val status = ReadingStatus.from(entry.status)
        client.update(link.malId, status, read.takeIf { it > 0 })
        // Lo que viene de Shiori no se "aplica" de vuelta (no rellena capítulos saltados).
        dao.upsert(
            link.copy(malChaptersRead = read, dirty = false, appliedRead = maxOf(link.appliedRead, localRead), syncedStatus = status.name),
        )
    }

    /**
     * Una obra ya vinculada. El estado se decide comparando con el de la última vez que coincidían:
     * si solo cambió un lado, manda ese; si cambiaron los dos, el cambio más reciente. Los capítulos
     * leídos se quedan con el mayor de los dos. Devuelve true si cambió algo en algún lado.
     */
    private suspend fun syncOne(entry: LibraryEntity, link: MalLinkEntity, remote: MalEntry?): Boolean {
        val localStatus = ReadingStatus.from(entry.status)
        val localRead = localChaptersRead(entry.mangaId)
        val remoteRead = remote?.chaptersRead ?: 0
        val useRemote = remote?.status != null && remote.status != localStatus &&
            pickRemote(link, localStatus, remote.status, localUpdatedAt = entry.updatedAt, remoteUpdatedAt = remote.updatedAt)
        val status = if (useRemote) remote!!.status!! else localStatus
        if (useRemote) db.libraryDao().setStatus(listOf(entry.mangaId), status.name, maxOf(entry.updatedAt, remote!!.updatedAt))
        val read = maxOf(localRead, remoteRead)
        val needPush = remote?.status == null || remote.status != status || remoteRead < localRead
        if (needPush) {
            client.update(link.malId, status, read.takeIf { it > 0 })
            delay(REQUEST_SPACING_MS)
        }
        dao.upsert(
            link.copy(
                malChaptersRead = read,
                dirty = false,
                appliedRead = maxOf(link.appliedRead, localRead),
                syncedStatus = status.name,
            ),
        )
        return useRemote || needPush || remoteRead > link.malChaptersRead
    }

    /** Busca la obra en MyAnimeList y guarda el vínculo (malId = 0 si no se encontró). */
    private suspend fun resolve(entry: LibraryEntity): MalLinkEntity? {
        val manga: Manga? = if (ExtIds.isExt(entry.mangaId)) {
            repository.cachedManga(entry.mangaId)
        } else {
            runCatching { repository.manga(entry.mangaId) }.getOrElse { if (it is CancellationException) throw it else null }
        }
        val now = System.currentTimeMillis()
        manga?.malId?.let { id ->
            return MalLinkEntity(entry.mangaId, id, manga.title, 0, now).also { dao.upsert(it) }
        }
        val titles = listOf(entry.title) + manga?.altTitles.orEmpty()
        val names = titles.map(::normalizeTitle).filter { it.isNotEmpty() }.toSet()
        // El título de Shiori y otro en alfabeto latino (p. ej. el inglés si el de Shiori está en español).
        val queries = titles.filter { t -> t.isNotBlank() && t.all { it.code < 0x250 } }.distinct().take(2)
            .ifEmpty { listOf(entry.title) }
        var match: MalEntry? = null
        for (query in queries) {
            val results = runCatching { client.search(query) }
                .getOrElse { if (it is CancellationException) throw it else return null }
            delay(REQUEST_SPACING_MS)
            match = results.firstOrNull { r -> (listOf(r.title) + r.altTitles).any { normalizeTitle(it) in names } }
            if (match != null) break
        }
        val link = MalLinkEntity(entry.mangaId, match?.id ?: 0, match?.title.orEmpty(), 0, now)
        dao.upsert(link)
        return link
    }

    /** La obra de MangaDex que corresponde a una entrada de MyAnimeList. */
    private suspend fun findOnMangaDex(entry: MalEntry): Manga? {
        val names = (listOf(entry.title) + entry.altTitles).map(::normalizeTitle).filter { it.isNotEmpty() }.toSet()
        for (title in (listOfNotNull(entry.altTitles.firstOrNull()) + entry.title).distinct()) {
            val page = repository.search(title, emptySet(), ComicKind.ALL, SortOrder.POPULAR, offset = 0)
            page.items.firstOrNull { it.malId == entry.id }?.let { return it }
            page.items.firstOrNull { m -> (listOf(m.title) + m.altTitles).any { normalizeTitle(it) in names } }
                ?.let { return it }
            delay(REQUEST_SPACING_MS)
        }
        return null
    }

    /** Hasta qué capítulo (entero) se ha leído en Shiori. */
    private suspend fun localChaptersRead(mangaId: String): Int =
        db.progressDao().completedFor(mangaId).mapNotNull { it.chapterNumber?.toDoubleOrNull() }
            .maxOrNull()?.let { floor(it).toInt() } ?: 0
}

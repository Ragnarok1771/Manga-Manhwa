package com.mangamanhwa.app.data.mal

import android.content.Context
import com.mangamanhwa.app.data.Chapter
import com.mangamanhwa.app.data.MdLookup
import com.mangamanhwa.app.data.extensions.SourceInfo
import com.mangamanhwa.app.data.Manga
import com.mangamanhwa.app.data.MangaRepository
import com.mangamanhwa.app.data.ReadingStatus
import com.mangamanhwa.app.data.MalIds
import com.mangamanhwa.app.data.isMangaDexId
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
    private val providers: ReadingProviders = RepositoryProviders(repository),
    /** Pausa entre peticiones a MyAnimeList y MangaDex (para respetar sus límites). */
    private val spacingMs: Long = REQUEST_SPACING_MS,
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
                            delay(spacingMs)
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

    /** Búsqueda que ve el usuario (vincular a mano): sin obras +18 si el filtro está puesto. */
    suspend fun search(query: String): List<MalEntry> =
        client.search(query, nsfw = com.mangamanhwa.app.data.ContentPrefs.adultNow)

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
                // El tipo que dice MyAnimeList corrige el que se adivinó por la fuente (sentido de lectura).
                remote[link.malId]?.originalLanguage?.let { origin ->
                    if (origin != entry.originalLanguage) db.libraryDao().setOrigin(entry.mangaId, origin)
                }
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
     * Trae a la biblioteca TODA la lista de MyAnimeList (menos las novelas, que no son cómics):
     * 1. Las obras que ya estaban en Shiori solo se vinculan (no se les cambia el estado).
     * 2. Las demás entran al momento como obras «Sin fuente» (mal:<número>) con su estado, su
     *    valoración y sus capítulos leídos: nada se pierde aunque no se encuentre dónde leerlas.
     * 3. Después se les busca proveedor (MangaDex o las extensiones), comprobando que es la misma
     *    obra y que tiene capítulos; al encontrarlo se cambia de fuente conservándolo todo.
     */
    suspend fun importList(): ImportResult = lock.withLock {
        if (!client.connected) return@withLock ImportResult()
        _state.update { it.copy(running = true, progress = "Leyendo tu lista de MyAnimeList…", message = null, notFound = emptyList()) }
        var result = ImportResult()
        var message = "No se pudo importar."
        try {
            val list = client.myList().filter { it.status != null }
            // Primero se vinculan las obras de la biblioteca que aún no lo están (para no duplicarlas).
            linkUnlinked()
            val library = db.libraryDao().getAll()
            val inLibrary = library.mapTo(HashSet()) { it.mangaId }
            val links = dao.all().filter { it.malId > 0 && it.mangaId in inLibrary }
            val linked = links.associateBy { it.malId }
            val byTitle = library.filter { e -> !MalIds.isMal(e.mangaId) && links.none { it.mangaId == e.mangaId } }
                .associateByTo(HashMap()) { normalizeTitle(it.title) }
            val novels = mutableListOf<String>()
            var added = 0
            val now = System.currentTimeMillis()
            for (entry in list) {
                if (entry.isNovel) {
                    novels += entry.title
                    continue
                }
                val existing = linked[entry.id]
                if (existing != null) {
                    if (existing.malScore != entry.score) dao.upsert(existing.copy(malScore = entry.score))
                    continue
                }
                // Ya en la biblioteca con el mismo título pero sin vincular: se vincula y se deja como está.
                val same = WorkMatcher.names(listOf(entry.title) + entry.altTitles)
                    .firstNotNullOfOrNull { byTitle[it] }
                if (same != null) {
                    byTitle.values.remove(same)
                    dao.upsert(
                        MalLinkEntity(same.mangaId, entry.id, entry.title, entry.chaptersRead, now, malScore = entry.score),
                    )
                    continue
                }
                val placeholder = Manga(
                    id = MalIds.of(entry.id),
                    title = entry.title,
                    coverUrl = entry.coverUrl,
                    description = "",
                    status = null,
                    year = null,
                    originalLanguage = entry.originalLanguage,
                    genres = entry.genres,
                    authors = entry.authors,
                )
                if (placeholder.id !in inLibrary) {
                    repository.setStatus(placeholder, entry.status!!, notify = false)
                    added++
                }
                dao.upsert(
                    MalLinkEntity(
                        placeholder.id, entry.id, entry.title, entry.chaptersRead, now,
                        syncedStatus = entry.status?.name, malScore = entry.score,
                    ),
                )
            }
            val found = findSourcesFor(list)
            val withoutSource = db.libraryDao().getAll().filter { MalIds.isMal(it.mangaId) }.map { it.title }
            result = ImportResult(added = added, sourced = found, withoutSource = withoutSource, novels = novels)
            message = result.message()
            result
        } catch (e: Exception) {
            if (e !is CancellationException) message = "No se pudo importar: ${e.message}"
            throw e
        } finally {
            _state.update {
                it.copy(
                    running = false,
                    progress = null,
                    message = message,
                    notFound = result.withoutSource + result.novels.map { t -> t + NOVEL_SUFFIX },
                )
            }
        }
    }

    /** "Buscar fuente": vuelve a buscar dónde leer las obras sin fuente o sin capítulos. Sigue aunque se salga. */
    fun findSourcesNow() {
        if (_state.value.running) return
        scope.launch {
            runCatching {
                lock.withLock {
                    if (!client.connected) return@withLock
                    _state.update { it.copy(running = true, progress = "Leyendo tu lista de MyAnimeList…", message = null, notFound = emptyList()) }
                    var message = "No se pudo buscar."
                    var missing = emptyList<String>()
                    try {
                        val found = findSourcesFor(client.myList())
                        missing = db.libraryDao().getAll().filter { MalIds.isMal(it.mangaId) }.map { it.title }
                        message = when {
                            found == 0 && missing.isEmpty() -> "Todas tus obras tienen dónde leerse."
                            found == 0 -> "No se encontró fuente para ninguna obra nueva. Puedes buscarla a mano desde su ficha."
                            else -> "Fuente encontrada para $found ${if (found == 1) "obra" else "obras"}."
                        } + if (missing.isNotEmpty() && found > 0) " ${missing.size} siguen sin fuente." else ""
                    } catch (e: Exception) {
                        if (e !is CancellationException) message = "No se pudo buscar: ${e.message}"
                        throw e
                    } finally {
                        _state.update { it.copy(running = false, progress = null, message = message, notFound = missing) }
                    }
                }
            }
        }
    }

    /** Vincula con MyAnimeList las obras de la biblioteca que aún no se habían buscado. */
    private suspend fun linkUnlinked() {
        val links = dao.all().associateBy { it.mangaId }
        val unlinked = db.libraryDao().getAll().filter { e ->
            links[e.mangaId]?.let { it.malId == 0 && stale(it) } != false
        }
        unlinked.forEachIndexed { index, entry ->
            _state.update { it.copy(progress = "Vinculando tu biblioteca ${index + 1} de ${unlinked.size}…") }
            try {
                resolve(entry)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Busca proveedor para las obras sin fuente y para las de MangaDex que allí no tienen capítulos
     * en español. De una en una (las fuentes, unas pocas a la vez). Devuelve cuántas se resolvieron.
     */
    private suspend fun findSourcesFor(list: List<MalEntry>): Int {
        val byMalId = list.associateBy { it.id }
        val inLibrary = db.libraryDao().getAll().mapTo(HashSet()) { it.mangaId }
        val links = dao.all().filter { it.malId > 0 && it.mangaId in inLibrary }
        val placeholders = links.filter { MalIds.isMal(it.mangaId) }
        val mangaDex = links.filter { isMangaDexId(it.mangaId) }
        val readable = if (mangaDex.isEmpty()) emptyMap() else providers.mangaDexReadable(mangaDex.map { it.mangaId })
        val broken = mangaDex.filter { readable[it.mangaId] == false }
        val todo = (placeholders + broken).filter { byMalId[it.malId]?.isNovel == false }
        if (todo.isEmpty()) return 0
        val pool = SourcePool(providers.extensionSources())
        var found = 0
        todo.forEachIndexed { index, link ->
            val entry = byMalId.getValue(link.malId)
            val step = "${index + 1} de ${todo.size}"
            _state.update { it.copy(progress = "Buscando dónde leer $step: ${entry.title}") }
            val hit = try {
                locate(entry, pool, step, allowMangaDex = MalIds.isMal(link.mangaId))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            // Si esa obra ya está en la biblioteca (vinculada a otra cosa), no se toca: se elige a mano.
            if (hit != null && db.libraryDao().get(hit.manga.id) == null) {
                repository.moveToSource(link.mangaId, hit.manga, notify = false)
                applyProgress(hit.manga.id, hit.chapters)
                found++
            }
            delay(spacingMs)
        }
        return found
    }

    /** Fuentes de las extensiones para buscar; las que fallan dos veces se dejan de usar. */
    private class SourcePool(sources: List<SourceInfo>) {
        val active = sources.toMutableList()
        val failures = HashMap<Long, Int>()
    }

    /** Una obra encontrada, ya comprobada, con sus capítulos. */
    private class Hit(val manga: Manga, val chapters: List<Chapter>)

    /**
     * Dónde leer en español una obra de MyAnimeList: MangaDex si tiene capítulos (y es la misma
     * obra: mismo número de MyAnimeList, o mismo título sin contradecirlo); si no, una extensión.
     */
    private suspend fun locate(entry: MalEntry, pool: SourcePool, step: String, allowMangaDex: Boolean): Hit? {
        if (allowMangaDex) {
            for (candidate in mangaDexCandidates(entry)) {
                val chapters = providers.chapters(candidate)
                if (!chapters.isNullOrEmpty() && plausible(entry, chapters)) return Hit(candidate, chapters)
            }
        }
        val md = mangaDexMatch(entry)
        val hit = findInExtensions(entry, md, pool, step) ?: return null
        return Hit(withOrigin(hit.manga, entry, md), hit.chapters)
    }

    /** Obras de MangaDex (con capítulos en español) que son esta entrada de MyAnimeList. */
    private suspend fun mangaDexCandidates(entry: MalEntry): List<Manga> {
        val names = WorkMatcher.names(listOf(entry.title) + entry.altTitles)
        val out = LinkedHashMap<String, Manga>()
        for (title in (listOfNotNull(entry.altTitles.firstOrNull()) + entry.title).distinct()) {
            val items = try {
                providers.mangaDexSearch(title)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                break
            }
            items.filter { it.malId == entry.id }.forEach { out.putIfAbsent(it.id, it) }
            items.filter { m ->
                m.malId == null && WorkMatcher.sameTitle(m, names) && WorkMatcher.sameAuthors(m.authors, entry.authors)
            }.forEach { out.putIfAbsent(it.id, it) }
            if (out.values.any { it.malId == entry.id }) break
            delay(spacingMs)
        }
        return out.values.sortedByDescending { it.malId == entry.id }.take(2)
    }

    /** La obra en todo MangaDex (aunque no tenga capítulos en español): da sus títulos en español. */
    private suspend fun mangaDexMatch(entry: MalEntry): MdLookup? =
        providers.mangaDexLookup(listOfNotNull(entry.altTitles.firstOrNull(), entry.title).distinct())
            ?.takeIf { it.manga.malId == null || it.manga.malId == entry.id }

    /** El tipo que dice MyAnimeList (Manga/Manhwa/Manhua) es fiable: gana al que adivine la fuente. */
    private fun withOrigin(manga: Manga, entry: MalEntry, md: MdLookup?): Manga =
        manga.copy(originalLanguage = entry.originalLanguage ?: manga.originalLanguage ?: md?.manga?.originalLanguage)

    /**
     * Busca la obra en las extensiones instaladas, con sus títulos en español (de MangaDex), en
     * inglés y el original. Primero en las fuentes que más se usan; en las demás, solo con los dos
     * primeros títulos. Cada candidata con el mismo título se comprueba antes de aceptarla.
     */
    private suspend fun findInExtensions(entry: MalEntry, md: MdLookup?, pool: SourcePool, step: String): Hit? {
        if (pool.active.isEmpty()) return null
        val titles = listOf(entry.title) + entry.altTitles +
            md?.let { listOf(it.manga.title) + it.manga.altTitles + it.spanishTitles }.orEmpty()
        val names = WorkMatcher.names(titles)
        val authors = entry.authors + md?.manga?.authors.orEmpty()
        val queries = (md?.spanishTitles.orEmpty().take(2) + listOfNotNull(entry.altTitles.firstOrNull(), entry.title))
            .filter { it.isNotBlank() }.distinct().take(3)
        val tried = HashSet<String>()
        var checked = 0
        for ((chunkIndex, chunk) in pool.active.toList().chunked(SOURCES_PER_ROUND).withIndex()) {
            val chunkQueries = if (chunkIndex == 0) queries else queries.take(2)
            for (query in chunkQueries) {
                val sources = chunk.filter { it in pool.active }
                if (sources.isEmpty()) break
                _state.update { it.copy(progress = "Buscando dónde leer $step: «$query» en tus extensiones…") }
                val results = providers.searchSources(sources, query)
                results.forEach { (src, items) ->
                    if (items == null) {
                        val count = (pool.failures[src.id] ?: 0) + 1
                        pool.failures[src.id] = count
                        if (count >= 2) pool.active.remove(src)
                    } else {
                        pool.failures.remove(src.id)
                    }
                }
                val candidates = results.flatMap { (_, items) -> items.orEmpty() }
                    .filter { WorkMatcher.sameTitle(it, names) && tried.add(it.id) }
                for (candidate in candidates) {
                    if (checked++ >= MAX_CHECKED) return null
                    verify(candidate, entry, authors)?.let { return it }
                }
            }
        }
        return null
    }

    /** Comprueba una obra de extensión con el mismo título: mismos autores, mismo país y con capítulos. */
    private suspend fun verify(candidate: Manga, entry: MalEntry, authors: List<String>): Hit? {
        val details = providers.details(candidate) ?: candidate
        if (!WorkMatcher.sameAuthors(details.authors, authors)) return null
        if (!sameOrigin(details.originalLanguage, entry.originalLanguage)) return null
        val chapters = providers.chapters(details)
        if (chapters.isNullOrEmpty() || !plausible(entry, chapters)) return null
        return Hit(details, chapters)
    }

    private fun sameOrigin(a: String?, b: String?): Boolean {
        if (a == null || b == null) return true
        fun key(l: String) = if (l.startsWith("zh")) "zh" else l
        return key(a) == key(b)
    }

    /** Una obra terminada de 20 capítulos no puede tener 300: sería otra con el mismo nombre. */
    private fun plausible(entry: MalEntry, chapters: List<Chapter>): Boolean {
        if (entry.numChapters <= 0) return true
        val last = chapters.mapNotNull { it.numberValue }.maxOrNull() ?: return true
        return last <= entry.numChapters * 1.5 + 5
    }

    /**
     * Marca como leídos los capítulos que MyAnimeList dice que ya se leyeron (al abrir la obra o al
     * encontrarle fuente). Si la fuente aún no tiene todos, se marcan los que hay y el resto cuando
     * salgan; los que se desmarquen a mano no se vuelven a marcar solos.
     */
    suspend fun applyProgress(mangaId: String, chapters: List<Chapter>) {
        val link = dao.get(mangaId) ?: return
        if (link.malId == 0 || link.malChaptersRead <= link.appliedRead) return
        val available = chapters.mapNotNull { it.numberValue }.filter { it > 0 }.maxOrNull() ?: return
        val target = link.malChaptersRead
        val done = db.progressDao().completedFor(mangaId).mapTo(HashSet()) { it.chapterId }
        val toMark = chapters.filter { c ->
            val n = c.numberValue ?: return@filter false
            n > link.appliedRead && n <= target && c.id !in done
        }
        if (toMark.isNotEmpty()) repository.setChaptersRead(toMark, read = true, notify = false)
        val applied = minOf(target, floor(available).toInt())
        if (applied > link.appliedRead) dao.upsert(link.copy(appliedRead = applied))
    }

    fun disconnect() {
        synchronized(pending) {
            pushJob?.cancel()
            pending.clear()
        }
        client.logout()
        // Los vínculos se conservan (qué obra es, capítulos leídos y valoración importados): son
        // parte de la biblioteca. Solo se olvida en qué estado coincidían, para comparar de nuevo al reconectar.
        scope.launch { runCatching { dao.forgetSyncState() } }
        _state.value = MalSyncState()
    }

    /** Termina la conexión con lo que devuelve MyAnimeList y sincroniza la biblioteca. */
    suspend fun finishLogin(uri: android.net.Uri) {
        client.handleCallback(uri)
        _state.update { it.copy(message = "Conectado como ${client.account.value?.name}.") }
        syncNow()
    }

    // ---- Internos ----

    companion object Merge {
        /** Marca, en la lista de no importadas, las novelas. */
        const val NOVEL_SUFFIX = " (novela)"

        private const val KEY_LAST_SYNC = "last_sync"
        private const val KEY_AUTO = "auto_sync"
        private const val PUSH_DELAY_MS = 4_000L
        private const val REQUEST_SPACING_MS = 350L
        private const val SOURCES_PER_ROUND = 8
        private const val AUTO_SYNC_MS = 6 * 60 * 60 * 1000L
        private const val RETRY_NOT_FOUND_MS = 7 * 24 * 60 * 60 * 1000L
        /** Candidatas con el mismo título que se comprueban por obra (cada una son 2 peticiones). */
        private const val MAX_CHECKED = 4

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
            delay(spacingMs)
        }
        dao.upsert(
            link.copy(
                malChaptersRead = read,
                dirty = false,
                appliedRead = maxOf(link.appliedRead, localRead),
                syncedStatus = status.name,
                malScore = remote?.score ?: link.malScore,
            ),
        )
        return useRemote || needPush || remoteRead > link.malChaptersRead
    }

    /** Busca la obra en MyAnimeList y guarda el vínculo (malId = 0 si no se encontró). */
    private suspend fun resolve(entry: LibraryEntity): MalLinkEntity? {
        // Obra «Sin fuente» (p. ej. restaurada de una copia): su número de MyAnimeList va en el identificador.
        MalIds.parse(entry.mangaId)?.let { id ->
            return MalLinkEntity(entry.mangaId, id, entry.title, 0, System.currentTimeMillis()).also { dao.upsert(it) }
        }
        val manga: Manga? = if (ExtIds.isExt(entry.mangaId)) {
            repository.cachedManga(entry.mangaId)
        } else {
            runCatching { repository.manga(entry.mangaId) }.getOrElse { if (it is CancellationException) throw it else null }
        }
        val now = System.currentTimeMillis()
        manga?.malId?.let { id ->
            return MalLinkEntity(entry.mangaId, id, manga.title, 0, now).also { dao.upsert(it) }
        }
        var titles = listOf(entry.title) + manga?.altTitles.orEmpty()
        if (ExtIds.isExt(entry.mangaId)) {
            // Las webs en español dan el título en español: MangaDex lo conoce y sabe su número de MyAnimeList.
            repository.extMeta.saved(entry.mangaId)?.malId?.let { id ->
                return MalLinkEntity(entry.mangaId, id, entry.title, 0, now).also { dao.upsert(it) }
            }
            val md = try {
                repository.findOnMangaDexByTitle(titles, maxQueries = 1)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            md?.manga?.malId?.let { id ->
                return MalLinkEntity(entry.mangaId, id, md.manga.title, 0, now).also { dao.upsert(it) }
            }
            if (md != null) titles = listOf(entry.title, md.manga.title) + titles.drop(1) + md.manga.altTitles
        }
        val names = titles.map(::normalizeTitle).filter { it.isNotEmpty() }.toSet()
        // El título de Shiori y otro en alfabeto latino (p. ej. el inglés si el de Shiori está en español).
        val queries = titles.filter { t -> t.isNotBlank() && t.all { it.code < 0x250 } }.distinct().take(2)
            .ifEmpty { listOf(entry.title) }
        var match: MalEntry? = null
        for (query in queries) {
            val results = runCatching { client.search(query) }
                .getOrElse { if (it is CancellationException) throw it else return null }
            delay(spacingMs)
            match = results.firstOrNull { r -> (listOf(r.title) + r.altTitles).any { normalizeTitle(it) in names } }
            if (match != null) break
        }
        val link = MalLinkEntity(entry.mangaId, match?.id ?: 0, match?.title.orEmpty(), 0, now)
        dao.upsert(link)
        return link
    }

    /** Hasta qué capítulo (entero) se ha leído en Shiori. */
    private suspend fun localChaptersRead(mangaId: String): Int =
        db.progressDao().completedFor(mangaId).mapNotNull { it.chapterNumber?.toDoubleOrNull() }
            .maxOrNull()?.let { floor(it).toInt() } ?: 0
}

/** Resultado de importar la lista de MyAnimeList. */
data class ImportResult(
    /** Obras nuevas en la biblioteca. */
    val added: Int = 0,
    /** Obras a las que se encontró dónde leer (nuevas o que no tenían capítulos). */
    val sourced: Int = 0,
    /** Títulos que siguen en la biblioteca sin fuente. */
    val withoutSource: List<String> = emptyList(),
    /** Novelas de la lista (Shiori no las lee: no se importan). */
    val novels: List<String> = emptyList(),
) {
    fun message(): String = buildString {
        append(
            when (added) {
                0 -> "No había obras nuevas en tu lista."
                1 -> "1 obra añadida a tu biblioteca."
                else -> "$added obras añadidas a tu biblioteca."
            },
        )
        if (sourced > 0) append(" Se encontró dónde leer $sourced.")
        if (withoutSource.isNotEmpty()) {
            append(" ${withoutSource.size} ${if (withoutSource.size == 1) "está" else "están"} «Sin fuente»: conservan su estado y progreso, y puedes buscarles fuente más tarde.")
        }
        if (novels.isNotEmpty()) append(" ${novels.size} ${if (novels.size == 1) "novela no se importó" else "novelas no se importaron"}.")
    }
}

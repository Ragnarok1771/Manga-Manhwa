package com.mangamanhwa.app.data.mal

import com.mangamanhwa.app.data.works.ChapterClassifier
import com.mangamanhwa.app.data.works.Coverage
import com.mangamanhwa.app.data.works.CoverageState
import com.mangamanhwa.app.data.works.ProviderCandidate
import com.mangamanhwa.app.data.works.ProviderRanking
import android.content.Context
import com.mangamanhwa.app.data.Chapter
import com.mangamanhwa.app.data.MdLookup
import com.mangamanhwa.app.data.extensions.SourceInfo
import com.mangamanhwa.app.data.Manga
import com.mangamanhwa.app.data.MangaRepository
import com.mangamanhwa.app.data.ReadingStatus
import com.mangamanhwa.app.data.SourcePriority
import com.mangamanhwa.app.data.MalIds
import com.mangamanhwa.app.data.MalOptions
import com.mangamanhwa.app.data.isMangaDexId
import com.mangamanhwa.app.data.extensions.ExtIds
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.data.works.SearchOutcome
import com.mangamanhwa.app.data.works.SourceCheckEntity
import com.mangamanhwa.app.data.works.TitleQueries
import com.mangamanhwa.app.data.works.WorkTitleEntity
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
import kotlinx.coroutines.flow.flatMapLatest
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
    /** Obras con una fuente propuesta que tiene más capítulos (se confirma en su ficha). */
    val suggested: List<String> = emptyList(),
    /** Obras con cambios de Shiori sin enviar a esta cuenta (se envían al volver la conexión). */
    val pending: Int = 0,
    /** Obras cuya entrada de MyAnimeList es dudosa y espera que el usuario la confirme en su ficha. */
    val toConfirm: List<String> = emptyList(),
    /** Últimos errores al enviar (título y motivo), el más reciente primero. */
    val errors: List<String> = emptyList(),
)

/**
 * Sincronización en los dos sentidos entre la biblioteca de Shiori y la lista de MyAnimeList:
 * - Lo que cambia en Shiori (estado, capítulos leídos) se envía a MyAnimeList a los pocos segundos.
 * - Al sincronizar, lo que se cambió más tarde en MyAnimeList pasa a Shiori, y los capítulos
 *   leídos allí se marcan al abrir la ficha de la obra. Los capítulos leídos solo avanzan.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class MalSync(
    context: Context,
    val client: MalClient,
    private val db: AppDatabase,
    private val repository: MangaRepository,
    private val scope: CoroutineScope,
    private val providers: ReadingProviders = RepositoryProviders(repository),
    /** Pausa entre peticiones a MyAnimeList y MangaDex (para respetar sus límites). */
    private val spacingMs: Long = REQUEST_SPACING_MS,
    /** Dónde se busca fuente primero (Ajustes > MyAnimeList). */
    private val priorityOf: suspend () -> SourcePriority = { SourcePriority.MANGADEX_FIRST },
    /** Qué se sincroniza (Ajustes > MyAnimeList). */
    private val optionsOf: suspend () -> MalOptions = { MalOptions() },
    /** Quedaron cambios sin enviar: se programa el envío para cuando vuelva la conexión. */
    private val onPending: suspend () -> Unit = {},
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

    private val works get() = repository.works

    /** Vínculo de la obra [id] (identidad o referencia). */
    fun observeLink(id: String): Flow<MalLinkEntity?> = works.observeWorkId(id).flatMapLatest { workId ->
        workId?.let { dao.observe(it) } ?: kotlinx.coroutines.flow.flowOf(null)
    }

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
                            runCatching { push(id) }.onFailure { e -> failed(id, e) }
                            delay(spacingMs)
                        }
                    }
                    refreshQueue()
                }
            }
        }
    }

    /** No se pudo enviar: queda pendiente (se reintenta al volver la conexión y al sincronizar). */
    private suspend fun failed(mangaId: String, e: Throwable) {
        if (e is CancellationException) throw e
        runCatching { dao.setDirty(mangaId, true) }
        val title = runCatching { db.libraryDao().get(mangaId)?.title }.getOrNull() ?: mangaId
        val why = when (e) {
            is java.net.UnknownHostException, is java.net.ConnectException -> "sin conexión"
            is java.net.SocketTimeoutException -> "MyAnimeList no respondió a tiempo"
            else -> e.message?.take(120) ?: e.javaClass.simpleName
        }
        _state.update { it.copy(errors = (listOf("«$title»: $why") + it.errors).distinct().take(MAX_ERRORS)) }
        runCatching { if (optionsOf().pushOnReconnect) onPending() }
    }

    /**
     * Envía los cambios pendientes de la cuenta conectada (los que fallaron, p. ej. sin internet). Lo usa
     * el envío al volver la conexión. Devuelve cuántos siguen pendientes.
     */
    suspend fun pushPending(): Int {
        if (!client.connected) return 0
        lock.withLock {
            val account = account()
            dao.all().filter { it.dirty && it.malId > 0 && it.account == account }.forEach { link ->
                runCatching { push(link.mangaId) }.onFailure { e ->
                    if (e is CancellationException) throw e
                    runCatching { dao.setDirty(link.mangaId, true) }
                }
                delay(spacingMs)
            }
        }
        return refreshQueue()
    }

    /** Recuenta lo pendiente y lo que espera confirmación (para Ajustes). Devuelve lo pendiente. */
    suspend fun refreshQueue(): Int {
        val links = runCatching { dao.all() }.getOrElse { return 0 }
        val account = client.knownAccountId
        val library = db.libraryDao().getAll().associateBy { it.mangaId }
        val pendingCount = links.count { it.dirty && it.malId > 0 && it.account == account && it.mangaId in library }
        val toConfirm = links.filter { it.malId == 0 && it.proposedMalId > 0 && it.mangaId in library && it.account == account }
            .mapNotNull { library[it.mangaId]?.title }.sorted()
        _state.update { it.copy(pending = pendingCount, toConfirm = toConfirm, errors = if (pendingCount == 0) emptyList() else it.errors) }
        return pendingCount
    }

    /** Envía ya una obra (para las pruebas; la app usa [schedulePush]). */
    internal suspend fun pushNow(mangaId: String) = lock.withLock { push(mangaId) }

    /**
     * Vincula a mano una obra con su entrada de MyAnimeList y le envía su estado. [alias]: texto
     * con el que el usuario la encontró, que se guarda como otro título de la obra (para buscarla).
     */
    suspend fun link(id: String, entry: MalEntry, alias: String? = null) {
        val account = account()
        val workId = works.ensure(id, entry.title)
        // El vínculo anterior (si lo había) se sustituye; lo leído en Shiori se envía a la cuenta (dirty).
        dao.upsert(MalLinkEntity(workId, entry.id, entry.title, entry.chaptersRead, System.currentTimeMillis(), dirty = true, account = account))
        // Elegida a mano: pasa a ser su número de MyAnimeList preferido.
        works.attach(workId, MalIds.of(entry.id), prefer = true)
        val now = System.currentTimeMillis()
        val titles = (listOf(entry.title) + entry.altTitles).filter { it.isNotBlank() }
            .map { WorkTitleEntity(workId, TitleQueries.norm(it), it, WorkTitleEntity.MAL, now) }
        val user = alias?.trim()?.takeIf { isAliasCandidate(it) }
            ?.let { listOf(WorkTitleEntity(workId, TitleQueries.norm(it), it, WorkTitleEntity.USER, now)) }.orEmpty()
        db.workTitleDao().upsertAll((titles + user).filter { it.norm.isNotEmpty() }.distinctBy { it.norm })
        runCatching { lock.withLock { push(workId, add = true) } }.onFailure { e -> failed(workId, e) }
        refreshQueue()
    }

    /**
     * La entrada propuesta para la obra [id] (coincidencia dudosa) es la correcta: se vincula y se
     * añade a la lista, como al vincular a mano.
     */
    suspend fun confirmProposal(id: String): Boolean {
        val workId = works.workIdOf(id) ?: id
        val proposed = dao.get(workId)?.proposedMalId?.takeIf { it > 0 } ?: return false
        val entry = client.byId(proposed) ?: return false
        link(workId, entry)
        return true
    }

    /** No es esa: no se vuelve a proponer la misma (se puede vincular a mano otra). */
    suspend fun rejectProposal(id: String) {
        val workId = works.workIdOf(id) ?: id
        val link = dao.get(workId) ?: return
        if (link.malId == 0 && link.proposedMalId > 0) dao.upsert(link.copy(proposedMalId = -link.proposedMalId, malTitle = ""))
        refreshQueue()
    }

    /**
     * Obras de MyAnimeList para vincular a mano la obra [id]: nunca se vincula sola, el usuario
     * elige (sin obras +18 si el botón +18 está apagado, salvo buscando por número). Entiende:
     * - el número o el enlace de MyAnimeList ("12345", "https://myanimelist.net/manga/12345/…");
     * - el título tal cual, sin lo que va entre paréntesis, sin signos, y lo de dentro del paréntesis;
     * - los alias y otros títulos guardados de la obra;
     * - títulos en español u otros idiomas a través de MangaDex (que sabe muchos títulos en español
     *   y el número de MyAnimeList de la obra), p. ej. «Campo de Batalla Superhumano».
     */
    suspend fun searchCandidates(
        query: String,
        id: String? = null,
        mode: MalSearchMode = MalSearchMode.TITLE,
        knownTitles: List<String> = emptyList(),
    ): List<MalCandidate> {
        val text = query.trim()
        if (text.isEmpty()) return emptyList()
        val nsfw = com.mangamanhwa.app.data.ContentPrefs.adultNow
        // Por su número o su enlace: el usuario sabe cuál es, se muestra aunque sea +18.
        val byNumber = when (mode) {
            MalSearchMode.LINK -> MalRefs.link(text)
                ?: throw IllegalStateException("Eso no es un enlace de MyAnimeList (myanimelist.net/manga/…).")
            MalSearchMode.ID -> MalRefs.number(text) ?: MalRefs.explicitId(text) ?: MalRefs.link(text)
                ?: throw IllegalStateException("Escribe solo el número de la obra en MyAnimeList (por ejemplo 154692).")
            // Por título, un enlace pegado o "id:123" se reconocen solos; un número suelto ("86") es un título.
            MalSearchMode.TITLE -> MalRefs.link(text) ?: MalRefs.explicitId(text)
        }
        if (byNumber != null) {
            return listOfNotNull(client.byId(byNumber)).map { MalCandidate(it, "Por su número en MyAnimeList ($byNumber)") }
        }
        val workId = id?.let { works.workIdOf(it) }
        // Los títulos guardados (alias, de MyAnimeList) y los que da la fuente de la obra: no hace falta MangaDex.
        val saved = (workId?.let { db.workTitleDao().of(it) }.orEmpty().map { it.title } + knownTitles)
            .map { it.trim() }.filter { it.isNotEmpty() }.distinctBy(TitleQueries::norm)
        val wanted = (TitleQueries.variants(text) + saved).map(TitleQueries::norm).filter { it.isNotEmpty() }.toSet()

        val exact = LinkedHashMap<Int, MalCandidate>()
        val others = LinkedHashMap<Int, MalCandidate>()
        fun add(entry: MalEntry, via: String) {
            if (entry.id in exact || entry.id in others) return
            val same = (listOf(entry.title) + entry.altTitles).any { TitleQueries.norm(it) in wanted }
            (if (same) exact else others)[entry.id] = MalCandidate(entry, via)
        }

        // 1) MyAnimeList directamente, con las variantes del texto y los títulos guardados.
        var searches = 0
        // MyAnimeList no busca textos de menos de 3 letras («86»): esos se buscan por MangaDex (paso 2).
        for (q in (TitleQueries.variants(text) + saved).filter { it.trim().length >= 3 }.distinctBy(TitleQueries::simple)) {
            if (searches >= MAX_LINK_SEARCHES) break
            val found = try {
                client.search(q, nsfw)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Sin conexión o sesión caducada: se avisa (salvo si ya hay algo que enseñar).
                if (searches == 0) throw e else break
            }
            searches++
            found.forEach { add(it, if (TitleQueries.simple(q) == TitleQueries.simple(text)) "" else "Buscando «$q»") }
            if (exact.isNotEmpty()) break
            delay(spacingMs)
        }

        // 2) MangaDex: de un título en español (u otro idioma) a su número o título de MyAnimeList.
        if (exact.isEmpty()) {
            for (md in providers.mangaDexTitles(text).take(MAX_LINK_MANGADEX)) {
                val titles = listOf(md.manga.title) + md.manga.altTitles + md.spanishTitles
                val matches = titles.any { TitleQueries.norm(it) in wanted }
                val via = "Vía MangaDex: «${md.manga.title}»" + if (matches) "" else " (título parecido)"
                val malId = md.manga.malId
                if (malId != null) {
                    if (malId in exact || malId in others) continue
                    val entry = try {
                        client.byId(malId, nsfw)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    } ?: continue
                    // MangaDex dice su número: es la misma obra si el título encaja.
                    (if (matches) exact else others)[entry.id] = MalCandidate(entry, via)
                } else if (searches < MAX_LINK_SEARCHES + 1) {
                    searches++
                    val found = try {
                        client.search(md.manga.title, nsfw)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        emptyList()
                    }
                    val names = WorkMatcher.names(titles)
                    found.filter { r -> (listOf(r.title) + r.altTitles).any { normalizeTitle(it) in names } }
                        .forEach { if (it.id !in exact && it.id !in others) others[it.id] = MalCandidate(it, via) }
                }
                delay(spacingMs)
            }
        }
        return exact.values.toList() + others.values.toList()
    }

    /** Un alias que merece guardarse: no es un número ni un enlace, y tiene letras. */
    fun isAliasCandidate(text: String): Boolean =
        text.length >= 3 && MalRefs.link(text) == null && MalRefs.explicitId(text) == null && "://" !in text &&
            TitleQueries.norm(text).length >= 3

    /** Alias y otros títulos guardados de la obra [id]. */
    suspend fun titlesOf(id: String): List<WorkTitleEntity> =
        works.workIdOf(id)?.let { db.workTitleDao().of(it) }.orEmpty()

    /** Guarda un alias escrito por el usuario para la obra [id] (sirve para buscarla en MyAnimeList y en las fuentes). */
    suspend fun addAlias(id: String, title: String, fallbackTitle: String) {
        val alias = title.trim()
        if (!isAliasCandidate(alias)) return
        val workId = works.workIdOf(id) ?: works.ensure(id, fallbackTitle)
        db.workTitleDao().upsert(WorkTitleEntity(workId, TitleQueries.norm(alias), alias, WorkTitleEntity.USER, System.currentTimeMillis()))
    }

    suspend fun removeAlias(id: String, norm: String) {
        val workId = works.workIdOf(id) ?: return
        db.workTitleDao().delete(workId, norm)
    }

    /** Aviso de las obras que no se volvieron a traer porque las quitaste de Shiori (M3 §21). */
    private fun keptOutNote(count: Int): String = when (count) {
        0 -> ""
        1 -> " 1 obra que quitaste de Shiori no se volvió a añadir (sigue en tu lista de MyAnimeList)."
        else -> " $count obras que quitaste de Shiori no se volvieron a añadir (siguen en tu lista de MyAnimeList)."
    }

    /**
     * M3 §21: el vínculo de [workId] si se puede quitar de la lista de la cuenta conectada (vinculada a esa cuenta;
     * si ya no estaba en la lista, quitarla no hace daño). null si no: sin cuenta, sin vínculo o de otra cuenta.
     */
    suspend fun removableLink(workId: String): MalLinkEntity? {
        if (!client.connected) return null
        val link = dao.get(workId)?.takeIf { it.malId > 0 } ?: return null
        return link.takeIf { isOwned(it) }
    }

    /**
     * M3 §21: quita la obra [workId] de tu lista de MyAnimeList (solo cuando lo pides, con confirmación). Nada
     * cambia en Shiori. Si MyAnimeList no lo confirma (sin conexión, sesión caducada, error), devuelve el error y
     * no se marca nada como quitado; se puede reintentar sin riesgo. Al quitarla, la sincronización ya no la
     * vuelve a añadir sola.
     */
    suspend fun removeFromList(workId: String): Result<Unit> = lock.withLock {
        val link = removableLink(workId) ?: return@withLock Result.failure(java.io.IOException("Esta obra no está vinculada a tu cuenta de MyAnimeList."))
        runCatching { client.removeFromList(link.malId) }.fold(
            onSuccess = {
                dao.upsert(link.copy(syncedStatus = null, dirty = false, offList = true))
                runCatching { refreshQueue() }
                Result.success(Unit)
            },
            onFailure = { e -> if (e is CancellationException) throw e else Result.failure(e) },
        )
    }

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

    fun clearNotFound() = _state.update { it.copy(notFound = emptyList(), suggested = emptyList()) }

    /** Obras de la biblioteca con una fuente con más capítulos propuesta (títulos). */
    private suspend fun suggestedTitles(): List<String> {
        val library = db.libraryDao().getAll().associateBy { it.mangaId }
        return db.sourceCheckDao().all().filter { it.outcome == SearchOutcome.SUGGESTED && it.candidate != null }
            .mapNotNull { library[it.workId]?.title }.sorted()
    }

    /**
     * Sincroniza toda la biblioteca. Las obras sin vincular se buscan en MyAnimeList (primero por el
     * número que da MangaDex, luego por título); las que no se encuentran se vuelven a probar en una semana.
     */
    suspend fun syncAll(): Int = lock.withLock {
        if (!client.connected) return@withLock 0
        _state.update { it.copy(running = true, progress = "Leyendo tu lista de MyAnimeList…", message = null) }
        var message = "No se pudo sincronizar."
        try {
            val account = account()
            val options = optionsOf()
            val remote = client.myList().associateBy { it.id }
            val library = db.libraryDao().getAll()
            val links = dao.all().associateBy { it.mangaId }
            var synced = 0
            var foreign = 0
            library.forEachIndexed { index, entry ->
                _state.update { it.copy(progress = "Sincronizando ${index + 1} de ${library.size}…") }
                val existing = links[entry.mangaId]
                // Seguimiento de otra cuenta (o de antes de guardarse la cuenta): no se envía ni se mezcla.
                if (existing != null && existing.account != account && existing.malId > 0) {
                    foreign++
                    return@forEachIndexed
                }
                // Un «no encontrado» de otra cuenta no guarda nada de ella: se vuelve a buscar para esta.
                val link = existing?.takeUnless { it.malId == 0 && (it.account != account || stale(it)) }
                    ?: resolve(entry, account)
                    ?: return@forEachIndexed
                if (link.malId == 0) return@forEachIndexed
                // El tipo que dice MyAnimeList corrige el que se adivinó por la fuente (sentido de lectura).
                remote[link.malId]?.originalLanguage?.let { origin ->
                    if (origin != entry.originalLanguage) db.libraryDao().setOrigin(entry.mangaId, origin)
                }
                // Una obra que falla (p. ej. MyAnimeList la quitó) no detiene las demás.
                runCatching { if (syncOne(entry, link, remote[link.malId], options)) synced++ }
                    .onFailure { if (it is CancellationException) throw it else dao.setDirty(entry.mangaId, true) }
            }
            val now = System.currentTimeMillis()
            prefs.edit().putLong(KEY_LAST_SYNC, now).apply()
            _state.update { it.copy(lastSync = now) }
            message = when (synced) {
                0 -> "Todo estaba al día."
                1 -> "1 obra sincronizada."
                else -> "$synced obras sincronizadas."
            } + foreignNote(foreign)
            synced
        } catch (e: Exception) {
            if (e !is CancellationException) message = "No se pudo sincronizar: ${e.message}"
            throw e
        } finally {
            _state.update { it.copy(running = false, progress = null, message = message) }
            runCatching { refreshQueue() }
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
            val account = account()
            val list = client.myList().filter { it.status != null }
            // Primero se vinculan las obras de la biblioteca que aún no lo están (para no duplicarlas).
            linkUnlinked(account)
            val library = db.libraryDao().getAll()
            val inLibrary = library.mapTo(HashSet()) { it.mangaId }
            val allLinks = dao.all().associateBy { it.mangaId }
            // Las obras con seguimiento de otra cuenta no se tocan (se pasan a esta solo si el usuario lo pide).
            val foreignIds = allLinks.values.filter { it.malId > 0 && it.account != account }.mapTo(HashSet()) { it.mangaId }
            val linkedIds = allLinks.values.filter { it.malId > 0 }.mapTo(HashSet()) { it.mangaId }
            // Obras de MyAnimeList que ya están en la biblioteca con seguimiento de otra cuenta.
            val foreignMalIds = allLinks.values.filter { it.malId > 0 && it.mangaId in inLibrary && it.account != account }
                .mapTo(HashSet()) { it.malId }
            // Obras de MyAnimeList que quitaste de Shiori a propósito (M3 §21): no se vuelven a traer.
            val keptOutMalIds = allLinks.values.filter { it.keptOut && it.malId > 0 && it.mangaId !in inLibrary }
                .mapTo(HashSet()) { it.malId }
            val links = allLinks.values.filter { it.malId > 0 && it.mangaId in inLibrary && it.account == account }
            val linked = links.associateBy { it.malId }
            val byTitle = library.filter { e -> e.sourceId != null && e.mangaId !in linkedIds }
                .associateByTo(HashMap()) { normalizeTitle(it.title) }
            var foreign = 0
            var keptOut = 0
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
                if (entry.id in foreignMalIds) {
                    foreign++
                    continue
                }
                if (entry.id in keptOutMalIds) {
                    keptOut++
                    continue
                }
                // Ya en la biblioteca con el mismo título pero sin vincular: se vincula y se deja como está.
                val same = WorkMatcher.names(listOf(entry.title) + entry.altTitles)
                    .firstNotNullOfOrNull { byTitle[it] }
                if (same != null) {
                    byTitle.values.remove(same)
                    dao.upsert(
                        MalLinkEntity(same.mangaId, entry.id, entry.title, entry.chaptersRead, now, malScore = entry.score, account = account),
                    )
                    works.attach(same.mangaId, MalIds.of(entry.id))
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
                // Si la obra ya existe en Shiori (por su número de MyAnimeList), es esa: no se duplica.
                // Si se había quitado de la biblioteca, vuelve con su fuente y su progreso.
                val known = works.workIdOf(placeholder.id)
                if (known != null && known in foreignIds) {
                    foreign++
                    continue
                }
                // La quitaste de Shiori a propósito (M3 §21): no se vuelve a traer; sigue en tu lista de MyAnimeList.
                if (known != null && known !in inLibrary && allLinks[known]?.keptOut == true) {
                    keptOut++
                    continue
                }
                val workId = if (known == null || known !in inLibrary) {
                    added++
                    repository.setStatus(placeholder, entry.status!!, notify = false)
                } else {
                    known
                }
                dao.upsert(
                    MalLinkEntity(
                        workId, entry.id, entry.title, entry.chaptersRead, now,
                        syncedStatus = entry.status?.name, malScore = entry.score, account = account,
                    ),
                )
            }
            val found = findSourcesFor(list, account)
            val withoutSource = db.libraryDao().getAll().filter { it.sourceId == null }.map { it.title }
            result = ImportResult(added = added, sourced = found, withoutSource = withoutSource, novels = novels)
            message = result.message() + foreignNote(foreign) + keptOutNote(keptOut)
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
                    var suggested = emptyList<String>()
                    try {
                        val found = findSourcesFor(client.myList(), account())
                        missing = db.libraryDao().getAll().filter { it.sourceId == null }.map { it.title }
                        suggested = suggestedTitles()
                        message = when {
                            found == 0 && missing.isEmpty() -> "Todas tus obras tienen dónde leerse."
                            found == 0 -> "No se encontró fuente para ninguna obra nueva. Puedes buscarla a mano desde su ficha."
                            else -> "Fuente encontrada para $found ${if (found == 1) "obra" else "obras"}."
                        } + (if (missing.isNotEmpty() && found > 0) " ${missing.size} siguen sin fuente." else "") +
                            if (suggested.isNotEmpty()) {
                                " ${suggested.size} ${if (suggested.size == 1) "tiene" else "tienen"} otra fuente con más capítulos: confírmalo en su ficha."
                            } else {
                                ""
                            }
                    } catch (e: Exception) {
                        if (e !is CancellationException) message = "No se pudo buscar: ${e.message}"
                        throw e
                    } finally {
                        _state.update { it.copy(running = false, progress = null, message = message, notFound = missing, suggested = suggested) }
                    }
                }
            }
        }
    }

    /** Vincula con MyAnimeList las obras de la biblioteca que aún no se habían buscado. */
    private suspend fun linkUnlinked(account: Int) {
        val links = dao.all().associateBy { it.mangaId }
        val unlinked = db.libraryDao().getAll().filter { e ->
            links[e.mangaId]?.let { it.malId == 0 && (it.account != account || stale(it)) } != false
        }
        unlinked.forEachIndexed { index, entry ->
            _state.update { it.copy(progress = "Vinculando tu biblioteca ${index + 1} de ${unlinked.size}…") }
            try {
                resolve(entry, account)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Busca proveedor, una obra cada vez (las fuentes, unas pocas a la vez), para:
     * - las obras sin fuente y las de MangaDex que allí no tienen capítulos en español: se les asigna
     *   la fuente encontrada (comprobada: mismo número de MyAnimeList, o mismo título sin contradecir
     *   autores ni país), mejor si llega hasta donde va el usuario;
     * - las que tienen fuente pero no llegan a donde va el usuario (p. ej. 8 capítulos y vas por el
     *   100): si otra fuente comprobada tiene más, se propone en su ficha; nunca se cambia sola.
     * Solo se llama al pulsar "Importar" o "Buscar fuente": siempre busca de nuevo (el resultado se
     * guarda para enseñarlo en la ficha). Devuelve a cuántas se les asignó fuente.
     */
    private suspend fun findSourcesFor(list: List<MalEntry>, account: Int): Int {
        val byMalId = list.associateBy { it.id }
        val library = db.libraryDao().getAll().associateBy { it.mangaId }
        val links = dao.all().filter { it.malId > 0 && it.mangaId in library && it.account == account }
        fun sourceOf(link: MalLinkEntity) = library[link.mangaId]?.sourceId
        val placeholders = links.filter { sourceOf(it) == null }
        val mangaDex = links.filter { sourceOf(it)?.let(::isMangaDexId) == true }
        val readable = if (mangaDex.isEmpty()) emptyMap() else providers.mangaDexReadable(mangaDex.mapNotNull { sourceOf(it) })
        val broken = mangaDex.filter { readable[sourceOf(it)] == false }.mapTo(HashSet()) { it.mangaId }
        // Hasta dónde va el usuario: lo leído en MyAnimeList o en Shiori (lo que sea más).
        val progress = links.associate { link ->
            link.mangaId to maxOf(byMalId[link.malId]?.chaptersRead?.toDouble() ?: 0.0, repository.readUpTo(link.mangaId))
        }
        val short = links.filter { link ->
            val entry = library.getValue(link.mangaId)
            entry.sourceId != null && link.mangaId !in broken && entry.lastCheckedAt > 0 &&
                (entry.latestChapter ?: 0.0) < progress.getValue(link.mangaId)
        }
        val todo = (placeholders + links.filter { it.mangaId in broken } + short).distinctBy { it.mangaId }
            .filter { byMalId[it.malId]?.isNovel == false }
        if (todo.isEmpty()) return 0
        val priority = priorityOf()
        val pool = SourcePool(providers.extensionSources())
        var found = 0
        todo.forEachIndexed { index, link ->
            val entry = byMalId.getValue(link.malId)
            val current = library.getValue(link.mangaId)
            val active = current.sourceId
            // Tiene una fuente que se puede leer, aunque se quede corta: solo se propone otra.
            val replacing = active != null && link.mangaId !in broken
            val step = "${index + 1} de ${todo.size}"
            _state.update { it.copy(progress = "Buscando dónde leer $step: ${entry.title}") }
            val search = try {
                locate(
                    entry, pool, step, priority,
                    allowMangaDex = active == null || !isMangaDexId(active),
                    progress = progress.getValue(link.mangaId),
                    exclude = active,
                    // Ya tiene fuente (solo se queda corta): se compara de verdad para proponer la mejor.
                    mode = if (replacing) LocateMode.COMPARE else LocateMode.QUICK,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            val hit = search?.hit
            val tried = search?.tried ?: 0
            when {
                hit == null -> record(link.mangaId, if (replacing) SearchOutcome.NO_BETTER else SearchOutcome.NOT_FOUND, tried)
                replacing -> if (hit.last > (current.latestChapter ?: 0.0)) {
                    record(link.mangaId, SearchOutcome.SUGGESTED, tried, hit)
                } else {
                    record(link.mangaId, SearchOutcome.NO_BETTER, tried)
                }
                // Si esa obra ya es otra de la biblioteca, no se toca: se propone (moveToSource no las une).
                repository.moveToSource(link.mangaId, hit.manga, notify = false) -> {
                    applyProgress(link.mangaId, hit.chapters)
                    record(link.mangaId, SearchOutcome.FOUND, tried)
                    found++
                }
                else -> record(link.mangaId, SearchOutcome.NOT_FOUND, tried)
            }
            delay(spacingMs)
        }
        return found
    }

    /** Apunta el resultado de buscar fuente para la obra (lo que se ve en su ficha). */
    private suspend fun record(workId: String, outcome: String, tried: Int, hit: Hit? = null) {
        val dao = db.sourceCheckDao()
        val previous = dao.get(workId)
        dao.upsert(
            SourceCheckEntity(
                workId = workId,
                outcome = outcome,
                candidate = hit?.manga?.let(SourceCheckEntity::encode),
                candidateLast = hit?.last,
                sourcesTried = tried,
                checkedAt = System.currentTimeMillis(),
                updateFailedAt = previous?.updateFailedAt,
            ),
        )
    }

    /** Fuentes de las extensiones para buscar; las que fallan dos veces se dejan de usar. */
    private class SourcePool(sources: List<SourceInfo>) {
        val active = sources.toMutableList()
        val failures = HashMap<Long, Int>()
    }

    /** Una obra encontrada, ya comprobada, con sus capítulos. */
    private class Hit(val manga: Manga, val chapters: List<Chapter>) {
        /** Lo que tiene de la historia (sin avisos ni repetidos; otra traducción no cuenta dos veces). */
        val coverage: Coverage = Coverage.of(chapters)

        /** Último capítulo de la historia en español. */
        val last: Double = coverage.last ?: 0.0

        /** Mejor que [other] según las reglas de [ProviderRanking] (no solo por el número más alto). */
        fun betterThan(other: Hit, progress: Double): Boolean {
            val next = progress.takeIf { it > 0 }?.let { floor(it) + 1 }
            val cmp = ProviderRanking.comparator(next, active = other.manga.id)
            return cmp.compare(candidate(), other.candidate()) < 0
        }

        private fun candidate() = ProviderCandidate(manga.id, CoverageState.Counted(coverage, 0))

        /** Basta para seguir leyendo: llega hasta donde va el usuario (y, si lo tiene, su siguiente entero). */
        fun sufficient(progress: Double): Boolean {
            if (last < progress) return false
            val next = floor(progress) + 1
            return !coverage.has(next) || coverage.hasComplete(next)
        }
    }

    /** La mejor obra encontrada (o ninguna), en cuántos proveedores se buscó y cuántas obras se comprobaron. */
    private class Search(val hit: Hit?, val tried: Int, val checked: Int = 0)

    /**
     * Auditoría v1.0.62 §8: dos búsquedas distintas.
     * [QUICK]: encontrar pronto una fuente suficiente (que llegue hasta donde va el usuario) para una obra
     * sin fuente o con la fuente rota; se para en la primera que basta.
     * [COMPARE]: proponer una fuente mejor que la actual; se comprueban todas las candidatas permitidas
     * (hasta [MAX_CHECKED]) y gana la mejor según [ProviderRanking], no la del número más alto.
     */
    internal enum class LocateMode { QUICK, COMPARE }

    /**
     * Dónde leer en español una obra de MyAnimeList, por orden de [priority]: MangaDex (si tiene
     * capítulos y es la misma obra: mismo número de MyAnimeList, o mismo título sin contradecirlo) y
     * las extensiones. Si lo primero que aparece no llega a [progress] (hasta dónde va el usuario),
     * se sigue buscando y se queda la que más capítulos tenga. [exclude]: su fuente actual.
     */
    private suspend fun locate(
        entry: MalEntry,
        pool: SourcePool,
        step: String,
        priority: SourcePriority,
        allowMangaDex: Boolean,
        progress: Double = 0.0,
        exclude: String? = null,
        mode: LocateMode = LocateMode.QUICK,
    ): Search {
        var best: Hit? = null
        var tried = 0
        var checked = 0
        fun consider(hit: Hit) {
            if (hit.manga.id != exclude && (best == null || hit.betterThan(best!!, progress))) best = hit
        }
        // Comparando no se para en la primera que basta: se miran todas las permitidas.
        fun enough() = mode == LocateMode.QUICK && best?.let { it.sufficient(progress) } == true
        suspend fun fromMangaDex() {
            tried++
            for (candidate in mangaDexCandidates(entry)) {
                if (candidate.id == exclude) continue
                checked++
                val chapters = providers.chapters(candidate)
                if (!chapters.isNullOrEmpty() && plausible(entry, chapters)) consider(Hit(candidate, chapters))
                if (enough()) return
            }
        }
        suspend fun fromExtensions() {
            val md = mangaDexMatch(entry)
            val found = findInExtensions(entry, md, pool, step, progress, exclude, mode)
            tried += found.tried
            checked += found.checked
            found.hit?.let { consider(Hit(withOrigin(it.manga, entry, md), it.chapters)) }
        }
        val mangaDex = allowMangaDex && priority != SourcePriority.EXTENSIONS_ONLY
        if (priority == SourcePriority.EXTENSIONS_FIRST) {
            fromExtensions()
            if (!enough() && mangaDex) fromMangaDex()
        } else {
            if (mangaDex) fromMangaDex()
            if (!enough()) fromExtensions()
        }
        return Search(best, tried, checked)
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
     * inglés, el original y los alias guardados. Primero en las fuentes que más se usan; en las
     * demás, solo con los dos primeros títulos. Cada candidata con el mismo título se comprueba
     * antes de aceptarla; si no llega a [progress], se sigue buscando una que llegue.
     */
    private suspend fun findInExtensions(
        entry: MalEntry,
        md: MdLookup?,
        pool: SourcePool,
        step: String,
        progress: Double = 0.0,
        exclude: String? = null,
        mode: LocateMode = LocateMode.QUICK,
    ): Search {
        if (pool.active.isEmpty()) return Search(null, 0)
        val titles = listOf(entry.title) + entry.altTitles +
            md?.let { listOf(it.manga.title) + it.manga.altTitles + it.spanishTitles }.orEmpty()
        val names = WorkMatcher.names(titles)
        val authors = entry.authors + md?.manga?.authors.orEmpty()
        val queries = TitleQueries.plan(md?.spanishTitles.orEmpty().take(2) + listOfNotNull(entry.altTitles.firstOrNull(), entry.title), max = 3)
        val tried = HashSet<String>()
        val asked = HashSet<Long>()
        var best: Hit? = null
        var checked = 0
        for ((chunkIndex, chunk) in pool.active.toList().chunked(SOURCES_PER_ROUND).withIndex()) {
            val chunkQueries = if (chunkIndex == 0) queries else queries.take(2)
            for (query in chunkQueries) {
                val sources = chunk.filter { it in pool.active }
                if (sources.isEmpty()) break
                _state.update {
                    it.copy(
                        progress = "Buscando dónde leer $step: «$query» en tus extensiones " +
                            "(${if (mode == LocateMode.COMPARE) "comparando" else "la primera que baste"}; como mucho ${queries.size} títulos y $MAX_CHECKED obras)…",
                    )
                }
                sources.forEach { asked += it.id }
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
                    .filter { it.id != exclude && WorkMatcher.sameTitle(it, names) && tried.add(it.id) }
                for (candidate in candidates) {
                    if (checked >= MAX_CHECKED) return Search(best, asked.size, checked)
                    checked++
                    val hit = verify(candidate, entry, authors) ?: continue
                    // La mejor según las reglas del comparador (tener el siguiente, edición, capítulos
                    // distintos, último, huecos, partes…), no la del número más alto.
                    if (best == null || hit.betterThan(best, progress)) best = hit
                    if (mode == LocateMode.QUICK && hit.sufficient(progress)) return Search(best, asked.size, checked)
                }
            }
        }
        return Search(best, asked.size, checked)
    }

    /** Comprueba una obra de extensión con el mismo título: mismos autores, mismo país y con capítulos. */
    private suspend fun verify(candidate: Manga, entry: MalEntry, authors: List<String>): Hit? {
        val details = providers.details(candidate) ?: candidate
        // Auditoría v1.0.62 (P0): una novela o un cómic occidental no es fuente de esta obra, aunque
        // tenga el mismo título y más capítulos (la novela de un manhwa suele tener más).
        if (!entry.isNovel && com.mangamanhwa.app.data.works.Editions.isNovel(details.title)) return null
        if (com.mangamanhwa.app.data.FormatClassifier.classify(null, details.genres) == com.mangamanhwa.app.data.WorkFormat.INCOMPATIBLE) return null
        if (!WorkMatcher.sameAuthors(details.authors, authors)) return null
        if (!sameOrigin(details.originalLanguage, entry.originalLanguage)) return null
        val chapters = providers.chapters(details)
        if (chapters.isNullOrEmpty() || !plausible(entry, chapters)) return null
        // Capítulos de novela (texto) en la lista: la novela o un catálogo mixto, no la fuente del cómic
        // (auditoría v1.0.74 §2). Sin pruebas se descarta: mejor buscar otra.
        if (!entry.isNovel && com.mangamanhwa.app.data.works.Coverage.of(chapters).textChapters > 0) return null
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
        val last = ChapterClassifier.narrativeNumbers(chapters).maxOrNull() ?: return true
        return last <= entry.numChapters * 1.5 + 5
    }

    /**
     * Marca como leídos los capítulos que MyAnimeList dice que ya se leyeron (al abrir la obra o al
     * encontrarle fuente). Si la fuente aún no tiene todos, se marcan los que hay y el resto cuando
     * salgan; los que se desmarquen a mano no se vuelven a marcar solos.
     */
    suspend fun applyProgress(id: String, chapters: List<Chapter>) {
        val mangaId = works.workIdOf(id) ?: return
        val link = dao.get(mangaId) ?: return
        if (!isOwned(link) || link.malId == 0 || link.malChaptersRead <= link.appliedRead) return
        // «Traer cambios de MyAnimeList» apagado: lo leído allí no se marca en Shiori.
        if (!optionsOf().importRemote) return
        // Solo en su fuente activa (lo aplicado se apunta una vez, para esa fuente).
        val active = db.libraryDao().get(mangaId)?.sourceId ?: return
        if (chapters.any { it.mangaId != active }) return
        val available = ChapterClassifier.narrativeNumbers(chapters).filter { it > 0 }.maxOrNull() ?: return
        val target = link.malChaptersRead
        val done = db.progressDao().completedFor(mangaId).mapTo(HashSet()) { it.chapterId }
        // Los avisos y anuncios no se marcan: no son capítulos de la historia.
        val toMark = chapters.filter { c ->
            if (ChapterClassifier.isExcluded(c)) return@filter false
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

    // ---- Cuentas ----

    /**
     * La cuenta conectada. Si la sesión venía de una versión que no guardaba la cuenta, sus vínculos
     * sin cuenta pasan a ella (se crearon con esa misma sesión). En una conexión nueva no.
     */
    private suspend fun account(): Int {
        val id = client.accountId()
        if (client.isLegacySession) {
            dao.adoptUnowned(id)
            client.markLegacyAdopted()
        }
        return id
    }

    /** El vínculo es de la cuenta conectada (sin pedir nada a MyAnimeList). */
    private fun isOwned(link: MalLinkEntity): Boolean {
        val id = client.knownAccountId
        return if (id != null) link.account == id else client.isLegacySession && link.account == null
    }

    private fun foreignNote(count: Int): String = when (count) {
        0 -> ""
        1 -> " 1 obra tiene seguimiento de otra cuenta y no se tocó (ver «Revisar vínculos»)."
        else -> " $count obras tienen seguimiento de otra cuenta y no se tocaron (ver «Revisar vínculos»)."
    }

    /**
     * Pasa a la cuenta conectada el seguimiento de otra cuenta (o sin cuenta). Solo a petición del
     * usuario, con confirmación. Después se sincroniza: gana lo de Shiori y los capítulos leídos nunca bajan.
     */
    fun transferToThisAccount() {
        if (_state.value.running) return
        scope.launch {
            runCatching {
                val moved = lock.withLock { dao.transferTo(account()) }
                _state.update { it.copy(message = "$moved ${if (moved == 1) "vínculo pasado" else "vínculos pasados"} a esta cuenta. Sincronizando…") }
                syncAll()
            }.onFailure { e ->
                if (e !is CancellationException) _state.update { it.copy(message = "No se pudo pasar: ${e.message}") }
            }
        }
    }

    /** Informe de los vínculos guardados (solo lectura: no cambia ni borra nada). */
    suspend fun review(): LinkReview {
        val links = dao.all()
        val library = db.libraryDao().getAll().associateBy { it.mangaId }
        val found = links.filter { it.malId > 0 }
        val inLibrary = found.filter { it.mangaId in library }
        val current = client.knownAccountId
        // Obras quitadas: se clasifican sin tocar nada (no se borra ni se une ningún registro).
        val retired = found.filter { it.mangaId !in library }
        val libraryMal = inLibrary.mapTo(HashSet()) { it.malId }
        val libraryTitles = library.values.mapTo(HashSet()) { normalizeTitle(it.title) } +
            inLibrary.map { normalizeTitle(it.malTitle) }
        fun sameTitle(link: MalLinkEntity) = normalizeTitle(link.malTitle) in libraryTitles
        fun titleOf(link: MalLinkEntity) = link.malTitle.ifBlank { link.mangaId }
        return LinkReview(
            total = links.size,
            notFound = links.size - found.size,
            inLibrary = inLibrary.size,
            withoutSource = inLibrary.count { library[it.mangaId]?.sourceId == null },
            libraryWithoutLink = library.keys.count { id -> links.none { it.mangaId == id } },
            orphans = retired.filter { it.malId !in libraryMal && !sameTitle(it) }.map(::titleOf).sorted(),
            orphansSameMal = retired.filter { it.malId in libraryMal }.map(::titleOf).sorted(),
            orphansSameTitle = retired.filter { it.malId !in libraryMal && sameTitle(it) }.map(::titleOf).sorted(),
            duplicates = inLibrary.groupBy { it.malId }.values.filter { it.size > 1 }
                .map { group -> group.first().malTitle to group.map { library.getValue(it.mangaId).title } },
            thisAccount = found.count { current != null && it.account == current },
            otherAccount = found.count { it.account != null && it.account != current },
            noAccount = found.count { it.account == null },
            foreignInLibrary = inLibrary.count { it.account != current },
            storage = client.storageReport(),
        )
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
        /** Búsquedas de texto en MyAnimeList al vincular a mano (más una por título de MangaDex). */
        private const val MAX_LINK_SEARCHES = 3
        private const val MAX_LINK_MANGADEX = 3
        private const val MAX_ERRORS = 5

        /**
         * Busca entre [results] la obra con alguno de los títulos [names] (normalizados). Es segura si
         * hay una sola (sin contar novelas) y su tipo no contradice el país de origen [origin]; si hay
         * varias, o su tipo no cuadra, es dudosa: se propone sin vincular.
         */
        fun titleMatch(results: List<MalEntry>, names: Set<String>, origin: String?): TitleMatch {
            val same = results.filter { r -> !r.isNovel && (listOf(r.title) + r.altTitles).any { normalizeTitle(it) in names } }
                .distinctBy { it.id }
            val first = same.firstOrNull() ?: return TitleMatch.None
            val kindFits = origin == null || first.originalLanguage == null || sameOriginKey(origin) == sameOriginKey(first.originalLanguage!!)
            return if (same.size == 1 && kindFits) TitleMatch.Sure(first) else TitleMatch.Doubtful(first)
        }

        private fun sameOriginKey(lang: String) = if (lang.startsWith("zh")) "zh" else lang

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

    /**
     * Envía a MyAnimeList el estado y los capítulos leídos de una obra de la biblioteca, según
     * [MalOptions]. Solo se envía lo que cambió desde la última vez (repetirlo no hace nada). Una obra
     * que aún no está en la lista solo se añade con [MalOptions.autoAdd] o si el usuario la vinculó a
     * mano ([add]); al añadirla se envía su estado, que es lo que la crea en la lista.
     */
    private suspend fun push(mangaId: String, add: Boolean = false) {
        if (!client.connected) return
        val entry = db.libraryDao().get(mangaId) ?: return
        val account = account()
        val options = optionsOf()
        val existing = dao.get(mangaId)
        // Seguimiento de otra cuenta: no se envía a esta.
        if (existing != null && existing.account != account && existing.malId > 0) return
        val link = existing?.takeUnless { it.malId == 0 && (it.account != account || stale(it)) } ?: resolve(entry, account) ?: return
        if (link.malId == 0) return
        // Sin estado sincronizado no se sabe si está en la lista: se trata como nueva.
        val onList = link.syncedStatus != null
        if (!onList && !options.autoAdd && !add) return
        // La quitaste tú de la lista desde Shiori: no se vuelve a añadir sola (M3 §21).
        if (!onList && link.offList && !add) return
        val localRead = localChaptersRead(mangaId)
        val read = maxOf(localRead, link.malChaptersRead)
        val status = ReadingStatus.from(entry.status)
        val sendStatus = !onList || (options.statuses && (link.dirty || status.name != link.syncedStatus))
        val sendRead = options.chapters && read > 0 && (!onList || link.dirty || read > link.malChaptersRead)
        if (sendStatus || sendRead) client.update(link.malId, status.takeIf { sendStatus }, read.takeIf { sendRead })
        // Lo que viene de Shiori no se "aplica" de vuelta (no rellena capítulos saltados).
        dao.upsert(
            link.copy(
                malChaptersRead = if (sendRead) read else link.malChaptersRead,
                dirty = false,
                appliedRead = maxOf(link.appliedRead, localRead),
                syncedStatus = if (sendStatus) status.name else link.syncedStatus,
            ),
        )
    }

    /**
     * Una obra ya vinculada. El estado se decide comparando con el de la última vez que coincidían:
     * si solo cambió un lado, manda ese; si cambiaron los dos, el cambio más reciente. Los capítulos
     * leídos se quedan con el mayor de los dos. Devuelve true si cambió algo en algún lado.
     */
    private suspend fun syncOne(entry: LibraryEntity, stored: MalLinkEntity, remote: MalEntry?, options: MalOptions = MalOptions()): Boolean {
        // Volvió a tu lista (la añadiste en MyAnimeList): se olvida que la habías quitado desde Shiori (y lo que
        // se guarde después parte de ahí, para no volver a escribir la marca vieja).
        val link = if (remote != null && stored.offList) stored.copy(offList = false).also { dao.upsert(it) } else stored
        // No está en la lista de MyAnimeList: solo se añade si se pidió (nunca se borra nada allí), y nunca si la
        // quitaste tú de la lista desde Shiori (M3 §21).
        if (remote == null && (!options.autoAdd || link.offList)) {
            if (link.syncedStatus != null || link.dirty) dao.upsert(link.copy(syncedStatus = null, dirty = false))
            return false
        }
        val localStatus = ReadingStatus.from(entry.status)
        val localRead = localChaptersRead(entry.mangaId)
        val remoteRead = remote?.chaptersRead ?: 0
        val useRemote = options.importRemote && options.statuses &&
            remote?.status != null && remote.status != localStatus &&
            pickRemote(link, localStatus, remote.status, localUpdatedAt = entry.updatedAt, remoteUpdatedAt = remote.updatedAt)
        val status = if (useRemote) remote!!.status!! else localStatus
        if (useRemote) db.libraryDao().setStatus(listOf(entry.mangaId), status.name, maxOf(entry.updatedAt, remote!!.updatedAt))
        val read = maxOf(localRead, remoteRead)
        // Al añadirla a la lista se envía su estado; después, solo si se sincronizan los estados.
        val pushStatus = remote?.status == null || (options.statuses && remote.status != status)
        val pushRead = options.chapters && remoteRead < localRead
        if (pushStatus || pushRead) {
            client.update(link.malId, status.takeIf { pushStatus }, read.takeIf { pushRead && it > 0 })
            delay(spacingMs)
        }
        // Lo que dice MyAnimeList: con «Traer cambios» apagado no se marca nada en Shiori.
        val known = if (options.importRemote) read else maxOf(link.malChaptersRead, if (pushRead) localRead else remoteRead)
        dao.upsert(
            link.copy(
                malChaptersRead = known,
                dirty = false,
                appliedRead = maxOf(link.appliedRead, localRead),
                syncedStatus = if (pushStatus || remote?.status == null) status.name else remote.status.name,
                malScore = if (options.scores) remote?.score ?: link.malScore else link.malScore,
            ),
        )
        return useRemote || pushStatus || pushRead || (options.importRemote && remoteRead > link.malChaptersRead)
    }

    /** Busca la obra en MyAnimeList y guarda el vínculo (malId = 0 si no se encontró). */
    private suspend fun resolve(entry: LibraryEntity, account: Int): MalLinkEntity? {
        // La obra ya sabe su número de MyAnimeList (es parte de su identidad, no de una cuenta).
        works.malRef(entry.mangaId)?.let { id ->
            return MalLinkEntity(entry.mangaId, id, entry.title, 0, System.currentTimeMillis(), account = account).also { dao.upsert(it) }
        }
        val source = entry.sourceId
        val manga: Manga? = when {
            source == null -> null
            ExtIds.isExt(source) -> repository.cachedManga(source)
            else -> runCatching { repository.manga(source) }.getOrElse { if (it is CancellationException) throw it else null }
        }
        val now = System.currentTimeMillis()
        manga?.malId?.let { id ->
            works.attach(entry.mangaId, MalIds.of(id))
            return MalLinkEntity(entry.mangaId, id, manga.title, 0, now, account = account).also { dao.upsert(it) }
        }
        // Los alias que escribió el usuario también valen (solo para coincidencias exactas de título).
        val aliases = db.workTitleDao().of(entry.mangaId).filter { it.kind == WorkTitleEntity.USER }.map { it.title }
        var titles = listOf(entry.title) + aliases + manga?.altTitles.orEmpty()
        if (source != null && ExtIds.isExt(source)) {
            // Las webs en español dan el título en español: MangaDex lo conoce y sabe su número de MyAnimeList.
            repository.extMeta.saved(source)?.malId?.let { id ->
                works.attach(entry.mangaId, MalIds.of(id))
                return MalLinkEntity(entry.mangaId, id, entry.title, 0, now, account = account).also { dao.upsert(it) }
            }
            val md = try {
                repository.findOnMangaDexByTitle(titles, maxQueries = 1)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            md?.manga?.malId?.let { id ->
                works.attach(entry.mangaId, MalIds.of(id))
                return MalLinkEntity(entry.mangaId, id, md.manga.title, 0, now, account = account).also { dao.upsert(it) }
            }
            if (md != null) titles = listOf(entry.title, md.manga.title) + titles.drop(1) + md.manga.altTitles
        }
        val names = titles.map(::normalizeTitle).filter { it.isNotEmpty() }.toSet()
        // El título de Shiori y otro en alfabeto latino (p. ej. el inglés si el de Shiori está en español).
        val queries = titles.filter { t -> t.isNotBlank() && t.all { it.code < 0x250 } }.distinct().take(2)
            .ifEmpty { listOf(entry.title) }
        var match: MalEntry? = null
        var doubtful: MalEntry? = null
        val rejected = dao.get(entry.mangaId)?.proposedMalId?.takeIf { it < 0 }?.let { -it }
        for (query in queries) {
            val results = runCatching { client.search(query) }
                .getOrElse { if (it is CancellationException) throw it else return null }
            delay(spacingMs)
            when (val found = titleMatch(results, names, entry.originalLanguage)) {
                is TitleMatch.Sure -> match = found.entry
                is TitleMatch.Doubtful -> if (doubtful == null) doubtful = found.entry
                TitleMatch.None -> Unit
            }
            if (match != null) break
        }
        // Coincidencia solo por título: queda como vínculo, no como referencia segura de la obra. Si es
        // dudosa se propone (sin enviar nada) para que el usuario la confirme en la ficha.
        val proposal = doubtful?.takeIf { match == null && it.id != rejected }
        val link = MalLinkEntity(
            entry.mangaId, match?.id ?: 0, (match ?: proposal)?.title.orEmpty(), 0, now, account = account,
            proposedMalId = proposal?.id ?: rejected?.let { -it } ?: 0,
        )
        dao.upsert(link)
        return link
    }

    /** Hasta qué capítulo (entero) se ha leído en Shiori. */
    private suspend fun localChaptersRead(mangaId: String): Int =
        db.progressDao().completedFor(mangaId).mapNotNull { it.chapterNumber?.toDoubleOrNull() }
            .maxOrNull()?.let { floor(it).toInt() } ?: 0
}

/** Qué hay guardado en los vínculos con MyAnimeList (ver [MalSync.review]). */
data class LinkReview(
    /** Vínculos guardados, encontrados o no. */
    val total: Int,
    /** Obras que se buscaron en MyAnimeList y no se encontraron (no cuentan en las copias). */
    val notFound: Int,
    /** Vínculos encontrados cuya obra está en la biblioteca. */
    val inLibrary: Int,
    /** De ellos, obras «Sin fuente». */
    val withoutSource: Int,
    /** Obras de la biblioteca que aún no se han buscado en MyAnimeList. */
    val libraryWithoutLink: Int,
    /**
     * Vínculos encontrados de obras que ya no están en la biblioteca (se quitaron): títulos en
     * MyAnimeList. Son históricos válidos: sirven para recuperar la obra si se vuelve a añadir.
     */
    val orphans: List<String>,
    /**
     * Vínculos de obras quitadas con el mismo número de MyAnimeList que una obra de la biblioteca:
     * otra identidad (antigua) de una obra que sí está, p. ej. de antes de cambiarla de fuente.
     */
    val orphansSameMal: List<String> = emptyList(),
    /**
     * Vínculos de obras quitadas con el mismo título que una obra de la biblioteca pero otro número
     * de MyAnimeList: posible inconsistencia (otra edición, adaptación o un vínculo equivocado).
     */
    val orphansSameTitle: List<String> = emptyList(),
    /** La misma obra de MyAnimeList vinculada a varias obras de la biblioteca: título y obras. */
    val duplicates: List<Pair<String, List<String>>>,
    val thisAccount: Int,
    val otherAccount: Int,
    val noAccount: Int,
    /** Obras de la biblioteca con seguimiento de otra cuenta o sin cuenta (no se sincronizan). */
    val foreignInLibrary: Int,
    /** Cómo está guardada la sesión en el móvil. */
    val storage: String,
)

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

/** Una obra de MyAnimeList propuesta para vincular a mano; [via]: cómo se encontró ("" = buscando el texto tal cual). */
data class MalCandidate(val entry: MalEntry, val via: String)

/** El número de una obra de MyAnimeList escrito o pegado por el usuario. */
object MalRefs {
    private val URL = Regex("myanimelist\\.net/manga/(\\d+)", RegexOption.IGNORE_CASE)
    private val EXPLICIT = Regex("^(?:id|mal)\\s*[:#]\\s*(\\d{1,9})$", RegexOption.IGNORE_CASE)

    /** "https://myanimelist.net/manga/12345/Titulo" → 12345. */
    fun link(text: String): Int? = URL.find(text.trim())?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }

    /** "id:12345" o "mal:12345" → 12345 (un número dicho expresamente). */
    fun explicitId(text: String): Int? =
        EXPLICIT.find(text.trim())?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }

    /** "12345" → 12345 (solo en la modalidad «Número»: por título, "86" es un título). */
    fun number(text: String): Int? =
        text.trim().takeIf { it.length in 1..9 && it.all(Char::isDigit) }?.toIntOrNull()?.takeIf { it > 0 }

    /** Enlace, "id:" o número suelto → número de MyAnimeList; null si no es nada de eso. */
    fun parse(text: String): Int? = link(text) ?: explicitId(text) ?: number(text)
}

/** Cómo se busca la obra al vincularla: por título (lo normal), por su número o por su enlace. */
enum class MalSearchMode(val label: String, val hint: String) {
    TITLE("Título", "Título de la obra (en español, inglés o japonés). Un enlace o «id:154692» también valen."),
    ID("Número", "Número de la obra en MyAnimeList, por ejemplo 154692."),
    LINK("Enlace", "Enlace de la obra en MyAnimeList (myanimelist.net/manga/…)."),
}

/** Resultado de buscar una obra por título en MyAnimeList (ver [MalSync.titleMatch]). */
sealed interface TitleMatch {
    data class Sure(val entry: MalEntry) : TitleMatch
    data class Doubtful(val entry: MalEntry) : TitleMatch
    data object None : TitleMatch
}

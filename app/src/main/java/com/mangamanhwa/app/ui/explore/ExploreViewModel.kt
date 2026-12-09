package com.mangamanhwa.app.ui.explore

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mangamanhwa.app.data.ComicKind
import com.mangamanhwa.app.data.ContentPrefs
import com.mangamanhwa.app.data.Genre
import eu.kanade.tachiyomi.source.model.FilterList
import com.mangamanhwa.app.data.Manga
import com.mangamanhwa.app.data.MangaRepository
import com.mangamanhwa.app.data.PublicationStatus
import com.mangamanhwa.app.data.Readability
import com.mangamanhwa.app.data.SettingsRepository
import com.mangamanhwa.app.data.SortOrder
import com.mangamanhwa.app.data.extensions.ExtPage
import com.mangamanhwa.app.data.extensions.SourceInfo
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.text.Normalizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Fuente elegida en Explorar: MangaDex, todas a la vez o una de las extensiones (su id). */
const val SOURCE_MANGADEX = 0L
const val SOURCE_ALL = -1L

data class ExploreState(
    val source: Long = SOURCE_MANGADEX,
    /** Fuentes de las extensiones que se ven ahora (sin las +18 si el botón "+18" está apagado). */
    val sources: List<SourceInfo> = emptyList(),
    /** Todas las fuentes activadas, también las +18. */
    val allSources: List<SourceInfo> = emptyList(),
    val query: String = "",
    val kind: ComicKind = ComicKind.ALL,
    val order: SortOrder = SortOrder.POPULAR,
    val status: PublicationStatus = PublicationStatus.ANY,
    val genres: List<Genre> = emptyList(),
    val selectedGenres: Set<String> = emptySet(),
    val items: List<Manga> = emptyList(),
    /** Capítulos legibles de cada obra mostrada (para la etiqueta "45 caps."). */
    val readable: Map<String, Readability> = emptyMap(),
    /** Texto bajo la portada para obras de extensiones o encontradas en varias fuentes. */
    val captions: Map<String, String> = emptyMap(),
    /** Posición en los resultados de MangaDex (incluye las obras ocultas por no tener capítulos). */
    val nextOffset: Int = 0,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val error: String? = null,
    /** El usuario confirmó su edad en Ajustes: se muestra el botón "+18". */
    val adult: Boolean = false,
    /** Botón "+18" encendido (apagado en una instalación nueva; luego se recuerda). */
    val showAdult: Boolean = false,
    /** Filtros de la fuente de extensión elegida (null si no tiene o aún no se han cargado). */
    val extFilters: FilterList? = null,
    /** Cambia cada vez que se tocan los filtros (son objetos que se modifican en el sitio). */
    val filtersVersion: Int = 0,
    val filtersApplied: Boolean = false,
    /** Búsqueda en todas las fuentes: cuántas han respondido ya de [searchTotal] (0 = no se está buscando). */
    val searchDone: Int = 0,
    val searchTotal: Int = 0,
) {
    /** Siguen llegando resultados de otras fuentes. */
    val searchingMore: Boolean get() = searchTotal > 0 && searchDone < searchTotal

    val isExtSource: Boolean get() = source != SOURCE_MANGADEX && source != SOURCE_ALL

    /** Los filtros de tipo, estado y géneros son de MangaDex. */
    val showsMangaDexFilters: Boolean get() = !isExtSource

    /** Se está mostrando contenido para adultos ahora mismo. */
    val adultNow: Boolean get() = adult && showAdult

    val visibleGenres: List<Genre> get() = if (adultNow) genres else genres.filterNot { it.adult }

    val sourceLabel: String
        get() = when (source) {
            SOURCE_MANGADEX -> "MangaDex"
            SOURCE_ALL -> "Todas las fuentes"
            else -> sources.firstOrNull { it.id == source }?.name ?: "Fuente"
        }
}

/** Peticiones a Explorar desde otras pantallas (p. ej. tocar un género en Inicio). */
object ExploreRequests {
    /** Id del género de MangaDex que hay que mostrar. */
    val genre = MutableStateFlow<String?>(null)
}

/** Resultado de pedir obras hasta llenar la pantalla, ya sin las que no tienen capítulos. */
internal class Batch(
    val items: List<Pair<Manga, Readability?>>,
    val nextOffset: Int,
    val hasMore: Boolean,
    val captions: Map<String, String> = emptyMap(),
    /** Títulos de cada obra encontrada en MangaDex (también las ocultas), para juntar repetidas en otros idiomas. */
    val aliases: List<List<String>> = emptyList(),
)

class ExploreViewModel(
    private val repository: MangaRepository,
    private val settings: SettingsRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(ExploreState())
    val state: StateFlow<ExploreState> = _state.asStateFlow()

    private var searchJob: Job? = null

    /** Por dónde va MangaDex al mezclar todas las fuentes. */
    private var allMangaDexOffset = 0
    private var allMangaDexDone = false

    /** Extensiones que ya no tienen más páginas al mezclar todas las fuentes. */
    private val exhaustedSources = HashSet<Long>()

    /** Comprobación de las obras de extensiones que se ven (+18, país). */
    val extMeta get() = repository.extMeta

    /**
     * Cómo responde cada fuente en esta sesión: las que fallan o se pasan de tiempo dos veces
     * seguidas ya no se consultan al buscar en todas (con 200 extensiones, unas pocas lentas
     * retrasaban todo), y las más rápidas se consultan primero.
     */
    private val sourceFailures = ConcurrentHashMap<Long, Int>()
    private val sourceLatency = ConcurrentHashMap<Long, Long>()

    /** Fuentes de "Todas las fuentes" sin búsqueda, en el orden en que se van consultando. */
    private var browseOrder: List<SourceInfo> = emptyList()

    /** Cambia con cada búsqueda nueva, para no mezclar resultados parciales de una anterior. */
    private var generation = 0

    init {
        loadGenres()
        // Si se llega desde un género de Inicio, se muestra ese género (y solo se carga una vez).
        if (!takeGenreRequest()) reload()
        viewModelScope.launch {
            ExploreRequests.genre.collect { id -> if (id != null) takeGenreRequest() }
        }
        viewModelScope.launch {
            combine(ContentPrefs.adult, ContentPrefs.showAdult) { adult, show -> adult to (adult && show) }.collect { (adult, show) ->
                val previous = _state.value
                if (previous.adult == adult && previous.showAdult == show) return@collect
                val wasShowing = previous.adultNow
                _state.update { it.withAdult(adult, show) }
                // Solo hace falta recargar si cambia lo que se ve.
                if (wasShowing != _state.value.adultNow || previous.source != _state.value.source) reload()
            }
        }
        viewModelScope.launch {
            repository.extensions.sources.collect { sources ->
                val previous = _state.value
                // Con extensiones, por defecto se busca en todas las fuentes a la vez.
                val source = when {
                    previous.allSources.isEmpty() && sources.isNotEmpty() && previous.source == SOURCE_MANGADEX -> SOURCE_ALL
                    previous.isExtSource && sources.none { it.id == previous.source } -> SOURCE_ALL
                    sources.isEmpty() && previous.source == SOURCE_ALL -> SOURCE_MANGADEX
                    else -> previous.source
                }
                _state.update { it.copy(allSources = sources, source = source).withAdult(it.adult, it.showAdult) }
                val now = _state.value
                // "Todas las fuentes" cambia si se instalan o quitan fuentes.
                val sourcesChanged = previous.sources.map { it.id } != now.sources.map { it.id }
                when {
                    now.source != previous.source -> reload()
                    // Al instalar muchas de golpe llegan cambios seguidos: se espera a que terminen.
                    now.source == SOURCE_ALL && sourcesChanged -> reload(debounceMs = 1500)
                }
            }
        }
    }

    /** Aplica el género pedido desde Inicio, si hay uno. Devuelve true si recargó. */
    private fun takeGenreRequest(): Boolean {
        val id = ExploreRequests.genre.value ?: return false
        ExploreRequests.genre.value = null
        _state.update {
            it.copy(
                // Con extensiones, el género se busca en todas las fuentes (las extensiones se filtran en el móvil).
                source = if (it.sources.isNotEmpty()) SOURCE_ALL else SOURCE_MANGADEX,
                query = "",
                kind = ComicKind.ALL,
                status = PublicationStatus.ANY,
                order = SortOrder.POPULAR,
                selectedGenres = setOf(id),
                extFilters = null,
                filtersApplied = false,
            )
        }
        reload()
        return true
    }

    /** Botón "+18" de Explorar (se recuerda al volver a abrir Shiori). */
    fun toggleAdult() {
        if (!ContentPrefs.adult.value) return
        val show = !ContentPrefs.showAdult.value
        ContentPrefs.showAdult.value = show
        viewModelScope.launch { settings.setShowAdult(show) }
    }

    /**
     * Aplica el permiso +18 y el botón: qué fuentes y géneros se ven. Si la fuente elegida
     * era +18 y se apaga el botón, se pasa a "Todas las fuentes".
     */
    private fun ExploreState.withAdult(adult: Boolean, show: Boolean): ExploreState {
        val now = adult && show
        val visible = if (now) allSources else allSources.filterNot { it.adult }
        val newSource = when {
            source == SOURCE_MANGADEX || source == SOURCE_ALL -> source
            visible.any { it.id == source } -> source
            visible.isNotEmpty() -> SOURCE_ALL
            else -> SOURCE_MANGADEX
        }
        val adultGenres = genres.filter { it.adult }.mapTo(HashSet()) { it.id }
        return copy(
            adult = adult,
            showAdult = now,
            sources = visible,
            source = newSource,
            selectedGenres = if (now) selectedGenres else selectedGenres - adultGenres,
            extFilters = if (newSource == source) extFilters else null,
            filtersApplied = if (newSource == source) filtersApplied else false,
        )
    }

    fun onSourceChange(source: Long) {
        val previous = _state.value
        if (source == previous.source) return
        _state.update {
            it.copy(
                source = source,
                // Las extensiones solo distinguen populares y recientes.
                order = if (source > 0 && it.order != SortOrder.LATEST) SortOrder.POPULAR else it.order,
                extFilters = null,
                filtersApplied = false,
            )
        }
        if (source != SOURCE_MANGADEX && source != SOURCE_ALL) loadExtFilters(source)
        reload()
    }

    fun onQueryChange(query: String) {
        _state.update { it.copy(query = query) }
        reload(debounceMs = 450)
    }

    fun onKindChange(kind: ComicKind) {
        _state.update { it.copy(kind = kind) }
        reload()
    }

    fun onOrderChange(order: SortOrder) {
        _state.update { it.copy(order = order) }
        reload()
    }

    fun onStatusChange(status: PublicationStatus) {
        _state.update { it.copy(status = status) }
        reload()
    }

    fun toggleGenre(id: String) {
        _state.update {
            val selected = if (id in it.selectedGenres) it.selectedGenres - id else it.selectedGenres + id
            it.copy(selectedGenres = selected)
        }
        reload()
    }

    fun clearGenres() {
        _state.update { it.copy(selectedGenres = emptySet()) }
        reload()
    }

    /** Se tocó un filtro de la fuente (se aplica al pulsar "Aplicar"). */
    fun onFiltersEdited() = _state.update { it.copy(filtersVersion = it.filtersVersion + 1) }

    fun applyFilters() {
        _state.update { it.copy(filtersApplied = true) }
        reload()
    }

    fun resetFilters() {
        val source = _state.value.source
        if (_state.value.isExtSource) loadExtFilters(source, reloadAfter = _state.value.filtersApplied)
    }

    private fun loadExtFilters(source: Long, reloadAfter: Boolean = false) {
        viewModelScope.launch {
            val filters = repository.extensions.filters(source)
            if (_state.value.source != source) return@launch
            _state.update { it.copy(extFilters = filters, filtersApplied = false, filtersVersion = it.filtersVersion + 1) }
            if (reloadAfter) reload()
        }
    }

    fun retry() {
        if (_state.value.genres.isEmpty()) loadGenres()
        reload()
    }

    fun reload(debounceMs: Long = 0) {
        searchJob?.cancel()
        val gen = ++generation
        searchJob = viewModelScope.launch {
            if (debounceMs > 0) delay(debounceMs)
            _state.update {
                it.copy(
                    loading = true,
                    error = null,
                    items = emptyList(),
                    readable = emptyMap(),
                    captions = emptyMap(),
                    hasMore = false,
                    nextOffset = 0,
                    searchDone = 0,
                    searchTotal = 0,
                )
            }
            val s = _state.value
            // Buscando en todas las fuentes, lo que va llegando se muestra enseguida.
            val publish: (Batch, Int, Int) -> Unit = { batch, done, total ->
                if (gen == generation) {
                    _state.update {
                        val show = batch.items.isNotEmpty()
                        it.copy(
                            items = if (show) batch.items.map { p -> p.first }.distinctBy { m -> m.id } else it.items,
                            readable = if (show) batch.items.readableMap() else it.readable,
                            captions = if (show) batch.captions else it.captions,
                            loading = it.loading && !show,
                            searchDone = done,
                            searchTotal = total,
                        )
                    }
                }
            }
            runCatching {
                if (s.source == SOURCE_ALL && s.query.isNotBlank()) fetchAll(s, publish)
                else fetch(s, offset = 0, known = emptySet())
            }
                .onSuccess { batch ->
                    _state.update {
                        it.copy(
                            items = batch.items.map { p -> p.first }.distinctBy { m -> m.id },
                            readable = batch.items.readableMap(),
                            captions = batch.captions,
                            nextOffset = batch.nextOffset,
                            hasMore = batch.hasMore,
                            loading = false,
                            searchDone = 0,
                            searchTotal = 0,
                        )
                    }
                }
                .onFailure { e ->
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    _state.update { it.copy(loading = false, error = e.toUserMessage(), searchDone = 0, searchTotal = 0) }
                }
        }
    }

    fun loadMore() {
        val s = _state.value
        if (s.loading || s.loadingMore || !s.hasMore) return
        searchJob = viewModelScope.launch {
            _state.update { it.copy(loadingMore = true) }
            runCatching { fetch(s, offset = s.nextOffset, known = s.items.map { it.id }.toSet()) }
                .onSuccess { batch ->
                    _state.update { current ->
                        current.copy(
                            // Una misma obra dos veces cerraba la app (la cuadrícula exige ids únicos).
                            items = (current.items + batch.items.map { it.first }).distinctBy { it.id },
                            readable = current.readable + batch.items.readableMap(),
                            captions = current.captions + batch.captions,
                            nextOffset = batch.nextOffset,
                            hasMore = batch.hasMore,
                            loadingMore = false,
                        )
                    }
                }
                .onFailure { e ->
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    _state.update { it.copy(loadingMore = false) }
                }
        }
    }

    /**
     * Pide páginas a MangaDex y quita las obras sin capítulos legibles en español. Como a veces
     * se quitan casi todas (muchas obras populares fueron retiradas), sigue pidiendo páginas
     * hasta tener suficientes para llenar la pantalla.
     */
    private suspend fun fetch(s: ExploreState, offset: Int, known: Set<String>): Batch = when {
        s.isExtSource -> fetchExtension(s, offset, known)
        s.source == SOURCE_ALL && s.query.isNotBlank() -> fetchAll(s) { _, _, _ -> }
        // Con filtros de MangaDex también se piden las extensiones: se filtran en el móvil (LocalFilters).
        s.source == SOURCE_ALL && s.sources.isNotEmpty() -> fetchAllBrowse(s, offset)
        else -> fetchMangaDex(s, offset, known)
    }

    /** Una fuente de extensión: [offset] cuenta páginas (0 = la primera). */
    private suspend fun fetchExtension(s: ExploreState, offset: Int, known: Set<String>): Batch {
        val page = offset + 1
        val filters = s.extFilters?.takeIf { s.filtersApplied }
        val result = when {
            s.query.isNotBlank() || filters != null -> repository.extensions.search(s.source, s.query.trim(), page, filters)
            s.order == SortOrder.LATEST -> repository.extensions.latest(s.source, page)
            else -> repository.extensions.popular(s.source, page)
        }
        val items = result.items.filter { it.id !in known }.rankedFor(s.query) { it }
        return Batch(items.map { it to null }, offset + 1, result.hasNextPage && result.items.isNotEmpty())
    }

    /**
     * Pide algo a varias fuentes a la vez, como mucho [EXT_PARALLEL] al mismo tiempo, y se queda con lo
     * que haya llegado en [totalMs] (las que tarden más se descartan). Con muchas extensiones
     * instaladas, lanzarlas todas juntas agotaba la memoria del móvil.
     */
    private suspend fun <T> gather(
        sources: List<SourceInfo>,
        totalMs: Long,
        perSourceMs: Long = EXT_SEARCH_TIMEOUT_MS,
        onEach: (SourceInfo, Result<T>) -> Unit = { _, _ -> },
        call: suspend (SourceInfo) -> T,
    ): List<Pair<SourceInfo, Result<T>>> = coroutineScope {
        val gate = Semaphore(EXT_PARALLEL)
        val results = ConcurrentHashMap<Long, Result<T>>()
        val jobs = sources.map { src ->
            launch {
                gate.withPermit {
                    val start = System.currentTimeMillis()
                    val r = runCatching {
                        withTimeoutOrNull(perSourceMs) { call(src) } ?: run {
                            repository.extensions.timedOut(src.id, com.mangamanhwa.app.data.extensions.ExtOp.SEARCH, perSourceMs)
                            error("La fuente tardó demasiado")
                        }
                    }
                    if (r.exceptionOrNull() is kotlinx.coroutines.CancellationException) return@withPermit
                    results[src.id] = r
                    if (r.isSuccess) {
                        sourceFailures.remove(src.id)
                        sourceLatency[src.id] = System.currentTimeMillis() - start
                    }
                    onEach(src, r)
                }
            }
        }
        withTimeoutOrNull(totalMs) { jobs.joinAll() }
        jobs.forEach { it.cancel() }
        // Las que fallaron o no llegaron a tiempo cuentan como fallo, salvo si no respondió ninguna
        // (entonces lo más probable es que no haya internet, y no es culpa de las fuentes).
        if (results.values.any { it.isSuccess }) {
            sources.forEach { src ->
                if (results[src.id]?.isSuccess != true) sourceFailures.merge(src.id, 1, Int::plus)
            }
        }
        sources.mapNotNull { src -> results[src.id]?.let { src to it } }
    }

    /** La fuente aún puede dar más resultados en "Todas las fuentes". */
    private fun browsable(id: Long) = id !in exhaustedSources && (sourceFailures[id] ?: 0) < MAX_FAILURES

    /** Fuentes que merece la pena consultar al mezclar todas: sin las que fallan, las rápidas primero. */
    private fun healthy(sources: List<SourceInfo>): List<SourceInfo> =
        sources.filter { (sourceFailures[it.id] ?: 0) < MAX_FAILURES && !repository.extensions.isSuspended(it.id) }
            .sortedBy { sourceLatency[it.id] ?: UNKNOWN_LATENCY_MS }

    /**
     * Busca a la vez en MangaDex y en todas las extensiones y junta las obras repetidas
     * (mismo título): se muestra una sola vez, indicando en cuántas fuentes está.
     * [publish] recibe los resultados parciales (y cuántas fuentes han respondido) según llegan.
     */
    private suspend fun fetchAll(s: ExploreState, publish: (Batch, Int, Int) -> Unit): Batch = coroutineScope {
        val query = s.query.trim()
        val targets = healthy(s.sources)
        val total = targets.size + 1
        var md: Result<Batch>? = null
        val ext = ArrayList<Pair<SourceInfo, Result<ExtPage>>>()
        var lastPublish = 0L
        var flushPending = false
        fun done() = (if (md != null) 1 else 0) + ext.size
        fun maybePublish(force: Boolean) {
            val now = System.currentTimeMillis()
            if (!force && now - lastPublish < PUBLISH_EVERY_MS) {
                // Sin redibujar en cada respuesta: el contador al momento y la lista un poco después.
                publish(Batch(emptyList(), 0, false), done(), total)
                if (!flushPending) {
                    flushPending = true
                    launch {
                        delay(PUBLISH_EVERY_MS)
                        flushPending = false
                        lastPublish = System.currentTimeMillis()
                        publish(mergeAll(query, md, ext), done(), total)
                    }
                }
                return
            }
            lastPublish = now
            publish(mergeAll(query, md, ext), done(), total)
        }
        val mangaDex = launch {
            md = runCatching { fetchMangaDex(s, 0, emptySet()) }
            if (md?.exceptionOrNull() is kotlinx.coroutines.CancellationException) return@launch
            maybePublish(force = true)
        }
        gather(
            targets,
            ALL_SEARCH_TOTAL_MS,
            perSourceMs = ALL_SEARCH_SOURCE_MS,
            onEach = { src, r ->
                ext += src to r
                maybePublish(force = r.getOrNull()?.items?.isNotEmpty() == true && ext.size <= 3)
            },
        ) { src -> repository.extensions.search(src.id, query, 1) }
        mangaDex.join()

        val result = mergeAll(query, md, ext)
        if (result.items.isEmpty() && md?.isSuccess != true && ext.none { it.second.isSuccess }) {
            throw md?.exceptionOrNull() ?: ext.firstNotNullOfOrNull { it.second.exceptionOrNull() }
                ?: java.io.IOException("Ninguna fuente respondió a tiempo.")
        }
        result
    }

    /**
     * "Todas las fuentes" sin búsqueda: populares (o recientes) de MangaDex y de las extensiones,
     * intercaladas. Cada vez se consulta un grupo de [BROWSE_GROUP] extensiones (y se va rotando),
     * para que cargue rápido aunque haya cien instaladas. [offset] cuenta las cargas.
     */
    private suspend fun fetchAllBrowse(s: ExploreState, offset: Int): Batch = coroutineScope {
        if (offset == 0) {
            allMangaDexOffset = 0
            allMangaDexDone = false
            exhaustedSources.clear()
            // El orden se fija al empezar: así cada fuente recibe sus páginas en orden (1, 2, 3...).
            browseOrder = healthy(s.sources)
        }
        val groups = browseOrder.chunked(BROWSE_GROUP)
        // Lo ya mostrado no se repite (ni por id ni por título).
        val seen = HashSet<String>()
        s.items.takeIf { offset > 0 }?.forEach { seen += it.id; seen += normalizeTitle(it.title).ifEmpty { it.id } }
        val items = mutableListOf<Pair<Manga, Readability?>>()
        val captions = HashMap<String, String>()
        var load = offset
        var firstError: Throwable? = null
        var anyOk = false
        // Si un grupo ya no tiene nada nuevo se pasa al siguiente, para no quedarse sin resultados.
        var tries = 0
        while (items.size < MIN_BATCH && tries < groups.size.coerceAtLeast(1)) {
            tries++
            val group = groups.getOrNull(load % groups.size.coerceAtLeast(1)).orEmpty()
                .filter { browsable(it.id) }
            val page = load / groups.size.coerceAtLeast(1) + 1
            load++
            val mangaDex = async {
                if (allMangaDexDone) null else runCatching { fetchMangaDex(s, allMangaDexOffset, emptySet()) }
            }
            val ext = gather(group, BROWSE_TOTAL_MS, perSourceMs = BROWSE_SOURCE_MS) { src ->
                if (s.order == SortOrder.LATEST) repository.extensions.latest(src.id, page)
                else repository.extensions.popular(src.id, page)
            }
            val md = mangaDex.await()
            md?.getOrNull()?.let {
                allMangaDexOffset = it.nextOffset
                allMangaDexDone = !it.hasMore
            }
            ext.forEach { (src, r) -> if (r.getOrNull()?.hasNextPage == false) exhaustedSources += src.id }
            anyOk = anyOk || md?.isSuccess == true || ext.any { it.second.isSuccess }
            firstError = firstError ?: md?.exceptionOrNull() ?: ext.firstNotNullOfOrNull { it.second.exceptionOrNull() }

            // Columnas por fuente, luego se van tomando de una en una.
            val lanes = buildList {
                md?.getOrNull()?.let { add("MangaDex" to it.items) }
                ext.forEach { (src, r) -> r.getOrNull()?.let { add(src.name to it.items.map { m -> m to null }) } }
            }
            val longest = lanes.maxOfOrNull { it.second.size } ?: 0
            for (i in 0 until longest) {
                lanes.forEach { (name, list) ->
                    val pair = list.getOrNull(i) ?: return@forEach
                    val key = normalizeTitle(pair.first.title).ifEmpty { pair.first.id }
                    if (pair.first.id !in seen && seen.add(key)) {
                        seen += pair.first.id
                        items += pair
                        if (name != "MangaDex") captions[pair.first.id] = name
                    }
                }
            }
            if (allMangaDexDone && browseOrder.none { browsable(it.id) }) break
        }
        if (items.isEmpty() && !anyOk) firstError?.let { throw it }
        val more = !allMangaDexDone || browseOrder.any { browsable(it.id) }
        Batch(items, load, more && (items.isNotEmpty() || offset == 0), captions)
    }

    private suspend fun fetchMangaDex(s: ExploreState, offset: Int, known: Set<String>): Batch {
        val showIncomplete = settings.current().showIncomplete
        val collected = mutableListOf<Pair<Manga, Readability?>>()
        val seen = known.toMutableSet()
        var next = offset
        var more: Boolean
        var pages = 0
        val aliases = mutableListOf<List<String>>()
        do {
            val page = repository.search(s.query, s.selectedGenres, s.kind, s.order, offset = next, status = s.status)
            page.items.forEach { aliases += listOf(it.title) + it.altTitles }
            next += page.items.size
            more = page.hasMore && page.items.isNotEmpty()
            repository.filterReadable(page.items.filter { seen.add(it.id) }, showIncomplete).let(collected::addAll)
            pages++
        } while (more && collected.size < MIN_BATCH && pages < MAX_PAGES_PER_BATCH)
        return Batch(collected.rankedFor(s.query) { it.first }, next, more, aliases = aliases)
    }

    private fun List<Pair<Manga, Readability?>>.readableMap(): Map<String, Readability> =
        mapNotNull { (m, r) -> r?.let { m.id to it } }.toMap()

    private companion object {
        const val MIN_BATCH = 15
        const val MAX_PAGES_PER_BATCH = 4
        const val EXT_SEARCH_TIMEOUT_MS = 20_000L
        /** Extensiones consultadas a la vez (el catálogo limita además a 8 en toda la app). */
        const val EXT_PARALLEL = 8
        /** Extensiones por cada carga de "Todas las fuentes". */
        const val BROWSE_GROUP = 8
        const val BROWSE_TOTAL_MS = 12_000L
        const val BROWSE_SOURCE_MS = 10_000L
        /** Buscando en todas: lo que una fuente tarde de más se descarta (las demás siguen). */
        const val ALL_SEARCH_SOURCE_MS = 10_000L
        const val ALL_SEARCH_TOTAL_MS = 30_000L
        const val PUBLISH_EVERY_MS = 600L
        /** Fallos seguidos tras los que una fuente se salta al mezclar todas (en esta sesión). */
        const val MAX_FAILURES = 2
        const val UNKNOWN_LATENCY_MS = 4_000L
    }

    private fun loadGenres() {
        viewModelScope.launch {
            runCatching { repository.genres() }.onSuccess { genres -> _state.update { it.copy(genres = genres) } }
        }
    }
}

fun Throwable.toUserMessage(): String = when (this) {
    is java.net.UnknownHostException -> "Sin conexión a internet."
    is java.net.SocketTimeoutException -> "La conexión tardó demasiado. Inténtalo de nuevo."
    is java.net.ConnectException -> "No se pudo conectar con el servidor. Inténtalo de nuevo."
    // Los errores propios de Shiori y los de red ya traen un mensaje en español.
    is java.io.IOException, is IllegalStateException -> message ?: "Error de conexión."
    // Cualquier otro error interno (de una extensión, por ejemplo) no se muestra en bruto.
    else -> "Ocurrió un error inesperado."
}

/**
 * Qué tan bien coincide una obra con lo buscado (0 = mejor): título idéntico, que empieza
 * igual, que lo contiene, que tiene todas las palabras, o nada de eso. Mira también los
 * títulos alternativos (en otros idiomas).
 */
fun matchScore(manga: Manga, query: String): Int {
    val q = normalizeTitle(query)
    if (q.isEmpty()) return 4
    val words = query.lowercase().split(SPACES).map(::normalizeTitle).filter { it.isNotEmpty() }
    return (listOf(manga.title) + manga.altTitles).minOf { title ->
        val t = normalizeTitle(title)
        when {
            t == q -> 0
            t.startsWith(q) -> 1
            q in t -> 2
            words.isNotEmpty() && words.all { it in t } -> 3
            else -> 4
        }
    }
}

/** Ordena por coincidencia con lo buscado, manteniendo el orden original entre iguales. */
fun <T> List<T>.rankedFor(query: String, manga: (T) -> Manga): List<T> {
    if (query.isBlank() || size < 2) return this
    // Cada puntuación se calcula una sola vez; sortedBy es estable (mantiene el orden entre iguales).
    return map { it to matchScore(manga(it), query) }.sortedBy { it.second }.map { it.first }
}

/** Título para comparar obras entre fuentes: sin tildes, signos ni mayúsculas. */
fun normalizeTitle(title: String): String =
    Normalizer.normalize(title.lowercase(), Normalizer.Form.NFD)
        .replace(ACCENT_MARKS, "")
        .filter { it.isLetterOrDigit() }

private val ACCENT_MARKS = Regex("\\p{Mn}+")
private val SPACES = Regex("\\s+")

/** Junta los resultados de MangaDex y de las extensiones, sin repetir obras (aunque tengan el título en otro idioma). */
internal fun mergeAll(
    query: String,
    md: Result<Batch>?,
    ext: List<Pair<SourceInfo, Result<ExtPage>>>,
): Batch {
    val merged = LinkedHashMap<String, Pair<Manga, Readability?>>()
    val foundIn = HashMap<String, MutableList<String>>()
    val ids = HashSet<String>()
    // Cada título conocido (en cualquier idioma) apunta a su grupo: así "Mi bias toma el último tren"
    // y "My bias gets on the last train" se juntan aunque vengan de extensiones distintas.
    val groupOf = HashMap<String, String>()
    md?.getOrNull()?.aliases?.forEach { names ->
        val keys = names.map(::normalizeTitle).filter { it.isNotEmpty() }
        val group = keys.firstNotNullOfOrNull { groupOf[it] } ?: keys.firstOrNull() ?: return@forEach
        keys.forEach { groupOf.putIfAbsent(it, group) }
    }
    fun add(manga: Manga, readability: Readability?, sourceName: String) {
        val keys = (listOf(manga.title) + manga.altTitles).map(::normalizeTitle).filter { it.isNotEmpty() }
            .ifEmpty { listOf(manga.id) }
        val key = keys.firstNotNullOfOrNull { groupOf[it] } ?: keys.first()
        keys.forEach { groupOf.putIfAbsent(it, key) }
        val existing = merged[key]
        if (existing == null) {
            if (!ids.add(manga.id)) return
            merged[key] = manga to readability
            foundIn[key] = mutableListOf(sourceName)
        } else {
            // El otro nombre también cuenta para ordenar por lo buscado.
            var shown = existing.first
            if (manga.title != shown.title && manga.title !in shown.altTitles) {
                shown = shown.copy(altTitles = shown.altTitles + manga.title)
            }
            // Si una fuente no sabía si es manga, manhwa o manhua, vale lo que diga la otra.
            if (shown.originalLanguage == null && manga.originalLanguage != null) {
                shown = shown.copy(originalLanguage = manga.originalLanguage)
            }
            if (shown !== existing.first) merged[key] = shown to existing.second
            if (sourceName !in foundIn.getValue(key)) foundIn.getValue(key) += sourceName
        }
    }
    md?.getOrNull()?.items?.forEach { (m, r) -> add(m, r, "MangaDex") }
    ext.forEach { (src, result) -> result.getOrNull()?.items?.forEach { add(it, null, src.name) } }
    val captions = merged.mapNotNull { (key, pair) ->
        val names = foundIn[key].orEmpty()
        val caption = when {
            names.size > 1 -> "${names.first()} +${names.size - 1}"
            names.firstOrNull() != "MangaDex" -> names.firstOrNull()
            else -> null
        }
        caption?.let { pair.first.id to it }
    }.toMap()
    // Lo que mejor coincide con lo escrito va primero, venga de la fuente que venga.
    return Batch(merged.values.toList().rankedFor(query) { it.first }, 0, hasMore = false, captions = captions)
}

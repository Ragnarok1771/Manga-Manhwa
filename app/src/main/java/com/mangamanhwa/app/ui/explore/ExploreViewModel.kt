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
    /** Botón "+18" encendido (apagado al abrir la app). */
    val showAdult: Boolean = false,
    /** Filtros de la fuente de extensión elegida (null si no tiene o aún no se han cargado). */
    val extFilters: FilterList? = null,
    /** Cambia cada vez que se tocan los filtros (son objetos que se modifican en el sitio). */
    val filtersVersion: Int = 0,
    val filtersApplied: Boolean = false,
) {
    val isExtSource: Boolean get() = source != SOURCE_MANGADEX && source != SOURCE_ALL

    /** Los filtros de tipo, estado y géneros son de MangaDex. */
    val showsMangaDexFilters: Boolean get() = !isExtSource

    /** Se está mostrando contenido para adultos ahora mismo. */
    val adultNow: Boolean get() = adult && showAdult

    val visibleGenres: List<Genre> get() = if (adultNow) genres else genres.filterNot { it.adult }

    /** Filtros de MangaDex distintos de los de por defecto (entonces "Todas" solo puede usar MangaDex). */
    val hasMangaDexFilters: Boolean
        get() = kind != ComicKind.ALL || status != PublicationStatus.ANY || selectedGenres.isNotEmpty()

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
private class Batch(
    val items: List<Pair<Manga, Readability?>>,
    val nextOffset: Int,
    val hasMore: Boolean,
    val captions: Map<String, String> = emptyMap(),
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
                    previous.allSources.isEmpty() && sources.isNotEmpty() && previous.source == SOURCE_MANGADEX &&
                        previous.selectedGenres.isEmpty() -> SOURCE_ALL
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
                source = SOURCE_MANGADEX,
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

    /** Botón "+18" de Explorar. */
    fun toggleAdult() {
        if (!ContentPrefs.adult.value) return
        ContentPrefs.showAdult.value = !ContentPrefs.showAdult.value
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
                )
            }
            runCatching { fetch(_state.value, offset = 0, known = emptySet()) }
                .onSuccess { batch ->
                    _state.update {
                        it.copy(
                            items = batch.items.map { p -> p.first }.distinctBy { m -> m.id },
                            readable = batch.items.readableMap(),
                            captions = batch.captions,
                            nextOffset = batch.nextOffset,
                            hasMore = batch.hasMore,
                            loading = false,
                        )
                    }
                }
                .onFailure { e ->
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    _state.update { it.copy(loading = false, error = e.toUserMessage()) }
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
        s.source == SOURCE_ALL && s.query.isNotBlank() -> fetchAll(s)
        s.source == SOURCE_ALL && s.sources.isNotEmpty() && !s.hasMangaDexFilters -> fetchAllBrowse(s, offset)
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
        call: suspend (SourceInfo) -> T,
    ): List<Pair<SourceInfo, Result<T>>> = coroutineScope {
        val gate = Semaphore(EXT_PARALLEL)
        val results = ConcurrentHashMap<Long, Result<T>>()
        val jobs = sources.map { src ->
            launch {
                gate.withPermit {
                    val r = runCatching {
                        withTimeoutOrNull(EXT_SEARCH_TIMEOUT_MS) { call(src) } ?: error("La fuente tardó demasiado")
                    }
                    if (r.exceptionOrNull() is kotlinx.coroutines.CancellationException) return@withPermit
                    results[src.id] = r
                }
            }
        }
        withTimeoutOrNull(totalMs) { jobs.joinAll() }
        jobs.forEach { it.cancel() }
        sources.mapNotNull { src -> results[src.id]?.let { src to it } }
    }

    /**
     * Busca a la vez en MangaDex y en todas las extensiones y junta las obras repetidas
     * (mismo título): se muestra una sola vez, indicando en cuántas fuentes está.
     */
    private suspend fun fetchAll(s: ExploreState): Batch = coroutineScope {
        val query = s.query.trim()
        val mangaDex = async { runCatching { fetchMangaDex(s, 0, emptySet()) } }
        val ext = gather(s.sources, ALL_SEARCH_TOTAL_MS) { src -> repository.extensions.search(src.id, query, 1) }
        val md = mangaDex.await()

        val merged = LinkedHashMap<String, Pair<Manga, Readability?>>()
        val foundIn = HashMap<String, MutableList<String>>()
        val ids = HashSet<String>()
        fun add(manga: Manga, readability: Readability?, sourceName: String) {
            val key = normalizeTitle(manga.title).ifEmpty { manga.id }
            val existing = merged[key]
            if (existing == null) {
                if (!ids.add(manga.id)) return
                merged[key] = manga to readability
                foundIn[key] = mutableListOf(sourceName)
            } else if (sourceName !in foundIn.getValue(key)) {
                foundIn.getValue(key) += sourceName
            }
        }
        md.getOrNull()?.items?.forEach { (m, r) -> add(m, r, "MangaDex") }
        ext.forEach { (src, result) -> result.getOrNull()?.items?.forEach { add(it, null, src.name) } }

        if (merged.isEmpty() && md.isFailure && ext.all { it.second.isFailure }) {
            throw md.exceptionOrNull() ?: ext.firstNotNullOfOrNull { it.second.exceptionOrNull() }!!
        }
        val captions = merged.mapNotNull { (key, pair) ->
            val names = foundIn[key].orEmpty()
            val manga = pair.first
            val caption = when {
                names.size > 1 -> "${names.first()} +${names.size - 1}"
                names.firstOrNull() != "MangaDex" -> names.firstOrNull()
                else -> null
            }
            caption?.let { manga.id to it }
        }.toMap()
        // Lo que mejor coincide con lo escrito va primero, venga de la fuente que venga.
        Batch(merged.values.toList().rankedFor(query) { it.first }, 0, hasMore = false, captions = captions)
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
        }
        val groups = s.sources.chunked(BROWSE_GROUP)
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
                .filter { it.id !in exhaustedSources }
            val page = load / groups.size.coerceAtLeast(1) + 1
            load++
            val mangaDex = async {
                if (allMangaDexDone) null else runCatching { fetchMangaDex(s, allMangaDexOffset, emptySet()) }
            }
            val ext = gather(group, BROWSE_TOTAL_MS) { src ->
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
            if (allMangaDexDone && s.sources.all { it.id in exhaustedSources }) break
        }
        if (items.isEmpty() && !anyOk) firstError?.let { throw it }
        val more = !allMangaDexDone || s.sources.any { it.id !in exhaustedSources }
        Batch(items, load, more && (items.isNotEmpty() || offset == 0), captions)
    }

    private suspend fun fetchMangaDex(s: ExploreState, offset: Int, known: Set<String>): Batch {
        val showIncomplete = settings.current().showIncomplete
        val collected = mutableListOf<Pair<Manga, Readability?>>()
        val seen = known.toMutableSet()
        var next = offset
        var more: Boolean
        var pages = 0
        do {
            val page = repository.search(s.query, s.selectedGenres, s.kind, s.order, offset = next, status = s.status)
            next += page.items.size
            more = page.hasMore && page.items.isNotEmpty()
            repository.filterReadable(page.items.filter { seen.add(it.id) }, showIncomplete).let(collected::addAll)
            pages++
        } while (more && collected.size < MIN_BATCH && pages < MAX_PAGES_PER_BATCH)
        return Batch(collected.rankedFor(s.query) { it.first }, next, more)
    }

    private fun List<Pair<Manga, Readability?>>.readableMap(): Map<String, Readability> =
        mapNotNull { (m, r) -> r?.let { m.id to it } }.toMap()

    private companion object {
        const val MIN_BATCH = 15
        const val MAX_PAGES_PER_BATCH = 4
        const val EXT_SEARCH_TIMEOUT_MS = 20_000L
        /** Extensiones consultadas a la vez. */
        const val EXT_PARALLEL = 6
        /** Extensiones por cada carga de "Todas las fuentes". */
        const val BROWSE_GROUP = 8
        const val BROWSE_TOTAL_MS = 20_000L
        const val ALL_SEARCH_TOTAL_MS = 30_000L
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
    else -> message ?: "Ocurrió un error inesperado."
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

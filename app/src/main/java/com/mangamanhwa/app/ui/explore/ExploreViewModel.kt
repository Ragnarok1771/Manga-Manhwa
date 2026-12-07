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
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.text.Normalizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Fuente elegida en Explorar: MangaDex, todas a la vez o una de las extensiones (su id). */
const val SOURCE_MANGADEX = 0L
const val SOURCE_ALL = -1L

data class ExploreState(
    val source: Long = SOURCE_MANGADEX,
    /** Fuentes de las extensiones activadas. */
    val sources: List<SourceInfo> = emptyList(),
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
    /** Contenido +18 activado (muestra también los géneros para adultos). */
    val adult: Boolean = false,
    /** Filtros de la fuente de extensión elegida (null si no tiene o aún no se han cargado). */
    val extFilters: FilterList? = null,
    /** Cambia cada vez que se tocan los filtros (son objetos que se modifican en el sitio). */
    val filtersVersion: Int = 0,
    val filtersApplied: Boolean = false,
) {
    val isExtSource: Boolean get() = source != SOURCE_MANGADEX && source != SOURCE_ALL

    /** Los filtros de tipo, estado y géneros son de MangaDex. */
    val showsMangaDexFilters: Boolean get() = !isExtSource

    val visibleGenres: List<Genre> get() = if (adult) genres else genres.filterNot { it.adult }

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

    init {
        loadGenres()
        reload()
        viewModelScope.launch {
            ContentPrefs.adult.collect { adult ->
                val changed = _state.value.adult != adult
                _state.update {
                    it.copy(adult = adult, selectedGenres = if (adult) it.selectedGenres else it.selectedGenres.filterTo(HashSet()) { id -> it.genres.none { g -> g.id == id && g.adult } })
                }
                if (changed) reload()
            }
        }
        viewModelScope.launch {
            repository.extensions.sources.collect { sources ->
                val previous = _state.value
                // Con extensiones, por defecto se busca en todas las fuentes a la vez.
                val source = when {
                    previous.isExtSource && sources.none { it.id == previous.source } -> SOURCE_ALL
                    previous.sources.isEmpty() && sources.isNotEmpty() && previous.source == SOURCE_MANGADEX -> SOURCE_ALL
                    sources.isEmpty() && previous.source == SOURCE_ALL -> SOURCE_MANGADEX
                    else -> previous.source
                }
                _state.update { it.copy(sources = sources, source = source) }
                // "Todas las fuentes" cambia si se instalan o quitan fuentes.
                val sourcesChanged = previous.sources.map { it.id } != sources.map { it.id }
                if (source != previous.source || (source == SOURCE_ALL && sourcesChanged)) reload()
            }
        }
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
                            items = batch.items.map { p -> p.first },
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
                            items = current.items + batch.items.map { it.first },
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
        val items = result.items.filter { it.id !in known }
        return Batch(items.map { it to null }, offset + 1, result.hasNextPage && result.items.isNotEmpty())
    }

    /**
     * Busca a la vez en MangaDex y en todas las extensiones y junta las obras repetidas
     * (mismo título): se muestra una sola vez, indicando en cuántas fuentes está.
     */
    private suspend fun fetchAll(s: ExploreState): Batch = coroutineScope {
        val query = s.query.trim()
        val mangaDex = async { runCatching { fetchMangaDex(s, 0, emptySet()) } }
        val extensions = s.sources.map { src ->
            async {
                src to runCatching {
                    withTimeoutOrNull(EXT_SEARCH_TIMEOUT_MS) { repository.extensions.search(src.id, query, 1) }
                        ?: error("La fuente tardó demasiado")
                }
            }
        }
        val md = mangaDex.await()
        val ext = extensions.awaitAll()

        val merged = LinkedHashMap<String, Pair<Manga, Readability?>>()
        val foundIn = HashMap<String, MutableList<String>>()
        fun add(manga: Manga, readability: Readability?, sourceName: String) {
            val key = normalizeTitle(manga.title).ifEmpty { manga.id }
            val existing = merged[key]
            if (existing == null) {
                merged[key] = manga to readability
                foundIn[key] = mutableListOf(sourceName)
            } else if (sourceName !in foundIn.getValue(key)) {
                foundIn.getValue(key) += sourceName
            }
        }
        md.getOrNull()?.items?.forEach { (m, r) -> add(m, r, "MangaDex") }
        ext.forEach { (src, result) -> result.getOrNull()?.items?.forEach { add(it, null, src.name) } }

        if (merged.isEmpty()) {
            val firstError = md.exceptionOrNull() ?: ext.firstNotNullOfOrNull { it.second.exceptionOrNull() }
            if (firstError != null && ext.all { it.second.isFailure } && md.isFailure) throw firstError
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
        Batch(merged.values.toList(), 0, hasMore = false, captions = captions)
    }

    /**
     * "Todas las fuentes" sin búsqueda: populares (o recientes) de MangaDex y de cada extensión,
     * intercaladas para que se vean todas. [offset] cuenta páginas.
     */
    private suspend fun fetchAllBrowse(s: ExploreState, offset: Int): Batch = coroutineScope {
        if (offset == 0) allMangaDexOffset = 0
        val page = offset + 1
        val mangaDex = async { runCatching { fetchMangaDex(s, allMangaDexOffset, emptySet()) } }
        val extensions = s.sources.map { src ->
            async {
                src to runCatching {
                    withTimeoutOrNull(EXT_SEARCH_TIMEOUT_MS) {
                        if (s.order == SortOrder.LATEST) repository.extensions.latest(src.id, page)
                        else repository.extensions.popular(src.id, page)
                    } ?: error("La fuente tardó demasiado")
                }
            }
        }
        val md = mangaDex.await()
        val ext = extensions.awaitAll()
        md.getOrNull()?.let { allMangaDexOffset = it.nextOffset }

        // Columnas por fuente, luego se van tomando de una en una.
        val lanes = buildList {
            md.getOrNull()?.let { add("MangaDex" to it.items) }
            ext.forEach { (src, r) -> r.getOrNull()?.let { add(src.name to it.items.map { m -> m to null }) } }
        }
        if (lanes.all { it.second.isEmpty() }) {
            (md.exceptionOrNull() ?: ext.firstNotNullOfOrNull { it.second.exceptionOrNull() })?.let { throw it }
        }
        // Lo ya mostrado en páginas anteriores no se repite (ni por id ni por título).
        val seen = HashSet<String>()
        if (offset > 0) s.items.forEach { seen += it.id; seen += normalizeTitle(it.title).ifEmpty { it.id } }
        val items = mutableListOf<Pair<Manga, Readability?>>()
        val captions = HashMap<String, String>()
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
        val more = (md.getOrNull()?.hasMore == true) || ext.any { it.second.getOrNull()?.hasNextPage == true }
        Batch(items, offset + 1, more, captions)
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
        return Batch(collected, next, more)
    }

    private fun List<Pair<Manga, Readability?>>.readableMap(): Map<String, Readability> =
        mapNotNull { (m, r) -> r?.let { m.id to it } }.toMap()

    private companion object {
        const val MIN_BATCH = 15
        const val MAX_PAGES_PER_BATCH = 4
        const val EXT_SEARCH_TIMEOUT_MS = 25_000L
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

/** Título para comparar obras entre fuentes: sin tildes, signos ni mayúsculas. */
fun normalizeTitle(title: String): String =
    Normalizer.normalize(title.lowercase(), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")
        .filter { it.isLetterOrDigit() }

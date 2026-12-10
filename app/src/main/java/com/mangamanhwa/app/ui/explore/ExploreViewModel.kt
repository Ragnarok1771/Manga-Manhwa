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
import com.mangamanhwa.app.data.works.ResultGroups
import com.mangamanhwa.app.data.works.WorkGrouper
import com.mangamanhwa.app.data.works.groupCaption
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import com.mangamanhwa.app.data.AdultMode
import com.mangamanhwa.app.data.FanoutCount
import com.mangamanhwa.app.data.QualityFilters
import com.mangamanhwa.app.data.SearchMode
import com.mangamanhwa.app.data.Settings
import com.mangamanhwa.app.data.SourceOutcome
import com.mangamanhwa.app.data.SourcePlan
import com.mangamanhwa.app.data.fanOut
import com.mangamanhwa.app.data.extensions.ExtIds
import com.mangamanhwa.app.data.extensions.ExtOp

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
    /** Mejor cobertura ya comprobada de cada tarjeta agrupada («hasta 120 · incompleta»), sin consultas nuevas. */
    val groupNotes: Map<String, String> = emptyMap(),
    /** Posición en los resultados de MangaDex (incluye las obras ocultas por no tener capítulos). */
    val nextOffset: Int = 0,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val error: String? = null,
    /** El usuario confirmó su edad en Ajustes: se muestra el botón "+18". */
    val adult: Boolean = false,
    /** Selector +18 en «Todos» o «Solo +18» (en «Excluir +18» en una instalación nueva; luego se recuerda). */
    val showAdult: Boolean = false,
    /** Selector +18 en «Solo +18». */
    val onlyAdult: Boolean = false,
    /** Filtros de la fuente de extensión elegida (null si no tiene o aún no se han cargado). */
    val extFilters: FilterList? = null,
    /** Cambia cada vez que se tocan los filtros (son objetos que se modifican en el sitio). */
    val filtersVersion: Int = 0,
    val filtersApplied: Boolean = false,
    /** Recuento de fuentes de la consulta en curso o de la última (con resultados, sin, con error, pendientes). */
    val count: FanoutCount = FanoutCount(),
    /** Modalidad de los resultados que se ven (la exhaustiva solo si se pidió para esta búsqueda). */
    val mode: SearchMode = SearchMode.EXTENDED,
    /** Fuentes que se consultan en la modalidad actual y en la exhaustiva (sin MangaDex). */
    val targetTotal: Int = 0,
    val exhaustiveTotal: Int = 0,
    /** El usuario eligió proveedores principales o secundarios en Ajustes. */
    val tiersConfigured: Boolean = false,
    /** Ajustes de filtrado (calidad y modo estricto del +18). */
    val quality: QualityFilters = QualityFilters(),
    val strict: Boolean = false,
    /** Obras cuya portada no cargó en esta sesión. */
    val brokenCovers: Set<String> = emptySet(),
    /** Explicación de cuántas fuentes se consultan (al pedirla). */
    val breakdown: com.mangamanhwa.app.data.SourceBreakdown? = null,
    /** Prioridad o formato que el usuario dio a cada fuente (Ajustes → Fuentes de búsqueda). */
    val sourceTiers: Map<Long, com.mangamanhwa.app.data.SourceTier> = emptyMap(),
    /** Fuentes que el usuario no quiso marcar como de formato incompatible en esta sesión. */
    val formatHintsDismissed: Set<Long> = emptySet(),
) {
    /** Siguen llegando resultados de otras fuentes. */
    val searchingMore: Boolean get() = count.running

    /** Se puede ampliar la búsqueda a todas las fuentes compatibles (solo si se pide). */
    val canSearchExhaustive: Boolean
        get() = source == SOURCE_ALL && query.isNotBlank() && mode != SearchMode.EXHAUSTIVE && exhaustiveTotal > targetTotal

    val isExtSource: Boolean get() = source != SOURCE_MANGADEX && source != SOURCE_ALL

    /** Los filtros de tipo, estado y géneros son de MangaDex. */
    val showsMangaDexFilters: Boolean get() = !isExtSource

    /** Se está mostrando contenido para adultos ahora mismo. */
    val adultNow: Boolean get() = adult && showAdult

    /** Posición del selector +18. */
    val adultFilter: com.mangamanhwa.app.data.AdultFilter
        get() = when {
            !adultNow -> com.mangamanhwa.app.data.AdultFilter.EXCLUDE
            onlyAdult -> com.mangamanhwa.app.data.AdultFilter.ONLY
            else -> com.mangamanhwa.app.data.AdultFilter.ALL
        }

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
    /** Recuento final de fuentes (solo al consultar varias). */
    val count: FanoutCount = FanoutCount(),
)

class ExploreViewModel(
    private val repository: MangaRepository,
    private val settings: SettingsRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(ExploreState())
    val state: StateFlow<ExploreState> = _state.asStateFlow()

    private var searchJob: Job? = null

    /**
     * Posición de la lista de resultados. Vive aquí (no en la pantalla) para que al volver de una ficha
     * se siga en el mismo sitio; cada búsqueda o filtro nuevo ([gridFor] con otra clave) empieza arriba.
     */
    private var gridKey: Any? = null
    private var grid = androidx.compose.foundation.lazy.grid.LazyGridState()

    fun gridFor(key: Any): androidx.compose.foundation.lazy.grid.LazyGridState {
        if (key != gridKey) {
            gridKey = key
            grid = androidx.compose.foundation.lazy.grid.LazyGridState()
        }
        return grid
    }

    /** El usuario ya bajó por los resultados: lo que llega no debe mover lo que está viendo. */
    private val scrolled: Boolean get() = grid.firstVisibleItemIndex > 0

    /** Por dónde va MangaDex al mezclar todas las fuentes. */
    private var allMangaDexOffset = 0
    private var allMangaDexDone = false

    /** Extensiones que ya no tienen más páginas al mezclar todas las fuentes. */
    private val exhaustedSources = HashSet<Long>()

    /** Comprobación de las obras de extensiones que se ven (+18, país). */
    val extMeta get() = repository.extMeta

    /** Formatos corregidos a mano o guardados en la identidad de las obras. */
    val formats get() = repository.formats
    val malMeta get() = repository.malMeta

    /**
     * Cómo responde cada fuente en esta sesión: las que fallan o se pasan de tiempo dos veces
     * seguidas ya no se consultan al buscar en todas (con 200 extensiones, unas pocas lentas
     * retrasaban todo), y las más rápidas se consultan primero.
     */
    private val sourceFailures = ConcurrentHashMap<Long, Failures>()

    /** Fallos seguidos de una fuente en esta sesión y cuándo fue el último. */
    private data class Failures(val count: Int, val at: Long)

    /**
     * Fallos seguidos que cuentan ahora: si la extensión volvió a responder bien después (por ejemplo, al
     * "Volver a comprobar" en Extensiones), ya no cuentan y la fuente vuelve sin reiniciar Shiori.
     */
    private fun failuresOf(id: Long): Int =
        sourceFailures[id]?.takeIf { it.at > repository.extensions.lastOkAt(id) }?.count ?: 0
    private val sourceLatency = ConcurrentHashMap<Long, Long>()

    /** Fuentes de "Todas las fuentes" sin búsqueda, en el orden en que se van consultando. */
    private var browseOrder: List<SourceInfo> = emptyList()

    /** Referencias ya vinculadas a una obra de Shiori (se lee al empezar cada búsqueda). */
    @Volatile private var refIndex: Map<String, String> = emptyMap()
    private val identityOf: (String) -> String? = { refIndex[it] }

    /**
     * Formato según la propia fuente (sus etiquetas y las correcciones hechas en ella), para no juntar manga
     * y manhwa del mismo título ni la novela con el cómic. No se hereda el de la obra de la biblioteca a la
     * que esté vinculada ni el que dio MangaDex buscando el título (auditoría v1.0.74 §2).
     */
    private val formatOf: (String) -> com.mangamanhwa.app.data.WorkFormat? = { id ->
        repository.formats.own(id, repository.extMeta.known.value[id]?.ownFormat)
    }

    /** Agrupa lo que se va cargando al explorar sin búsqueda (se reinicia en cada carga nueva). */
    private var browseGrouper = WorkGrouper(identityOf, formatOf = formatOf)

    private var notesJob: Job? = null

    /**
     * La mejor cobertura ya comprobada de cada tarjeta agrupada: solo lo guardado (memoria y base de
     * datos), nunca una consulta nueva por cada resultado (auditoría v1.0.62 §6).
     */
    private fun refreshGroupNotes() {
        val items = _state.value.items
        notesJob?.cancel()
        notesJob = viewModelScope.launch {
            val groups = items.mapNotNull { m ->
                val others = ResultGroups.othersOf(m.id)
                if (others.isEmpty()) null else m.id to (listOf(m.id) + others.map { it.manga.id })
            }
            if (groups.isEmpty()) return@launch
            val cached = runCatching { repository.coverage.cached(groups.flatMap { it.second }.distinct()) }.getOrDefault(emptyMap())
            val notes = groups.mapNotNull { (id, refs) ->
                com.mangamanhwa.app.data.works.groupCoverageNote(refs.map { cached[it] })?.let { id to it }
            }.toMap()
            _state.update { it.copy(groupNotes = notes) }
        }
    }

    /** Cambia con cada búsqueda nueva, para no mezclar resultados parciales de una anterior. */
    private var generation = 0

    /** Ajustes al momento (modalidad, prioridades de fuentes, filtros). */
    private var prefs = Settings()

    /** Ya se hizo la primera carga (antes se esperaba a saber qué extensiones hay). */
    private var started = false

    /** Comprobaciones en segundo plano (+18, formato, capítulos) de los resultados de la búsqueda actual. */
    private var background = newBackground()

    private fun newBackground() = kotlinx.coroutines.CoroutineScope(viewModelScope.coroutineContext + SupervisorJob(viewModelScope.coroutineContext[Job]))
    private val queued = HashSet<String>()

    init {
        loadGenres()
        viewModelScope.launch {
            ExploreRequests.genre.collect { id -> if (id != null && started) takeGenreRequest() }
        }
        viewModelScope.launch {
            ContentPrefs.onlyAdult.collect { only ->
                val previous = _state.value
                if (previous.onlyAdult == only) return@collect
                _state.update { it.copy(onlyAdult = only) }
                // Cambian las clasificaciones que se piden a MangaDex: se vuelve a buscar.
                if (started && previous.adultNow) reload() else if (started) queueChecks(_state.value.items)
            }
        }
        viewModelScope.launch {
            combine(ContentPrefs.adult, ContentPrefs.showAdult) { adult, show -> adult to (adult && show) }.collect { (adult, show) ->
                val previous = _state.value
                if (previous.adult == adult && previous.showAdult == show) return@collect
                val wasShowing = previous.adultNow
                _state.update { it.withAdult(adult, show) }
                // Solo hace falta recargar si cambia la fuente; el +18 se aplica sobre lo ya cargado (sin reordenar).
                if (started && previous.source != _state.value.source) reload()
                else if (started && wasShowing != _state.value.adultNow) refreshForAdult()
            }
        }
        viewModelScope.launch {
            // Se espera (poco) a saber qué extensiones hay y a los ajustes: así la primera carga ya es la
            // buena y no se repite (antes se cargaba MangaDex y enseguida otra vez con todas las fuentes).
            runCatching { onSettings(settings.current()) }
            withTimeoutOrNull(STARTUP_WAIT_MS) { repository.extensions.ready.first { it } }
            launch { settings.settings.collect { onSettings(it) } }
            repository.extensions.sources.collect { sources -> onSources(sources) }
        }
    }

    private fun onSettings(new: Settings) {
        val old = prefs
        prefs = new
        _state.update {
            it.copy(
                quality = new.quality,
                strict = new.adultMode == AdultMode.STRICT,
                tiersConfigured = SourcePlan.configured(new.sourceTiers),
                sourceTiers = new.sourceTiers,
            )
        }
        if (!started) return
        // Fuentes marcadas como de formato incompatible o mixtas: sus obras se quitan de lo que se ve sin
        // repetir la búsqueda (la próxima ya no las consulta).
        val onlyFormatMarks = old.searchMode == new.searchMode && old.sourceTiers != new.sourceTiers &&
            (old.sourceTiers.keys + new.sourceTiers.keys).all { id ->
                val before = old.sourceTiers[id]
                val after = new.sourceTiers[id]
                before == after || (before.isFormatMark() && after.isFormatMark())
            }
        if (onlyFormatMarks) {
            val dropped = new.sourceTiers.filterValues { it == com.mangamanhwa.app.data.SourceTier.INCOMPATIBLE }.keys
            _state.update { st -> st.copy(items = st.items.filterNot { ExtIds.sourceId(it.id) in dropped }) }
            return
        }
        val s = _state.value
        val planChanged = old.searchMode != new.searchMode || old.sourceTiers != new.sourceTiers
        if (s.source == SOURCE_ALL && planChanged && s.mode != SearchMode.EXHAUSTIVE) reload(debounceMs = 300)
        else queueChecks(s.items)
    }

    private fun onSources(sources: List<SourceInfo>) {
        val previous = _state.value
        if (!started) {
            started = true
            // Con extensiones, por defecto se busca en todas las fuentes a la vez.
            _state.update {
                it.copy(allSources = sources, source = if (sources.isNotEmpty()) SOURCE_ALL else SOURCE_MANGADEX)
                    .withAdult(it.adult, it.showAdult)
            }
            // Si se llega desde un género de Inicio, se muestra ese género (y solo se carga una vez).
            if (!takeGenreRequest()) reload()
            return
        }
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
            // Cambió el estado de alguna (se recuperó, se suspendió): el número de fuentes se pone al día
            // sin repetir la búsqueda (la que está en curso sigue con las que empezó).
            !now.count.running -> _state.update {
                it.copy(targetTotal = plan(it, it.mode).size, exhaustiveTotal = plan(it, SearchMode.EXHAUSTIVE).size)
            }
        }
    }

    /**
     * Cambió el botón +18: lo ya cargado se vuelve a filtrar en pantalla sin reordenar. Solo se vuelve a
     * pedir a MangaDex (que filtra en su servidor) si se está viendo MangaDex o todas las fuentes.
     */
    private fun refreshForAdult() {
        val s = _state.value
        if (s.source == SOURCE_MANGADEX || s.source == SOURCE_ALL) reload() else queueChecks(s.items)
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

    /** Selector +18 de Explorar (se recuerda al volver a abrir Shiori). */
    fun setAdultFilter(filter: com.mangamanhwa.app.data.AdultFilter) {
        if (!ContentPrefs.adult.value && filter != com.mangamanhwa.app.data.AdultFilter.EXCLUDE) return
        // Se aplica ya (sin esperar a que se guarde), en el mismo orden en que se leen.
        ContentPrefs.onlyAdult.value = filter == com.mangamanhwa.app.data.AdultFilter.ONLY
        ContentPrefs.showAdult.value = filter != com.mangamanhwa.app.data.AdultFilter.EXCLUDE
        viewModelScope.launch { settings.setAdultFilter(filter) }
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

    /** Busca en todas las fuentes compatibles (solo para esta búsqueda; nunca se hace sola). */
    fun searchExhaustive() {
        if (_state.value.query.isBlank()) return
        reload(exhaustive = true)
    }

    /** Rápida o ampliada (se recuerda). */
    fun setSearchMode(mode: SearchMode) {
        viewModelScope.launch { settings.setSearchMode(mode) }
        if (mode == prefs.searchMode && _state.value.mode != SearchMode.EXHAUSTIVE) return
        prefs = prefs.copy(searchMode = mode)
        reload()
    }

    /** Por qué se consultan esas fuentes (extensiones, idioma, preferencias, suspendidas…). */
    fun explainSources() {
        val s = _state.value
        val breakdown = com.mangamanhwa.app.data.SourceBreakdown.of(
            repository.extensions.summary(), s.sources, s.allSources, prefs.sourceTiers, repository.extensions::isSuspended,
        )
        _state.update { it.copy(breakdown = breakdown) }
    }

    fun dismissExplain() = _state.update { it.copy(breakdown = null) }

    /** El usuario confirma el formato de estas fuentes (incompatible o mixta). */
    fun markSources(ids: Collection<Long>, tier: com.mangamanhwa.app.data.SourceTier) {
        viewModelScope.launch { ids.forEach { settings.setSourceTier(it, tier) } }
    }

    /** No marcar estas fuentes (no se vuelve a preguntar en esta sesión). */
    fun dismissFormatHints(ids: Collection<Long>) = _state.update { it.copy(formatHintsDismissed = it.formatHintsDismissed + ids) }

    /** La portada de una obra no cargó (se busca otra o, con el filtro de calidad, se oculta). */
    fun onCoverError(id: String) = _state.update { it.copy(brokenCovers = it.brokenCovers + id) }

    fun reload(debounceMs: Long = 0, exhaustive: Boolean = false) {
        searchJob?.cancel()
        background.coroutineContext[Job]?.cancel()
        background = newBackground()
        queued.clear()
        val gen = ++generation
        searchJob = viewModelScope.launch {
            if (debounceMs > 0) delay(debounceMs)
            // Resultados nuevos: la lista vuelve arriba (y lo que llegue se ordena por relevancia).
            gridKey = null
            grid = androidx.compose.foundation.lazy.grid.LazyGridState()
            _state.update {
                val mode = if (exhaustive) SearchMode.EXHAUSTIVE else prefs.searchMode
                it.copy(
                    loading = true,
                    // Si se estaba pidiendo la página siguiente de la búsqueda anterior, se cancela con ella.
                    loadingMore = false,
                    error = null,
                    items = emptyList(),
                    readable = emptyMap(),
                    captions = emptyMap(),
                    groupNotes = emptyMap(),
                    hasMore = false,
                    nextOffset = 0,
                    count = FanoutCount(),
                    mode = mode,
                    targetTotal = plan(it, mode).size,
                    exhaustiveTotal = plan(it, SearchMode.EXHAUSTIVE).size,
                )
            }
            val s = _state.value
            // Varias fuentes: lo que va llegando se muestra enseguida (sin esperar a las lentas).
            val publish: (Batch, FanoutCount) -> Unit = { batch, count ->
                if (gen == generation) {
                    _state.update {
                        val show = batch.items.isNotEmpty()
                        it.copy(
                            items = if (show) stableOrder(it.items, batch.items.map { p -> p.first }.distinctBy { m -> m.id }, scrolled) else it.items,
                            readable = if (show) batch.items.readableMap() else it.readable,
                            captions = if (show) batch.captions else it.captions,
                            loading = it.loading && !show,
                            count = count,
                        )
                    }
                    if (batch.items.isNotEmpty()) queueChecks(_state.value.items)
                }
            }
            try {
                val batch = when {
                    s.source == SOURCE_ALL && s.query.isNotBlank() -> fetchAll(s, publish)
                    s.source == SOURCE_ALL && s.sources.isNotEmpty() -> fetchAllBrowse(s, 0, publish)
                    else -> fetch(s, offset = 0, known = emptySet())
                }
                _state.update {
                    it.copy(
                        items = stableOrder(it.items, batch.items.map { p -> p.first }.distinctBy { m -> m.id }, scrolled),
                        readable = batch.items.readableMap(),
                        captions = batch.captions,
                        nextOffset = batch.nextOffset,
                        hasMore = batch.hasMore,
                        loading = false,
                        count = batch.count,
                    )
                }
                queueChecks(_state.value.items)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, error = e.toUserMessage()) }
            }
        }
    }

    fun loadMore() {
        val s = _state.value
        if (s.loading || s.loadingMore || !s.hasMore) return
        val gen = generation
        searchJob = viewModelScope.launch {
            _state.update { it.copy(loadingMore = true) }
            val before = s.items
            // "Todas las fuentes": lo nuevo se va añadiendo al final según llega.
            val publish: (Batch, FanoutCount) -> Unit = { batch, count ->
                if (gen == generation && batch.items.isNotEmpty()) {
                    _state.update { current ->
                        current.copy(
                            items = (before + batch.items.map { it.first }).distinctBy { it.id },
                            captions = s.captions + batch.captions,
                            readable = s.readable + batch.items.readableMap(),
                            count = count,
                        )
                    }
                }
            }
            try {
                val batch = if (s.source == SOURCE_ALL && s.query.isBlank() && s.sources.isNotEmpty()) {
                    fetchAllBrowse(s, s.nextOffset, publish)
                } else {
                    fetch(s, offset = s.nextOffset, known = s.items.map { it.id }.toSet())
                }
                _state.update { current ->
                    current.copy(
                        // Una misma obra dos veces cerraba la app (la cuadrícula exige ids únicos).
                        items = (before + batch.items.map { it.first }).distinctBy { it.id },
                        readable = s.readable + batch.items.readableMap(),
                        captions = s.captions + batch.captions,
                        nextOffset = batch.nextOffset,
                        hasMore = batch.hasMore,
                        loadingMore = false,
                        count = if (batch.count.total > 0) batch.count else current.count,
                    )
                }
                queueChecks(_state.value.items)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                _state.update { it.copy(loadingMore = false) }
            }
        }
    }

    /**
     * Comprobaciones en segundo plano de las obras de extensiones que no se pueden dejar para cuando se
     * ven: con el modo estricto, «Solo +18» o los filtros de calidad, las que aún no se han comprobado no se muestran
     * (y nunca llegarían a verse). Pocas a la vez (los límites están en [com.mangamanhwa.app.data.extensions.ExtMetaStore])
     * y como mucho [MAX_BACKGROUND_CHECKS] por búsqueda.
     */
    private fun queueChecks(items: List<Manga>) {
        refreshGroupNotes()
        val s = _state.value
        // «Solo +18» también: una obra sin comprobar no se muestra hasta saber que es para adultos.
        val needMeta = (s.strict && !s.adultNow) || (s.adultNow && s.onlyAdult) || s.quality.hideUnknownFormat
        val needChapters = s.quality.hideUnchecked
        // «Solo +18» con obras de MangaDex «eróticas»: MyAnimeList decide (por su número, pocas y una vez).
        if (s.adultNow && s.onlyAdult) {
            items.asSequence()
                .filter { !ExtIds.isExt(it.id) && it.adult && it.malId != null && "mal:${it.malId}" !in queued }
                .take((MAX_BACKGROUND_CHECKS - queued.size).coerceAtLeast(0))
                .forEach { m ->
                    queued += "mal:${m.malId}"
                    background.launch { runCatching { repository.malMeta.get(m.malId!!) } }
                }
        }
        if (!needMeta && !needChapters) return
        items.asSequence()
            .filter { ExtIds.isExt(it.id) && it.id !in queued }
            .take((MAX_BACKGROUND_CHECKS - queued.size).coerceAtLeast(0))
            .forEach { m ->
                queued += m.id
                background.launch {
                    try {
                        if (needMeta) repository.extMeta.check(m)
                        if (needChapters) repository.extMeta.checkChapters(m)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Queda como "sin comprobar".
                    }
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
        s.source == SOURCE_ALL && s.query.isNotBlank() -> fetchAll(s) { _, _ -> }
        // Con filtros de MangaDex también se piden las extensiones: se filtran en el móvil (LocalFilters).
        s.source == SOURCE_ALL && s.sources.isNotEmpty() -> fetchAllBrowse(s, offset) { _, _ -> }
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

    /** Las fuentes de extensión que se consultan en [mode] (ver [SourcePlan]). */
    private fun plan(s: ExploreState, mode: SearchMode): List<SourceInfo> = SourcePlan.targets(
        s.sources,
        prefs.sourceTiers,
        mode,
        // Las que fallan en esta sesión van al final (y no entran en las 6 o 20 de la rápida y la ampliada
        // sin proveedores elegidos), pero no se quitan: solo se saltan las suspendidas.
        rank = { (if (failuresOf(it.id) >= MAX_FAILURES) FAILING_PENALTY_MS else 0L) + (sourceLatency[it.id] ?: UNKNOWN_LATENCY_MS) },
        skip = { repository.extensions.isSuspended(it.id) },
    )

    /** Mide lo que tarda una fuente (las rápidas se consultan primero en esta sesión). */
    private suspend fun <T> timed(id: Long, call: suspend () -> T): T {
        val start = System.currentTimeMillis()
        val result = call()
        sourceLatency[id] = System.currentTimeMillis() - start
        return result
    }

    /**
     * Anota cómo respondió cada fuente: las que fallan o no responden dos veces seguidas pasan al final
     * en esta sesión (hasta que vuelvan a responder). Si no respondió ninguna, lo más probable es que no
     * haya internet y no es culpa de las fuentes.
     */
    private fun noteOutcomes(outcomes: Map<Long, Boolean>) {
        if (outcomes.values.none { it }) return
        val now = System.currentTimeMillis()
        outcomes.forEach { (id, ok) ->
            if (ok) sourceFailures.remove(id) else sourceFailures[id] = Failures(failuresOf(id) + 1, now)
        }
    }

    /** La fuente aún puede dar más resultados en "Todas las fuentes". */
    private fun browsable(id: Long) = id !in exhaustedSources && failuresOf(id) < MAX_FAILURES

    /** Cómo quedó MangaDex en el recuento (cuenta como una fuente más). */
    private fun mangaDexCount(result: Result<Batch>?): FanoutCount = when {
        result == null -> FanoutCount(total = 1)
        result.isFailure -> FanoutCount(total = 1, failed = 1)
        result.getOrNull()?.items.isNullOrEmpty() -> FanoutCount(total = 1, empty = 1)
        else -> FanoutCount(total = 1, withResults = 1)
    }

    /**
     * Busca a la vez en MangaDex y en las extensiones de la modalidad elegida y junta las obras repetidas
     * (mismo título): se muestra una sola vez, indicando en cuántas fuentes está. [publish] recibe los
     * resultados parciales y el recuento según llegan.
     */
    private suspend fun fetchAll(s: ExploreState, publish: (Batch, FanoutCount) -> Unit): Batch = coroutineScope {
        val query = s.query.trim()
        refIndex = runCatching { repository.works.refIndex() }.getOrDefault(emptyMap())
        val targets = plan(s, s.mode)
        val byId = targets.associateBy { it.id }
        var md: Result<Batch>? = null
        val ext = ArrayList<Pair<SourceInfo, Result<ExtPage>>>()
        val outcomes = HashMap<Long, Boolean>()
        var extCount = FanoutCount(total = targets.size)
        var lastPublish = 0L
        var flushPending = false
        fun counted() = extCount + mangaDexCount(md)
        fun schedule(force: Boolean) {
            // El contador al momento; la lista como mucho cada [PUBLISH_EVERY_MS] (juntar es costoso).
            publish(Batch(emptyList(), 0, false), counted())
            if (flushPending) return
            flushPending = true
            launch {
                val wait = PUBLISH_EVERY_MS - (System.currentTimeMillis() - lastPublish)
                if (!force && wait > 0) delay(wait)
                flushPending = false
                lastPublish = System.currentTimeMillis()
                val snapshotMd = md
                val snapshotExt = ext.toList()
                publish(withContext(Dispatchers.Default) { mergeAll(query, snapshotMd, snapshotExt, identityOf, formatOf) }, counted())
            }
        }
        val mangaDex = launch {
            val r = runCatching { fetchMangaDex(s, 0, emptySet()) }
            if (r.exceptionOrNull() is kotlinx.coroutines.CancellationException) return@launch
            md = r
            schedule(force = true)
        }
        // La exhaustiva (pedida por el usuario) tiene más margen: son muchas más fuentes.
        val exhaustive = s.mode == SearchMode.EXHAUSTIVE
        extCount = fanOut(
            targets.map { it.id },
            if (exhaustive) EXHAUSTIVE_PARALLEL else EXT_PARALLEL,
            perSourceMs = { ALL_SEARCH_SOURCE_MS },
            totalMs = if (exhaustive) EXHAUSTIVE_TOTAL_MS else ALL_SEARCH_TOTAL_MS,
            isEmpty = { page: ExtPage -> page.items.isEmpty() },
            call = { id -> timed(id) { repository.extensions.search(id, query, 1) } },
        ) { id, outcome, count ->
            extCount = count
            val src = byId.getValue(id)
            when (outcome) {
                is SourceOutcome.Ok -> {
                    ext += src to Result.success(outcome.value)
                    outcomes[id] = true
                }
                is SourceOutcome.Failed -> {
                    ext += src to Result.failure(outcome.error)
                    outcomes[id] = false
                }
                SourceOutcome.TimedOut -> {
                    repository.extensions.timedOut(id, ExtOp.SEARCH, ALL_SEARCH_SOURCE_MS)
                    outcomes[id] = false
                }
            }
            val found = (outcome as? SourceOutcome.Ok)?.value?.items?.isNotEmpty() == true
            schedule(force = found && ext.count { it.second.isSuccess } <= 3)
        }
        mangaDex.join()
        noteOutcomes(outcomes)

        val result = withContext(Dispatchers.Default) { mergeAll(query, md, ext, identityOf, formatOf) }
        if (result.items.isEmpty() && md?.isSuccess != true && ext.none { it.second.isSuccess }) {
            throw md?.exceptionOrNull() ?: ext.firstNotNullOfOrNull { it.second.exceptionOrNull() }
                ?: java.io.IOException("Ninguna fuente respondió a tiempo.")
        }
        Batch(result.items, 0, false, result.captions, count = counted())
    }

    /**
     * "Todas las fuentes" sin búsqueda: populares (o recientes) de MangaDex y de las extensiones de la
     * modalidad elegida (nunca la exhaustiva), intercaladas. Cada carga consulta un grupo de [BROWSE_GROUP]
     * extensiones (y se va rotando). Lo que llega se muestra enseguida y se añade al final, sin mover lo que
     * ya se ve. [offset] cuenta las cargas.
     */
    private suspend fun fetchAllBrowse(s: ExploreState, offset: Int, publish: (Batch, FanoutCount) -> Unit): Batch = coroutineScope {
        if (offset == 0) {
            refIndex = runCatching { repository.works.refIndex() }.getOrDefault(emptyMap())
            allMangaDexOffset = 0
            allMangaDexDone = false
            exhaustedSources.clear()
            // El orden se fija al empezar: así cada fuente recibe sus páginas en orden (1, 2, 3...).
            browseOrder = plan(s, if (s.mode == SearchMode.QUICK) SearchMode.QUICK else SearchMode.EXTENDED)
        }
        val groups = browseOrder.chunked(BROWSE_GROUP)
        val slots = groups.size.coerceAtLeast(1)
        // Lo ya mostrado no se repite: la misma obra en otra fuente suma una fuente a su tarjeta.
        if (offset == 0) browseGrouper = WorkGrouper(identityOf, formatOf = formatOf)
        val items = mutableListOf<Pair<Manga, Readability?>>()
        val captions = HashMap<String, String>()
        val arrived = ArrayList<Pair<String, List<Pair<Manga, Readability?>>>>()
        val outcomes = HashMap<Long, Boolean>()
        var load = offset
        var firstError: Throwable? = null
        var anyOk = false
        var done = FanoutCount()
        var extCount = FanoutCount()
        var mdCount = FanoutCount()
        var lastPublish = 0L
        var flushPending = false
        fun counted() = done + extCount + mdCount
        fun flush() {
            if (arrived.isNotEmpty()) {
                interleaveInto(arrived, items, captions, browseGrouper)
                arrived.clear()
            }
            lastPublish = System.currentTimeMillis()
            publish(Batch(items.toList(), load, true, captions.toMap()), counted())
        }
        fun schedule(force: Boolean) {
            if (force || System.currentTimeMillis() - lastPublish >= PUBLISH_EVERY_MS) {
                flush()
                return
            }
            publish(Batch(emptyList(), 0, false), counted())
            if (!flushPending) {
                flushPending = true
                launch {
                    delay(PUBLISH_EVERY_MS)
                    flushPending = false
                    flush()
                }
            }
        }
        // Si un grupo ya no tiene nada nuevo se pasa al siguiente, para no quedarse sin resultados.
        var tries = 0
        while (items.size < MIN_BATCH && tries < slots) {
            tries++
            val group = groups.getOrNull(load % slots).orEmpty().filter { browsable(it.id) }
            val page = load / slots + 1
            load++
            val byId = group.associateBy { it.id }
            extCount = FanoutCount(total = group.size)
            mdCount = if (allMangaDexDone) FanoutCount() else FanoutCount(total = 1)
            val mangaDex = if (allMangaDexDone) null else launch {
                val r = runCatching { fetchMangaDex(s, allMangaDexOffset, emptySet()) }
                if (r.exceptionOrNull() is kotlinx.coroutines.CancellationException) return@launch
                mdCount = mangaDexCount(r)
                r.getOrNull()?.let {
                    allMangaDexOffset = it.nextOffset
                    allMangaDexDone = !it.hasMore
                    anyOk = true
                    arrived += "MangaDex" to it.items
                }
                firstError = firstError ?: r.exceptionOrNull()
                schedule(force = items.isEmpty())
            }
            extCount = fanOut(
                group.map { it.id },
                EXT_PARALLEL,
                perSourceMs = { BROWSE_SOURCE_MS },
                totalMs = BROWSE_TOTAL_MS,
                isEmpty = { p: ExtPage -> p.items.isEmpty() },
                call = { id ->
                    timed(id) {
                        if (s.order == SortOrder.LATEST) repository.extensions.latest(id, page) else repository.extensions.popular(id, page)
                    }
                },
            ) { id, outcome, count ->
                extCount = count
                val src = byId.getValue(id)
                when (outcome) {
                    is SourceOutcome.Ok -> {
                        outcomes[id] = true
                        anyOk = true
                        if (!outcome.value.hasNextPage) exhaustedSources += id
                        arrived += src.name to outcome.value.items.map { it to null }
                    }
                    is SourceOutcome.Failed -> {
                        outcomes[id] = false
                        firstError = firstError ?: outcome.error
                    }
                    SourceOutcome.TimedOut -> {
                        outcomes[id] = false
                        repository.extensions.timedOut(id, ExtOp.SEARCH, BROWSE_SOURCE_MS)
                    }
                }
                schedule(force = items.isEmpty() && (outcome as? SourceOutcome.Ok)?.value?.items?.isNotEmpty() == true)
            }
            mangaDex?.join()
            done += extCount + mdCount
            extCount = FanoutCount()
            mdCount = FanoutCount()
            flush()
            if (allMangaDexDone && browseOrder.none { browsable(it.id) }) break
        }
        noteOutcomes(outcomes)
        if (items.isEmpty() && !anyOk) firstError?.let { throw it }
        val more = !allMangaDexDone || browseOrder.any { browsable(it.id) }
        Batch(items, load, more && (items.isNotEmpty() || offset == 0), captions, count = done)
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
            val page = repository.search(s.query, s.selectedGenres, s.kind, s.order, offset = next, status = s.status, ratings = ContentPrefs.searchRatings())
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
        /** Extensiones consultadas a la vez (el catálogo limita además a 8 en toda la app). */
        const val EXT_PARALLEL = 6
        /** Extensiones por cada carga de "Todas las fuentes". */
        const val BROWSE_GROUP = 8
        const val BROWSE_TOTAL_MS = 10_000L
        const val BROWSE_SOURCE_MS = 8_000L
        /** Al abrir Explorar se espera como mucho esto a saber qué extensiones hay (se leen sin ejecutarlas). */
        const val STARTUP_WAIT_MS = 2_500L
        /** Comprobaciones en segundo plano por búsqueda (modo estricto y filtros de calidad). */
        const val MAX_BACKGROUND_CHECKS = 120
        /** Buscando en todas: lo que una fuente tarde de más se descarta (las demás siguen). */
        const val ALL_SEARCH_SOURCE_MS = 10_000L
        const val ALL_SEARCH_TOTAL_MS = 30_000L
        const val EXHAUSTIVE_PARALLEL = 8
        const val EXHAUSTIVE_TOTAL_MS = 60_000L
        const val PUBLISH_EVERY_MS = 600L
        /** Fallos seguidos tras los que una fuente se salta al mezclar todas (en esta sesión). */
        const val MAX_FAILURES = 2
        const val UNKNOWN_LATENCY_MS = 4_000L
        const val FAILING_PENALTY_MS = 1_000_000L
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

/**
 * Añade al final de [items] lo que trajo cada fuente ([lanes]), tomando una obra de cada una por turnos
 * y sin repetir obras ya vistas (por id o por título). Lo que ya estaba no se mueve.
 */
/**
 * Orden de los resultados que van llegando. Mientras el usuario está arriba del todo se reordenan por
 * relevancia; si ya bajó ([frozen]), lo que ya se ve conserva su orden (con sus datos al día) y lo nuevo se
 * añade al final, para que la posición visible no salte.
 */
internal fun stableOrder(shown: List<Manga>, fresh: List<Manga>, frozen: Boolean): List<Manga> {
    if (!frozen || shown.isEmpty()) return fresh
    val byId = fresh.associateBy { it.id }
    val kept = shown.mapNotNull { byId[it.id] }
    val keptIds = kept.mapTo(HashSet()) { it.id }
    return kept + fresh.filter { it.id !in keptIds }
}

internal fun interleaveInto(
    lanes: List<Pair<String, List<Pair<Manga, Readability?>>>>,
    items: MutableList<Pair<Manga, Readability?>>,
    captions: MutableMap<String, String>,
    grouper: WorkGrouper,
) {
    val longest = lanes.maxOfOrNull { it.second.size } ?: 0
    for (i in 0 until longest) {
        lanes.forEach { (name, list) ->
            val pair = list.getOrNull(i) ?: return@forEach
            val placed = grouper.add(pair.first, name) ?: return@forEach
            // La misma obra en otra fuente no se repite: su tarjeta cuenta una fuente más.
            if (placed.isNew) items += pair
            groupCaption(grouper.group(placed.groupId)?.sources.orEmpty())?.let { captions[placed.groupId] = it }
        }
    }
    ResultGroups.remember(grouper.groups())
}

/**
 * Junta los resultados de MangaDex y de las extensiones: una tarjeta por obra equivalente (ver
 * [WorkGrouper]), con el número de fuentes que la tienen. Ninguna entrada se pierde: los grupos quedan en
 * [ResultGroups] para la ficha.
 */
internal fun mergeAll(
    query: String,
    md: Result<Batch>?,
    ext: List<Pair<SourceInfo, Result<ExtPage>>>,
    identityOf: (String) -> String? = { null },
    formatOf: (String) -> com.mangamanhwa.app.data.WorkFormat? = { null },
): Batch {
    val grouper = WorkGrouper(identityOf, md?.getOrNull()?.aliases.orEmpty(), formatOf)
    val readability = HashMap<String, Readability?>()
    md?.getOrNull()?.items?.forEach { (m, r) -> if (grouper.add(m, "MangaDex")?.isNew == true) readability[m.id] = r }
    ext.forEach { (src, result) -> result.getOrNull()?.items?.forEach { grouper.add(it, src.name) } }
    val groups = grouper.groups()
    ResultGroups.remember(groups)
    val captions = groups.mapNotNull { g -> groupCaption(g.sources)?.let { g.members.first().manga.id to it } }.toMap()
    val items = groups.map { g -> g.shown to readability[g.shown.id] }
    // Lo que mejor coincide con lo escrito va primero, venga de la fuente que venga.
    return Batch(items.rankedFor(query) { it.first }, 0, hasMore = false, captions = captions)
}

/** Sin marca, incompatible o mixta (cambiar entre ellas no cambia qué fuentes son principales o secundarias). */
private fun com.mangamanhwa.app.data.SourceTier?.isFormatMark() =
    this == null || this == com.mangamanhwa.app.data.SourceTier.NORMAL ||
        this == com.mangamanhwa.app.data.SourceTier.INCOMPATIBLE || this == com.mangamanhwa.app.data.SourceTier.MIXED

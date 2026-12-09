package com.mangamanhwa.app.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mangamanhwa.app.data.Discovery
import com.mangamanhwa.app.data.Genre
import com.mangamanhwa.app.data.HomeFeed
import com.mangamanhwa.app.data.HomeSection
import com.mangamanhwa.app.data.LastRead
import com.mangamanhwa.app.data.Manga
import com.mangamanhwa.app.data.MangaRepository
import com.mangamanhwa.app.data.ReadingStatus
import com.mangamanhwa.app.data.Settings
import com.mangamanhwa.app.data.SettingsRepository
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.ui.explore.toUserMessage
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HomeFeedState(
    val feed: HomeFeed? = null,
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val error: String? = null,
)

/** Una fila de "Descubrimiento inteligente". */
data class DiscoveryState(
    val selected: Discovery = Discovery.FOR_YOU,
    val items: List<Manga> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
    /** Cambia con cada "Sorpréndeme" para que salga algo distinto. */
    val seed: Int = 0,
)

/** Cuántas obras hay de cada estado en la biblioteca (sección "Mi lista"). */
data class MyListSummary(val total: Int, val byStatus: List<Pair<ReadingStatus, Int>>)

class HomeViewModel(
    private val repository: MangaRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {
    private val _feed = MutableStateFlow(HomeFeedState())
    val feed: StateFlow<HomeFeedState> = _feed.asStateFlow()

    private val _discovery = MutableStateFlow(DiscoveryState())
    val discovery: StateFlow<DiscoveryState> = _discovery.asStateFlow()

    private val _genres = MutableStateFlow<List<Genre>>(emptyList())
    val genres: StateFlow<List<Genre>> = _genres.asStateFlow()

    val settings: StateFlow<Settings> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, Settings())

    val lastRead: StateFlow<List<LastRead>> = repository.observeLastRead()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // Solo mientras se ve Inicio (antes se vigilaba la biblioteca aunque se estuviera en otra pantalla).
    private val library: StateFlow<List<LibraryEntity>> = repository.observeLibrary()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Obras de la biblioteca con la etiqueta "NUEVO" hoy (hasta medianoche), las más recientes primero. */
    val libraryNews: StateFlow<List<LibraryEntity>> = combine(library, com.mangamanhwa.app.data.Today.day) { list, day ->
        list.filter { com.mangamanhwa.app.data.NewLabel.count(it, day.date, day.zone) > 0 }
            .sortedByDescending { it.newMarkAt ?: it.updatedAt }
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Obras de la biblioteca con todas sus referencias (para el botón "Mi lista" de los destacados). */
    val libraryIds: StateFlow<Set<String>> = repository.observeLibraryIds()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    val myList: StateFlow<MyListSummary> = combine(library, settings) { list, s ->
        val counts = list.groupingBy { ReadingStatus.from(it.status) }.eachCount()
        MyListSummary(list.size, s.statusOrder.map { it to (counts[it] ?: 0) })
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MyListSummary(0, emptyList()))

    private var discoveryJob: Job? = null

    init {
        // Lo último que se vio aparece al momento; mientras, se pide lo nuevo.
        viewModelScope.launch {
            val saved = repository.savedHomeFeed()
            if (saved != null && _feed.value.feed == null) {
                _feed.update { it.copy(feed = saved, loading = false) }
            }
        }
        load(refresh = false)
        viewModelScope.launch {
            runCatching { repository.genres() }.onSuccess { list -> _genres.value = list }
        }
    }

    fun refresh() {
        if (_feed.value.refreshing) return
        viewModelScope.launch {
            _feed.update { it.copy(refreshing = true) }
            launch { runCatching { repository.checkUpdates() } }
            load(refresh = true).join()
            _feed.update { it.copy(refreshing = false) }
        }
    }

    fun retry() = load(refresh = true)

    fun selectDiscovery(kind: Discovery) {
        val current = _discovery.value
        // Volver a tocar "Sorpréndeme" trae otra selección.
        val seed = if (kind == Discovery.SURPRISE && current.selected == kind) current.seed + 1 else current.seed
        if (kind == current.selected && kind != Discovery.SURPRISE && current.error == null && discoveryJob != null) return
        _discovery.update { it.copy(selected = kind, seed = seed) }
        loadDiscovery()
    }

    fun retryDiscovery() = loadDiscovery()

    /** La fila de descubrimiento se carga al mostrarse (si el usuario la ocultó, no se pide nada). */
    fun ensureDiscovery() {
        if (discoveryJob == null) loadDiscovery()
    }

    /**
     * Añade una obra destacada a "Plan para leer". Si ya estaba en la biblioteca no se toca
     * (así un toque sin querer nunca borra una obra que se está leyendo).
     */
    fun addToLibrary(manga: Manga) {
        if (manga.id in libraryIds.value) return
        viewModelScope.launch { runCatching { repository.setStatus(manga, ReadingStatus.PLANNED) } }
    }

    fun saveLayout(order: List<HomeSection>, hidden: Set<HomeSection>) {
        viewModelScope.launch { settingsRepository.setHomeLayout(order, hidden) }
    }

    private fun loadDiscovery() {
        discoveryJob?.cancel()
        val (kind, seed) = _discovery.value.let { it.selected to it.seed }
        discoveryJob = viewModelScope.launch {
            _discovery.update { it.copy(loading = true, error = null, items = emptyList()) }
            // Primero los destacados: así lo de arriba aparece antes y no se pide todo a la vez a MangaDex.
            _feed.first { !it.loading }
            val quality = settingsRepository.current().quality
            runCatching { repository.discover(kind, seed) }
                // Descubrir viene de MangaDex (ya sin obras sin capítulos en español): falta el filtro de portada.
                .map { items -> if (quality.hideNoCover) items.filter { !it.coverUrl.isNullOrBlank() } else items }
                .onSuccess { items -> _discovery.update { it.copy(items = items, loading = false) } }
                .onFailure { e ->
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    _discovery.update { it.copy(loading = false, error = e.toUserMessage()) }
                }
        }
    }

    private fun load(refresh: Boolean) = viewModelScope.launch {
        if (_feed.value.feed == null) _feed.update { it.copy(loading = true, error = null) }
        runCatching { repository.homeFeed(refresh) }
            .onSuccess { feed -> _feed.update { it.copy(feed = feed, loading = false, refreshing = false, error = null) } }
            .onFailure { e ->
                if (e is kotlinx.coroutines.CancellationException) throw e
                // Con el Inicio guardado a la vista, un fallo de red no lo tapa.
                _feed.update {
                    it.copy(loading = false, refreshing = false, error = if (it.feed == null) e.toUserMessage() else null)
                }
            }
    }
}

package com.mangamanhwa.app.ui.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mangamanhwa.app.data.MangaRepository
import com.mangamanhwa.app.data.ReadingStatus
import com.mangamanhwa.app.data.SettingsRepository
import com.mangamanhwa.app.data.kindOf
import com.mangamanhwa.app.data.local.ChapterProgressEntity
import com.mangamanhwa.app.data.local.HistoryEntity
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.ui.explore.normalizeTitle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

enum class LibrarySort(val label: String) {
    UPDATED("Actualizados recientemente"),
    TITLE("Título A–Z"),
    ADDED("Añadidos recientemente"),
}

enum class KindFilter(val label: String, val kind: String?) {
    ALL("Todos los formatos", null),
    MANGA("Manga", "Manga"),
    MANHWA("Manhwa", "Manhwa"),
    MANHUA("Manhua", "Manhua"),
    OTHER("Otros", "Otros"),
}

data class LibraryItem(
    val entry: LibraryEntity,
    val progress: ChapterProgressEntity?,
    /** Capítulos leídos según MyAnimeList (0 si no está vinculada). */
    val malRead: Int = 0,
) {
    val status: ReadingStatus get() = ReadingStatus.from(entry.status)

    /** Viene de MyAnimeList y aún no tiene dónde leerse. */
    val withoutSource: Boolean get() = entry.sourceId == null

    /** "Cap. 12 · Pág. 5/30", "Cap. 12 · Leído", "Cap. 40 · MyAnimeList" o "Sin empezar". */
    val progressText: String
        get() {
            val p = progress ?: return if (malRead > 0) "Cap. $malRead · MyAnimeList" else "Sin empezar"
            val chapter = "Cap. ${p.chapterNumber ?: "?"}"
            return when {
                p.completed -> "$chapter · Leído"
                p.totalPages > 0 -> "$chapter · Pág. ${p.lastPage + 1}/${p.totalPages}"
                else -> chapter
            }
        }
}

data class LibrarySection(val status: ReadingStatus, val items: List<LibraryItem>)

data class LibraryFilters(
    val query: String = "",
    val status: ReadingStatus? = null,
    val kind: KindFilter = KindFilter.ALL,
    val sort: LibrarySort = LibrarySort.UPDATED,
)

data class LibraryUiState(
    val loaded: Boolean = false,
    val filters: LibraryFilters = LibraryFilters(),
    val sections: List<LibrarySection> = emptyList(),
    val totalInLibrary: Int = 0,
    val order: List<ReadingStatus> = ReadingStatus.DEFAULT_ORDER,
) {
    val resultCount: Int get() = sections.sumOf { it.items.size }
}

/** Un día del historial: cada obra leída ese día, con su último capítulo. */
data class HistoryDay(val day: LocalDate, val entries: List<HistoryGroup>)

/** [latest]: el último capítulo leído de la obra ese día; [count]: cuántos capítulos distintos se abrieron. */
data class HistoryGroup(val latest: HistoryEntity, val count: Int, val chapterIds: List<String>)

class LibraryViewModel(
    private val repository: MangaRepository,
    private val settings: SettingsRepository,
    /** Momento de instalación (para "Días con Shiori"). */
    private val installedAt: Long? = null,
) : ViewModel() {
    private val filters = MutableStateFlow(LibraryFilters())

    private val _selection = MutableStateFlow<Set<String>?>(null)
    /** null = no se está gestionando la lista; si no, las obras marcadas. */
    val selection: StateFlow<Set<String>?> = _selection.asStateFlow()

    private val items = combine(
        repository.observeLibrary(),
        repository.observeLatestProgress(),
        repository.observeMalRead(),
    ) { library, progress, malRead ->
        library.map { LibraryItem(it, progress[it.mangaId], malRead[it.mangaId] ?: 0) }
    }

    /** Cuadrícula de 2, 3 o 4 columnas, o lista (se recuerda y va en las copias de seguridad). */
    val layout: StateFlow<com.mangamanhwa.app.data.LibraryLayout> = settings.settings
        .map { it.libraryLayout }
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, com.mangamanhwa.app.data.LibraryLayout.GRID3)

    fun setLayout(layout: com.mangamanhwa.app.data.LibraryLayout) {
        viewModelScope.launch { settings.setLibraryLayout(layout) }
    }

    /** Formatos guardados en la identidad de las obras (y las correcciones manuales). */
    val formats get() = repository.formats

    val state: StateFlow<LibraryUiState> = combine(items, filters, settings.settings, com.mangamanhwa.app.data.Today.day) { all, f, s, day ->
        val query = normalizeTitle(f.query)
        val visible = all.filter { item ->
            (f.status == null || item.status == f.status) &&
                (f.kind.kind == null || (kindOf(item.entry.originalLanguage) ?: "Otros") == f.kind.kind) &&
                (query.isEmpty() || normalizeTitle(item.entry.title).contains(query))
        }
        val comparator: Comparator<LibraryItem> = when (f.sort) {
            // Las que tienen la etiqueta "NUEVO" hoy primero; luego lo último leído o cambiado.
            LibrarySort.UPDATED -> compareByDescending<LibraryItem> { com.mangamanhwa.app.data.NewLabel.count(it.entry, day.date, day.zone) > 0 }
                .thenByDescending { maxOf(it.entry.updatedAt, it.progress?.updatedAt ?: 0) }
            LibrarySort.TITLE -> compareBy { normalizeTitle(it.entry.title) }
            LibrarySort.ADDED -> compareByDescending { it.entry.addedAt }
        }
        val grouped = visible.groupBy { it.status }
        LibraryUiState(
            loaded = true,
            filters = f,
            sections = s.statusOrder.mapNotNull { status ->
                grouped[status]?.sortedWith(comparator)?.let { LibrarySection(status, it) }
            },
            totalInLibrary = all.size,
            order = s.statusOrder,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LibraryUiState())

    val history: StateFlow<List<HistoryDay>> = repository.observeHistory()
        .map { groupHistory(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val stats: StateFlow<StatsSummary?> = combine(
        repository.observeLibrary(),
        repository.observeStats(),
        settings.settings,
    ) { library, readingStats, s ->
        computeStats(library, readingStats, s.statusOrder, installedAt)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        // Las obras añadidas antes de esta versión no tenían géneros guardados (para el Resumen).
        viewModelScope.launch { runCatching { repository.backfillGenres() } }
    }

    fun setQuery(query: String) = filters.update { it.copy(query = query) }
    fun setStatusFilter(status: ReadingStatus?) = filters.update { it.copy(status = status) }
    fun setKind(kind: KindFilter) = filters.update { it.copy(kind = kind) }
    fun setSort(sort: LibrarySort) = filters.update { it.copy(sort = sort) }

    fun setStatus(mangaId: String, status: ReadingStatus) {
        viewModelScope.launch { repository.setStatus(listOf(mangaId), status) }
    }

    // ---- Gestionar lista ----

    fun startSelection(first: String? = null) {
        _selection.value = setOfNotNull(first)
    }

    fun toggleSelected(mangaId: String) = _selection.update { current ->
        current?.let { if (mangaId in it) it - mangaId else it + mangaId }
    }

    fun selectAllVisible() {
        val visible = state.value.sections.flatMap { s -> s.items.map { it.entry.mangaId } }.toSet()
        _selection.update { current -> if (current != null && current.containsAll(visible)) emptySet() else visible }
    }

    fun endSelection() {
        _selection.value = null
    }

    fun deleteSelected() {
        val ids = _selection.value.orEmpty()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            repository.removeFromLibrary(ids)
            _selection.value = null
        }
    }

    fun moveSelected(status: ReadingStatus) {
        val ids = _selection.value.orEmpty()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            repository.setStatus(ids, status)
            _selection.value = null
        }
    }

    // ---- Historial ----

    fun removeHistory(group: HistoryGroup) {
        viewModelScope.launch { repository.removeHistory(group.chapterIds) }
    }

    fun clearHistory() {
        viewModelScope.launch { repository.clearHistory() }
    }

    /** Búsqueda de capítulos nuevos en curso (también la de Inicio o la del aviso en segundo plano). */
    val updateProgress: StateFlow<com.mangamanhwa.app.data.UpdateProgress?> = repository.updateProgress

    private val _updateMessage = MutableStateFlow<String?>(null)
    /** Resumen de la última búsqueda pedida desde aquí (se muestra una vez). */
    val updateMessage: StateFlow<String?> = _updateMessage.asStateFlow()

    fun messageShown() {
        _updateMessage.value = null
    }

    /**
     * Busca capítulos nuevos ahora mismo (deslizando hacia abajo). El indicador de deslizar se quita en
     * cuanto empieza: el avance se ve en la barra de progreso, que siempre termina (por éxito, error,
     * cancelación o tiempo agotado). Sin conexión no se pregunta a nadie y se conserva lo guardado.
     */
    fun refresh(online: Boolean = true) {
        if (!online) {
            _updateMessage.value = "Sin conexión: se conservan los datos guardados."
            return
        }
        if (waiting) return
        waiting = true
        viewModelScope.launch {
            try {
                // La búsqueda vive en el repositorio: sigue aunque se cambie de pestaña o se salga.
                val result = repository.updateLibrary()
                _updateMessage.value = result.message
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                _updateMessage.value = "No se pudo buscar capítulos nuevos."
            } finally {
                waiting = false
            }
        }
    }

    private var waiting = false

    fun cancelUpdate() = repository.cancelLibraryUpdate()
}

/** Agrupa el historial por día y, dentro de cada día, por obra (lo más reciente primero). */
fun groupHistory(entries: List<HistoryEntity>, zone: ZoneId = ZoneId.systemDefault()): List<HistoryDay> =
    entries.sortedByDescending { it.readAt }
        .groupBy { Instant.ofEpochMilli(it.readAt).atZone(zone).toLocalDate() }
        .map { (day, list) ->
            HistoryDay(
                day = day,
                entries = list.groupBy { it.mangaId }.values.map { chapters ->
                    HistoryGroup(latest = chapters.first(), count = chapters.size, chapterIds = chapters.map { it.chapterId })
                }.sortedByDescending { it.latest.readAt },
            )
        }
        .sortedByDescending { it.day }

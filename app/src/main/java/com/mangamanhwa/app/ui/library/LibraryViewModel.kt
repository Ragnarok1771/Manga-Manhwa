package com.mangamanhwa.app.ui.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mangamanhwa.app.data.MangaRepository
import com.mangamanhwa.app.data.ReadingStatus
import com.mangamanhwa.app.data.SettingsRepository
import com.mangamanhwa.app.data.kindOf
import com.mangamanhwa.app.ui.explore.normalizeTitle
import com.mangamanhwa.app.data.local.HistoryEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class LibrarySection(val status: ReadingStatus, val items: List<LibraryItem>)

data class LibraryUiState(
    val loaded: Boolean = false,
    val filters: LibraryFilters = LibraryFilters(),
    val sections: List<LibrarySection> = emptyList(),
    val totalInLibrary: Int = 0,
    val order: List<ReadingStatus> = ReadingStatus.DEFAULT_ORDER,
    /** Cuántas obras hay de cada opción de los filtros (en toda la Biblioteca). */
    val counts: LibraryCounts = LibraryCounts(),
) {
    val resultCount: Int get() = sections.sumOf { it.items.size }
}

/** Un día del historial: cada obra leída ese día, con su último capítulo. */
data class HistoryDay(val day: LocalDate, val entries: List<HistoryGroup>)

/**
 * [latest]: el último capítulo leído de la obra ese día; [count]: cuántos capítulos distintos se abrieron.
 * [latestCompleted]: si ese capítulo consta como terminado (el registro real de leídos, M3 §11).
 */
data class HistoryGroup(
    val latest: HistoryEntity,
    val count: Int,
    val chapterIds: List<String>,
    val latestCompleted: Boolean = false,
    /** El formato de la obra, el mismo que en la Biblioteca (null si no se sabe). */
    val format: String? = null,
)

/** Qué capítulos se ven en el historial. */
enum class HistoryFilter(val label: String) {
    ALL("Todo"),
    COMPLETED("Terminados"),
    IN_PROGRESS("A medias"),
}

/** El historial filtrado y lo que hace falta para pintarlo. */
data class HistoryUiState(
    val loaded: Boolean = false,
    val days: List<HistoryDay> = emptyList(),
    /** Entradas guardadas en total (sin filtros): 0 = aún no se ha leído nada. */
    val total: Int = 0,
    val query: String = "",
    val filter: HistoryFilter = HistoryFilter.ALL,
)

class LibraryViewModel(
    private val repository: MangaRepository,
    private val settings: SettingsRepository,
    /** Momento de instalación (para "Días con Shiori"). */
    private val installedAt: Long? = null,
    /** false = solo para las colecciones de una ficha: sin las tareas de fondo de la Biblioteca. */
    backgroundWork: Boolean = true,
) : ViewModel() {
    private val filters = MutableStateFlow(LibraryFilters())

    private val _selection = MutableStateFlow<Set<String>?>(null)
    /** null = no se está gestionando la lista; si no, las obras marcadas. */
    val selection: StateFlow<Set<String>?> = _selection.asStateFlow()

    /** Lo que se sabe de cada obra aparte de su fila (todo en bloque: ninguna consulta por tarjeta). */
    private class Facts(
        val readUpTo: Map<String, Double>,
        val offline: Map<String, Int>,
        val altTitles: Map<String, List<String>>,
        val pub: Map<String, com.mangamanhwa.app.data.calendar.PubStatus>,
        val ratings: Map<String, com.mangamanhwa.app.data.ratings.WorkRating>,
        val chapters: Map<String, SourceChapters> = emptyMap(),
    )

    private val facts = combine(
        combine(repository.observeReadUpTo(), repository.observeActiveCoverage()) { read, chapters -> read to chapters },
        repository.observeOfflineChapters(),
        repository.observeAltTitles(),
        repository.observePubStatuses(),
        repository.ratings.observeAll(),
    ) { (read, chapters), offline, titles, pub, ratings -> Facts(read, offline, titles, pub, ratings, chapters) }

    private val items = combine(
        repository.observeLibrary(),
        repository.observeLatestProgress(),
        repository.observeMalRead(),
        facts,
        combine(repository.formats.manual, repository.formats.saved) { manual, saved -> manual to saved },
    ) { library, progress, malRead, f, (manual, saved) ->
        library.map { entry ->
            val id = entry.mangaId
            LibraryItem(
                entry = entry,
                progress = progress[id],
                malRead = malRead[id] ?: 0,
                format = libraryFormat(id, entry.originalLanguage, manual, saved),
                altTitles = f.altTitles[id].orEmpty(),
                readInShiori = f.readUpTo[id] ?: 0.0,
                offlineChapters = f.offline[id] ?: 0,
                pub = f.pub[id] ?: com.mangamanhwa.app.data.calendar.PubStatus.UNKNOWN,
                rating = f.ratings[id],
                sourceChapters = f.chapters[id]?.takeIf { it.ref == entry.sourceId },
            )
        }
    }.map { it to LibraryCounts.of(it) }
        // La Biblioteca y el Resumen usan las mismas obras: se calculan una vez para los dos.
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), replay = 1)

    /** M4: la pestaña Colecciones, con las mismas obras (y los mismos datos) que la Biblioteca. */
    val collections = com.mangamanhwa.app.ui.collections.CollectionsModel(
        repository.collections, settings, items.map { it.first }, viewModelScope,
        today = { com.mangamanhwa.app.data.Today.day.value.let { it.date to it.zone } },
    )

    /** Cuadrícula de 2, 3 o 4 columnas, o lista (se recuerda y va en las copias de seguridad). */
    val layout: StateFlow<com.mangamanhwa.app.data.LibraryLayout> = settings.settings
        .map { it.libraryLayout }
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, com.mangamanhwa.app.data.LibraryLayout.GRID3)

    fun setLayout(layout: com.mangamanhwa.app.data.LibraryLayout) {
        viewModelScope.launch { settings.setLibraryLayout(layout) }
    }

    /** Formatos guardados en la identidad de las obras (y las correcciones manuales). */
    val formats get() = repository.formats

    val state: StateFlow<LibraryUiState> = combine(items, filters, settings.settings, com.mangamanhwa.app.data.Today.day) { (all, counts), f, s, day ->
        // El orden se guarda en los ajustes (se recuerda y va en las copias); los filtros, solo mientras se usa.
        val current = f.copy(sort = LibrarySort.from(s.librarySort), ascending = s.librarySortAscending)
        LibraryUiState(
            loaded = true,
            filters = current,
            sections = organizeLibrary(all, current, s.statusOrder, day.date, day.zone),
            totalInLibrary = all.size,
            order = s.statusOrder,
            counts = counts,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LibraryUiState())

    private val historyQuery = MutableStateFlow("")
    private val historyFilter = MutableStateFlow(HistoryFilter.ALL)

    /**
     * M3 §11: por días (Hoy, Ayer…), con «Leído» según el registro de capítulos terminados, búsqueda por
     * título (también los alternativos y alias de las obras de la Biblioteca) y filtro terminados / a medias.
     */
    val history: StateFlow<HistoryUiState> = combine(
        repository.observeHistory(),
        repository.observeCompletedInHistory(),
        items,
        combine(historyQuery, historyFilter) { q, f -> q to f },
        com.mangamanhwa.app.data.Today.day,
    ) { entries, completed, (all, _), (query, filter), day ->
        val byId = all.associateBy { it.entry.mangaId }
        val norm = normalizeTitle(query.trim())
        val shown = entries.filter { h ->
            val done = h.chapterId in completed
            val okFilter = when (filter) {
                HistoryFilter.ALL -> true
                HistoryFilter.COMPLETED -> done
                HistoryFilter.IN_PROGRESS -> !done
            }
            okFilter && (norm.isEmpty() || normalizeTitle(h.title).contains(norm) || byId[h.mangaId]?.matches(norm) == true)
        }
        HistoryUiState(
            loaded = true,
            days = groupHistory(shown, day.zone, completed) { id -> byId[id]?.format },
            total = entries.size,
            query = query,
            filter = filter,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HistoryUiState())

    fun setHistoryQuery(query: String) { historyQuery.value = query }
    fun setHistoryFilter(filter: HistoryFilter) { historyFilter.value = filter }

    /** M3 §13: el Resumen sale de las mismas obras que la Biblioteca (mismo formato, géneros y pendientes). */
    val stats: StateFlow<StatsSummary?> = combine(
        items,
        repository.observeStats(),
        settings.settings,
        repository.observeDownloadedSummary(),
        com.mangamanhwa.app.data.Today.day,
    ) { (all, _), readingStats, s, downloads, day ->
        val formats = all.associate { it.entry.mangaId to it.format }
        computeStats(
            all.map { it.entry }, readingStats, s.statusOrder, installedAt, day.date, day.zone,
            formatOf = { formats[it.mangaId] },
        ).copy(pending = PendingSummary.of(all), downloads = downloads, ratings = RatingSummary.of(all))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Abre la Biblioteca con solo ese grupo (desde el Resumen): sin búsqueda ni otros filtros. */
    fun showGroup(group: LibraryGroup) {
        filters.value = when (group) {
            is LibraryGroup.Status -> LibraryFilters(status = group.status)
            is LibraryGroup.Kind -> LibraryFilters(kind = group.kind)
            is LibraryGroup.Genre -> LibraryFilters(genres = setOf(group.genre))
            is LibraryGroup.Pending -> LibraryFilters(pending = group.pending)
            is LibraryGroup.Rating -> LibraryFilters(rating = group.rating)
        }
    }

    init {
        if (backgroundWork) startBackgroundWork()
    }

    private fun startBackgroundWork() {
        // Las obras añadidas antes de esta versión no tenían géneros guardados (para el Resumen).
        viewModelScope.launch { runCatching { repository.backfillGenres() } }
        // M4 §5: las portadas que faltan o no sirven se buscan en segundo plano, pocas a la vez y una vez por
        // sesión (sigue aunque se salga de la Biblioteca; nunca la bloquea).
        viewModelScope.launch {
            val library = runCatching { repository.observeLibrary().first() }.getOrNull() ?: return@launch
            val covers = library.associate { it.mangaId to it.coverUrl }
            com.mangamanhwa.app.ProcessScope.launch { runCatching { repository.covers.repairMissing(covers) } }
        }
    }

    /** M4 §5: una portada no cargó en la tarjeta: se comprueba (una vez) y, si no sirve, se busca otra. */
    fun reportCoverError(workId: String, url: String, error: Throwable?) {
        com.mangamanhwa.app.ProcessScope.launch { runCatching { repository.covers.reportBroken(workId, url, error) } }
    }

    fun setQuery(query: String) = filters.update { it.copy(query = query) }
    fun setStatusFilter(status: ReadingStatus?) = filters.update { it.copy(status = status) }
    fun setKind(kind: KindFilter) = filters.update { it.copy(kind = kind) }
    fun setGenre(genre: String, on: Boolean) = filters.update { it.copy(genres = if (on) it.genres + genre else it.genres - genre) }
    fun setPub(pub: com.mangamanhwa.app.data.calendar.PubStatus?) = filters.update { it.copy(pub = pub) }
    fun setPending(pending: PendingFilter) = filters.update { it.copy(pending = pending) }
    fun setDownloads(downloads: DownloadFilter) = filters.update { it.copy(downloads = downloads) }
    fun setRating(rating: RatingFilter) = filters.update { it.copy(rating = rating) }

    /** Quita todos los filtros (la búsqueda y el orden se quedan como están). */
    fun clearFilters() = filters.update { it.cleared() }

    /** Cambia de criterio con su dirección natural (se recuerda). */
    fun setSort(sort: LibrarySort) {
        viewModelScope.launch { settings.setLibrarySort(sort.name, sort.naturalAscending) }
    }

    /** Invierte la dirección del criterio actual (se recuerda). */
    fun setAscending(ascending: Boolean) {
        val sort = state.value.filters.sort
        viewModelScope.launch { settings.setLibrarySort(sort.name, ascending) }
    }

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

/** Formato que se enseña en la biblioteca: el corregido o guardado en la obra y, si no, por su idioma original. */
internal fun libraryFormat(
    id: String,
    originalLanguage: String?,
    manual: Map<String, com.mangamanhwa.app.data.WorkFormat>,
    saved: Map<String, Pair<com.mangamanhwa.app.data.WorkFormat, Boolean>>,
): String? {
    val known = com.mangamanhwa.app.data.FormatStore.resolve(id, null, manual, saved)
    return if (known.known) known.label else kindOf(originalLanguage)
}

/**
 * Agrupa el historial por día (de la zona horaria del teléfono) y, dentro de cada día, por obra (lo más reciente
 * primero). [completed]: capítulos que constan como terminados; [formatOf]: el formato de cada obra.
 */
fun groupHistory(
    entries: List<HistoryEntity>,
    zone: ZoneId = ZoneId.systemDefault(),
    completed: Set<String> = emptySet(),
    formatOf: (String) -> String? = { null },
): List<HistoryDay> =
    entries.sortedByDescending { it.readAt }
        .groupBy { Instant.ofEpochMilli(it.readAt).atZone(zone).toLocalDate() }
        .map { (day, list) ->
            HistoryDay(
                day = day,
                entries = list.groupBy { it.mangaId }.values.map { chapters ->
                    val latest = chapters.first()
                    HistoryGroup(
                        latest = latest,
                        count = chapters.size,
                        chapterIds = chapters.map { it.chapterId },
                        latestCompleted = latest.chapterId in completed,
                        format = formatOf(latest.mangaId) ?: kindOf(latest.originalLanguage),
                    )
                }.sortedByDescending { it.latest.readAt },
            )
        }
        .sortedByDescending { it.day }

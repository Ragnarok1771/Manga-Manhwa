package com.mangamanhwa.app.ui.explore

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mangamanhwa.app.data.ComicKind
import com.mangamanhwa.app.data.Genre
import com.mangamanhwa.app.data.Manga
import com.mangamanhwa.app.data.MangaRepository
import com.mangamanhwa.app.data.SortOrder
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ExploreState(
    val query: String = "",
    val kind: ComicKind = ComicKind.ALL,
    val order: SortOrder = SortOrder.POPULAR,
    val genres: List<Genre> = emptyList(),
    val selectedGenres: Set<String> = emptySet(),
    val items: List<Manga> = emptyList(),
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val error: String? = null,
)

class ExploreViewModel(private val repository: MangaRepository) : ViewModel() {
    private val _state = MutableStateFlow(ExploreState())
    val state: StateFlow<ExploreState> = _state.asStateFlow()

    private var searchJob: Job? = null

    init {
        loadGenres()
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

    fun retry() {
        if (_state.value.genres.isEmpty()) loadGenres()
        reload()
    }

    fun reload(debounceMs: Long = 0) {
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            if (debounceMs > 0) delay(debounceMs)
            _state.update { it.copy(loading = true, error = null, items = emptyList(), hasMore = false) }
            val s = _state.value
            runCatching { repository.search(s.query, s.selectedGenres, s.kind, s.order, offset = 0) }
                .onSuccess { page ->
                    _state.update { it.copy(items = page.items, hasMore = page.hasMore, loading = false) }
                }
                .onFailure { e ->
                    _state.update { it.copy(loading = false, error = e.toUserMessage()) }
                }
        }
    }

    fun loadMore() {
        val s = _state.value
        if (s.loading || s.loadingMore || !s.hasMore) return
        searchJob = viewModelScope.launch {
            _state.update { it.copy(loadingMore = true) }
            runCatching { repository.search(s.query, s.selectedGenres, s.kind, s.order, offset = s.items.size) }
                .onSuccess { page ->
                    _state.update { current ->
                        val known = current.items.map { it.id }.toSet()
                        current.copy(
                            items = current.items + page.items.filter { it.id !in known },
                            hasMore = page.hasMore,
                            loadingMore = false,
                        )
                    }
                }
                .onFailure { _state.update { it.copy(loadingMore = false) } }
        }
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

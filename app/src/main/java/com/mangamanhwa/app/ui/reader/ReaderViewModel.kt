package com.mangamanhwa.app.ui.reader

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mangamanhwa.app.data.Chapter
import com.mangamanhwa.app.data.MangaRepository
import com.mangamanhwa.app.data.ReaderMode
import com.mangamanhwa.app.data.SettingsRepository
import com.mangamanhwa.app.data.isVerticalLanguage
import com.mangamanhwa.app.data.remote.Chapters
import com.mangamanhwa.app.ui.explore.toUserMessage
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ReaderState(
    val mangaTitle: String = "",
    val chapter: Chapter? = null,
    val pages: List<String> = emptyList(),
    /** Página en la que abrir el capítulo (la última que se leyó, si se dejó a medias). */
    val startPage: Int = 0,
    val currentPage: Int = 0,
    /** Modo elegido (puede ser AUTO) y modo efectivo ya resuelto. */
    val selectedMode: ReaderMode = ReaderMode.AUTO,
    val mode: ReaderMode = ReaderMode.PAGED_RTL,
    val previous: Chapter? = null,
    val next: Chapter? = null,
    val loading: Boolean = true,
    val error: String? = null,
)

class ReaderViewModel(
    private val mangaId: String,
    initialChapterId: String,
    private val repository: MangaRepository,
    private val settings: SettingsRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(ReaderState())
    val state: StateFlow<ReaderState> = _state.asStateFlow()

    private var chapters: List<Chapter> = emptyList()
    private var originalLanguage: String? = null
    private var loadJob: Job? = null
    private var requestedChapterId: String = initialChapterId

    init {
        openChapter(initialChapterId)
    }

    fun openChapter(chapterId: String) {
        requestedChapterId = chapterId
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null, pages = emptyList()) }
            try {
                if (chapters.isEmpty()) {
                    val manga = repository.manga(mangaId)
                    originalLanguage = manga.originalLanguage
                    _state.update { it.copy(mangaTitle = manga.title) }
                    chapters = repository.chapters(mangaId)
                }
                val chapter = chapters.firstOrNull { it.id == chapterId }
                    ?: error("No se encontró el capítulo.")
                val userSettings = settings.current()
                val selected = settings.mangaReaderMode(mangaId) ?: userSettings.readerMode
                val pages = repository.pageUrls(chapterId, userSettings.dataSaver)
                val saved = repository.progress(chapterId)
                val start = if (saved != null && !saved.completed) saved.lastPage.coerceIn(0, pages.lastIndex) else 0
                _state.update {
                    it.copy(
                        chapter = chapter,
                        pages = pages,
                        startPage = start,
                        currentPage = start,
                        selectedMode = selected,
                        mode = resolve(selected),
                        previous = Chapters.previous(chapters, chapter),
                        next = Chapters.next(chapters, chapter),
                        loading = false,
                    )
                }
                repository.saveProgress(chapter, start, pages.size)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, error = e.toUserMessage()) }
            }
        }
    }

    fun retry() = openChapter(requestedChapterId)

    /** Se llama cada vez que cambia la página visible: guarda el progreso. */
    fun onPageChanged(page: Int) {
        val s = _state.value
        val chapter = s.chapter ?: return
        if (s.pages.isEmpty() || page == s.currentPage) return
        val clamped = page.coerceIn(0, s.pages.lastIndex)
        _state.update { it.copy(currentPage = clamped) }
        viewModelScope.launch { repository.saveProgress(chapter, clamped, s.pages.size) }
    }

    fun setMode(mode: ReaderMode) {
        _state.update { it.copy(selectedMode = mode, mode = resolve(mode), startPage = it.currentPage) }
        viewModelScope.launch { settings.setMangaReaderMode(mangaId, mode) }
    }

    private fun resolve(mode: ReaderMode): ReaderMode = when (mode) {
        // Sin idioma original conocido (obras de extensiones) se usa el scroll vertical, que sirve para todo.
        ReaderMode.AUTO -> if (originalLanguage == null || isVerticalLanguage(originalLanguage)) ReaderMode.VERTICAL else ReaderMode.PAGED_RTL
        else -> mode
    }
}

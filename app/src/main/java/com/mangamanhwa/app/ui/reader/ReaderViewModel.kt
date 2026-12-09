package com.mangamanhwa.app.ui.reader

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mangamanhwa.app.data.Chapter
import com.mangamanhwa.app.data.Manga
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
    /** Nombre de la fuente de lectura (para el diagnóstico de imagen). */
    val sourceName: String? = null,
)

class ReaderViewModel(
    private val mangaId: String,
    initialChapterId: String,
    private val repository: MangaRepository,
    private val settings: SettingsRepository,
    /** Si el capítulo ya estaba leído, abrir el siguiente ("Continuar leyendo" desde la biblioteca). */
    private val advanceIfRead: Boolean = false,
) : ViewModel() {
    private val _state = MutableStateFlow(ReaderState())
    val state: StateFlow<ReaderState> = _state.asStateFlow()

    /**
     * Tamaño de cada página ya cargada del capítulo abierto (por su dirección): reserva su alto exacto
     * aunque su imagen se libere, y sirve para el diagnóstico de calidad. Se vacía al cambiar de capítulo.
     */
    val pageInfo = androidx.compose.runtime.mutableStateMapOf<String, PageInfo>()

    private var chapters: List<Chapter> = emptyList()
    private var manga: Manga? = null
    private var originalLanguage: String? = null
    private var firstOpen = true

    // Tiempo de lectura: se cuenta el tiempo entre cambios de página, con un tope por si se deja el móvil.
    private var activeSince: Long? = null
    private var pendingMillis = 0L
    private var loadJob: Job? = null
    private var requestedChapterId: String = initialChapterId

    init {
        openChapter(initialChapterId)
    }

    fun openChapter(chapterId: String) {
        requestedChapterId = chapterId
        saveJob?.cancel()
        flushProgress()
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null, pages = emptyList()) }
            pageInfo.clear()
            try {
                if (chapters.isEmpty()) {
                    // La fuente de ese capítulo (la obra pudo pasarse a otra fuente después de leerlo).
                    val source = repository.readingRefFor(mangaId, chapterId)
                        ?: error("Esta obra no tiene fuente de lectura.")
                    val loaded = repository.manga(source)
                    manga = loaded
                    originalLanguage = loaded.originalLanguage
                    _state.update { it.copy(mangaTitle = loaded.title, sourceName = loaded.sourceName ?: "MangaDex") }
                    chapters = repository.chapters(source)
                }
                var chapter = chapters.firstOrNull { it.id == chapterId }
                    ?: error("No se encontró el capítulo.")
                if (firstOpen && advanceIfRead && repository.progress(chapter.id)?.completed == true) {
                    Chapters.next(chapters, chapter)?.let {
                        chapter = it
                        requestedChapterId = it.id
                    }
                }
                firstOpen = false
                val userSettings = settings.current()
                val selected = settings.mangaReaderMode(modeKeys()) ?: userSettings.readerMode
                val pages = repository.pageUrls(chapter.id, userSettings.dataSaver)
                val saved = repository.progress(chapter.id)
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
                markActive()
                repository.saveProgress(chapter, start, pages.size, manga)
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
        markActive()
        val total = s.pages.size
        val save: suspend () -> Unit = { repository.saveProgress(chapter, clamped, total, manga) }
        saveJob?.cancel()
        if (clamped >= s.pages.lastIndex) {
            // Última página: se guarda al momento (marca el capítulo como leído).
            pendingSave = null
            viewModelScope.launch { save() }
            return
        }
        // Al pasar páginas seguidas se guarda solo la última (antes se escribía en la base de datos
        // con cada página, lo que gastaba batería y almacenamiento sin necesidad).
        pendingSave = save
        saveJob = viewModelScope.launch {
            kotlinx.coroutines.delay(SAVE_DELAY_MS)
            flushProgress()
        }
    }

    private var pendingSave: (suspend () -> Unit)? = null
    private var saveJob: Job? = null

    /** Guarda ya la página pendiente (al salir, pausar o cambiar de capítulo). */
    private fun flushProgress() {
        val save = pendingSave ?: return
        pendingSave = null
        timeScope.launch { save() }
    }

    /** La pantalla vuelve a verse: empieza a contar desde ahora. */
    fun onResume() {
        activeSince = System.currentTimeMillis()
    }

    /** La pantalla deja de verse: guarda el tiempo leído. */
    fun onPause() {
        flushProgress()
        markActive()
        activeSince = null
        flushReadingTime()
    }

    private fun markActive() {
        val now = System.currentTimeMillis()
        activeSince?.let { pendingMillis += (now - it).coerceIn(0, MAX_IDLE_MS) }
        activeSince = now
        if (pendingMillis >= FLUSH_EVERY_MS) flushReadingTime()
    }

    private fun flushReadingTime() {
        val millis = pendingMillis
        if (millis <= 0) return
        pendingMillis = 0
        // Fuera de viewModelScope: también debe guardarse al cerrar el lector.
        timeScope.launch { repository.addReadingTime(millis) }
    }

    override fun onCleared() {
        flushProgress()
        markActive()
        flushReadingTime()
        super.onCleared()
    }

    fun setMode(mode: ReaderMode) {
        _state.update { it.copy(selectedMode = mode, mode = resolve(mode), startPage = it.currentPage) }
        viewModelScope.launch {
            val workId = repository.works.ensure(manga?.id ?: mangaId, manga?.title.orEmpty())
            settings.setMangaReaderMode(workId, mode)
        }
    }

    /** Dónde buscar el modo elegido para esta obra: su identidad y después sus referencias. */
    private suspend fun modeKeys(): List<String> {
        val workId = repository.works.workIdOf(manga?.id ?: mangaId) ?: return listOf(mangaId)
        return listOf(workId) + repository.works.refs(workId).map { it.ref } + mangaId
    }

    private companion object {
        /** Tope por intervalo entre páginas (3 min): si se deja el móvil encendido no cuenta todo. */
        const val MAX_IDLE_MS = 3 * 60_000L
        const val FLUSH_EVERY_MS = 60_000L
        const val SAVE_DELAY_MS = 1_500L
        val timeScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
    }

    private fun resolve(mode: ReaderMode): ReaderMode = when (mode) {
        // Sin idioma original conocido (obras de extensiones) se usa el scroll vertical, que sirve para todo.
        ReaderMode.AUTO -> if (originalLanguage == null || isVerticalLanguage(originalLanguage)) ReaderMode.VERTICAL else ReaderMode.PAGED_RTL
        else -> mode
    }
}

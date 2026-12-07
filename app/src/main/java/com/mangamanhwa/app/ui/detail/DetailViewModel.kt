package com.mangamanhwa.app.ui.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mangamanhwa.app.data.Chapter
import com.mangamanhwa.app.data.Manga
import com.mangamanhwa.app.data.MangaRepository
import com.mangamanhwa.app.data.ReadingStatus
import com.mangamanhwa.app.data.download.DownloadEntity
import com.mangamanhwa.app.data.download.DownloadState
import com.mangamanhwa.app.data.local.ChapterProgressEntity
import com.mangamanhwa.app.data.remote.Chapters
import com.mangamanhwa.app.ui.explore.toUserMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Qué capítulo abrir con el botón principal ("Empezar", "Continuar", ...). */
data class ContinueTarget(val chapter: Chapter, val label: String)

data class DetailState(
    val manga: Manga? = null,
    val loading: Boolean = true,
    val error: String? = null,
    val chapters: List<Chapter> = emptyList(),
    val chaptersLoading: Boolean = true,
    val chaptersError: String? = null,
    val status: ReadingStatus? = null,
    /** "Suele actualizarse los sábados (semanal)" si está en la biblioteca y se ha podido estimar. */
    val scheduleText: String? = null,
    val progress: Map<String, ChapterProgressEntity> = emptyMap(),
    /** Descargas de esta obra por capítulo (en cola, descargando, listas o fallidas). */
    val downloads: Map<String, DownloadEntity> = emptyMap(),
) {
    val downloadedCount: Int get() = downloads.values.count { it.downloadState == DownloadState.DONE }

    val continueTarget: ContinueTarget?
        get() {
            if (chapters.isEmpty()) return null
            val latest = progress.values.maxByOrNull { it.updatedAt }
            val latestChapter = latest?.let { p -> chapters.firstOrNull { it.id == p.chapterId } }
            return when {
                latest == null || latestChapter == null -> Chapters.first(chapters)?.let {
                    ContinueTarget(it, "Empezar a leer")
                }
                !latest.completed -> ContinueTarget(
                    latestChapter,
                    "Continuar · Cap. ${latestChapter.number ?: "?"}",
                )
                else -> Chapters.next(chapters, latestChapter)?.let {
                    ContinueTarget(it, "Leer Cap. ${it.number ?: "?"}")
                } ?: ContinueTarget(latestChapter, "Releer Cap. ${latestChapter.number ?: "?"}")
            }
        }
}

private fun scheduleText(entry: com.mangamanhwa.app.data.local.LibraryEntity): String? {
    val pattern = com.mangamanhwa.app.data.UpdatePattern.from(entry.updatePattern) ?: return null
    val day = entry.updateDay?.let { java.time.DayOfWeek.of(it) }
    return if (day != null) {
        "Suele actualizarse: ${com.mangamanhwa.app.data.UpdateSchedule.dayName(day).lowercase()} (${pattern.label.lowercase()})"
    } else {
        pattern.label
    }
}

class DetailViewModel(
    private val mangaId: String,
    private val repository: MangaRepository,
) : ViewModel() {
    private val remote = MutableStateFlow(
        DetailState(manga = repository.cachedManga(mangaId), loading = repository.cachedManga(mangaId) == null),
    )

    val state: StateFlow<DetailState> = combine(
        remote,
        repository.observeLibraryEntry(mangaId),
        repository.observeProgress(mangaId).map { list -> list.associateBy { it.chapterId } },
        repository.downloads?.observeManga(mangaId)?.map { list -> list.associateBy { it.chapterId } }
            ?: kotlinx.coroutines.flow.flowOf(emptyMap()),
    ) { base, entry, progress, downloads ->
        base.copy(
            status = entry?.let { ReadingStatus.from(it.status) },
            scheduleText = entry?.let(::scheduleText),
            progress = progress,
            downloads = downloads,
        )
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), remote.value)

    init {
        load(refresh = false)
    }

    fun load(refresh: Boolean = true) {
        viewModelScope.launch {
            remote.update { it.copy(error = null, loading = it.manga == null) }
            runCatching { repository.manga(mangaId, refresh) }
                .onSuccess { manga ->
                    remote.update { it.copy(manga = manga, loading = false) }
                    runCatching { repository.rememberGenres(manga) }
                }
                .onFailure { e -> remote.update { it.copy(loading = false, error = e.toUserMessage()) } }
        }
        viewModelScope.launch {
            remote.update { it.copy(chaptersLoading = true, chaptersError = null) }
            runCatching { repository.chapters(mangaId, refresh) }
                .onSuccess { chapters ->
                    remote.update { it.copy(chapters = chapters, chaptersLoading = false) }
                    // Al ver la lista de capítulos, desaparece la etiqueta "NUEVO" de la biblioteca.
                    repository.markSeen(mangaId, chapters.mapNotNull { it.numberValue }.maxOrNull())
                }
                .onFailure { e -> remote.update { it.copy(chaptersLoading = false, chaptersError = e.toUserMessage()) } }
        }
    }

    fun setStatus(status: ReadingStatus) {
        val manga = state.value.manga ?: return
        viewModelScope.launch { repository.setStatus(manga, status) }
    }

    fun removeFromLibrary() {
        viewModelScope.launch { repository.removeFromLibrary(mangaId) }
    }

    fun toggleRead(chapter: Chapter) {
        val read = state.value.progress[chapter.id]?.completed == true
        viewModelScope.launch { repository.setChaptersRead(listOf(chapter), !read) }
    }

    /** Descarga estos capítulos para leerlos sin internet. */
    fun download(chapters: List<Chapter>) {
        val manga = state.value.manga ?: return
        val manager = repository.downloads ?: return
        viewModelScope.launch { runCatching { manager.enqueue(manga, chapters) } }
    }

    /** Los [count] siguientes sin leer (desde donde se va). */
    fun downloadNext(count: Int) {
        val s = state.value
        val unread = s.chapters.filter { s.progress[it.id]?.completed != true }
            .sortedWith(Chapters.descending).asReversed()
        download(unread.take(count))
    }

    fun downloadUnread() {
        val s = state.value
        download(s.chapters.filter { s.progress[it.id]?.completed != true })
    }

    fun downloadAll() = download(state.value.chapters)

    /** Quita de la cola o borra la descarga de un capítulo. */
    fun deleteDownload(chapter: Chapter) {
        val manager = repository.downloads ?: return
        viewModelScope.launch { manager.delete(listOf(chapter.id)) }
    }

    fun retryDownload(chapter: Chapter) = download(listOf(chapter))

    fun deleteAllDownloads() {
        val manager = repository.downloads ?: return
        val ids = state.value.downloads.keys.toList()
        viewModelScope.launch { manager.delete(ids) }
    }

    /** Marca como leídos este capítulo y todos los anteriores. */
    fun markPreviousRead(chapter: Chapter) {
        val number = chapter.numberValue ?: return
        val targets = state.value.chapters.filter { (it.numberValue ?: return@filter false) <= number }
        viewModelScope.launch { repository.setChaptersRead(targets, true) }
    }
}

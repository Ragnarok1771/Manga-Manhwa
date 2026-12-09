package com.mangamanhwa.app.ui.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mangamanhwa.app.data.Chapter
import com.mangamanhwa.app.data.ContentPrefs
import com.mangamanhwa.app.data.isMangaDexId
import com.mangamanhwa.app.data.Manga
import com.mangamanhwa.app.data.MangaRepository
import com.mangamanhwa.app.data.ReadingStatus
import com.mangamanhwa.app.data.download.DownloadEntity
import com.mangamanhwa.app.data.extensions.ExtIds
import com.mangamanhwa.app.data.download.DownloadState
import com.mangamanhwa.app.data.local.ChapterProgressEntity
import com.mangamanhwa.app.data.remote.Chapters
import com.mangamanhwa.app.ui.explore.normalizeTitle
import com.mangamanhwa.app.ui.explore.toUserMessage
import com.mangamanhwa.app.data.mal.MalEntry
import com.mangamanhwa.app.data.works.Availability
import com.mangamanhwa.app.data.works.SearchOutcome
import com.mangamanhwa.app.data.works.SourceCheckEntity
import com.mangamanhwa.app.data.mal.MalLinkEntity
import com.mangamanhwa.app.data.mal.MalSync
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Una obra encontrada en otra fuente. [exact]: el título coincide con el de esta obra. */
/** [via]: el título con el que se encontró, si no es el que se escribió. */
data class SourceHit(val manga: Manga, val sourceName: String, val exact: Boolean, val via: String? = null)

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
    /** Vínculo con MyAnimeList (solo si la cuenta está conectada). */
    val malConnected: Boolean = false,
    val malLink: MalLinkEntity? = null,
    /** Ajustes > MyAnimeList > Valoraciones. */
    val showMalScore: Boolean = true,
    val malResults: List<com.mangamanhwa.app.data.mal.MalCandidate>? = null,
    val malSearching: Boolean = false,
    val malError: String? = null,
    /** "Buscar en otras fuentes": resultados de las extensiones (y de MangaDex). */
    val otherSources: List<SourceHit>? = null,
    val otherSearching: Boolean = false,
    val otherProgress: String? = null,
    /** Fuentes que fallaron o no respondieron en la última búsqueda (no es lo mismo que "no está"). */
    val otherFailed: List<String> = emptyList(),
    /** Diagnóstico de capítulos y fuentes: el texto (para copiar) y, mientras se hace, en qué va. */
    val diagnosis: String? = null,
    val diagnosing: String? = null,
    /** La obra ya se pasó a otra fuente: se abre esa ficha. */
    val movedTo: String? = null,
    /** Identidad de la obra en Shiori y sus referencias (para comprobar que no cambia). */
    val identity: WorkIdentity? = null,
    /** Su entrada en la biblioteca (null si no está). */
    val library: com.mangamanhwa.app.data.local.LibraryEntity? = null,
    /** Lo averiguado al buscarle fuente (propuesta de una fuente con más capítulos, fallos de revisión). */
    val sourceCheck: SourceCheckEntity? = null,
    /** Orden de la lista: true = del capítulo 1 al último (se recuerda por obra). */
    val ascending: Boolean = false,
    /** Mostrar solo los capítulos descargados (al entrar desde Descargas, o a mano). */
    val downloadedOnly: Boolean = false,
) {
    /** Los capítulos descargados (de cualquier fuente de la obra): se leen sin internet. */
    // Se calculan una vez por estado (no en cada recomposición): con cientos de capítulos se nota.
    val downloadedChapters: List<Chapter> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val known = chapters.associateBy { it.id }
        downloads.values.filter { it.downloadState == DownloadState.DONE }.map { known[it.chapterId] ?: it.toChapter() }
    }

    /** La lista que se ve: todos o solo los descargados, en el orden elegido. */
    val visibleChapters: List<Chapter> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        ChapterOrder.sorted(if (downloadedOnly) downloadedChapters else chapters, ascending)
    }

    /** Hasta dónde ha leído el usuario: en Shiori o en MyAnimeList (lo que sea más). */
    val readUpTo: Double
        get() = maxOf(
            progress.values.filter { it.completed }.mapNotNull { it.chapterNumber?.toDoubleOrNull() }.maxOrNull() ?: 0.0,
            (malLink?.malChaptersRead ?: 0).toDouble(),
        )

    /** Si se puede seguir leyendo en su fuente activa (solo obras de la biblioteca). */
    val availability: Availability?
        get() {
            val entry = library ?: return null
            return Availability.of(
                hasSource = entry.sourceId != null,
                latest = entry.latestChapter,
                checked = entry.lastCheckedAt > 0,
                failed = sourceCheck?.updateFailedAt != null,
                progress = readUpTo,
            )
        }

    /** Una fuente comprobada con más capítulos que la activa (se propone; no se cambia sola). */
    val suggestion: Manga?
        get() = sourceCheck?.takeIf { it.outcome == SearchOutcome.SUGGESTED }?.suggestion
            ?.takeIf { it.id != library?.sourceId }

    val downloadedCount: Int get() = downloads.values.count { it.downloadState == DownloadState.DONE }

    val continueTarget: ContinueTarget?
        get() {
            // Si la fuente no respondió, se puede seguir con lo descargado.
            val chapters = chapters.ifEmpty { downloadedChapters }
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

/** Una referencia externa de la obra: [label] ("MangaDex", nombre de la extensión...) y su [ref]. */
data class WorkRef(val label: String, val ref: String, val active: Boolean)

/**
 * Identidad de Shiori de la obra: [workId] (permanente, igual en todas sus fuentes), su número de
 * MyAnimeList y las referencias de los proveedores, con la fuente activa marcada.
 */
data class WorkIdentity(
    val workId: String,
    val malId: Int?,
    val refs: List<WorkRef>,
    val aliases: List<String> = emptyList(),
) {
    /** Los 8 primeros caracteres (para reconocerla de un vistazo). */
    val code: String get() = workId.removePrefix(com.mangamanhwa.app.data.works.WorkIds.PREFIX).take(8)
}

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class DetailViewModel(
    private val mangaId: String,
    private val repository: MangaRepository,
    private val mal: MalSync? = null,
    private val settings: com.mangamanhwa.app.data.SettingsRepository? = null,
    /** Se abrió desde Descargas: empieza mostrando solo lo descargado. */
    downloadedOnly: Boolean = false,
) : ViewModel() {
    private val remote = MutableStateFlow(
        DetailState(
            manga = repository.cachedManga(mangaId),
            loading = repository.cachedManga(mangaId) == null,
            downloadedOnly = downloadedOnly,
        ),
    )

    /** Cambia el orden de la lista (se recuerda para esta obra). */
    fun toggleOrder() {
        val ascending = !state.value.ascending
        remote.update { it.copy(ascending = ascending) }
        viewModelScope.launch {
            val workId = repository.works.workIdOf(mangaId) ?: return@launch
            settings?.setChapterOrder(workId, ascending)
        }
    }

    fun setDownloadedOnly(only: Boolean) = remote.update { it.copy(downloadedOnly = only) }

    /** Formato de la obra: correcciones manuales y clasificación comprobada. */
    val formats get() = repository.formats
    val extMeta get() = repository.extMeta

    /** Corrige a mano el formato (null = volver al automático). Manda sobre cualquier clasificación posterior. */
    fun setFormat(format: com.mangamanhwa.app.data.WorkFormat?) {
        val id = state.value.manga?.id ?: mangaId
        viewModelScope.launch { repository.formats.setManual(id, format) }
    }

    val state: StateFlow<DetailState> = combine(
        remote,
        repository.observeLibraryEntry(mangaId),
        repository.observeProgress(mangaId).map { list -> list.associateBy { it.chapterId } },
        repository.downloads?.observeManga(mangaId)?.map { list -> list.associateBy { it.chapterId } }
            ?: kotlinx.coroutines.flow.flowOf(emptyMap()),
        mal?.client?.account?.flatMapLatest { account ->
            if (account == null) flowOf(false to null) else mal.observeLink(mangaId).map { true to it }
        } ?: flowOf(false to null),
    ) { base, entry, progress, downloads, (malConnected, malLink) ->
        base.copy(
            library = entry,
            status = entry?.let { ReadingStatus.from(it.status) },
            scheduleText = entry?.let(::scheduleText),
            progress = progress,
            downloads = downloads,
            malConnected = malConnected,
            malLink = malLink,
        )
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), remote.value)

    init {
        load(refresh = false)
        viewModelScope.launch {
            repository.works.observeWorkId(mangaId)
                .combine(repository.observeLibraryEntry(mangaId)) { workId, entry -> workId to entry?.sourceId }
                .collect { (workId, active) ->
                    val identity = workId?.let { identityOf(it, active) }
                    remote.update { it.copy(identity = identity) }
                }
        }
        viewModelScope.launch {
            repository.observeSourceCheck(mangaId).collect { check -> remote.update { it.copy(sourceCheck = check) } }
        }
        settings?.let { prefs ->
            viewModelScope.launch {
                repository.works.observeWorkId(mangaId)
                    .flatMapLatest { workId -> workId?.let { prefs.chapterOrder(it) } ?: flowOf(false) }
                    .collect { ascending -> remote.update { it.copy(ascending = ascending) } }
            }
            viewModelScope.launch {
                prefs.settings.map { it.mal.scores }.distinctUntilChanged().collect { show -> remote.update { it.copy(showMalScore = show) } }
            }
        }
    }

    /** Pasa la obra a la fuente propuesta (con su estado, progreso y vínculos). */
    fun acceptSuggestion() {
        val manga = state.value.suggestion ?: return
        switchSource(SourceHit(manga, manga.sourceName ?: "MangaDex", exact = true))
    }

    fun dismissSuggestion() {
        viewModelScope.launch { repository.dismissSuggestion(mangaId) }
    }

    private suspend fun identityOf(workId: String, active: String?): WorkIdentity {
        val names = runCatching { repository.extensions.sources.first() }.getOrDefault(emptyList()).associate { it.id to it.name }
        val all = repository.works.refs(workId)
        val malId = all.firstOrNull { it.provider == com.mangamanhwa.app.data.works.Providers.MAL }
            ?.ref?.let(com.mangamanhwa.app.data.MalIds::parse)
        val refs = all.filter { it.provider != com.mangamanhwa.app.data.works.Providers.MAL }.map { r ->
            val name = when (r.provider) {
                com.mangamanhwa.app.data.works.Providers.MANGADEX -> "MangaDex"
                else -> ExtIds.sourceId(r.ref)?.let { names[it] } ?: "Extensión no instalada"
            }
            WorkRef(name, r.ref, r.ref == active)
        }.distinctBy { it.ref }
        val aliases = runCatching { repository.workTitles(workId) }.getOrDefault(emptyList())
            .filter { it.kind == com.mangamanhwa.app.data.works.WorkTitleEntity.USER }.map { it.title }
        return WorkIdentity(workId, malId, refs, aliases)
    }

    fun load(refresh: Boolean = true) {
        viewModelScope.launch {
            remote.update { it.copy(error = null, loading = it.manga == null) }
            runCatching { repository.manga(mangaId, refresh) }
                .onSuccess { manga ->
                    remote.update { it.copy(manga = manga, loading = false) }
                    runCatching { repository.rememberGenres(manga) }
                    // Obra de extensión sin país conocido: se averigua (para la etiqueta Manga/Manhwa/Manhua).
                    if (manga.originalLanguage == null && ExtIds.isExt(manga.id)) {
                        val origin = runCatching { repository.extMeta.check(manga)?.originalLanguage }.getOrNull()
                        if (origin != null) {
                            val known = manga.copy(originalLanguage = origin)
                            remote.update { it.copy(manga = it.manga?.copy(originalLanguage = origin) ?: known) }
                            runCatching { repository.rememberGenres(known) }
                        }
                    }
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
                    // Lo leído en MyAnimeList se marca también aquí (solo avanza).
                    runCatching { mal?.applyProgress(mangaId, chapters) }
                }
                .onFailure { e -> remote.update { it.copy(chaptersLoading = false, chaptersError = e.toUserMessage()) } }
        }
    }

    /** Busca en MyAnimeList para vincular la obra a mano. */
    fun malSearch(query: String, mode: com.mangamanhwa.app.data.mal.MalSearchMode = com.mangamanhwa.app.data.mal.MalSearchMode.TITLE) {
        val sync = mal ?: return
        viewModelScope.launch {
            remote.update { it.copy(malSearching = true, malError = null) }
            // También con los títulos que da la fuente de la obra (sin depender de MangaDex).
            val known = state.value.manga?.let { listOf(it.title) + it.altTitles }.orEmpty()
            runCatching { sync.searchCandidates(query, mangaId, mode, known) }
                .onSuccess { list -> remote.update { it.copy(malResults = list, malSearching = false) } }
                .onFailure { e -> remote.update { it.copy(malSearching = false, malError = e.toUserMessage()) } }
        }
    }

    /** [alias]: lo escrito para encontrarla, si el usuario quiere guardarlo como otro título de la obra. */
    fun malLink(entry: MalEntry, alias: String? = null) {
        val sync = mal ?: return
        remote.update { it.copy(malResults = null) }
        viewModelScope.launch { runCatching { sync.link(mangaId, entry, alias) } }
    }

    /** La entrada propuesta (coincidencia dudosa) es la buena: se vincula y se añade a la lista. */
    fun confirmMalProposal() {
        val sync = mal ?: return
        viewModelScope.launch { runCatching { sync.confirmProposal(mangaId) } }
    }

    /** La entrada propuesta no es esta obra: no se vuelve a proponer. */
    fun rejectMalProposal() {
        val sync = mal ?: return
        viewModelScope.launch { runCatching { sync.rejectProposal(mangaId) } }
    }

    private var otherJob: kotlinx.coroutines.Job? = null

    private companion object {
        /** Títulos distintos que se prueban como mucho al buscar en otras fuentes. */
        const val MAX_OTHER_QUERIES = 3
    }

    /** Busca esta obra en las extensiones instaladas (y en MangaDex si es de una extensión). */
    /** Todos los títulos que Shiori conoce de la obra: el de la fuente, los alternativos, los alias y los de MyAnimeList. */
    private suspend fun knownTitles(): List<String> {
        val s = state.value
        val saved = s.identity?.workId?.let { id -> runCatching { repository.workTitles(id) }.getOrDefault(emptyList()) }
            .orEmpty().sortedBy { if (it.kind == com.mangamanhwa.app.data.works.WorkTitleEntity.USER) 0 else 1 }.map { it.title }
        return (listOfNotNull(s.manga?.title, s.library?.title) + saved + s.manga?.altTitles.orEmpty() + listOfNotNull(s.malLink?.malTitle))
            .map { it.trim() }.filter { it.isNotEmpty() }.distinctBy(::normalizeTitle)
    }

    /**
     * Busca la obra en MangaDex y en las extensiones. Sin texto (o con el título de la ficha) prueba
     * también sus otros títulos conocidos y una versión sin signos; con otro texto, ese texto. Las
     * fuentes que fallan o no responden se dicen aparte: no es lo mismo que no tenerla.
     */
    fun searchOtherSources(query: String? = null) {
        val manga = state.value.manga ?: return
        val typed = query?.trim().orEmpty()
        otherJob?.cancel()
        otherJob = viewModelScope.launch {
            remote.update { it.copy(otherSources = emptyList(), otherSearching = true, otherProgress = null, otherFailed = emptyList()) }
            val known = knownTitles()
            val custom = typed.isNotEmpty() && known.none { normalizeTitle(it) == normalizeTitle(typed) }
            val queries = (if (custom) listOf(typed) else listOfNotNull(typed.ifEmpty { null }) + known)
                .flatMap { com.mangamanhwa.app.data.works.TitleQueries.variants(it).take(2) }
                .distinctBy { it.lowercase() }.take(if (custom) 2 else MAX_OTHER_QUERIES)
            if (queries.isEmpty()) {
                remote.update { it.copy(otherSearching = false) }
                return@launch
            }
            val first = queries.first()
            val names = (known + typed).map(::normalizeTitle).filter { it.isNotEmpty() }.toSet()
            fun exact(m: Manga) = normalizeTitle(m.title) in names || m.altTitles.any { normalizeTitle(it) in names }
            fun add(hits: List<SourceHit>) = remote.update { s ->
                val merged = (s.otherSources.orEmpty() + hits).distinctBy { it.manga.id }
                s.copy(otherSources = merged.sortedByDescending { it.exact })
            }
            val currentSource = ExtIds.sourceId(manga.id)
            // MangaDex también, salvo que la obra ya sea de MangaDex (obras de extensiones y «Sin fuente»).
            if (!isMangaDexId(manga.id)) {
                for (q in queries.take(2)) {
                    remote.update { it.copy(otherProgress = "Buscando «$q» en MangaDex…") }
                    val found = runCatching {
                        repository.search(q, emptySet(), com.mangamanhwa.app.data.ComicKind.ALL, com.mangamanhwa.app.data.SortOrder.POPULAR, 0)
                    }.getOrNull()?.items?.take(5) ?: continue
                    val readable = runCatching { repository.readability(found.map { it.id }) }.getOrDefault(emptyMap())
                    add(found.filter { readable[it.id]?.hasChapters != false }.map { SourceHit(it, "MangaDex", exact(it), q.takeIf { q != first }) })
                    if (found.any(::exact)) break
                }
            }
            // Con el filtro +18 puesto no se buscan fuentes para adultos.
            val sources = repository.extensionSourcesByUse()
                .filter { it.id != currentSource && (!it.adult || ContentPrefs.adultNow) }
            val answered = HashSet<Long>()
            sources.chunked(8).forEachIndexed { index, chunk ->
                val found = HashSet<Long>()
                for (q in queries) {
                    val pending = chunk.filter { it.id !in found }
                    if (pending.isEmpty()) break
                    remote.update {
                        it.copy(otherProgress = "Buscando «$q» en tus fuentes… ${minOf((index + 1) * 8, sources.size)} de ${sources.size}")
                    }
                    val results = repository.searchSources(pending, q, perSourceMs = 12_000)
                    add(
                        results.flatMap { (src, items) ->
                            if (items != null) answered += src.id
                            items.orEmpty().take(3).map { SourceHit(it, src.name, exact(it), q.takeIf { q != first }) }
                        },
                    )
                    results.filter { (_, items) -> items.orEmpty().any(::exact) }.forEach { (src, _) -> found += src.id }
                }
            }
            val failed = sources.filter { it.id !in answered }.map { it.name }
            remote.update { it.copy(otherSearching = false, otherProgress = null, otherFailed = failed) }
        }
    }

    /** Diagnóstico de capítulos y fuentes (solo lee; el resultado se puede copiar). */
    fun diagnose() {
        val s = state.value
        val manga = s.manga ?: return
        if (s.diagnosing != null) return
        viewModelScope.launch {
            remote.update { it.copy(diagnosing = "Preparando…", diagnosis = null) }
            val input = com.mangamanhwa.app.data.works.SourceDiagnostics.Input(
                title = manga.title,
                workId = s.identity?.workId,
                malId = s.identity?.malId ?: s.malLink?.malId,
                progress = s.readUpTo,
                activeRef = if (s.library != null) s.library.sourceId else manga.id.takeIf { com.mangamanhwa.app.data.hasReadingSource(it) },
                activeName = if (ExtIds.isExt(manga.id)) manga.sourceName else "MangaDex",
                libraryLatest = s.library?.latestChapter,
                lastCheckedAt = s.library?.lastCheckedAt ?: 0,
                titles = knownTitles(),
            )
            val text = runCatching {
                com.mangamanhwa.app.data.works.SourceDiagnostics(repository).run(input) { step -> remote.update { it.copy(diagnosing = step) } }
            }.getOrElse { e -> if (e is kotlinx.coroutines.CancellationException) throw e else "No se pudo hacer el diagnóstico: ${e.message}" }
            remote.update { it.copy(diagnosing = null, diagnosis = text) }
        }
    }

    fun closeDiagnosis() = remote.update { it.copy(diagnosis = null) }

    /** Pasa esta obra a [hit] (si está en la biblioteca, con su estado, progreso y vínculo con MyAnimeList). */
    fun switchSource(hit: SourceHit) {
        otherJob?.cancel()
        viewModelScope.launch {
            remote.update { it.copy(otherSearching = true, otherProgress = "Cambiando de fuente…") }
            runCatching {
                repository.extensions.remember(hit.manga)
                // Si esa obra ya es otra de la biblioteca, no se unen: se abre esa.
                if (state.value.status != null) repository.moveToSource(mangaId, hit.manga)
            }
            remote.update { it.copy(otherSources = null, otherSearching = false, otherProgress = null, movedTo = hit.manga.id) }
        }
    }

    fun dismissOtherSources() {
        otherJob?.cancel()
        remote.update { it.copy(otherSources = null, otherSearching = false, otherProgress = null) }
    }

    fun consumeMoved() = remote.update { it.copy(movedTo = null) }

    fun malDismiss() = remote.update { it.copy(malResults = null, malError = null, malSearching = false) }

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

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
import com.mangamanhwa.app.data.works.ChapterClassifier
import com.mangamanhwa.app.data.works.Coverage
import com.mangamanhwa.app.data.works.CoverageState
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
    /**
     * La lista que se ve es la guardada en el móvil (cuándo se pidió a la fuente), mientras llega la de la
     * fuente o porque no se pudo pedir: null = es la que acaba de dar la fuente (cierre de M1.2 §10).
     */
    val chaptersSavedAt: Long? = null,
    /** Se está pidiendo a la fuente la lista (con la guardada a la vista). */
    val chaptersRefreshing: Boolean = false,
    /** La lista guardada no se pudo comprobar (por qué). */
    val chaptersRefreshError: String? = null,
    /** Lo que se ve de la obra es lo guardado (biblioteca o descargas) mientras responde la fuente. */
    val detailsRefreshing: Boolean = false,
    /** No se pudieron actualizar los datos de la obra, pero se ven los guardados (por qué). */
    val detailsError: String? = null,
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
    /** Resultado de la última acción en el comparador (p. ej. separar una fuente). */
    val comparatorNotice: String? = null,
    /** Identidad de la obra en Shiori y sus referencias (para comprobar que no cambia). */
    val identity: WorkIdentity? = null,
    /** Su entrada en la biblioteca (null si no está). */
    val library: com.mangamanhwa.app.data.local.LibraryEntity? = null,
    /** Lo averiguado al buscarle fuente (propuesta de una fuente con más capítulos, fallos de revisión). */
    val sourceCheck: SourceCheckEntity? = null,
    /** Orden de la lista: true = del capítulo 1 al último (se recuerda por obra). */
    val ascending: Boolean = false,
    /** Lo comprobado de cada fuente candidata o vinculada (por referencia): nunca 0 si no se sabe. */
    val coverage: Map<String, CoverageState> = emptyMap(),
    /** Lo comprobado de cada candidata para saber si es la misma obra (formato, MyAnimeList, si ya es suya). */
    val candidateFacts: Map<String, com.mangamanhwa.app.data.works.CandidateFacts> = emptyMap(),
    /** "Fuentes de esta obra" (comparador de las fuentes vinculadas) abierto. */
    val comparing: Boolean = false,
    /** Mostrar solo los capítulos descargados (al entrar desde Descargas, o a mano). */
    val downloadedOnly: Boolean = false,
    /** Descarga automática de esta obra (M1): activada o no, y la modalidad y conexión generales. */
    val autoDownload: Boolean = false,
    val autoMode: com.mangamanhwa.app.data.download.AutoDownloadMode = com.mangamanhwa.app.data.download.AutoDownloadMode.PENDING,
    val autoWifiOnly: Boolean = true,
    /** Confirmación antes de activarla (cuántos capítulos se pondrían en cola ahora). */
    val autoConfirm: AutoConfirm? = null,
    /** Lo último que pasó al activarla o desactivarla (se muestra un momento). */
    val autoNotice: String? = null,
    /** Seguimiento de la publicación (M1.1): lo guardado y las preferencias del Calendario. */
    val trackingRow: com.mangamanhwa.app.data.calendar.WorkTrackingEntity? = null,
    val trackingPrefs: com.mangamanhwa.app.data.calendar.TrackingPrefs = com.mangamanhwa.app.data.calendar.TrackingPrefs(),
    /** Diagnóstico de publicaciones (para copiar). */
    val pubDiagnosis: String? = null,
    /** Lo guardado de los catálogos públicos (MangaUpdates), con su atribución. */
    val catalogs: List<com.mangamanhwa.app.data.meta.ExternalMetaEntity> = emptyList(),
    /** Búsqueda de fechas (revisión de la v1.0.89 §6): fuentes consultadas, pendientes, progreso y resultado. */
    val dateSources: List<com.mangamanhwa.app.data.calendar.DateSourceEntity> = emptyList(),
    val pendingDateSources: List<String> = emptyList(),
    val dateSearch: com.mangamanhwa.app.data.MangaRepository.DateSearchProgress? = null,
    val scheduleReview: String? = null,
    /** M4 §5: la portada guardada de la obra (de dónde sale y si la eligió el usuario). */
    val cover: com.mangamanhwa.app.data.covers.WorkCoverEntity? = null,
    /** «Portada…»: las posibles (null = cerrado) y si se están buscando. */
    val coverCandidates: List<com.mangamanhwa.app.data.covers.CoverCandidate>? = null,
    val coverSearching: Boolean = false,
    val coverNotice: String? = null,
) {
    /**
     * La portada que se ve en la ficha (M4 §4): la elegida por el usuario manda; si no, la de la fuente de lectura
     * si sirve; si no, la guardada (de MyAnimeList, otra fuente vinculada…). La fuente de lectura no cambia.
     */
    val shownCover: String?
        get() {
            cover?.takeIf { it.manual && com.mangamanhwa.app.data.covers.CoverUrls.usable(it.url) }?.let { return it.url }
            val failed = cover?.failedUrls.orEmpty()
            return listOf(manga?.coverUrl, library?.coverUrl, cover?.url)
                .firstOrNull { com.mangamanhwa.app.data.covers.CoverUrls.usable(it) && it !in failed }
        }

    /** Cómo ve el Calendario esta obra (solo si está en la biblioteca). */
    val publication: com.mangamanhwa.app.data.calendar.TrackedWork? by lazy(LazyThreadSafetyMode.PUBLICATION) {
        library?.let { entry ->
            com.mangamanhwa.app.data.calendar.TrackedWork.build(
                entry, trackingRow, identity?.malMeta?.status, identity?.malMeta?.fetchedAt, autoDownload, trackingPrefs, java.time.LocalDate.now(),
                catalogs.mapNotNull { it.claim() },
            )
        }
    }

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

    /** El capítulo que le toca leer (null si aún no ha leído nada): se mira si cada fuente lo tiene. */
    val nextChapter: Double?
        get() = readUpTo.takeIf { it > 0 }?.let { kotlin.math.floor(it) + 1 }

    /** La fuente de lectura activa (null si no tiene: obra importada de MyAnimeList sin fuente). */
    val activeRef: String?
        get() = library?.sourceId ?: manga?.id?.takeIf { com.mangamanhwa.app.data.hasReadingSource(it) }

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

    val continueTarget: ContinueTarget? by lazy(LazyThreadSafetyMode.PUBLICATION) {
            // Si la fuente no respondió, se puede seguir con lo descargado.
            val chapters = chapters.ifEmpty { downloadedChapters }
            if (chapters.isEmpty()) return@lazy null
            val latest = ChapterOrder.latestStoryProgress(chapters, progress)
            val latestChapter = latest?.let { p -> chapters.firstOrNull { it.id == p.chapterId } }
            when {
                latest == null || latestChapter == null -> Chapters.first(chapters)?.let {
                    ContinueTarget(it, "Empezar a leer")
                }
                !latest.completed -> ContinueTarget(
                    latestChapter,
                    "Continuar · Cap. ${latestChapter.number ?: "?"}",
                )
                else -> ChapterOrder.nextStory(chapters, latestChapter)?.let {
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
data class WorkRef(val label: String, val ref: String, val active: Boolean, val installed: Boolean = true)

/**
 * Identidad de Shiori de la obra: [workId] (permanente, igual en todas sus fuentes), su número de
 * MyAnimeList y las referencias de los proveedores, con la fuente activa marcada.
 */
data class WorkIdentity(
    val workId: String,
    val malId: Int?,
    val refs: List<WorkRef>,
    val aliases: List<String> = emptyList(),
    /** Metadatos de MyAnimeList guardados de [malId] (null = aún no se saben). */
    val malMeta: com.mangamanhwa.app.data.mal.MalMetaEntity? = null,
) {
    /** Los 8 primeros caracteres (para reconocerla de un vistazo). */
    val code: String get() = workId.removePrefix(com.mangamanhwa.app.data.works.WorkIds.PREFIX).take(8)
}

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
/** Lo que se muestra antes de activar la descarga automática de una obra (cierre de M1.2 §5-6). */
data class AutoConfirm(
    /**
     * Las vistas previas de las dos modalidades, recuperando o no lo borrado (null = aún no se sabe: la
     * lista no ha cargado). Salen del mismo cálculo que la activación.
     */
    val previews: Map<Pair<com.mangamanhwa.app.data.download.AutoDownloadMode, Boolean>, com.mangamanhwa.app.data.download.AutoDownloadPreview>?,
    /** La modalidad general (Ajustes). */
    val generalMode: com.mangamanhwa.app.data.download.AutoDownloadMode,
    /** La elegida para esta obra en el diálogo (al abrirlo, la general). */
    val mode: com.mangamanhwa.app.data.download.AutoDownloadMode,
    /** Capítulos de esta obra que el usuario había borrado y no se vuelven a bajar solos. */
    val excludedCount: Int,
    /** «Permitir volver a descargar capítulos eliminados» (activada al abrir el diálogo). */
    val recover: Boolean,
    val wifiOnly: Boolean,
    /** Si no está en la biblioteca, no hay avisos: lo nuevo se detecta en la revisión periódica o al abrir su ficha. */
    val inLibrary: Boolean,
    val title: String,
) {
    /** La vista previa de lo elegido ahora. */
    val preview: com.mangamanhwa.app.data.download.AutoDownloadPreview?
        get() = previews?.get(mode to (recover && excludedCount > 0))

    val count: Int? get() = preview?.count
}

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

    /** M4 §25: en cuántas colecciones manuales está la obra (por su identidad permanente). */
    val manualCollections: StateFlow<Int> = repository.works.observeWorkId(mangaId)
        .flatMapLatest { workId -> workId?.let { id -> repository.collections.observeCollectionsOf(id).map { it.size } } ?: flowOf(0) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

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
                    // MyAnimeList como referencia de metadatos (auditoría v1.0.74 §4): por el número vinculado,
                    // lo guardado al momento y, si es antiguo o falta, una consulta (una vez, sin cuenta también).
                    val malId = identity?.malId
                    if (malId != null && identity.malMeta?.let(repository.malMeta::isFresh) != true) {
                        launch {
                            val meta = runCatching { repository.malMeta.get(malId) }.getOrNull() ?: return@launch
                            remote.update { s -> s.copy(identity = s.identity?.takeIf { it.malId == malId }?.copy(malMeta = meta) ?: s.identity) }
                            // Su tipo en MyAnimeList es fiable para el formato de la obra (sin pisar una corrección manual).
                            com.mangamanhwa.app.data.WorkFormat.fromMalType(meta.mediaType)?.let { f ->
                                runCatching { repository.formats.recordAuto(identity.workId, f) }
                            }
                        }
                    }
                }
        }
        viewModelScope.launch {
            repository.observeSourceCheck(mangaId).collect { check -> remote.update { it.copy(sourceCheck = check) } }
        }
        viewModelScope.launch {
            repository.works.observeWorkId(mangaId)
                .flatMapLatest { workId -> workId?.let { repository.covers.observe(it) } ?: flowOf(null) }
                .distinctUntilChanged()
                .collect { row -> remote.update { it.copy(cover = row) } }
        }
        repository.autoDownloads?.let { auto ->
            viewModelScope.launch {
                repository.works.observeWorkId(mangaId)
                    .flatMapLatest { workId -> workId?.let { auto.observe(it).map { row -> row != null } } ?: flowOf(false) }
                    .distinctUntilChanged()
                    .collect { on -> remote.update { it.copy(autoDownload = on) } }
            }
        }
        viewModelScope.launch {
            repository.works.observeWorkId(mangaId)
                .flatMapLatest { workId -> workId?.let { repository.tracking.observe(it) } ?: flowOf(null) }
                .distinctUntilChanged()
                .collect { row -> remote.update { it.copy(trackingRow = row) } }
        }
        viewModelScope.launch {
            repository.works.observeWorkId(mangaId)
                .flatMapLatest { workId -> workId?.let { repository.tracking.observeCatalogs(it) } ?: flowOf(emptyList()) }
                .distinctUntilChanged()
                .collect { rows -> remote.update { it.copy(catalogs = rows) } }
        }
        viewModelScope.launch {
            repository.trackingPrefsFlow.collect { p -> remote.update { it.copy(trackingPrefs = p) } }
        }
        viewModelScope.launch {
            repository.works.observeWorkId(mangaId)
                .flatMapLatest { workId -> workId?.let { id -> repository.observeDateSources(id).map { id to it } } ?: flowOf(null) }
                .collect { pair ->
                    val (workId, rows) = pair ?: (null to emptyList())
                    val pending = workId?.let { runCatching { repository.pendingDateSources(it) }.getOrDefault(emptyList()) }.orEmpty()
                    remote.update { it.copy(dateSources = rows, pendingDateSources = pending) }
                }
        }
        viewModelScope.launch {
            repository.dateSearch.collect { p -> remote.update { it.copy(dateSearch = p) } }
        }
        settings?.let { prefs ->
            viewModelScope.launch {
                prefs.settings.map { it.autoDownloadMode to it.autoDownloadWifiOnly }.distinctUntilChanged()
                    .collect { (mode, wifi) -> remote.update { it.copy(autoMode = mode, autoWifiOnly = wifi) } }
            }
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

    // ---- Portada (M4 §5): buscar, elegir o volver a la automática. Nunca cambia la fuente ni el progreso. ----

    private suspend fun coverWorkId(): String? = repository.works.workIdOf(mangaId)
        ?: state.value.manga?.let { m -> runCatching { repository.works.ensure(m.id, m.title, m.coverUrl, m.originalLanguage) }.getOrNull() }

    /** Abre «Portada…» y busca las posibles (la actual, la de la fuente, MyAnimeList, otras fuentes vinculadas, MangaDex). */
    fun openCovers() {
        remote.update { it.copy(coverCandidates = emptyList(), coverSearching = true, coverNotice = null) }
        viewModelScope.launch {
            val workId = coverWorkId()
            val found = workId?.let { runCatching { repository.covers.candidates(it) }.getOrNull() }
            remote.update { s ->
                if (s.coverCandidates == null) return@update s
                s.copy(
                    coverCandidates = found.orEmpty(),
                    coverSearching = false,
                    coverNotice = when {
                        workId == null -> "No se pudo identificar la obra."
                        found == null -> "No se pudieron consultar las fuentes. Prueba más tarde."
                        found.isEmpty() -> "No se ha encontrado ninguna portada compatible."
                        else -> null
                    },
                )
            }
        }
    }

    fun closeCovers() = remote.update { it.copy(coverCandidates = null, coverSearching = false, coverNotice = null) }

    /** El usuario elige una: queda como suya (ninguna búsqueda automática la cambia). */
    fun chooseCover(candidate: com.mangamanhwa.app.data.covers.CoverCandidate) {
        viewModelScope.launch {
            val workId = coverWorkId() ?: return@launch
            runCatching { repository.covers.choose(workId, candidate) }
            closeCovers()
        }
    }

    /** Deja de usar la elegida a mano y busca la mejor por el orden normal. */
    fun automaticCover() {
        remote.update { it.copy(coverSearching = true) }
        viewModelScope.launch {
            val workId = coverWorkId() ?: return@launch
            val outcome = runCatching { repository.covers.clearManual(workId) }.getOrNull()
            remote.update {
                it.copy(
                    coverSearching = false,
                    coverCandidates = null,
                    coverNotice = null,
                )
            }
            if (outcome == com.mangamanhwa.app.data.covers.CoverOutcome.OFFLINE) {
                remote.update { it.copy(autoNotice = "Sin conexión: se buscará la portada automática más adelante.") }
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
            val installed = r.provider == com.mangamanhwa.app.data.works.Providers.MANGADEX || ExtIds.sourceId(r.ref)?.let { it in names } == true
            val name = when (r.provider) {
                com.mangamanhwa.app.data.works.Providers.MANGADEX -> "MangaDex"
                else -> ExtIds.sourceId(r.ref)?.let { names[it] } ?: "Extensión no instalada"
            }
            WorkRef(name, r.ref, r.ref == active, installed)
        }.distinctBy { it.ref }
        val aliases = runCatching { repository.workTitles(workId) }.getOrDefault(emptyList())
            .filter { it.kind == com.mangamanhwa.app.data.works.WorkTitleEntity.USER }.map { it.title }
        val malMeta = malId?.let { runCatching { repository.malMeta.cached(it) }.getOrNull() }
        return WorkIdentity(workId, malId, refs, aliases, malMeta)
    }

    fun load(refresh: Boolean = true) {
        // Lo guardado en el móvil (datos de la obra y última lista de capítulos) se ve al momento; lo de la
        // fuente lo sustituye al llegar. Nada de lo guardado se presenta como recién comprobado.
        var saved: Manga? = null
        val details = viewModelScope.launch {
            if (remote.value.manga != null) return@launch
            val local = runCatching { repository.localManga(mangaId) }.getOrNull() ?: return@launch
            // Lo de la biblioteca o las descargas (no lo que la fuente dio hace un momento, en memoria).
            if (repository.cachedManga(mangaId) == null) saved = local
            remote.update { if (it.manga == null) it.copy(manga = local, loading = false, detailsRefreshing = true) else it }
        }
        viewModelScope.launch {
            remote.update { it.copy(error = null, detailsError = null, loading = it.manga == null) }
            runCatching { repository.manga(mangaId, refresh) }
                .onSuccess { manga ->
                    details.join()
                    // Sin internet, el repositorio devuelve lo guardado: no se presenta como recién actualizado.
                    val stale = saved != null && manga == saved
                    remote.update {
                        it.copy(
                            manga = manga, loading = false, detailsRefreshing = false,
                            detailsError = if (stale) "sin conexión con la fuente" else null,
                        )
                    }
                    runCatching { repository.rememberGenres(manga) }
                    // Lo que dice la fuente activa del estado de publicación (M1.1 §13; MyAnimeList manda si lo hay).
                    runCatching {
                        val entry = repository.observeLibraryEntry(mangaId).first()
                        if (entry != null && entry.sourceId == manga.id) repository.tracking.recordSourceStatus(entry.mangaId, manga.id, manga.status)
                    }
                    // Catálogos públicos de las obras de la biblioteca: solo si lo guardado caducó (caché).
                    viewModelScope.launch {
                        runCatching {
                            if (repository.observeLibraryEntry(mangaId).first() != null) repository.refreshCatalog(mangaId)
                        }
                    }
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
                .onFailure { e ->
                    details.join()
                    remote.update {
                        // Con lo guardado a la vista no se cambia la ficha por un error: se avisa aparte.
                        if (it.manga != null) it.copy(loading = false, detailsRefreshing = false, detailsError = e.toUserMessage())
                        else it.copy(loading = false, detailsRefreshing = false, error = e.toUserMessage())
                    }
                }
        }
        viewModelScope.launch {
            val shown = remote.value.chapters.isNotEmpty()
            remote.update { it.copy(chaptersLoading = !shown, chaptersError = null, chaptersRefreshError = null, chaptersRefreshing = shown) }
            // Primera vez que se abre la ficha (o tras reiniciar): la última lista guardada, si la hay.
            if (!shown) {
                val stored = runCatching { repository.storedChapters(mangaId) }.getOrNull()
                if (stored != null) {
                    remote.update {
                        if (it.chaptersLoading) {
                            it.copy(chapters = stored.chapters, chaptersSavedAt = stored.savedAt, chaptersLoading = false, chaptersRefreshing = true)
                        } else {
                            it
                        }
                    }
                }
            }
            // Con una lista a la vista, sin internet no se cambia por la de los descargados (que es parte de ella).
            val keep = remote.value.chapters.isNotEmpty()
            runCatching { repository.chapters(mangaId, refresh, offlineFallback = !keep) }
                .onSuccess { chapters ->
                    remote.update {
                        it.copy(
                            chapters = chapters, chaptersLoading = false, chaptersSavedAt = null,
                            chaptersRefreshing = false, chaptersRefreshError = null,
                        )
                    }
                    // Al ver la lista, los capítulos dejan de estar "sin ver"; la etiqueta "NUEVO" sigue hasta medianoche.
                    repository.markSeen(mangaId, ChapterClassifier.narrativeNumbers(chapters).maxOrNull(), chapters)
                    // Lo leído en MyAnimeList se marca también aquí (solo avanza).
                    runCatching { mal?.applyProgress(mangaId, chapters) }
                    // Descarga automática: lo publicado que se ve al abrir la ficha también se pone en cola.
                    reconcileAuto(chapters)
                }
                .onFailure { e ->
                    remote.update {
                        if (keep && it.chapters.isNotEmpty()) {
                            it.copy(chaptersLoading = false, chaptersRefreshing = false, chaptersRefreshError = e.toUserMessage())
                        } else {
                            it.copy(chaptersLoading = false, chaptersRefreshing = false, chaptersError = e.toUserMessage())
                        }
                    }
                }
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

        /** Candidatas que se comprueban solas en "Buscar en otras fuentes" (las demás, al pedirlo). */
        const val MAX_AUTO_COVERAGE = 16

        /** De ellas, cuántas sin el mismo título (las del mismo título van siempre primero). */
        const val AUTO_COVERAGE_LOOSE = 6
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
            val queries = com.mangamanhwa.app.data.works.TitleQueries.plan(
                if (custom) listOf(typed) else listOfNotNull(typed.ifEmpty { null }) + known,
                max = if (custom) 2 else MAX_OTHER_QUERIES,
            )
            if (queries.isEmpty()) {
                remote.update { it.copy(otherSearching = false) }
                return@launch
            }
            val first = queries.first()
            val names = (known + typed).map(::normalizeTitle).filter { it.isNotEmpty() }.toSet()
            fun exact(m: Manga) = normalizeTitle(m.title) in names || m.altTitles.any { normalizeTitle(it) in names }
            rememberActiveCoverage()
            // Cada candidata se comprueba en cuanto aparece (pocas a la vez, con lo guardado si es
            // reciente): las del mismo título siempre; de las demás, las primeras.
            val requested = HashSet<String>()
            var looseChecks = 0
            fun add(hits: List<SourceHit>) {
                remote.update { s ->
                    val merged = (s.otherSources.orEmpty() + hits).distinctBy { it.manga.id }
                    s.copy(otherSources = merged.sortedByDescending { it.exact })
                }
                for (hit in hits.sortedByDescending { it.exact }) {
                    if (hit.manga.id in requested || requested.size >= MAX_AUTO_COVERAGE) continue
                    if (!hit.exact && looseChecks >= AUTO_COVERAGE_LOOSE) continue
                    if (!hit.exact) looseChecks++
                    requested += hit.manga.id
                    launch { learnFacts(hit.manga) }
                    launch { cover(hit.manga, force = false) }
                }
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
                // El nombre de la fuente activa de verdad (la de la biblioteca), no la de la ficha abierta.
                activeName = activeSourceName(s),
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

    /** Corrige a mano el estado de publicación (null = volver a MyAnimeList o la fuente). */
    fun setPublicationStatus(status: com.mangamanhwa.app.data.calendar.PubStatus?) {
        viewModelScope.launch {
            val workId = repository.works.workIdOf(mangaId) ?: return@launch
            repository.tracking.setManualStatus(workId, status)
        }
    }

    /** Programación a mano (null = volver a la detección automática). */
    fun setPublicationSchedule(frequency: com.mangamanhwa.app.data.calendar.Frequency?, days: Set<java.time.DayOfWeek>, reference: java.time.LocalDate?) {
        viewModelScope.launch {
            val workId = repository.works.workIdOf(mangaId) ?: return@launch
            repository.tracking.setManualSchedule(workId, frequency, days, reference)
        }
    }

    /** Diagnóstico de publicaciones de la obra (solo lee lo guardado). */
    fun diagnosePublication(notificationsPermitted: Boolean) {
        viewModelScope.launch {
            val enabled = settings?.current()?.notifyNewChapters ?: true
            val text = runCatching { repository.publicationDiagnosis(mangaId, enabled, notificationsPermitted) }
                .getOrElse { e -> if (e is kotlinx.coroutines.CancellationException) throw e else "No se pudo hacer el diagnóstico: ${e.message}" }
                ?: "La obra no está en la biblioteca: el Calendario solo sigue obras de la biblioteca."
            remote.update { it.copy(pubDiagnosis = text) }
        }
    }

    fun closePubDiagnosis() = remote.update { it.copy(pubDiagnosis = null) }

    /**
     * «Revisar programación» (revisión de la v1.0.89 §6): vuelve a leer la fuente activa y consulta las demás
     * fuentes vinculadas compatibles para buscar fechas. Ni avisa ni descarga; no cambia de fuente.
     */
    fun reviewSchedule() {
        if (state.value.dateSearch != null) return
        viewModelScope.launch {
            val workId = repository.works.workIdOf(mangaId) ?: return@launch
            val text = runCatching { repository.reviewSchedule(workId) }
                .getOrElse { e -> if (e is kotlinx.coroutines.CancellationException) throw e else "No se pudo revisar: ${e.message}" }
            val pending = runCatching { repository.pendingDateSources(workId) }.getOrDefault(emptyList())
            remote.update { it.copy(scheduleReview = text, pendingDateSources = pending) }
        }
    }

    private fun activeSourceName(s: DetailState): String? {
        val ref = s.activeRef ?: return null
        s.identity?.refs?.firstOrNull { it.ref == ref }?.let { if (it.installed) return it.label }
        return if (ExtIds.isExt(ref)) {
            ExtIds.sourceId(ref)?.let { repository.extensions.sourceName(it) } ?: "Extensión no instalada"
        } else {
            "MangaDex"
        }
    }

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
        // Las comprobaciones a medias se cancelan con la búsqueda: no se quedan en "Comprobando".
        remote.update { s ->
            s.copy(
                otherSources = null, otherSearching = false, otherProgress = null,
                coverage = s.coverage.filterValues { it !is CoverageState.Checking },
                candidateFacts = s.candidateFacts.filterValues { !it.checking },
            )
        }
    }

    /** Comprueba (otra vez) los capítulos de una fuente candidata o vinculada. */
    fun checkCoverage(manga: Manga) {
        viewModelScope.launch { cover(manga, force = true) }
        if (state.value.candidateFacts[manga.id]?.format?.known != true) viewModelScope.launch { learnFacts(manga) }
    }

    /**
     * Si la candidata puede ser la misma obra (auditoría v1.0.62 P0 y v1.0.74 §2): lo que dice ella misma
     * (su título, su formato por sus etiquetas o su país en MangaDex, su número de MyAnimeList), si ya es de
     * esta obra y lo que dijo el usuario. Se pide una sola vez su ficha; sin respuesta queda «pendiente de
     * confirmar», nunca compatible. Nada se hereda de la identidad de la obra ni de buscar su título.
     */
    private suspend fun learnFacts(manga: Manga) {
        val id = manga.id
        val linked = state.value.identity?.refs?.any { it.ref == id } == true
        fun put(f: com.mangamanhwa.app.data.works.CandidateFacts) = remote.update { it.copy(candidateFacts = it.candidateFacts + (id to f)) }
        put(com.mangamanhwa.app.data.works.CandidateFacts(linked = linked, checking = true))
        val facts = try {
            if (ExtIds.isExt(id)) {
                runCatching { repository.extensions.remember(manga) }
                // +18 y lo demás de la tarjeta (como en Explorar).
                runCatching { repository.extMeta.check(manga) }
            }
            if (manga.genres.isNotEmpty()) {
                runCatching { repository.refMeta.recordDetails(id, manga.title, manga.genres, manga.malId, !ExtIds.isExt(id), manga.originalLanguage) }
            }
            runCatching { repository.learnOwnDetails(listOf(id), parallel = 1) }
            repository.ownFacts(listOf(id), linked = if (linked) setOf(id) else emptySet(), active = state.value.activeRef)[id]
                ?: com.mangamanhwa.app.data.works.CandidateFacts(linked = linked)
        } catch (e: kotlinx.coroutines.CancellationException) {
            remote.update { s -> s.copy(candidateFacts = s.candidateFacts - id) }
            throw e
        }
        put(facts)
    }

    /** Lo que se sabe de las fuentes vinculadas por ellas mismas (sin preguntar a la red). */
    private suspend fun publishLinkedFacts(refs: List<WorkRef>) {
        val all = refs.map { it.ref }
        val facts = repository.ownFacts(all, linked = all.toSet(), active = state.value.activeRef)
        remote.update { it.copy(candidateFacts = it.candidateFacts + facts) }
    }

    /**
     * Lo que dice el usuario de una fuente vinculada (auditoría v1.0.74 §2): «Sí es esta obra»
     * ([com.mangamanhwa.app.data.works.MatchLevel.CONFIRMED]), «No es esta obra» (INCOMPATIBLE) o volver a
     * lo automático (null). No separa ni borra nada.
     */
    fun setVerdict(ref: WorkRef, verdict: com.mangamanhwa.app.data.works.MatchLevel?) {
        viewModelScope.launch {
            repository.setRefVerdict(ref.ref, verdict)
            publishLinkedFacts(linkedRefs())
        }
    }

    private fun setCoverage(ref: String, state: CoverageState) = remote.update { it.copy(coverage = it.coverage + (ref to state)) }

    /** Lo que tiene la fuente [manga]: lo guardado si es reciente; si no, se pregunta a la fuente. */
    private suspend fun cover(manga: Manga, force: Boolean) {
        val ref = manga.id
        if (!force) {
            val cached = repository.coverage.cached(listOf(ref))[ref]
            if (cached != null && repository.coverage.isFresh(cached)) return setCoverage(ref, cached)
        }
        setCoverage(ref, CoverageState.Checking)
        try {
            setCoverage(ref, repository.checkCoverage(manga, force))
        } catch (e: kotlinx.coroutines.CancellationException) {
            remote.update { s -> s.copy(coverage = s.coverage.filterNot { (k, v) -> k == ref && v is CoverageState.Checking }) }
            throw e
        }
    }

    /**
     * La fuente activa se cuenta con los capítulos que ya se cargaron de ella (sin otra consulta). Solo
     * si vinieron de la fuente: los descargados que se ven sin conexión no dicen lo que tiene.
     */
    private suspend fun rememberActiveCoverage() {
        val ref = state.value.activeRef ?: return
        val chapters = repository.cachedChapters(ref) ?: return
        val counted = CoverageState.Counted(Coverage.of(chapters), System.currentTimeMillis())
        repository.coverage.remember(ref, counted)
        setCoverage(ref, counted)
    }

    /** "Fuentes de esta obra": lo guardado al momento y, de las nunca comprobadas, se pregunta. */
    fun openComparator() {
        remote.update { it.copy(comparing = true) }
        compareJob?.cancel()
        compareJob = viewModelScope.launch { loadLinked(force = false) }
    }

    /** Vuelve a comprobar todas las fuentes vinculadas (solo cuando se pide). */
    fun refreshComparator() {
        compareJob?.cancel()
        compareJob = viewModelScope.launch { loadLinked(force = true) }
    }

    fun closeComparator() {
        compareJob?.cancel()
        remote.update { s -> s.copy(comparing = false, comparatorNotice = null, coverage = s.coverage.filterValues { it !is CoverageState.Checking }) }
    }

    private var compareJob: kotlinx.coroutines.Job? = null

    private suspend fun loadLinked(force: Boolean) = kotlinx.coroutines.coroutineScope {
        rememberActiveCoverage()
        val refs = linkedRefs()
        val cached = repository.coverage.cached(refs.map { it.ref })
        remote.update { it.copy(coverage = it.coverage + cached) }
        // Una extensión desinstalada no se puede consultar: se queda con lo último que se supo.
        refs.filter { it.installed && (force || cached[it.ref] == null) }.forEach { r -> launch { cover(linkedManga(r), force) } }
        // Lo que dice cada vinculada de sí misma (sin heredar el formato de la obra): una mal asociada se marca.
        publishLinkedFacts(refs)
        // De las que nunca se miraron, una vez su ficha (pocas a la vez): su título y etiquetas propios.
        launch {
            if (repository.learnOwnDetails(refs.filter { it.installed }.map { it.ref }) > 0) publishLinkedFacts(refs)
        }
    }

    /**
     * Separa de esta obra una fuente vinculada por error (p. ej. una novela), solo si el usuario lo
     * pide. Nunca la activa: primero hay que leer en otra. No se borra ningún dato personal.
     */
    fun detachLinked(ref: WorkRef) {
        if (ref.active) return
        val identity = state.value.identity ?: return
        viewModelScope.launch {
            val moved = repository.works.detach(ref.ref, state.value.manga?.title.orEmpty())
            if (moved == null) {
                remote.update { it.copy(comparatorNotice = "No se pudo separar: es la única fuente de lectura de la obra.") }
                return@launch
            }
            val active = identity.refs.firstOrNull { it.active }?.ref
            val refreshed = identityOf(identity.workId, active)
            remote.update { s ->
                s.copy(
                    identity = refreshed,
                    coverage = s.coverage - ref.ref,
                    candidateFacts = s.candidateFacts - ref.ref,
                    comparatorNotice = "«${ref.label}» ya no es una fuente de esta obra. Tus datos (estado, leídos, historial, descargas) siguen aquí.",
                )
            }
        }
    }

    /** Las fuentes de lectura vinculadas a la obra (sin MyAnimeList). */
    private fun linkedRefs(): List<WorkRef> =
        state.value.identity?.refs.orEmpty().filter { com.mangamanhwa.app.data.hasReadingSource(it.ref) }

    /** Una fuente vinculada como obra (con el título y la portada de la ficha: no se pierden al cambiar). */
    private fun linkedManga(ref: WorkRef): Manga {
        val m = state.value.manga
        return Manga(
            id = ref.ref,
            title = m?.title.orEmpty(),
            coverUrl = m?.coverUrl,
            description = "",
            status = null,
            year = null,
            originalLanguage = m?.originalLanguage,
            genres = emptyList(),
            authors = emptyList(),
            sourceName = ref.label.takeIf { ExtIds.isExt(ref.ref) },
        )
    }

    /** Vuelve a comprobar una fuente vinculada. */
    fun checkLinked(ref: WorkRef) {
        if (ref.installed) checkCoverage(linkedManga(ref))
    }

    /** Pasa a otra fuente ya vinculada, sin volver a buscarla (conserva todo, como "Buscar en otras fuentes"). */
    fun useLinked(ref: WorkRef) {
        if (ref.active || !ref.installed) return
        remote.update { it.copy(comparing = false) }
        switchSource(SourceHit(linkedManga(ref), ref.label, exact = true))
    }

    fun consumeMoved() = remote.update { it.copy(movedTo = null) }

    // ---- Marcadores y notas de la obra (M2 §13-14): de todas sus fuentes, cada uno con la suya ----

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val bookmarks: StateFlow<List<com.mangamanhwa.app.data.bookmarks.BookmarkEntity>> =
        repository.works.observeWorkId(mangaId)
            .flatMapLatest { workId -> workId?.let { repository.bookmarks.observe(it) } ?: flowOf(emptyList()) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val chapterNotes: StateFlow<List<com.mangamanhwa.app.data.bookmarks.ChapterNoteEntity>> =
        repository.works.observeWorkId(mangaId)
            .flatMapLatest { workId -> workId?.let { repository.bookmarks.observeNotes(it) } ?: flowOf(emptyList()) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun deleteBookmark(id: String) {
        viewModelScope.launch { repository.bookmarks.delete(id) }
    }

    // ---- Tu reseña (M3 §19): privada y local ----

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val review: StateFlow<com.mangamanhwa.app.data.reviews.WorkReviewEntity?> =
        repository.works.observeWorkId(mangaId)
            .flatMapLatest { workId -> workId?.let { repository.reviews.observe(it) } ?: flowOf(null) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun saveReview(title: String?, text: String, spoiler: Boolean) =
        withRatingWork { repository.reviews.save(it, title, text, spoiler) }

    fun deleteReview() {
        viewModelScope.launch { repository.works.workIdOf(mangaId)?.let { repository.reviews.delete(it) } }
    }

    // ---- Quitar la obra (M3 §21): de Shiori, de MyAnimeList, de los dos, o borrar todos tus datos ----

    /** La ventana de quitar: lo que hay de la obra, si se está haciendo y cómo salió. */
    data class RemovalUi(
        val data: com.mangamanhwa.app.data.works.WorkData? = null,
        val running: Boolean = false,
        val result: com.mangamanhwa.app.data.works.RemovalResult? = null,
        /** El estado que tenía, para volver a añadirla si se pide. */
        val previousStatus: ReadingStatus? = null,
    )

    private val _removal = MutableStateFlow<RemovalUi?>(null)
    val removal: StateFlow<RemovalUi?> = _removal

    private val remover by lazy { repository.removal(mal) }

    /** Abre la ventana de quitar con lo que Shiori tiene de la obra (sin consultar internet). */
    fun openRemoval() {
        _removal.value = RemovalUi(previousStatus = state.value.status)
        viewModelScope.launch {
            // Sin identidad o sin poder leer lo que hay, no se ofrece nada a medias: se cierra la ventana.
            val workId = repository.works.workIdOf(mangaId)
            val data = workId?.let { runCatching { remover.data(it) }.getOrNull() }
            if (data == null) _removal.value = null else _removal.update { it?.copy(data = data) }
        }
    }

    fun closeRemoval() {
        _removal.value = null
    }

    /** Hace lo elegido y deja el resultado a la vista (lo hecho, lo que falló y por qué). */
    fun confirmRemoval(shiori: Boolean, fromMal: Boolean, erase: Boolean) {
        val workId = _removal.value?.data?.workId ?: return
        if (!shiori && !fromMal) return
        _removal.update { it?.copy(running = true) }
        viewModelScope.launch {
            val result = remover.remove(workId, shiori = shiori, fromMal = fromMal, erase = erase && shiori)
            _removal.update { it?.copy(running = false, result = result) }
        }
    }

    /** Vuelve a intentar quitarla de MyAnimeList (lo de Shiori ya está hecho y no se repite). */
    fun retryMalRemoval() {
        val current = _removal.value ?: return
        val workId = current.data?.workId ?: return
        _removal.update { it?.copy(running = true) }
        viewModelScope.launch {
            val outcome = remover.removeFromMal(workId)
            _removal.update {
                it?.copy(
                    running = false,
                    result = (it.result ?: com.mangamanhwa.app.data.works.RemovalResult(malRequested = true))
                        .copy(malDone = outcome.isSuccess, malError = outcome.exceptionOrNull()?.let { e -> e.message ?: "Error desconocido" }),
                )
            }
        }
    }

    /** Deshace «Quitar de Shiori» (si no se borraron los datos): vuelve a la Biblioteca con su estado. */
    fun undoShioriRemoval() {
        val status = _removal.value?.previousStatus ?: ReadingStatus.READING
        setStatus(status)
        _removal.value = null
    }

    // ---- Tu valoración en Shiori (M3 §14–18): solo local; nunca toca MyAnimeList ni otras obras ----

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val rating: StateFlow<com.mangamanhwa.app.data.ratings.WorkRating?> =
        repository.works.observeWorkId(mangaId)
            .flatMapLatest { workId -> workId?.let { repository.ratings.observe(it) } ?: flowOf(null) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Los pesos generales de la avanzada (los originales si no se han cambiado). */
    val ratingWeights: StateFlow<com.mangamanhwa.app.data.ratings.RatingWeights> =
        (settings?.settings?.map { com.mangamanhwa.app.data.ratings.RatingWeights.decode(it.ratingWeights) ?: com.mangamanhwa.app.data.ratings.RatingWeights.DEFAULT }
            ?: flowOf(com.mangamanhwa.app.data.ratings.RatingWeights.DEFAULT))
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), com.mangamanhwa.app.data.ratings.RatingWeights.DEFAULT)

    /** La obra de Shiori para valorar: si aún no existe (una ficha que no está en la biblioteca), se crea. */
    private suspend fun ratingWorkId(): String? = repository.works.workIdOf(mangaId)
        ?: state.value.manga?.let { m -> runCatching { repository.works.ensure(m.id, m.title, m.coverUrl, m.originalLanguage) }.getOrNull() }

    private fun withRatingWork(block: suspend (String) -> Unit) {
        viewModelScope.launch { ratingWorkId()?.let { runCatching { block(it) } } }
    }

    fun setQuickRating(value: Double) = withRatingWork { repository.ratings.setQuick(it, value) }
    fun clearQuickRating() = withRatingWork { repository.ratings.clearQuick(it) }
    fun setAdvancedRating(scores: Map<com.mangamanhwa.app.data.ratings.RatingCriterion, Double>) =
        withRatingWork { repository.ratings.setAdvanced(it, scores, ratingWeights.value) }
    fun clearAdvancedRating() = withRatingWork { repository.ratings.clearAdvanced(it) }
    fun setRatingPrimary(mode: com.mangamanhwa.app.data.ratings.RatingMode) = withRatingWork { repository.ratings.setPrimary(it, mode) }

    /** Recalcula la avanzada de esta obra con los pesos generales actuales (solo cuando se pide). */
    fun applyCurrentWeights() = withRatingWork { repository.ratings.applyWeights(it, ratingWeights.value) }

    /** Cambia los pesos generales (solo si suman 100). Las valoraciones ya guardadas conservan los suyos. */
    fun saveRatingWeights(weights: com.mangamanhwa.app.data.ratings.RatingWeights) {
        if (!weights.isValid) return
        viewModelScope.launch { settings?.setRatingWeights(if (weights.isDefault) null else weights.encode()) }
    }

    fun setBookmarkNote(id: String, note: String?) {
        viewModelScope.launch { repository.bookmarks.setNote(id, note) }
    }

    /** Cambia (o, vacía, borra) la nota de un capítulo. */
    fun setChapterNote(note: com.mangamanhwa.app.data.bookmarks.ChapterNoteEntity, text: String?) {
        viewModelScope.launch {
            repository.bookmarks.setChapterNote(note.workId, note.sourceId, note.chapterId, note.chapterNumber, note.chapterTitle, text)
        }
    }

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

    private suspend fun reconcileAuto(chapters: List<Chapter>) {
        val auto = repository.autoDownloads ?: return
        val workId = repository.works.workIdOf(mangaId) ?: return
        if (!auto.isEnabled(workId)) return
        runCatching { auto.reconcile(workId, chapters) }
    }

    /** La fuente que se descargaría: la activa de la biblioteca o la de esta ficha. */
    private fun autoSource(s: DetailState): String? =
        s.library?.sourceId ?: s.chapters.firstOrNull()?.mangaId ?: s.activeRef

    /**
     * Botón de descarga automática: si está activada, se desactiva (lo pendiente automático se
     * cancela; lo descargado y lo manual se conserva). Si no, se calcula cuántos capítulos tocarían y
     * se pide confirmación con la modalidad y la conexión configuradas.
     */
    fun toggleAutoDownload() {
        val auto = repository.autoDownloads ?: return
        val s = state.value
        val manga = s.manga ?: return
        viewModelScope.launch {
            if (s.autoDownload) {
                val workId = repository.works.workIdOf(mangaId) ?: return@launch
                runCatching { auto.disable(workId) }
                remote.update { it.copy(autoNotice = "Descarga automática desactivada. Lo ya descargado se conserva.") }
                return@launch
            }
            val workId = repository.works.workIdOf(mangaId)
            val source = autoSource(s)
            val own = s.chapters.filter { it.mangaId == source }
            val previews = if (workId != null && own.isNotEmpty()) runCatching { auto.previews(workId, own) }.getOrNull()
            else if (own.isNotEmpty()) {
                // Obra que aún no tiene identidad en Shiori: nada descargado, leído ni borrado.
                com.mangamanhwa.app.data.download.AutoDownloadMode.entries.flatMap { m ->
                    listOf(false, true).map { r -> (m to r) to com.mangamanhwa.app.data.download.AutoDownloadPlan.breakdown(own, m) }
                }.toMap()
            } else {
                null
            }
            val excluded = workId?.let { runCatching { auto.excludedCount(it) }.getOrDefault(0) } ?: 0
            val general = runCatching { auto.generalMode() }.getOrDefault(s.autoMode)
            remote.update {
                it.copy(
                    autoConfirm = AutoConfirm(
                        previews = previews, generalMode = general, mode = general, excludedCount = excluded, recover = true,
                        wifiOnly = s.autoWifiOnly, inLibrary = s.library != null, title = manga.title,
                    ),
                )
            }
        }
    }

    /** En el diálogo: la modalidad para esta obra (no cambia la general ni las demás obras). */
    fun setAutoConfirmMode(mode: com.mangamanhwa.app.data.download.AutoDownloadMode) =
        remote.update { st -> st.copy(autoConfirm = st.autoConfirm?.copy(mode = mode)) }

    /** En el diálogo: «Permitir volver a descargar capítulos eliminados». */
    fun setAutoConfirmRecover(recover: Boolean) =
        remote.update { st -> st.copy(autoConfirm = st.autoConfirm?.copy(recover = recover)) }

    fun dismissAutoConfirm() = remote.update { it.copy(autoConfirm = null) }

    fun consumeAutoNotice() = remote.update { it.copy(autoNotice = null) }

    fun confirmAutoDownload() {
        val auto = repository.autoDownloads ?: return
        val s = state.value
        val manga = s.manga ?: return
        val confirm = s.autoConfirm
        remote.update { it.copy(autoConfirm = null) }
        viewModelScope.launch {
            val workId = repository.works.workIdOf(mangaId)
                ?: runCatching { repository.works.ensure(manga.id, manga.title, manga.coverUrl, manga.originalLanguage) }.getOrNull()
                ?: return@launch
            val source = autoSource(s)
            val own = s.chapters.filter { it.mangaId == source }.takeIf { it.isNotEmpty() }
            val queued = runCatching {
                auto.enable(
                    workId, source, own,
                    mode = confirm?.mode,
                    recoverDeleted = confirm != null && confirm.recover && confirm.excludedCount > 0,
                )
            }.getOrDefault(0)
            remote.update {
                it.copy(
                    autoNotice = when {
                        queued > 0 -> "Descarga automática activada: $queued ${if (queued == 1) "capítulo" else "capítulos"} en cola."
                        else -> "Descarga automática activada. Los capítulos nuevos se descargarán cuando se detecten."
                    },
                )
            }
        }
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

    /** Borrar todas las descargas de esta obra; [disableAuto]: desactivar también su descarga automática. */
    fun deleteAllDownloads(disableAuto: Boolean = false) {
        val manager = repository.downloads ?: return
        val ids = state.value.downloads.keys.toList()
        val wasAuto = state.value.autoDownload
        viewModelScope.launch {
            val workId = repository.works.workIdOf(mangaId)
            if (workId == null) manager.delete(ids) else manager.deleteWork(workId, ids, disableAuto)
            if (disableAuto && wasAuto) {
                remote.update { it.copy(autoNotice = "Descargas borradas y descarga automática desactivada.") }
            }
        }
    }

    /**
     * Corrección voluntaria (Anexo I §7): capítulos de la historia que se leyeron hasta su última página
     * pero no constan como leídos (p. ej. por el fallo de la v1.0.80 al pulsar «Siguiente»). Solo se
     * marcan si el usuario lo pide; nunca se marcan otros capítulos.
     */
    fun markEndedChaptersRead() {
        val targets = state.value.endedUnmarked()
        if (targets.isEmpty()) return
        viewModelScope.launch { repository.setChaptersRead(targets, true) }
    }

    /** Marca como leídos este capítulo y todos los anteriores. */
    fun markPreviousRead(chapter: Chapter) {
        val number = chapter.numberValue ?: return
        val targets = state.value.chapters.filter { (it.numberValue ?: return@filter false) <= number }
        viewModelScope.launch { repository.setChaptersRead(targets, true) }
    }
}

/** Capítulos de la historia leídos hasta su última página que no constan como leídos. */
fun DetailState.endedUnmarked(): List<Chapter> = chapters.filter { c ->
    val p = progress[c.id] ?: return@filter false
    !p.completed && p.totalPages > 0 && p.lastPage >= p.totalPages - 1 &&
        !com.mangamanhwa.app.data.works.ChapterClassifier.isExcluded(c)
}

package com.mangamanhwa.app.ui.reader

import androidx.lifecycle.SavedStateHandle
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
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Marcas del selector de capítulos: descargados, leídos y el orden elegido para la obra. */
data class ChapterMarks(
    val downloaded: Set<String> = emptySet(),
    val read: Set<String> = emptySet(),
    val ascending: Boolean = false,
)

/** Un capítulo siguiente listo para precargar: [chapterId] y sus páginas, preparado desde [forChapter]. */
data class PrefetchTarget(val forChapter: String, val chapterId: String, val pages: List<String>)

private const val PREFETCH_START_DELAY_MS = 1_500L
private const val PREFETCH_SPACING_MS = 400L

data class ReaderState(
    val mangaTitle: String = "",
    val chapter: Chapter? = null,
    val pages: List<String> = emptyList(),
    /** Página en la que abrir el capítulo (la última que se leyó, si se dejó a medias). */
    val startPage: Int = 0,
    /** Posición dentro de [startPage] (milésimas de su alto; lectura vertical). */
    val startOffset: Int = 0,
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
    /** Todos los capítulos de la fuente (para el selector de capítulos del lector). */
    val chapters: List<Chapter> = emptyList(),
    /** Se llegó al final sin que el capítulo se diera por leído solo: se ofrece marcarlo. */
    val endOffer: EndOffer? = null,
    /** El capítulo abierto viene de otra fuente vinculada (alternativa): su nombre, para decirlo. */
    val origin: String? = null,
    /** "Buscar alternativa": null = no se ha buscado; vacío = no hay. */
    val alternatives: List<com.mangamanhwa.app.data.works.AlternativeChapter>? = null,
    val searchingAlternative: Boolean = false,
    /** «Buscar alternativa» desde una página que no cargó (auditoría v1.0.62 §5). */
    val pageAlternative: PageAlternative? = null,
    /** Preferencias del lector en sus tres capas: general, de la obra y de esta sesión (M2 §22). */
    val prefs: com.mangamanhwa.app.data.ReaderPrefLayers = com.mangamanhwa.app.data.ReaderPrefLayers(),
    /** Por qué «Automático» usa el modo que usa (M2 §7). */
    val autoReason: String? = null,
    /** El capítulo abierto consta como leído (para la tarjeta del final, M2 §10). */
    val chapterRead: Boolean = false,
    /** Estado de publicación de la obra según su fuente (completed, ongoing…), si lo da. */
    val workStatus: String? = null,
    /** Marcadores de la obra (M2 §13), del más nuevo al más antiguo. */
    val bookmarks: List<com.mangamanhwa.app.data.bookmarks.BookmarkEntity> = emptyList(),
    /** Notas de capítulos de la obra (M2 §14). */
    val notes: List<com.mangamanhwa.app.data.bookmarks.ChapterNoteEntity> = emptyList(),
) {
    /** Nota del capítulo abierto, si la tiene. */
    val chapterNote: com.mangamanhwa.app.data.bookmarks.ChapterNoteEntity?
        get() = chapter?.let { c -> notes.firstOrNull { it.chapterId == c.id } }
}

/**
 * Búsqueda de alternativa para la página [page] del capítulo [chapterId]: primero en las fuentes
 * vinculadas ([linked]); si no está, búsqueda ampliada ([extended], pendientes de confirmar). [step]:
 * qué se está haciendo (null = terminado). Se ofrece el capítulo entero, nunca una página suelta.
 */
data class PageAlternative(
    val chapterId: String,
    val page: Int,
    val step: String? = null,
    val linked: List<com.mangamanhwa.app.data.works.AlternativeChapter>? = null,
    val extended: List<com.mangamanhwa.app.data.works.AlternativeChapter>? = null,
    /** Cuánto revisó la búsqueda ampliada (para decirlo si no encontró nada y ofrecer ampliarla). */
    val search: com.mangamanhwa.app.data.works.ExtendedSearch? = null,
) {
    val searching: Boolean get() = step != null
}

/**
 * Oferta de marcar como leído el capítulo [chapterId] al llegar a su final. [ask]: se pregunta con un
 * diálogo (modo "Preguntar si salto al final"); si no, es un aviso discreto con un botón.
 */
data class EndOffer(val chapterId: String, val ask: Boolean, val reason: String)

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ReaderViewModel(
    private val mangaId: String,
    initialChapterId: String,
    private val repository: MangaRepository,
    private val settings: SettingsRepository,
    /** Si el capítulo ya estaba leído, abrir el siguiente ("Continuar leyendo" desde la biblioteca). */
    private val advanceIfRead: Boolean = false,
    /**
     * Estado que Android guarda aunque cierre la app en segundo plano: el capítulo, la página y la
     * posición por los que se iba. Al volver se reabre ahí, no en el capítulo con el que se abrió el
     * lector (el argumento de navegación, que Android también restaura).
     */
    private val saved: SavedStateHandle,
    /** Abrir [initialChapterId] en esta página y altura (un marcador); null = donde toque. */
    openAtPage: Int? = null,
    openAtOffset: Int = 0,
) : ViewModel() {
    private val _state = MutableStateFlow(ReaderState())
    val state: StateFlow<ReaderState> = _state.asStateFlow()

    /**
     * Tamaño de cada página ya cargada del capítulo abierto (por su dirección): reserva su alto exacto
     * aunque su imagen se libere, y sirve para el diagnóstico de calidad. Se vacía al cambiar de capítulo.
     */
    val pageInfo = androidx.compose.runtime.mutableStateMapOf<String, PageInfo>()

    /** Capítulos descargados y leídos de la obra (para el selector de capítulos del lector). */
    val chapterMarks: StateFlow<ChapterMarks> = kotlinx.coroutines.flow.combine(
        repository.downloads?.observeManga(mangaId) ?: kotlinx.coroutines.flow.flowOf(emptyList()),
        repository.observeProgress(mangaId),
        repository.works.observeWorkId(mangaId).flatMapLatest { id ->
            id?.let { settings.chapterOrder(it) } ?: kotlinx.coroutines.flow.flowOf(false)
        },
    ) { downloads, progress, ascending ->
        ChapterMarks(
            downloaded = downloads.filter { it.downloadState == com.mangamanhwa.app.data.download.DownloadState.DONE }.map { it.chapterId }.toSet(),
            read = progress.filter { it.completed }.map { it.chapterId }.toSet(),
            ascending = ascending,
        )
    }.stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000), ChapterMarks())

    /** Mediciones del lector (lista de páginas, cambio de capítulo, imágenes, precarga). */
    val metrics = ReaderMetrics()

    /**
     * Capítulos siguientes preparados para precargar sus imágenes (el lector las pide de una en una,
     * solo cuando ya están pedidas las del capítulo actual). Vacío al cambiar de capítulo.
     */
    private val _prefetch = MutableStateFlow<List<PrefetchTarget>>(emptyList())
    val prefetch: StateFlow<List<PrefetchTarget>> = _prefetch.asStateFlow()

    /**
     * Listas de páginas precargadas e imágenes ya pedidas, solo de los capítulos de la ventana actual
     * (lo de capítulos ya pasados se olvida: no crece en sesiones largas).
     */
    val prefetched = PrefetchMemory()
    private var prefetchJob: Job? = null

    /** Opciones de precarga con las que se preparó la ventana actual (para volver a mirar la red). */
    @Volatile private var prefetchOptions: com.mangamanhwa.app.data.PrefetchOptions? = null

    /** Lo pone la pantalla: ¿la red actual es Wi-Fi o sin límite de datos? */
    @Volatile var unmetered: () -> Boolean = { false }

    /** La red permite precargar ahora (con «solo Wi-Fi», solo en redes sin límite de datos). */
    fun prefetchNetworkOk(options: com.mangamanhwa.app.data.PrefetchOptions): Boolean =
        options.chapters > 0 && (!options.wifiOnly || unmetered())

    /**
     * ¿Se puede pedir ahora la siguiente imagen precargada? Se mira antes de cada una: si se pierde el
     * Wi-Fi con «solo Wi-Fi» activado, la precarga se para y no usa datos móviles.
     */
    fun prefetchAllowedNow(): Boolean = prefetchOptions?.let { prefetchNetworkOk(it) } == true

    private var readyAt = 0L
    private var firstImageSeen = false

    /** Ya se vio la primera imagen del capítulo abierto: la precarga de los siguientes puede empezar. */
    private val _firstImageShown = MutableStateFlow(false)
    val firstImageShown: StateFlow<Boolean> = _firstImageShown.asStateFlow()

    /** Lo pone la pantalla: ¿está ya esta imagen en la caché de disco? (para aprovechar lo precargado). */
    @Volatile var imageCached: suspend (String) -> Boolean = { false }

    /** Páginas que no cargaron y sus reintentos (por índice). Se vacía al cambiar de capítulo. */
    val pageRetry = androidx.compose.runtime.mutableStateMapOf<Int, PageRetry>()

    /** Última lista de páginas pedida de nuevo a la fuente (para no repetirla en cada reintento). */
    private var freshPages: Pair<Long, List<String>>? = null

    private var chapters: List<Chapter> = emptyList()

    /** Capítulos abiertos desde otra fuente vinculada ("Buscar alternativa") y el nombre de esa fuente. */
    private val alternativeChapters = HashMap<String, com.mangamanhwa.app.data.works.AlternativeChapter>()
    private var manga: Manga? = null
    private var originalLanguage: String? = null

    /** Preferencias de esta sesión (M2 §22): duran mientras el lector está abierto, también entre capítulos. */
    private var session: Map<com.mangamanhwa.app.data.ReaderOption, String> = emptyMap()

    /** Lo que decidió «Automático» para esta obra (se calcula al abrir cada capítulo). */
    private var auto = com.mangamanhwa.app.data.AutoMode.decide(null, emptyList(), null)
    private var firstOpen = true

    // Tiempo de lectura: se cuenta el tiempo entre cambios de página, con un tope por si se deja el móvil.
    private var activeSince: Long? = null
    private var pendingMillis = 0L
    private var loadJob: Job? = null
    private var requestedChapterId: String = initialChapterId

    /** El capítulo abierto ya estaba leído (relectura): no hace falta ofrecer marcarlo. */
    private var alreadyRead = false

    /**
     * En esta apertura se ha llegado al final de un capítulo que ya consta como leído (o se acaba de
     * marcar): lo que se mueva después (volver un poco atrás para ver la última viñeta, el rebote del
     * final) ya no se guarda como posición. Antes se guardaba y el capítulo quedaba «a medias de una
     * relectura»: «Continuar» lo volvía a abrir en vez de pasar al siguiente (revisión v1.0.89 §11).
     */
    private var finishedHere = false

    /** Capítulo de la fuente activa que se estaba leyendo al abrir cada alternativa (por su id). */
    private val alternativeOf = HashMap<String, Chapter>()

    /** Cómo se llega al final del capítulo abierto (leyendo o de un salto). Nuevo con cada capítulo. */
    private var tracker: ChapterReadTracker? = null

    /** Criterio de leído con el que se abrió el capítulo (se lee de Ajustes al abrirlo). */
    private var completionMode = com.mangamanhwa.app.data.CompletionMode.AUTO

    /** Guardados del progreso, en orden y aunque se cierre el lector (Anexo I §7). */
    private val writer = ProgressWriter(timeScope)

    /** Últimos cambios de capítulo y llegadas al final (para el diagnóstico; sin datos personales). */
    val readLog = ReadLog()

    /** Posición a la que volver tras recrearse el lector (solo la primera vez que se abre). */
    private var restore: Position? = null

    private data class Position(val page: Int, val offset: Int)

    /** Un marcador que abrir: su capítulo y su posición (se aplica al abrir ese capítulo). */
    private var target: Pair<String, Position>? = null

    /** La obra de Shiori del capítulo abierto (la del progreso) y quién observa sus marcadores. */
    private var workId: String? = null
    private var bookmarksJob: Job? = null

    init {
        val restoredChapter = saved.get<String>(KEY_CHAPTER)
        if (restoredChapter == null && openAtPage != null) target = initialChapterId to Position(openAtPage.coerceAtLeast(0), openAtOffset)
        if (restoredChapter != null) {
            // Android cerró la app y la ha vuelto a abrir: se sigue por donde se iba, sin saltar al siguiente.
            firstOpen = false
            restore = Position(saved.get<Int>(KEY_PAGE) ?: 0, saved.get<Int>(KEY_OFFSET) ?: 0)
            openChapter(restoredChapter)
        } else {
            openChapter(initialChapterId)
        }
    }

    /**
     * «Siguiente capítulo». Si el capítulo actual se ha leído hasta su última página (sin saltos), queda
     * leído antes de abrir el siguiente, sin preguntar (salvo en el modo manual o si faltan páginas).
     */
    fun openNext() {
        val next = _state.value.next ?: return
        openChapter(next.id, viaNext = true)
    }

    fun openChapter(chapterId: String, viaNext: Boolean = false) {
        // Un segundo toque mientras se abre el mismo capítulo no hace nada (sin duplicar guardados).
        if (chapterId == requestedChapterId && _state.value.loading && loadJob?.isActive == true) return
        if (viaNext) completeBeforeLeaving()
        val from = _state.value.chapter?.id
        requestedChapterId = chapterId
        saveJob?.cancel()
        flushProgress()
        loadJob?.cancel()
        // Lo que se precargaba para el capítulo anterior ya no sirve (otro capítulo, o hacia atrás).
        prefetchJob?.cancel()
        _prefetch.value = emptyList()
        // Una búsqueda de alternativa del capítulo anterior no debe tocar el que se abre.
        pageAltJob?.cancel()
        _state.update { it.copy(pageAlternative = null) }
        val openedAt = System.currentTimeMillis()
        if (from != null && from != chapterId) readLog.add("Cambio de capítulo${if (viaNext) " (Siguiente)" else ""}: ${ReadLog.short(from)} → ${ReadLog.short(chapterId)}")
        loadJob = viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null, pages = emptyList(), alternatives = null, searchingAlternative = false) }
            pageInfo.clear()
            pageRetry.clear()
            freshPages = null
            try {
                if (chapters.isEmpty()) {
                    try {
                        // La fuente de ese capítulo (la obra pudo pasarse a otra fuente después de leerlo).
                        val source = repository.readingRefFor(mangaId, chapterId)
                            ?: error("Esta obra no tiene fuente de lectura.")
                        val loaded = repository.manga(source)
                        manga = loaded
                        originalLanguage = loaded.originalLanguage
                        _state.update { it.copy(mangaTitle = loaded.title, sourceName = loaded.sourceName ?: "MangaDex") }
                        chapters = repository.chapters(source)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // Si su fuente no responde, una alternativa elegida se puede leer igualmente.
                        if (chapterId !in alternativeChapters) throw e
                    }
                }
                var chapter = chapters.firstOrNull { it.id == chapterId }
                    ?: alternativeChapters[chapterId]?.chapter
                    ?: error("No se encontró el capítulo.")
                val before = repository.progress(chapter.id)
                // Ya leído y no se estaba releyendo: "Continuar" abre el siguiente.
                if (firstOpen && advanceIfRead && target == null && before?.completed == true && !rereading(before)) {
                    Chapters.next(chapters, chapter)?.let {
                        chapter = it
                        requestedChapterId = it.id
                    }
                }
                firstOpen = false
                val userSettings = settings.current()
                completionMode = userSettings.completion
                val layers = settings.readerLayers(modeKeys()).copy(session = session)
                val selected = layers.effective.mode
                auto = autoDecision()
                val listStart = System.currentTimeMillis()
                // Una lista precargada solo si no se ha descargado entretanto (lo descargado va primero).
                val prepared = prefetched.takeAny(chapter.id)
                    ?.takeIf { repository.downloads?.localPages(chapter.id) == null }
                val pages = openingPages(chapter, prepared, userSettings.dataSaver)
                metrics.pageList(System.currentTimeMillis() - listStart, fromPrefetch = prepared != null)
                if (pages.isEmpty()) error("Este capítulo no tiene páginas.")
                val progress = repository.progress(chapter.id)
                val marked = target?.takeIf { it.first == chapter.id }?.second
                target = null
                val resumeAt = marked
                    ?: restore?.takeIf { chapter.id == saved.get<String>(KEY_CHAPTER) }
                    // A medias, o releyéndolo (ya leído, pero se dejó antes del final): por donde se iba.
                    ?: progress?.takeIf { !it.completed || rereading(it) }
                        ?.let { Position(it.lastPage, it.pageOffset) }
                    ?: Position(0, 0)
                restore = null
                val start = resumeAt.page.coerceIn(0, pages.lastIndex)
                val offset = if (start == resumeAt.page) resumeAt.offset.coerceIn(0, 999) else 0
                alreadyRead = progress?.completed == true
                finishedHere = false
                tracker = ChapterReadTracker(pages.size)
                offsetNow = offset
                remember(chapter.id, start, offset)
                // Se guarda antes de mostrarlo: así no puede pisar una página que se pase justo después.
                // Abrir un capítulo nunca lo da por leído, aunque se abra en su última página. Antes, lo
                // pendiente del capítulo anterior (p. ej. darlo por leído con «Siguiente») ya está escrito.
                val openChapter = chapter
                val openManga = manga
                val openWork = workOf(chapter)
                writer.submit("abrir ${ReadLog.short(chapter.id)}") {
                    repository.saveProgress(openChapter, start, pages.size, openManga, offset, canComplete = false, workId = openWork?.invoke())
                }
                writer.awaitIdle()
                _state.update {
                    it.copy(
                        chapter = chapter,
                        pages = pages,
                        chapters = chapters,
                        startPage = start,
                        startOffset = offset,
                        currentPage = start,
                        selectedMode = selected,
                        mode = resolve(selected),
                        prefs = layers,
                        autoReason = "${auto.mode.label}, porque ${auto.reason}",
                        chapterRead = progress?.completed == true,
                        workStatus = manga?.status,
                        previous = Chapters.previous(chapters, chapter),
                        next = Chapters.next(chapters, chapter),
                        loading = false,
                        endOffer = null,
                        origin = alternativeChapters[chapter.id]?.sourceName,
                    )
                }
                markActive()
                readyAt = System.currentTimeMillis()
                firstImageSeen = false
                _firstImageShown.value = false
                metrics.transition(readyAt - openedAt)
                startPrefetch(chapter)
                readLog.add("Abierto ${ReadLog.short(chapter.id)} en la página ${start + 1} de ${pages.size}${if (alreadyRead) " (ya leído)" else ""}")
                // Marcadores y notas (M2 §13-14) después de mostrar las páginas: no retrasan la apertura.
                watchBookmarks(chapter)
                // Lo que se ve al abrir: si ya es el final (lectura por páginas en la última), cuenta como
                // un salto. En vertical lo informa la propia lista al colocarse.
                if (_state.value.mode != ReaderMode.VERTICAL) onView(start, start >= pages.lastIndex, userDriven = false)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, error = e.toUserMessage()) }
            }
        }
    }

    fun retry() = openChapter(requestedChapterId)

    // ---- Marcadores y notas (M2 §13-14): locales; nunca cambian el progreso ni lo leído ----

    /** La obra del capítulo abierto (la misma que el progreso) y sus marcadores y nota, al momento. */
    private suspend fun watchBookmarks(chapter: Chapter) {
        val work = runCatching { repository.workForReading(chapter, manga, workOf(chapter)?.invoke()) }.getOrNull()
        if (work == workId && bookmarksJob?.isActive == true) return
        workId = work
        bookmarksJob?.cancel()
        if (work == null) return
        bookmarksJob = viewModelScope.launch {
            launch { repository.bookmarks.observe(work).collect { list -> _state.update { it.copy(bookmarks = list) } } }
            launch { repository.bookmarks.observeNotes(work).collect { list -> _state.update { it.copy(notes = list) } } }
        }
    }

    /** La obra del capítulo (la de sus marcadores), aunque aún no se haya terminado de mirar al abrirlo. */
    private suspend fun workIdFor(chapter: Chapter): String? =
        workId ?: runCatching { repository.workForReading(chapter, manga, workOf(chapter)?.invoke()) }.getOrNull()

    /** El marcador de la página que se ve (y su altura en una tira larga), si lo hay. */
    fun bookmarkHere(): com.mangamanhwa.app.data.bookmarks.BookmarkEntity? {
        val s = _state.value
        val chapter = s.chapter ?: return null
        val offset = if (s.mode == ReaderMode.VERTICAL) offsetNow else 0
        return s.bookmarks.firstOrNull {
            it.chapterId == chapter.id && it.page == s.currentPage &&
                kotlin.math.abs(it.pageOffset - offset) < com.mangamanhwa.app.data.bookmarks.BookmarkStore.SAME_SPOT
        }
    }

    /** Pone un marcador donde se está leyendo; si ya lo hay, lo quita. */
    fun toggleBookmark(onDone: (String) -> Unit = {}) {
        val s = _state.value
        val chapter = s.chapter ?: return
        val here = bookmarkHere()
        val page = s.currentPage
        val offset = if (s.mode == ReaderMode.VERTICAL) offsetNow else 0
        viewModelScope.launch {
            val work = workIdFor(chapter) ?: return@launch
            if (here != null) {
                repository.bookmarks.delete(here.id)
                onDone("Marcador quitado")
            } else {
                repository.bookmarks.add(work, chapter.mangaId, chapter.id, chapter.number, chapter.title, page, s.pages.size, offset)
                onDone("Marcador en la página ${page + 1}")
            }
        }
    }

    fun deleteBookmark(id: String) {
        viewModelScope.launch { repository.bookmarks.delete(id) }
    }

    fun setBookmarkNote(id: String, note: String?) {
        viewModelScope.launch { repository.bookmarks.setNote(id, note) }
    }

    /** Guarda (o, vacía, borra) la nota del capítulo abierto. */
    fun setChapterNote(text: String?) {
        val chapter = _state.value.chapter ?: return
        viewModelScope.launch {
            val work = workIdFor(chapter) ?: return@launch
            repository.bookmarks.setChapterNote(work, chapter.mangaId, chapter.id, chapter.number, chapter.title, text)
        }
    }

    /** Cambia (o, vacía, borra) una nota de capítulo ya guardada (de cualquier capítulo de la obra). */
    fun setNoteOf(note: com.mangamanhwa.app.data.bookmarks.ChapterNoteEntity, text: String?) {
        viewModelScope.launch {
            repository.bookmarks.setChapterNote(note.workId, note.sourceId, note.chapterId, note.chapterNumber, note.chapterTitle, text)
        }
    }

    /**
     * Va a un marcador. Si es de un capítulo de la fuente que se está leyendo (o del mismo capítulo), lo
     * abre aquí, en su página y altura; si es de otra fuente, devuelve false: lo abre la pantalla con su
     * fuente original (el marcador no se traslada a otra fuente).
     */
    fun openBookmark(b: com.mangamanhwa.app.data.bookmarks.BookmarkEntity): Boolean {
        val here = b.chapterId == _state.value.chapter?.id || chapters.any { it.id == b.chapterId }
        if (!here) return false
        target = b.chapterId to Position(b.page, b.pageOffset)
        // Lo que se está leyendo queda guardado como siempre; el marcador no cambia nada por sí mismo.
        requestedChapterId = ""
        openChapter(b.chapterId)
        return true
    }

    private suspend fun onDisk(url: String): Boolean = try {
        imageCached(url)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    /**
     * La lista con la que se abre [chapter] (M1.2, anexo del lector §6). Precargada y fresca: tal cual.
     * Caducada (más de [PrefetchPlan.PAGE_LIST_TTL_MS]): si todas sus imágenes ya están en el disco, se
     * usa (no hace falta la red); si no, se pide otra y se conservan las direcciones de las imágenes que
     * ya están en el disco. Antes se tiraba y lo precargado no se aprovechaba si la fuente cambiaba las
     * direcciones. Lo que se aprovechó queda en el diagnóstico.
     */
    private suspend fun openingPages(chapter: Chapter, prepared: PreparedList?, dataSaver: Boolean): List<String> {
        if (prepared == null) {
            metrics.prefetch.opened("sin precarga (lista pedida al abrirlo)")
            return repository.pageUrls(chapter.id, dataSaver)
        }
        val cached = prepared.pages.filterTo(HashSet()) { onDisk(it) }
        val ready = "${cached.size} de ${prepared.pages.size} imágenes ya en el disco"
        if (prepared.fresh || cached.size == prepared.pages.size) {
            metrics.prefetch.opened("lista precargada${if (prepared.fresh) "" else " (caducada, pero completa en el disco)"}, $ready")
            return prepared.pages
        }
        val fresh = try {
            repository.pageUrls(chapter.id, dataSaver)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (cached.isEmpty()) throw e
            metrics.prefetch.opened("lista precargada caducada y la fuente no respondió; $ready")
            return prepared.pages
        }
        val merged = PrefetchPlan.merge(prepared.pages, fresh) { it in cached }
        val kept = merged.indices.count { merged[it] != fresh[it] }
        metrics.prefetch.opened("lista precargada caducada, pedida de nuevo; se aprovechan $kept imágenes ya en el disco")
        return merged
    }

    /**
     * Prepara los capítulos siguientes (§4): primero su lista de páginas, de uno en uno y con pausa
     * entre peticiones; sus imágenes las pide la pantalla cuando ya están pedidas las del actual. Los
     * descargados no se precargan (ya están en el móvil) y los avisos se saltan.
     */
    private fun startPrefetch(current: Chapter) {
        prefetchJob?.cancel()
        prefetchJob = viewModelScope.launch {
            // Primero, que el capítulo actual empiece a cargar sus imágenes.
            kotlinx.coroutines.delay(PREFETCH_START_DELAY_MS)
            val userSettings = settings.current()
            val options = userSettings.prefetch
            prefetchOptions = options
            val targets = PrefetchPlan.targets(chapters, current, options.chapters)
            // Lo de capítulos fuera de la nueva ventana (ya leídos, o de otra fuente) se olvida.
            prefetched.keepOnly(targets.mapTo(HashSet()) { it.id })
            val out = ArrayList<PrefetchTarget>()
            for (target in targets) {
                if (!prefetchNetworkOk(options)) break
                if (repository.downloads?.localPages(target.id) != null) continue
                val known = prefetched.anyList(target.id)
                val pages = known?.takeIf { it.fresh }?.pages ?: try {
                    val fresh = repository.remotePageUrls(target.id, userSettings.dataSaver)
                    // Caducada: las imágenes ya guardadas con la dirección antigua se conservan (no se repiten).
                    val merged = known?.let { old ->
                        val saved = old.pages.filterTo(HashSet()) { onDisk(it) }
                        PrefetchPlan.merge(old.pages, fresh) { it in saved }
                    } ?: fresh
                    merged.also {
                        prefetched.put(target.id, it)
                        metrics.prefetchedList()
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // La fuente no responde: no se insiste (se pedirá al abrirlo). Lo ya guardado se aprovecha.
                    known?.pages?.let { out += PrefetchTarget(current.id, target.id, it); _prefetch.value = out.toList() }
                    break
                }
                if (pages.isEmpty()) continue
                out += PrefetchTarget(current.id, target.id, pages)
                _prefetch.value = out.toList()
                kotlinx.coroutines.delay(PREFETCH_SPACING_MS)
            }
        }
    }

    /**
     * El capítulo no cargó: se busca el mismo en las otras fuentes vinculadas a la obra (mismo número,
     * de la historia, misma estructura). No cambia la fuente activa ni las descargas.
     */
    fun findAlternatives() {
        if (_state.value.searchingAlternative) return
        viewModelScope.launch {
            _state.update { it.copy(searchingAlternative = true, alternatives = null) }
            val failed = failedChapter()
            val found = if (failed == null) {
                emptyList()
            } else {
                try {
                    repository.alternativesFor(failed)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
            }
            _state.update { it.copy(searchingAlternative = false, alternatives = found) }
        }
    }

    /**
     * El capítulo que no cargó. Si no se pudo leer ni la lista de la fuente, se reconstruye con lo
     * guardado de él (número y fuente) para poder buscarlo en otra.
     */
    private suspend fun failedChapter(): Chapter? {
        chapters.firstOrNull { it.id == requestedChapterId }?.let { return it }
        alternativeChapters[requestedChapterId]?.let { return it.chapter }
        val p = repository.progress(requestedChapterId) ?: return null
        val source = p.sourceId ?: return null
        return Chapter(requestedChapterId, source, p.chapterNumber, null, null, "es", emptyList(), p.totalPages, null)
    }

    private var pageAltJob: Job? = null

    /**
     * La página [page] no carga: se busca el mismo capítulo en otra fuente. Primero en las vinculadas a
     * la obra; si no está, una búsqueda ampliada y limitada en las demás extensiones (comprobando
     * título, novela, formato, número, estructura e idioma). Un resultado que llega tarde no toca un
     * capítulo que se abrió entretanto (se descarta).
     */
    fun findPageAlternative(page: Int, wide: Boolean = false) {
        val chapterId = _state.value.chapter?.id ?: return
        if (_state.value.pageAlternative?.let { it.chapterId == chapterId && it.searching } == true) return
        pageAltJob?.cancel()
        pageAltJob = viewModelScope.launch {
            fun put(block: (PageAlternative) -> PageAlternative) = _state.update { s ->
                val current = s.pageAlternative
                if (s.chapter?.id != chapterId || current == null || current.chapterId != chapterId) s
                else s.copy(pageAlternative = block(current))
            }
            _state.update {
                it.copy(
                    pageAlternative = PageAlternative(
                        chapterId,
                        page,
                        step = if (wide) "Ampliando la búsqueda en más fuentes…" else "Buscando en tus otras fuentes de esta obra…",
                    ),
                )
            }
            val failed = failedChapter() ?: _state.value.chapter
            if (failed == null) {
                put { it.copy(step = null, linked = emptyList(), extended = emptyList()) }
                return@launch
            }
            // Al ampliar, las vinculadas ya se miraron (no estaba): se va directo a las demás fuentes.
            val linked = if (wide) emptyList() else try {
                repository.alternativesFor(failed)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            if (linked.isNotEmpty()) {
                put { it.copy(step = null, linked = linked) }
                return@launch
            }
            put { it.copy(linked = emptyList(), step = if (wide) "Ampliando la búsqueda en más fuentes…" else "Búsqueda ampliada en tus extensiones…") }
            val workId = repository.works.workIdOf(mangaId)
            val linkedRefs = workId?.let { id -> repository.works.refs(id).map { it.ref } }.orEmpty().toSet() + failed.mangaId
            val titles = listOfNotNull(manga?.title?.takeIf { it.isNotBlank() }, _state.value.mangaTitle.takeIf { it.isNotBlank() }) +
                manga?.altTitles.orEmpty()
            val sourceId = manga?.id ?: mangaId
            val workFormat = repository.formats.resolve(sourceId, repository.extMeta.known.value[sourceId]?.format)
            val search = try {
                repository.extendedAlternatives(failed, titles.distinct(), workFormat, linkedRefs, wide = wide) { step -> put { it.copy(step = step) } }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            put { it.copy(step = null, extended = search?.results.orEmpty(), search = search) }
        }
    }

    /** «Ampliar búsqueda»: la misma página, con más fuentes, títulos y candidatas (solo si se pide). */
    fun widenPageAlternative() {
        val current = _state.value.pageAlternative ?: return
        if (current.searching) return
        findPageAlternative(current.page, wide = true)
    }

    fun dismissPageAlternative() {
        pageAltJob?.cancel()
        _state.update { it.copy(pageAlternative = null) }
    }

    /** Lee el capítulo en la fuente alternativa elegida (entero, con su origen a la vista). */
    fun openAlternative(alternative: com.mangamanhwa.app.data.works.AlternativeChapter) {
        alternativeChapters[alternative.chapter.id] = alternative
        _state.value.chapter?.takeIf { it.id !in alternativeChapters }?.let { alternativeOf[alternative.chapter.id] = it }
        openChapter(alternative.chapter.id)
    }

    /** La página [index] no cargó ([error]: el motivo que dio la carga de la imagen). */
    fun onPageFailed(index: Int, error: Throwable?) {
        val local = _state.value.pages.getOrNull(index)?.startsWith(DOWNLOADED_SCHEME) == true
        val current = pageRetry[index] ?: PageRetry()
        pageRetry[index] = current.copy(working = null, failure = PageErrors.describe(error, local))
    }

    /** La página [index] cargó bien. */
    fun onPageLoaded(index: Int) {
        if (index in pageRetry) pageRetry.remove(index)
        if (!firstImageSeen && readyAt > 0) {
            firstImageSeen = true
            _firstImageShown.value = true
            metrics.firstImage(System.currentTimeMillis() - readyAt)
        }
    }

    /**
     * El usuario pide reintentar la página [index]. Cada intento es una operación real:
     * 1. se vuelve a pedir la imagen sin usar la caché (que podía guardar una copia rota);
     * 2. desde el segundo intento (o si el fallo apunta a una dirección caducada), antes se vuelve a
     *    pedir a la fuente la lista de páginas del capítulo (como mucho una vez cada 20 s) y se usa
     *    la dirección nueva de esa página.
     * Nunca se reintenta solo: así no hay bucles ni se castiga a la fuente.
     */
    fun retryPage(index: Int) {
        val s = _state.value
        val chapter = s.chapter ?: return
        val url = s.pages.getOrNull(index) ?: return
        val current = pageRetry[index] ?: PageRetry()
        if (current.working != null) return
        val attempts = current.attempts + 1
        val local = url.startsWith(DOWNLOADED_SCHEME)
        val refresh = !local && (attempts >= 2 || current.failure?.refreshHelps == true)
        pageRetry[index] = current.copy(
            attempts = attempts,
            working = if (refresh) "Volviendo a consultar el capítulo…" else "Reintentando…",
        )
        viewModelScope.launch {
            var note: String? = null
            if (refresh) {
                val fresh = try {
                    refreshedPages(chapter)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    pageRetry[index] = (pageRetry[index] ?: current).copy(
                        working = null,
                        lastAction = "volver a consultar el capítulo",
                        note = "No se pudo volver a consultar el capítulo: ${e.toUserMessage()}",
                    )
                    return@launch
                }
                val now = _state.value
                if (now.chapter?.id != chapter.id) return@launch
                when {
                    fresh.size != now.pages.size -> note = "La fuente ahora da ${fresh.size} páginas (antes ${now.pages.size}): vuelve a abrir el capítulo."
                    fresh[index] != now.pages[index] -> {
                        // Solo cambia esta página: las demás y la posición de lectura siguen igual.
                        _state.update { st -> st.copy(pages = st.pages.toMutableList().also { it[index] = fresh[index] }) }
                        note = "La fuente dio una dirección nueva para esta página."
                    }
                    else -> note = "La fuente da la misma dirección para esta página."
                }
            }
            pageRetry[index] = (pageRetry[index] ?: current).copy(
                token = current.token + 1,
                attempts = attempts,
                working = "Cargando…",
                lastAction = if (refresh) "nueva consulta del capítulo y de la imagen" else "nueva descarga de la imagen sin caché",
                note = note,
            )
        }
    }

    private suspend fun refreshedPages(chapter: Chapter): List<String> {
        freshPages?.takeIf { System.currentTimeMillis() - it.first < FRESH_PAGES_MS }?.let { return it.second }
        val list = repository.remotePageUrls(chapter.id, settings.current().dataSaver)
        freshPages = System.currentTimeMillis() to list
        return list
    }

    /**
     * La página [page] (y la posición [offset] dentro de ella, en milésimas) es la que se ve ahora.
     * [lastVisible]: la última página visible; [endVisible]: se ve el final del capítulo (por defecto, en
     * la lectura por páginas, estar en la última). [userDriven]: lo movió el usuario, no la app.
     */
    fun onPageChanged(
        page: Int,
        offset: Int = 0,
        lastVisible: Int = page,
        endVisible: Boolean? = null,
        userDriven: Boolean = true,
        firstVisible: Int? = null,
    ) {
        val s = _state.value
        val chapter = s.chapter ?: return
        if (s.pages.isEmpty()) return
        val clamped = page.coerceIn(0, s.pages.lastIndex)
        val inPage = offset.coerceIn(0, 999)
        val end = endVisible ?: (clamped >= s.pages.lastIndex)
        // Doble página (M2 §8): se ven dos a la vez; [firstVisible] es la primera del par.
        val arrival = onView(lastVisible, end, userDriven, continuous = endVisible != null, firstVisible = firstVisible ?: clamped)
        if (clamped == s.currentPage && inPage == offsetNow && arrival == null) return
        val pageChanged = clamped != s.currentPage
        // La posición dentro de la página cambia casi en cada fotograma al desplazar una tira larga: no va
        // en el estado de la pantalla (repintaría todo el lector en cada paso, Anexo I §3), solo aquí.
        offsetNow = inPage
        if (pageChanged) _state.update { it.copy(currentPage = clamped) }
        remember(chapter.id, clamped, inPage)
        if (pageChanged) markActive()
        val total = s.pages.size
        saveJob?.cancel()
        if (arrival != null) {
            pendingSave = null
            reachEnd(chapter, clamped, inPage, total, arrival)
            return
        }
        if (pageChanged && !end && s.endOffer != null) _state.update { it.copy(endOffer = null) }
        if (finishedHere) {
            // Ya terminado en esta apertura: se queda guardado en su final (ver [finishedHere]).
            pendingSave = null
            return
        }
        // Al pasar páginas seguidas se guarda solo la última (antes se escribía en la base de datos
        // con cada página, lo que gastaba batería y almacenamiento sin necesidad).
        val m = manga
        val work = workOf(chapter)
        pendingSave = { repository.saveProgress(chapter, clamped, total, m, inPage, canComplete = false, workId = work?.invoke()) }
        saveJob = viewModelScope.launch {
            kotlinx.coroutines.delay(SAVE_DELAY_MS)
            flushProgress()
        }
    }

    /** Lo que se ve ahora, para saber cómo se llega al final. [continuous]: lectura vertical. */
    private fun onView(
        lastVisible: Int,
        endVisible: Boolean,
        userDriven: Boolean,
        continuous: Boolean = false,
        firstVisible: Int = lastVisible,
    ): ChapterReadTracker.Arrival? {
        val t = tracker ?: return null
        return t.onView(lastVisible, endVisible, userDriven, continuous, firstVisible)
    }

    /** Lectura por páginas: el gesto de pasar más allá de la última página (ya se ha terminado). */
    fun onPastEnd() {
        val s = _state.value
        val chapter = s.chapter ?: return
        if (s.pages.isEmpty() || s.currentPage < s.pages.lastIndex) return
        val arrival = tracker?.onPastEnd() ?: return
        reachEnd(chapter, s.pages.lastIndex, offsetNow, s.pages.size, arrival)
    }

    /** Páginas del capítulo abierto que no cargaron (y siguen sin cargar). */
    private fun failedPages(): Int = pageRetry.values.count { it.failure != null }

    /**
     * Se ha llegado al final. Sin tiempo mínimo: según [com.mangamanhwa.app.data.CompletionMode], se
     * marca como leído, se pregunta o se ofrece marcarlo. Un capítulo ya leído no se vuelve a ofrecer.
     * Si faltan páginas que no cargaron, nunca se da por leído solo: se dice y se deja decidir.
     */
    private fun reachEnd(chapter: Chapter, page: Int, offset: Int, total: Int, arrival: ChapterReadTracker.Arrival) {
        val natural = arrival == ChapterReadTracker.Arrival.NATURAL
        val failed = failedPages()
        var decision = EndOfChapter.decide(completionMode, natural, alreadyRead)
        if (decision == EndOfChapter.Decision.COMPLETE && failed > 0) decision = EndOfChapter.Decision.OFFER
        val m = manga
        readLog.add("Final de ${ReadLog.short(chapter.id)} ${if (natural) "leyendo" else "de un salto"}: ${decision.name.lowercase()}${if (failed > 0) " ($failed sin cargar)" else ""}")
        val work = workOf(chapter)
        if (alreadyRead) finishedHere = true
        when (decision) {
            EndOfChapter.Decision.COMPLETE -> {
                alreadyRead = true
                finishedHere = true
                _state.update { it.copy(chapterRead = true) }
                writer.submit("leído ${ReadLog.short(chapter.id)}") {
                    repository.saveProgress(chapter, page, total, m, offset, workId = work?.invoke())
                }
                completeOriginal(chapter)
            }
            else -> {
                writer.submit("final ${ReadLog.short(chapter.id)}") {
                    repository.saveProgress(chapter, page, total, m, offset, canComplete = false, workId = work?.invoke())
                }
                if (decision != EndOfChapter.Decision.NOTHING) {
                    _state.update {
                        it.copy(
                            endOffer = EndOffer(
                                chapter.id,
                                ask = decision == EndOfChapter.Decision.ASK,
                                reason = when {
                                    failed > 0 -> if (failed == 1) "1 página no cargó." else "$failed páginas no cargaron."
                                    natural -> "Has llegado al final."
                                    else -> "Has llegado al final de un salto."
                                },
                            ),
                        )
                    }
                }
            }
        }
    }

    /**
     * Antes de dejar el capítulo con «Siguiente»: si se ha leído hasta su última página sin saltos y aún
     * no consta como leído, se da por leído (modos automático y «preguntar si salto»; nunca en el manual
     * ni si faltan páginas). Queda encolado antes que nada del capítulo siguiente.
     */
    private fun completeBeforeLeaving() {
        val s = _state.value
        val chapter = s.chapter ?: return
        val t = tracker ?: return
        if (alreadyRead || s.pages.isEmpty()) return
        // Por qué no se marca, para el diagnóstico (antes no quedaba rastro de estos casos).
        val reason = when {
            completionMode == com.mangamanhwa.app.data.CompletionMode.MANUAL -> "modo manual"
            !(t.reachedNaturally || t.sawLastPage) -> "no se llegó leyendo a la última página"
            failedPages() > 0 -> "${failedPages()} páginas sin cargar"
            else -> null
        }
        if (reason != null) {
            readLog.add("Siguiente desde ${ReadLog.short(chapter.id)}: sin marcar ($reason)")
            return
        }
        alreadyRead = true
        finishedHere = true
        val total = s.pages.size
        val m = manga
        val work = workOf(chapter)
        readLog.add("Siguiente desde el final de ${ReadLog.short(chapter.id)}: leído")
        writer.submit("leído al pasar ${ReadLog.short(chapter.id)}") {
            repository.saveProgress(chapter, total - 1, total, m, 0, workId = work?.invoke())
        }
        completeOriginal(chapter)
    }

    /**
     * La obra a la que cuenta el progreso de [chapter] si no es la de su propia fuente: un capítulo
     * abierto como alternativa (otra fuente) cuenta para la obra que se estaba leyendo. null: la suya.
     */
    private fun workOf(chapter: Chapter): (suspend () -> String?)? {
        if (chapter.id !in alternativeChapters) return null
        val ref = manga?.id ?: mangaId
        return { repository.works.workIdOf(ref) }
    }

    /**
     * Terminar la alternativa de un capítulo (otra fuente) deja leído también el capítulo de la fuente
     * activa que se estaba leyendo (mismo número): así consta en la lista de la ficha.
     */
    private fun completeOriginal(chapter: Chapter) {
        val original = alternativeOf[chapter.id] ?: return
        if (original.numberValue == null || original.numberValue != chapter.numberValue) return
        readLog.add("También leído ${ReadLog.short(original.id)} (fuente activa)")
        writer.submit("leído ${ReadLog.short(original.id)} por su alternativa") {
            if (repository.progress(original.id)?.completed != true) repository.setChaptersRead(listOf(original), true)
        }
    }

    /** Se pidió ir a la página [page] con la barra de páginas. */
    fun onSeek(page: Int) {
        tracker?.onSeek(page)
    }

    /** El usuario marca como leído el capítulo de [EndOffer]. */
    fun markOfferedRead() {
        val offer = _state.value.endOffer ?: return
        val s = _state.value
        val chapter = s.chapter?.takeIf { it.id == offer.chapterId } ?: return
        _state.update { it.copy(endOffer = null, chapterRead = true) }
        alreadyRead = true
        finishedHere = true
        val m = manga
        val work = workOf(chapter)
        readLog.add("Marcado a mano ${ReadLog.short(chapter.id)}")
        writer.submit("leído a mano ${ReadLog.short(chapter.id)}") {
            repository.saveProgress(chapter, s.pages.lastIndex, s.pages.size, m, offsetNow, workId = work?.invoke())
        }
        completeOriginal(chapter)
    }

    fun dismissOffer() = _state.update { it.copy(endOffer = null) }

    /**
     * «Marcar como leído» desde la tarjeta del final (M2 §10): lo decide el usuario, como el botón del
     * aviso. Nunca se llama sola (cargar la última imagen no marca nada).
     */
    fun markCurrentRead() {
        val s = _state.value
        val chapter = s.chapter ?: return
        if (s.pages.isEmpty() || s.chapterRead) return
        if (s.endOffer?.chapterId == chapter.id) return markOfferedRead()
        _state.update { it.copy(chapterRead = true) }
        alreadyRead = true
        finishedHere = true
        val m = manga
        val work = workOf(chapter)
        readLog.add("Marcado a mano desde el final ${ReadLog.short(chapter.id)}")
        writer.submit("leído a mano ${ReadLog.short(chapter.id)}") {
            repository.saveProgress(chapter, s.pages.lastIndex, s.pages.size, m, offsetNow, workId = work?.invoke())
        }
        completeOriginal(chapter)
    }

    /**
     * Qué hay del capítulo siguiente ahora mismo (M2 §10): descargado, cuántas imágenes están de verdad
     * preparadas o que se cargará al abrirlo. Nunca dice «preparado» si solo se tiene la lista de páginas.
     */
    suspend fun nextAvailability(): String? {
        val next = _state.value.next ?: return null
        if (runCatching { repository.downloads?.localPages(next.id) }.getOrNull() != null) return "Descargado: se abre sin conexión."
        metrics.prefetch.progressOf(next.id)?.let { (prepared, total) ->
            if (prepared > 0) return if (prepared >= total) "Precargado: sus $total imágenes están listas." else "Precargando: $prepared de $total imágenes listas."
        }
        return "Se cargará al abrirlo."
    }

    /** Un capítulo ya leído que se está releyendo: se dejó a medias, ni al principio ni al final. */
    private fun rereading(p: com.mangamanhwa.app.data.local.ChapterProgressEntity) =
        p.completed && p.lastPage in 1 until p.totalPages - 1

    /** Lo que Android guarda por si cierra la app (ver [saved]). Solo memoria: no escribe en disco. */
    private fun remember(chapterId: String, page: Int, offset: Int) {
        saved[KEY_CHAPTER] = chapterId
        saved[KEY_PAGE] = page
        saved[KEY_OFFSET] = offset
    }

    private var pendingSave: (suspend () -> Unit)? = null

    /** Posición dentro de la página actual (milésimas de su alto; lectura vertical). */
    private var offsetNow = 0
    private var saveJob: Job? = null

    /** Guarda ya la página pendiente (al salir, pausar o cambiar de capítulo). */
    private fun flushProgress() {
        val save = pendingSave ?: return
        pendingSave = null
        writer.submit("posición") { save() }
    }

    /** Estado de los guardados del progreso (para el diagnóstico). */
    fun progressDiagnosis(): String = buildString {
        val s = _state.value
        appendLine("Lector:")
        appendLine("· Shiori ${com.mangamanhwa.app.BuildConfig.VERSION_NAME}")
        appendLine("· Modo de lectura: ${s.mode.label}" + if (s.selectedMode == ReaderMode.AUTO) " (automático)" else "")
        s.chapter?.let { appendLine("· Capítulo actual: ${it.displayName} (página ${s.currentPage + 1} de ${s.pages.size})") }
        val failed = failedPages()
        appendLine("· Páginas que no cargaron: $failed")
        val p = prefetchOptions
        appendLine(
            "· Precarga: " + if (p == null) "sin datos" else
                "${p.chapters} capítulos, ${if (p.wifiOnly) "solo Wi-Fi" else "también datos móviles"}, caché ${p.cacheMb} MB" +
                    "; ahora ${if (prefetchAllowedNow()) "permitida" else "en pausa por la red"}, ${prefetched.listCount} listas en memoria",
        )
        appendLine("· Descarga en marcha: ${if (com.mangamanhwa.app.data.ReaderPriority.downloading) "sí" else "no"}; veces que cedió el paso al lector: ${com.mangamanhwa.app.data.ReaderPriority.yields}")
        appendLine("Progreso:")
        appendLine("· Criterio de leído: ${completionMode.label}")
        val t = tracker
        appendLine("· Final leído sin saltos: ${if (t?.reachedNaturally == true) "sí" else "no"}; última página vista: ${if (t?.sawLastPage == true) "sí" else "no"}")
        appendLine("· Ya consta como leído: ${if (alreadyRead) "sí" else "no"}")
        appendLine("· Terminado en esta apertura (ya no se guarda la posición): ${if (finishedHere) "sí" else "no"}")
        s.chapter?.takeIf { it.id in alternativeChapters }?.let { appendLine("· Capítulo de otra fuente: cuenta para esta obra") }
        appendLine("· Guardados pendientes: ${writer.pending}")
        writer.lastWrite?.let { appendLine("· Último guardado: $it") }
        writer.lastError?.let { appendLine("· Último error al guardar: $it") }
        val log = readLog.lines()
        if (log.isNotEmpty()) {
            appendLine("Últimos pasos:")
            log.forEach { appendLine("· $it") }
        }
    }.trimEnd()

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
        activeSince?.let {
            val spent = (now - it).coerceIn(0, MAX_IDLE_MS)
            pendingMillis += spent
        }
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
        writer.close()
        markActive()
        flushReadingTime()
        super.onCleared()
    }

    /** Modo elegido en el menú del lector: para esta obra (como siempre). */
    fun setMode(mode: ReaderMode) = setOption(com.mangamanhwa.app.data.ReaderOption.MODE, mode.name, com.mangamanhwa.app.data.ReaderScope.WORK)

    /**
     * Cambia una preferencia del lector (M2 §22) para [scope]: esta sesión, esta obra o todas. [value]
     * null la quita de ese nivel (vuelve a mandar el siguiente). Las que no son de una obra (brillo,
     * pantalla completa) pedidas para la obra se guardan como generales.
     */
    fun setOption(option: com.mangamanhwa.app.data.ReaderOption, value: String?, scope: com.mangamanhwa.app.data.ReaderScope) {
        val target = if (scope == com.mangamanhwa.app.data.ReaderScope.WORK && !option.perWork) com.mangamanhwa.app.data.ReaderScope.GENERAL else scope
        fun Map<com.mangamanhwa.app.data.ReaderOption, String>.with() = if (value == null) this - option else this + (option to value)
        val before = _state.value.prefs
        val layers = when (target) {
            com.mangamanhwa.app.data.ReaderScope.SESSION -> before.copy(session = before.session.with())
            com.mangamanhwa.app.data.ReaderScope.WORK -> before.copy(work = before.work.with(), session = before.session - option)
            com.mangamanhwa.app.data.ReaderScope.GENERAL -> before.copy(general = before.general.with(), session = before.session - option)
        }
        session = layers.session
        val mode = layers.effective.mode
        // Otro modo, otro orden de lectura: lo que se precargaba se vuelve a pedir desde aquí.
        _state.value.chapter?.let { if (mode != _state.value.selectedMode) startPrefetch(it) }
        _state.update {
            if (mode != it.selectedMode) {
                it.copy(prefs = layers, selectedMode = mode, mode = resolve(mode), startPage = it.currentPage, startOffset = offsetNow)
            } else {
                it.copy(prefs = layers)
            }
        }
        if (target == com.mangamanhwa.app.data.ReaderScope.SESSION) return
        viewModelScope.launch {
            if (target == com.mangamanhwa.app.data.ReaderScope.GENERAL) {
                settings.setReaderOption(option, value)
                return@launch
            }
            val workId = repository.works.ensure(manga?.id ?: mangaId, manga?.title.orEmpty())
            settings.setReaderOption(option, value, workId)
            // «Usar la general»: también lo guardado con las referencias antiguas de la obra.
            if (value == null) modeKeys().forEach { settings.setReaderOption(option, null, it) }
        }
    }

    /**
     * Lo que decide «Automático» (M2 §7) con el formato comprobado de la obra, las etiquetas de su
     * fuente y su idioma original. Nunca por el título.
     */
    private fun autoDecision(): com.mangamanhwa.app.data.AutoMode.Decision {
        val m = manga
        val sourceId = m?.id ?: mangaId
        val format = runCatching {
            val own = repository.extMeta.known.value[sourceId]?.format ?: com.mangamanhwa.app.data.WorkFormat.ofOrigin(originalLanguage)
            repository.formats.resolve(sourceId, own)
        }.getOrNull()
        return com.mangamanhwa.app.data.AutoMode.decide(format, m?.genres.orEmpty(), originalLanguage)
    }

    /** Dónde buscar el modo elegido para esta obra: su identidad y después sus referencias. */
    private suspend fun modeKeys(): List<String> {
        val workId = repository.works.workIdOf(manga?.id ?: mangaId) ?: return listOf(mangaId)
        return listOf(workId) + repository.works.refs(workId).map { it.ref } + mangaId
    }

    companion object {
        private const val KEY_CHAPTER = "reader.chapter"
        private const val KEY_PAGE = "reader.page"
        private const val KEY_OFFSET = "reader.offset"
        private const val FRESH_PAGES_MS = 20_000L
        private const val DOWNLOADED_SCHEME = "shiori-dl"


        /** Tope por intervalo entre páginas (3 min): si se deja el móvil encendido no cuenta todo. */
        private const val MAX_IDLE_MS = 3 * 60_000L
        private const val FLUSH_EVERY_MS = 60_000L
        private const val SAVE_DELAY_MS = 1_500L
        private val timeScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
    }

    private fun resolve(mode: ReaderMode): ReaderMode = when (mode) {
        // Sin idioma original conocido (obras de extensiones) se usa el scroll vertical, que sirve para todo.
        // M2 §7: con el formato comprobado de la obra (antes solo el idioma: sin él, siempre vertical).
        ReaderMode.AUTO -> auto.mode
        else -> mode
    }
}

/** Cuándo cuenta como leído un capítulo al llegar a su final (sin Android, para las pruebas). */
object EndOfChapter {
    enum class Decision { COMPLETE, OFFER, ASK, NOTHING }

    /** Páginas que se pueden avanzar de una vez pasando páginas (un desplazamiento rápido salta varias). */
    const val MAX_STEP = 3

    /**
     * Se llegó a la página [to] desde [from] pasando páginas, no de un salto largo. En capítulos cortos
     * el margen es menor (en uno de 4 páginas solo cuenta pasar de una en una).
     */
    fun natural(from: Int, to: Int, total: Int): Boolean =
        to > from && to - from <= maxStep(total)

    /** Páginas que se pueden avanzar de una vez pasando páginas en un capítulo de [total] páginas. */
    fun maxStep(total: Int): Int = (total / 4).coerceIn(1, MAX_STEP)

    fun decide(mode: com.mangamanhwa.app.data.CompletionMode, natural: Boolean, alreadyRead: Boolean): Decision = when {
        alreadyRead -> Decision.NOTHING
        mode == com.mangamanhwa.app.data.CompletionMode.MANUAL -> Decision.OFFER
        natural -> Decision.COMPLETE
        mode == com.mangamanhwa.app.data.CompletionMode.CONFIRM -> Decision.ASK
        else -> Decision.OFFER
    }
}

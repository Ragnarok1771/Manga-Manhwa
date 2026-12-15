package com.mangamanhwa.app.ui.reader

import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.core.net.toUri
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import com.mangamanhwa.app.data.PageFit
import com.mangamanhwa.app.data.SystemBars
import me.saket.telephoto.zoomable.ZoomableContentLocation
import me.saket.telephoto.zoomable.rememberZoomableState
import me.saket.telephoto.zoomable.zoomable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import androidx.compose.material.icons.filled.Close
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import com.mangamanhwa.app.data.Chapter
import com.mangamanhwa.app.data.ReaderMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import me.saket.telephoto.zoomable.coil3.ZoomableAsyncImage

@Composable
fun ReaderScreen(
    viewModel: ReaderViewModel,
    onBack: () -> Unit,
    /** Abrir un marcador de otra fuente en la suya (M2 §13: no se traslada a la que se está leyendo). */
    onOpenElsewhere: (com.mangamanhwa.app.data.bookmarks.BookmarkEntity) -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var overlay by remember { mutableStateOf(true) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onResume() }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { viewModel.onPause() }
    // Peticiones de salto a una página concreta (desde la barra inferior).
    var jumpRequest by remember { mutableStateOf<Int?>(null) }
    var diagnose by remember { mutableStateOf(false) }
    // Página del diagnóstico pedido desde una página que no cargó (null = la que se ve).
    var diagnosePage by remember { mutableStateOf<Int?>(null) }
    var picker by remember { mutableStateOf(false) }
    // M2: ajustes del lector, tarjeta del final a la vista y brillo mientras se arrastra su barra.
    val prefs = state.prefs.effective
    var settingsOpen by remember { mutableStateOf(false) }
    var previewBrightness by remember { mutableStateOf<Float?>(null) }
    var endCardShown by remember(state.chapter?.id) { mutableStateOf(false) }
    // Zoom de la lectura vertical (M2 §16): empieza sin zoom en cada capítulo y al cambiar de modo.
    val verticalZoom = remember(state.chapter?.id, state.mode) { VerticalZoomState() }
    // Y el de los modos de páginas y la doble página (M3 §2): el de lo que se ve.
    val pagedZoom = remember(state.chapter?.id, state.mode) { PagedZoomState() }
    val zoomScope = rememberCoroutineScope()
    // M2 §13-14: marcadores y notas.
    var bookmarksOpen by remember { mutableStateOf(false) }
    val toastContext = LocalContext.current
    val say: (String) -> Unit = { android.widget.Toast.makeText(toastContext, it, android.widget.Toast.LENGTH_SHORT).show() }
    val markedHere = remember(state.bookmarks, state.currentPage, state.chapter?.id, overlay, bookmarksOpen) { viewModel.bookmarkHere() != null }
    if (bookmarksOpen) {
        com.mangamanhwa.app.ui.bookmarks.BookmarksSheet(
            bookmarks = state.bookmarks,
            notes = state.notes,
            onOpen = { b ->
                bookmarksOpen = false
                if (!viewModel.openBookmark(b)) onOpenElsewhere(b)
            },
            onDelete = { viewModel.deleteBookmark(it.id) },
            onSaveNote = { b, text -> viewModel.setBookmarkNote(b.id, text) },
            onOpenChapterNote = null,
            onSaveChapterNoteOf = viewModel::setNoteOf,
            onDismiss = { bookmarksOpen = false },
            currentSource = state.chapter?.mangaId,
            markedHere = markedHere,
            onMarkHere = { viewModel.toggleBookmark(say) },
            chapterNote = state.chapterNote,
            onSaveChapterNote = viewModel::setChapterNote,
        )
    }
    if (settingsOpen) {
        ReaderSettingsSheet(
            layers = state.prefs,
            autoReason = state.autoReason,
            onSet = viewModel::setOption,
            onPreviewBrightness = { previewBrightness = it },
            onDismiss = { settingsOpen = false },
        )
    }
    val marks by viewModel.chapterMarks.collectAsStateWithLifecycle()
    if (picker) {
        val pickerContext = LocalContext.current
        ChapterPickerSheet(
            chapters = state.chapters,
            current = state.chapter,
            marks = marks,
            online = remember { com.mangamanhwa.app.data.Network.isOnline(pickerContext) },
            onPick = { picker = false; viewModel.openChapter(it.id) },
            onDismiss = { picker = false },
        )
    }
    if (diagnose) {
        val page = diagnosePage?.takeIf { it in state.pages.indices } ?: state.currentPage
        val url = state.pages.getOrNull(page)
        val screenWidth = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width
        val host = url?.let { u ->
            // Solo la web (sin la dirección completa, que puede llevar claves de acceso).
            if (u.startsWith("http")) u.toUri().host else u.toUri().getQueryParameter("u")?.toUri()?.host
        }
        val failure = PageErrors.diagnosis(viewModel.pageRetry[page])
        val text = PageLayout.diagnosis(
            state.sourceName, state.chapter?.displayName, page, state.pages.size,
            url?.let { viewModel.pageInfo[it] }.takeIf { failure == null }, host, screenWidth,
        ).let { if (failure != null) it.replace("Esta página aún no se ha cargado en el modo vertical.", failure) else it }
            .let { base ->
                val loader = SingletonImageLoader.get(LocalContext.current)
                val runtime = Runtime.getRuntime()
                base + "\n\n" + viewModel.metrics.describe(
                    loader.diskCache?.size, loader.diskCache?.maxSize,
                    runtime.totalMemory() - runtime.freeMemory(), runtime.maxMemory(),
                    now = runtimeSnapshot(loader, LocalContext.current),
                ) + "\n\n" + viewModel.metrics.trace.describe(page) + "\n" + viewModel.metrics.trace.summary() +
                    "\n\n" + viewModel.metrics.prefetch.describe() +
                    "\n\n" + viewModel.progressDiagnosis()
            }
        val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { diagnose = false; diagnosePage = null },
            title = { Text(if (diagnosePage != null) "Diagnóstico de la página ${page + 1}" else "Calidad de la página") },
            text = { Text(text, modifier = Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(onClick = { diagnose = false; diagnosePage = null }) { Text("Cerrar") } },
            dismissButton = {
                TextButton(onClick = { clipboard.setText(androidx.compose.ui.text.AnnotatedString(text)) }) { Text("Copiar") }
            },
        )
    }

    // «Siempre ocultas»: las barras del sistema no salen ni con el menú del lector (M2 §17).
    ImmersiveMode(showSystemBars = overlay && prefs.systemBars == SystemBars.WITH_MENU)
    ReaderWindowEffects(prefs.orientation, previewBrightness ?: prefs.brightness)

    val chapterId = state.chapter?.id
    val ready = !state.loading && state.pages.isNotEmpty()
    val atEnd = ready && state.currentPage >= state.pages.lastIndex

    // Al abrir un capítulo se ven las barras un momento y luego se esconden solas. Al final ya no salen
    // solas (tapaban la última página): lo hace la tarjeta del final, después de ella (M2 §10-§11).
    LaunchedEffect(chapterId, ready) {
        if (ready) {
            delay(3_000)
            overlay = false
        }
    }

    // Precarga las próximas páginas solo al disco (no a la memoria): no hay esperas al pasar
    // página y la RAM no se llena con un capítulo entero de golpe. Cada petición se guarda para poder
    // cancelarla: antes se quedaban en cola al cambiar de capítulo o saltar páginas y competían con la
    // página que se estaba leyendo (la lentitud que iba creciendo, auditoría v1.0.62 §4).
    val context = LocalContext.current
    FrameMonitor(viewModel.metrics)
    val requests = remember(chapterId) { HashMap<Int, coil3.request.Disposable>() }
    DisposableEffect(chapterId) {
        onDispose {
            requests.values.forEach { it.dispose() }
            requests.clear()
        }
    }
    LaunchedEffect(chapterId, ready, state.currentPage) {
        if (ready) {
            val loader = SingletonImageLoader.get(context)
            val from = state.currentPage + 1
            val window = from until (from + PREFETCH_AHEAD).coerceAtMost(state.pages.size)
            // Las que quedaron atrás o lejos (se saltó de página) y siguen pendientes, se cancelan.
            requests.entries.removeAll { (index, request) ->
                val stale = index < state.currentPage - 1 || index > state.currentPage + PREFETCH_AHEAD
                if (stale) request.dispose()
                stale
            }
            window.forEach { index ->
                if (index !in requests) {
                    requests[index] = loader.enqueue(
                        ImageRequest.Builder(context)
                            .data(state.pages[index])
                            .memoryCachePolicy(coil3.request.CachePolicy.DISABLED)
                            .decoderFactory(DiskOnlyDecoder)
                            .build(),
                    )
                }
            }
            viewModel.metrics.pending = requests.values.count { !it.job.isCompleted }
        }
    }

    // Capítulos siguientes (§4; M1.2, anexo del lector §6): de una en una, solo al disco, y siempre
    // después de lo que se lee. Empieza en cuanto se ve la primera imagen del actual (sus primeras
    // páginas) y sigue con el resto desde la mitad del capítulo: así, con «Siguiente», la primera imagen
    // ya está. Un solo bucle por capítulo: los cambios no cancelan la imagen que se está pidiendo.
    val upcoming by viewModel.prefetch.collectAsStateWithLifecycle()
    val firstImageShown by viewModel.firstImageShown.collectAsStateWithLifecycle()
    // Con el lector abierto, las descargas piden menos imágenes a la vez (lo que se lee va primero, M1.2).
    DisposableEffect(Unit) {
        com.mangamanhwa.app.data.ReaderPriority.readerOpened()
        onDispose { com.mangamanhwa.app.data.ReaderPriority.readerClosed() }
    }
    DisposableEffect(Unit) {
        val connectivity = context.getSystemService(android.net.ConnectivityManager::class.java)
        viewModel.unmetered = {
            runCatching {
                connectivity?.getNetworkCapabilities(connectivity.activeNetwork)
                    ?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
            }.getOrDefault(false)
        }
        val loader = SingletonImageLoader.get(context)
        viewModel.imageCached = { url -> inDiskCache(loader, url) }
        onDispose {
            viewModel.unmetered = { false }
            viewModel.imageCached = { false }
        }
    }
    LaunchedEffect(chapterId, state.mode) {
        if (chapterId == null) return@LaunchedEffect
        val loader = SingletonImageLoader.get(context)
        val prefetcher = ImagePrefetcher(
            memory = viewModel.prefetched,
            status = viewModel.metrics.prefetch,
            fetch = { url ->
                com.mangamanhwa.app.data.ReaderPriority.prefetching = true
                try {
                    loader.execute(
                        ImageRequest.Builder(context)
                            .data(url)
                            .memoryCachePolicy(coil3.request.CachePolicy.DISABLED)
                            .decoderFactory(DiskOnlyDecoder)
                            .build(),
                    ) is coil3.request.SuccessResult
                } finally {
                    com.mangamanhwa.app.data.ReaderPriority.prefetching = false
                }
            },
            inCache = { url -> inDiskCache(loader, url) },
            allowedNow = viewModel::prefetchAllowedNow,
            awaitTurn = {
                // Lo que se ve va antes (Anexo I §9) y luego la ventana de páginas del actual.
                com.mangamanhwa.app.data.ReaderPriority.awaitReader()
                kotlinx.coroutines.withTimeoutOrNull(WINDOW_WAIT_MS) {
                    requests.values.toList().forEach { it.job.join() }
                }
            },
            metrics = viewModel.metrics,
        )
        prefetcher.run(
            snapshotFlow {
                ImagePrefetcher.Input(
                    PrefetchPlan.stage(firstImageShown, state.currentPage, state.pages.size, PREFETCH_AHEAD),
                    upcoming.filter { it.forChapter == chapterId },
                )
            },
        )
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        val chapter = state.chapter
        when {
            state.error != null -> Column(
                Modifier.align(Alignment.Center).padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(state.error!!, color = Color.White, textAlign = TextAlign.Center)
                Spacer(Modifier.height(16.dp))
                Button(onClick = viewModel::retry) { Text("Reintentar") }
                Spacer(Modifier.height(8.dp))
                AlternativeBox(state, onFind = viewModel::findAlternatives, onOpen = viewModel::openAlternative)
            }
            state.loading || chapter == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            else -> key(chapter.id, state.mode) {
                val pageActions = remember(chapter.id) {
                    PageActions(
                        findAlternative = viewModel::findPageAlternative,
                        diagnose = { index -> diagnosePage = index; diagnose = true },
                    )
                }
                val endCard: @Composable () -> Unit = {
                    ChapterEndCard(
                        state = state,
                        availability = viewModel::nextAvailability,
                        onMark = viewModel::markCurrentRead,
                        onNext = viewModel::openNext,
                        onPrevious = { state.previous?.let { viewModel.openChapter(it.id) } },
                        onBack = onBack,
                    )
                }
                val landscape = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
                    .let { it.width > it.height }
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalPageActions provides pageActions,
                    LocalReaderMetrics provides viewModel.metrics,
                ) {
                when (state.mode) {
                    ReaderMode.VERTICAL -> VerticalReader(
                        state = state,
                        pageInfo = viewModel.pageInfo,
                        pageRetry = viewModel.pageRetry,
                        onPageFailed = viewModel::onPageFailed,
                        onPageLoaded = viewModel::onPageLoaded,
                        onRetryPage = viewModel::retryPage,
                        jumpRequest = jumpRequest,
                        onJumpHandled = { jumpRequest = null },
                        onPageChanged = { page, offset, last, end, user -> viewModel.onPageChanged(page, offset, last, end, user) },
                        onTap = { overlay = !overlay },
                        onEndCardShown = { endCardShown = it },
                        endCard = endCard,
                        zoom = verticalZoom,
                    )
                    else -> PagedReader(
                        state = state,
                        pageRetry = viewModel.pageRetry,
                        onPageFailed = viewModel::onPageFailed,
                        onPageLoaded = viewModel::onPageLoaded,
                        onRetryPage = viewModel::retryPage,
                        rightToLeft = state.mode != ReaderMode.PAGED_LTR,
                        jumpRequest = jumpRequest,
                        onJumpHandled = { jumpRequest = null },
                        onPageChanged = { viewModel.onPageChanged(it) },
                        onToggleOverlay = { overlay = !overlay },
                        onPastEnd = viewModel::onPastEnd,
                        double = prefs.doublePage.active(landscape),
                        fit = prefs.fit,
                        onSpreadShown = { first, last -> viewModel.onPageChanged(last, lastVisible = last, firstVisible = first) },
                        onEndCardShown = { endCardShown = it },
                        endCard = endCard,
                        zoom = pagedZoom,
                    )
                }
                }
            }
        }

        state.pageAlternative?.takeIf { it.chapterId == state.chapter?.id }?.let { alt ->
            PageAlternativeDialog(
                alt,
                onOpen = { viewModel.dismissPageAlternative(); viewModel.openAlternative(it) },
                onDismiss = viewModel::dismissPageAlternative,
                onWiden = viewModel::widenPageAlternative,
            )
        }

        state.endOffer?.let { offer ->
            if (offer.ask) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = viewModel::dismissOffer,
                    title = { Text("¿Marcar como leído?") },
                    text = { Text("${offer.reason} ¿Das por leído ${state.chapter?.displayName ?: "este capítulo"}?") },
                    confirmButton = { TextButton(onClick = viewModel::markOfferedRead) { Text("Marcar como leído") } },
                    dismissButton = { TextButton(onClick = viewModel::dismissOffer) { Text("No") } },
                )
            } else if (!endCardShown) {
                // Con la tarjeta del final a la vista, es ella la que ofrece marcarlo (no dos avisos).
                EndOfferBanner(
                    reason = offer.reason,
                    onMark = viewModel::markOfferedRead,
                    onDismiss = viewModel::dismissOffer,
                    // Por encima de la barra inferior cuando se ve.
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = if (overlay) 132.dp else 24.dp),
                )
            }
        }

        // Con zoom, en cualquier modo, siempre a mano cómo quitarlo (además de pellizcar), también con el
        // menú oculto. Vuelve al tamaño normal sin cambiar de página ni tocar el progreso (M3 §2).
        val vertical = state.mode == ReaderMode.VERTICAL
        if (if (vertical) verticalZoom.zoomed else pagedZoom.zoomed) {
            val factor = if (vertical) verticalZoom.scale else pagedZoom.scale
            androidx.compose.material3.FilledTonalButton(
                onClick = { if (vertical) verticalZoom.reset() else zoomScope.launch { pagedZoom.reset() } },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 16.dp, bottom = if (overlay) 132.dp else 24.dp)
                    .testTag("quitar-zoom"),
            ) { Text(zoomButtonText(factor)) }
        }

        AnimatedVisibility(visible = overlay, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize()) {
                TopOverlay(
                    title = state.mangaTitle,
                    subtitle = chapter?.displayName.orEmpty() + (state.origin?.let { " · desde $it (alternativa)" } ?: ""),
                    selectedMode = state.selectedMode,
                    autoReason = state.autoReason,
                    atEnd = atEnd,
                    onBack = onBack,
                    onHide = { overlay = false },
                    onModeChange = viewModel::setMode,
                    onDiagnose = { diagnose = true },
                    onSettings = { settingsOpen = true },
                    bookmarked = markedHere,
                    onBookmark = { viewModel.toggleBookmark(say) },
                    onBookmarks = { bookmarksOpen = true },
                    onChapters = { picker = true }.takeIf { state.chapters.isNotEmpty() },
                    modifier = Modifier.align(Alignment.TopCenter),
                )
                if (!state.loading && state.pages.isNotEmpty()) {
                    BottomOverlay(
                        state = state,
                        onSeek = { viewModel.onSeek(it); jumpRequest = it },
                        onOpenChapter = { viewModel.openChapter(it) },
                        onNext = viewModel::openNext,
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
            }
        }
    }
}

@Composable
internal fun PagedReader(
    state: ReaderState,
    pageRetry: Map<Int, PageRetry>,
    onPageFailed: (Int, Throwable?) -> Unit,
    onPageLoaded: (Int) -> Unit,
    onRetryPage: (Int) -> Unit,
    rightToLeft: Boolean,
    jumpRequest: Int?,
    onJumpHandled: () -> Unit,
    onPageChanged: (Int) -> Unit,
    onToggleOverlay: () -> Unit,
    onPastEnd: () -> Unit,
    /** Dos páginas a la vez (M2 §8). */
    double: Boolean = false,
    /** Cómo se ajusta una página sola al espacio (M2 §16). */
    fit: PageFit = PageFit.SCREEN,
    /** Se ven las páginas de [first] a [last] (en doble página, las dos del par). null: [onPageChanged]. */
    onSpreadShown: ((first: Int, last: Int) -> Unit)? = null,
    /** Se ve (o se deja de ver) la tarjeta del final. */
    onEndCardShown: (Boolean) -> Unit = {},
    /** Tarjeta del final (M2 §11): una página más después de la última. null: sin ella. */
    endCard: (@Composable () -> Unit)? = null,
    /** Zoom de la página o el par que se ve (M3 §2-3). */
    zoom: PagedZoomState = remember { PagedZoomState() },
) {
    val count = state.pages.size
    // Páginas que al cargar resultaron panorámicas (más anchas que altas): solo cuentan en doble página.
    val wide = remember(count) { mutableStateMapOf<Int, Unit>() }
    val spreads by remember(count, double) {
        derivedStateOf(structuralEqualityPolicy()) {
            if (double) Spreads.of(count, wide.keys.toSet()) else List(count) { listOf(it) }
        }
    }
    val spreadsNow = rememberUpdatedState(spreads)
    val hasCard = endCard != null
    val pagerState = rememberPagerState(initialPage = Spreads.indexOf(spreads, state.startPage)) {
        spreadsNow.value.size + if (hasCard) 1 else 0
    }
    val scope = rememberCoroutineScope()
    // La primera página de lo que se ve: al reagruparse los pares (girar el móvil, una panorámica) se
    // sigue en ella, no en el mismo número de par.
    var anchor by remember { mutableIntStateOf(state.startPage) }

    LaunchedEffect(pagerState) {
        var known: List<List<Int>>? = null
        snapshotFlow { pagerState.currentPage to spreadsNow.value }.distinctUntilChanged().collect { (index, list) ->
            val before = known
            known = list
            if (before != null && before != list && index < before.size) {
                val target = Spreads.indexOf(list, anchor)
                if (target != index) {
                    pagerState.scrollToPage(target)
                    return@collect
                }
            }
            val spread = list.getOrNull(index) ?: return@collect
            anchor = spread.first()
            if (onSpreadShown != null) onSpreadShown(spread.first(), spread.last()) else onPageChanged(spread.last())
        }
    }
    // Solo tiene zoom lo que se ve, y cuenta la página asentada (no la que se cruza a mitad de un paso, que
    // reactivaría el paginador y cortaría la animación): lo que se deja atrás vuelve a su tamaño (M3 §2).
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.distinctUntilChanged().collect { index ->
            zoom.current = index
            zoom.resetOthers()
        }
    }
    // La tarjeta del final, al quedarse en ella (no al rozarla): es pasar de la última página.
    LaunchedEffect(pagerState, hasCard) {
        if (!hasCard) return@LaunchedEffect
        snapshotFlow { pagerState.settledPage >= spreadsNow.value.size }.distinctUntilChanged().collect { onCard ->
            onEndCardShown(onCard)
            if (onCard) onPastEnd()
        }
    }
    LaunchedEffect(jumpRequest) {
        jumpRequest?.let { pagerState.scrollToPage(Spreads.indexOf(spreadsNow.value, it)); onJumpHandled() }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val widthPx = with(LocalDensity.current) { maxWidth.toPx() }
        val onTap: (androidx.compose.ui.geometry.Offset) -> Unit = { offset ->
            // Toques en los bordes: pasar página. Toque en el centro: mostrar/ocultar menú.
            val third = widthPx / 3
            val forward = if (rightToLeft) offset.x < third else offset.x > widthPx - third
            val backward = if (rightToLeft) offset.x > widthPx - third else offset.x < third
            val last = spreadsNow.value.lastIndex
            when {
                forward && pagerState.currentPage >= last ->
                    if (hasCard) scope.launch { pagerState.animateScrollToPage(last + 1) } else onPastEnd()
                forward -> scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
                backward -> scope.launch {
                    pagerState.animateScrollToPage((pagerState.currentPage - 1).coerceAtLeast(0))
                }
                else -> onToggleOverlay()
            }
        }
        // En la tarjeta del final: el borde de «atrás» vuelve a la última página; el de «adelante» no hace
        // nada (nunca se cambia de capítulo sin pulsar el botón, M2 §9); el centro muestra el menú.
        val onCardTap: (androidx.compose.ui.geometry.Offset) -> Unit = { offset ->
            val third = widthPx / 3
            val backward = if (rightToLeft) offset.x > widthPx - third else offset.x < third
            if (backward) {
                scope.launch { pagerState.animateScrollToPage(spreadsNow.value.lastIndex.coerceAtLeast(0)) }
            } else {
                onToggleOverlay()
            }
        }
        val onWide: (Int) -> Unit = { page -> if (page !in wide) wide[page] = Unit }
        // Con zoom, el paginador no se mueve: el arrastre es para la imagen y pasar de página es un gesto
        // aparte (M3 §3). Nunca cambia de capítulo: después de la última página va la tarjeta del final.
        val zoomedSwipe = Modifier.zoomedPageSwipe(zoom) { towardsLeft ->
            val forward = towardsLeft != rightToLeft
            val last = spreadsNow.value.lastIndex
            val current = pagerState.currentPage
            when {
                forward && current >= last -> if (hasCard) scope.launch { pagerState.animateScrollToPage(last + 1) } else onPastEnd()
                forward -> scope.launch { pagerState.animateScrollToPage(current + 1) }
                current > 0 -> scope.launch { pagerState.animateScrollToPage(current - 1) }
            }
        }
        HorizontalPager(
            state = pagerState,
            reverseLayout = rightToLeft,
            // En doble página cada página del visor son dos imágenes: se prepara una menos a cada lado.
            beyondViewportPageCount = if (double) 1 else 2,
            userScrollEnabled = !zoom.zoomed,
            modifier = Modifier.fillMaxSize().then(zoomedSwipe),
        ) { index ->
            val spread = spreadsNow.value.getOrNull(index)
            when {
                spread == null -> Box(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(rightToLeft, widthPx) { detectTapGestures(onTap = onCardTap) }
                        .testTag("tarjeta-final"),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding()) { endCard?.invoke() }
                }
                spread.size == 1 -> SinglePage(
                    index = index,
                    zoom = zoom,
                    page = spread[0],
                    url = state.pages[spread[0]],
                    retry = pageRetry[spread[0]],
                    // En doble página una página sola (portada, panorámica) se ve entera.
                    fit = if (double) PageFit.SCREEN else fit,
                    onPageFailed = onPageFailed,
                    onPageLoaded = onPageLoaded,
                    onRetryPage = onRetryPage,
                    onWide = onWide,
                    onTap = onTap,
                )
                else -> DoubleSpread(
                    index = index,
                    zoom = zoom,
                    pages = Spreads.leftToRight(spread, rightToLeft),
                    urls = state.pages,
                    pageRetry = pageRetry,
                    onPageFailed = onPageFailed,
                    onPageLoaded = onPageLoaded,
                    onRetryPage = onRetryPage,
                    onWide = onWide,
                    onTap = onTap,
                )
            }
        }
    }
}

/**
 * La petición de una página del lector por páginas: la misma que antes, pero sabiendo si falló (para
 * ofrecer Reintentar) y si es panorámica. Al reintentar no se usa la caché (podía tener una copia rota).
 */
@Composable
private fun rememberPageRequest(
    page: Int,
    url: String,
    token: Int,
    onPageFailed: (Int, Throwable?) -> Unit,
    onPageLoaded: (Int) -> Unit,
    onWide: (Int) -> Unit,
): Pair<ImageRequest, androidx.compose.runtime.MutableState<Boolean>> {
    val context = LocalContext.current
    val failed = remember(url, token) { mutableStateOf(false) }
    val model = remember(url, token) {
        ImageRequest.Builder(context)
            .data(url)
            .apply {
                if (token > 0) {
                    memoryCachePolicy(coil3.request.CachePolicy.WRITE_ONLY)
                    diskCachePolicy(coil3.request.CachePolicy.WRITE_ONLY)
                }
            }
            .listener(
                onError = { _, result -> failed.value = true; onPageFailed(page, result.throwable) },
                onSuccess = { _, result ->
                    onPageLoaded(page)
                    if (result.image.width > result.image.height) onWide(page)
                },
            )
            .build()
    }
    return model to failed
}

/** Una página sola, con zoom (telephoto) y el ajuste elegido. */
@Composable
private fun SinglePage(
    index: Int,
    zoom: PagedZoomState,
    page: Int,
    url: String,
    retry: PageRetry?,
    fit: PageFit,
    onPageFailed: (Int, Throwable?) -> Unit,
    onPageLoaded: (Int) -> Unit,
    onRetryPage: (Int) -> Unit,
    onWide: (Int) -> Unit,
    onTap: (androidx.compose.ui.geometry.Offset) -> Unit,
) {
    val (model, failedState) = rememberPageRequest(page, url, retry?.token ?: 0, onPageFailed, onPageLoaded, onWide)
    val failed by failedState
    val zoomable = rememberZoomableState()
    DisposableEffect(index, zoomable) {
        zoom.register(index, zoomable)
        onDispose { zoom.unregister(index, zoomable) }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        // Se ve mientras carga la imagen (que se dibuja encima al llegar).
        if (!failed) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = Color.White.copy(alpha = 0.6f))
                retry?.working?.let { Text(it, color = Color.LightGray, modifier = Modifier.padding(top = 8.dp)) }
            }
        }
        ZoomableAsyncImage(
            model = model,
            contentDescription = "Página ${page + 1}",
            contentScale = PageFits.scale(fit),
            alignment = PageFits.alignment(fit),
            modifier = Modifier.fillMaxSize(),
            state = me.saket.telephoto.zoomable.rememberZoomableImageState(zoomable),
            onClick = onTap,
        )
        if (failed) PageFailedBox(page, retry, onRetry = { onRetryPage(page) })
    }
}

/**
 * Dos páginas juntas (M2 §8), dibujadas de izquierda a derecha ya en su orden ([pages]) y pegadas al
 * centro como un libro abierto. Se amplían juntas; cada una conserva su proporción (nunca se deforma).
 */
@Composable
private fun DoubleSpread(
    index: Int,
    zoom: PagedZoomState,
    pages: List<Int>,
    urls: List<String>,
    pageRetry: Map<Int, PageRetry>,
    onPageFailed: (Int, Throwable?) -> Unit,
    onPageLoaded: (Int) -> Unit,
    onRetryPage: (Int) -> Unit,
    onWide: (Int) -> Unit,
    onTap: (androidx.compose.ui.geometry.Offset) -> Unit,
) {
    val zoomable = rememberZoomableState()
    LaunchedEffect(zoomable) { zoomable.setContentLocation(ZoomableContentLocation.SameAsLayoutBounds) }
    DisposableEffect(index, zoomable) {
        zoom.register(index, zoomable)
        onDispose { zoom.unregister(index, zoomable) }
    }
    Row(Modifier.fillMaxSize().zoomable(zoomable, onClick = onTap)) {
        pages.forEachIndexed { i, page ->
            val retry = pageRetry[page]
            val (model, failedState) = rememberPageRequest(page, urls[page], retry?.token ?: 0, onPageFailed, onPageLoaded, onWide)
            val failed by failedState
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                if (!failed) CircularProgressIndicator(color = Color.White.copy(alpha = 0.6f))
                coil3.compose.AsyncImage(
                    model = model,
                    contentDescription = "Página ${page + 1}",
                    contentScale = ContentScale.Fit,
                    // La de la izquierda, pegada a la derecha, y al revés: el lomo en el centro.
                    alignment = if (i == 0) Alignment.CenterEnd else Alignment.CenterStart,
                    modifier = Modifier.fillMaxSize(),
                )
                if (failed) PageFailedBox(page, retry, onRetry = { onRetryPage(page) })
            }
        }
    }
}

@Composable
private fun VerticalReader(
    state: ReaderState,
    jumpRequest: Int?,
    onJumpHandled: () -> Unit,
    onPageChanged: (page: Int, offset: Int, lastVisible: Int, endVisible: Boolean, userDriven: Boolean) -> Unit,
    onTap: () -> Unit,
    pageInfo: MutableMap<String, PageInfo>,
    pageRetry: Map<Int, PageRetry>,
    onPageFailed: (Int, Throwable?) -> Unit,
    onPageLoaded: (Int) -> Unit,
    onRetryPage: (Int) -> Unit,
    onEndCardShown: (Boolean) -> Unit = {},
    endCard: (@Composable () -> Unit)? = null,
    zoom: VerticalZoomState = remember { VerticalZoomState() },
) {
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = state.startPage)
    val widthPx = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width

    // Volver a la posición dentro de la página (una página de manhwa puede medir varias pantallas):
    // cuando se conoce su alto real, si el usuario aún no se ha movido.
    LaunchedEffect(Unit) {
        val offset = state.startOffset
        val url = state.pages.getOrNull(state.startPage) ?: return@LaunchedEffect
        if (offset <= 0) return@LaunchedEffect
        kotlinx.coroutines.withTimeoutOrNull(RESTORE_WAIT_MS) {
            snapshotFlow { pageInfo[url] }.first { it != null }
            androidx.compose.runtime.withFrameNanos { }
            val untouched = listState.firstVisibleItemIndex == state.startPage && listState.firstVisibleItemScrollOffset == 0
            val size = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == state.startPage }?.size
            if (untouched && size != null && size > 0) listState.scrollToItem(state.startPage, size * offset / 1000)
        }
    }

    // Solo cuenta como leer lo que mueve el usuario (arrastrar o deslizar), no lo que hace la app
    // (restaurar la posición o un salto con la barra de páginas).
    var dragged by remember { mutableStateOf(false) }
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect {
            if (it is androidx.compose.foundation.interaction.DragInteraction.Start) dragged = true
        }
    }
    // La lista de páginas puede cambiar sin recrear el lector (una página que recibe una dirección nueva
    // al reintentar): antes se leía la del momento de abrirlo y, si era la última, su final no se
    // detectaba nunca (revisión v1.0.89 §11).
    val pagesNow by androidx.compose.runtime.rememberUpdatedState(state.pages)
    val zoomNow by androidx.compose.runtime.rememberUpdatedState(zoom)
    LaunchedEffect(listState) {
        snapshotFlow {
            val pages = pagesNow
            val lastIndex = pages.lastIndex
            val info = listState.layoutInfo
            // El final es ver el borde inferior de la última página ya cargada (o que no pudo cargar), no
            // que la última sea la primera visible: con varias páginas cortas a la vista, o con una sola
            // imagen muy larga, eso no pasa (Anexo I §5).
            val lastSettled = pages.getOrNull(lastIndex)?.let { pageInfo[it] != null } == true ||
                pageRetry[lastIndex]?.failure != null
            // Con zoom (M2 §16) cuenta lo que se ve en la vista ampliada, no toda la lista.
            val seen = seenView(
                items = info.visibleItemsInfo.map { SeenItem(it.index, it.offset, it.size) },
                viewportStart = info.viewportStartOffset,
                viewportEnd = info.viewportEndOffset,
                firstIndex = listState.firstVisibleItemIndex,
                firstScroll = listState.firstVisibleItemScrollOffset,
                lastIndex = lastIndex,
                lastSettled = lastSettled,
                scale = zoomNow.scale,
                offsetY = zoomNow.offsetY,
                tolerance = END_TOLERANCE_PX,
            )
            val first = seen.first
            val offset = seen.offset
            val lastVisible = seen.lastVisible
            val endVisible = seen.endVisible
            ReaderView(
                page = if (endVisible) lastIndex else first,
                offset = if (endVisible && first != lastIndex) 0 else offset,
                lastVisible = lastVisible,
                endVisible = endVisible,
                userDriven = dragged,
            )
        }.distinctUntilChanged().collect { v -> onPageChanged(v.page, v.offset, v.lastVisible, v.endVisible, v.userDriven) }
    }
    // La tarjeta del final (M2 §10) va justo después de la última página.
    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.any { it.index == pagesNow.size } }
            .distinctUntilChanged()
            .collect { onEndCardShown(it && endCard != null) }
    }
    LaunchedEffect(jumpRequest) {
        jumpRequest?.let {
            dragged = false
            listState.scrollToItem(it)
            onJumpHandled()
        }
    }

    val typicalRatio by remember { androidx.compose.runtime.derivedStateOf { PageLayout.typicalRatio(pageInfo.values) } }

    // Zoom con dos dedos (M2 §16): los gestos en esta caja, que no se amplía; la lista se dibuja ampliada
    // dentro de ella. Sin zoom, la lista va como siempre.
    Box(
        Modifier
            .fillMaxSize()
            .clipToBounds()
            .testTag("lista-vertical")
            .verticalZoom(zoom, listState) { dragged = true },
    ) {
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .verticalZoomLayer(zoom)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onTap() },
    ) {
        // Clave por posición: si una página recibe una dirección nueva al reintentar, la lista no se mueve.
        itemsIndexed(state.pages, key = { index, _ -> index }) { index, url ->
            VerticalPage(
                url = url,
                index = index,
                widthPx = widthPx,
                info = pageInfo[url],
                onInfo = { pageInfo[url] = it },
                retry = pageRetry[index],
                fallbackRatio = typicalRatio,
                onFailed = { onPageFailed(index, it) },
                onLoaded = { onPageLoaded(index) },
                onRetry = { onRetryPage(index) },
            )
        }
        // Tarjeta del final, tras la última imagen; y un hueco para que no quede tapada por la barra inferior.
        item(key = "fin") {
            Column(Modifier.fillMaxWidth().padding(top = 24.dp)) {
                endCard?.invoke()
                Spacer(Modifier.height(160.dp))
            }
        }
    }
    }
}

@Composable
private fun TopOverlay(
    title: String,
    subtitle: String,
    selectedMode: ReaderMode,
    autoReason: String?,
    atEnd: Boolean,
    onBack: () -> Unit,
    onHide: () -> Unit,
    onModeChange: (ReaderMode) -> Unit,
    onDiagnose: () -> Unit,
    onSettings: () -> Unit,
    bookmarked: Boolean,
    onBookmark: () -> Unit,
    onBookmarks: () -> Unit,
    onChapters: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    var menu by remember { mutableStateOf(false) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.8f))
            .statusBarsPadding()
            .padding(4.dp),
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Atrás", tint = Color.White)
        }
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (atEnd) "$subtitle · Final" else subtitle,
                color = if (atEnd) MaterialTheme.colorScheme.primary else Color.LightGray,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (onChapters != null) {
            IconButton(onClick = onChapters) {
                Icon(Icons.AutoMirrored.Filled.List, contentDescription = "Capítulos", tint = Color.White)
            }
        }
        // Marcador de la página que se ve (M2 §13): tocar lo pone o lo quita.
        IconButton(onClick = onBookmark, modifier = Modifier.testTag("boton-marcador")) {
            Icon(
                if (bookmarked) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                contentDescription = if (bookmarked) "Quitar el marcador de esta página" else "Marcar esta página",
                tint = if (bookmarked) MaterialTheme.colorScheme.primary else Color.White,
            )
        }
        // Esconde las dos barras: solo queda el manga en pantalla (tocar el centro las vuelve a mostrar).
        IconButton(onClick = onHide) {
            Icon(Icons.Default.Fullscreen, contentDescription = "Pantalla completa", tint = Color.White)
        }
        Box {
            IconButton(onClick = { menu = true }) {
                Icon(Icons.Default.AutoStories, contentDescription = "Modo de lectura", tint = Color.White)
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                ReaderMode.entries.forEach { mode ->
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(if (mode == selectedMode) "✓ ${mode.label}" else mode.label)
                                // Por qué «Automático» elige lo que elige (M2 §7).
                                if (mode == ReaderMode.AUTO && autoReason != null) {
                                    Text(autoReason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        },
                        onClick = { menu = false; onModeChange(mode) },
                    )
                }
                DropdownMenuItem(
                    text = { Text("Marcadores y notas…") },
                    onClick = { menu = false; onBookmarks() },
                )
                DropdownMenuItem(
                    text = { Text("Ajustes del lector…") },
                    onClick = { menu = false; onSettings() },
                )
                DropdownMenuItem(
                    text = { Text("Calidad de esta página") },
                    onClick = { menu = false; onDiagnose() },
                )
            }
        }
    }
}

@Composable
private fun BottomOverlay(
    state: ReaderState,
    onSeek: (Int) -> Unit,
    onOpenChapter: (String) -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    val total = state.pages.size
    val shown = dragging?.toInt() ?: state.currentPage
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.8f))
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { state.previous?.let { onOpenChapter(it.id) } }, enabled = state.previous != null) {
                Icon(Icons.Default.SkipPrevious, contentDescription = "Capítulo anterior")
            }
            Text(
                "${shown + 1} / $total",
                color = Color.White,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(onClick = onNext, enabled = state.next != null) {
                Icon(Icons.Default.SkipNext, contentDescription = "Capítulo siguiente")
            }
        }
        if (total > 1) {
            Slider(
                value = (dragging ?: state.currentPage.toFloat()),
                onValueChange = { dragging = it },
                onValueChangeFinished = {
                    dragging?.let { onSeek(it.toInt()) }
                    dragging = null
                },
                valueRange = 0f..(total - 1).toFloat(),
            )
        }
    }
}

/** Pantalla completa mientras se lee; la pantalla no se apaga sola. */
@Composable
internal fun ImmersiveMode(showSystemBars: Boolean) {
    val activity = LocalActivity.current ?: return
    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose {
            view.keepScreenOn = false
            WindowCompat.getInsetsController(activity.window, view).show(WindowInsetsCompat.Type.systemBars())
        }
    }
    LaunchedEffect(showSystemBars) {
        val controller = WindowCompat.getInsetsController(activity.window, view)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (showSystemBars) {
            controller.show(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
    }
}

/** Cuánto esperar a que cargue la página para volver a la posición dentro de ella. */
private const val RESTORE_WAIT_MS = 15_000L

/** Páginas que se descargan por adelantado mientras se lee. */
private const val PREFETCH_AHEAD = 6

/** Lo más que la precarga de los siguientes espera a la ventana de páginas del actual. */
private const val WINDOW_WAIT_MS = 15_000L

/** Aviso discreto al final de un capítulo que no se ha dado por leído solo. */
@Composable
internal fun EndOfferBanner(onMark: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier, reason: String? = null) {
    androidx.compose.material3.Surface(
        shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
        tonalElevation = 6.dp,
        shadowElevation = 6.dp,
        modifier = modifier.padding(horizontal = 16.dp).testTag(END_OFFER_TAG),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp, end = 4.dp)) {
            Text(
                listOfNotNull(reason?.takeIf { it.contains("no carg") }, "¿Lo das por leído?").joinToString(" "),
                style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f, fill = false),
            )
            TextButton(onClick = onMark) { Text("Marcar como leído") }
            androidx.compose.material3.IconButton(onClick = onDismiss) {
                androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Default.Close, contentDescription = "Cerrar")
            }
        }
    }
}

internal const val END_OFFER_TAG = "end-offer"

/** Margen (px) para dar por visto el borde inferior de la última página. */
private const val END_TOLERANCE_PX = 8

/** Lo que muestra la lista vertical en un momento dado (para el lector). */
private data class ReaderView(val page: Int, val offset: Int, val lastVisible: Int, val endVisible: Boolean, val userDriven: Boolean)

const val ALTERNATIVE_TAG = "reader-alternative"

/**
 * "Buscar alternativa" cuando un capítulo no carga: el mismo capítulo en las otras fuentes vinculadas.
 * Cada una dice de dónde es; se lee entera desde ahí (no se mezclan páginas de dos fuentes).
 */
internal const val PAGE_ALTERNATIVE_DIALOG_TAG = "page-alternative-dialog"
internal const val PAGE_ALTERNATIVE_SUMMARY_TAG = "page-alternative-summary"
internal const val PAGE_ALTERNATIVE_WIDEN_TAG = "page-alternative-widen"

/**
 * Resultado de «Buscar alternativa» desde una página (§5). Se ofrece el capítulo entero en la otra
 * fuente, desde el principio: no se sustituye una página suelta (otra edición puede estar paginada o
 * recortada distinto) y las descargas no se tocan. Lo de la búsqueda ampliada va marcado como pendiente
 * de confirmar (no se vincula a la obra).
 */
@Composable
internal fun PageAlternativeDialog(
    alt: PageAlternative,
    onOpen: (com.mangamanhwa.app.data.works.AlternativeChapter) -> Unit,
    onDismiss: () -> Unit,
    onWiden: () -> Unit = {},
) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(PAGE_ALTERNATIVE_DIALOG_TAG),
        title = { Text("Alternativa para la página ${alt.page + 1}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "Se abre el capítulo entero en la otra fuente, desde el principio: no se cambia una página suelta " +
                        "(puede estar paginada distinto) y tus descargas no se tocan.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                alt.step?.let { step ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(step, modifier = Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodySmall)
                    }
                }
                val linked = alt.linked.orEmpty()
                val extended = alt.extended.orEmpty()
                if (linked.isNotEmpty()) Text("En tus fuentes de esta obra:", fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                linked.forEach { a ->
                    TextButton(onClick = { onOpen(a) }) { Text("Leer en ${a.sourceName} · ${a.chapter.displayName} (${a.chapter.languageLabel})") }
                }
                if (extended.isNotEmpty()) {
                    Text("En otras fuentes (pendiente de confirmar que es la misma obra):", fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                    extended.forEach { a ->
                        TextButton(onClick = { onOpen(a) }) { Text("Leer en ${a.sourceName} · ${a.chapter.displayName} (${a.chapter.languageLabel}) · sin confirmar") }
                    }
                }
                if (!alt.searching && linked.isEmpty() && extended.isEmpty()) {
                    Text(
                        "No se encontró este capítulo con el mismo número, estructura e idioma ni en tus fuentes de esta obra ni " +
                            "en la búsqueda ampliada (o no respondieron). Prueba «Reintentar página» más tarde.",
                    )
                }
                // Lo revisado (auditoría v1.0.74 §7): una búsqueda parcial nunca dice que ninguna fuente lo tenga.
                val search = alt.search
                if (!alt.searching && linked.isEmpty() && search != null) {
                    Text(
                        search.summary(),
                        modifier = Modifier.testTag(PAGE_ALTERNATIVE_SUMMARY_TAG),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
        dismissButton = alt.search?.takeIf { !alt.searching && alt.linked.orEmpty().isEmpty() && it.canWiden }?.let {
            { TextButton(onClick = onWiden, modifier = Modifier.testTag(PAGE_ALTERNATIVE_WIDEN_TAG)) { Text("Ampliar búsqueda") } }
        },
    )
}

@Composable
internal fun AlternativeBox(
    state: ReaderState,
    onFind: () -> Unit,
    onOpen: (com.mangamanhwa.app.data.works.AlternativeChapter) -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.testTag(ALTERNATIVE_TAG)) {
        val found = state.alternatives
        when {
            state.searchingAlternative -> Text(
                "Buscando este capítulo en tus otras fuentes de esta obra…",
                color = Color.White,
                textAlign = TextAlign.Center,
            )
            found == null -> androidx.compose.material3.OutlinedButton(onClick = onFind) { Text("Buscar alternativa", color = Color.White) }
            found.isEmpty() -> Text(
                "No está en tus otras fuentes de esta obra con el mismo número y la misma estructura " +
                    "(o no respondieron). Puedes vincular otra con «Buscar en otras fuentes» en la ficha.",
                color = Color.White,
                textAlign = TextAlign.Center,
            )
            else -> {
                Text("También está en:", color = Color.White)
                found.forEach { alt ->
                    androidx.compose.material3.TextButton(onClick = { onOpen(alt) }) {
                        Text("Leer en ${alt.sourceName} · ${alt.chapter.displayName} (${alt.chapter.languageLabel})", textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}


/** ¿Sigue [url] en la caché de disco? (una imagen precargada puede haberse descartado por el límite). */
private suspend fun inDiskCache(loader: coil3.ImageLoader, url: String): Boolean =
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching { loader.diskCache?.openSnapshot(url)?.use { true } == true }.getOrDefault(false)
    }

/** Memoria y recolector de basura ahora (para el diagnóstico de fluidez). */
private fun runtimeSnapshot(loader: coil3.ImageLoader?, context: android.content.Context): ReaderMetrics.RuntimeSnapshot {
    fun stat(name: String) = runCatching { android.os.Debug.getRuntimeStat(name)?.toLongOrNull() }.getOrNull()
    return ReaderMetrics.RuntimeSnapshot(
        nativeBytes = android.os.Debug.getNativeHeapAllocatedSize(),
        gcCount = stat("art.gc.gc-count"),
        gcBlockingCount = stat("art.gc.blocking-gc-count"),
        gcTimeMs = stat("art.gc.gc-time"),
        imageMemoryBytes = loader?.memoryCache?.size,
        imageMemoryMaxBytes = loader?.memoryCache?.maxSize,
        thermal = if (android.os.Build.VERSION.SDK_INT >= 29) {
            runCatching { context.getSystemService(android.os.PowerManager::class.java)?.currentThermalStatus }.getOrNull()
        } else {
            null
        },
    )
}

/**
 * Mide cada fotograma que se dibuja mientras el lector está abierto (FrameMetrics de Android, en un hilo
 * aparte para no cargar el de la pantalla) y apunta qué otro trabajo había a la vez (Anexo I §3-4).
 */
@Composable
private fun FrameMonitor(metrics: ReaderMetrics) {
    val context = LocalContext.current
    val loader = remember(context) { SingletonImageLoader.get(context) }
    LaunchedEffect(Unit) { metrics.markStart(runtimeSnapshot(loader, context)) }
    // Temperatura: en sesiones largas el móvil puede calentarse y bajar el rendimiento (Anexo I §2).
    DisposableEffect(context) {
        if (android.os.Build.VERSION.SDK_INT < 29) return@DisposableEffect onDispose { }
        val power = context.getSystemService(android.os.PowerManager::class.java) ?: return@DisposableEffect onDispose { }
        val listener = android.os.PowerManager.OnThermalStatusChangedListener { status ->
            if (status > (metrics.thermalMax ?: -1)) metrics.thermalMax = status
        }
        val added = runCatching { power.addThermalStatusListener(listener) }.isSuccess
        onDispose { if (added) runCatching { power.removeThermalStatusListener(listener) } }
    }
    DisposableEffect(context) {
        var activity: android.content.Context? = context
        while (activity is android.content.ContextWrapper && activity !is android.app.Activity) activity = activity.baseContext
        val window = (activity as? android.app.Activity)?.window ?: return@DisposableEffect onDispose { }
        val thread = android.os.HandlerThread("shiori-frames").apply { start() }
        val frames = metrics.frames
        runCatching { window.decorView.display?.refreshRate }.getOrNull()?.takeIf { it >= 30f }?.let { frames.budgetMs = 1000.0 / it }
        val listener = android.view.Window.OnFrameMetricsAvailableListener { _, m, _ ->
            if (m.getMetric(android.view.FrameMetrics.FIRST_DRAW_FRAME) == 1L) return@OnFrameMetricsAvailableListener
            // Desde Android 12 cada fotograma trae su plazo real (la pantalla puede cambiar de 60 a 120 Hz).
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                val deadline = m.getMetric(android.view.FrameMetrics.DEADLINE)
                if (deadline > 0) frames.budgetMs = deadline / 1_000_000.0
            }
            frames.add(
                m.getMetric(android.view.FrameMetrics.TOTAL_DURATION) / 1_000_000.0,
                FrameStats.Context(
                    visibleLoading = com.mangamanhwa.app.data.ReaderPriority.visibleLoads > 0,
                    prefetching = com.mangamanhwa.app.data.ReaderPriority.prefetching,
                    downloading = com.mangamanhwa.app.data.ReaderPriority.downloading,
                ),
            )
        }
        val attached = runCatching { window.addOnFrameMetricsAvailableListener(listener, android.os.Handler(thread.looper)) }.isSuccess
        onDispose {
            if (attached) runCatching { window.removeOnFrameMetricsAvailableListener(listener) }
            thread.quitSafely()
        }
    }
}

/** «Quitar zoom (2,0×)», o sin el número si aún no se sabe. */
internal fun zoomButtonText(factor: Float?): String =
    if (factor == null || factor <= 1.01f) "Quitar zoom"
    else "Quitar zoom (${String.format(java.util.Locale.ROOT, "%.1f", factor).replace('.', ',')}×)"

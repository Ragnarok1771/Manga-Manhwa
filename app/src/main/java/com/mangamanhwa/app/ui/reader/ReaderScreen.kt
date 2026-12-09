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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.core.net.toUri
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoStories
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
import kotlinx.coroutines.launch
import me.saket.telephoto.zoomable.coil3.ZoomableAsyncImage

@Composable
fun ReaderScreen(
    viewModel: ReaderViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var overlay by remember { mutableStateOf(true) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onResume() }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { viewModel.onPause() }
    // Peticiones de salto a una página concreta (desde la barra inferior).
    var jumpRequest by remember { mutableStateOf<Int?>(null) }
    var diagnose by remember { mutableStateOf(false) }
    if (diagnose) {
        val page = state.currentPage
        val url = state.pages.getOrNull(page)
        val screenWidth = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width
        val text = PageLayout.diagnosis(
            state.sourceName, state.chapter?.displayName, page, state.pages.size, url?.let { viewModel.pageInfo[it] },
            url?.takeIf { it.startsWith("http") }?.toUri()?.host, screenWidth,
        )
        val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { diagnose = false },
            title = { Text("Calidad de la página") },
            text = { Text(text) },
            confirmButton = { TextButton(onClick = { diagnose = false }) { Text("Cerrar") } },
            dismissButton = {
                TextButton(onClick = { clipboard.setText(androidx.compose.ui.text.AnnotatedString(text)) }) { Text("Copiar") }
            },
        )
    }

    ImmersiveMode(showSystemBars = overlay)

    val chapterId = state.chapter?.id
    val ready = !state.loading && state.pages.isNotEmpty()
    val atEnd = ready && state.currentPage >= state.pages.lastIndex
    val atEndNow by rememberUpdatedState(atEnd)

    // Al abrir un capítulo se ven las barras un momento y luego se esconden solas.
    LaunchedEffect(chapterId, ready) {
        if (ready) {
            delay(3_000)
            if (!atEndNow) overlay = false
        }
    }
    // Al llegar a la última página aparecen las barras con el botón del siguiente capítulo.
    LaunchedEffect(chapterId, atEnd) { if (atEnd) overlay = true }

    // Precarga las próximas páginas solo al disco (no a la memoria): no hay esperas al pasar
    // página y la RAM no se llena con un capítulo entero de golpe.
    val context = LocalContext.current
    val prefetched = remember(chapterId) { HashSet<Int>() }
    LaunchedEffect(chapterId, ready, state.currentPage) {
        if (ready) {
            val loader = SingletonImageLoader.get(context)
            val from = state.currentPage + 1
            (from until (from + PREFETCH_AHEAD).coerceAtMost(state.pages.size)).forEach { index ->
                if (prefetched.add(index)) {
                    loader.enqueue(
                        ImageRequest.Builder(context)
                            .data(state.pages[index])
                            .memoryCachePolicy(coil3.request.CachePolicy.DISABLED)
                            .build(),
                    )
                }
            }
        }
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
            }
            state.loading || chapter == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            else -> key(chapter.id, state.mode) {
                when (state.mode) {
                    ReaderMode.VERTICAL -> VerticalReader(
                        state = state,
                        pageInfo = viewModel.pageInfo,
                        jumpRequest = jumpRequest,
                        onJumpHandled = { jumpRequest = null },
                        onPageChanged = viewModel::onPageChanged,
                        onTap = { overlay = !overlay },
                    )
                    else -> PagedReader(
                        state = state,
                        rightToLeft = state.mode != ReaderMode.PAGED_LTR,
                        jumpRequest = jumpRequest,
                        onJumpHandled = { jumpRequest = null },
                        onPageChanged = viewModel::onPageChanged,
                        onToggleOverlay = { overlay = !overlay },
                        onPastEnd = { overlay = true },
                    )
                }
            }
        }

        AnimatedVisibility(visible = overlay, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize()) {
                TopOverlay(
                    title = state.mangaTitle,
                    subtitle = chapter?.displayName.orEmpty(),
                    selectedMode = state.selectedMode,
                    atEnd = atEnd,
                    onBack = onBack,
                    onHide = { overlay = false },
                    onModeChange = viewModel::setMode,
                    onDiagnose = { diagnose = true },
                    modifier = Modifier.align(Alignment.TopCenter),
                )
                if (!state.loading && state.pages.isNotEmpty()) {
                    BottomOverlay(
                        state = state,
                        atEnd = atEnd,
                        onSeek = { jumpRequest = it },
                        onOpenChapter = viewModel::openChapter,
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
            }
        }
    }
}

@Composable
private fun PagedReader(
    state: ReaderState,
    rightToLeft: Boolean,
    jumpRequest: Int?,
    onJumpHandled: () -> Unit,
    onPageChanged: (Int) -> Unit,
    onToggleOverlay: () -> Unit,
    onPastEnd: () -> Unit,
) {
    val pagerState = rememberPagerState(initialPage = state.startPage) { state.pages.size }
    val scope = rememberCoroutineScope()

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }.distinctUntilChanged().collect { page ->
            onPageChanged(page)
        }
    }
    LaunchedEffect(jumpRequest) {
        jumpRequest?.let { pagerState.scrollToPage(it); onJumpHandled() }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val widthPx = with(LocalDensity.current) { maxWidth.toPx() }
        HorizontalPager(
            state = pagerState,
            reverseLayout = rightToLeft,
            beyondViewportPageCount = 2,
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                // Se ve mientras carga la imagen (que se dibuja encima al llegar).
                CircularProgressIndicator(color = Color.White.copy(alpha = 0.6f))
                ZoomableAsyncImage(
                    model = state.pages[page],
                    contentDescription = "Página ${page + 1}",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                    onClick = { offset ->
                        // Toques en los bordes: pasar página. Toque en el centro: mostrar/ocultar menú.
                        val third = widthPx / 3
                        val forward = if (rightToLeft) offset.x < third else offset.x > widthPx - third
                        val backward = if (rightToLeft) offset.x > widthPx - third else offset.x < third
                        when {
                            forward && pagerState.currentPage >= state.pages.lastIndex -> onPastEnd()
                            forward -> scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
                            backward -> scope.launch {
                                pagerState.animateScrollToPage((pagerState.currentPage - 1).coerceAtLeast(0))
                            }
                            else -> onToggleOverlay()
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun VerticalReader(
    state: ReaderState,
    jumpRequest: Int?,
    onJumpHandled: () -> Unit,
    onPageChanged: (Int) -> Unit,
    onTap: () -> Unit,
    pageInfo: MutableMap<String, PageInfo>,
) {
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = state.startPage)
    val widthPx = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width

    LaunchedEffect(listState) {
        snapshotFlow {
            // Si ya no se puede bajar más, se ha llegado al final del capítulo.
            if (!listState.canScrollForward && listState.layoutInfo.totalItemsCount > 0) {
                state.pages.lastIndex
            } else {
                listState.firstVisibleItemIndex.coerceAtMost(state.pages.lastIndex)
            }
        }.distinctUntilChanged().collect(onPageChanged)
    }
    LaunchedEffect(jumpRequest) {
        jumpRequest?.let { listState.scrollToItem(it); onJumpHandled() }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onTap() },
    ) {
        itemsIndexed(state.pages, key = { index, url -> "$index-$url" }) { index, url ->
            VerticalPage(url, index, widthPx, pageInfo[url]) { pageInfo[url] = it }
        }
        // Hueco final para que la última página no quede tapada por la barra inferior.
        item { Spacer(Modifier.height(160.dp)) }
    }
}

@Composable
private fun TopOverlay(
    title: String,
    subtitle: String,
    selectedMode: ReaderMode,
    atEnd: Boolean,
    onBack: () -> Unit,
    onHide: () -> Unit,
    onModeChange: (ReaderMode) -> Unit,
    onDiagnose: () -> Unit,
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
                        text = { Text(if (mode == selectedMode) "✓ ${mode.label}" else mode.label) },
                        onClick = { menu = false; onModeChange(mode) },
                    )
                }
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
    atEnd: Boolean,
    onSeek: (Int) -> Unit,
    onOpenChapter: (String) -> Unit,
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
        if (atEnd) {
            val next = state.next
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Fin del capítulo", color = Color.White, style = MaterialTheme.typography.titleSmall)
                    Text(
                        if (next != null) "Sigue con: ${next.displayName}" else "Estás al día: no hay más en español.",
                        color = Color.LightGray,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (next != null) {
                    Button(onClick = { onOpenChapter(next.id) }) {
                        Text("Siguiente")
                        Icon(Icons.Default.SkipNext, contentDescription = null, modifier = Modifier.padding(start = 4.dp))
                    }
                }
            }
        }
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
            OutlinedButton(onClick = { state.next?.let { onOpenChapter(it.id) } }, enabled = state.next != null) {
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
private fun ImmersiveMode(showSystemBars: Boolean) {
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

/** Páginas que se descargan por adelantado mientras se lee. */
private const val PREFETCH_AHEAD = 6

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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoStories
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.SubcomposeAsyncImage
import com.mangamanhwa.app.data.Chapter
import com.mangamanhwa.app.data.ReaderMode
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
    // Peticiones de salto a una página concreta (desde la barra inferior).
    var jumpRequest by remember { mutableStateOf<Int?>(null) }

    ImmersiveMode(showSystemBars = overlay)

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
                        jumpRequest = jumpRequest,
                        onJumpHandled = { jumpRequest = null },
                        onPageChanged = viewModel::onPageChanged,
                        onTap = { overlay = !overlay },
                        onOpenChapter = viewModel::openChapter,
                    )
                    else -> PagedReader(
                        state = state,
                        rightToLeft = state.mode != ReaderMode.PAGED_LTR,
                        jumpRequest = jumpRequest,
                        onJumpHandled = { jumpRequest = null },
                        onPageChanged = viewModel::onPageChanged,
                        onToggleOverlay = { overlay = !overlay },
                        onOpenChapter = viewModel::openChapter,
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
                    onBack = onBack,
                    onModeChange = viewModel::setMode,
                    modifier = Modifier.align(Alignment.TopCenter),
                )
                if (!state.loading && state.pages.isNotEmpty()) {
                    BottomOverlay(
                        state = state,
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
    onOpenChapter: (String) -> Unit,
) {
    // Una página extra al final para pasar al siguiente capítulo.
    val pagerState = rememberPagerState(initialPage = state.startPage) { state.pages.size + 1 }
    val scope = rememberCoroutineScope()

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }.distinctUntilChanged().collect { page ->
            onPageChanged(page.coerceAtMost(state.pages.lastIndex))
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
            if (page == state.pages.size) {
                ChapterEnd(state.chapter, state.next, onOpenChapter, Modifier.clickable { onToggleOverlay() })
            } else {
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
    onOpenChapter: (String) -> Unit,
) {
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = state.startPage)

    LaunchedEffect(listState) {
        snapshotFlow {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            // Si ya se ve el final del capítulo, cuenta como leído.
            if (lastVisible >= state.pages.size) state.pages.lastIndex else listState.firstVisibleItemIndex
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
            VerticalPage(url, index)
        }
        item {
            ChapterEnd(state.chapter, state.next, onOpenChapter, Modifier.heightIn(min = 320.dp))
        }
    }
}

@Composable
private fun VerticalPage(url: String, index: Int) {
    var attempt by remember { mutableIntStateOf(0) }
    key(attempt) {
        SubcomposeAsyncImage(
            model = url,
            contentDescription = "Página ${index + 1}",
            contentScale = ContentScale.FillWidth,
            modifier = Modifier.fillMaxWidth(),
            loading = {
                Box(Modifier.fillMaxWidth().height(520.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            },
            error = {
                Box(Modifier.fillMaxWidth().height(320.dp), contentAlignment = Alignment.Center) {
                    TextButton(onClick = { attempt++ }) { Text("No cargó la página ${index + 1}. Reintentar") }
                }
            },
        )
    }
}

@Composable
private fun ChapterEnd(
    current: Chapter?,
    next: Chapter?,
    onOpenChapter: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text("Fin de: ${current?.displayName.orEmpty()}", color = Color.White, textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        if (next != null) {
            Button(onClick = { onOpenChapter(next.id) }) { Text("Siguiente: ${next.displayName}") }
        } else {
            Text("Estás al día. No hay más capítulos en español.", color = Color.LightGray, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun TopOverlay(
    title: String,
    subtitle: String,
    selectedMode: ReaderMode,
    onBack: () -> Unit,
    onModeChange: (ReaderMode) -> Unit,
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
                subtitle,
                color = Color.LightGray,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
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
            }
        }
    }
}

@Composable
private fun BottomOverlay(
    state: ReaderState,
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
                steps = (total - 2).coerceIn(0, 200),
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

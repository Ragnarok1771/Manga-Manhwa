package com.mangamanhwa.app.ui.home

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material.icons.filled.Add
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil3.compose.AsyncImage
import com.mangamanhwa.app.data.HomeFeed
import com.mangamanhwa.app.data.LastRead
import com.mangamanhwa.app.data.Manga
import com.mangamanhwa.app.data.MangaRepository
import com.mangamanhwa.app.data.RecentUpdate
import com.mangamanhwa.app.data.UpdateSchedule
import com.mangamanhwa.app.data.kindOf
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.ui.components.MangaCoverCard
import com.mangamanhwa.app.ui.components.newBadgeText
import com.mangamanhwa.app.ui.explore.toUserMessage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant

data class HomeFeedState(
    val feed: HomeFeed? = null,
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val error: String? = null,
)

class HomeViewModel(private val repository: MangaRepository) : ViewModel() {
    private val _feed = MutableStateFlow(HomeFeedState())
    val feed: StateFlow<HomeFeedState> = _feed.asStateFlow()

    val lastRead: StateFlow<List<LastRead>> = repository.observeLastRead()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Obras de la biblioteca con capítulos nuevos, las más recientes primero. */
    val libraryNews: StateFlow<List<LibraryEntity>> = repository.observeLibrary()
        .map { list -> list.filter { it.newCount > 0 }.sortedByDescending { it.updatedAt } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        load(refresh = false)
    }

    fun refresh() {
        if (_feed.value.refreshing) return
        viewModelScope.launch {
            _feed.update { it.copy(refreshing = true) }
            launch { runCatching { repository.checkUpdates() } }
            load(refresh = true).join()
            _feed.update { it.copy(refreshing = false) }
        }
    }

    fun retry() = load(refresh = true)

    private fun load(refresh: Boolean) = viewModelScope.launch {
        if (_feed.value.feed == null) _feed.update { it.copy(loading = true, error = null) }
        runCatching { repository.homeFeed(refresh) }
            .onSuccess { feed -> _feed.update { it.copy(feed = feed, loading = false, error = null) } }
            .onFailure { e -> _feed.update { it.copy(loading = false, error = e.toUserMessage()) } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onOpenManga: (String) -> Unit,
    onRead: (mangaId: String, chapterId: String) -> Unit,
    onOpenExtensions: () -> Unit = {},
) {
    val feedState by viewModel.feed.collectAsStateWithLifecycle()
    val lastRead by viewModel.lastRead.collectAsStateWithLifecycle()
    val news by viewModel.libraryNews.collectAsStateWithLifecycle()
    val feed = feedState.feed

    PullToRefreshBox(
        isRefreshing = feedState.refreshing,
        onRefresh = viewModel::refresh,
        modifier = Modifier.fillMaxSize(),
    ) {
        LazyColumn(
            contentPadding = PaddingValues(bottom = 24.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "carousel") {
                val hasCarousel = feed != null && feed.featured.isNotEmpty()
                Box {
                    if (hasCarousel) {
                        FeaturedCarousel(feed.featured, onOpenManga)
                    } else {
                        CarouselPlaceholder(
                            message = when {
                                feedState.loading -> null
                                feedState.error != null -> feedState.error
                                else -> "No hay destacados ahora mismo."
                            },
                            onRetry = viewModel::retry,
                        )
                    }
                    HomeHeader(
                        onImage = hasCarousel,
                        onOpenExtensions = onOpenExtensions,
                    )
                }
            }

            if (lastRead.isNotEmpty()) {
                item(key = "lastRead") {
                    Section("Últimos leídos") {
                        items(lastRead, key = { it.entry.mangaId }) { item ->
                            val p = item.progress
                            MangaCoverCard(
                                title = item.entry.title,
                                coverUrl = item.entry.coverUrl,
                                badge = kindOf(item.entry.originalLanguage),
                                caption = buildString {
                                    append(p.chapterNumber?.let { "Cap. $it" } ?: "Capítulo único")
                                    if (p.completed) append(" ✓") else if (p.totalPages > 0) {
                                        append(" · ${p.lastPage + 1}/${p.totalPages}")
                                    }
                                },
                                // Si se dejó a medias, se abre directamente donde se quedó.
                                onClick = {
                                    if (p.completed) onOpenManga(p.mangaId) else onRead(p.mangaId, p.chapterId)
                                },
                                modifier = Modifier.width(COMPACT_WIDTH),
                            )
                        }
                    }
                }
            }

            item(key = "updates") {
                Section("Novedades") {
                    val updates = feed?.updates.orEmpty()
                    if (updates.isEmpty()) {
                        item {
                            Text(
                                if (feedState.loading) "Cargando…" else "Sin novedades por ahora.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 24.dp),
                            )
                        }
                    }
                    items(updates, key = { it.manga.id }) { update ->
                        MangaCoverCard(
                            title = update.manga.title,
                            coverUrl = update.manga.coverUrl,
                            badge = update.manga.kind,
                            caption = updateCaption(update),
                            onClick = { onOpenManga(update.manga.id) },
                            modifier = Modifier.width(112.dp),
                        )
                    }
                }
            }

            item(key = "news") {
                Section("Nuevos capítulos de tu biblioteca") {
                    if (news.isEmpty()) {
                        item {
                            Text(
                                "Cuando salgan capítulos nuevos de lo que lees, aparecerán aquí.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 12.dp),
                            )
                        }
                    }
                    items(news, key = { it.mangaId }) { entry ->
                        MangaCoverCard(
                            title = entry.title,
                            coverUrl = entry.coverUrl,
                            badge = kindOf(entry.originalLanguage),
                            highlight = newBadgeText(entry.newCount),
                            caption = entry.latestChapter?.let { "Cap. ${formatNumber(it)}" },
                            onClick = { onOpenManga(entry.mangaId) },
                            modifier = Modifier.width(COMPACT_WIDTH),
                        )
                    }
                }
            }
        }
    }
}

/** "Shiori" arriba a la izquierda y el botón "+" (extensiones) arriba a la derecha. */
@Composable
private fun HomeHeader(onImage: Boolean, onOpenExtensions: () -> Unit) {
    val content = if (onImage) Color.White else MaterialTheme.colorScheme.onSurface
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 16.dp, end = 8.dp, top = 4.dp),
    ) {
        Text(
            "Shiori",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = content,
            modifier = Modifier.weight(1f),
        )
        androidx.compose.material3.FilledTonalIconButton(
            onClick = onOpenExtensions,
            colors = androidx.compose.material3.IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = if (onImage) Color.Black.copy(alpha = 0.35f) else MaterialTheme.colorScheme.secondaryContainer,
                contentColor = content,
            ),
        ) {
            androidx.compose.material3.Icon(
                androidx.compose.material.icons.Icons.Filled.Add,
                contentDescription = "Extensiones",
            )
        }
    }
}

/** Ruleta de destacados: cambia sola cada pocos segundos y también se puede deslizar. */
@Composable
private fun FeaturedCarousel(items: List<Manga>, onOpenManga: (String) -> Unit) {
    val pagerState = rememberPagerState { items.size }
    AutoAdvance(pagerState, items.size)
    Box(Modifier.fillMaxWidth().height(CAROUSEL_HEIGHT)) {
        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
            FeaturedPage(items[page], onClick = { onOpenManga(items[page].id) })
        }
        PageDots(
            count = items.size,
            current = pagerState.currentPage,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp),
        )
    }
}

@Composable
private fun AutoAdvance(pagerState: PagerState, count: Int) {
    if (count < 2) return
    // Se reinicia cada vez que la página se asienta, así no salta justo después de deslizar a mano.
    LaunchedEffect(pagerState.settledPage) {
        delay(5_000)
        if (!pagerState.isScrollInProgress) {
            pagerState.animateScrollToPage((pagerState.settledPage + 1) % count)
        }
    }
}

@Composable
private fun FeaturedPage(manga: Manga, onClick: () -> Unit) {
    val background = MaterialTheme.colorScheme.background
    Box(Modifier.fillMaxSize().clickable(onClick = onClick)) {
        // Fondo: la propia portada, desenfocada y oscurecida.
        AsyncImage(
            model = manga.coverUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alpha = 0.55f,
            modifier = Modifier.fillMaxSize().blur(18.dp),
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.55f),
                        0.45f to Color.Transparent,
                        1f to background,
                    ),
                ),
        )
        Row(
            verticalAlignment = Alignment.Bottom,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, bottom = 22.dp),
        ) {
            AsyncImage(
                model = manga.coverUrl,
                contentDescription = manga.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .width(118.dp)
                    .height(172.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f).animateContentSize()) {
                Surface(color = MaterialTheme.colorScheme.primary, shape = RoundedCornerShape(6.dp)) {
                    Text(
                        manga.kind ?: "Obra",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    manga.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (manga.genres.isNotEmpty()) {
                    Text(
                        manga.genres.take(3).joinToString(" · "),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                if (manga.description.isNotBlank()) {
                    Text(
                        manga.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun PageDots(count: Int, current: Int, modifier: Modifier = Modifier) {
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = modifier) {
        repeat(count) { index ->
            Box(
                Modifier
                    .size(if (index == current) 8.dp else 6.dp)
                    .clip(CircleShape)
                    .background(
                        if (index == current) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f),
                    ),
            )
        }
    }
}

@Composable
private fun CarouselPlaceholder(message: String?, onRetry: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(CAROUSEL_HEIGHT)
            .background(MaterialTheme.colorScheme.surfaceContainer),
        contentAlignment = Alignment.Center,
    ) {
        if (message == null) {
            androidx.compose.material3.CircularProgressIndicator()
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = onRetry) { Text("Reintentar") }
            }
        }
    }
}

/** Título de sección y una fila horizontal de portadas. */
@Composable
private fun Section(title: String, content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    Column(Modifier.padding(top = 18.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}

private fun updateCaption(update: RecentUpdate): String {
    val chapter = update.chapterNumber?.let { "Cap. $it" } ?: "Cap. único"
    val ago = UpdateSchedule.parseInstant(update.publishedAt)?.let(::timeAgo)
    return if (ago != null) "$chapter · $ago" else chapter
}

/** "5 min", "3 h", "2 d" desde que salió (corto para que quepa bajo la portada). */
private fun timeAgo(instant: Instant): String {
    val d = Duration.between(instant, Instant.now()).coerceAtLeast(Duration.ZERO)
    return when {
        d.toMinutes() < 1 -> "ahora"
        d.toMinutes() < 60 -> "${d.toMinutes()} min"
        d.toHours() < 24 -> "${d.toHours()} h"
        else -> "${d.toDays()} d"
    }
}

private fun formatNumber(value: Double): String =
    if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()

private val CAROUSEL_HEIGHT = 330.dp

/** Secciones secundarias (Últimos leídos, Nuevos capítulos): portadas más pequeñas que Novedades. */
private val COMPACT_WIDTH = 86.dp

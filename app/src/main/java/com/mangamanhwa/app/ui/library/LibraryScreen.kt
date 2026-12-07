package com.mangamanhwa.app.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.mangamanhwa.app.data.MangaRepository
import com.mangamanhwa.app.data.ReadingStatus
import com.mangamanhwa.app.data.kindOf
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.ui.components.MangaCoverCard
import com.mangamanhwa.app.ui.components.MessageBox
import com.mangamanhwa.app.ui.components.newBadgeText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class LibraryViewModel(private val repository: MangaRepository) : ViewModel() {
    /** Obras agrupadas por estado de lectura; las que tienen capítulos nuevos van primero. */
    val byStatus: StateFlow<Map<ReadingStatus, List<LibraryEntity>>> = repository.observeLibrary()
        .map { list ->
            list.sortedWith(compareByDescending<LibraryEntity> { it.newCount > 0 }.thenByDescending { it.updatedAt })
                .groupBy { ReadingStatus.from(it.status) }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    /** Busca capítulos nuevos ahora mismo (deslizando hacia abajo). */
    fun refresh() {
        if (_refreshing.value) return
        viewModelScope.launch {
            _refreshing.value = true
            runCatching { repository.checkUpdates() }
            _refreshing.value = false
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    viewModel: LibraryViewModel,
    onOpenManga: (String) -> Unit,
) {
    val byStatus by viewModel.byStatus.collectAsStateWithLifecycle()
    val refreshing by viewModel.refreshing.collectAsStateWithLifecycle()
    val tabs = ReadingStatus.entries
    val pagerState = rememberPagerState { tabs.size }
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize()) {
        PrimaryScrollableTabRow(
            selectedTabIndex = pagerState.currentPage,
            edgePadding = 12.dp,
        ) {
            tabs.forEachIndexed { index, status ->
                val items = byStatus[status].orEmpty()
                val withNews = items.count { it.newCount > 0 }
                Tab(
                    selected = pagerState.currentPage == index,
                    onClick = { scope.launch { pagerState.animateScrollToPage(index) } },
                    text = {
                        Text(
                            when {
                                items.isEmpty() -> status.label
                                withNews > 0 -> "${status.label} (${items.size}) •"
                                else -> "${status.label} (${items.size})"
                            },
                        )
                    },
                )
            }
        }
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = viewModel::refresh,
            modifier = Modifier.fillMaxSize(),
        ) {
            HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
                val items = byStatus[tabs[page]].orEmpty()
                if (items.isEmpty()) {
                    // Desplazable para que también funcione "deslizar para actualizar".
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        MessageBox(
                            if (byStatus.isEmpty()) {
                                "Tu biblioteca está vacía.\nBusca algo en Explorar y añádelo."
                            } else {
                                "No hay nada en \"${tabs[page].label}\"."
                            },
                        )
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 110.dp),
                        contentPadding = PaddingValues(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(items, key = { it.mangaId }) { entry ->
                            MangaCoverCard(
                                title = entry.title,
                                coverUrl = entry.coverUrl,
                                badge = kindOf(entry.originalLanguage),
                                highlight = newBadgeText(entry.newCount),
                                onClick = { onOpenManga(entry.mangaId) },
                            )
                        }
                    }
                }
            }
        }
    }
}

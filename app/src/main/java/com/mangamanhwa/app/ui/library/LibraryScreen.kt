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
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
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
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class LibraryViewModel(repository: MangaRepository) : ViewModel() {
    /** Obras agrupadas por estado de lectura. */
    val byStatus: StateFlow<Map<ReadingStatus, List<LibraryEntity>>> = repository.observeLibrary()
        .map { list -> list.groupBy { ReadingStatus.from(it.status) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())
}

@Composable
fun LibraryScreen(
    viewModel: LibraryViewModel,
    onOpenManga: (String) -> Unit,
) {
    val byStatus by viewModel.byStatus.collectAsStateWithLifecycle()
    val tabs = ReadingStatus.entries
    val pagerState = rememberPagerState { tabs.size }
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize()) {
        PrimaryScrollableTabRow(
            selectedTabIndex = pagerState.currentPage,
            edgePadding = 12.dp,
        ) {
            tabs.forEachIndexed { index, status ->
                val count = byStatus[status]?.size ?: 0
                Tab(
                    selected = pagerState.currentPage == index,
                    onClick = { scope.launch { pagerState.animateScrollToPage(index) } },
                    text = { Text(if (count > 0) "${status.label} ($count)" else status.label) },
                )
            }
        }
        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
            val items = byStatus[tabs[page]].orEmpty()
            if (items.isEmpty()) {
                MessageBox(
                    if (byStatus.isEmpty()) {
                        "Tu biblioteca está vacía.\nBusca algo en Explorar y añádelo."
                    } else {
                        "No hay nada en \"${tabs[page].label}\"."
                    },
                )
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
                            onClick = { onOpenManga(entry.mangaId) },
                        )
                    }
                }
            }
        }
    }
}

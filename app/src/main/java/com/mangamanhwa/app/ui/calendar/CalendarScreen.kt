package com.mangamanhwa.app.ui.calendar

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.mangamanhwa.app.data.MangaRepository
import com.mangamanhwa.app.data.UpdatePattern
import com.mangamanhwa.app.data.UpdateSchedule
import com.mangamanhwa.app.data.kindOf
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.ui.components.MangaCoverCard
import com.mangamanhwa.app.ui.components.MessageBox
import com.mangamanhwa.app.ui.components.NewBadgeColor
import com.mangamanhwa.app.ui.components.newBadgeText
import com.mangamanhwa.app.ui.components.newLabelCount
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

/** Un día de la semana (empezando por hoy) con las obras que suelen actualizarse ese día. */
data class CalendarDay(val date: LocalDate, val items: List<LibraryEntity>)

/** Grupo de obras sin día fijo (irregulares, sin capítulos recientes o sin revisar). */
data class CalendarGroup(val title: String, val subtitle: String, val items: List<LibraryEntity>)

data class CalendarState(val days: List<CalendarDay>, val others: List<CalendarGroup>, val isEmpty: Boolean)

class CalendarViewModel(private val repository: MangaRepository) : ViewModel() {
    val state: StateFlow<CalendarState?> = kotlinx.coroutines.flow.combine(repository.observeLibrary(), com.mangamanhwa.app.data.Today.day) { library, day ->
        build(library, day.date, day.zone)
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Búsqueda de capítulos nuevos en curso (la misma para toda la app: no se repite). */
    val updateProgress: StateFlow<com.mangamanhwa.app.data.UpdateProgress?> = repository.updateProgress

    fun refresh() {
        if (repository.updateProgress.value != null) return
        viewModelScope.launch {
            try {
                repository.updateLibrary()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // El calendario se queda con lo guardado.
            }
        }
    }

    fun cancelUpdate() = repository.cancelLibraryUpdate()

    companion object {
        fun build(library: List<LibraryEntity>, today: LocalDate, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): CalendarState {
            val sorted = library.sortedWith(
                compareByDescending<LibraryEntity> { com.mangamanhwa.app.data.NewLabel.count(it, today, zone) > 0 }.thenBy { it.title },
            )
            val days = (0..6).map { offset ->
                val date = today.plusDays(offset.toLong())
                CalendarDay(date, sorted.filter { it.updateDay == date.dayOfWeek.value })
            }
            fun pattern(e: LibraryEntity) = UpdatePattern.from(e.updatePattern)
            val others = listOf(
                CalendarGroup(
                    "Sin día fijo",
                    "Salen capítulos, pero en días variables.",
                    sorted.filter { it.updateDay == null && pattern(it) == UpdatePattern.IRREGULAR },
                ),
                CalendarGroup(
                    "Sin capítulos recientes",
                    "Nada nuevo en español en las últimas semanas.",
                    sorted.filter { pattern(it) == UpdatePattern.INACTIVE },
                ),
                CalendarGroup(
                    "Pendientes de revisar",
                    "Desliza hacia abajo para revisarlas ahora.",
                    sorted.filter { it.updatePattern == null },
                ),
            ).filter { it.items.isNotEmpty() }
            return CalendarState(days, others, library.isEmpty())
        }

        fun shortName(date: LocalDate, today: LocalDate): String =
            if (date == today) "HOY" else UpdateSchedule.dayName(date.dayOfWeek).take(3).uppercase()
    }
}

/** Índice de la pestaña "Otros" (después de los 7 días). */
private const val OTHERS_TAB = 7

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalendarScreen(
    viewModel: CalendarViewModel,
    onOpenManga: (String) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val updateProgress by viewModel.updateProgress.collectAsStateWithLifecycle()
    var selected by rememberSaveable { mutableIntStateOf(0) }
    val current = state ?: return

    if (current.isEmpty) {
        MessageBox("Añade obras a tu biblioteca para ver aquí qué día suelen actualizarse.")
        return
    }

    Column(Modifier.fillMaxSize()) {
        DayStrip(current, selected, onSelect = { selected = it })
        updateProgress?.let { progress ->
            com.mangamanhwa.app.ui.library.UpdateBanner(progress, viewModel::cancelUpdate)
        }
        PullToRefreshBox(
            // El círculo se va al soltar: el avance se ve en la barra, que siempre termina.
            isRefreshing = false,
            onRefresh = viewModel::refresh,
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 110.dp),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                if (selected < OTHERS_TAB) {
                    val day = current.days[selected]
                    header(
                        title = UpdateSchedule.dayName(day.date.dayOfWeek) +
                            " ${day.date.dayOfMonth}" + if (selected == 0) " · hoy" else "",
                        subtitle = when (day.items.size) {
                            0 -> "Nada previsto este día."
                            1 -> "1 obra suele actualizarse este día."
                            else -> "${day.items.size} obras suelen actualizarse este día."
                        },
                    )
                    covers(day.items, onOpenManga)
                } else {
                    if (current.others.isEmpty()) {
                        header("Todo tiene día fijo", "Todas tus obras tienen un día de actualización estimado.")
                    }
                    current.others.forEach { group ->
                        header("${group.title} (${group.items.size})", group.subtitle)
                        covers(group.items, onOpenManga)
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        "Días estimados según cuándo suelen salir los capítulos en español.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun DayStrip(state: CalendarState, selected: Int, onSelect: (Int) -> Unit) {
    val today = state.days.first().date
    val zone = com.mangamanhwa.app.data.Today.day.collectAsState().value.zone
    fun hasLabel(e: LibraryEntity) = com.mangamanhwa.app.data.NewLabel.count(e, today, zone) > 0
    // Los 7 días + "Otros" reparten el ancho: toda la semana a la vista, sin desplazar.
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        state.days.forEachIndexed { index, day ->
            DayChip(
                top = CalendarViewModel.shortName(day.date, today),
                main = "${day.date.dayOfMonth}",
                count = day.items.size,
                hasNews = day.items.any(::hasLabel),
                selected = selected == index,
                onClick = { onSelect(index) },
                modifier = Modifier.weight(1f),
            )
        }
        DayChip(
            top = "OTROS",
            main = "•••",
            count = state.others.sumOf { it.items.size },
            hasNews = state.others.any { g -> g.items.any(::hasLabel) },
            selected = selected == OTHERS_TAB,
            onClick = { onSelect(OTHERS_TAB) },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun DayChip(
    top: String,
    main: String,
    count: Int,
    hasNews: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (selected) colors.primary else colors.surfaceContainerHigh,
        border = if (!selected && count > 0) BorderStroke(1.dp, colors.primary.copy(alpha = 0.5f)) else null,
        modifier = modifier,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(vertical = 8.dp),
        ) {
            Text(
                top,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                softWrap = false,
                fontWeight = FontWeight.Bold,
                color = if (selected) colors.onPrimary else colors.onSurfaceVariant,
            )
            Text(
                main,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = if (selected) colors.onPrimary else colors.onSurface,
            )
            Spacer(Modifier.height(2.dp))
            // Punto con el número de obras de ese día (amarillo si alguna tiene capítulos nuevos).
            Surface(
                shape = CircleShape,
                color = when {
                    count == 0 -> Color.Transparent
                    hasNews -> NewBadgeColor
                    selected -> colors.onPrimary
                    else -> colors.primary
                },
                modifier = Modifier.size(20.dp),
            ) {
                if (count > 0) Box(contentAlignment = Alignment.Center) {
                    Text(
                        "$count",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = when {
                            hasNews -> com.mangamanhwa.app.ui.theme.contentOn(NewBadgeColor)
                            selected -> colors.primary
                            else -> colors.onPrimary
                        },
                    )
                }
            }
        }
    }
}

private fun LazyGridScope.header(title: String, subtitle: String) {
    item(span = { GridItemSpan(maxLineSpan) }) {
        Column(Modifier.padding(top = 8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun LazyGridScope.covers(items: List<LibraryEntity>, onOpenManga: (String) -> Unit) {
    items(items, key = { it.mangaId }) { entry ->
        Column {
            MangaCoverCard(
                title = entry.title,
                coverUrl = entry.coverUrl,
                badge = kindOf(entry.originalLanguage),
                highlight = newBadgeText(newLabelCount(entry)),
                onClick = { onOpenManga(entry.mangaId) },
            )
            UpdatePattern.from(entry.updatePattern)
                ?.takeIf { it == UpdatePattern.WEEKLY || it == UpdatePattern.BIWEEKLY }
                ?.let {
                    Text(
                        it.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
        }
    }
}

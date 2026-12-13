package com.mangamanhwa.app.ui.calendar

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.mangamanhwa.app.data.MangaRepository
import com.mangamanhwa.app.data.NewLabel
import com.mangamanhwa.app.data.ReadingStatus
import com.mangamanhwa.app.data.UpdateSchedule
import com.mangamanhwa.app.data.calendar.Frequency
import com.mangamanhwa.app.data.calendar.PubStatus
import com.mangamanhwa.app.data.calendar.TrackedWork
import com.mangamanhwa.app.data.calendar.TrackingPrefs
import com.mangamanhwa.app.data.calendar.TranslationState
import com.mangamanhwa.app.data.kindOf
import com.mangamanhwa.app.ui.components.MangaCoverCard
import com.mangamanhwa.app.ui.components.MessageBox
import com.mangamanhwa.app.ui.components.NewBadgeColor
import com.mangamanhwa.app.ui.components.newBadgeText
import com.mangamanhwa.app.ui.components.newLabelCount
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

/**
 * Cómo se ve una obra en un día del Calendario (Anexo II §19). Una fecha prevista nunca se convierte
 * sola en capítulo disponible: [AVAILABLE] solo con un capítulo nuevo detectado de verdad.
 */
enum class DayBadge(val label: String) {
    /** Fecha confirmada por una fuente oficial (hoy no hay ninguna integrada). */
    CONFIRMED("Confirmada"),
    /** Programación puesta a mano. */
    MANUAL("Manual"),
    /** Patrón histórico de alta confianza (muchas publicaciones en ese día). */
    HABITUAL("Habitual"),
    /** Calculada con confianza media. */
    ESTIMATED("Estimada"),
    /** Estimación provisional: pocas publicaciones, solo detecciones o el día de la versión anterior. */
    PROVISIONAL("Provisional"),
    /** Hoy ha salido un capítulo nuevo (en español). */
    AVAILABLE("Disponible"),
    /** Hoy es su día, pero aún no ha salido nada. */
    PENDING("Pendiente"),
}

data class CalendarItem(val work: TrackedWork, val badge: DayBadge)

/** Un día (empezando por hoy) con las obras previstas ese día. */
data class CalendarDay(val date: LocalDate, val items: List<CalendarItem>)

/** Grupo de la pestaña «Otros»: cada obra con su motivo. */
data class CalendarGroup(val title: String, val subtitle: String, val items: List<Pair<TrackedWork, String>>)

data class CalendarState(val days: List<CalendarDay>, val others: List<CalendarGroup>, val isEmpty: Boolean)

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class CalendarViewModel(private val repository: MangaRepository) : ViewModel() {
    val state: StateFlow<CalendarState?> = combine(
        repository.observeLibrary(),
        repository.tracking.observeChanges(),
        repository.trackingPrefsFlow,
        repository.autoDownloads?.observeAll() ?: kotlinx.coroutines.flow.flowOf(emptyList()),
        com.mangamanhwa.app.data.Today.day,
    ) { library, _, prefs, _, day -> Triple(library, prefs, day) }
        .mapLatest { (library, prefs, day) ->
            val works = runCatching { repository.tracking.tracked(library, day.date) }.getOrDefault(emptyList())
            build(works, prefs, day.date, day.zone)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Búsqueda de capítulos nuevos en curso (la misma para toda la app: no se repite). */
    val updateProgress: StateFlow<com.mangamanhwa.app.data.UpdateProgress?> = repository.updateProgress

    init {
        // Cambio de zona horaria (viaje, horario): los días previstos se rehacen con el historial guardado.
        viewModelScope.launch {
            com.mangamanhwa.app.data.Today.day.map { it.zone }.distinctUntilChanged().collect { zone ->
                runCatching { repository.tracking.recomputeIfZoneChanged(zone) }
            }
        }
    }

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
        /** Días de [work] dentro de la semana que empieza [today] (sin inventar: solo los que da su ritmo). */
        fun occurrences(work: TrackedWork, today: LocalDate, span: Int = 7): List<LocalDate> {
            val next = work.next ?: return emptyList()
            val end = today.plusDays(span.toLong() - 1)
            val weekly = work.frequency == Frequency.WEEKLY || work.frequency == Frequency.MULTI_WEEKLY
            return if (weekly && work.days.isNotEmpty()) {
                (0 until span).map { today.plusDays(it.toLong()) }.filter { it.dayOfWeek in work.days && !it.isBefore(next) }
            } else {
                listOf(next).filter { !it.isAfter(end) && !it.isBefore(today) }
            }
        }

        fun badge(work: TrackedWork, date: LocalDate, today: LocalDate, zone: ZoneId): DayBadge = when {
            date == today && NewLabel.count(work.entry, today, zone) > 0 -> DayBadge.AVAILABLE
            date == today -> DayBadge.PENDING
            else -> when (work.kind) {
                com.mangamanhwa.app.data.calendar.ScheduleKind.OFFICIAL -> DayBadge.CONFIRMED
                com.mangamanhwa.app.data.calendar.ScheduleKind.MANUAL -> DayBadge.MANUAL
                com.mangamanhwa.app.data.calendar.ScheduleKind.PATTERN -> DayBadge.HABITUAL
                com.mangamanhwa.app.data.calendar.ScheduleKind.ESTIMATED -> DayBadge.ESTIMATED
                else -> DayBadge.PROVISIONAL
            }
        }

        /** Motivo corto de exclusión (debajo de la portada; el largo está en el diagnóstico de la ficha). */
        fun excludedShort(work: TrackedWork): String = when {
            work.personal == ReadingStatus.COMPLETED -> "Completado"
            work.personal == ReadingStatus.DROPPED -> "Abandonado"
            work.personal == ReadingStatus.PLANNED -> "Plan para leer"
            work.personal == ReadingStatus.PAUSED -> "En pausa"
            work.pub.ended && work.translation == TranslationState.COMPLETE -> "${work.pub.label} · traducción completa"
            else -> work.inclusion.reason
        } + if (work.autoDownload) " · descarga automática" else ""

        fun build(works: List<TrackedWork>, prefs: TrackingPrefs, today: LocalDate, zone: ZoneId = ZoneId.systemDefault()): CalendarState {
            val sorted = works.sortedWith(
                compareByDescending<TrackedWork> { NewLabel.count(it.entry, today, zone) > 0 }.thenBy { it.entry.title },
            )
            val included = sorted.filter { it.inclusion.included }
            // Lo estimado se puede ocultar (Ajustes): entonces va a «Sin día fijo» explicando por qué.
            val dated = included.filter { it.next != null && (prefs.showEstimated || it.confirmed) }
            val byDate = dated.flatMap { w -> occurrences(w, today).map { it to w } }.groupBy({ it.first }, { it.second })
            val days = (0..6).map { offset ->
                val date = today.plusDays(offset.toLong())
                CalendarDay(date, byDate[date].orEmpty().map { CalendarItem(it, badge(it, date, today, zone)) })
            }
            val datedIds = dated.mapTo(HashSet()) { it.workId }
            val undated = included.filter { it.workId !in datedIds }
            val unchecked = undated.filter { !it.checked }
            val paused = undated.filter { it.pub.paused && it !in unchecked }
            val noDay = undated.filter { it !in unchecked && it !in paused }
            val others = listOf(
                CalendarGroup(
                    "Hiatus o entre temporadas",
                    "Se siguen, pero se comprueban menos (una vez al día). Sin fecha inventada.",
                    paused.map { it to it.pub.label },
                ),
                CalendarGroup(
                    "Sin día fijo",
                    "Se siguen, pero no hay datos suficientes para dar una fecha (o es irregular).",
                    noDay.map { w ->
                        w to when {
                            w.next != null && !prefs.showEstimated -> "Fecha estimada oculta en Ajustes"
                            w.pub == PubStatus.UPCOMING -> "Pendiente de publicación"
                            else -> w.scheduleReason
                        }
                    },
                ),
                CalendarGroup(
                    "Pendientes de revisar",
                    "Desliza hacia abajo para revisarlas ahora.",
                    unchecked.map { it to "Aún no se ha revisado" },
                ),
                CalendarGroup(
                    "No se siguen",
                    "No salen en los días ni se avisa de ellas. No se borra nada; se puede cambiar en Ajustes › Calendario y avisos.",
                    sorted.filter { !it.inclusion.included }.map { it to excludedShort(it) },
                ),
            ).filter { it.items.isNotEmpty() }
            return CalendarState(days, others, works.isEmpty())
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
    CalendarContent(current, selected, { selected = it }, updateProgress, viewModel::cancelUpdate, viewModel::refresh, onOpenManga)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CalendarContent(
    current: CalendarState,
    selected: Int,
    onSelect: (Int) -> Unit,
    updateProgress: com.mangamanhwa.app.data.UpdateProgress?,
    onCancelUpdate: () -> Unit,
    onRefresh: () -> Unit,
    onOpenManga: (String) -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        DayStrip(current, selected, onSelect)
        updateProgress?.let { progress ->
            com.mangamanhwa.app.ui.library.UpdateBanner(progress, onCancelUpdate)
        }
        PullToRefreshBox(
            // El círculo se va al soltar: el avance se ve en la barra, que siempre termina.
            isRefreshing = false,
            onRefresh = onRefresh,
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
                            1 -> "1 obra prevista este día."
                            else -> "${day.items.size} obras previstas este día."
                        },
                    )
                    items(day.items, key = { it.work.workId }) { item ->
                        Cover(item.work, onOpenManga) { BadgeLine(item.badge, item.work) }
                    }
                } else {
                    if (current.others.isEmpty()) {
                        header("Todo tiene día", "Todas las obras que se siguen tienen una fecha prevista.")
                    }
                    current.others.forEach { group ->
                        header("${group.title} (${group.items.size})", group.subtitle)
                        items(group.items, key = { group.title + it.first.workId }) { (work, reason) ->
                            Cover(work, onOpenManga) {
                                Text(
                                    reason,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                        }
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        "Manual: programada por ti. Habitual: muchas publicaciones ese día. Estimada: calculada " +
                            "con menos datos. Provisional: pocas publicaciones o el día que calculaba la versión " +
                            "anterior, hasta tener datos nuevos. Disponible: hoy ha salido un capítulo. Pendiente: hoy " +
                            "es su día y aún no ha salido. Una fecha prevista no avisa por sí sola. De dónde sale cada " +
                            "fecha está en la ficha › Publicación.",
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
private fun BadgeLine(badge: DayBadge, work: TrackedWork) {
    val colors = MaterialTheme.colorScheme
    val (bg, fg) = when (badge) {
        DayBadge.AVAILABLE -> NewBadgeColor to com.mangamanhwa.app.ui.theme.contentOn(NewBadgeColor)
        DayBadge.CONFIRMED, DayBadge.MANUAL, DayBadge.HABITUAL -> colors.primaryContainer to colors.onPrimaryContainer
        DayBadge.PENDING -> colors.tertiaryContainer to colors.onTertiaryContainer
        DayBadge.ESTIMATED -> colors.secondaryContainer to colors.onSecondaryContainer
        DayBadge.PROVISIONAL -> colors.surfaceContainerHighest to colors.onSurfaceVariant
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
        Surface(color = bg, shape = RoundedCornerShape(6.dp)) {
            Text(
                badge.label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = fg,
                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
            )
        }
        Text(
            " " + work.frequency.label.lowercase(),
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Cover(work: TrackedWork, onOpenManga: (String) -> Unit, below: @Composable () -> Unit) {
    val entry = work.entry
    Column {
        MangaCoverCard(
            title = entry.title,
            coverUrl = entry.coverUrl,
            badge = kindOf(entry.originalLanguage),
            highlight = newBadgeText(newLabelCount(entry)),
            onClick = { onOpenManga(entry.mangaId) },
        )
        below()
    }
}

@Composable
private fun DayStrip(state: CalendarState, selected: Int, onSelect: (Int) -> Unit) {
    // Los 7 días + "Otros" reparten el ancho: toda la semana a la vista, sin desplazar.
    val today = state.days.first().date
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        state.days.forEachIndexed { index, day ->
            DayChip(
                top = CalendarViewModel.shortName(day.date, today),
                main = "${day.date.dayOfMonth}",
                count = day.items.size,
                hasNews = day.items.any { it.badge == DayBadge.AVAILABLE },
                selected = selected == index,
                onClick = { onSelect(index) },
                modifier = Modifier.weight(1f),
            )
        }
        DayChip(
            top = "OTROS",
            main = "•••",
            count = state.others.sumOf { it.items.size },
            hasNews = false,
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
            // Punto con el número de obras de ese día (amarillo si alguna tiene un capítulo disponible hoy).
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

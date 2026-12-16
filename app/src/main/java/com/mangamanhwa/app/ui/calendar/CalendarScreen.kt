package com.mangamanhwa.app.ui.calendar

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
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
import androidx.compose.ui.platform.testTag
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
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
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
    /** Un día pasado en que salió de verdad un capítulo (no es una previsión). */
    PUBLISHED("Publicado"),
}

data class CalendarItem(val work: TrackedWork, val badge: DayBadge)

/** Un día con sus obras: publicadas de verdad (días pasados y hoy) o previstas (hoy y después). */
data class CalendarDay(val date: LocalDate, val items: List<CalendarItem>)

/** Grupo de la pestaña «Otros»: cada obra con su motivo. */
data class CalendarGroup(val title: String, val subtitle: String, val items: List<Pair<TrackedWork, String>>)

/**
 * [weeks]: semanas de 7 días desde hoy (0 = hoy y los 6 siguientes; -1 = los 7 anteriores, solo con lo
 * publicado de verdad; 1.. = las siguientes, con lo previsto). [days] es la semana 0.
 */
data class CalendarState(
    val days: List<CalendarDay>,
    val others: List<CalendarGroup>,
    /** La Biblioteca está vacía de verdad (no «aún cargando» ni «falló el cálculo»). */
    val isEmpty: Boolean,
    val weeks: Map<Int, List<CalendarDay>> = mapOf(0 to days),
    /** Ninguna obra de la biblioteca se sigue (todas excluidas por su estado o las preferencias). */
    val noneFollowed: Boolean = false,
    /**
     * M4 §9: el último cálculo falló (no por falta de obras): se siguen viendo los datos anteriores, marcados
     * como guardados, en vez de una pantalla vacía.
     */
    val stale: Boolean = false,
) {
    val today: LocalDate get() = days.first().date
}

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class CalendarViewModel(
    private val repository: MangaRepository,
    /** Solo para pruebas: sustituye el cálculo de las obras seguidas (p. ej. para simular un fallo). */
    private val trackedFor: (suspend (List<com.mangamanhwa.app.data.local.LibraryEntity>, LocalDate) -> List<TrackedWork>)? = null,
) : ViewModel() {
    /** El último Calendario calculado bien (para no cambiarlo por uno vacío si un cálculo falla). */
    private var lastGood: CalendarState? = null

    /**
     * M4 §8–9: durante una búsqueda de capítulos nuevos la Biblioteca y el seguimiento cambian muchas veces
     * seguidas. Antes, cada cambio cancelaba el cálculo en curso (mapLatest) y `runCatching` se tragaba esa
     * cancelación como si fuera «sin obras»: durante un instante se veía la pantalla de «Añade obras a tu
     * biblioteca» (con la nube tachada) y luego volvía el Calendario. Ahora: los cambios intermedios se
     * agrupan (conflate) y cada cálculo termina; la cancelación nunca se confunde con un resultado; un fallo
     * real conserva lo anterior (marcado como guardado); y «vacío» solo es una Biblioteca sin obras.
     */
    val state: StateFlow<CalendarState?> = combine(
        repository.observeLibrary(),
        repository.tracking.observeChanges(),
        repository.trackingPrefsFlow,
        repository.autoDownloads?.observeAll() ?: kotlinx.coroutines.flow.flowOf(emptyList()),
        com.mangamanhwa.app.data.Today.day,
    ) { library, _, prefs, _, day -> Triple(library, prefs, day) }
        .conflate()
        .map { (library, prefs, day) -> compute(library, prefs, day) }
        .filterNotNull()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** null = falló y no hay nada anterior que enseñar todavía (se sigue con «cargando»). */
    private suspend fun compute(
        library: List<com.mangamanhwa.app.data.local.LibraryEntity>,
        prefs: TrackingPrefs,
        day: com.mangamanhwa.app.data.LocalDay,
    ): CalendarState? {
        if (library.isEmpty()) {
            return build(emptyList(), prefs, day.date, day.zone).also { lastGood = it }
        }
        return try {
            val works = trackedFor?.invoke(library, day.date) ?: repository.tracking.tracked(library, day.date)
            val released = repository.tracking.releasedDays(day.date.minusDays(7), day.zone)
            build(works, prefs, day.date, day.zone, released).also { lastGood = it }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            lastGood?.copy(stale = true)
        }
    }

    private val _updateMessage = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    /** Cómo terminó la última búsqueda pedida desde el Calendario (se enseña una vez). */
    val updateMessage: StateFlow<String?> = _updateMessage

    fun messageShown() {
        _updateMessage.value = null
    }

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

    /**
     * Busca capítulos nuevos ahora (deslizando hacia abajo). El Calendario sigue a la vista con lo guardado
     * mientras dura; sin conexión no se pregunta a nadie y se conserva todo.
     */
    fun refresh(online: Boolean = true) {
        if (repository.updateProgress.value != null) return
        if (!online) {
            _updateMessage.value = "Sin conexión: se conservan los datos guardados."
            return
        }
        viewModelScope.launch {
            try {
                _updateMessage.value = repository.updateLibrary().message
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // El calendario se queda con lo guardado.
                _updateMessage.value = "No se pudo buscar capítulos nuevos: se conservan los datos guardados."
            }
        }
    }

    fun cancelUpdate() = repository.cancelLibraryUpdate()

    companion object {
        /** Semanas que se pueden ver: la anterior (lo publicado) y hasta tres siguientes (lo previsto). */
        val WEEKS = -1..3

        /** Si [work] está prevista el [date] (hoy o después) según su ritmo, sin inventar fechas. */
        fun occursOn(work: TrackedWork, date: LocalDate, today: LocalDate): Boolean {
            val next = work.next ?: return false
            if (date.isBefore(today) || date.isBefore(next)) return false
            return when (work.frequency) {
                Frequency.WEEKLY, Frequency.MULTI_WEEKLY -> if (work.days.isNotEmpty()) date.dayOfWeek in work.days else date == next
                Frequency.BIWEEKLY -> java.time.temporal.ChronoUnit.DAYS.between(next, date) % 14 == 0L
                else -> date == next
            }
        }

        /** Días de [work] dentro de los [span] días que empiezan [start] (sin inventar: solo los que da su ritmo). */
        fun occurrences(work: TrackedWork, today: LocalDate, span: Int = 7, start: LocalDate = today): List<LocalDate> =
            (0 until span).map { start.plusDays(it.toLong()) }.filter { occursOn(work, it, today) }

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

        /**
         * El Calendario (revisión de la v1.0.89 §5 y §9). [released]: días en que salió de verdad un capítulo
         * de cada obra ([com.mangamanhwa.app.data.calendar.PublicationTracker.releasedDays]). Los días pasados
         * solo muestran lo publicado; hoy, lo publicado («Disponible») y lo previsto que aún no ha salido
         * («Pendiente»); los siguientes, lo previsto. Una publicación real no se sustituye por la próxima
         * fecha prevista. Las obras que no se siguen no salen en el Calendario (su motivo está en la ficha).
         */
        fun build(
            works: List<TrackedWork>,
            prefs: TrackingPrefs,
            today: LocalDate,
            zone: ZoneId = ZoneId.systemDefault(),
            released: Map<String, Set<LocalDate>> = emptyMap(),
        ): CalendarState {
            val sorted = works.sortedWith(
                compareByDescending<TrackedWork> { NewLabel.count(it.entry, today, zone) > 0 }.thenBy { it.entry.title },
            )
            val included = sorted.filter { it.inclusion.included }
            // Lo estimado se puede ocultar (Ajustes): entonces va a «Sin día fijo» explicando por qué.
            val dated = included.filter { it.next != null && (prefs.showEstimated || it.confirmed) }
            fun publishedOn(w: TrackedWork, date: LocalDate): Boolean =
                date in released[w.workId].orEmpty() || (date == today && NewLabel.count(w.entry, today, zone) > 0)
            fun day(date: LocalDate): CalendarDay {
                val items = when {
                    date.isBefore(today) -> included.filter { publishedOn(it, date) }.map { CalendarItem(it, DayBadge.PUBLISHED) }
                    date == today -> {
                        val out = included.filter { publishedOn(it, date) }.map { CalendarItem(it, DayBadge.AVAILABLE) }
                        val ids = out.mapTo(HashSet()) { it.work.workId }
                        out + dated.filter { it.workId !in ids && occursOn(it, date, today) }.map { CalendarItem(it, DayBadge.PENDING) }
                    }
                    else -> dated.filter { occursOn(it, date, today) }.map { CalendarItem(it, badge(it, date, today, zone)) }
                }
                return CalendarDay(date, items)
            }
            val weeks = WEEKS.associateWith { w -> (0..6).map { day(today.plusDays(7L * w + it)) } }
            val datedIds = dated.mapTo(HashSet()) { it.workId }
            val undated = included.filter { it.workId !in datedIds }
            val unchecked = undated.filter { !it.checked }
            val paused = undated.filter { it.pub.paused && it !in unchecked }
            val noDay = undated.filter { it !in unchecked && it !in paused }
            val others = listOf(
                CalendarGroup(
                    "En pausa o entre temporadas",
                    "Se siguen, pero se comprueban menos (una vez al día). Sin fecha inventada.",
                    paused.map { it to it.pub.label },
                ),
                CalendarGroup(
                    "Sin día fijo",
                    "Se siguen, pero no hay datos suficientes para dar una fecha (o es irregular). En la ficha › " +
                        "Publicación, «Revisar programación» busca más fechas.",
                    noDay.map { w ->
                        w to when {
                            w.next != null && !prefs.showEstimated -> "Fecha estimada oculta en Ajustes"
                            w.pub == PubStatus.UPCOMING -> "Próximamente (aún no ha empezado a publicarse)"
                            else -> w.scheduleReason
                        }
                    },
                ),
                CalendarGroup(
                    "Pendientes de revisar",
                    "Desliza hacia abajo para revisarlas ahora.",
                    unchecked.map { it to "Aún no se ha revisado" },
                ),
            ).filter { it.items.isNotEmpty() }
            return CalendarState(weeks.getValue(0), others, works.isEmpty(), weeks, noneFollowed = works.isNotEmpty() && included.isEmpty())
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
    val message by viewModel.updateMessage.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    var selected by rememberSaveable { mutableIntStateOf(0) }
    var week by rememberSaveable { mutableIntStateOf(0) }
    val current = state
    // M4 §9: la primera carga se ve como carga (nunca como «no hay obras»).
    if (current == null) {
        Box(Modifier.fillMaxSize().testTag(CALENDAR_LOADING_TAG), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                androidx.compose.material3.CircularProgressIndicator()
                Spacer(Modifier.height(12.dp))
                Text("Cargando el Calendario…", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        return
    }
    if (current.isEmpty) {
        MessageBox("Añade obras a tu biblioteca para ver aquí qué día suelen actualizarse.", icon = Icons.Outlined.CalendarMonth)
        return
    }
    Box(Modifier.fillMaxSize()) {
        CalendarContent(
            current, selected, { selected = it }, updateProgress, viewModel::cancelUpdate,
            { viewModel.refresh(com.mangamanhwa.app.data.Network.isOnline(context)) }, onOpenManga,
            week = week,
            onWeek = { w ->
                week = w
                // Al volver a esta semana se va a hoy; en las demás, al primer día.
                if (selected != OTHERS_TAB) selected = 0
            },
        )
        message?.let { text ->
            androidx.compose.runtime.LaunchedEffect(text) {
                kotlinx.coroutines.delay(5_000)
                viewModel.messageShown()
            }
            Surface(
                color = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(12.dp)
                    .fillMaxWidth()
                    .testTag(CALENDAR_MESSAGE_TAG)
                    .clickable { viewModel.messageShown() },
            ) {
                Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp))
            }
        }
    }
}

internal const val CALENDAR_LOADING_TAG = "calendar-loading"
internal const val CALENDAR_MESSAGE_TAG = "calendar-message"
internal const val CALENDAR_STALE_TAG = "calendar-stale"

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
    week: Int = 0,
    onWeek: (Int) -> Unit = {},
) {
    val days = current.weeks[week] ?: current.days
    // M4 §9: la posición en la lista de cada día se conserva al llegar datos nuevos (la clave es el día).
    val gridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    Column(Modifier.fillMaxSize()) {
        WeekBar(current, week, onWeek)
        DayStrip(current, days, selected, onSelect)
        updateProgress?.let { progress ->
            com.mangamanhwa.app.ui.library.UpdateBanner(progress, onCancelUpdate)
        }
        if (current.stale) {
            Text(
                "Mostrando lo guardado: no se pudo recalcular el Calendario. Se actualizará con el próximo cambio.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).testTag(CALENDAR_STALE_TAG),
            )
        }
        PullToRefreshBox(
            // El círculo se va al soltar: el avance se ve en la barra, que siempre termina.
            isRefreshing = false,
            onRefresh = onRefresh,
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Adaptive(minSize = 110.dp),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                if (selected < OTHERS_TAB) {
                    val day = days[selected]
                    val today = current.today
                    val published = day.items.count { it.badge == DayBadge.AVAILABLE || it.badge == DayBadge.PUBLISHED }
                    val expected = day.items.size - published
                    val title = UpdateSchedule.dayName(day.date.dayOfWeek) + " ${day.date.dayOfMonth} de ${monthName(day.date)}" +
                        (if (day.date == today) " · hoy" else "")
                    header(title, daySubtitle(day.date, today, published, expected))
                    items(day.items, key = { it.work.workId }) { item ->
                        Cover(item.work, onOpenManga) { BadgeLine(item.badge, item.work) }
                    }
                } else {
                    if (current.noneFollowed) {
                        header(
                            "No sigues ninguna obra",
                            "El Calendario sigue las obras en Leyendo (y, si lo activas en Ajustes › Calendario y avisos, " +
                                "las de En pausa o Plan para leer). Por qué no se sigue cada una está en su ficha › Publicación.",
                        )
                    } else if (current.others.isEmpty()) {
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
                        "Publicado: ese día salió de verdad un capítulo. Disponible: ha salido hoy. Pendiente: hoy " +
                            "es su día y aún no ha salido. Manual: programada por ti. Habitual: muchas publicaciones ese " +
                            "día. Estimada: calculada con menos datos. Provisional: pocas publicaciones o el día que " +
                            "calculaba la versión anterior, hasta tener datos nuevos. Una fecha prevista no avisa por sí " +
                            "sola. Solo salen las obras que sigues; de dónde sale cada fecha está en la ficha › Publicación.",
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
        DayBadge.PUBLISHED -> colors.surfaceContainerHighest to colors.onSurface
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

/** Semana anterior / esta / siguientes (revisión de la v1.0.89 §5): las fechas reales de cada día. */
@Composable
private fun WeekBar(state: CalendarState, week: Int, onWeek: (Int) -> Unit) {
    val days = state.weeks[week] ?: state.days
    val first = days.first().date
    val last = days.last().date
    val label = when (week) {
        0 -> "Esta semana"
        -1 -> "Semana pasada"
        1 -> "Semana siguiente"
        else -> "Dentro de $week semanas"
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 4.dp),
    ) {
        androidx.compose.material3.IconButton(
            onClick = { onWeek(week - 1) },
            enabled = (week - 1) in CalendarViewModel.WEEKS,
            modifier = Modifier.testTag("week_previous"),
        ) {
            androidx.compose.material3.Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                contentDescription = "Semana anterior",
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(
                "${first.dayOfMonth} ${monthName(first)} – ${last.dayOfMonth} ${monthName(last)} ${last.year}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (week != 0) {
            androidx.compose.material3.TextButton(onClick = { onWeek(0) }, modifier = Modifier.testTag("week_today")) { Text("Hoy") }
        }
        androidx.compose.material3.IconButton(
            onClick = { onWeek(week + 1) },
            enabled = (week + 1) in CalendarViewModel.WEEKS,
            modifier = Modifier.testTag("week_next"),
        ) {
            androidx.compose.material3.Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = "Semana siguiente",
            )
        }
    }
}

/** Qué hubo (días pasados) o qué se espera (hoy y después) un día del Calendario. */
internal fun daySubtitle(date: LocalDate, today: LocalDate, published: Int, expected: Int): String {
    if (date.isBefore(today)) {
        return when (published) {
            0 -> "No salió ningún capítulo de las obras que sigues."
            1 -> "1 obra publicó capítulo este día."
            else -> "$published obras publicaron capítulo este día."
        }
    }
    if (published + expected == 0) return "Nada previsto este día."
    val parts = mutableListOf<String>()
    if (published == 1) parts += "1 obra ha publicado hoy"
    if (published > 1) parts += "$published obras han publicado hoy"
    if (expected == 1) parts += "1 obra prevista"
    if (expected > 1) parts += "$expected obras previstas"
    return parts.joinToString(" · ") + "."
}

/** "dic", "ene"... (abreviatura del mes en español). */
internal fun monthName(date: LocalDate): String =
    date.month.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.forLanguageTag("es")).trimEnd('.')

@Composable
private fun DayStrip(state: CalendarState, days: List<CalendarDay>, selected: Int, onSelect: (Int) -> Unit) {
    // Los 7 días + "Otros" reparten el ancho: toda la semana a la vista, sin desplazar.
    val today = state.today
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        days.forEachIndexed { index, day ->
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

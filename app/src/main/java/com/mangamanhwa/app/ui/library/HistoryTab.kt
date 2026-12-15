package com.mangamanhwa.app.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.mangamanhwa.app.data.local.HistoryEntity
import com.mangamanhwa.app.ui.components.MessageBox
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val SPANISH = Locale.forLanguageTag("es")
private val DAY_FORMAT = DateTimeFormatter.ofPattern("EEEE d 'de' MMMM", SPANISH)
private val DAY_YEAR_FORMAT = DateTimeFormatter.ofPattern("EEEE d 'de' MMMM 'de' yyyy", SPANISH)
private val TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm", SPANISH)

/** "Hoy", "Ayer", "Miércoles 18 de noviembre" (con el año si no es el actual). */
fun dayLabel(day: LocalDate, today: LocalDate = LocalDate.now()): String = when (day) {
    today -> "Hoy"
    today.minusDays(1) -> "Ayer"
    else -> (if (day.year == today.year) DAY_FORMAT else DAY_YEAR_FORMAT).format(day)
        .replaceFirstChar { it.uppercase() }
}

/**
 * "Capítulo 12 · Pág. 5/30" o "Capítulo 12 · Leído". [completed]: el capítulo consta como terminado en el registro
 * de leídos (llegar a la última página no basta: depende del criterio de leído elegido en Ajustes).
 */
fun historyProgress(entry: HistoryEntity, completed: Boolean): String {
    val chapter = entry.chapterNumber?.let { "Capítulo $it" } ?: "Oneshot"
    return when {
        completed -> "$chapter · Leído"
        entry.totalPages > 0 -> "$chapter · Pág. ${(entry.lastPage + 1).coerceAtMost(entry.totalPages)}/${entry.totalPages}"
        else -> chapter
    }
}

const val HISTORY_SEARCH_TAG = "history-search"
const val HISTORY_ROW_TAG = "history-row"

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun HistoryTab(
    viewModel: LibraryViewModel,
    onOpenManga: (String) -> Unit,
    onRead: (String, String, Boolean) -> Unit,
) {
    val state by viewModel.history.collectAsStateWithLifecycle()
    var confirmClear by remember { mutableStateOf(false) }

    if (state.loaded && state.total == 0) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            MessageBox(
                "Aún no has leído nada.\nLo que leas aparecerá aquí por días, también sin conexión.",
                icon = Icons.Outlined.History,
                modifier = Modifier.height(420.dp),
            )
        }
        return
    }

    LazyColumn(
        contentPadding = PaddingValues(bottom = 16.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(key = "top") {
            Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp)) {
                OutlinedTextField(
                    value = state.query,
                    onValueChange = viewModel::setHistoryQuery,
                    placeholder = { Text("Buscar en el historial") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    trailingIcon = {
                        if (state.query.isNotEmpty()) {
                            IconButton(onClick = { viewModel.setHistoryQuery("") }) {
                                Icon(Icons.Filled.Close, contentDescription = "Borrar búsqueda")
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(28.dp),
                    modifier = Modifier.fillMaxWidth().padding(end = 12.dp).testTag(HISTORY_SEARCH_TAG),
                )
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    androidx.compose.foundation.layout.FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        HistoryFilter.entries.forEach { f ->
                            FilterChip(
                                selected = state.filter == f,
                                onClick = { viewModel.setHistoryFilter(f) },
                                label = { Text(f.label) },
                            )
                        }
                    }
                    TextButton(onClick = { confirmClear = true }) { Text("Borrar todo") }
                }
            }
        }
        if (state.loaded && state.days.isEmpty()) {
            item(key = "none") {
                Text(
                    "Nada coincide con la búsqueda o el filtro.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
        state.days.forEach { day ->
            item(key = "day_${day.day}") {
                Text(
                    dayLabel(day.day),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
                )
            }
            items(day.entries, key = { "${day.day}_${it.latest.mangaId}" }) { group ->
                HistoryRow(
                    group = group,
                    onOpen = { onRead(group.latest.mangaId, group.latest.chapterId, false) },
                    onOpenManga = { onOpenManga(group.latest.mangaId) },
                    onRemove = { viewModel.removeHistory(group) },
                )
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("¿Borrar todo el historial?") },
            text = {
                Text(
                    "Solo se borra esta lista. Se conservan tu progreso, los capítulos leídos, los marcadores, " +
                        "las notas, las descargas, tu biblioteca y el Resumen.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    viewModel.clearHistory()
                }) { Text("Borrar") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun HistoryRow(
    group: HistoryGroup,
    onOpen: () -> Unit,
    onOpenManga: () -> Unit,
    onRemove: () -> Unit,
) {
    val entry = group.latest
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(HISTORY_ROW_TAG)
            .clickable(onClick = onOpen)
            .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
    ) {
        Box(
            Modifier
                .size(width = 56.dp, height = 80.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .clickable(onClick = onOpenManga),
        ) {
            AsyncImage(
                model = entry.coverUrl,
                contentDescription = entry.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(entry.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                historyProgress(entry, group.latestCompleted),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val extra = group.count - 1
            val details = listOfNotNull(
                group.format,
                TIME_FORMAT.format(Instant.ofEpochMilli(entry.readAt).atZone(ZoneId.systemDefault())),
                when {
                    extra == 1 -> "y 1 capítulo más"
                    extra > 1 -> "y $extra capítulos más"
                    else -> null
                },
            )
            Text(
                details.joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = onRemove) {
            Icon(Icons.Filled.Close, contentDescription = "Quitar del historial")
        }
    }
}

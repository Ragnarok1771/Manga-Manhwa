package com.mangamanhwa.app.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mangamanhwa.app.data.Chapter
import com.mangamanhwa.app.ui.detail.ChapterOrder

/** Filtro del selector: un número busca ese capítulo (y los que empiezan por él); un texto, en el nombre. */
object ChapterSearch {
    fun filter(chapters: List<Chapter>, query: String): List<Chapter> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return chapters
        val number = q.removePrefix("cap.").removePrefix("cap").trim().replace(',', '.')
        if (number.isNotEmpty() && number.all { it.isDigit() || it == '.' }) {
            return chapters.filter { c -> c.number?.let { it == number || it.startsWith(number) } == true }
        }
        return chapters.filter { it.displayName.lowercase().contains(q) || it.title?.lowercase()?.contains(q) == true }
    }
}

/**
 * Selector de capítulos dentro del lector: el actual destacado, buscar por número o nombre, qué está
 * descargado y qué se puede abrir sin conexión. Cambiar de capítulo guarda antes la posición.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChapterPickerSheet(
    chapters: List<Chapter>,
    current: Chapter?,
    marks: ChapterMarks,
    online: Boolean,
    onPick: (Chapter) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        ChapterPickerContent(chapters, current, marks, online, onPick)
    }
}

/** El contenido del selector (aparte de la hoja, para las pruebas y capturas). */
@Composable
internal fun ChapterPickerContent(
    chapters: List<Chapter>,
    current: Chapter?,
    marks: ChapterMarks,
    online: Boolean,
    onPick: (Chapter) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val ordered = remember(chapters, marks.ascending) { ChapterOrder.sorted(chapters, marks.ascending) }
    val shown = remember(ordered, query) { ChapterSearch.filter(ordered, query) }
    val listState = rememberLazyListState()
    LaunchedEffect(Unit) {
        // Se abre con el capítulo actual a la vista.
        val index = ordered.indexOfFirst { it.id == current?.id }
        if (index > 2) listState.scrollToItem(index - 2)
    }
    Column(Modifier.fillMaxHeight(0.85f).padding(horizontal = 16.dp)) {
        Text("Capítulos (${chapters.size})", style = MaterialTheme.typography.titleLarge)
        if (!online) {
            Text(
                "Sin conexión: solo se pueden abrir los descargados.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            label = { Text("Buscar por número o nombre") },
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag(CHAPTER_SEARCH_TAG),
        )
        if (shown.isEmpty()) {
            Text("No hay capítulos que coincidan.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
        }
        LazyColumn(state = listState) {
            items(shown, key = { it.id }) { chapter ->
                val isCurrent = chapter.id == current?.id
                val downloaded = chapter.id in marks.downloaded
                // El que se está leyendo ya está abierto: no se atenúa aunque no esté descargado.
                val available = online || downloaded || isCurrent
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (isCurrent) MaterialTheme.colorScheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent)
                        .clickable(enabled = available && !isCurrent) { onPick(chapter) }
                        .padding(horizontal = 8.dp, vertical = 12.dp)
                        .alpha(if (available) 1f else 0.4f),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            chapter.displayName,
                            fontWeight = if (isCurrent) FontWeight.Bold else null,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val details = listOfNotNull(
                            "Leyendo ahora".takeIf { isCurrent },
                            "Leído".takeIf { chapter.id in marks.read && !isCurrent },
                            "No disponible sin conexión".takeIf { !available },
                        )
                        if (details.isNotEmpty()) {
                            Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (chapter.id in marks.read) {
                        Icon(Icons.Default.Check, contentDescription = "Leído", modifier = Modifier.size(18.dp))
                    }
                    if (downloaded) {
                        Icon(Icons.Default.DownloadDone, contentDescription = "Descargado", modifier = Modifier.padding(start = 8.dp).size(18.dp))
                    }
                }
            }
        }
    }
}

internal const val CHAPTER_SEARCH_TAG = "chapter-search"

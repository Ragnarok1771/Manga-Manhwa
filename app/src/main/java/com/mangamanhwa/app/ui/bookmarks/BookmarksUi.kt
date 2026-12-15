package com.mangamanhwa.app.ui.bookmarks

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mangamanhwa.app.data.bookmarks.BookmarkEntity
import com.mangamanhwa.app.data.bookmarks.BookmarkStore
import com.mangamanhwa.app.data.bookmarks.ChapterNoteEntity

/** Lo que se edita en el diálogo de nota: la de un marcador o la de un capítulo. */
private sealed interface NoteTarget {
    data class OfBookmark(val bookmark: BookmarkEntity) : NoteTarget
    data class OfChapter(val note: ChapterNoteEntity?) : NoteTarget
}

/**
 * Marcadores y notas de una obra (M2 §13-14), desde el lector o desde la ficha. Todo es local y privado: se
 * abre, se edita la nota y se borra uno a uno. Nada de esto cambia el progreso ni lo leído.
 *
 * [onMarkHere] y [chapterNote]/[onSaveChapterNote]: solo en el lector (marcar la página que se ve y la nota del
 * capítulo abierto). [currentSource]: la fuente que se está leyendo, para decir qué marcadores son de otra.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookmarksSheet(
    bookmarks: List<BookmarkEntity>,
    notes: List<ChapterNoteEntity>,
    onOpen: (BookmarkEntity) -> Unit,
    onDelete: (BookmarkEntity) -> Unit,
    onSaveNote: (BookmarkEntity, String?) -> Unit,
    onOpenChapterNote: ((ChapterNoteEntity) -> Unit)?,
    onSaveChapterNoteOf: (ChapterNoteEntity, String?) -> Unit,
    onDismiss: () -> Unit,
    currentSource: String? = null,
    markedHere: Boolean = false,
    onMarkHere: (() -> Unit)? = null,
    chapterNote: ChapterNoteEntity? = null,
    onSaveChapterNote: ((String?) -> Unit)? = null,
) {
    var editing by remember { mutableStateOf<NoteTarget?>(null) }
    var deleting by remember { mutableStateOf<BookmarkEntity?>(null) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        // Entera desde el principio: es una lista y así se ve completa.
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
        modifier = Modifier.testTag("marcadores"),
    ) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            Text("Marcadores y notas", style = MaterialTheme.typography.titleLarge)
            Text(
                "Solo en este móvil y en tus copias de seguridad. No marcan nada como leído ni cambian tu progreso.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (onMarkHere != null || onSaveChapterNote != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 12.dp)) {
                    if (onMarkHere != null) {
                        OutlinedButton(onClick = onMarkHere) { Text(if (markedHere) "Quitar el marcador de aquí" else "Marcar esta página") }
                    }
                    if (onSaveChapterNote != null) {
                        OutlinedButton(onClick = { editing = NoteTarget.OfChapter(chapterNote) }) {
                            Text(if (chapterNote == null) "Nota del capítulo" else "Ver la nota del capítulo")
                        }
                    }
                }
            }
            if (bookmarks.isEmpty() && notes.isEmpty()) {
                Text(
                    "Aún no hay marcadores ni notas en esta obra. En el lector, el icono del marcador guarda la página que estás viendo.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(vertical = 16.dp),
                )
            }
            LazyColumn(Modifier.heightIn(max = 520.dp).testTag("lista-marcadores")) {
                if (bookmarks.isNotEmpty()) item { Section("Marcadores (${bookmarks.size})") }
                items(bookmarks, key = { "b" + it.id }) { b ->
                    Entry(
                        title = BookmarkStore.describe(b),
                        detail = listOfNotNull(
                            b.chapterTitle?.takeIf { b.chapterNumber != null },
                            "Creado ${dateText(b.createdAt)}",
                            "En otra fuente (se abre en la suya)".takeIf { currentSource != null && b.sourceId != currentSource },
                        ).joinToString(" · "),
                        note = b.note,
                        tag = "marcador-${b.page}",
                        onOpen = { onOpen(b) },
                        onEdit = { editing = NoteTarget.OfBookmark(b) },
                        onDelete = { deleting = b },
                        deleteLabel = "Borrar marcador",
                    )
                }
                if (notes.isNotEmpty()) item { Section("Notas de capítulos (${notes.size})") }
                items(notes, key = { "n" + it.chapterId }) { n ->
                    Entry(
                        title = n.chapterNumber?.let { "Cap. $it" } ?: n.chapterTitle ?: "Capítulo",
                        detail = "Cambiada ${dateText(n.updatedAt)}",
                        note = n.text,
                        tag = "nota-${n.chapterId}",
                        onOpen = onOpenChapterNote?.let { { it(n) } },
                        onEdit = { editing = NoteTarget.OfChapter(n) },
                        onDelete = { onSaveChapterNoteOf(n, null) },
                        deleteLabel = "Borrar nota",
                    )
                }
            }
        }
    }
    when (val target = editing) {
        is NoteTarget.OfBookmark -> NoteDialog(
            title = "Nota del marcador",
            subtitle = BookmarkStore.describe(target.bookmark),
            initial = target.bookmark.note.orEmpty(),
            onSave = { onSaveNote(target.bookmark, it); editing = null },
            onDismiss = { editing = null },
        )
        is NoteTarget.OfChapter -> NoteDialog(
            title = "Nota del capítulo",
            subtitle = target.note?.chapterNumber?.let { "Cap. $it" },
            initial = target.note?.text.orEmpty(),
            onSave = { text ->
                // Una nota que ya existe se guarda en su capítulo; una nueva, en el capítulo abierto.
                if (target.note != null) onSaveChapterNoteOf(target.note, text) else onSaveChapterNote?.invoke(text)
                editing = null
            },
            onDismiss = { editing = null },
        )
        null -> Unit
    }
    deleting?.let { b ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("¿Borrar este marcador?") },
            text = { Text(BookmarkStore.describe(b) + if (b.note != null) ". También se borra su nota." else ".") },
            confirmButton = { TextButton(onClick = { onDelete(b); deleting = null }) { Text("Borrar") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun Section(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))
}

@Composable
private fun Entry(
    title: String,
    detail: String,
    note: String?,
    tag: String,
    onOpen: (() -> Unit)?,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    deleteLabel: String,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onOpen != null) Modifier.clickable(onClick = onOpen) else Modifier)
            .padding(vertical = 6.dp)
            .testTag(tag),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!note.isNullOrBlank()) {
                Text(note, style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
            }
        }
        Spacer(Modifier.width(4.dp))
        IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, contentDescription = "Editar nota") }
        IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, contentDescription = deleteLabel) }
    }
    HorizontalDivider()
}

/** Escribir, cambiar o borrar (dejándola vacía) una nota. */
@Composable
fun NoteDialog(title: String, subtitle: String?, initial: String, onSave: (String?) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 8.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(BookmarkStore.MAX_NOTE) },
                    placeholder = { Text("Escribe tu nota (solo la ves tú)") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth().testTag("texto-nota"),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(text.takeIf { it.isNotBlank() }) }) { Text("Guardar") } },
        dismissButton = {
            Row {
                if (initial.isNotBlank()) TextButton(onClick = { onSave(null) }) { Text("Borrar nota") }
                TextButton(onClick = onDismiss) { Text("Cancelar") }
            }
        },
    )
}

/** «15 dic 2026, 6:45», en español como el resto de fechas de la app (no según el idioma del sistema). */
private val DATE_TEXT = java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy, H:mm", java.util.Locale.forLanguageTag("es"))

private fun dateText(at: Long): String =
    DATE_TEXT.format(java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()))

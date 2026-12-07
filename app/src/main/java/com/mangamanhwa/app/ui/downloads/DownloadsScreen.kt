package com.mangamanhwa.app.ui.downloads

import androidx.compose.animation.animateContentSize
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil3.compose.AsyncImage
import com.mangamanhwa.app.data.download.DownloadEntity
import com.mangamanhwa.app.data.download.DownloadManager
import com.mangamanhwa.app.data.download.DownloadState
import com.mangamanhwa.app.data.kindOf
import com.mangamanhwa.app.ui.components.MessageBox
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Una obra con capítulos descargados. */
data class DownloadedWork(
    val mangaId: String,
    val title: String,
    val coverUrl: String?,
    val originalLanguage: String?,
    val chapters: List<DownloadEntity>,
) {
    val bytes: Long get() = chapters.sumOf { it.bytes }
}

data class DownloadsState(
    /** En cola, descargando o fallidas, en el orden en que se descargan. */
    val queue: List<DownloadEntity> = emptyList(),
    /** Obras con algo descargado, de la A a la Z. */
    val works: List<DownloadedWork> = emptyList(),
    val loaded: Boolean = false,
) {
    val totalChapters: Int get() = works.sumOf { it.chapters.size }
    val totalBytes: Long get() = works.sumOf { it.bytes }
    val failed: Int get() = queue.count { it.downloadState == DownloadState.FAILED }
}

class DownloadsViewModel(private val manager: DownloadManager) : ViewModel() {
    val state: StateFlow<DownloadsState> = manager.observeAll().map { all ->
        val (done, pending) = all.partition { it.downloadState == DownloadState.DONE }
        DownloadsState(
            queue = pending.sortedWith(compareBy({ it.downloadState != DownloadState.RUNNING }, { it.createdAt })),
            works = done.groupBy { it.mangaId }.map { (id, list) ->
                val first = list.first()
                DownloadedWork(
                    mangaId = id,
                    title = first.mangaTitle,
                    coverUrl = first.coverUrl,
                    originalLanguage = first.originalLanguage,
                    chapters = list.sortedWith(
                        compareByDescending<DownloadEntity> { it.chapterNumber?.toDoubleOrNull() ?: -1.0 }
                            .thenByDescending { it.createdAt },
                    ),
                )
            }.sortedBy { it.title.lowercase() },
            loaded = true,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DownloadsState())

    fun delete(ids: List<String>) {
        viewModelScope.launch { manager.delete(ids) }
    }

    fun deleteAll() {
        viewModelScope.launch { manager.deleteAll() }
    }

    fun retryFailed() {
        viewModelScope.launch { manager.retryFailed() }
    }
}

/** Pantalla propia de Descargas (desde Ajustes), con barra superior. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen(
    viewModel: DownloadsViewModel,
    onBack: () -> Unit,
    onOpenManga: (String) -> Unit,
    onRead: (mangaId: String, chapterId: String) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Descargas") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Atrás") }
                },
            )
        },
    ) { padding ->
        DownloadsContent(viewModel, onOpenManga, onRead, Modifier.padding(padding))
    }
}

/** Lista de descargas: la cola arriba y luego las obras de la A a la Z (también es una pestaña de la biblioteca). */
@Composable
fun DownloadsContent(
    viewModel: DownloadsViewModel,
    onOpenManga: (String) -> Unit,
    onRead: (mangaId: String, chapterId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var confirmAll by remember { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf(setOf<String>()) }

    if (state.loaded && state.queue.isEmpty() && state.works.isEmpty()) {
        MessageBox(
            "Aún no tienes descargas.\n\nEn la ficha de una obra, toca el icono de descarga de un capítulo " +
                "(o el de arriba para bajar varios) y podrás leerlo sin internet.",
            icon = Icons.Outlined.Download,
            modifier = modifier,
        )
        return
    }

    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "summary") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "${state.totalChapters} ${if (state.totalChapters == 1) "capítulo" else "capítulos"} · ${formatSize(state.totalBytes)}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "Guardados dentro de Shiori: solo se ven aquí y se leen sin internet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = { confirmAll = true }) { Text("Borrar todo") }
            }
        }

        if (state.queue.isNotEmpty()) {
            item(key = "queue-title") {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp),
                ) {
                    Text(
                        "En cola (${state.queue.size})",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f),
                    )
                    if (state.failed > 0) {
                        TextButton(onClick = viewModel::retryFailed) { Text("Reintentar fallidas (${state.failed})") }
                    }
                }
            }
            items(state.queue, key = { "q:" + it.chapterId }) { item ->
                QueueRow(item, onCancel = { viewModel.delete(listOf(item.chapterId)) })
            }
            item(key = "queue-divider") { HorizontalDivider(Modifier.padding(top = 8.dp)) }
        }

        items(state.works, key = { "w:" + it.mangaId }) { work ->
            val open = work.mangaId in expanded
            WorkRow(
                work = work,
                expanded = open,
                onToggle = { expanded = if (open) expanded - work.mangaId else expanded + work.mangaId },
                onOpenManga = { onOpenManga(work.mangaId) },
                onRead = { chapterId -> onRead(work.mangaId, chapterId) },
                onDelete = { ids -> viewModel.delete(ids) },
            )
        }
    }

    if (confirmAll) {
        AlertDialog(
            onDismissRequest = { confirmAll = false },
            title = { Text("¿Borrar todas las descargas?") },
            text = { Text("Se liberarán ${formatSize(state.totalBytes)}. Las obras seguirán en tu biblioteca.") },
            confirmButton = { TextButton(onClick = { confirmAll = false; viewModel.deleteAll() }) { Text("Borrar todo") } },
            dismissButton = { TextButton(onClick = { confirmAll = false }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun QueueRow(item: DownloadEntity, onCancel: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                "${item.mangaTitle} · ${chapterLabel(item)}",
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            when (item.downloadState) {
                DownloadState.RUNNING -> {
                    LinearProgressIndicator(progress = { item.progress }, modifier = Modifier.fillMaxWidth())
                    Text(
                        "Página ${item.pagesDone} de ${item.pageCount}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                DownloadState.FAILED -> Text(
                    item.error ?: "No se pudo descargar.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                else -> Text(
                    "En espera (se descarga con internet)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        IconButton(onClick = onCancel) { Icon(Icons.Filled.Close, contentDescription = "Cancelar") }
    }
}

@Composable
private fun WorkRow(
    work: DownloadedWork,
    expanded: Boolean,
    onToggle: () -> Unit,
    onOpenManga: () -> Unit,
    onRead: (String) -> Unit,
    onDelete: (List<String>) -> Unit,
) {
    var confirm by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().animateContentSize()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            AsyncImage(
                model = work.coverUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .width(48.dp)
                    .height(68.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            )
            Column(Modifier.weight(1f)) {
                Text(work.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(
                        kindOf(work.originalLanguage),
                        "${work.chapters.size} ${if (work.chapters.size == 1) "capítulo" else "capítulos"}",
                        formatSize(work.bytes),
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                contentDescription = if (expanded) "Ocultar capítulos" else "Ver capítulos",
            )
        }
        if (expanded) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            ) {
                Column(Modifier.padding(vertical = 4.dp)) {
                    work.chapters.forEach { chapter ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable { onRead(chapter.chapterId) }
                                .padding(start = 12.dp, end = 0.dp),
                        ) {
                            Text(
                                chapterLabel(chapter),
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                formatSize(chapter.bytes),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            IconButton(onClick = { onDelete(listOf(chapter.chapterId)) }) {
                                Icon(Icons.Outlined.Delete, contentDescription = "Borrar", modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                        TextButton(onClick = onOpenManga) { Text("Abrir ficha") }
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { confirm = true }) {
                            Text("Borrar todo", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("¿Borrar las descargas de ${work.title}?") },
            text = { Text("Se liberarán ${formatSize(work.bytes)}.") },
            confirmButton = {
                TextButton(onClick = { confirm = false; onDelete(work.chapters.map { it.chapterId }) }) { Text("Borrar") }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancelar") } },
        )
    }
}

private fun chapterLabel(item: DownloadEntity): String = buildString {
    append(item.chapterNumber?.let { "Cap. $it" } ?: "Oneshot")
    if (!item.chapterTitle.isNullOrBlank()) append(" · ").append(item.chapterTitle)
}

/** "850 KB", "12,4 MB", "1,2 GB". */
fun formatSize(bytes: Long): String = when {
    bytes >= 1L shl 30 -> "%.1f GB".format(bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> "%.1f MB".format(bytes / (1L shl 20).toDouble())
    bytes > 0 -> "${(bytes / 1024).coerceAtLeast(1)} KB"
    else -> "0 MB"
}

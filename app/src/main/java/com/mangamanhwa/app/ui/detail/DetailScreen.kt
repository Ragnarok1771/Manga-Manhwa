package com.mangamanhwa.app.ui.detail

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.BookmarkAdded
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.mangamanhwa.app.data.Chapter
import com.mangamanhwa.app.data.Manga
import com.mangamanhwa.app.data.ReadingStatus
import com.mangamanhwa.app.data.local.ChapterProgressEntity
import com.mangamanhwa.app.ui.components.LoadingBox
import com.mangamanhwa.app.ui.components.MessageBox

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(
    viewModel: DetailViewModel,
    onBack: () -> Unit,
    onRead: (chapterId: String) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var showStatusSheet by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(state.manga?.title.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Atrás")
                    }
                },
                actions = {
                    IconButton(onClick = { viewModel.load(refresh = true) }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Actualizar")
                    }
                },
            )
        },
    ) { padding ->
        val manga = state.manga
        when {
            manga == null && state.loading -> LoadingBox(Modifier.padding(padding))
            manga == null -> MessageBox(
                state.error ?: "No se pudo cargar.",
                modifier = Modifier.padding(padding),
                actionLabel = "Reintentar",
                onAction = { viewModel.load() },
            )
            else -> LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                item { Header(manga, state.scheduleText) }
                item {
                    Actions(
                        status = state.status,
                        continueTarget = state.continueTarget,
                        onStatusClick = { showStatusSheet = true },
                        onRead = onRead,
                    )
                }
                item { Description(manga) }
                item {
                    Text(
                        text = when {
                            state.chaptersLoading -> "Capítulos"
                            else -> "${state.chapters.size} capítulos en español"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
                    )
                }
                when {
                    state.chaptersLoading -> item {
                        Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                    state.chaptersError != null -> item {
                        Column(Modifier.padding(16.dp)) {
                            Text(state.chaptersError!!, color = MaterialTheme.colorScheme.error)
                            TextButton(onClick = { viewModel.load() }) { Text("Reintentar") }
                        }
                    }
                    state.chapters.isEmpty() -> item {
                        Text(
                            "MangaDex no tiene capítulos en español que se puedan leer aquí " +
                                "(puede que se retiraran por estar licenciados).",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                    else -> items(state.chapters, key = { it.id }) { chapter ->
                        ChapterRow(
                            chapter = chapter,
                            progress = state.progress[chapter.id],
                            onClick = { onRead(chapter.id) },
                            onToggleRead = { viewModel.toggleRead(chapter) },
                            onMarkPrevious = { viewModel.markPreviousRead(chapter) },
                        )
                    }
                }
                item {
                    Text(
                        "Fuente: MangaDex · Traducciones de sus grupos de scanlation",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        }
    }

    if (showStatusSheet) {
        ModalBottomSheet(onDismissRequest = { showStatusSheet = false }) {
            Text(
                "Guardar en la biblioteca",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            ReadingStatus.entries.forEach { status ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            viewModel.setStatus(status)
                            showStatusSheet = false
                        }
                        .padding(horizontal = 24.dp, vertical = 14.dp),
                ) {
                    Text(status.label, modifier = Modifier.weight(1f))
                    if (state.status == status) {
                        Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            if (state.status != null) {
                HorizontalDivider()
                TextButton(
                    onClick = {
                        viewModel.removeFromLibrary()
                        showStatusSheet = false
                    },
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                ) { Text("Quitar de la biblioteca", color = MaterialTheme.colorScheme.error) }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun Header(manga: Manga, scheduleText: String?) {
    Row(Modifier.padding(16.dp)) {
        AsyncImage(
            model = manga.coverUrl,
            contentDescription = manga.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .width(120.dp)
                .height(172.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        )
        Spacer(Modifier.width(16.dp))
        Column {
            Text(manga.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            if (manga.authors.isNotEmpty()) {
                Text(
                    manga.authors.joinToString(", "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                listOfNotNull(manga.kind, statusLabel(manga.status), manga.year?.toString(), manga.sourceName).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
            )
            if (scheduleText != null) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "📅 $scheduleText",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun Actions(
    status: ReadingStatus?,
    continueTarget: ContinueTarget?,
    onStatusClick: () -> Unit,
    onRead: (String) -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(horizontal = 16.dp),
    ) {
        FilledTonalButton(onClick = onStatusClick) {
            Icon(
                if (status != null) Icons.Default.BookmarkAdded else Icons.Default.BookmarkAdd,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(status?.label ?: "Añadir")
        }
        if (continueTarget != null) {
            Button(onClick = { onRead(continueTarget.chapter.id) }, modifier = Modifier.weight(1f)) {
                Icon(Icons.AutoMirrored.Filled.MenuBook, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(continueTarget.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun Description(manga: Manga) {
    var expanded by remember { mutableStateOf(false) }
    Column(Modifier.padding(16.dp)) {
        if (manga.genres.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                manga.genres.forEach { genre -> AssistChip(onClick = {}, label = { Text(genre) }) }
            }
            Spacer(Modifier.height(8.dp))
        }
        if (manga.description.isNotBlank()) {
            Text(
                text = manga.description,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = if (expanded) Int.MAX_VALUE else 4,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .animateContentSize()
                    .clickable { expanded = !expanded },
            )
            if (!expanded) {
                Text(
                    "Ver más",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(top = 4.dp)
                        .clickable { expanded = true },
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChapterRow(
    chapter: Chapter,
    progress: ChapterProgressEntity?,
    onClick: () -> Unit,
    onToggleRead: () -> Unit,
    onMarkPrevious: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val read = progress?.completed == true
    Box {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(onClick = onClick, onLongClick = { menu = true })
                .padding(horizontal = 16.dp, vertical = 10.dp)
                .alpha(if (read) 0.45f else 1f),
        ) {
            Text(
                chapter.displayName,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val details = buildList {
                add(chapter.languageLabel)
                formatDate(chapter.publishedAt)?.let(::add)
                if (chapter.groups.isNotEmpty()) add(chapter.groups.joinToString(", "))
                if (progress != null && !progress.completed) add("Pág. ${progress.lastPage + 1}/${progress.totalPages}")
            }
            Text(
                details.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = if (progress != null && !read) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text(if (read) "Marcar como no leído" else "Marcar como leído") },
                onClick = { menu = false; onToggleRead() },
            )
            DropdownMenuItem(
                text = { Text("Marcar anteriores como leídos") },
                onClick = { menu = false; onMarkPrevious() },
            )
        }
    }
}

private fun statusLabel(status: String?): String? = when (status) {
    "ongoing" -> "En emisión"
    "completed" -> "Finalizado"
    "hiatus" -> "En pausa"
    "cancelled" -> "Cancelado"
    else -> null
}

/** "2026-12-07T05:09:35+00:00" -> "07/12/2026" */
private fun formatDate(iso: String?): String? {
    if (iso == null || iso.length < 10) return null
    val (y, m, d) = iso.substring(0, 10).split("-").takeIf { it.size == 3 } ?: return null
    return "$d/$m/$y"
}

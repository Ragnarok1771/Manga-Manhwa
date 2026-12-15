package com.mangamanhwa.app.ui.downloads

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.platform.testTag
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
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
    /** Último capítulo leído de la obra (en cualquier pantalla: es el mismo progreso que la Biblioteca). */
    val progress: com.mangamanhwa.app.data.local.ChapterProgressEntity? = null,
) {
    val bytes: Long get() = chapters.sumOf { it.bytes }

    /** "Cap. 20 · pág. 3/40", "Leído hasta el cap. 20" o "Sin empezar". */
    val progressText: String
        get() {
            val p = progress ?: return "Sin empezar"
            val n = p.chapterNumber ?: "?"
            return if (p.completed) "Leído hasta el cap. $n" else "Cap. $n · pág. ${p.lastPage + 1}/${p.totalPages}"
        }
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
    val paused: Int get() = queue.count { it.downloadState == DownloadState.PAUSED_NETWORK || it.downloadState == DownloadState.PAUSED_SPACE || it.downloadState == DownloadState.PAUSED_USER }
}

class DownloadsViewModel(
    private val manager: DownloadManager,
    private val settings: com.mangamanhwa.app.data.SettingsRepository? = null,
    repository: com.mangamanhwa.app.data.MangaRepository? = null,
) : ViewModel() {
    private val auto = repository?.autoDownloads

    /**
     * Obras con descarga automática recuperadas de una copia que esperan confirmación antes de empezar
     * (0 = nada pendiente).
     */
    val restorePending: StateFlow<Int> = if (auto == null || settings == null) {
        kotlinx.coroutines.flow.MutableStateFlow(0)
    } else {
        kotlinx.coroutines.flow.combine(settings.settings.map { it.autoDownloadsAwaitConfirm }, auto.observeAll()) { waiting, works ->
            if (waiting) works.size else 0
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)
    }

    fun confirmRestored() {
        viewModelScope.launch { runCatching { auto?.confirmRestored() } }
    }

    fun declineRestored() {
        viewModelScope.launch { runCatching { auto?.declineRestored() } }
    }

    val state: StateFlow<DownloadsState> = kotlinx.coroutines.flow.combine(
        manager.observeAll(),
        repository?.observeLatestProgress() ?: kotlinx.coroutines.flow.flowOf(emptyMap()),
    ) { all, progress ->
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
                    progress = progress[id],
                )
            }.sortedBy { it.title.lowercase() },
            loaded = true,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DownloadsState())

    /** Lista (por defecto) o cuadrícula de 2, 3 o 4 columnas; independiente de la Biblioteca. */
    val layout: StateFlow<com.mangamanhwa.app.data.LibraryLayout> = (settings?.settings?.map { it.downloadsLayout }
        ?: kotlinx.coroutines.flow.flowOf(com.mangamanhwa.app.data.LibraryLayout.LIST))
        .stateIn(viewModelScope, SharingStarted.Eagerly, com.mangamanhwa.app.data.LibraryLayout.LIST)

    fun setLayout(layout: com.mangamanhwa.app.data.LibraryLayout) {
        viewModelScope.launch { settings?.setDownloadsLayout(layout) }
    }

    /** Obras con descarga automática activada (para ofrecer desactivarla al borrar). */
    val autoWorks: StateFlow<Set<String>> = (auto?.observeAll()?.map { list -> list.mapTo(HashSet()) { it.workId } as Set<String> }
        ?: kotlinx.coroutines.flow.flowOf(emptySet()))
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    fun delete(ids: List<String>) {
        viewModelScope.launch { manager.delete(ids) }
    }

    /** Borrar las descargas de una obra; [disableAuto]: desactivar también su descarga automática. */
    fun deleteWork(work: DownloadedWork, disableAuto: Boolean) {
        viewModelScope.launch { manager.deleteWork(work.mangaId, work.chapters.map { it.chapterId }, disableAuto) }
    }

    fun deleteAll(disableAuto: Boolean) {
        viewModelScope.launch { manager.deleteAll(disableAuto) }
    }

    fun retryFailed() {
        viewModelScope.launch { manager.retryFailed() }
    }

    /** Reintentar ya un capítulo que falló (desde su detalle). */
    fun retry(chapterId: String) {
        viewModelScope.launch { manager.retry(listOf(chapterId)) }
    }

    /** El lote en curso (lo mismo que dice el aviso), o null si no hay nada pendiente ni recién terminado. */
    val batch: StateFlow<com.mangamanhwa.app.data.download.BatchProgress?> = kotlinx.coroutines.flow.combine(
        manager.observeAll(),
        settings?.settings?.map { it.autoDownloadWifiOnly } ?: kotlinx.coroutines.flow.flowOf(true),
    ) { rows, wifiOnly ->
        com.mangamanhwa.app.data.download.BatchProgress.of(
            rows, manager.batch.members(), manager.batch.paused,
            online = manager.online(), unmetered = manager.unmetered(), wifiOnly = wifiOnly, retrying = manager.retrying,
        )?.takeIf { !it.finished }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val notices: StateFlow<com.mangamanhwa.app.data.DownloadNotices> = (settings?.settings?.map { it.downloadNotices }
        ?: kotlinx.coroutines.flow.flowOf(com.mangamanhwa.app.data.DownloadNotices()))
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), com.mangamanhwa.app.data.DownloadNotices())

    fun pause() {
        viewModelScope.launch { manager.pauseAll() }
    }

    fun resume() {
        viewModelScope.launch { manager.resumeAll() }
    }

    fun cancelBatch() {
        viewModelScope.launch { manager.cancelBatch() }
    }

    fun setNotice(which: String, on: Boolean) {
        val repo = settings ?: return
        viewModelScope.launch {
            when (which) {
                "progress" -> repo.setDownloadNotifyProgress(on)
                "finished" -> repo.setDownloadNotifyFinished(on)
                "errors" -> repo.setDownloadNotifyErrors(on)
                "sound" -> repo.setDownloadNotifySound(on)
            }
        }
    }
}

/** Pantalla propia de Descargas (desde Ajustes), con barra superior. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen(
    viewModel: DownloadsViewModel,
    onBack: () -> Unit,
    onOpenWork: (String) -> Unit,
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
        DownloadsContent(viewModel, onOpenWork, Modifier.padding(padding))
    }
}

/**
 * Descargas: la cola arriba y luego las obras de la A a la Z, en lista o en cuadrícula. Tocar una obra
 * abre su ficha con solo los capítulos descargados (ahí se lee, se ordena, se localiza el capítulo
 * actual y se borra). También es una pestaña de la biblioteca.
 */
@Composable
fun DownloadsContent(
    viewModel: DownloadsViewModel,
    onOpenWork: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val layout by viewModel.layout.collectAsStateWithLifecycle()
    val restorePending by viewModel.restorePending.collectAsStateWithLifecycle()
    val batch by viewModel.batch.collectAsStateWithLifecycle()
    val notices by viewModel.notices.collectAsStateWithLifecycle()
    var confirmAll by remember { mutableStateOf(false) }
    var confirmCancel by remember { mutableStateOf(false) }
    var confirmWork by remember { mutableStateOf<DownloadedWork?>(null) }
    var details by remember { mutableStateOf<String?>(null) }
    // M2 §4: al tocar el aviso de error, se muestra y se señala el capítulo que falló.
    val wanted by com.mangamanhwa.app.data.download.DownloadNotifier.highlight.collectAsStateWithLifecycle()
    var highlighted by remember { mutableStateOf<String?>(null) }
    val gridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    val queueStart = 4 + (if (restorePending > 0) 1 else 0) + (if (batch != null) 1 else 0)
    androidx.compose.runtime.LaunchedEffect(wanted, state.loaded) {
        val id = wanted ?: return@LaunchedEffect
        if (!state.loaded) return@LaunchedEffect
        com.mangamanhwa.app.data.download.DownloadNotifier.highlight.value = null
        val index = state.queue.indexOfFirst { it.chapterId == id }
        if (index < 0) return@LaunchedEffect // Ya no está en la cola (se reintentó o se quitó).
        highlighted = id
        runCatching { gridState.animateScrollToItem(queueStart + index) }
        kotlinx.coroutines.delay(HIGHLIGHT_MS)
        if (highlighted == id) highlighted = null
    }

    if (state.loaded && state.queue.isEmpty() && state.works.isEmpty() && restorePending == 0) {
        MessageBox(
            "Aún no tienes descargas.\n\nEn la ficha de una obra, toca el icono de descarga de un capítulo " +
                "(o el de arriba para bajar varios) y podrás leerlo sin internet.",
            icon = Icons.Outlined.Download,
            modifier = modifier,
        )
        return
    }

    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxSize()) {
        val coverHeight = com.mangamanhwa.app.ui.library.libraryCoverHeight(maxWidth, layout.columns)
        androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
            columns = androidx.compose.foundation.lazy.grid.GridCells.Fixed(layout.columns),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(if (layout.isList) 4.dp else 12.dp),
            state = gridState,
            modifier = Modifier.fillMaxSize(),
        ) {
            // Si cambia el número de tarjetas de arriba, también [queueStart] (para llegar al capítulo señalado).
            val full: (androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope) -> androidx.compose.foundation.lazy.grid.GridItemSpan =
                { androidx.compose.foundation.lazy.grid.GridItemSpan(it.maxLineSpan) }
            item(key = "summary", span = full) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(start = 4.dp, top = 12.dp, bottom = 4.dp),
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
                    com.mangamanhwa.app.ui.library.LayoutPicker(layout, viewModel::setLayout)
                }
            }
            if (restorePending > 0) {
                item(key = "restore-confirm", span = full) {
                    RestoredAutoCard(restorePending, onStart = viewModel::confirmRestored, onDecline = viewModel::declineRestored)
                }
            }
            batch?.let { b ->
                item(key = "batch", span = full) {
                    BatchCard(b, onPause = viewModel::pause, onResume = viewModel::resume, onCancel = { confirmCancel = true })
                }
            }
            item(key = "notices", span = full) {
                NoticesCard(notices, onChange = viewModel::setNotice)
            }
            item(key = "delete-all", span = full) {
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = { confirmAll = true }, enabled = state.works.isNotEmpty() || state.queue.isNotEmpty()) {
                        Text("Borrar todas las descargas")
                    }
                }
            }

            if (state.queue.isNotEmpty()) {
                item(key = "queue-title", span = full) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 4.dp)) {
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
                items(state.queue, key = { "q:" + it.chapterId }, span = { full(this) }) { item ->
                    QueueRow(
                        item,
                        onCancel = { viewModel.delete(listOf(item.chapterId)) },
                        highlighted = item.chapterId == highlighted,
                        onDetails = { details = item.chapterId },
                    )
                }
                item(key = "queue-divider", span = full) { HorizontalDivider(Modifier.padding(top = 8.dp)) }
            }

            items(state.works, key = { "w:" + it.mangaId }) { work ->
                if (layout.isList) {
                    WorkRow(work, onOpen = { onOpenWork(work.mangaId) }, onDelete = { confirmWork = work })
                } else {
                    WorkCard(work, coverHeight, compact = layout.columns >= 4, onOpen = { onOpenWork(work.mangaId) }, onDelete = { confirmWork = work })
                }
            }
        }
    }

    details?.let { id ->
        val item = state.queue.firstOrNull { it.chapterId == id && it.downloadState == DownloadState.FAILED }
        if (item == null) {
            details = null
        } else {
            FailureDetailsDialog(item, onRetry = { details = null; viewModel.retry(id) }, onDismiss = { details = null })
        }
    }
    if (confirmCancel) {
        val b = batch
        AlertDialog(
            onDismissRequest = { confirmCancel = false },
            title = { Text("¿Cancelar las descargas pendientes?") },
            text = {
                Text(
                    "Se quitan de la cola ${b?.let { it.pending + it.failed } ?: 0} capítulos de esta descarga. " +
                        "Los ${b?.done ?: 0} ya descargados se conservan. Las descargas automáticas de las obras siguen " +
                        "activadas, pero no volverán a bajar lo cancelado hasta que lo pidas.",
                )
            },
            confirmButton = { TextButton(onClick = { confirmCancel = false; viewModel.cancelBatch() }) { Text("Cancelar pendientes") } },
            dismissButton = { TextButton(onClick = { confirmCancel = false }) { Text("Volver") } },
        )
    }
    if (confirmAll) {
        val autoWorks by viewModel.autoWorks.collectAsStateWithLifecycle()
        val affected = (state.works.map { it.mangaId } + state.queue.map { it.mangaId }).toSet()
        DeleteAllDownloadsDialog(
            downloaded = state.totalChapters,
            queued = state.queue.size,
            works = affected.size,
            bytes = state.totalBytes,
            autoWorks = affected.count { it in autoWorks },
            onConfirm = { disable -> confirmAll = false; viewModel.deleteAll(disable) },
            onDismiss = { confirmAll = false },
        )
    }
    confirmWork?.let { work ->
        val autoWorks by viewModel.autoWorks.collectAsStateWithLifecycle()
        DeleteWorkDownloadsDialog(
            title = work.title,
            downloaded = work.chapters.size,
            queued = 0,
            bytes = work.bytes,
            autoOn = work.mangaId in autoWorks,
            onConfirm = { disable -> confirmWork = null; viewModel.deleteWork(work, disable) },
            onDismiss = { confirmWork = null },
            autoQueued = state.queue.count { it.mangaId == work.mangaId && it.auto },
        )
    }
}

/** Cuánto se señala el capítulo al llegar desde el aviso de error. */
private const val HIGHLIGHT_MS = 6_000L

/**
 * Un capítulo de la cola. Los que fallaron dicen por qué y qué pasará; tocarlos abre su detalle
 * ([onDetails]) con el motivo completo y Reintentar. [highlighted]: se llegó desde el aviso de error.
 */
@Composable
internal fun QueueRow(item: DownloadEntity, onCancel: () -> Unit, highlighted: Boolean = false, onDetails: (() -> Unit)? = null) {
    val failed = item.downloadState == DownloadState.FAILED
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .then(if (highlighted) Modifier.background(MaterialTheme.colorScheme.primaryContainer) else Modifier)
            .then(if (failed && onDetails != null) Modifier.clickable(onClickLabel = "Ver el motivo y reintentar", onClick = onDetails) else Modifier)
            .testTag("q:" + item.chapterId)
            .padding(start = 4.dp, top = 4.dp, bottom = 4.dp),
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
                DownloadState.FAILED -> {
                    Text(
                        "${item.failureKind?.label ?: item.downloadState.label}: ${item.error ?: "No se pudo descargar."}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        com.mangamanhwa.app.data.download.DownloadErrors.retryText(item)
                            ?: if (onDetails != null) "Toca para ver los detalles y reintentar." else "Se puede reintentar.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                DownloadState.PAUSED_NETWORK -> Text(
                    "${item.downloadState.label} (sigue sola al volver ${if (item.auto) "la conexión permitida" else "la conexión"})",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary,
                )
                DownloadState.PAUSED_SPACE -> Text(
                    "${item.downloadState.label} (sigue sola al liberar espacio)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary,
                )
                DownloadState.PAUSED_USER -> Text(
                    "${item.downloadState.label} (sigue al tocar Reanudar)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary,
                )
                else -> Text(
                    "${item.downloadState.label} (se descarga con internet)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (item.auto) {
                Text(
                    "Automática",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        IconButton(onClick = onCancel) {
            Icon(
                Icons.Filled.Close,
                contentDescription = if (item.auto) "Cancelar (no se volverá a descargar sola)" else "Cancelar",
            )
        }
    }
}

/** Detalle de un capítulo que no se pudo descargar (M2 §4): motivo, páginas, código, reintentos. */
@Composable
internal fun FailureDetailsDialog(item: DownloadEntity, onRetry: () -> Unit, onDismiss: () -> Unit) {
    val errors = com.mangamanhwa.app.data.download.DownloadErrors
    val kind = item.failureKind
    val pages = item.missingPages
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("No se pudo completar la descarga") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                DetailLine("Obra", item.mangaTitle)
                DetailLine("Capítulo", errors.chapterLabel(item) + (item.chapterTitle?.takeIf { it.isNotBlank() && item.chapterNumber != null }?.let { " · $it" } ?: ""))
                DetailLine("Motivo", kind?.label ?: "Error")
                DetailLine("Detalle", item.error ?: kind?.reason ?: "No se pudo descargar.")
                if (pages.isNotEmpty()) DetailLine("Páginas que faltan", errors.pageList(pages) + if (item.pageCount > 0) " (de ${item.pageCount})" else "")
                item.errorCode?.let { DetailLine("Respuesta de la fuente", "HTTP $it") }
                item.lastAttemptAt?.let { DetailLine("Último intento", errors.whenText(it).replaceFirstChar(Char::uppercase)) }
                if (item.retries > 0) DetailLine("Reintentos automáticos hechos", item.retries.toString())
                DetailLine("Descarga", if (item.auto) "Automática" else "Pedida por ti")
                DetailLine(
                    "Reintentos",
                    errors.retryText(item) ?: if (item.auto) "Esta obra ya no tiene la descarga automática activada: no se reintenta sola." else "Solo si la reintentas tú.",
                )
                Text(
                    "Nunca se guarda un capítulo incompleto como descargado. Lo que ya se bajó se aprovecha al reintentar.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = onRetry) { Text("Reintentar ahora") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}

@Composable
private fun DetailLine(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Tras restaurar una copia: obras con descarga automática que no empiezan hasta que el usuario lo diga. */
@Composable
internal fun RestoredAutoCard(works: Int, onStart: () -> Unit, onDecline: () -> Unit) {
    androidx.compose.material3.OutlinedCard(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Column(Modifier.padding(12.dp)) {
            Text(
                "La copia restaurada tiene la descarga automática activada en $works ${if (works == 1) "obra" else "obras"}.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                "Puede suponer muchas descargas. No empieza ninguna hasta que lo confirmes.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDecline) { Text("Desactivarla") }
                TextButton(onClick = onStart) { Text("Empezar") }
            }
        }
    }
}

/** Una obra en la lista: portada, título, formato, capítulos descargados, espacio y progreso. */
@Composable
private fun WorkRow(work: DownloadedWork, onOpen: () -> Unit, onDelete: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onOpen)
            .padding(start = 4.dp, top = 6.dp, bottom = 6.dp)
            .testTag(DOWNLOADED_WORK_TAG),
    ) {
        AsyncImage(
            model = work.coverUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .width(52.dp)
                .height(74.dp)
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
            Text(
                work.progressText,
                style = MaterialTheme.typography.bodySmall,
                color = if (work.progress != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onDelete) { Icon(Icons.Outlined.Delete, contentDescription = "Borrar las descargas de esta obra") }
    }
}

/** Una obra en cuadrícula (mismo alto de portada en todas las columnas, como la Biblioteca). */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun WorkCard(work: DownloadedWork, coverHeight: androidx.compose.ui.unit.Dp, compact: Boolean, onOpen: () -> Unit, onDelete: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .combinedClickable(onClick = onOpen, onLongClick = onDelete)
            .testTag(DOWNLOADED_WORK_TAG),
    ) {
        Box {
            AsyncImage(
                model = work.coverUrl,
                contentDescription = work.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(coverHeight)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            )
            Surface(
                color = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = RoundedCornerShape(6.dp),
                modifier = Modifier.align(Alignment.BottomStart).padding(4.dp),
            ) {
                Text(
                    if (compact) "${work.chapters.size}" else "${work.chapters.size} cap.",
                    style = if (compact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = if (compact) 4.dp else 6.dp, vertical = 1.dp),
                )
            }
        }
        Text(
            work.title,
            style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            minLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp),
        )
        Text(
            formatSize(work.bytes),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        // El progreso en su propia línea (en 3 columnas no cabía junto al tamaño); en 4, solo el capítulo.
        Text(
            if (compact) work.progress?.chapterNumber?.let { "Cap. $it" } ?: "Sin empezar" else work.progressText,
            style = MaterialTheme.typography.labelSmall,
            color = if (work.progress != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

internal const val DOWNLOADED_WORK_TAG = "downloaded-work"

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

/** El lote en curso: lo mismo que el aviso de Android (por si los avisos están desactivados). */
@Composable
internal fun BatchCard(
    batch: com.mangamanhwa.app.data.download.BatchProgress,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
) {
    val paused = batch.state == com.mangamanhwa.app.data.download.BatchState.PAUSED
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag("download-batch"),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(batch.state.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(batch.workLine, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { batch.bar / com.mangamanhwa.app.data.download.BatchProgress.BAR_MAX.toFloat() },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(4.dp))
            Text(batch.countLine, style = MaterialTheme.typography.labelMedium)
            batch.currentLine?.let {
                Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                if (paused) TextButton(onClick = onResume) { Text("Reanudar") } else TextButton(onClick = onPause) { Text("Pausar") }
                TextButton(onClick = onCancel) { Text("Cancelar") }
            }
        }
    }
}

/** Avisos de las descargas (M1.2 §13): independientes de los de capítulos nuevos. */
@Composable
internal fun NoticesCard(notices: com.mangamanhwa.app.data.DownloadNotices, onChange: (String, Boolean) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    Column(Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().clickable { open = !open }.padding(start = 4.dp, top = 4.dp, bottom = 4.dp),
        ) {
            Text("Avisos de las descargas", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
            Text(if (open) "Ocultar" else "Ajustar", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
        if (open) {
            NoticeSwitch("Mostrar el progreso", "Un solo aviso silencioso que se va actualizando, con Pausar y Cancelar.", notices.progress) { onChange("progress", it) }
            NoticeSwitch("Avisar al terminar", "Un resumen cuando termina la descarga.", notices.finished) { onChange("finished", it) }
            NoticeSwitch("Avisar de errores", "Si algún capítulo no se pudo descargar.", notices.errors) { onChange("errors", it) }
            NoticeSwitch("Sonido al terminar", "Desactivado: el resumen llega sin sonido.", notices.sound, enabled = notices.finished) { onChange("sound", it) }
            if (!com.mangamanhwa.app.data.download.DownloadNotifier.permitted(context)) {
                Text(
                    "Android no permite ahora los avisos de Shiori: las descargas siguen igual y su progreso se ve aquí.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                )
            }
            Text(
                "Son aparte de los avisos de capítulos nuevos: desactivar uno no desactiva el otro. Se guardan en las copias de seguridad.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun NoticeSwitch(title: String, subtitle: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable(enabled = enabled) { onChange(!checked) }.padding(horizontal = 4.dp, vertical = 6.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        androidx.compose.material3.Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

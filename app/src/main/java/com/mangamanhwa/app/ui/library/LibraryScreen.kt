package com.mangamanhwa.app.ui.library

import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.GridView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DownloadForOffline
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.automirrored.outlined.LibraryBooks
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.mangamanhwa.app.data.ReadingStatus
import com.mangamanhwa.app.data.kindOf
import com.mangamanhwa.app.ui.components.MessageBox
import com.mangamanhwa.app.ui.downloads.DownloadsContent
import com.mangamanhwa.app.ui.downloads.DownloadsViewModel
import com.mangamanhwa.app.ui.components.NewBadgeColor
import com.mangamanhwa.app.ui.components.newBadgeText
import com.mangamanhwa.app.ui.components.newLabelCount
import com.mangamanhwa.app.ui.components.statusColor
import kotlinx.coroutines.launch

private val TABS = listOf("Biblioteca", "Colecciones", "Historial", "Descargas", "Resumen")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    viewModel: LibraryViewModel,
    downloadsViewModel: DownloadsViewModel,
    onOpenManga: (String) -> Unit,
    /** Abre el lector; advance = si ese capítulo ya está leído, pasar al siguiente. */
    onRead: (mangaId: String, chapterId: String, advance: Boolean) -> Unit,
    /** Abre la ficha de una obra con solo sus capítulos descargados (desde la pestaña Descargas). */
    onOpenDownloaded: (String) -> Unit = onOpenManga,
) {
    val pagerState = rememberPagerState { TABS.size }
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize()) {
        // M4 §12: cinco pestañas; con pantalla estrecha o letra grande se desplazan en vez de cortarse.
        androidx.compose.material3.PrimaryScrollableTabRow(selectedTabIndex = pagerState.currentPage, edgePadding = 8.dp) {
            TABS.forEachIndexed { index, label ->
                Tab(
                    selected = pagerState.currentPage == index,
                    onClick = { scope.launch { pagerState.animateScrollToPage(index) } },
                    text = { Text(label, maxLines = 1) },
                )
            }
        }
        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
            when (page) {
                0 -> LibraryTab(viewModel, onOpenManga, onRead)
                1 -> com.mangamanhwa.app.ui.collections.CollectionsTab(viewModel, onOpenManga, onRead)
                2 -> HistoryTab(viewModel, onOpenManga, onRead)
                3 -> DownloadsContent(downloadsViewModel, onOpenDownloaded)
                else -> StatsTab(
                    viewModel,
                    onShowGroup = { group ->
                        viewModel.showGroup(group)
                        scope.launch { pagerState.animateScrollToPage(0) }
                    },
                    onOpenDownloads = { scope.launch { pagerState.animateScrollToPage(3) } },
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Biblioteca
// ---------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LibraryTab(
    viewModel: LibraryViewModel,
    onOpenManga: (String) -> Unit,
    onRead: (String, String, Boolean) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val selection by viewModel.selection.collectAsStateWithLifecycle()
    val updateProgress by viewModel.updateProgress.collectAsStateWithLifecycle()
    val updateMessage by viewModel.updateMessage.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    val layout by viewModel.layout.collectAsStateWithLifecycle()
    val collapsed = remember { mutableStateListOf<ReadingStatus>() }
    var confirmDelete by remember { mutableStateOf(false) }
    var addToCollection by remember { mutableStateOf(false) }
    var showMoreFilters by remember { mutableStateOf(false) }
    val selecting = selection != null
    BackHandler(enabled = selecting) { viewModel.endSelection() }

    Box(Modifier.fillMaxSize()) {
        PullToRefreshBox(
            // El círculo se va al soltar: el avance se ve en la barra de abajo, que siempre termina.
            isRefreshing = false,
            onRefresh = { viewModel.refresh(com.mangamanhwa.app.data.Network.isOnline(context)) },
            modifier = Modifier.fillMaxSize(),
        ) {
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
                // El mismo alto de portada para todas las columnas (si el ancho no se reparte exacto, una
                // columna puede tener un píxel más: con la proporción, su tarjeta quedaría un píxel más baja).
                val coverHeight = libraryCoverHeight(maxWidth, layout.columns)
                LazyVerticalGrid(
                    columns = GridCells.Fixed(layout.columns),
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = if (selecting) 96.dp else 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize().testTag(LIBRARY_GRID_TAG),
                ) {
                    item(key = "search", span = { GridItemSpan(maxLineSpan) }) {
                        SearchField(state.filters.query, viewModel::setQuery)
                    }
                    item(key = "filters", span = { GridItemSpan(maxLineSpan) }) {
                        LibraryFilterBar(
                            filters = state.filters,
                            statusOrder = state.order,
                            onStatus = viewModel::setStatusFilter,
                            onKind = viewModel::setKind,
                            onSort = viewModel::setSort,
                            counts = state.counts,
                            onAscending = viewModel::setAscending,
                        )
                    }
                    item(key = "more_filters", span = { GridItemSpan(maxLineSpan) }) {
                        MoreFiltersRow(
                            filters = state.filters,
                            onOpen = { showMoreFilters = true },
                            onClear = viewModel::clearFilters,
                            onGenre = viewModel::setGenre,
                            onPub = viewModel::setPub,
                            onPending = viewModel::setPending,
                            onDownloads = viewModel::setDownloads,
                            onRating = viewModel::setRating,
                        )
                    }
                    item(key = "count", span = { GridItemSpan(maxLineSpan) }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                when (state.resultCount) {
                                    1 -> "1 resultado"
                                    else -> "${state.resultCount} resultados"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            LayoutPicker(layout, viewModel::setLayout)
                            if (!selecting && state.totalInLibrary > 0) {
                                TextButton(onClick = { viewModel.startSelection() }) { Text("Gestionar lista") }
                            }
                        }
                    }

                    if (state.loaded && state.sections.isEmpty()) {
                        item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                            MessageBox(
                                if (state.totalInLibrary == 0) {
                                    "Tu biblioteca está vacía.\nBusca algo en Explorar y añádelo."
                                } else {
                                    "No hay obras con estos filtros."
                                },
                                actionLabel = if (state.totalInLibrary > 0 && state.filters.anyFilter) "Quitar filtros" else null,
                                onAction = viewModel::clearFilters,
                                icon = Icons.AutoMirrored.Outlined.LibraryBooks,
                                modifier = Modifier.height(320.dp),
                            )
                        }
                    }

                    state.sections.forEach { section ->
                        val isCollapsed = section.status in collapsed
                        item(key = "header_${section.status.name}", span = { GridItemSpan(maxLineSpan) }) {
                            SectionHeader(
                                status = section.status,
                                count = section.items.size,
                                collapsed = isCollapsed,
                                onToggle = {
                                    if (isCollapsed) collapsed.remove(section.status) else collapsed.add(section.status)
                                },
                            )
                        }
                        if (!isCollapsed) {
                            items(section.items, key = { it.entry.mangaId }) { item ->
                                val id = item.entry.mangaId
                                LibraryCard(
                                    item = item,
                                    layout = layout,
                                    coverHeight = coverHeight,
                                    format = item.format,
                                    order = state.order,
                                    selected = selection?.contains(id),
                                    onClick = {
                                        if (selecting) viewModel.toggleSelected(id) else onOpenManga(id)
                                    },
                                    onLongClick = {
                                        if (selecting) viewModel.toggleSelected(id) else viewModel.startSelection(id)
                                    },
                                    onContinue = {
                                        val progress = item.progress
                                        if (progress != null) onRead(id, progress.chapterId, true) else onOpenManga(id)
                                    },
                                    onStatusChange = { viewModel.setStatus(id, it) },
                                    onCoverError = viewModel::reportCoverError,
                                )
                            }
                        }
                    }
            }
            }
        }

        val current = selection
        val progress = updateProgress
        if (current == null && progress != null) {
            UpdateBanner(progress, viewModel::cancelUpdate, Modifier.align(Alignment.BottomCenter))
        }
        if (current == null && progress == null && updateMessage != null) {
            androidx.compose.runtime.LaunchedEffect(updateMessage) {
                kotlinx.coroutines.delay(5_000)
                viewModel.messageShown()
            }
            UpdateMessage(updateMessage!!, viewModel::messageShown, Modifier.align(Alignment.BottomCenter))
        }
        // M4: lo que pasó al añadir obras a una colección desde aquí.
        val collectionMessage by viewModel.collections.message.collectAsStateWithLifecycle()
        if (current == null && progress == null && updateMessage == null && collectionMessage != null) {
            androidx.compose.runtime.LaunchedEffect(collectionMessage) {
                kotlinx.coroutines.delay(5_000)
                viewModel.collections.messageShown()
            }
            com.mangamanhwa.app.ui.collections.MessageSurface(
                collectionMessage!!, viewModel.collections::messageShown, Modifier.align(Alignment.BottomCenter),
            )
        }
        if (current != null) {
            SelectionBar(
                count = current.size,
                order = state.order,
                onSelectAll = viewModel::selectAllVisible,
                onMove = viewModel::moveSelected,
                onCollection = { addToCollection = true },
                onDelete = { confirmDelete = true },
                onClose = viewModel::endSelection,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }

    if (addToCollection) {
        val ids = selection.orEmpty()
        com.mangamanhwa.app.ui.collections.AddToCollectionSheet(
            model = viewModel.collections,
            workIds = ids,
            onDone = {
                addToCollection = false
                viewModel.endSelection()
            },
            onDismiss = { addToCollection = false },
        )
    }

    if (showMoreFilters) {
        MoreFiltersSheet(
            filters = state.filters,
            counts = state.counts,
            resultCount = state.resultCount,
            onGenre = viewModel::setGenre,
            onPub = viewModel::setPub,
            onPending = viewModel::setPending,
            onDownloads = viewModel::setDownloads,
            onRating = viewModel::setRating,
            onClear = viewModel::clearFilters,
            onDismiss = { showMoreFilters = false },
        )
    }

    if (confirmDelete) {
        val count = selection?.size ?: 0
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(if (count == 1) "¿Quitar 1 obra?" else "¿Quitar $count obras?") },
            text = {
                Text(
                    "Se quitarán solo de tu Biblioteca de Shiori. Todo lo tuyo se conserva: progreso, historial, " +
                        "valoraciones, reseñas, marcadores, notas y descargas. En MyAnimeList no cambia nada, e " +
                        "«Importar mi lista» no las volverá a traer. Para quitar una obra de MyAnimeList o borrar sus " +
                        "datos, hazlo desde su ficha.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    viewModel.deleteSelected()
                }) { Text("Quitar") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun SearchField(query: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = query,
        onValueChange = onChange,
        placeholder = { Text("Buscar en tu biblioteca") },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onChange("") }) { Icon(Icons.Filled.Close, contentDescription = "Borrar búsqueda") }
            }
        },
        singleLine = true,
        shape = RoundedCornerShape(28.dp),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        modifier = Modifier.fillMaxWidth(),
    )
}

/**
 * Filtros de la biblioteca en dos filas, sin desplazamiento lateral: estado (izquierda) y formato
 * (derecha) a partes iguales; debajo, el orden a todo el ancho, con su icono a la izquierda, el texto
 * centrado y la flecha a la derecha. Con letra grande el texto pasa a dos líneas en vez de cortarse.
 */
@Composable
internal fun LibraryFilterBar(
    filters: LibraryFilters,
    statusOrder: List<ReadingStatus>,
    onStatus: (ReadingStatus?) -> Unit,
    onKind: (KindFilter) -> Unit,
    onSort: (LibrarySort) -> Unit,
    /** Cuántas obras hay de cada opción (se ven en los menús). */
    counts: LibraryCounts = LibraryCounts(),
    onAscending: (Boolean) -> Unit = {},
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            FilterSelector(
                label = filters.status?.label ?: "Todos los estados",
                selected = filters.status != null,
                options = listOf<ReadingStatus?>(null) + statusOrder,
                optionLabel = { status ->
                    if (status == null) "Todos los estados (${counts.byStatus.values.sum()})" else "${status.label} (${counts.byStatus[status] ?: 0})"
                },
                isCurrent = { it == filters.status },
                onSelect = onStatus,
                fillHeight = true,
                modifier = Modifier.weight(1f).fillMaxHeight().testTag("filter_status"),
            )
            FilterSelector(
                label = filters.kind.label,
                selected = filters.kind != KindFilter.ALL,
                options = KindFilter.entries,
                optionLabel = { "${it.label} (${counts.byKind[it] ?: 0})" },
                isCurrent = { it == filters.kind },
                onSelect = onKind,
                fillHeight = true,
                modifier = Modifier.weight(1f).fillMaxHeight().testTag("filter_kind"),
            )
        }
        FilterSelector(
            label = filters.sortText,
            selected = false,
            options = LibrarySort.entries,
            optionLabel = { it.label },
            isCurrent = { it == filters.sort },
            onSelect = onSort,
            leadingIcon = Icons.AutoMirrored.Filled.Sort,
            centered = true,
            modifier = Modifier.fillMaxWidth().testTag("filter_sort"),
            // Debajo de los criterios, las dos direcciones del elegido (con su texto: "Título A–Z", "Título Z–A").
            footer = { close ->
                androidx.compose.material3.HorizontalDivider()
                listOf(true, false).sortedBy { it != filters.sort.naturalAscending }.forEach { ascending ->
                    val current = ascending == filters.isAscending
                    DropdownMenuItem(
                        text = { Text(filters.sort.text(ascending), fontWeight = if (current) FontWeight.Bold else null) },
                        leadingIcon = {
                            Icon(
                                if (ascending) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                                contentDescription = null,
                            )
                        },
                        trailingIcon = { if (current) Icon(Icons.Filled.CheckCircle, contentDescription = "Elegido") },
                        modifier = Modifier.testTag(if (ascending) "sort_ascending" else "sort_descending"),
                        onClick = {
                            close()
                            if (!current) onAscending(ascending)
                        },
                    )
                }
            },
        )
    }
}

/** Un desplegable de filtro con el ancho que le den (texto entero, en dos líneas si hace falta). */
@Composable
internal fun <T> FilterSelector(
    label: String,
    selected: Boolean,
    options: List<T>,
    optionLabel: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    /** La opción elegida (en negrita y con una marca). */
    isCurrent: (T) -> Boolean = { false },
    /** Lo que va debajo de las opciones en el menú (recibe cómo cerrarlo). */
    footer: (@Composable (close: () -> Unit) -> Unit)? = null,
    leadingIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    centered: Boolean = false,
    /** Ocupa todo el alto que le den (los dos de la misma fila, igual de altos). */
    fillHeight: Boolean = false,
) {
    var expanded by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Box(modifier) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = if (selected) colors.secondaryContainer else colors.surface,
            border = if (selected) null else androidx.compose.foundation.BorderStroke(1.dp, colors.outlineVariant),
            modifier = Modifier
                .fillMaxWidth()
                .then(if (fillHeight) Modifier.fillMaxHeight() else Modifier)
                .heightIn(min = 40.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable { expanded = true },
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = if (leadingIcon != null) 8.dp else 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            ) {
                if (leadingIcon != null) {
                    Icon(leadingIcon, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = if (centered) TextAlign.Center else TextAlign.Start,
                    modifier = Modifier.weight(1f),
                )
                Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                val current = isCurrent(option)
                DropdownMenuItem(
                    text = { Text(optionLabel(option), fontWeight = if (current) FontWeight.Bold else null) },
                    trailingIcon = if (current) {
                        { Icon(Icons.Filled.CheckCircle, contentDescription = "Elegido") }
                    } else {
                        null
                    },
                    onClick = {
                        expanded = false
                        onSelect(option)
                    },
                )
            }
            footer?.invoke { expanded = false }
        }
    }
}

@Composable
private fun SectionHeader(status: ReadingStatus, count: Int, collapsed: Boolean, onToggle: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onToggle)
            .padding(top = 8.dp, bottom = 2.dp),
    ) {
        Box(
            Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(statusColor(status)),
        )
        Spacer(Modifier.width(8.dp))
        Text(status.label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(8.dp))
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHighest, shape = RoundedCornerShape(10.dp)) {
            Text(
                count.toString(),
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
        Spacer(Modifier.weight(1f))
        Icon(
            if (collapsed) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowUp,
            contentDescription = if (collapsed) "Mostrar ${status.label}" else "Ocultar ${status.label}",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun LibraryCard(
    item: LibraryItem,
    layout: com.mangamanhwa.app.data.LibraryLayout,
    /** Manga, Manhwa o Manhua (null si no se sabe). */
    format: String?,
    order: List<ReadingStatus>,
    /** null = no se está gestionando la lista. */
    selected: Boolean?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onContinue: () -> Unit,
    onStatusChange: (ReadingStatus) -> Unit,
    /** Alto común de las portadas de la cuadrícula (ver [libraryCoverHeight]); null = por proporción. */
    coverHeight: androidx.compose.ui.unit.Dp? = null,
    /** M4 §5: la portada no cargó (obra, dirección, error): Shiori comprueba si de verdad no sirve y busca otra. */
    onCoverError: (String, String, Throwable?) -> Unit = { _, _, _ -> },
) {
    val entry = item.entry
    if (layout.isList) {
        LibraryListRow(item, format, order, selected, onClick, onLongClick, onContinue, onStatusChange, onCoverError)
        return
    }
    // Con 3 o 4 columnas no cabe el desplegable de estado: el estado se ve en el título de la sección.
    val compact = layout.columns >= 3
    Column(Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick)) {
        Box(
            Modifier
                .fillMaxWidth()
                .then(if (coverHeight != null) Modifier.height(coverHeight) else Modifier.aspectRatio(COVER_RATIO))
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        ) {
            LibraryCover(entry.mangaId, entry.coverUrl, entry.title, onCoverError)
            val pills = PillSize.forColumns(layout.columns)
            Column(
                verticalArrangement = Arrangement.spacedBy(pills.gap),
                // Hasta el borde derecho como mucho: ninguna etiqueta se sale de la portada (pero cada una
                // mide lo que su texto: el ancho disponible es solo el máximo).
                modifier = Modifier.align(Alignment.TopStart).fillMaxWidth().padding(pills.inset),
            ) {
                CardPills(format, newLabelCount(entry), item.withoutSource, PillSize.forColumns(layout.columns))
            }
            // M3 §10: abajo, lo que queda por leer y si se puede leer sin conexión.
            // En una fila que pasa a la siguiente si no cabe (con 4 columnas no se corta nada).
            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.spacedBy(pills.gap),
                verticalArrangement = Arrangement.spacedBy(pills.gap),
                modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(pills.inset),
            ) {
                CardFacts(item, pills)
            }
            if (selected != null) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.35f) else Color.Black.copy(alpha = 0.15f)),
                )
                Icon(
                    if (selected) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                    contentDescription = if (selected) "Seleccionada" else "Sin seleccionar",
                    tint = if (selected) MaterialTheme.colorScheme.primary else Color.White,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .background(Color.Black.copy(alpha = 0.35f), CircleShape)
                        .padding(2.dp),
                )
            }
        }
        // Todas las tarjetas tienen la misma estructura: el título ocupa siempre dos líneas y el progreso
        // siempre las mismas (aunque el texto sea corto o llegue más tarde), así los botones y los
        // selectores de estado quedan a la misma altura en cada fila, con cualquier tamaño de letra.
        FixedLinesText(
            entry.title,
            style = if (layout.columns >= 4) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleSmall,
            lines = TITLE_LINES,
            modifier = Modifier.padding(top = 6.dp),
        )
        FixedLinesText(
            item.progressText,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            lines = if (compact) 2 else 1,
        )
        if (selected == null) {
            Text(
                // Con 4 columnas, sin la flecha y un punto más pequeño: así "Continuar" cabe entero.
                when {
                    item.withoutSource -> if (compact) "Buscar" else "Buscar dónde leer"
                    item.progress != null -> if (compact) "Continuar" else "Continuar leyendo"
                    else -> if (compact) "Empezar" else "Empezar a leer"
                } + if (layout.columns >= 4) "" else " ›",
                style = if (layout.columns >= 4) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .testTag(CARD_ACTION_TAG)
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onContinue)
                    .padding(vertical = 6.dp),
            )
            if (!compact) Box(Modifier.testTag(CARD_STATUS_TAG)) { StatusDropdown(item.status, order, onStatusChange) }
        }
    }
}

/**
 * Texto que ocupa siempre exactamente [lines] líneas de alto (medidas con el estilo y el tamaño de letra
 * actuales), sea corto o largo: el resto de la tarjeta queda a la misma altura en todas.
 */
@Composable
private fun FixedLinesText(
    text: String,
    style: androidx.compose.ui.text.TextStyle,
    lines: Int,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
) {
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val density = androidx.compose.ui.platform.LocalDensity.current
    val merged = androidx.compose.material3.LocalTextStyle.current.merge(style)
    val height = remember(merged, lines, density) {
        with(density) { measurer.measure(List(lines) { "Ág" }.joinToString("\n"), merged).size.height.toDp() }
    }
    Box(modifier.fillMaxWidth().height(height)) {
        Text(text, style = merged, color = color, maxLines = lines, overflow = TextOverflow.Ellipsis)
    }
}

/** Elegir cómo se ve la biblioteca sin ir a Ajustes. */
@Composable
internal fun LayoutPicker(layout: com.mangamanhwa.app.data.LibraryLayout, onChange: (com.mangamanhwa.app.data.LibraryLayout) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(
                if (layout.isList) Icons.AutoMirrored.Filled.ViewList else Icons.Filled.GridView,
                contentDescription = "Visualización: ${layout.label}",
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            com.mangamanhwa.app.data.LibraryLayout.entries.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.label, fontWeight = if (option == layout) FontWeight.Bold else null) },
                    leadingIcon = { if (option == layout) Icon(Icons.Filled.CheckCircle, contentDescription = null) },
                    onClick = {
                        open = false
                        onChange(option)
                    },
                )
            }
        }
    }
}

/** Una obra en la vista de lista: portada pequeña y, al lado, título, formato, progreso y estado. */
@Composable
private fun LibraryListRow(
    item: LibraryItem,
    format: String?,
    order: List<ReadingStatus>,
    selected: Boolean?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onContinue: () -> Unit,
    onStatusChange: (ReadingStatus) -> Unit,
    onCoverError: (String, String, Throwable?) -> Unit,
) {
    val entry = item.entry
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (selected == true) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f) else Color.Transparent,
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        Box(
            Modifier
                .width(72.dp)
                .aspectRatio(0.7f)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        ) {
            LibraryCover(entry.mangaId, entry.coverUrl, entry.title, onCoverError)
            if (selected != null) {
                Icon(
                    if (selected) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                    contentDescription = if (selected) "Seleccionada" else "Sin seleccionar",
                    tint = if (selected) MaterialTheme.colorScheme.primary else Color.White,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .background(Color.Black.copy(alpha = 0.35f), CircleShape),
                )
            }
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(entry.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(vertical = 4.dp),
            ) {
                format?.let { Pill(it, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary) }
                newBadgeText(newLabelCount(entry))?.let { Pill(it, NewBadgeColor, com.mangamanhwa.app.ui.theme.contentOn(NewBadgeColor)) }
                if (item.withoutSource) {
                    Pill("SIN FUENTE", MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
                }
                CardFacts(item, PillSize.REGULAR, list = true)
            }
            Text(item.progressText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
            if (selected == null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        when {
                            item.withoutSource -> "Buscar dónde leer ›"
                            item.progress != null -> "Continuar ›"
                            else -> "Empezar ›"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(onClick = onContinue)
                            .padding(vertical = 6.dp, horizontal = 2.dp),
                    )
                    Spacer(Modifier.weight(1f))
                    StatusDropdown(item.status, order, onStatusChange)
                }
            }
        }
    }
}

@Composable
private fun StatusDropdown(status: ReadingStatus, order: List<ReadingStatus>, onChange: (ReadingStatus) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Surface(
            onClick = { expanded = true },
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            ) {
                Box(
                    Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(statusColor(status)),
                )
                Spacer(Modifier.width(8.dp))
                Text(status.label, style = MaterialTheme.typography.labelLarge, maxLines = 1, modifier = Modifier.weight(1f))
                Icon(Icons.Filled.ArrowDropDown, contentDescription = "Cambiar estado")
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            order.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.label, fontWeight = if (option == status) FontWeight.Bold else null) },
                    leadingIcon = {
                        Box(
                            Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(statusColor(option)),
                        )
                    },
                    onClick = {
                        expanded = false
                        if (option != status) onChange(option)
                    },
                )
            }
        }
    }
}

@Composable
private fun SelectionBar(
    count: Int,
    order: List<ReadingStatus>,
    onSelectAll: () -> Unit,
    onMove: (ReadingStatus) -> Unit,
    onDelete: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    /** M4 §14: añadir las marcadas a una colección manual. */
    onCollection: () -> Unit = {},
) {
    var moveMenu by remember { mutableStateOf(false) }
    Surface(
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
        shape = RoundedCornerShape(20.dp),
        modifier = modifier
            .fillMaxWidth()
            .padding(12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
        ) {
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "Terminar") }
            Text(
                if (count == 1) "1 seleccionada" else "$count seleccionadas",
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onSelectAll) { Text("Todas") }
            Box {
                TextButton(onClick = { moveMenu = true }, enabled = count > 0) { Text("Mover") }
                DropdownMenu(expanded = moveMenu, onDismissRequest = { moveMenu = false }) {
                    order.forEach { status ->
                        DropdownMenuItem(
                            text = { Text(status.label) },
                            onClick = {
                                moveMenu = false
                                onMove(status)
                            },
                        )
                    }
                }
            }
            IconButton(onClick = onCollection, enabled = count > 0, modifier = Modifier.testTag("selection-collection")) {
                Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = "Añadir a colección")
            }
            IconButton(onClick = onDelete, enabled = count > 0) {
                Icon(Icons.Outlined.Delete, contentDescription = "Quitar de la biblioteca")
            }
        }
    }
}

@Composable
internal fun Pill(text: String, background: Color, content: Color, size: PillSize = PillSize.REGULAR) {
    Surface(
        color = background,
        shape = RoundedCornerShape(size.corner),
        shadowElevation = if (size == PillSize.REGULAR) 2.dp else 1.dp,
        modifier = Modifier.testTag(PILL_TAG),
    ) {
        // Si no cabe (columnas estrechas o letra grande del sistema), la letra se reduce en vez de cortarse.
        androidx.compose.foundation.text.BasicText(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.Bold,
                color = content,
                fontSize = MaterialTheme.typography.labelSmall.fontSize * size.scale,
            ),
            maxLines = 1,
            softWrap = false,
            autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(
                minFontSize = 7.sp,
                maxFontSize = MaterialTheme.typography.labelSmall.fontSize * size.scale,
                stepSize = 0.5.sp,
            ),
            modifier = Modifier.padding(horizontal = size.horizontal, vertical = size.vertical),
        )
    }
}

/**
 * Tamaño de las etiquetas sobre la portada según el ancho de la tarjeta (etapa C.0 §5): con más columnas,
 * letra, márgenes y esquinas más pequeños, en proporción a la portada. Cada etiqueta ocupa solo lo que
 * necesita su texto (nunca el ancho de la portada).
 */
internal enum class PillSize(
    val scale: Float,
    val horizontal: androidx.compose.ui.unit.Dp,
    val vertical: androidx.compose.ui.unit.Dp,
    val corner: androidx.compose.ui.unit.Dp,
    /** Separación entre etiquetas y con el borde de la portada. */
    val gap: androidx.compose.ui.unit.Dp,
    val inset: androidx.compose.ui.unit.Dp,
) {
    REGULAR(1f, 6.dp, 2.dp, 6.dp, 4.dp, 6.dp),
    COMPACT(0.85f, 4.dp, 1.dp, 4.dp, 3.dp, 4.dp),
    TINY(0.75f, 3.dp, 1.dp, 3.dp, 2.dp, 3.dp),
    ;

    companion object {
        fun forColumns(columns: Int) = when {
            columns >= 4 -> TINY
            columns == 3 -> COMPACT
            else -> REGULAR
        }
    }
}

/** Texto de cada etiqueta: con 4 columnas, las largas se abrevian ("+12" en vez de "NUEVO · 12"). */
internal object PillText {
    fun new(count: Int, size: PillSize): String? = when {
        count <= 0 -> null
        size == PillSize.TINY && count > 1 -> "+$count"
        else -> newBadgeText(count)
    }

    /** El estado de publicación; con 4 columnas, «Entre temporadas» se abrevia (el nombre entero se lee en voz alta). */
    fun pub(pub: com.mangamanhwa.app.data.calendar.PubStatus, size: PillSize): String =
        if (size == PillSize.TINY && pub == com.mangamanhwa.app.data.calendar.PubStatus.SEASON_BREAK) "Entre temp." else pub.short
}

/** Etiquetas de formato, capítulos nuevos y "sin fuente" de una tarjeta de la cuadrícula. */
@Composable
private fun CardPills(format: String?, newCount: Int, withoutSource: Boolean, size: PillSize) {
    format?.let { Pill(it, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary, size) }
    PillText.new(newCount, size)?.let { Pill(it, NewBadgeColor, com.mangamanhwa.app.ui.theme.contentOn(NewBadgeColor), size) }
    if (withoutSource) {
        val background = MaterialTheme.colorScheme.errorContainer
        val content = MaterialTheme.colorScheme.onErrorContainer
        // Con 4 columnas no caben tres etiquetas de texto en la portada: "Sin fuente" pasa a icono.
        if (size == PillSize.TINY) IconPill(Icons.Filled.LinkOff, "Sin fuente", background, content) else Pill("SIN FUENTE", background, content, size)
    }
}

@Composable
private fun IconPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    background: Color,
    content: Color,
    size: PillSize = PillSize.TINY,
) {
    Surface(color = background, shape = RoundedCornerShape(size.corner), shadowElevation = 1.dp, modifier = Modifier.testTag(PILL_TAG)) {
        // Del alto de la letra de las demás etiquetas, para que crezca igual con la letra grande del sistema.
        val side = with(androidx.compose.ui.platform.LocalDensity.current) { (MaterialTheme.typography.labelSmall.lineHeight * size.scale).toDp() }
        Icon(icon, contentDescription = description, tint = content, modifier = Modifier.padding(horizontal = size.horizontal, vertical = size.vertical).size(side))
    }
}

/**
 * M3 §10: capítulos por leer (solo si se sabe y hay alguno: desconocido no es 0) y si hay capítulos
 * descargados para leer sin conexión. En la cuadrícula, la descarga es un icono; en la lista, texto.
 */
@Composable
private fun CardFacts(item: LibraryItem, size: PillSize, list: Boolean = false) {
    val background = MaterialTheme.colorScheme.inverseSurface
    val content = MaterialTheme.colorScheme.inverseOnSurface
    // M4 §10–11: el estado de publicación original (el mismo dato que el filtro «Estado de publicación»).
    PubPill(item.pub, size)
    // M3 §15: la valoración propia (la principal); sin valorar no se pone nada (no es un 0).
    item.score?.let { score ->
        Box(Modifier.testTag(CARD_RATING_TAG)) {
            Pill("★ ${com.mangamanhwa.app.data.ratings.formatScore(score)}", MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary, size)
        }
    }
    item.pendingCount.text?.let { text ->
        val spoken = if (item.pendingCount.kind == CountKind.ESTIMATED) "Unos ${item.pending} capítulos por leer (estimado por la numeración)" else "${item.pending} capítulos por leer"
        Box(Modifier.testTag(CARD_PENDING_TAG).semantics { contentDescription = spoken }) { Pill(text, background, content, size) }
    }
    val offline = item.offlineChapters
    if (offline > 0) {
        val text = if (offline == 1) "1 capítulo descargado" else "$offline capítulos descargados"
        if (list) {
            Box(Modifier.testTag(CARD_OFFLINE_TAG)) { Pill(if (offline == 1) "1 descargado" else "$offline descargados", background, content, size) }
        } else {
            Box(Modifier.testTag(CARD_OFFLINE_TAG)) { IconPill(Icons.Filled.DownloadForOffline, text, background, content, size) }
        }
    }
}

/**
 * M4 §4–5: la portada de una tarjeta de la Biblioteca. Detrás, la imagen genérica de Shiori (se ve si la obra no
 * tiene ninguna portada válida o mientras carga). Si la imagen falla, se avisa una vez ([onError]) para que
 * Shiori compruebe si de verdad no sirve y busque otra: nunca se reintenta en bucle.
 */
@Composable
internal fun LibraryCover(workId: String, url: String?, title: String, onError: (String, String, Throwable?) -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Icon(
            Icons.AutoMirrored.Outlined.MenuBook,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
            modifier = Modifier.fillMaxSize(0.38f).testTag(COVER_PLACEHOLDER_TAG),
        )
        if (url != null) {
            AsyncImage(
                model = url,
                contentDescription = title,
                contentScale = ContentScale.Crop,
                onError = { state -> onError(workId, url, state.result.throwable) },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

internal const val COVER_PLACEHOLDER_TAG = "cover-placeholder"

/**
 * M4 §10–11: etiqueta del estado de publicación de la obra. Siempre con texto (el color solo acompaña), con
 * los colores del tema y el mismo nombre que el filtro. «Desconocido» también se ve: no saberlo no es lo
 * mismo que estar en emisión.
 */
@Composable
internal fun PubPill(pub: com.mangamanhwa.app.data.calendar.PubStatus, size: PillSize) {
    val (bg, fg) = pubColors(pub)
    Box(Modifier.testTag(CARD_PUB_TAG).semantics { contentDescription = "Publicación: ${pub.label}" }) {
        Pill(PillText.pub(pub, size), bg, fg, size)
    }
}

@Composable
internal fun pubColors(pub: com.mangamanhwa.app.data.calendar.PubStatus): Pair<Color, Color> {
    val c = MaterialTheme.colorScheme
    return when (pub) {
        com.mangamanhwa.app.data.calendar.PubStatus.ONGOING -> c.tertiaryContainer to c.onTertiaryContainer
        com.mangamanhwa.app.data.calendar.PubStatus.FINISHED -> c.secondaryContainer to c.onSecondaryContainer
        com.mangamanhwa.app.data.calendar.PubStatus.UPCOMING -> c.primaryContainer to c.onPrimaryContainer
        com.mangamanhwa.app.data.calendar.PubStatus.CANCELLED -> c.errorContainer to c.onErrorContainer
        com.mangamanhwa.app.data.calendar.PubStatus.HIATUS, com.mangamanhwa.app.data.calendar.PubStatus.SEASON_BREAK ->
            c.surfaceContainerHighest to c.onSurface
        com.mangamanhwa.app.data.calendar.PubStatus.DISPUTED, com.mangamanhwa.app.data.calendar.PubStatus.UNKNOWN ->
            c.surfaceContainerHighest to c.onSurfaceVariant
    }
}

/** Para las pruebas de las etiquetas. */
internal const val PILL_TAG = "card-pill"
internal const val CARD_PUB_TAG = "card-pub"

/** Proporción de las portadas (ancho / alto). */
private const val COVER_RATIO = 0.7f

/**
 * Alto de las portadas de la biblioteca con [columns] columnas en un ancho [width] (con los márgenes de
 * 12 dp de la cuadrícula), redondeado hacia abajo a dp enteros: igual para todas las tarjetas.
 */
internal fun libraryCoverHeight(width: androidx.compose.ui.unit.Dp, columns: Int): androidx.compose.ui.unit.Dp {
    val cell = (width.value - 24f - 12f * (columns - 1)) / columns
    return kotlin.math.floor(cell / COVER_RATIO).coerceAtLeast(40f).dp
}

/** Líneas que ocupa siempre el título en las tarjetas (aunque sea corto). */
private const val TITLE_LINES = 2

/** Para las pruebas de alineación de las tarjetas. */
internal const val CARD_ACTION_TAG = "card-action"
internal const val CARD_PENDING_TAG = "card-pending"
internal const val LIBRARY_GRID_TAG = "library-grid"
internal const val CARD_OFFLINE_TAG = "card-offline"
internal const val CARD_RATING_TAG = "card-rating"
internal const val CARD_STATUS_TAG = "card-status"

/** Barra de la búsqueda de capítulos nuevos: cuántas obras lleva, cuántas fallaron y Cancelar. */
@Composable
internal fun UpdateBanner(progress: com.mangamanhwa.app.data.UpdateProgress, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    androidx.compose.material3.Surface(
        tonalElevation = 6.dp,
        shadowElevation = 6.dp,
        shape = MaterialTheme.shapes.large,
        modifier = modifier.padding(12.dp).fillMaxWidth().testTag(UPDATE_BANNER_TAG),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Buscando capítulos nuevos", style = MaterialTheme.typography.titleSmall)
                    Text(
                        buildString {
                            append("${progress.done} de ${progress.total} obras")
                            if (progress.found > 0) append(" · ${progress.found} con novedades")
                            if (progress.failed > 0) append(" · ${progress.failed} sin respuesta")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = onCancel) { Text("Cancelar") }
            }
            androidx.compose.material3.LinearProgressIndicator(
                progress = { if (progress.total > 0) progress.done.toFloat() / progress.total else 0f },
                modifier = Modifier.fillMaxWidth().padding(end = 8.dp),
            )
        }
    }
}

/** Resumen de la última búsqueda (se va solo a los pocos segundos o al tocarlo). */
@Composable
private fun UpdateMessage(text: String, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    androidx.compose.material3.Surface(
        color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        shape = MaterialTheme.shapes.medium,
        modifier = modifier.padding(12.dp).fillMaxWidth().clickable(onClick = onDismiss),
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp))
    }
}

internal const val UPDATE_BANNER_TAG = "update-banner"

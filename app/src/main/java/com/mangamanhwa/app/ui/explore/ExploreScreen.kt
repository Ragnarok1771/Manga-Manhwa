package com.mangamanhwa.app.ui.explore

import androidx.compose.material3.FilterChipDefaults
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mangamanhwa.app.data.ComicKind
import com.mangamanhwa.app.data.PublicationStatus
import com.mangamanhwa.app.data.SortOrder
import com.mangamanhwa.app.data.extensions.ExtIds
import com.mangamanhwa.app.data.kindOf
import com.mangamanhwa.app.ui.components.LoadingBox
import com.mangamanhwa.app.ui.components.MangaCoverCard
import com.mangamanhwa.app.ui.components.MessageBox

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExploreScreen(
    viewModel: ExploreViewModel,
    onOpenManga: (String) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val metas by viewModel.extMeta.known.collectAsStateWithLifecycle()
    // Tipo, géneros, estado y +18 también valen para las obras de extensiones, con lo que se sabe de cada una.
    val genreNames = remember(state.genres, state.selectedGenres) {
        state.genres.filter { it.id in state.selectedGenres }.map { it.name }
    }
    val items = remember(state.items, metas, state.kind, genreNames, state.status, state.adultNow) {
        state.items.filter { m ->
            LocalFilters.keep(m, metas[m.id], state.kind, genreNames, state.status, state.adultNow)
        }
    }
    // Cada búsqueda o filtro nuevo empieza desde arriba.
    val gridState = remember(state.source, state.query, state.kind, state.order, state.status, state.selectedGenres, state.filtersApplied) {
        LazyGridState()
    }

    // Carga más resultados al acercarse al final de la lista.
    val nearEnd by remember(gridState) {
        derivedStateOf {
            val last = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= gridState.layoutInfo.totalItemsCount - 9
        }
    }
    LaunchedEffect(nearEnd, state.items.size) { if (nearEnd) viewModel.loadMore() }
    var showFilters by remember { mutableStateOf(false) }
    val filters = state.extFilters
    if (showFilters && filters != null && state.isExtSource) {
        SourceFiltersSheet(
            filters = filters,
            onEdited = viewModel::onFiltersEdited,
            onReset = viewModel::resetFilters,
            onApply = {
                showFilters = false
                viewModel.applyFilters()
            },
            onDismiss = { showFilters = false },
        )
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp),
        ) {
            OutlinedTextField(
                value = state.query,
                onValueChange = viewModel::onQueryChange,
                placeholder = { Text("Buscar…", maxLines = 1) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (state.query.isNotEmpty()) {
                        IconButton(onClick = { viewModel.onQueryChange("") }) {
                            Icon(Icons.Default.Close, contentDescription = "Borrar")
                        }
                    }
                },
                singleLine = true,
                shape = MaterialTheme.shapes.extraLarge,
                modifier = Modifier.weight(1f),
            )
        }

        // Filtros como desplegables: tipo, estado, géneros y orden.
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // "+18": solo si se confirmó la edad en Ajustes; apagado al instalar y luego se recuerda.
            if (state.adult) item {
                FilterChip(
                    selected = state.showAdult,
                    onClick = viewModel::toggleAdult,
                    label = { Text("+18", fontWeight = FontWeight.Bold) },
                    colors = FilterChipDefaults.filterChipColors(
                        labelColor = MaterialTheme.colorScheme.primary,
                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = state.showAdult,
                        borderColor = MaterialTheme.colorScheme.primary,
                    ),
                )
            }
            if (state.sources.isNotEmpty()) {
                item {
                    val options = buildList {
                        add(SOURCE_ALL to "Todas las fuentes")
                        add(SOURCE_MANGADEX to "MangaDex")
                        state.sources.forEach { add(it.id to it.name) }
                    }
                    DropdownFilter(
                        label = state.sourceLabel,
                        active = state.source != SOURCE_ALL,
                        options = options,
                        optionLabel = { it.second },
                        isSelected = { it.first == state.source },
                        onSelect = { viewModel.onSourceChange(it.first) },
                    )
                }
            }
            if (state.showsMangaDexFilters) item {
                DropdownFilter(
                    label = state.kind.label,
                    active = state.kind != ComicKind.ALL,
                    options = ComicKind.entries,
                    optionLabel = { it.label },
                    isSelected = { it == state.kind },
                    onSelect = viewModel::onKindChange,
                )
            }
            if (state.showsMangaDexFilters) item {
                DropdownFilter(
                    label = state.status.label,
                    active = state.status != PublicationStatus.ANY,
                    options = PublicationStatus.entries,
                    optionLabel = { it.label },
                    isSelected = { it == state.status },
                    onSelect = viewModel::onStatusChange,
                )
            }
            if (state.showsMangaDexFilters) item {
                GenreDropdown(
                    genres = state.visibleGenres,
                    selected = state.selectedGenres,
                    onToggle = viewModel::toggleGenre,
                    onClear = viewModel::clearGenres,
                )
            }
            if (state.isExtSource) item {
                val active = state.extFilters?.takeIf { state.filtersApplied }?.activeCount() ?: 0
                FilterChip(
                    selected = state.filtersApplied,
                    onClick = { showFilters = true },
                    label = { Text(if (active > 0) "Géneros y filtros ($active)" else "Géneros y filtros") },
                    leadingIcon = { Icon(Icons.Default.FilterList, contentDescription = null) },
                )
            }
            item {
                DropdownFilter(
                    label = if (state.query.isBlank() && !(state.isExtSource && state.filtersApplied)) state.order.label else "Según filtros",
                    active = false,
                    enabled = state.query.isBlank() && !(state.isExtSource && state.filtersApplied),
                    options = if (state.isExtSource) listOf(SortOrder.POPULAR, SortOrder.LATEST) else SortOrder.entries,
                    optionLabel = { it.label },
                    isSelected = { it == state.order },
                    onSelect = viewModel::onOrderChange,
                )
            }
        }

        // Lo que no se puede filtrar en las extensiones se dice (no se quitan sin avisar).
        val localNote = if (state.source == SOURCE_ALL) {
            LocalFilters.note(state.sources.isNotEmpty(), state.kind, state.selectedGenres.isNotEmpty(), state.status)
        } else {
            null
        }
        if (localNote != null) {
            Text(
                localNote,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
            )
        }
        if (state.searchingMore) {
            // Buscando en todas las fuentes: lo encontrado ya se ve y el resto va llegando.
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                Text(
                    "Buscando en más fuentes… ${state.searchDone} de ${state.searchTotal}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                LinearProgressIndicator(
                    progress = { state.searchDone.toFloat() / state.searchTotal },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        when {
            state.loading -> LoadingBox()
            state.error != null -> MessageBox(state.error!!, actionLabel = "Reintentar", onAction = viewModel::retry)
            items.isEmpty() -> MessageBox(
                if (state.isExtSource) "No se encontraron resultados en ${state.sourceLabel}." else "No se encontraron resultados en español.",
            )
            else -> LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Adaptive(minSize = 110.dp),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(items, key = { it.id }) { manga ->
                    val isExt = ExtIds.isExt(manga.id)
                    val meta = metas[manga.id]
                    // Cada obra de extensión que se ve se comprueba (país y géneros); al salir de la pantalla se deja.
                    if (isExt && meta == null) LaunchedEffect(manga.id) { viewModel.extMeta.check(manga) }
                    MangaCoverCard(
                        title = manga.title,
                        coverUrl = manga.coverUrl,
                        badge = manga.kind ?: kindOf(meta?.originalLanguage),
                        caption = listOfNotNull(
                            state.readable[manga.id]?.let { r -> if (r.isIncomplete) "${r.label} · incompleta" else r.label },
                            state.captions[manga.id],
                        ).joinToString(" · ").ifEmpty { null },
                        onClick = { onOpenManga(manga.id) },
                    )
                }
                if (state.loadingMore) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                }
            }
        }
    }

}

/** Botón con flecha que abre una lista para elegir una opción. */
@Composable
private fun <T> DropdownFilter(
    label: String,
    active: Boolean,
    options: List<T>,
    optionLabel: (T) -> String,
    isSelected: (T) -> Boolean,
    onSelect: (T) -> Unit,
    enabled: Boolean = true,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            selected = active,
            enabled = enabled,
            onClick = { open = true },
            label = { Text(label) },
            trailingIcon = { Icon(Icons.Default.ArrowDropDown, contentDescription = null) },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(optionLabel(option), fontWeight = if (isSelected(option)) FontWeight.Bold else null) },
                    leadingIcon = { if (isSelected(option)) Icon(Icons.Default.Check, contentDescription = null) },
                    onClick = {
                        open = false
                        onSelect(option)
                    },
                )
            }
        }
    }
}

/** Desplegable de géneros: se pueden marcar varios a la vez. */
@Composable
private fun GenreDropdown(
    genres: List<com.mangamanhwa.app.data.Genre>,
    selected: Set<String>,
    onToggle: (String) -> Unit,
    onClear: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            selected = selected.isNotEmpty(),
            onClick = { open = true },
            label = { Text(if (selected.isEmpty()) "Géneros" else "Géneros (${selected.size})") },
            trailingIcon = { Icon(Icons.Default.ArrowDropDown, contentDescription = null) },
        )
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            modifier = Modifier.heightIn(max = 420.dp),
        ) {
            if (genres.isEmpty()) {
                DropdownMenuItem(text = { Text("Cargando géneros…") }, onClick = {}, enabled = false)
            }
            if (selected.isNotEmpty()) {
                DropdownMenuItem(
                    text = { Text("Quitar todos", color = MaterialTheme.colorScheme.primary) },
                    onClick = onClear,
                )
            }
            genres.forEach { genre ->
                DropdownMenuItem(
                    text = { Text(genre.name) },
                    leadingIcon = { Checkbox(checked = genre.id in selected, onCheckedChange = null) },
                    // El menú sigue abierto para poder marcar varios.
                    onClick = { onToggle(genre.id) },
                )
            }
        }
    }
}

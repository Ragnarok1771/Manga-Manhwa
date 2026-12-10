package com.mangamanhwa.app.ui.explore

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton

import androidx.compose.material3.FilterChipDefaults
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.FilterAlt
import androidx.compose.material3.Surface
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.AssistChip
import androidx.compose.foundation.layout.widthIn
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
    val chapterStatus by viewModel.extMeta.chapterStatus.collectAsStateWithLifecycle()
    val failedChecks by viewModel.extMeta.failed.collectAsStateWithLifecycle()
    val foundCovers by viewModel.extMeta.covers.collectAsStateWithLifecycle()
    val coverLookup by viewModel.extMeta.coverLookup.collectAsStateWithLifecycle()
    val manualFormats by viewModel.formats.manual.collectAsStateWithLifecycle()
    val savedFormats by viewModel.formats.saved.collectAsStateWithLifecycle()
    val malMetas by viewModel.malMeta.known.collectAsStateWithLifecycle()
    // Tipo, géneros, estado y +18 también valen para las obras de extensiones, con lo que se sabe de cada una.
    val genreNames = remember(state.genres, state.selectedGenres) {
        state.genres.filter { it.id in state.selectedGenres }.map { it.name }
    }
    // Lo que muestra cada tarjeta (igual para todas las fuentes): formato, capítulos, portada y fuentes.
    val cards = remember(state.items, metas, manualFormats, savedFormats, state.readable, state.brokenCovers, foundCovers, coverLookup) {
        state.items.associate { m ->
            val meta = metas[m.id]
            // Una tarjeta puede juntar varias fuentes de la misma obra: vale la corrección hecha en cualquiera.
            val ids = listOf(m.id) + com.mangamanhwa.app.data.works.ResultGroups.othersOf(m.id).map { it.manga.id }
            val format = com.mangamanhwa.app.data.FormatStore.resolveAny(ids, LocalFilters.autoFormat(m, meta), manualFormats, savedFormats)
            val chapters = if (ExtIds.isExt(m.id)) meta?.chapters?.takeIf { it >= 0 } else state.readable[m.id]?.chapters
            val cover = LocalFilters.cardCover(m, meta, foundCovers[m.id], broken = m.id in state.brokenCovers, lookup = coverLookup[m.id])
            m.id to CardInfo(format, chapters, cover.url, coverMissing = cover.missing, coverPending = cover.pending)
        }
    }
    val items = remember(state.items, cards, metas, malMetas, state.kind, genreNames, state.status, state.adultNow, state.onlyAdult, state.strict, state.quality) {
        state.items.filter { m ->
            val card = cards.getValue(m.id)
            LocalFilters.keep(
                m, metas[m.id], state.kind, genreNames, state.status, state.adultNow,
                format = card.format, strict = state.strict, quality = state.quality,
                chapters = card.chapters, coverMissing = card.coverMissing, onlyAdult = state.onlyAdult,
                malAdult = m.malId?.takeIf { !ExtIds.isExt(m.id) }?.let { malMetas[it] }?.let(com.mangamanhwa.app.data.mal.MalAdult::isAdult),
            )
        }
    }
    // Fuentes que parecen solo de cómics occidentales o novelas: se pregunta (nunca se marcan solas).
    val formatHints = remember(state.items, cards, state.sources, state.sourceTiers, state.formatHintsDismissed) {
        FormatHints.suggest(state.items, { cards.getValue(it.id).format }, state.sources, state.sourceTiers, state.formatHintsDismissed)
    }
    // Cada búsqueda o filtro nuevo empieza desde arriba.
    // (La posición la guarda el ViewModel: al volver de una ficha se sigue en el mismo sitio.)
    val gridState = viewModel.gridFor(
        listOf(state.source, state.query, state.kind, state.order, state.status, state.selectedGenres, state.filtersApplied),
    )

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
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // "+18": solo si se confirmó la edad en Ajustes; apagado al instalar y luego se recuerda.
            if (state.adult) item {
                AdultFilterSelector(state.adultFilter, onSelect = viewModel::setAdultFilter)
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
        if (state.source == SOURCE_ALL) {
            SearchModeRow(state, onMode = viewModel::setSearchMode, onExhaustive = viewModel::searchExhaustive, onExplain = viewModel::explainSources)
            state.breakdown?.let { b ->
                AlertDialog(
                    onDismissRequest = viewModel::dismissExplain,
                    title = { Text("Fuentes de la búsqueda") },
                    text = {
                        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                "Ahora: ${state.mode.label.lowercase()} con ${state.targetTotal} fuentes; la exhaustiva usaría ${state.exhaustiveTotal}.",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            b.lines().forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                        }
                    },
                    confirmButton = { TextButton(onClick = viewModel::dismissExplain) { Text("Cerrar") } },
                )
            }
        }
        if (state.source == SOURCE_ALL && state.count.total > 0) {
            // Lo encontrado ya se ve y el resto va llegando; cuántas fuentes respondieron y cómo.
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                // Buscando: cada fuente una vez (las de extensiones más MangaDex). Sin búsqueda se cuentan las
                // consultas (cada página pedida a una fuente).
                val head = if (state.query.isNotBlank()) {
                    "${state.count.total} fuentes (${state.count.total - 1} de extensiones + MangaDex)"
                } else {
                    "${state.count.total} consultas"
                }
                Text(
                    (if (state.searchingMore) "Buscando en " else "") + head + ": " + state.count.describe(),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!state.searchingMore && state.count.timedOut + state.count.failed > 0) {
                    Text(
                        "Que una fuente no responda o falle no significa que no tenga la obra.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (state.searchingMore) {
                    Spacer(Modifier.height(4.dp))
                    LinearProgressIndicator(
                        progress = { state.count.finished.toFloat() / state.count.total },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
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
                if (formatHints.isNotEmpty()) item(key = "format-hints", span = { GridItemSpan(maxLineSpan) }) {
                    FormatHintCard(
                        formatHints,
                        onIncompatible = { viewModel.markSources(formatHints.map { it.id }, com.mangamanhwa.app.data.SourceTier.INCOMPATIBLE) },
                        onMixed = { viewModel.markSources(formatHints.map { it.id }, com.mangamanhwa.app.data.SourceTier.MIXED) },
                        onDismiss = { viewModel.dismissFormatHints(formatHints.map { it.id }) },
                    )
                }
                items(items, key = { it.id }) { manga ->
                    val isExt = ExtIds.isExt(manga.id)
                    val meta = metas[manga.id]
                    val card = cards.getValue(manga.id)
                    if (isExt && card.cover == null && card.coverPending) {
                        // Sin portada en el listado: se pide la ficha si la tarjeta se queda a la vista un momento.
                        LaunchedEffect(manga.id) {
                            kotlinx.coroutines.delay(COVER_LOOKUP_DELAY_MS)
                            viewModel.extMeta.cover(manga)
                        }
                    }
                    if (isExt) {
                        // Cada obra de extensión que se ve se comprueba (país, formato, +18); al salir de la pantalla se deja.
                        if (meta == null || !meta.mdChecked) LaunchedEffect(manga.id) { viewModel.extMeta.check(manga) }
                        // Los capítulos, solo si la tarjeta se queda a la vista un momento (no al pasar rápido).
                        // Tras un error o sin respuesta no se repite sola en esta sesión (se ve en la ficha).
                        // (Mientras se consulta, el efecto sigue vivo: quitarlo cancelaría la consulta.)
                        val probe = chapterStatus[manga.id]
                        if (card.chapters == null && (probe == null || probe == com.mangamanhwa.app.data.extensions.ChapterProbe.CHECKING)) {
                            LaunchedEffect(manga.id) {
                                kotlinx.coroutines.delay(CHAPTER_CHECK_DELAY_MS)
                                viewModel.extMeta.checkChapters(manga)
                            }
                        }
                    }
                    MangaCoverCard(
                        title = manga.title,
                        coverUrl = card.cover,
                        badge = card.format.label,
                        caption = listOfNotNull(
                            chaptersLabel(card.chapters, state.readable[manga.id], chapterStatus[manga.id]),
                            state.captions[manga.id] ?: if (!isExt) "MangaDex" else null,
                            state.groupNotes[manga.id],
                        ).joinToString(" · "),
                        onCoverError = { viewModel.onCoverError(manga.id) },
                        obscured = LocalFilters.coverPending(manga, meta, state.adultNow, manga.id in failedChecks),
                        coverLoading = card.cover == null && card.coverPending,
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

/** Propone marcar fuentes como de formato incompatible o mixtas (decide el usuario). */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun FormatHintCard(
    sources: List<com.mangamanhwa.app.data.extensions.SourceInfo>,
    onIncompatible: () -> Unit,
    onMixed: () -> Unit,
    onDismiss: () -> Unit,
) {
    androidx.compose.material3.OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(
                (if (sources.size == 1) "Esta fuente parece" else "Estas fuentes parecen") +
                    " publicar solo cómics occidentales o novelas: " + sources.joinToString(", ") { it.name } + ".",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                "Si lo marcas, no se consultarán al buscar (puedes cambiarlo en Ajustes → Fuentes de búsqueda). " +
                    "Si mezclan formatos, sus obras se filtran una a una.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onIncompatible) { Text("Formato incompatible") }
                TextButton(onClick = onMixed) { Text("Son mixtas") }
                TextButton(onClick = onDismiss) { Text("Ahora no") }
            }
        }
    }
}

/** Lo que se muestra en cada tarjeta de Explorar, igual para todas las fuentes. */
private data class CardInfo(
    val format: com.mangamanhwa.app.data.WorkFormat,
    /** null = sin comprobar (o la consulta falló: nunca se muestra 0 por un error). */
    val chapters: Int?,
    val cover: String?,
    val coverMissing: Boolean,
    /** Aún se está buscando su portada (no cuenta como "sin portada" para los filtros de calidad). */
    val coverPending: Boolean = false,
)

/** Capítulos que informa el proveedor (las de MangaDex, ya comprobados como legibles en español). */
private fun chaptersLabel(
    chapters: Int?,
    readable: com.mangamanhwa.app.data.Readability?,
    probe: com.mangamanhwa.app.data.extensions.ChapterProbe?,
): String = when {
    readable != null -> if (readable.isIncomplete) "${readable.label} · incompleta" else readable.label
    chapters == null -> probe?.label ?: "Sin comprobar"
    chapters == 1 -> "1 cap."
    else -> "$chapters caps."
}

private const val CHAPTER_CHECK_DELAY_MS = 1_200L
private const val COVER_LOOKUP_DELAY_MS = 600L

/** Modalidad de búsqueda (rápida o ampliada) y, al buscar, la opción de ampliarla a todas las fuentes. */
@Composable
private fun SearchModeRow(
    state: ExploreState,
    onMode: (com.mangamanhwa.app.data.SearchMode) -> Unit,
    onExhaustive: () -> Unit,
    onExplain: () -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        com.mangamanhwa.app.data.SearchMode.SAVED.forEach { mode ->
            item {
                FilterChip(
                    selected = state.mode == mode,
                    onClick = { onMode(mode) },
                    label = { Text(mode.label) },
                )
            }
        }
        if (state.mode == com.mangamanhwa.app.data.SearchMode.EXHAUSTIVE) item {
            FilterChip(selected = true, onClick = {}, label = { Text("Exhaustiva (${state.exhaustiveTotal} fuentes)") })
        } else if (state.canSearchExhaustive) item {
            AssistChip(
                onClick = onExhaustive,
                label = { Text("Buscar en todas (${state.exhaustiveTotal})") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            )
        }
        // Por qué esas fuentes y no todas las extensiones instaladas.
        item {
            TextButton(onClick = onExplain) { Text("¿Qué fuentes?") }
        }
        if (!state.tiersConfigured) item {
            Text(
                "Sin proveedores principales: se usan los que mejor responden (Ajustes → Fuentes de búsqueda).",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.widthIn(max = 260.dp),
            )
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

/** Colores del selector +18: rojo (Excluir), verde (Todos) y amarillo (Solo +18), con texto e icono. */
internal fun adultFilterColors(filter: com.mangamanhwa.app.data.AdultFilter): Pair<androidx.compose.ui.graphics.Color, androidx.compose.ui.graphics.Color> =
    when (filter) {
        com.mangamanhwa.app.data.AdultFilter.EXCLUDE -> androidx.compose.ui.graphics.Color(0xFFC62828) to androidx.compose.ui.graphics.Color.White
        com.mangamanhwa.app.data.AdultFilter.ALL -> androidx.compose.ui.graphics.Color(0xFF2E7D32) to androidx.compose.ui.graphics.Color.White
        com.mangamanhwa.app.data.AdultFilter.ONLY -> androidx.compose.ui.graphics.Color(0xFFF9A825) to androidx.compose.ui.graphics.Color(0xFF1F1B16)
    }

internal fun adultFilterIcon(filter: com.mangamanhwa.app.data.AdultFilter): androidx.compose.ui.graphics.vector.ImageVector =
    when (filter) {
        com.mangamanhwa.app.data.AdultFilter.EXCLUDE -> androidx.compose.material.icons.Icons.Default.Block
        com.mangamanhwa.app.data.AdultFilter.ALL -> androidx.compose.material.icons.Icons.Default.DoneAll
        com.mangamanhwa.app.data.AdultFilter.ONLY -> androidx.compose.material.icons.Icons.Default.FilterAlt
    }

/**
 * Selector +18 de tres modos (etapa C.0 §4): se ve el modo actual con su color, icono y texto, y al
 * tocarlo se elige otro. No es un género: decide qué obras se ven según su clasificación de edad.
 */
@Composable
internal fun AdultFilterSelector(current: com.mangamanhwa.app.data.AdultFilter, onSelect: (com.mangamanhwa.app.data.AdultFilter) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val (background, content) = adultFilterColors(current)
    // Ocupa lo mismo que un FilterChip (32 dp visibles dentro de 48 dp táctiles, centrados): así queda a
    // la misma altura que los demás filtros de la fila (auditoría v1.0.62 §11).
    Box(Modifier.minimumInteractiveComponentSize(), contentAlignment = Alignment.Center) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = background,
            contentColor = content,
            modifier = Modifier
                .height(32.dp)
                .testTag(ADULT_SELECTOR_TAG)
                .clip(RoundedCornerShape(8.dp))
                .clickable { open = true }
                // El nombre completo y lo que hace quedan para la accesibilidad y el desplegable.
                .semantics { contentDescription = "Filtro +18: ${current.label}. ${current.description} Toca para cambiarlo." },
        ) {
            // Compacto (auditoría v1.0.74 §6): solo el icono del modo y «+18»; el color dice el modo.
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 8.dp, end = 2.dp)) {
                Icon(adultFilterIcon(current), contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("+18", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, modifier = Modifier.clearAndSetSemantics {})
                Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(18.dp))
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            com.mangamanhwa.app.data.AdultFilter.entries.forEach { option ->
                val (color, onColor) = adultFilterColors(option)
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(option.label, fontWeight = if (option == current) FontWeight.Bold else FontWeight.Normal)
                            Text(option.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    leadingIcon = {
                        Surface(shape = CircleShape, color = color, contentColor = onColor, modifier = Modifier.size(28.dp)) {
                            Box(contentAlignment = Alignment.Center) { Icon(adultFilterIcon(option), contentDescription = null, modifier = Modifier.size(16.dp)) }
                        }
                    },
                    onClick = { open = false; if (option != current) onSelect(option) },
                    modifier = Modifier.testTag("$ADULT_SELECTOR_TAG-${option.name}"),
                )
            }
        }
    }
}

internal const val ADULT_SELECTOR_TAG = "adult-selector"

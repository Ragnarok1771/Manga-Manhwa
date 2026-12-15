package com.mangamanhwa.app.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mangamanhwa.app.data.calendar.PubStatus

/*
 * M3 §8: los filtros que no caben en las dos filas de siempre (géneros, publicación, capítulos pendientes,
 * descargas) van en "Más filtros". Los que están puestos se ven siempre debajo, cada uno con su X, y
 * "Quitar filtros" los quita todos de una vez (la búsqueda y el orden se quedan).
 */

/** "Más filtros (N)", "Quitar filtros" y los filtros puestos, cada uno con su X. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MoreFiltersRow(
    filters: LibraryFilters,
    onOpen: () -> Unit,
    onClear: () -> Unit,
    onGenre: (String, Boolean) -> Unit,
    onPub: (PubStatus?) -> Unit,
    onPending: (PendingFilter) -> Unit,
    onDownloads: (DownloadFilter) -> Unit,
    onRating: (RatingFilter) -> Unit = {},
) {
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = onOpen, modifier = Modifier.testTag(MORE_FILTERS_TAG)) {
                Icon(Icons.Filled.FilterList, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (filters.extraCount > 0) "Más filtros (${filters.extraCount})" else "Más filtros")
            }
            Spacer(Modifier.weight(1f))
            if (filters.anyFilter) {
                TextButton(onClick = onClear, modifier = Modifier.testTag(CLEAR_FILTERS_TAG)) { Text("Quitar filtros") }
            }
        }
        val chips = buildList {
            filters.pub?.let { add("Publicación: ${it.label}" to { onPub(null) }) }
            if (filters.pending != PendingFilter.ANY) add(filters.pending.chip to { onPending(PendingFilter.ANY) })
            if (filters.downloads != DownloadFilter.ANY) add(filters.downloads.chip to { onDownloads(DownloadFilter.ANY) })
            if (filters.rating != RatingFilter.ANY) add(filters.rating.chip to { onRating(RatingFilter.ANY) })
            filters.genres.sorted().forEach { genre -> add(genre to { onGenre(genre, false) }) }
        }
        if (chips.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().testTag(ACTIVE_FILTERS_TAG)) {
                chips.forEach { (label, remove) ->
                    InputChip(
                        selected = true,
                        onClick = remove,
                        label = { Text(label) },
                        trailingIcon = { Icon(Icons.Filled.Close, contentDescription = "Quitar $label", modifier = Modifier.size(18.dp)) },
                    )
                }
            }
        }
    }
}

/** Hoja con los demás filtros, con cuántas obras de la Biblioteca tienen cada opción. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun MoreFiltersSheet(
    filters: LibraryFilters,
    counts: LibraryCounts,
    resultCount: Int,
    onGenre: (String, Boolean) -> Unit,
    onPub: (PubStatus?) -> Unit,
    onPending: (PendingFilter) -> Unit,
    onDownloads: (DownloadFilter) -> Unit,
    onRating: (RatingFilter) -> Unit = {},
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .testTag(MORE_FILTERS_SHEET_TAG),
        ) {
            Text("Más filtros", style = MaterialTheme.typography.titleLarge)
            Text(
                "Solo con lo guardado en el teléfono: no se busca nada en internet.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Section("Estado de publicación")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Choice("Cualquiera", filters.pub == null) { onPub(null) }
                PubStatus.entries.filter { (counts.byPub[it] ?: 0) > 0 || it == filters.pub }.forEach { status ->
                    Choice("${status.label} (${counts.byPub[status] ?: 0})", filters.pub == status) { onPub(status) }
                }
            }

            Section("Capítulos pendientes")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PendingFilter.entries.forEach { option ->
                    val label = if (option == PendingFilter.ANY) option.label else "${option.label} (${counts.byPending[option] ?: 0})"
                    Choice(label, filters.pending == option) { onPending(option) }
                }
            }
            Text(
                "Según la numeración de su fuente: del siguiente al tuyo hasta el último que se conoce.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Section("Tu valoración")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RatingFilter.entries.forEach { option ->
                    val label = if (option == RatingFilter.ANY) option.label else "${option.label} (${counts.byRating[option] ?: 0})"
                    Choice(label, filters.rating == option) { onRating(option) }
                }
            }
            Text(
                "Con la valoración principal de cada obra en Shiori (no la de MyAnimeList). «Sin valorar» no cuenta como nota baja.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Section("Descargas")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DownloadFilter.entries.forEach { option ->
                    val label = if (option == DownloadFilter.ANY) option.label else "${option.label} (${counts.byDownloads[option] ?: 0})"
                    Choice(label, filters.downloads == option) { onDownloads(option) }
                }
            }

            Section("Géneros")
            if (counts.genres.isEmpty()) {
                Text(
                    "Tus obras aún no tienen géneros guardados.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    "Se muestran las obras que tienen todos los géneros elegidos.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Los elegidos siempre aparecen, aunque ya no los tenga ninguna obra.
                    val shown = counts.genres + filters.genres.filter { g -> counts.genres.none { it.first == g } }.map { it to 0 }
                    shown.forEach { (genre, count) ->
                        val on = genre in filters.genres
                        Choice("$genre ($count)", on) { onGenre(genre, !on) }
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 16.dp),
            ) {
                TextButton(onClick = onClear, enabled = filters.anyFilter) { Text("Quitar filtros") }
                Spacer(Modifier.weight(1f))
                Button(onClick = onDismiss) { Text(if (resultCount == 1) "Ver 1 obra" else "Ver $resultCount obras") }
            }
        }
    }
}

@Composable
private fun Section(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
    )
}

@Composable
private fun Choice(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        leadingIcon = if (selected) {
            { Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
        } else {
            null
        },
    )
}

internal const val MORE_FILTERS_TAG = "more_filters"
internal const val CLEAR_FILTERS_TAG = "clear_filters"
internal const val ACTIVE_FILTERS_TAG = "active_filters"
internal const val MORE_FILTERS_SHEET_TAG = "more_filters_sheet"

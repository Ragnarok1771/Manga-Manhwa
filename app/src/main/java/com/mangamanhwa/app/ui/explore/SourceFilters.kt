package com.mangamanhwa.app.ui.explore

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList

/** Cuántos filtros de la fuente no están en su valor por defecto (aproximado: marcados o con texto). */
fun FilterList.activeCount(): Int = sumOf { it.activeCount() }

private fun Filter<*>.activeCount(): Int = when (this) {
    is Filter.CheckBox -> if (state) 1 else 0
    is Filter.TriState -> if (state != Filter.TriState.STATE_IGNORE) 1 else 0
    is Filter.Text -> if (state.isNotBlank()) 1 else 0
    is Filter.Group<*> -> state.sumOf { (it as? Filter<*>)?.activeCount() ?: 0 }
    else -> 0
}

/**
 * Filtros propios de una fuente de extensión (géneros, estado, tipo, orden...), tal y como los define
 * la extensión. Los valores se cambian en el sitio; [onEdited] avisa para redibujar.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourceFiltersSheet(
    filters: FilterList,
    onEdited: () -> Unit,
    onReset: () -> Unit,
    onApply: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.navigationBarsPadding()) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            ) {
                OutlinedButton(onClick = onReset, modifier = Modifier.weight(1f)) { Text("Restablecer") }
                Button(onClick = onApply, modifier = Modifier.weight(1f)) { Text("Aplicar") }
            }
            if (filters.isEmpty()) {
                Text(
                    "Esta fuente no tiene filtros.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(24.dp),
                )
            }
            LazyColumn(Modifier.heightIn(max = 560.dp).padding(top = 8.dp)) {
                items(filters.list) { filter -> FilterItem(filter, onEdited, nested = false) }
            }
        }
    }
}

@Composable
private fun FilterItem(filter: Filter<*>, onChange: () -> Unit, nested: Boolean) {
    val start = if (nested) 32.dp else 16.dp
    // Los filtros son objetos que se cambian en el sitio: este contador hace que se redibuje.
    var tick by remember { mutableIntStateOf(0) }
    val onEdited = {
        tick++
        onChange()
    }
    if (tick < 0) return
    when (filter) {
        is Filter.Header -> Text(
            filter.name,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = start, end = 16.dp, top = 12.dp, bottom = 4.dp),
        )
        is Filter.Separator -> HorizontalDivider(Modifier.padding(vertical = 8.dp))
        is Filter.CheckBox -> Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { filter.state = !filter.state; onEdited() }
                .padding(start = start - 12.dp, end = 16.dp),
        ) {
            Checkbox(checked = filter.state, onCheckedChange = null, modifier = Modifier.padding(12.dp))
            Text(filter.name)
        }
        is Filter.TriState -> Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    filter.state = when (filter.state) {
                        Filter.TriState.STATE_IGNORE -> Filter.TriState.STATE_INCLUDE
                        Filter.TriState.STATE_INCLUDE -> Filter.TriState.STATE_EXCLUDE
                        else -> Filter.TriState.STATE_IGNORE
                    }
                    onEdited()
                }
                .padding(start = start - 12.dp, end = 16.dp),
        ) {
            TriStateCheckbox(
                state = when (filter.state) {
                    Filter.TriState.STATE_INCLUDE -> ToggleableState.On
                    Filter.TriState.STATE_EXCLUDE -> ToggleableState.Indeterminate
                    else -> ToggleableState.Off
                },
                onClick = null,
                modifier = Modifier.padding(12.dp),
            )
            Text(
                if (filter.state == Filter.TriState.STATE_EXCLUDE) "${filter.name} (excluir)" else filter.name,
                color = if (filter.state == Filter.TriState.STATE_EXCLUDE) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
        }
        is Filter.Text -> {
            var text by remember { mutableStateOf(filter.state) }
            OutlinedTextField(
                value = text,
                onValueChange = {
                    text = it
                    filter.state = it
                },
                label = { Text(filter.name) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(start = start, end = 16.dp, top = 4.dp, bottom = 4.dp),
            )
        }
        is Filter.Select<*> -> {
            var open by remember { mutableStateOf(false) }
            Box(Modifier.padding(start = start, end = 16.dp, top = 4.dp, bottom = 4.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable { open = true }.padding(vertical = 8.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(filter.name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(filter.values.getOrNull(filter.state)?.toString().orEmpty())
                    }
                    Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
                }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    filter.values.forEachIndexed { index, value ->
                        DropdownMenuItem(
                            text = { Text(value.toString(), fontWeight = if (index == filter.state) FontWeight.Bold else null) },
                            onClick = {
                                open = false
                                filter.state = index
                                onEdited()
                            },
                        )
                    }
                }
            }
        }
        is Filter.Sort -> {
            Text(
                filter.name,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = start, end = 16.dp, top = 12.dp, bottom = 4.dp),
            )
            filter.values.forEachIndexed { index, value ->
                val selected = filter.state?.index == index
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            filter.state = Filter.Sort.Selection(index, if (selected) !(filter.state?.ascending ?: false) else false)
                            onEdited()
                        }
                        .padding(start = start, end = 16.dp, top = 10.dp, bottom = 10.dp),
                ) {
                    Box(Modifier.width(32.dp)) {
                        if (selected) {
                            Icon(
                                if (filter.state?.ascending == true) Icons.Filled.ArrowUpward else Icons.Filled.ArrowDownward,
                                contentDescription = if (filter.state?.ascending == true) "Ascendente" else "Descendente",
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    Text(value, fontWeight = if (selected) FontWeight.Bold else null)
                }
            }
        }
        is Filter.Group<*> -> {
            var open by remember { mutableStateOf(false) }
            val active = filter.activeCount()
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { open = !open }
                    .padding(start = start, end = 16.dp, top = 12.dp, bottom = 12.dp),
            ) {
                Text(
                    if (active > 0) "${filter.name} ($active)" else filter.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                Icon(if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, contentDescription = null)
            }
            if (open) {
                Column {
                    filter.state.forEach { child -> (child as? Filter<*>)?.let { FilterItem(it, onEdited, nested = true) } }
                }
                Spacer(Modifier.padding(4.dp))
            }
        }
    }
}

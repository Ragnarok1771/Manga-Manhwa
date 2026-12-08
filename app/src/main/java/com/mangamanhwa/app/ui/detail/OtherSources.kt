package com.mangamanhwa.app.ui.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage

/**
 * Buscar la obra en las otras fuentes (extensiones instaladas y MangaDex) y pasarla a la elegida.
 * Si está en la biblioteca se conservan su estado, los capítulos leídos y el vínculo con MyAnimeList.
 */
@Composable
internal fun OtherSourcesDialog(
    initialQuery: String,
    inLibrary: Boolean,
    results: List<SourceHit>,
    searching: Boolean,
    progress: String?,
    failed: List<String> = emptyList(),
    onSearch: (String) -> Unit,
    onPick: (SourceHit) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf(initialQuery) }
    val visible = results
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Buscar en otras fuentes") },
        text = {
            Column {
                Text(
                    if (inLibrary) {
                        "Elige dónde leerla. Se pasa con su estado, los capítulos leídos y el vínculo con MyAnimeList."
                    } else {
                        "Elige dónde leerla."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.size(8.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    label = { Text("Título") },
                    trailingIcon = {
                        IconButton(onClick = { onSearch(query) }) { Icon(Icons.Outlined.Search, contentDescription = "Buscar") }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSearch(query) }),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (searching) {
                    Spacer(Modifier.size(8.dp))
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    progress?.let { Text(it, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 4.dp)) }
                }
                Spacer(Modifier.size(8.dp))
                if (!searching && visible.isEmpty()) {
                    Text("No se encontró en tus fuentes. Prueba con otro título (en español o en inglés).")
                }
                if (!searching && failed.isNotEmpty()) {
                    // Una fuente que falla no dice si tiene la obra: se avisa para no darla por ausente.
                    Text(
                        "No respondieron (error o más de 12 s), así que no se sabe si la tienen: ${failed.joinToString()}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                }
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.heightIn(max = 380.dp),
                ) {
                    items(visible, key = { it.manga.id }) { hit ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onPick(hit) }
                                .padding(4.dp),
                        ) {
                            AsyncImage(
                                model = hit.manga.coverUrl,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(40.dp, 56.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    hit.manga.title,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    fontWeight = if (hit.exact) FontWeight.Bold else FontWeight.Normal,
                                )
                                Text(
                                    (if (hit.exact) "${hit.sourceName} · mismo título" else hit.sourceName) +
                                        (hit.via?.let { " · buscando «$it»" } ?: ""),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (hit.exact) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}

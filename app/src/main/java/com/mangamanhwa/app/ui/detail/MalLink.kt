package com.mangamanhwa.app.ui.detail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.mangamanhwa.app.data.mal.MalCandidate
import com.mangamanhwa.app.data.mal.MalEntry
import com.mangamanhwa.app.data.mal.MalRefs
import com.mangamanhwa.app.data.mal.MalSearchMode
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import com.mangamanhwa.app.data.works.TitleQueries
import com.mangamanhwa.app.data.mal.MalLinkEntity

/** "MyAnimeList: vinculada con …" en la ficha; al tocarla se puede elegir otra obra. */
@Composable
internal fun MalRow(link: MalLinkEntity?, showScore: Boolean = true, onClick: () -> Unit) {
    val text = when {
        link == null -> "MyAnimeList: se vinculará sola al sincronizar · Vincular ahora"
        link.malId == 0 -> "MyAnimeList: no se encontró · Vincular a mano"
        link.syncedStatus == null && !link.dirty -> "MyAnimeList: ${link.malTitle} · vinculada (no consta aún en tu lista)"
        else -> "MyAnimeList: ${link.malTitle}" +
            (if (link.malChaptersRead > 0) " · ${link.malChaptersRead} caps. leídos" else "") +
            (if (showScore && link.malScore > 0) " · tu nota: ${link.malScore}/10" else "")
    }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 10.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Icon(Icons.Outlined.Link, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(text, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * La obra se parece a una entrada de MyAnimeList, pero la coincidencia es dudosa (varias con el mismo
 * título, u otro tipo de obra): no se envía nada hasta que el usuario diga si es esa.
 */
@Composable
internal fun MalProposal(link: MalLinkEntity, onConfirm: () -> Unit, onReject: () -> Unit, onChoose: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp).testTag(MAL_PROPOSAL_TAG),
    ) {
        Column(Modifier.padding(start = 12.dp, end = 8.dp, top = 10.dp, bottom = 4.dp)) {
            Text(
                "¿Es «${link.malTitle}» en MyAnimeList?",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Text(
                "Hay más de una obra parecida. No se enviará nada a tu lista hasta que lo confirmes.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                TextButton(onClick = onChoose) { Text("Elegir otra") }
                TextButton(onClick = onReject) { Text("No es esta") }
                TextButton(onClick = onConfirm) { Text("Sí, vincular") }
            }
        }
    }
}

internal const val MAL_PROPOSAL_TAG = "mal-proposal"

/** Buscar en MyAnimeList y elegir con qué obra se vincula esta. */
@Composable
internal fun MalLinkDialog(
    initialQuery: String,
    results: List<MalCandidate>?,
    searching: Boolean,
    error: String?,
    onSearch: (String, MalSearchMode) -> Unit,
    onPick: (MalEntry, alias: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf(initialQuery) }
    // Lo último que se buscó (lo que se guardaría como alias).
    var searched by rememberSaveable { mutableStateOf(initialQuery) }
    var saveAlias by rememberSaveable { mutableStateOf(false) }
    var mode by rememberSaveable { mutableStateOf(MalSearchMode.TITLE) }
    var searchedMode by rememberSaveable { mutableStateOf(MalSearchMode.TITLE) }
    val search = { searched = query; searchedMode = mode; onSearch(query, mode) }
    // Solo un título escrito se puede guardar como otro título de la obra (no un número ni un enlace).
    val canSaveAlias = searchedMode == MalSearchMode.TITLE && MalRefs.link(searched) == null &&
        MalRefs.explicitId(searched) == null && searched.trim().length >= 3 && "://" !in searched &&
        TitleQueries.norm(searched) != TitleQueries.norm(initialQuery) && TitleQueries.norm(searched).length >= 3
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Vincular con MyAnimeList") },
        text = {
            Column {
                // Título (lo normal), número o enlace: así "86" se busca como título y no como número.
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(bottom = 8.dp).testTag("mal_mode")) {
                    MalSearchMode.entries.forEachIndexed { index, option ->
                        SegmentedButton(
                            selected = mode == option,
                            onClick = {
                                if (mode != option) {
                                    // El título de la ficha no sirve como número ni como enlace.
                                    if (option != MalSearchMode.TITLE && query == initialQuery) query = ""
                                    if (option == MalSearchMode.TITLE && query.isBlank()) query = initialQuery
                                    mode = option
                                }
                            },
                            shape = SegmentedButtonDefaults.itemShape(index, MalSearchMode.entries.size),
                        ) { Text(option.label, maxLines = 1) }
                    }
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    label = { Text(mode.label) },
                    trailingIcon = {
                        IconButton(onClick = search) { Icon(Icons.Outlined.Search, contentDescription = "Buscar") }
                    },
                    keyboardOptions = KeyboardOptions(
                        imeAction = ImeAction.Search,
                        keyboardType = when (mode) {
                            MalSearchMode.ID -> KeyboardType.Number
                            MalSearchMode.LINK -> KeyboardType.Uri
                            MalSearchMode.TITLE -> KeyboardType.Text
                        },
                    ),
                    keyboardActions = KeyboardActions(onSearch = { search() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    mode.hint + " Nada se vincula solo: toca la obra correcta.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
                if (canSaveAlias && !results.isNullOrEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { saveAlias = !saveAlias }) {
                        Checkbox(checked = saveAlias, onCheckedChange = { saveAlias = it })
                        Text("Guardar «${searched.trim()}» como otro título de esta obra", style = MaterialTheme.typography.bodySmall)
                    }
                }
                Spacer(Modifier.size(8.dp))
                when {
                    searching -> Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                    error != null -> Text(error, color = MaterialTheme.colorScheme.error)
                    results != null && results.isEmpty() -> Text(
                        if (searchedMode == MalSearchMode.TITLE && searched.trim().length < 3) {
                            "Sin resultados. MyAnimeList no busca textos de menos de 3 letras: escribe el título completo " +
                                "(por ejemplo «86 Eighty-Six») o busca por su número o su enlace."
                        } else {
                            "Sin resultados. Prueba con el título en inglés o japonés, o busca por su número o su enlace de MyAnimeList."
                        },
                    )
                    results != null -> LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.heightIn(max = 360.dp),
                    ) {
                        items(results, key = { it.entry.id }) { candidate ->
                            val entry = candidate.entry
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { onPick(entry, searched.trim().takeIf { canSaveAlias && saveAlias }) }
                                    .padding(4.dp),
                            ) {
                                AsyncImage(
                                    model = entry.coverUrl,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(40.dp, 56.dp).clip(RoundedCornerShape(6.dp)),
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(entry.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    val extra = listOfNotNull(
                                        entry.altTitles.firstOrNull(),
                                        entry.numChapters.takeIf { it > 0 }?.let { "$it caps." },
                                        "nº ${entry.id}",
                                    ).joinToString(" · ")
                                    if (extra.isNotEmpty()) {
                                        Text(
                                            extra,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (candidate.via.isNotEmpty()) {
                                        Text(
                                            candidate.via,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}

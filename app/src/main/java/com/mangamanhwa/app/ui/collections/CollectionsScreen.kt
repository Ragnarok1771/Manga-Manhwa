package com.mangamanhwa.app.ui.collections

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Eco
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mangamanhwa.app.data.ReadingStatus
import com.mangamanhwa.app.data.calendar.PubStatus
import com.mangamanhwa.app.data.collections.CollectionEntity
import com.mangamanhwa.app.data.collections.CollectionIcons
import com.mangamanhwa.app.data.collections.CollectionKind
import com.mangamanhwa.app.data.collections.CollectionStore
import com.mangamanhwa.app.data.collections.RuleCondition
import com.mangamanhwa.app.data.collections.RuleField
import com.mangamanhwa.app.data.collections.SmartRules
import com.mangamanhwa.app.data.collections.isComplete
import com.mangamanhwa.app.ui.library.FilterSelector
import com.mangamanhwa.app.ui.library.KindFilter
import com.mangamanhwa.app.ui.library.LayoutPicker
import com.mangamanhwa.app.ui.library.LibraryCard
import com.mangamanhwa.app.ui.library.LibraryCounts
import com.mangamanhwa.app.ui.library.LibraryFilters
import com.mangamanhwa.app.ui.library.LibraryItem
import com.mangamanhwa.app.ui.library.LibrarySort
import com.mangamanhwa.app.ui.library.LibraryViewModel
import com.mangamanhwa.app.ui.library.libraryCoverHeight

internal const val COLLECTIONS_LIST_TAG = "collections-list"
internal const val COLLECTION_ROW_TAG = "collection-row"
internal const val COLLECTION_NEW_TAG = "collection-new"
internal const val COLLECTION_DETAIL_TAG = "collection-detail"
internal const val COLLECTION_EDITOR_TAG = "collection-editor"
internal const val RULES_EDITOR_TAG = "rules-editor"
internal const val RULES_PREVIEW_TAG = "rules-preview"
internal const val COLLECTION_MESSAGE_TAG = "collection-message"
internal const val ADD_TO_COLLECTION_TAG = "add-to-collection"

// ---------------------------------------------------------------------------------------------
// Iconos y colores
// ---------------------------------------------------------------------------------------------

internal fun collectionIcon(c: CollectionEntity): ImageVector = iconFor(c.icon, c.kindOf)

internal fun iconFor(name: String?, kind: CollectionKind): ImageVector = when (name) {
    "folder" -> Icons.Outlined.Folder
    "star" -> Icons.Outlined.StarBorder
    "heart" -> Icons.Outlined.FavoriteBorder
    "bookmark" -> Icons.Outlined.BookmarkBorder
    "fire" -> Icons.Outlined.LocalFireDepartment
    "trophy" -> Icons.Outlined.EmojiEvents
    "moon" -> Icons.Outlined.DarkMode
    "bolt" -> Icons.Outlined.Bolt
    "leaf" -> Icons.Outlined.Eco
    "flag" -> Icons.Outlined.Flag
    else -> if (kind == CollectionKind.SMART) Icons.Outlined.AutoAwesome else Icons.Outlined.CollectionsBookmark
}

/** Colores que se pueden elegir (con su nombre, para que no se distingan solo por el color). */
internal val COLLECTION_COLORS: List<Pair<Long, String>> = listOf(
    0xFFE57373 to "Rojo",
    0xFFF06292 to "Rosa",
    0xFFBA68C8 to "Morado",
    0xFF7986CB to "Índigo",
    0xFF4FC3F7 to "Azul",
    0xFF4DB6AC to "Turquesa",
    0xFF81C784 to "Verde",
    0xFFFFD54F to "Ámbar",
    0xFFFF8A65 to "Naranja",
    0xFFA1887F to "Marrón",
)

@Composable
internal fun CollectionBadge(icon: ImageVector, color: Long?, size: Int = 44) {
    val background = color?.let { Color(it) } ?: MaterialTheme.colorScheme.secondaryContainer
    val content = if (color == null) MaterialTheme.colorScheme.onSecondaryContainer else if (background.luminance() > 0.45f) Color.Black else Color.White
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(size.dp).clip(RoundedCornerShape(12.dp)).background(background),
    ) {
        Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size((size * 0.55f).dp))
    }
}

private fun worksCount(n: Int) = if (n == 1) "1 obra" else "$n obras"

// ---------------------------------------------------------------------------------------------
// Pestaña
// ---------------------------------------------------------------------------------------------

@Composable
fun CollectionsTab(
    viewModel: LibraryViewModel,
    onOpenManga: (String) -> Unit,
    onRead: (String, String, Boolean) -> Unit,
) {
    val model = viewModel.collections
    val opened by model.openedId.collectAsStateWithLifecycle()
    val message by model.message.collectAsStateWithLifecycle()
    var editorFor by remember { mutableStateOf<EditorTarget?>(null) }
    var rulesFor by remember { mutableStateOf<String?>(null) }

    Box(Modifier.fillMaxSize()) {
        if (opened != null) {
            BackHandler { model.open(null) }
            CollectionDetail(
                viewModel = viewModel,
                onBack = { model.open(null) },
                onOpenManga = onOpenManga,
                onRead = onRead,
                onEdit = { editorFor = EditorTarget.Edit(it) },
                onEditRules = { rulesFor = it.id },
            )
        } else {
            CollectionsList(
                model = model,
                onNew = { editorFor = EditorTarget.New() },
                onEdit = { editorFor = EditorTarget.Edit(it) },
            )
        }
        message?.let { text ->
            LaunchedEffect(text) {
                kotlinx.coroutines.delay(5_000)
                model.messageShown()
            }
            MessageSurface(text, model::messageShown, Modifier.align(Alignment.BottomCenter))
        }
    }

    editorFor?.let { target ->
        CollectionEditorDialog(
            target = target,
            onDismiss = { editorFor = null },
            onSave = { name, description, kind, icon, color ->
                editorFor = null
                when (target) {
                    is EditorTarget.Edit -> model.edit(target.collection.id, name, description, icon, color)
                    is EditorTarget.New -> model.create(
                        name, kind, description, icon, color,
                        addWorks = target.works,
                        openAfter = target.works.isEmpty(),
                        onCreated = { id -> if (kind == CollectionKind.SMART) rulesFor = id },
                    )
                }
            },
        )
    }
    rulesFor?.let { id ->
        val all by model.all.collectAsStateWithLifecycle()
        val content = all.firstOrNull { it.collection.id == id }
        if (content != null) {
            SmartRulesEditor(
                model = model,
                collection = content.collection,
                excludedIds = content.excluded.mapTo(HashSet()) { it.entry.mangaId },
                onDismiss = { rulesFor = null },
                onSave = { rules ->
                    model.saveRules(id, rules)
                    rulesFor = null
                },
            )
        }
    }
}

@Composable
internal fun MessageSurface(text: String, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.inverseSurface,
        modifier = modifier.fillMaxWidth().padding(12.dp).clickable(onClick = onDismiss).testTag(COLLECTION_MESSAGE_TAG),
    ) {
        Text(text, color = MaterialTheme.colorScheme.inverseOnSurface, modifier = Modifier.padding(16.dp))
    }
}

/** Qué abre el editor: una colección nueva (con obras ya elegidas, si viene de la Biblioteca) o una existente. */
internal sealed interface EditorTarget {
    data class New(val works: Set<String> = emptySet(), val onlyManual: Boolean = false) : EditorTarget
    data class Edit(val collection: CollectionEntity) : EditorTarget
}

// ---------------------------------------------------------------------------------------------
// Lista de colecciones
// ---------------------------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CollectionsList(
    model: CollectionsModel,
    onNew: () -> Unit,
    onEdit: (CollectionEntity) -> Unit,
) {
    val state by model.list.collectAsStateWithLifecycle()
    var confirmDelete by remember { mutableStateOf<CollectionRow?>(null) }
    LazyColumn(
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize().testTag(COLLECTIONS_LIST_TAG),
    ) {
        item(key = "search") {
            SearchBox(state.query, model::setQuery, "Buscar colecciones")
        }
        item(key = "filters") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                CollectionKindFilter.entries.forEach { k ->
                    FilterChip(
                        selected = state.kind == k,
                        onClick = { model.setKind(k) },
                        label = { Text(k.label) },
                        modifier = Modifier.testTag("collections-kind-${k.name}"),
                    )
                }
            }
        }
        item(key = "sort") {
            FilterSelector(
                label = state.sort.label,
                selected = false,
                options = CollectionListSort.entries,
                optionLabel = { it.label },
                isCurrent = { it == state.sort },
                onSelect = { model.setListSort(it) },
                leadingIcon = Icons.AutoMirrored.Filled.Sort,
                centered = true,
                modifier = Modifier.fillMaxWidth().testTag("collections-sort"),
            )
        }
        item(key = "new") {
            FilledTonalButton(onClick = onNew, modifier = Modifier.fillMaxWidth().testTag(COLLECTION_NEW_TAG)) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Nueva colección")
            }
        }
        if (state.loaded && state.total == 0) {
            item(key = "empty") {
                EmptyBox(
                    "Aún no tienes colecciones",
                    "Agrupa tus obras como quieras. En una colección manual eliges tú las obras; una inteligente se llena " +
                        "sola con las obras que cumplen las condiciones que pongas (por ejemplo, «Manhwa con capítulos " +
                        "pendientes»). Las obras no se mueven: siguen en tu Biblioteca con todos sus datos.",
                )
            }
        } else if (state.loaded && state.rows.isEmpty()) {
            item(key = "none") {
                EmptyBox("Ninguna colección coincide", "Prueba con otra búsqueda o con «Todas».")
            }
        }
        items(state.rows, key = { it.collection.id }) { row ->
            CollectionRowItem(
                row = row,
                canMove = state.sort == CollectionListSort.CUSTOM && state.query.isBlank() && state.kind == CollectionKindFilter.ALL,
                onOpen = { model.open(row.collection.id) },
                onEdit = { onEdit(row.collection) },
                onMove = { by -> model.move(row.collection.id, by) },
                onDelete = { confirmDelete = row },
            )
        }
    }
    confirmDelete?.let { row ->
        DeleteCollectionDialog(row.collection, row.count, onDismiss = { confirmDelete = null }) {
            confirmDelete = null
            model.delete(row.collection.id)
        }
    }
}

@Composable
private fun CollectionRowItem(
    row: CollectionRow,
    canMove: Boolean,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onMove: (Int) -> Unit,
    onDelete: () -> Unit,
) {
    val c = row.collection
    var menu by remember { mutableStateOf(false) }
    val kindText = if (c.kindOf == CollectionKind.SMART) "Inteligente" else "Manual"
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = "Abrir la colección", onClick = onOpen)
            .semantics { contentDescription = "${c.name}, colección $kindText, ${worksCount(row.count)}" }
            .testTag(COLLECTION_ROW_TAG),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 12.dp, top = 10.dp, bottom = 10.dp)) {
            CollectionBadge(collectionIcon(c), c.color)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(c.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    KindLabel(c.kindOf)
                    Spacer(Modifier.width(8.dp))
                    Text(worksCount(row.count), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (c.description.isNotBlank()) {
                    Text(
                        c.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "Opciones de ${c.name}") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Editar nombre, icono y color") }, onClick = { menu = false; onEdit() })
                    if (canMove) {
                        DropdownMenuItem(text = { Text("Subir") }, onClick = { menu = false; onMove(-1) })
                        DropdownMenuItem(text = { Text("Bajar") }, onClick = { menu = false; onMove(1) })
                    }
                    DropdownMenuItem(
                        text = { Text("Eliminar colección", color = MaterialTheme.colorScheme.error) },
                        onClick = { menu = false; onDelete() },
                    )
                }
            }
        }
    }
}

@Composable
internal fun KindLabel(kind: CollectionKind) {
    val smart = kind == CollectionKind.SMART
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = if (smart) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)) {
            if (smart) {
                Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(12.dp), tint = MaterialTheme.colorScheme.onTertiaryContainer)
                Spacer(Modifier.width(3.dp))
            }
            Text(
                if (smart) "Inteligente" else "Manual",
                style = MaterialTheme.typography.labelSmall,
                color = if (smart) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun EmptyBox(title: String, text: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp, horizontal = 16.dp)) {
        Icon(Icons.Outlined.CollectionsBookmark, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(48.dp))
        Spacer(Modifier.height(12.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SearchBox(query: String, onChange: (String) -> Unit, placeholder: String) {
    OutlinedTextField(
        value = query,
        onValueChange = onChange,
        placeholder = { Text(placeholder) },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) IconButton(onClick = { onChange("") }) { Icon(Icons.Filled.Close, contentDescription = "Borrar búsqueda") }
        },
        singleLine = true,
        shape = RoundedCornerShape(28.dp),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
internal fun DeleteCollectionDialog(c: CollectionEntity, count: Int, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("¿Eliminar «${c.name}»?") },
        text = {
            Text(
                "Se eliminará solo la colección" +
                    (if (c.kindOf == CollectionKind.SMART) ", con sus condiciones y sus obras excluidas" else "") +
                    ". Sus ${worksCount(count)} siguen en tu Biblioteca con todos sus datos: estado, progreso, " +
                    "historial, valoraciones, reseñas, descargas y fuente. En MyAnimeList no cambia nada.",
            )
        },
        confirmButton = { TextButton(onClick = onConfirm, modifier = Modifier.testTag("collection-delete-confirm")) { Text("Eliminar colección") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

// ---------------------------------------------------------------------------------------------
// Crear y editar
// ---------------------------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CollectionEditorDialog(
    target: EditorTarget,
    onDismiss: () -> Unit,
    onSave: (name: String, description: String, kind: CollectionKind, icon: String?, color: Long?) -> Unit,
) {
    val existing = (target as? EditorTarget.Edit)?.collection
    val onlyManual = (target as? EditorTarget.New)?.let { it.onlyManual || it.works.isNotEmpty() } == true
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var description by remember { mutableStateOf(existing?.description.orEmpty()) }
    var kind by remember { mutableStateOf(existing?.kindOf ?: CollectionKind.MANUAL) }
    var icon by remember { mutableStateOf(existing?.icon) }
    var color by remember { mutableStateOf(existing?.color) }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(COLLECTION_EDITOR_TAG),
        title = { Text(if (existing == null) "Nueva colección" else "Editar colección") },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it.take(CollectionStore.MAX_NAME) },
                        label = { Text("Nombre (obligatorio)") },
                        singleLine = true,
                        isError = name.isBlank(),
                        modifier = Modifier.fillMaxWidth().testTag("collection-name"),
                    )
                }
                item {
                    OutlinedTextField(
                        value = description,
                        onValueChange = { description = it.take(CollectionStore.MAX_DESCRIPTION) },
                        label = { Text("Descripción (opcional)") },
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (existing == null && !onlyManual) {
                    item {
                        Column {
                            Text("Tipo", style = MaterialTheme.typography.labelLarge)
                            KindOption(kind == CollectionKind.MANUAL, "Manual", "Tú eliges qué obras están y en qué orden.") { kind = CollectionKind.MANUAL }
                            KindOption(kind == CollectionKind.SMART, "Inteligente", "Se llena sola con las obras que cumplan las condiciones que pongas a continuación.") { kind = CollectionKind.SMART }
                        }
                    }
                }
                item {
                    Column {
                        Text("Icono", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            (listOf<String?>(null) + CollectionIcons.ALL).forEach { option ->
                                val chosen = option == icon
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(CircleShape)
                                        .background(if (chosen) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                                        .clickable(onClickLabel = if (option == null) "Icono por defecto" else "Icono $option") { icon = option },
                                ) {
                                    Icon(iconFor(option, kind), contentDescription = null)
                                }
                            }
                        }
                    }
                }
                item {
                    Column {
                        Text("Color", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            (listOf<Pair<Long?, String>>(null to "Del tema") + COLLECTION_COLORS).forEach { (value, label) ->
                                val chosen = value == color
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(value?.let { Color(it) } ?: MaterialTheme.colorScheme.secondaryContainer)
                                        .clickable(onClickLabel = "Color $label") { color = value }
                                        .semantics { contentDescription = label + if (chosen) ", elegido" else "" },
                                ) {
                                    if (chosen) Icon(Icons.Filled.Check, contentDescription = null, tint = if ((value?.let { Color(it) } ?: Color.White).luminance() > 0.45f) Color.Black else Color.White)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank(),
                onClick = { onSave(name.trim(), description.trim(), kind, icon, color) },
                modifier = Modifier.testTag("collection-save"),
            ) { Text(if (existing == null && kind == CollectionKind.SMART) "Siguiente: condiciones" else "Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun KindOption(selected: Boolean, title: String, text: String, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 4.dp)) {
        RadioButton(selected = selected, onClick = onClick)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Una colección abierta
// ---------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun CollectionDetail(
    viewModel: LibraryViewModel,
    onBack: () -> Unit,
    onOpenManga: (String) -> Unit,
    onRead: (String, String, Boolean) -> Unit,
    onEdit: (CollectionEntity) -> Unit,
    onEditRules: (CollectionEntity) -> Unit,
) {
    val model = viewModel.collections
    val detail by model.detail.collectAsStateWithLifecycle()
    val layout by viewModel.layout.collectAsStateWithLifecycle()
    val library by viewModel.state.collectAsStateWithLifecycle()
    val state = detail ?: return
    val c = state.collection
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var showExcluded by remember { mutableStateOf(false) }
    var reordering by remember { mutableStateOf(false) }
    val selection = remember { mutableStateListOf<String>() }
    var selecting by remember { mutableStateOf(false) }
    BackHandler(enabled = selecting || reordering) {
        selecting = false
        selection.clear()
        reordering = false
    }

    Column(Modifier.fillMaxSize().testTag(COLLECTION_DETAIL_TAG)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(end = 4.dp)) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver a Colecciones") }
            CollectionBadge(collectionIcon(c), c.color, size = 32)
            Spacer(Modifier.width(10.dp))
            Text(c.name, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "Opciones de la colección") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Editar nombre, icono y color") }, onClick = { menu = false; onEdit(c) })
                    if (!state.isManual) {
                        DropdownMenuItem(text = { Text("Editar condiciones") }, onClick = { menu = false; onEditRules(c) })
                        DropdownMenuItem(text = { Text("Obras excluidas (${state.content.excluded.size})") }, onClick = { menu = false; showExcluded = true })
                    }
                    if (state.isManual && state.content.count > 1) {
                        DropdownMenuItem(text = { Text("Cambiar el orden a mano") }, onClick = {
                            menu = false
                            reordering = true
                            if (!state.sort.custom) model.setSort(c.id, true, LibrarySort.UPDATED, true)
                        })
                    }
                    DropdownMenuItem(text = { Text("Eliminar colección", color = MaterialTheme.colorScheme.error) }, onClick = { menu = false; confirmDelete = true })
                }
            }
        }
        if (reordering) {
            ReorderList(
                items = state.content.visible,
                onMove = { id, by -> model.moveWork(c.id, id, by) },
                onDone = { reordering = false },
            )
            return@Column
        }
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
            val coverHeight = libraryCoverHeight(maxWidth, layout.columns)
            LazyVerticalGrid(
                columns = GridCells.Fixed(layout.columns),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = if (selecting) 96.dp else 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                item(key = "info", span = { GridItemSpan(maxLineSpan) }) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            KindLabel(c.kindOf)
                            Spacer(Modifier.width(8.dp))
                            Text(worksCount(state.content.count), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (c.description.isNotBlank()) Text(c.description, style = MaterialTheme.typography.bodyMedium)
                        if (!state.isManual) {
                            val rules = c.smartRules
                            Text(
                                (if (rules.matchAll) "Cumplen todas: " else "Cumplen alguna: ") +
                                    rules.valid.joinToString(if (rules.matchAll) " · " else " · ") { CollectionRules.describe(it) }.ifEmpty { "sin condiciones" },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.clickable(onClickLabel = "Editar condiciones") { onEditRules(c) },
                            )
                            Text(
                                "Se actualiza sola: entran y salen obras al cambiar su estado, nota, progreso, capítulos, descargas o publicación.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (state.content.hidden > 0) {
                            Text(
                                (if (state.content.hidden == 1) "1 obra de esta colección ya no está" else "${state.content.hidden} obras de esta colección ya no están") +
                                    " en tu Biblioteca: no se ven, pero volverán a aparecer aquí si las añades de nuevo.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                item(key = "search", span = { GridItemSpan(maxLineSpan) }) {
                    SearchBox(state.filters.query, { q -> model.updateFilters { it.copy(query = q) } }, "Buscar en esta colección")
                }
                item(key = "filters", span = { GridItemSpan(maxLineSpan) }) {
                    DetailFilters(state, library.order, onFilters = model::updateFilters, onSort = { custom, sort, asc -> model.setSort(c.id, custom, sort, asc) })
                }
                item(key = "count", span = { GridItemSpan(maxLineSpan) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (state.items.size == 1) "1 resultado" else "${state.items.size} resultados",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        LayoutPicker(layout, viewModel::setLayout)
                        if (!selecting && state.items.isNotEmpty()) {
                            TextButton(onClick = { selecting = true }) { Text("Seleccionar") }
                        }
                    }
                }
                if (state.items.isEmpty()) {
                    item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                        val all by model.library.collectAsStateWithLifecycle()
                        val text = when {
                            state.content.count > 0 -> "No hay obras con estos filtros."
                            state.isManual -> "Esta colección está vacía. Para añadir obras: en la Biblioteca, mantén pulsada una obra, marca las que quieras y pulsa «Colección»; o desde la ficha de una obra, en «Colecciones»."
                            else -> SmartPreview.of(c.smartRules, all, state.content.excluded.mapTo(HashSet()) { it.entry.mangaId }).emptyReason
                                ?: "Ninguna obra cumple las condiciones."
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(24.dp)) {
                            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (state.content.count > 0) {
                                TextButton(onClick = { model.updateFilters { LibraryFilters() } }) { Text("Quitar filtros") }
                            } else if (!state.isManual) {
                                TextButton(onClick = { onEditRules(c) }) { Text("Editar condiciones") }
                            }
                        }
                    }
                }
                items(state.items, key = { it.entry.mangaId }) { item ->
                    val id = item.entry.mangaId
                    LibraryCard(
                        item = item,
                        layout = layout,
                        coverHeight = coverHeight,
                        format = item.format,
                        order = library.order,
                        selected = if (selecting) id in selection else null,
                        onClick = {
                            if (selecting) { if (id in selection) selection.remove(id) else selection.add(id) } else onOpenManga(id)
                        },
                        onLongClick = {
                            if (!selecting) { selecting = true; selection.clear() }
                            if (id in selection) selection.remove(id) else selection.add(id)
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
            if (selecting) {
                CollectionSelectionBar(
                    count = selection.size,
                    manual = state.isManual,
                    onAll = {
                        val ids = state.items.map { it.entry.mangaId }
                        if (selection.containsAll(ids)) selection.clear() else { selection.clear(); selection.addAll(ids) }
                    },
                    onAction = {
                        val ids = selection.toList()
                        if (state.isManual) model.removeWorks(c.id, ids) else model.exclude(c.id, ids)
                        selection.clear()
                        selecting = false
                    },
                    onClose = { selection.clear(); selecting = false },
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }

    if (confirmDelete) {
        DeleteCollectionDialog(c, state.content.count, onDismiss = { confirmDelete = false }) {
            confirmDelete = false
            model.delete(c.id)
        }
    }
    if (showExcluded) {
        ExcludedSheet(
            items = state.content.excluded,
            onRestore = { ids -> model.restoreExcluded(c.id, ids) },
            onDismiss = { showExcluded = false },
        )
    }
}

@Composable
private fun DetailFilters(
    state: CollectionDetailState,
    order: List<ReadingStatus>,
    onFilters: ((LibraryFilters) -> LibraryFilters) -> Unit,
    onSort: (custom: Boolean, sort: LibrarySort, ascending: Boolean) -> Unit,
) {
    val f = state.filters
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterSelector(
                label = f.status?.label ?: "Todos los estados",
                selected = f.status != null,
                options = listOf<ReadingStatus?>(null) + order,
                optionLabel = { it?.label ?: "Todos los estados" },
                isCurrent = { it == f.status },
                onSelect = { s -> onFilters { it.copy(status = s) } },
                modifier = Modifier.weight(1f),
            )
            FilterSelector(
                label = f.kind.label,
                selected = f.kind != KindFilter.ALL,
                options = KindFilter.entries,
                optionLabel = { it.label },
                isCurrent = { it == f.kind },
                onSelect = { k -> onFilters { it.copy(kind = k) } },
                modifier = Modifier.weight(1f),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            // null = el orden personalizado (solo en las manuales).
            val options: List<LibrarySort?> = (if (state.isManual) listOf<LibrarySort?>(null) else emptyList()) + LibrarySort.entries
            FilterSelector(
                label = state.sort.text,
                selected = false,
                options = options,
                optionLabel = { it?.label ?: "Orden personalizado" },
                isCurrent = { if (it == null) state.sort.custom else !state.sort.custom && it == state.sort.sort },
                onSelect = { s -> if (s == null) onSort(true, LibrarySort.UPDATED, true) else onSort(false, s, s.naturalAscending) },
                leadingIcon = Icons.AutoMirrored.Filled.Sort,
                centered = true,
                modifier = Modifier.weight(1f).testTag("collection-sort"),
            )
            IconButton(onClick = { onSort(state.sort.custom, state.sort.sort, !state.sort.ascending) }) {
                Icon(
                    if (state.sort.ascending) Icons.Filled.ArrowUpward else Icons.Filled.ArrowDownward,
                    contentDescription = "Invertir el orden",
                )
            }
        }
        if (f.anyFilter || f.query.isNotBlank()) {
            Text(
                "Filtros temporales: no cambian la colección" + (if (!state.isManual) " ni sus condiciones" else "") + ".",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ReorderList(items: List<LibraryItem>, onMove: (String, Int) -> Unit, onDone: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 16.dp)) {
            Text("Usa las flechas para cambiar el orden.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onDone) { Text("Hecho") }
        }
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            items(items, key = { it.entry.mangaId }) { item ->
                val index = items.indexOf(item)
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp)) {
                    Text("${index + 1}.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(36.dp))
                    Text(item.entry.title, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    IconButton(onClick = { onMove(item.entry.mangaId, -1) }, enabled = index > 0) {
                        Icon(Icons.Filled.ArrowUpward, contentDescription = "Subir ${item.entry.title}")
                    }
                    IconButton(onClick = { onMove(item.entry.mangaId, 1) }, enabled = index < items.lastIndex) {
                        Icon(Icons.Filled.ArrowDownward, contentDescription = "Bajar ${item.entry.title}")
                    }
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun CollectionSelectionBar(
    count: Int,
    manual: Boolean,
    onAll: () -> Unit,
    onAction: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
        shape = RoundedCornerShape(20.dp),
        modifier = modifier.fillMaxWidth().padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(4.dp)) {
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "Terminar") }
            Text(if (count == 1) "1 seleccionada" else "$count seleccionadas", style = MaterialTheme.typography.titleSmall, maxLines = 1, modifier = Modifier.weight(1f))
            TextButton(onClick = onAll) { Text("Todas") }
            TextButton(onClick = onAction, enabled = count > 0, modifier = Modifier.testTag("collection-selection-action")) {
                Text(if (manual) "Quitar" else "Excluir")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExcludedSheet(items: List<LibraryItem>, onRestore: (List<String>) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            Text("Obras excluidas", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                "Las sacaste a mano de esta colección aunque cumplan las condiciones. Solo afecta a esta colección: " +
                    "no tiene que ver con las descargas ni con MyAnimeList, y las obras siguen en tu Biblioteca.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (items.isEmpty()) {
                Text("No hay obras excluidas.", modifier = Modifier.padding(vertical = 16.dp))
            } else {
                TextButton(onClick = { onRestore(items.map { it.entry.mangaId }) }) { Text("Recuperar todas") }
            }
        }
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            items(items, key = { it.entry.mangaId }) { item ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp)) {
                    Text(item.entry.title, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    TextButton(onClick = { onRestore(listOf(item.entry.mangaId)) }) { Text("Recuperar") }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Condiciones de una inteligente, con vista previa
// ---------------------------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SmartRulesEditor(
    model: CollectionsModel,
    collection: CollectionEntity,
    excludedIds: Set<String>,
    onDismiss: () -> Unit,
    onSave: (SmartRules) -> Unit,
) {
    val library by model.library.collectAsStateWithLifecycle()
    val initial = remember(collection.id) { collection.smartRules }
    var matchAll by remember { mutableStateOf(initial.matchAll) }
    val conditions = remember(collection.id) { mutableStateListOf<RuleCondition>().apply { addAll(initial.conditions) } }
    var addMenu by remember { mutableStateOf(false) }
    val rules = SmartRules(matchAll, conditions.toList())
    val preview = remember(rules, library, excludedIds) { SmartPreview.of(rules, library, excludedIds) }
    val genres = remember(library) { LibraryCounts.genreCounts(library).map { it.first } }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize().testTag(RULES_EDITOR_TAG)) {
            Column(Modifier.fillMaxSize()) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(4.dp)) {
                    IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, contentDescription = "Cancelar") }
                    Text("Condiciones", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = { onSave(rules) }, modifier = Modifier.testTag("rules-save")) { Text("Guardar") }
                }
                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    item {
                        Text(collection.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Las obras de tu Biblioteca que cumplan estas condiciones entran solas, y salen cuando dejan de cumplirlas. " +
                                "Solo se usan datos guardados en el móvil; no se descarga nada ni se cambia nada de las obras.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    item {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = matchAll, onClick = { matchAll = true }, label = { Text("Cumplir todas") }, modifier = Modifier.testTag("rules-all"))
                            FilterChip(selected = !matchAll, onClick = { matchAll = false }, label = { Text("Cumplir cualquiera") }, modifier = Modifier.testTag("rules-any"))
                        }
                    }
                    items(conditions.size) { index ->
                        val c = conditions[index]
                        ConditionCard(
                            condition = c,
                            genres = genres,
                            stat = preview.stats.firstOrNull { it.condition == c },
                            onChange = { conditions[index] = it },
                            onRemove = { conditions.removeAt(index) },
                        )
                    }
                    item {
                        Box {
                            OutlinedButton(onClick = { addMenu = true }, modifier = Modifier.fillMaxWidth().testTag("rules-add")) {
                                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Añadir condición")
                            }
                            DropdownMenu(expanded = addMenu, onDismissRequest = { addMenu = false }) {
                                RuleField.entries.forEach { field ->
                                    DropdownMenuItem(text = { Text(field.label) }, onClick = {
                                        addMenu = false
                                        conditions.add(defaultCondition(field))
                                    })
                                }
                            }
                        }
                    }
                    item { PreviewCard(preview) }
                }
            }
        }
    }
}

internal fun defaultCondition(field: RuleField): RuleCondition = when (field) {
    RuleField.RATED, RuleField.STARTED, RuleField.DOWNLOADS -> RuleCondition(field.name, values = listOf(CollectionRules.YES))
    RuleField.RATING -> RuleCondition(field.name, min = 8.0)
    RuleField.PENDING -> RuleCondition(field.name, min = 1.0)
    RuleField.PROGRESS -> RuleCondition(field.name, min = 50.0)
    else -> RuleCondition(field.name)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConditionCard(
    condition: RuleCondition,
    genres: List<String>,
    stat: ConditionStat?,
    onChange: (RuleCondition) -> Unit,
    onRemove: () -> Unit,
) {
    val field = condition.fieldOf ?: return
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow), modifier = Modifier.testTag("rule-${field.name}")) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(field.label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                IconButton(onClick = onRemove) { Icon(Icons.Outlined.Delete, contentDescription = "Quitar condición ${field.label}") }
            }
            fun toggle(value: String) {
                val values = if (value in condition.values) condition.values - value else condition.values + value
                onChange(condition.copy(values = values))
            }
            when (field) {
                RuleField.STATUS -> Chips(ReadingStatus.DEFAULT_ORDER.map { it.name to it.label }, condition.values, ::toggle)
                RuleField.FORMAT -> Chips(KindFilter.entries.filter { it.kind != null }.map { it.kind!! to it.label }, condition.values, ::toggle)
                RuleField.GENRE -> if (genres.isEmpty()) {
                    Text("Tus obras aún no tienen géneros guardados.", style = MaterialTheme.typography.bodySmall)
                } else {
                    Chips(genres.take(60).map { it to it }, condition.values, ::toggle)
                    Text("Debe tener todos los géneros elegidos.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                RuleField.PUB -> Chips(PubStatus.entries.map { it.name to it.label }, condition.values, ::toggle)
                RuleField.RATING -> RangeFields(condition, onChange, "Nota", decimals = true)
                RuleField.PENDING -> RangeFields(condition, onChange, "Capítulos", decimals = false)
                RuleField.PROGRESS -> RangeFields(condition, onChange, "%", decimals = false)
                RuleField.RATED -> YesNo(condition, "Valorada", "Sin valorar", onChange)
                RuleField.STARTED -> YesNo(condition, "Empezada", "Sin empezar", onChange)
                RuleField.DOWNLOADS -> YesNo(condition, "Con descargas", "Sin descargas", onChange)
                RuleField.UP_TO_DATE -> Text("Obras sin capítulos por leer en su fuente.", style = MaterialTheme.typography.bodySmall)
                RuleField.NO_CHAPTER_DATA -> Text("Obras de las que no se sabe cuántos capítulos tiene su fuente.", style = MaterialTheme.typography.bodySmall)
            }
            hintFor(field)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Excluir", style = MaterialTheme.typography.bodyMedium)
                    Text("Las obras NO deben cumplirla", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = condition.exclude, onCheckedChange = { onChange(condition.copy(exclude = it)) }, modifier = Modifier.testTag("rule-exclude"))
            }
            stat?.let {
                Text(
                    "${worksCount(it.matching)} la cumplen" + if (it.unknown > 0) " · ${it.unknown} sin saberse (${CollectionRules.unknownText(field)})" else "",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (!condition.isCompleteForUi()) {
                Text("Elige al menos una opción para que cuente.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

private fun RuleCondition.isCompleteForUi(): Boolean = isComplete()

private fun hintFor(field: RuleField): String? = when (field) {
    RuleField.RATING -> "Las obras sin valorar no cumplen esta condición ni su contraria: sin nota no es un 0."
    RuleField.PENDING, RuleField.UP_TO_DATE -> "Las obras sin datos de capítulos no cuentan como al día ni como pendientes."
    RuleField.PUB -> "Si no se sabe el estado de publicación, solo entra si eliges «Desconocido»."
    RuleField.FORMAT -> "Las obras de formato desconocido no cumplen esta condición ni su contraria."
    RuleField.PROGRESS -> "Porcentaje leído del último capítulo conocido."
    else -> null
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Chips(options: List<Pair<String, String>>, selected: List<String>, onToggle: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        options.forEach { (value, label) ->
            FilterChip(selected = value in selected, onClick = { onToggle(value) }, label = { Text(label) })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun YesNo(condition: RuleCondition, yes: String, no: String, onChange: (RuleCondition) -> Unit) {
    val current = condition.values.firstOrNull() ?: CollectionRules.YES
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = current == CollectionRules.YES, onClick = { onChange(condition.copy(values = listOf(CollectionRules.YES))) }, label = { Text(yes) })
        FilterChip(selected = current == CollectionRules.NO, onClick = { onChange(condition.copy(values = listOf(CollectionRules.NO))) }, label = { Text(no) })
    }
}

@Composable
private fun RangeFields(condition: RuleCondition, onChange: (RuleCondition) -> Unit, unit: String, decimals: Boolean) {
    fun show(v: Double?) = v?.let { if (it == kotlin.math.floor(it)) it.toLong().toString() else it.toString().replace('.', ',') }.orEmpty()
    var min by remember(condition.type) { mutableStateOf(show(condition.min)) }
    var max by remember(condition.type) { mutableStateOf(show(condition.max)) }
    fun parse(s: String): Double? = s.trim().replace(',', '.').toDoubleOrNull()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = min,
            onValueChange = { min = it; onChange(condition.copy(min = parse(it))) },
            label = { Text("Desde ($unit)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = if (decimals) KeyboardType.Decimal else KeyboardType.Number),
            modifier = Modifier.weight(1f).testTag("rule-min"),
        )
        OutlinedTextField(
            value = max,
            onValueChange = { max = it; onChange(condition.copy(max = parse(it))) },
            label = { Text("Hasta ($unit)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = if (decimals) KeyboardType.Decimal else KeyboardType.Number),
            modifier = Modifier.weight(1f).testTag("rule-max"),
        )
    }
    Text("Deja un campo vacío para no poner límite.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun PreviewCard(preview: SmartPreview) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer), modifier = Modifier.fillMaxWidth().testTag(RULES_PREVIEW_TAG)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Vista previa", style = MaterialTheme.typography.titleSmall)
            Text(
                if (preview.items.size == 1) "1 obra entraría ahora" else "${preview.items.size} obras entrarían ahora",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("rules-preview-count"),
            )
            if (preview.excluded.isNotEmpty()) {
                Text(
                    "${worksCount(preview.excluded.size)} cumple${if (preview.excluded.size == 1) "" else "n"} las condiciones pero está${if (preview.excluded.size == 1) "" else "n"} excluida${if (preview.excluded.size == 1) "" else "s"} a mano.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            preview.emptyReason?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            preview.items.take(PREVIEW_TITLES).forEach { item ->
                Text("• " + item.entry.title, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (preview.items.size > PREVIEW_TITLES) {
                Text("y ${preview.items.size - PREVIEW_TITLES} más", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("Puedes guardarla aunque ahora no entre ninguna obra: se llenará sola cuando alguna cumpla las condiciones.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

private const val PREVIEW_TITLES = 12

// ---------------------------------------------------------------------------------------------
// Añadir obras (desde la Biblioteca) y colecciones de una obra (desde la ficha)
// ---------------------------------------------------------------------------------------------

/** «Añadir a colección»: las obras marcadas en la Biblioteca van a la colección manual que se elija. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddToCollectionSheet(
    model: CollectionsModel,
    workIds: Set<String>,
    onDone: () -> Unit,
    onDismiss: () -> Unit,
) {
    val all by model.all.collectAsStateWithLifecycle()
    val manual = all.filter { it.collection.kindOf == CollectionKind.MANUAL }.sortedBy { it.collection.position }
    var creating by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, modifier = Modifier.testTag(ADD_TO_COLLECTION_TAG)) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            Text(
                if (workIds.size == 1) "Añadir 1 obra a una colección" else "Añadir ${workIds.size} obras a una colección",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "Solo colecciones manuales: las inteligentes se llenan solas con sus condiciones. Añadir una obra no cambia nada más de ella.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = { creating = true }, modifier = Modifier.testTag("add-new-collection")) {
                Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Nueva colección manual con estas obras")
            }
        }
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            items(manual, key = { it.collection.id }) { content ->
                val already = content.visible.count { it.entry.mangaId in workIds }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            model.addWorks(content.collection.id, workIds)
                            onDone()
                        }
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                ) {
                    CollectionBadge(collectionIcon(content.collection), content.collection.color, size = 36)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(content.collection.name, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            worksCount(content.count) + if (already > 0) " · ya tiene $already de las elegidas" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (manual.isEmpty()) {
                item { Text("Aún no tienes colecciones manuales.", modifier = Modifier.padding(20.dp)) }
            }
        }
    }
    if (creating) {
        CollectionEditorDialog(
            target = EditorTarget.New(works = workIds, onlyManual = true),
            onDismiss = { creating = false },
            onSave = { name, description, _, icon, color ->
                creating = false
                model.create(name, CollectionKind.MANUAL, description, icon, color, addWorks = workIds, openAfter = false)
                onDone()
            },
        )
    }
}

/**
 * Ficha › «Colecciones»: las manuales con casillas (poner o quitar la obra) y, aparte, las inteligentes en las que
 * está ahora (no se cambian a mano: dependen de sus condiciones).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkCollectionsSheet(
    model: CollectionsModel,
    workId: String,
    title: String,
    onDismiss: () -> Unit,
) {
    val all by model.all.collectAsStateWithLifecycle()
    var creating by remember { mutableStateOf(false) }
    val manual = all.filter { it.collection.kindOf == CollectionKind.MANUAL }.sortedBy { it.collection.position }
    val smart = all.filter { it.collection.kindOf == CollectionKind.SMART }
    val smartIn = smart.filter { c -> c.visible.any { it.entry.mangaId == workId } }
    val smartExcluded = smart.filter { c -> c.excluded.any { it.entry.mangaId == workId } }
    ModalBottomSheet(onDismissRequest = onDismiss, modifier = Modifier.testTag("work-collections")) {
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Column(Modifier.padding(horizontal = 20.dp)) {
                    Text("Colecciones", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                    Spacer(Modifier.height(8.dp))
                    Text("Manuales", style = MaterialTheme.typography.titleSmall)
                    if (manual.isEmpty()) Text("Aún no tienes colecciones manuales.", style = MaterialTheme.typography.bodySmall)
                }
            }
            items(manual, key = { it.collection.id }) { content ->
                val inside = content.visible.any { it.entry.mangaId == workId }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            if (inside) model.removeWorks(content.collection.id, listOf(workId)) else model.addWorks(content.collection.id, listOf(workId))
                        }
                        .padding(horizontal = 12.dp),
                ) {
                    Checkbox(checked = inside, onCheckedChange = null, modifier = Modifier.padding(8.dp))
                    CollectionBadge(collectionIcon(content.collection), content.collection.color, size = 32)
                    Spacer(Modifier.width(10.dp))
                    Text(content.collection.name, modifier = Modifier.weight(1f))
                }
            }
            item {
                TextButton(onClick = { creating = true }, modifier = Modifier.padding(horizontal = 12.dp)) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Nueva colección manual con esta obra")
                }
            }
            item {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                    HorizontalDivider()
                    Spacer(Modifier.height(8.dp))
                    Text("Inteligentes", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Una obra está en una colección inteligente mientras cumpla sus condiciones; no se pone ni se quita desde aquí.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (smartIn.isEmpty()) Text("Ahora no está en ninguna.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
                    smartIn.forEach { Text("• " + it.collection.name, style = MaterialTheme.typography.bodyMedium) }
                    if (smartExcluded.isNotEmpty()) {
                        Text(
                            "Excluida a mano de: " + smartExcluded.joinToString(", ") { it.collection.name },
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }
        }
    }
    if (creating) {
        CollectionEditorDialog(
            target = EditorTarget.New(works = setOf(workId), onlyManual = true),
            onDismiss = { creating = false },
            onSave = { name, description, _, icon, color ->
                creating = false
                model.create(name, CollectionKind.MANUAL, description, icon, color, addWorks = setOf(workId), openAfter = false)
            },
        )
    }
}

/** Ficha › fila «Colecciones» (solo obras de la Biblioteca): en cuántas manuales está. */
@Composable
fun WorkCollectionsRow(manualCount: Int, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 10.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .testTag("work-collections-row"),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(12.dp)) {
            Icon(Icons.Outlined.CollectionsBookmark, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
            Text(
                when (manualCount) {
                    0 -> "Colecciones · Añadir a una colección"
                    1 -> "Colecciones · En 1 colección manual"
                    else -> "Colecciones · En $manualCount colecciones manuales"
                },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

package com.mangamanhwa.app.ui.tutorials

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.RocketLaunch
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mangamanhwa.app.data.SettingsRepository
import com.mangamanhwa.app.data.tutorials.TutorialBlock
import com.mangamanhwa.app.data.tutorials.TutorialCategory
import com.mangamanhwa.app.data.tutorials.TutorialIcon
import com.mangamanhwa.app.data.tutorials.TutorialProgress
import com.mangamanhwa.app.data.tutorials.TutorialTarget
import com.mangamanhwa.app.data.tutorials.TutorialTopic
import com.mangamanhwa.app.data.tutorials.Tutorials
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Icono de cada categoría (coherente con los de las pestañas y Ajustes). */
fun TutorialIcon.vector(): ImageVector = when (this) {
    TutorialIcon.START -> Icons.Outlined.RocketLaunch
    TutorialIcon.EXTENSIONS -> Icons.Outlined.Extension
    TutorialIcon.EXPLORE -> Icons.Outlined.Explore
    TutorialIcon.LIBRARY -> Icons.Outlined.CollectionsBookmark
    TutorialIcon.SOURCES -> Icons.Outlined.SwapHoriz
    TutorialIcon.READER -> Icons.AutoMirrored.Outlined.MenuBook
    TutorialIcon.DOWNLOADS -> Icons.Outlined.Download
    TutorialIcon.MAL -> Icons.Outlined.Sync
    TutorialIcon.CALENDAR -> Icons.Outlined.CalendarMonth
    TutorialIcon.BACKUP -> Icons.Outlined.Backup
    TutorialIcon.CUSTOMIZE -> Icons.Outlined.Palette
    TutorialIcon.TROUBLE -> Icons.AutoMirrored.Outlined.HelpOutline
}

/**
 * Centro de tutoriales (revisión v1.0.89 §16-19): categorías con icono y número de temas, búsqueda local,
 * progreso opcional (marcar y reiniciar) y cada tema con pasos, capturas reales y accesos a los ajustes.
 * Funciona sin conexión y usa los colores del tema elegido. [category]/[topic]: dónde empezar.
 */
@Composable
fun TutorialsScreen(
    settings: SettingsRepository,
    onBack: () -> Unit,
    onAction: (TutorialTarget) -> Unit,
    category: String? = null,
    topic: String? = null,
) {
    val done by settings.tutorialsDone.collectAsStateWithLifecycle(emptySet())
    val seen by settings.tutorialsSeen.collectAsStateWithLifecycle(emptyMap())
    // Temas completados que se rehicieron después (regla de mantenimiento): siguen completados, pero se señalan.
    val updated = remember(done, seen) { TutorialProgress.updated(Tutorials.topics, done, seen) }
    val scope = rememberCoroutineScope()
    var categoryId by rememberSaveable { mutableStateOf(category ?: topic?.let { Tutorials.topic(it)?.categoryId }) }
    var topicId by rememberSaveable { mutableStateOf(topic) }
    var query by rememberSaveable { mutableStateOf("") }
    // Un tema abierto desde la búsqueda vuelve a la búsqueda, no a su categoría.
    var fromSearch by rememberSaveable { mutableStateOf(false) }
    val currentTopic = topicId?.let { Tutorials.topic(it) }
    val currentCategory = categoryId?.let { Tutorials.category(it) }

    val back: () -> Unit = {
        when {
            currentTopic != null -> {
                topicId = null
                if (fromSearch) categoryId = null
                fromSearch = false
            }
            currentCategory != null -> categoryId = null
            else -> onBack()
        }
    }
    BackHandler(enabled = currentTopic != null || currentCategory != null) { back() }

    // Abrir un tema actualizado es volver a consultarlo: deja de señalarse (y sigue completado). El aviso de
    // qué cambió se mantiene mientras se lee (se mira lo guardado, no lo que la pantalla tenga ya cargado).
    var openedUpdated by remember(currentTopic?.id) { mutableStateOf(false) }
    LaunchedEffect(currentTopic?.id, currentTopic?.revision) {
        val topicNow = currentTopic ?: return@LaunchedEffect
        openedUpdated = TutorialProgress.isUpdated(topicNow, settings.tutorialsDone.first(), settings.tutorialsSeen.first())
        settings.markTutorialSeen(topicNow.id, topicNow.revision)
    }

    Surface(Modifier.fillMaxSize().testTag("tutorials"), color = MaterialTheme.colorScheme.background) {
        when {
            currentTopic != null -> TopicView(
                topic = currentTopic,
                category = Tutorials.category(currentTopic.categoryId)!!,
                done = currentTopic.id in done,
                updated = openedUpdated,
                onBack = back,
                onToggleDone = { value -> scope.launch { settings.setTutorialDone(currentTopic.id, value, currentTopic.revision) } },
                onOpen = { topicId = it.id },
                onAction = onAction,
            )
            currentCategory != null -> CategoryView(
                category = currentCategory,
                done = done,
                updated = updated,
                onBack = back,
                onOpen = { topicId = it.id; fromSearch = false },
            )
            else -> CenterView(
                done = done,
                updated = updated,
                query = query,
                onQuery = { query = it },
                onBack = back,
                onCategory = { categoryId = it.id },
                onTopic = { categoryId = it.categoryId; topicId = it.id; fromSearch = true },
                onReset = { scope.launch { settings.resetTutorials() } },
                onWelcome = { onAction(TutorialTarget.WELCOME) },
            )
        }
    }
}

@Composable
private fun Header(title: String, onBack: () -> Unit, backLabel: String = "Atrás") {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(start = 4.dp, top = 4.dp, end = 12.dp),
    ) {
        IconButton(onClick = onBack, modifier = Modifier.testTag("tutorials_back")) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = backLabel)
        }
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun IconBadge(icon: ImageVector, size: Int = 44) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(size.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size((size * 0.55f).dp))
    }
}

// ---- Centro ----

@Composable
private fun CenterView(
    done: Set<String>,
    updated: Set<String>,
    query: String,
    onQuery: (String) -> Unit,
    onBack: () -> Unit,
    onCategory: (TutorialCategory) -> Unit,
    onTopic: (TutorialTopic) -> Unit,
    onReset: () -> Unit,
    onWelcome: () -> Unit,
) {
    val total = Tutorials.topics.size
    val completed = Tutorials.topics.count { it.id in done }
    var confirmReset by remember { mutableStateOf(false) }
    val hits = remember(query) { Tutorials.search(query) }
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize().navigationBarsPadding().testTag("tutorials_center"),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                Header("Tutoriales y ayuda", onBack)
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconBadge(Icons.Outlined.School, 48)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Aprende a usar Shiori", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text(
                                    "$total temas en ${Tutorials.categories.size} categorías. Funcionan sin conexión.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        // Progreso opcional: no bloquea nada.
                        Text(
                            "Completados: $completed de $total",
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.testTag("tutorials_progress"),
                        )
                        LinearProgressIndicator(
                            progress = { if (total == 0) 0f else completed / total.toFloat() },
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp).height(6.dp).clip(RoundedCornerShape(3.dp)),
                        )
                        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = onWelcome, modifier = Modifier.testTag("tutorials_welcome")) { Text("Ver la bienvenida") }
                            if (completed > 0) {
                                TextButton(onClick = { confirmReset = true }, modifier = Modifier.testTag("tutorials_reset")) {
                                    Icon(Icons.Outlined.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Reiniciar progreso")
                                }
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = onQuery,
                    singleLine = true,
                    placeholder = { Text("Buscar en los tutoriales") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = if (query.isNotEmpty()) {
                        { IconButton(onClick = { onQuery("") }) { Icon(Icons.Default.Clear, contentDescription = "Borrar búsqueda") } }
                    } else {
                        null
                    },
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp).testTag("tutorial_search"),
                )
            }
        }
        if (query.isNotBlank()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    if (hits.isEmpty()) "Ningún tema contiene «${query.trim()}»." else "${hits.size} ${if (hits.size == 1) "tema" else "temas"}",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(hits, key = { it.topic.id }, span = { GridItemSpan(maxLineSpan) }) { hit ->
                TopicRow(hit.topic, done = hit.topic.id in done, updated = hit.topic.id in updated, subtitle = "${hit.category.title} · ${hit.topic.summary}", onClick = { onTopic(hit.topic) })
            }
        } else {
            if (updated.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }, key = "updated_header") {
                    Column(Modifier.testTag("tutorials_updated")) {
                        Text("Actualizados desde que los completaste", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text(
                            "Shiori cambió y estos temas se rehicieron. Siguen contando como completados.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                items(Tutorials.topics.filter { it.id in updated }, key = { "u_" + it.id }, span = { GridItemSpan(maxLineSpan) }) { t ->
                    TopicRow(t, done = true, updated = true, subtitle = "${Tutorials.category(t.categoryId)?.title.orEmpty()} · ${t.changes ?: t.summary}", onClick = { onTopic(t) })
                }
            }
            items(Tutorials.categories, key = { it.id }) { c ->
                CategoryCard(c, c.topics.count { it.id in done }, c.topics.count { it.id in updated }, onClick = { onCategory(c) })
            }
        }
    }
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("¿Reiniciar el progreso?") },
            text = { Text("Los temas volverán a aparecer como pendientes. No cambia nada más de Shiori.") },
            confirmButton = { TextButton(onClick = { confirmReset = false; onReset() }) { Text("Reiniciar") } },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun CategoryCard(category: TutorialCategory, completed: Int, updated: Int, onClick: () -> Unit) {
    val total = category.topics.size
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier.fillMaxWidth().heightIn(min = 150.dp).testTag("tutorial_category_${category.id}"),
    ) {
        Column(Modifier.padding(14.dp)) {
            IconBadge(category.icon.vector())
            Spacer(Modifier.height(10.dp))
            Text(category.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                "$total temas",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (completed > 0) {
                Text(
                    if (completed == total) "Todo completado" else "$completed completados",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            if (updated > 0) {
                Text(
                    if (updated == 1) "1 actualizado" else "$updated actualizados",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
        }
    }
}

@Composable
private fun TopicRow(topic: TutorialTopic, done: Boolean, subtitle: String, updated: Boolean = false, number: Int? = null, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 12.dp, vertical = 12.dp)
            .testTag("tutorial_topic_${topic.id}"),
    ) {
        if (done) {
            Icon(Icons.Default.CheckCircle, contentDescription = "Completado", tint = MaterialTheme.colorScheme.primary)
        } else if (number != null) {
            Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                Text("$number", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            Icon(Icons.Outlined.RadioButtonUnchecked, contentDescription = "Pendiente", tint = MaterialTheme.colorScheme.outline)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(topic.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f, fill = false))
                if (updated) UpdatedBadge(Modifier.padding(start = 6.dp))
            }
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.outline)
    }
}

/** Señal de un tema rehecho después de completarlo. */
@Composable
private fun UpdatedBadge(modifier: Modifier = Modifier) {
    Text(
        "Actualizado",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onTertiaryContainer,
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.tertiaryContainer)
            .padding(horizontal = 6.dp, vertical = 2.dp)
            .testTag("tutorial_updated_badge"),
    )
}

// ---- Categoría ----

@Composable
private fun CategoryView(category: TutorialCategory, done: Set<String>, updated: Set<String>, onBack: () -> Unit, onOpen: (TutorialTopic) -> Unit) {
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize().navigationBarsPadding().testTag("tutorial_category_view"),
    ) {
        item {
            Header(category.title, onBack, "Volver a Tutoriales")
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
                IconBadge(category.icon.vector(), 52)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(category.description, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "${category.topics.size} temas · ${category.topics.count { it.id in done }} completados",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        itemsIndexed(category.topics, key = { _, t -> t.id }) { i, t ->
            TopicRow(t, done = t.id in done, updated = t.id in updated, subtitle = t.summary, number = i + 1, onClick = { onOpen(t) })
        }
    }
}

// ---- Tema ----

@Composable
private fun TopicView(
    topic: TutorialTopic,
    category: TutorialCategory,
    done: Boolean,
    updated: Boolean,
    onBack: () -> Unit,
    onToggleDone: (Boolean) -> Unit,
    onOpen: (TutorialTopic) -> Unit,
    onAction: (TutorialTarget) -> Unit,
) {
    val index = category.topics.indexOfFirst { it.id == topic.id }
    val previous = category.topics.getOrNull(index - 1)
    val next = category.topics.getOrNull(index + 1)
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize().navigationBarsPadding().testTag("tutorial_topic_view"),
    ) {
        item(key = "header") {
            Header(category.title, onBack, "Volver a ${category.title}")
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                IconBadge(category.icon.vector(), 36)
                Spacer(Modifier.width(10.dp))
                Text(
                    "Tema ${index + 1} de ${category.topics.size}",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Text(topic.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
            Text(topic.summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (updated && topic.changes != null) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp).testTag("tutorial_changes"),
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text("Actualizado desde que lo completaste", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onTertiaryContainer)
                        Text(topic.changes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onTertiaryContainer)
                    }
                }
            }
        }
        items(topic.blocks.size, key = { "b$it" }) { i -> Block(topic.blocks[i], onAction) }
        item(key = "footer") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                if (done) {
                    OutlinedButton(onClick = { onToggleDone(false) }, modifier = Modifier.fillMaxWidth().testTag("tutorial_done")) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text("Completado · marcar como pendiente")
                    }
                } else {
                    Button(onClick = { onToggleDone(true) }, modifier = Modifier.fillMaxWidth().testTag("tutorial_done")) {
                        Text("Marcar como completado")
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    if (previous != null) {
                        OutlinedButton(onClick = { onOpen(previous) }, modifier = Modifier.weight(1f).testTag("tutorial_previous")) {
                            Text("Anterior", maxLines = 1)
                        }
                    }
                    if (next != null) {
                        FilledTonalButton(onClick = { onOpen(next) }, modifier = Modifier.weight(1f).testTag("tutorial_next")) {
                            Text("Siguiente tema", maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Block(block: TutorialBlock, onAction: (TutorialTarget) -> Unit) {
    when (block) {
        is TutorialBlock.Paragraph -> Text(block.text, style = MaterialTheme.typography.bodyLarge)
        is TutorialBlock.Steps -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            block.items.forEachIndexed { i, step ->
                Row {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.size(26.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
                    ) {
                        Text("${i + 1}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimary)
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(step, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).padding(top = 2.dp))
                }
            }
        }
        is TutorialBlock.Tip -> Note(Icons.Outlined.Lightbulb, block.text, MaterialTheme.colorScheme.primary)
        is TutorialBlock.Warning -> Note(Icons.Outlined.WarningAmber, block.text, MaterialTheme.colorScheme.error)
        is TutorialBlock.Image -> Screenshot(block)
        is TutorialBlock.Action -> FilledTonalButton(
            onClick = { onAction(block.target) },
            modifier = Modifier.testTag("tutorial_action_${block.target.name}"),
        ) {
            Text(block.target.label)
            Spacer(Modifier.width(4.dp))
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun Note(icon: ImageVector, text: String, accent: androidx.compose.ui.graphics.Color) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(accent.copy(alpha = 0.10f))
            .border(BorderStroke(1.dp, accent.copy(alpha = 0.35f)), RoundedCornerShape(12.dp))
            .padding(12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = accent)
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}

/** Proporción de las capturas de pantalla completa (ancho / alto), para reservar su hueco al cargar. */
private const val PLACEHOLDER_RATIO = 540f / 1171f

/** Ruta de una captura dentro del APK. */
fun tutorialImagePath(name: String) = "tutorials/$name.webp"

/** Captura real de la app (incluida en el APK: se ve sin conexión). Tocarla la amplía. */
@Composable
private fun Screenshot(image: TutorialBlock.Image) {
    val context = LocalContext.current
    // null: cargando; Result con null: no se pudo leer (no se muestra nada).
    val loaded by produceState<Result<ImageBitmap?>?>(null, image.name) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                context.assets.open(tutorialImagePath(image.name)).use { BitmapFactory.decodeStream(it) }?.asImageBitmap()
            }
        }
    }
    var zoom by remember { mutableStateOf(false) }
    val state = loaded
    // Que no se pudo leer: no se muestra nada.
    if (state != null && state.getOrNull() == null) return
    val bmp = state?.getOrNull()
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
        if (bmp == null) {
            // Mientras se lee, el hueco ya ocupa lo que ocupará la captura: lo de debajo no salta al aparecer.
            Box(
                Modifier.fillMaxWidth(0.72f).aspectRatio(PLACEHOLDER_RATIO).clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            )
        } else {
            Image(
                bmp,
                contentDescription = image.caption,
                modifier = Modifier
                    .fillMaxWidth(0.72f)
                    .aspectRatio(bmp.width / bmp.height.toFloat())
                    .clip(RoundedCornerShape(16.dp))
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
                    .clickable { zoom = true }
                    .testTag("tutorial_image_${image.name}"),
            )
        }
        Text(
            image.caption,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
    if (zoom && bmp != null) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { zoom = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.9f)).clickable { zoom = false }, contentAlignment = Alignment.Center) {
                Image(bmp, contentDescription = image.caption, modifier = Modifier.fillMaxWidth(0.94f).aspectRatio(bmp.width / bmp.height.toFloat()))
            }
        }
    }
}

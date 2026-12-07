package com.mangamanhwa.app.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.SingletonImageLoader
import com.mangamanhwa.app.BuildConfig
import com.mangamanhwa.app.data.ReaderMode
import com.mangamanhwa.app.data.ReadingStatus
import com.mangamanhwa.app.data.Settings
import com.mangamanhwa.app.data.SettingsRepository
import com.mangamanhwa.app.data.backup.BackupManager
import com.mangamanhwa.app.ui.update.UpdateViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(
    settingsRepository: SettingsRepository,
    updateViewModel: UpdateViewModel,
    onOpenExtensions: () -> Unit = {},
    backupManager: BackupManager? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by settingsRepository.settings.collectAsStateWithLifecycle(Settings())
    val updateState by updateViewModel.state.collectAsStateWithLifecycle()
    var cacheSize by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(Unit) {
        cacheSize = withContext(Dispatchers.IO) { context.cacheDir.walkBottomUp().filter { it.isFile }.sumOf { it.length() } }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        Section("Lector")
        Text(
            "Modo de lectura por defecto",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        ReaderMode.entries.forEach { mode ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { scope.launch { settingsRepository.setReaderMode(mode) } }
                    .padding(horizontal = 8.dp),
            ) {
                RadioButton(selected = settings.readerMode == mode, onClick = null, modifier = Modifier.padding(8.dp))
                Column {
                    Text(mode.label)
                    if (mode == ReaderMode.AUTO) {
                        Text(
                            "Manga: páginas de derecha a izquierda · Manhwa/Manhua: scroll vertical",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        SwitchRow(
            title = "Ahorro de datos",
            subtitle = "Imágenes comprimidas: cargan antes y ocupan menos, con algo menos de calidad.",
            checked = settings.dataSaver,
            onChange = { scope.launch { settingsRepository.setDataSaver(it) } },
        )

        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Section("Biblioteca")
        var orderDialog by remember { mutableStateOf(false) }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { orderDialog = true }
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text("Orden de las secciones")
                Text(
                    settings.statusOrder.joinToString(" · ") { it.label },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
        }
        if (orderDialog) {
            StatusOrderDialog(
                initial = settings.statusOrder,
                onDismiss = { orderDialog = false },
                onSave = {
                    orderDialog = false
                    scope.launch { settingsRepository.setStatusOrder(it) }
                },
            )
        }
        SwitchRow(
            title = "Avisar de capítulos nuevos",
            subtitle = "Revisa cada 6 horas tu biblioteca y envía una notificación si hay capítulos nuevos.",
            checked = settings.notifyNewChapters,
            onChange = { scope.launch { settingsRepository.setNotifyNewChapters(it) } },
        )

        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Section("Explorar")
        SwitchRow(
            title = "Mostrar obras incompletas",
            subtitle = "Obras a las que MangaDex les retiró casi todos los capítulos en español " +
                "(p. ej. solo quedan del 115 al 122). Las que no tienen ninguno nunca se muestran.",
            checked = settings.showIncomplete,
            onChange = { scope.launch { settingsRepository.setShowIncomplete(it) } },
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenExtensions)
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text("Extensiones")
                Text(
                    "Añade fuentes compatibles con Mihon (solo en español)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
        }

        if (backupManager != null) {
            val backup = rememberBackupActions(backupManager)
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Section("Copia de seguridad")
            ActionRow(
                "Crear copia de seguridad",
                "Biblioteca, progreso, historial, estadísticas, ajustes, repositorios (con favoritos), " +
                    "extensiones e idiomas, en un archivo que tú guardas.",
                backup.exportFull,
            )
            ActionRow(
                "Restaurar copia de seguridad",
                "Une la copia con lo que ya tienes (de cada cosa se queda lo más reciente) y vuelve a instalar " +
                    "tus extensiones desde sus repositorios, comprobando sus firmas.",
                backup.importFull,
            )
            ActionRow(
                "Exportar fuentes",
                "Solo repositorios, extensiones instaladas e idiomas, para configurar otro móvil.",
                backup.exportSources,
            )
            ActionRow("Importar fuentes", "Añade los repositorios e instala las extensiones de un archivo de fuentes.", backup.importSources)
            Text(
                "Además, si tienes activada la copia de seguridad de Google en tu móvil, Android guarda todo esto " +
                    "solo y lo recupera al reinstalar Shiori; las extensiones se vuelven a descargar solas.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }

        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Section("Almacenamiento")
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            SingletonImageLoader.get(context).diskCache?.clear()
                            SingletonImageLoader.get(context).memoryCache?.clear()
                        }
                        cacheSize = withContext(Dispatchers.IO) {
                            context.cacheDir.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
                        }
                    }
                }
                .padding(16.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text("Borrar caché de imágenes")
                Text(
                    "Usado: ${cacheSize?.let(::formatBytes) ?: "…"} (máx. 200 MB, se limpia solo)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Section("Actualizaciones")
        SwitchRow(
            title = "Buscar actualizaciones al abrir",
            subtitle = "Avisa cuando hay una versión nueva en GitHub.",
            checked = settings.checkUpdates,
            onChange = { scope.launch { settingsRepository.setCheckUpdates(it) } },
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = !updateState.checking) { updateViewModel.checkNow() }
                .padding(16.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text("Buscar actualizaciones ahora")
                Text(
                    updateState.message ?: "Versión instalada: ${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (updateState.checking) CircularProgressIndicator(Modifier.padding(start = 8.dp))
        }

        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Section("Acerca de")
        Text(
            "Catálogo, portadas y capítulos de MangaDex (mangadex.org). Las traducciones son obra de sus " +
                "grupos de scanlation, que aparecen en cada capítulo. App personal, sin anuncios ni fines comerciales.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
        )
    }
}

/** Elegir en qué orden salen las secciones de la biblioteca (Leyendo, Pausado, ...). */
@Composable
private fun StatusOrderDialog(
    initial: List<ReadingStatus>,
    onDismiss: () -> Unit,
    onSave: (List<ReadingStatus>) -> Unit,
) {
    var order by remember { mutableStateOf(initial) }
    fun move(from: Int, to: Int) {
        if (to !in order.indices) return
        order = order.toMutableList().apply { add(to, removeAt(from)) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Orden de las secciones") },
        text = {
            Column {
                order.forEachIndexed { index, status ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${index + 1}.", modifier = Modifier.padding(end = 8.dp))
                        Text(status.label, modifier = Modifier.weight(1f))
                        IconButton(onClick = { move(index, index - 1) }, enabled = index > 0) {
                            Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Subir ${status.label}")
                        }
                        IconButton(onClick = { move(index, index + 1) }, enabled = index < order.lastIndex) {
                            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Bajar ${status.label}")
                        }
                    }
                }
                TextButton(onClick = { order = ReadingStatus.DEFAULT_ORDER }) { Text("Restablecer") }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(order) }) { Text("Guardar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun Section(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
    )
}

@Composable
private fun ActionRow(title: String, subtitle: String, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text(title)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) }
            .padding(16.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
    bytes >= 1024 -> "%d KB".format(bytes / 1024)
    else -> "$bytes B"
}

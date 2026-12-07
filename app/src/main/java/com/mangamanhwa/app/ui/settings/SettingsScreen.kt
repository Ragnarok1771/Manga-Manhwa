package com.mangamanhwa.app.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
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
import com.mangamanhwa.app.data.Settings
import com.mangamanhwa.app.data.SettingsRepository
import com.mangamanhwa.app.ui.update.UpdateViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(
    settingsRepository: SettingsRepository,
    updateViewModel: UpdateViewModel,
    onOpenExtensions: () -> Unit = {},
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

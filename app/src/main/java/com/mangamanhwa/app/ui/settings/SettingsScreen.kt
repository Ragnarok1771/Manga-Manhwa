package com.mangamanhwa.app.ui.settings

import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import com.mangamanhwa.app.ui.theme.ColorPickerDialog
import com.mangamanhwa.app.ui.theme.THEME_PRESETS
import com.mangamanhwa.app.ui.theme.ThemeColor
import com.mangamanhwa.app.ui.theme.ThemeColors
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material.icons.outlined.Sync
import com.mangamanhwa.app.data.mal.MalSync
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.material.icons.outlined.School
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.SingletonImageLoader
import com.mangamanhwa.app.BuildConfig
import com.mangamanhwa.app.data.ReaderMode
import com.mangamanhwa.app.data.ReadingStatus
import com.mangamanhwa.app.data.Settings
import com.mangamanhwa.app.data.SettingsRepository
import com.mangamanhwa.app.data.backup.BackupFile
import com.mangamanhwa.app.data.backup.BackupManager
import com.mangamanhwa.app.ui.components.AdultGateDialog
import com.mangamanhwa.app.ui.update.UpdateViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/** Secciones de Ajustes (cada una es una pantalla propia, para encontrar todo más fácil). */
/** Nombres de las páginas de Ajustes (los accesos de los tutoriales deben existir). */
internal val SETTINGS_PAGE_NAMES: List<String> get() = SettingsPage.entries.map { it.name }

/** Página de Ajustes que se pide abrir desde fuera (los tutoriales). Se consume al abrirla. */
object SettingsRequests {
    val page = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
}

private enum class SettingsPage(val title: String, val subtitle: String, val icon: ImageVector) {
    APPEARANCE("Apariencia", "Colores de toda la app, con rueda de color", Icons.Outlined.Palette),
    READER("Lector", "Modo de lectura, capítulos leídos y ahorro de datos", Icons.AutoMirrored.Outlined.MenuBook),
    LIBRARY("Biblioteca", "Orden de las secciones, avisos de capítulos y pesos de las valoraciones", Icons.Outlined.CollectionsBookmark),
    CALENDAR("Calendario y avisos", "Qué obras se siguen, fechas estimadas y frecuencia el día previsto", Icons.Outlined.CalendarMonth),
    DOWNLOADS("Descargas", "Capítulos guardados para leer sin internet", Icons.Outlined.Download),
    AUTO_DOWNLOADS("Descargas automáticas", "Modalidad y conexión de las obras que la tengan activada", Icons.Outlined.DownloadForOffline),
    MAL("MyAnimeList", "Sincroniza tu lista de lectura", Icons.Outlined.Sync),
    EXPLORE("Explorar y fuentes", "Extensiones, contenido +18 y obras incompletas", Icons.Outlined.Explore),
    BACKUP("Copias de seguridad", "Automáticas, restaurar, exportar e importar", Icons.Outlined.Backup),
    STORAGE("Almacenamiento", "Caché de imágenes y espacio de las descargas", Icons.Outlined.Storage),
    UPDATES("Actualizaciones", "Versión de Shiori", Icons.Outlined.SystemUpdate),
    ABOUT("Acerca de", "Fuentes y créditos", Icons.Outlined.Info),
}

@Composable
fun SettingsScreen(
    settingsRepository: SettingsRepository,
    updateViewModel: UpdateViewModel,
    onOpenExtensions: () -> Unit = {},
    backupManager: BackupManager? = null,
    onOpenDownloads: () -> Unit = {},
    malSync: MalSync? = null,
    autoDownloads: com.mangamanhwa.app.data.download.AutoDownloads? = null,
    /** Fuentes de las extensiones activadas (para elegir proveedores principales, secundarios o excluidos). */
    searchSources: kotlinx.coroutines.flow.Flow<List<com.mangamanhwa.app.data.extensions.SourceInfo>> = kotlinx.coroutines.flow.flowOf(emptyList()),
    onOpenTutorials: () -> Unit = {},
) {
    var pageName by rememberSaveable { mutableStateOf<String?>(null) }
    // Un tutorial pidió abrir una página concreta («Abrir Ajustes › Lector»).
    androidx.compose.runtime.LaunchedEffect(Unit) {
        SettingsRequests.page.collect { requested ->
            if (requested != null && SettingsPage.entries.any { it.name == requested }) pageName = requested
            if (requested != null) SettingsRequests.page.value = null
        }
    }
    val page = pageName?.let { n -> SettingsPage.entries.firstOrNull { it.name == n } }
    BackHandler(enabled = page != null) { pageName = null }
    val settings by settingsRepository.settings.collectAsStateWithLifecycle(Settings())

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        if (page == null) {
            // Tutoriales y ayuda: el mismo acceso que el birrete de Inicio (revisión v1.0.89 §16).
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenTutorials)
                    .testTag("settings_tutorials")
                    .padding(horizontal = 16.dp, vertical = 14.dp),
            ) {
                Icon(Icons.Outlined.School, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text("Tutoriales y ayuda", style = MaterialTheme.typography.titleMedium)
                    Text("Aprende a usar cada parte de Shiori, paso a paso", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
            }
            SettingsPage.entries.forEach { p ->
                if (p == SettingsPage.BACKUP && backupManager == null) return@forEach
                if (p == SettingsPage.MAL && malSync == null) return@forEach
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { if (p == SettingsPage.DOWNLOADS) onOpenDownloads() else pageName = p.name }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                ) {
                    Icon(p.icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.title, style = MaterialTheme.typography.titleMedium)
                        Text(p.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                }
            }
            return@Column
        }

        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp, top = 4.dp)) {
            IconButton(onClick = { pageName = null }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver a Ajustes")
            }
            Text(page.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        when (page) {
            SettingsPage.APPEARANCE -> AppearancePage(settings, settingsRepository)
            SettingsPage.READER -> ReaderPage(settings, settingsRepository)
            SettingsPage.LIBRARY -> LibraryPage(settings, settingsRepository)
            SettingsPage.CALENDAR -> CalendarPage(settings, settingsRepository)
            SettingsPage.EXPLORE -> ExplorePage(settings, settingsRepository, onOpenExtensions, searchSources)
            SettingsPage.BACKUP -> backupManager?.let { BackupPage(settings, settingsRepository, it) }
            SettingsPage.STORAGE -> StoragePage(onOpenDownloads, settings.prefetch.cacheMb)
            SettingsPage.DOWNLOADS -> Unit
            SettingsPage.AUTO_DOWNLOADS -> AutoDownloadsPage(settings, settingsRepository, autoDownloads)
            SettingsPage.MAL -> malSync?.let { MalPage(it, settings, settingsRepository) }
            SettingsPage.UPDATES -> UpdatesPage(settings, settingsRepository, updateViewModel)
            SettingsPage.ABOUT -> Text(
                "Catálogo, portadas y capítulos de MangaDex (mangadex.org) y de las extensiones que tú añadas. " +
                    "Las traducciones son obra de sus grupos de scanlation, que aparecen en cada capítulo. " +
                    "El motor de extensiones adapta código de Mihon (licencia Apache 2.0). " +
                    "App personal, sin anuncios ni fines comerciales.\n\nVersión ${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

@Composable
private fun ReaderPage(settings: Settings, repo: SettingsRepository) {
    val scope = rememberCoroutineScope()
    Section("Modo de lectura por defecto")
    ReaderMode.entries.forEach { mode ->
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { scope.launch { repo.setReaderMode(mode) } }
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
    // M2 §22: los demás ajustes del lector, generales (los mismos que la hoja del lector, nivel «General»).
    var readerSheet by remember { mutableStateOf(false) }
    ActionRow(
        "Doble página, ajuste, orientación, brillo y pantalla completa",
        "Ahora: ${settings.reader.doublePage.label.lowercase()} · ${settings.reader.fit.label.lowercase()} · " +
            "${settings.reader.orientation.label.lowercase()} · brillo ${if (settings.reader.brightness == null) "del sistema" else "propio"}",
    ) { readerSheet = true }
    if (readerSheet) {
        val layers by androidx.compose.runtime.produceState(com.mangamanhwa.app.data.ReaderPrefLayers(), settings) {
            value = repo.readerLayers(emptyList())
        }
        com.mangamanhwa.app.ui.reader.ReaderSettingsSheet(
            layers = layers,
            autoReason = null,
            onSet = { option, value, _ -> scope.launch { repo.setReaderOption(option, value) } },
            onPreviewBrightness = {},
            onDismiss = { readerSheet = false },
            generalOnly = true,
        )
    }
    HorizontalDivider(Modifier.padding(vertical = 8.dp))
    Section("Marcar capítulos como leídos")
    com.mangamanhwa.app.data.CompletionMode.entries.forEach { mode ->
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { scope.launch { repo.setCompletion(mode) } }
                .padding(horizontal = 8.dp),
        ) {
            RadioButton(selected = settings.completion == mode, onClick = null, modifier = Modifier.padding(8.dp))
            Column(Modifier.padding(vertical = 6.dp)) {
                Text(mode.label)
                Text(mode.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    HorizontalDivider(Modifier.padding(vertical = 8.dp))
    Section("Precargar capítulos siguientes")
    com.mangamanhwa.app.data.PrefetchOptions.CHAPTER_OPTIONS.forEach { count ->
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { scope.launch { repo.setPrefetchChapters(count) } }
                .padding(horizontal = 8.dp),
        ) {
            RadioButton(selected = settings.prefetch.chapters == count, onClick = null, modifier = Modifier.padding(8.dp))
            Text(
                when (count) {
                    0 -> "Desactivada"
                    1 -> "El siguiente capítulo (recomendado)"
                    else -> "Los 2 capítulos siguientes"
                },
            )
        }
    }
    Text(
        "Se prepara mientras lees, sin quitar prioridad a la página actual. Los avisos se saltan y los capítulos " +
            "descargados no se vuelven a pedir.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )
    SwitchRow(
        title = "Precargar solo con Wi-Fi",
        subtitle = "Con datos móviles solo se carga lo que estás leyendo.",
        checked = settings.prefetch.wifiOnly,
        onChange = { scope.launch { repo.setPrefetchWifiOnly(it) } },
    )
    var cacheDialog by remember { mutableStateOf(false) }
    ActionRow(
        "Caché temporal de imágenes",
        "${settings.prefetch.cacheMb} MB · aparte de las descargas (que nunca se borran solas). Se aplica al volver a abrir la app.",
    ) { cacheDialog = true }
    if (cacheDialog) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { cacheDialog = false },
            title = { Text("Caché temporal de imágenes") },
            text = {
                Column {
                    com.mangamanhwa.app.data.PrefetchOptions.CACHE_OPTIONS.forEach { mb ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { scope.launch { repo.setReaderCacheMb(mb) }; cacheDialog = false },
                        ) {
                            RadioButton(selected = settings.prefetch.cacheMb == mb, onClick = null, modifier = Modifier.padding(8.dp))
                            Text(if (mb >= 1000) "${mb / 1000} GB" else "$mb MB")
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { cacheDialog = false }) { Text("Cerrar") } },
        )
    }
    HorizontalDivider(Modifier.padding(vertical = 8.dp))
    SwitchRow(
        title = "Ahorro de datos",
        subtitle = "Imágenes comprimidas: cargan antes y ocupan menos, con algo menos de calidad.",
        checked = settings.dataSaver,
        onChange = { scope.launch { repo.setDataSaver(it) } },
    )
}

@Composable
internal fun AutoDownloadsPage(settings: Settings, repo: SettingsRepository, auto: com.mangamanhwa.app.data.download.AutoDownloads?) {
    val scope = rememberCoroutineScope()
    val works by (auto?.observeAll() ?: kotlinx.coroutines.flow.flowOf(emptyList()))
        .collectAsStateWithLifecycle(emptyList())
    Text(
        "Se activa obra por obra con el botón de descarga automática de su ficha (junto al orden de los " +
            "capítulos). Ahora está activada en ${works.size} ${if (works.size == 1) "obra" else "obras"}.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
    Section("Modalidad")
    com.mangamanhwa.app.data.download.AutoDownloadMode.entries.forEach { mode ->
        RadioRow(mode.label, mode.description, settings.autoDownloadMode == mode) {
            if (settings.autoDownloadMode != mode) {
                scope.launch {
                    repo.setAutoDownloadMode(mode)
                    runCatching { auto?.modeChanged() }
                }
            }
        }
    }
    HorizontalDivider(Modifier.padding(vertical = 8.dp))
    SwitchRow(
        title = "Solo con Wi-Fi",
        subtitle = if (settings.autoDownloadWifiOnly) {
            "Sin Wi-Fi las descargas automáticas se pausan y siguen al volver. Nunca usan datos móviles."
        } else {
            "También con datos móviles."
        },
        checked = settings.autoDownloadWifiOnly,
        onChange = { on ->
            scope.launch {
                repo.setAutoDownloadWifiOnly(on)
                runCatching { auto?.connectionChanged(on) }
            }
        },
    )
    Text(
        "Se descargan solo capítulos del cómic de la fuente elegida en cada obra: sin avisos, anuncios, " +
            "capítulos de novela ni repetidos. Lo nuevo se descarga cuando Shiori lo detecta (revisión " +
            "periódica, actualizar la Biblioteca o abrir la ficha), no al instante. Si borras a mano un " +
            "capítulo descargado, no se vuelve a descargar solo. Las descargas no se borran al leerlas.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

/** Calendario y avisos (M1.1 §24): qué obras se siguen y cada cuánto se comprueban. */
@Composable
internal fun CalendarPage(settings: Settings, repo: SettingsRepository) {
    val scope = rememberCoroutineScope()
    val t = settings.tracking
    Text(
        "Se siguen las obras en Leyendo. Las Completadas y Abandonadas nunca, y tampoco las que terminaron " +
            "de publicarse con la traducción completa. Excluir una obra no borra nada ni toca MyAnimeList " +
            "ni su descarga automática.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
    Section("Obras que se siguen")
    SwitchRow(
        title = "Incluir obras en pausa",
        subtitle = "Salen en el Calendario y se avisa de sus capítulos nuevos.",
        checked = t.includePaused,
        onChange = { scope.launch { repo.setCalendarIncludePaused(it) } },
    )
    SwitchRow(
        title = "Incluir Plan para leer",
        subtitle = "Salen en el Calendario y se avisa de sus capítulos nuevos (desactivado de serie).",
        checked = t.includePlanned,
        onChange = { scope.launch { repo.setCalendarIncludePlanned(it) } },
    )
    Section("Detección")
    SwitchRow(
        title = "Mirar en otras fuentes vinculadas",
        subtitle = "El día previsto o con retraso, si la fuente activa no tiene el capítulo, se mira en hasta 3 " +
            "fuentes ya vinculadas y compatibles de la obra (como mucho cada 6 horas). Se avisa diciendo dónde " +
            "está; nunca se cambia de fuente ni se descarga de ella.",
        checked = t.altSources,
        onChange = { scope.launch { repo.setCalendarAltSources(it) } },
    )
    SwitchRow(
        title = "Mostrar fechas estimadas",
        subtitle = "Las obras con ritmo estimado o provisional salen en su día con esa marca. " +
            "Desactivado, solo salen las de patrón habitual o puestas a mano.",
        checked = t.showEstimated,
        onChange = { scope.launch { repo.setCalendarShowEstimated(it) } },
    )
    Section("Estado de publicación")
    SwitchRow(
        title = "Consultar MangaUpdates",
        subtitle = "Catálogo público, sin cuenta: si la obra está en publicación, terminada, en hiatus o " +
            "cancelada, además de MyAnimeList (si está vinculada). Se guarda una semana y se consulta poco a poco. " +
            "Si no coinciden, queda «Pendiente de confirmar». AniList no se consulta: sus condiciones exigen su autorización.",
        checked = t.catalogs,
        onChange = { scope.launch { repo.setCalendarCatalogs(it) } },
    )
    Section("Frecuencia el día previsto")
    com.mangamanhwa.app.data.calendar.TrackingPrefs.EXPECTED_DAY_OPTIONS.forEach { hours ->
        RadioRow(
            if (hours == 1) "Cada hora" else "Cada $hours horas",
            when (hours) {
                1 -> "Lo más pronto posible (más consumo de batería y datos)."
                3 -> "Equilibrado (de serie)."
                else -> "Igual que los demás días."
            },
            t.expectedDayHours == hours,
        ) { scope.launch { repo.setCalendarExpectedDayHours(hours) } }
    }
    Text(
        "Los demás días: cada 6 horas. En hiatus o entre temporadas: una vez al día. Android decide la hora " +
            "exacta (con batería baja o sin conexión puede retrasarlo): no se garantiza una hora concreta. " +
            "Actualizar la Biblioteca a mano revisa todas las obras.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
    HorizontalDivider(Modifier.padding(vertical = 8.dp))
    SwitchRow(
        title = "Avisar de capítulos nuevos",
        subtitle = "Notificación de Android al detectar capítulos nuevos de las obras que se siguen. Una fecha " +
            "prevista nunca avisa por sí sola: solo un capítulo que de verdad ha salido.",
        checked = settings.notifyNewChapters,
        onChange = { scope.launch { repo.setNotifyNewChapters(it) } },
    )
}

@Composable
private fun LibraryPage(settings: Settings, repo: SettingsRepository) {
    val scope = rememberCoroutineScope()
    var orderDialog by remember { mutableStateOf(false) }
    ActionRow("Orden de las secciones", settings.statusOrder.joinToString(" · ") { it.label }) { orderDialog = true }
    if (orderDialog) {
        StatusOrderDialog(
            initial = settings.statusOrder,
            onDismiss = { orderDialog = false },
            onSave = {
                orderDialog = false
                scope.launch { repo.setStatusOrder(it) }
            },
        )
    }
    SwitchRow(
        title = "Avisar de capítulos nuevos",
        subtitle = "Envía una notificación cuando Shiori detecta capítulos nuevos de las obras que sigue el Calendario (Ajustes › Calendario y avisos).",
        checked = settings.notifyNewChapters,
        onChange = { scope.launch { repo.setNotifyNewChapters(it) } },
    )
    Section("Visualización")
    // También se puede cambiar desde la propia biblioteca; se recuerda y va en las copias de seguridad.
    com.mangamanhwa.app.data.LibraryLayout.entries.forEach { layout ->
        RadioRow(layout.label, null, settings.libraryLayout == layout) { scope.launch { repo.setLibraryLayout(layout) } }
    }
    Section("Valoraciones")
    // M3 §17: pesos de la valoración avanzada. Las valoraciones ya guardadas conservan los suyos.
    val weights = com.mangamanhwa.app.data.ratings.RatingWeights.decode(settings.ratingWeights)
        ?: com.mangamanhwa.app.data.ratings.RatingWeights.DEFAULT
    var weightsDialog by remember { mutableStateOf(false) }
    ActionRow(
        "Pesos de la valoración avanzada" + if (weights.isDefault) " (originales)" else " (cambiados)",
        com.mangamanhwa.app.data.ratings.RatingCriterion.entries.joinToString(" · ") { "${it.label} ${weights.of(it)} %" },
    ) { weightsDialog = true }
    if (weightsDialog) {
        com.mangamanhwa.app.ui.ratings.WeightsDialog(
            current = weights,
            preview = null,
            previewBefore = null,
            onSave = { w ->
                weightsDialog = false
                scope.launch { repo.setRatingWeights(if (w.isDefault) null else w.encode()) }
            },
            onDismiss = { weightsDialog = false },
        )
    }
}

@Composable
private fun RadioRow(title: String, subtitle: String?, selected: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
    ) {
        RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(8.dp))
        Column {
            Text(title)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ExplorePage(
    settings: Settings,
    repo: SettingsRepository,
    onOpenExtensions: () -> Unit,
    searchSources: kotlinx.coroutines.flow.Flow<List<com.mangamanhwa.app.data.extensions.SourceInfo>>,
) {
    val scope = rememberCoroutineScope()
    var askAge by remember { mutableStateOf(false) }
    var tiersOpen by remember { mutableStateOf(false) }
    val sources by searchSources.collectAsStateWithLifecycle(emptyList())
    ActionRow(
        "Extensiones",
        "Repositorios (con favoritos), idiomas e instalar fuentes compatibles con Mihon",
        onOpenExtensions,
    )
    SwitchRow(
        title = "Contenido para adultos (+18)",
        subtitle = "Añade en Explorar el selector +18 (Excluir +18 al empezar; luego se recuerda) y permite instalar extensiones para adultos. " +
            "«Excluir +18» oculta las obras clasificadas como adultas (y en modo estricto, también las de clasificación desconocida); " +
            "«Todos» las muestra todas; «Solo +18» muestra solo las clasificadas como adultas con seguridad. " +
            "Los destacados de Inicio son siempre para todo público. Pide confirmar tu edad.",
        checked = settings.adultContent,
        onChange = { on -> if (on) askAge = true else scope.launch { repo.setAdultContent(false) } },
    )
    SwitchRow(
        title = "Mostrar obras incompletas",
        subtitle = "Obras a las que MangaDex les retiró casi todos los capítulos en español " +
            "(p. ej. solo quedan del 115 al 122). Las que no tienen ninguno nunca se muestran.",
        checked = settings.showIncomplete,
        onChange = { scope.launch { repo.setShowIncomplete(it) } },
    )

    Section("Búsqueda en todas las fuentes")
    com.mangamanhwa.app.data.SearchMode.SAVED.forEach { mode ->
        RadioRow(mode.label, mode.description, settings.searchMode == mode) { scope.launch { repo.setSearchMode(mode) } }
    }
    Text(
        "La búsqueda exhaustiva (todas las fuentes activadas y compatibles) solo se hace cuando la pides en Explorar.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )
    val tiers = settings.sourceTiers
    ActionRow(
        "Fuentes de búsqueda",
        if (tiers.isEmpty()) {
            "Sin elegir: se usan las que mejor responden. Elige principales, secundarias o excluye fuentes."
        } else {
            listOf(
                com.mangamanhwa.app.data.SourceTier.PRIMARY to "principales",
                com.mangamanhwa.app.data.SourceTier.SECONDARY to "secundarias",
                com.mangamanhwa.app.data.SourceTier.EXCLUDED to "excluidas",
                com.mangamanhwa.app.data.SourceTier.INCOMPATIBLE to "de formato incompatible",
                com.mangamanhwa.app.data.SourceTier.MIXED to "mixtas",
            ).filter { (t, _) -> t == com.mangamanhwa.app.data.SourceTier.PRIMARY || tiers.values.any { it == t } }
                .joinToString(" · ") { (t, name) -> "${tiers.values.count { it == t }} $name" }
        },
    ) { tiersOpen = true }
    if (tiersOpen) {
        SourceTiersDialog(sources, tiers, onDismiss = { tiersOpen = false }) { id, tier -> scope.launch { repo.setSourceTier(id, tier) } }
    }

    Section("Filtro +18 (con el selector en «Excluir +18»)")
    com.mangamanhwa.app.data.AdultMode.entries.forEach { mode ->
        RadioRow(mode.label, mode.description, settings.adultMode == mode) { scope.launch { repo.setAdultMode(mode) } }
    }
    Text(
        "La clasificación usa lo que indican las fuentes y MangaDex; romance, ecchi, violencia o gore no cuentan como +18. " +
            "Si una fuente no da datos y la obra no está en MangaDex, no se puede saber: en el modo equilibrado se muestra.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )

    Section("Calidad de resultados (Explorar y Descubrir)")
    val q = settings.quality
    SwitchRow(
        title = "Ocultar obras sin capítulos",
        subtitle = "Solo las que se comprobó que no tienen ningún capítulo en español (no las que no se pudieron comprobar).",
        checked = q.hideZeroChapters,
        onChange = { scope.launch { repo.setQuality(q.copy(hideZeroChapters = it)) } },
    )
    SwitchRow(
        title = "Ocultar obras sin comprobar",
        subtitle = "Las que aún no se sabe cuántos capítulos tienen o cuya fuente no respondió. Comprobarlas lleva un rato.",
        checked = q.hideUnchecked,
        onChange = { scope.launch { repo.setQuality(q.copy(hideUnchecked = it)) } },
    )
    SwitchRow(
        title = "Ocultar obras sin portada",
        subtitle = "Si la fuente no da portada (o no carga) y no se encuentra otra.",
        checked = q.hideNoCover,
        onChange = { scope.launch { repo.setQuality(q.copy(hideNoCover = it)) } },
    )
    SwitchRow(
        title = "Ocultar formato desconocido",
        subtitle = "Las que no se sabe si son manga, manhwa o manhua. Los cómics occidentales y las novelas no se muestran nunca.",
        checked = q.hideUnknownFormat,
        onChange = { scope.launch { repo.setQuality(q.copy(hideUnknownFormat = it)) } },
    )
    Text(
        "Nunca afectan a tu biblioteca, al historial ni a las descargas. El número de capítulos cuenta solo los de la historia (sin avisos, anuncios ni repetidos).",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )
    if (askAge) {
        AdultGateDialog(
            onConfirm = {
                askAge = false
                scope.launch { repo.setAdultContent(true) }
            },
            onDismiss = { askAge = false },
        )
    }
}


@Composable
private fun BackupPage(settings: Settings, repo: SettingsRepository, manager: BackupManager) {
    val scope = rememberCoroutineScope()
    val actions = rememberBackupActions(manager)
    val status by manager.status.collectAsStateWithLifecycle()
    var refresh by remember { mutableIntStateOf(0) }
    var folderName by remember { mutableStateOf<String?>(null) }
    var backups by remember { mutableStateOf<List<BackupFile>?>(null) }
    var restoreTarget by remember { mutableStateOf<BackupFile?>(null) }
    var deleteTarget by remember { mutableStateOf<BackupFile?>(null) }
    // Al volver a la app (p. ej. del gestor de archivos, donde se pudo borrar o copiar alguna), la
    // lista se vuelve a leer: no se enseñan copias que ya no están.
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { refresh++ }
    // Se vuelve a leer al cambiar de carpeta, al terminar una copia o al volver a la app.
    LaunchedEffect(settings.backupFolder, refresh, status?.running) {
        folderName = manager.folderName()
        backups = manager.listBackups()
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) scope.launch {
            manager.setFolder(uri)
            refresh++
        }
    }

    Section("Copias automáticas")
    com.mangamanhwa.app.data.backup.BackupFrequency.entries.forEach { frequency ->
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { scope.launch { repo.setBackupFrequency(frequency) } }
                .padding(horizontal = 8.dp),
        ) {
            RadioButton(selected = settings.backupFrequency == frequency, onClick = null, modifier = Modifier.padding(8.dp))
            Text(frequency.label)
        }
    }
    Text(
        "Copias automáticas que se conservan",
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(start = 16.dp, top = 8.dp),
    )
    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        com.mangamanhwa.app.data.backup.BackupRetention.KEEP_OPTIONS.forEach { count ->
            androidx.compose.material3.FilterChip(
                selected = settings.backupKeep == count,
                onClick = { scope.launch { repo.setBackupKeep(count) } },
                label = { Text("$count") },
            )
        }
    }
    Text(
        "Solo se borran las automáticas más viejas, y solo después de comprobar que la nueva está bien. " +
            "Las manuales, las previas a una migración y los archivos que no se reconocen nunca se borran solos.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )
    ActionRow(
        "Carpeta de las copias",
        folderName?.let { "$it · se conserva aunque desinstales Shiori. Toca para cambiarla." }
            ?: "Carpeta privada de Shiori: se borra si desinstalas la app. Toca para elegir una carpeta " +
                "(por ejemplo Documentos/Shiori) y no perder nunca tus copias.",
    ) { pickFolder.launch(null) }
    if (folderName != null) {
        val context = LocalContext.current
        ActionRow("Abrir la carpeta", "Con tu gestor de archivos (si lo permite).") {
            if (!openBackupFolder(context, settings.backupFolder)) {
                android.widget.Toast.makeText(
                    context,
                    "Tu gestor de archivos no permite abrir la carpeta directamente. Búscala como «$folderName».",
                    android.widget.Toast.LENGTH_LONG,
                ).show()
            }
        }
    }
    ActionRow("Hacer una copia ahora", "Copia manual: se guarda aparte y no se borra sola.") {
        manager.backupNow { refresh++ }
    }

    Section("Copias guardadas")
    when {
        backups == null -> CircularProgressIndicator(Modifier.padding(16.dp))
        backups.orEmpty().isEmpty() -> Text(
            "Aún no hay copias. Si reinstalaste Shiori, elige la carpeta donde estaban y aparecerán aquí.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        else -> backups.orEmpty().forEach { file ->
            val details = listOfNotNull(
                formatBytes(file.size),
                file.appVersion?.let { if (file.kind == com.mangamanhwa.app.data.backup.BackupKind.PRE_MIGRATION) it else "Shiori $it" },
                file.format?.let { "formato $it" },
                if (file.inPrivateFolder) "carpeta privada" else null,
            )
            BackupRow(
                file.kind,
                DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(file.modified)),
                details.joinToString(" · "),
            ) { restoreTarget = file }
        }
    }

    Section("Archivos")
    ActionRow("Guardar copia en un archivo", "Elige dónde guardarla (por ejemplo, para pasarla a otro móvil).", actions.exportFull)
    ActionRow("Restaurar desde un archivo", "Une la copia con lo que ya tienes (de cada cosa se queda lo más reciente).", actions.importFull)
    ActionRow("Exportar fuentes", "Solo repositorios (con favoritos), extensiones e idiomas.", actions.exportSources)
    ActionRow("Importar fuentes", "Añade los repositorios e instala las extensiones de un archivo.", actions.importSources)
    Text(
        "Las copias incluyen biblioteca, progreso, historial, estadísticas, ajustes, repositorios, extensiones e idiomas. " +
            "Las extensiones se vuelven a descargar de sus repositorios al restaurar, comprobando su firma. " +
            "Si además tienes la copia de Google activada en el móvil, Android también lo recupera al reinstalar.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(16.dp),
    )

    restoreTarget?.let { file ->
        AlertDialog(
            onDismissRequest = { restoreTarget = null },
            title = { Text(if (file.restorable) "¿Restaurar esta copia?" else file.kind.label) },
            text = {
                Text(
                    if (file.restorable) {
                        "${file.name}\n\nSe une con lo que ya tienes: de cada obra y capítulo se queda lo más reciente."
                    } else {
                        "${file.name}\n\nCopia exacta de la base de datos hecha antes de actualizarla. Nunca se borra sola.\n\n" +
                            "«Recuperar datos» une lo que tenía (biblioteca, progreso, historial, MyAnimeList) con lo que tienes " +
                            "ahora, como una copia normal: de cada cosa se queda lo más reciente y no se borra nada. Los ajustes " +
                            "y las extensiones no se tocan."
                    },
                )
            },
            confirmButton = {
                if (file.restorable) {
                    TextButton(onClick = {
                        restoreTarget = null
                        manager.import(file.uri, onlySources = false)
                    }) { Text("Restaurar") }
                } else if (file.kind == com.mangamanhwa.app.data.backup.BackupKind.PRE_MIGRATION) {
                    TextButton(onClick = {
                        restoreTarget = null
                        file.uri.path?.let { manager.importDatabaseCopy(java.io.File(it)) }
                    }) { Text("Recuperar datos") }
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        restoreTarget = null
                        deleteTarget = file
                    }) { Text("Borrar") }
                    TextButton(onClick = { restoreTarget = null }) { Text(if (file.restorable) "Cancelar" else "Cerrar") }
                }
            },
        )
    }
    deleteTarget?.let { file ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("¿Borrar esta copia?") },
            text = { Text("${file.kind.label}: ${file.name}\n\nNo se puede deshacer.") },
            confirmButton = {
                TextButton(onClick = {
                    deleteTarget = null
                    scope.launch {
                        manager.delete(file)
                        refresh++
                    }
                }) { Text("Borrar") }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun StoragePage(onOpenDownloads: () -> Unit, cacheMb: Int) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var cacheSize by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(Unit) {
        cacheSize = withContext(Dispatchers.IO) { context.cacheDir.walkBottomUp().filter { it.isFile }.sumOf { it.length() } }
    }
    ActionRow("Borrar caché de imágenes", "Usado: ${cacheSize?.let(::formatBytes) ?: "…"} (máx. ${if (cacheMb >= 1000) "${cacheMb / 1000} GB" else "$cacheMb MB"}, se limpia solo; el tamaño se elige en Lector)") {
        scope.launch {
            withContext(Dispatchers.IO) {
                SingletonImageLoader.get(context).diskCache?.clear()
                SingletonImageLoader.get(context).memoryCache?.clear()
            }
            cacheSize = withContext(Dispatchers.IO) { context.cacheDir.walkBottomUp().filter { it.isFile }.sumOf { it.length() } }
        }
    }
    var downloadsSize by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(Unit) {
        downloadsSize = withContext(Dispatchers.IO) {
            // Solo los capítulos guardados: no lo que se está escribiendo (.part) ni la caché ni lo bajado a medias.
            java.io.File(context.filesDir, "downloads").walkBottomUp()
                .filter { it.isFile && !it.name.endsWith(".part") }.sumOf { it.length() }
        }
    }
    ActionRow("Descargas", "Ocupan ${downloadsSize?.let(::formatBytes) ?: "…"} · toca para verlas o borrarlas", onOpenDownloads)
}

/** Apariencia: temas listos y cada color de la app con su rueda de color. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun AppearancePage(settings: Settings, repo: SettingsRepository) {
    val scope = rememberCoroutineScope()
    val colors = remember(settings.themeColors) { ThemeColors.parse(settings.themeColors) }
    var editing by remember { mutableStateOf<ThemeColor?>(null) }
    fun save(newColors: ThemeColors) = scope.launch { repo.setThemeColors(newColors.encode()) }

    Text(
        "Temas",
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp),
    )
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.padding(horizontal = 16.dp),
    ) {
        THEME_PRESETS.forEach { preset ->
            val presetColors = ThemeColors(preset.colors.mapValues { it.value.toInt() })
            val selected = colors.custom.filterKeys { it in PRESET_KEYS } == presetColors.custom
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .clickable {
                        // Se cambian fondo y colores principales; las etiquetas se conservan.
                        save(ThemeColors(colors.custom.filterKeys { it !in PRESET_KEYS } + presetColors.custom))
                    }
                    .padding(4.dp),
            ) {
                Box(
                    Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(presetColors[ThemeColor.BACKGROUND])
                        .border(
                            if (selected) 3.dp else 1.dp,
                            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                            CircleShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Box(Modifier.size(16.dp).clip(CircleShape).background(presetColors[ThemeColor.ACCENT]))
                        Box(Modifier.size(16.dp).clip(CircleShape).background(presetColors[ThemeColor.SECONDARY]))
                    }
                }
                Text(preset.name, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }

    ThemeColor.entries.groupBy { it.group }.forEach { (group, keys) ->
        Text(
            group,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 4.dp),
        )
        keys.forEach { key ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { editing = key }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Box(
                    Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(colors[key])
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
                )
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(key.label)
                    Text(
                        if (key in colors.custom) "Personalizado" else "Por defecto",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    "#%06X".format(colors[key].toArgb() and 0xFFFFFF),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    if (colors.custom.isNotEmpty()) {
        TextButton(
            onClick = { save(ThemeColors()) },
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
        ) { Text("Restablecer todos los colores") }
    }

    editing?.let { key ->
        ColorPickerDialog(
            title = key.label,
            initial = colors[key],
            onDismiss = { editing = null },
            onPick = { picked ->
                save(colors.with(key, picked))
                editing = null
            },
        )
    }
}

/** Los colores que cambian los temas listos (las etiquetas no). */
private val PRESET_KEYS = setOf(ThemeColor.ACCENT, ThemeColor.SECONDARY, ThemeColor.BACKGROUND)

@Composable
private fun UpdatesPage(settings: Settings, repo: SettingsRepository, updateViewModel: UpdateViewModel) {
    val scope = rememberCoroutineScope()
    val updateState by updateViewModel.state.collectAsStateWithLifecycle()
    SwitchRow(
        title = "Buscar actualizaciones al abrir",
        subtitle = "Avisa cuando hay una versión nueva en GitHub.",
        checked = settings.checkUpdates,
        onChange = { scope.launch { repo.setCheckUpdates(it) } },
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

/** Conexión con MyAnimeList: conectar, sincronizar, importar la lista y desconectar. */
@Composable
private fun MalPage(sync: MalSync, settings: Settings, repo: SettingsRepository) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val account by sync.client.account.collectAsStateWithLifecycle()
    val state by sync.state.collectAsStateWithLifecycle()
    var confirmLogout by remember { mutableStateOf(false) }

    if (!sync.client.configured) {
        Text(
            "Esta versión de Shiori se compiló sin la clave de MyAnimeList, así que la conexión no está disponible.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
        )
        return
    }
    val current = account
    if (current == null) {
        Text(
            "Conecta tu cuenta para que lo que leas en Shiori se apunte solo en tu lista de MyAnimeList " +
                "(estado y capítulos leídos), y para traer a Shiori lo que ya tienes allí. " +
                "Se abrirá el navegador para que inicies sesión en MyAnimeList; Shiori nunca ve tu contraseña.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
        )
        ActionRow("Conectar con MyAnimeList", "Abre MyAnimeList en el navegador") {
            runCatching {
                context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(sync.client.authorizeUrl())))
            }.onFailure {
                android.widget.Toast.makeText(context, "No hay ningún navegador para abrir MyAnimeList.", android.widget.Toast.LENGTH_LONG).show()
            }
        }
        state.message?.let { StatusText(it) }
        LinkReviewSection(sync, connected = false)
        return
    }

    Section("Cuenta")
    Text("Conectado como ${current.name}", modifier = Modifier.padding(horizontal = 16.dp), fontWeight = FontWeight.Bold)
    Text(
        if (state.lastSync > 0) {
            "Última sincronización: " + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(state.lastSync))
        } else {
            "Aún no se ha sincronizado."
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp),
    )
    if (state.running) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(16.dp)) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(12.dp))
            Text(state.progress ?: "Sincronizando…", style = MaterialTheme.typography.bodyMedium)
        }
    } else {
        state.message?.let { StatusText(it) }
    }

    Section("Sincronización")
    ActionRow(
        "Sincronizar ahora",
        "Envía tus estados y capítulos leídos, y trae lo que cambiaste en MyAnimeList",
    ) { sync.syncNow() }
    ActionRow(
        "Importar mi lista de MyAnimeList",
        "Trae toda tu lista con su estado, valoración y capítulos leídos. Después busca dónde leer cada obra (en MangaDex y en tus extensiones, comprobando que tiene capítulos); las que no tengan fuente quedan en la biblioteca como «Sin fuente».",
    ) { sync.importNow() }
    ActionRow(
        "Buscar fuente",
        "Vuelve a buscar dónde leer las obras «Sin fuente», las de MangaDex sin capítulos en español y las " +
            "que tienen menos capítulos de los que llevas leídos (por ejemplo, tras instalar otra extensión). " +
            "A las que no tienen fuente se les asigna; a las demás se les propone en su ficha, sin cambiar nada solo.",
    ) { sync.findSourcesNow() }
    Text(
        "Dónde buscar fuente primero",
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
    )
    com.mangamanhwa.app.data.SourcePriority.entries.forEach { priority ->
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { scope.launch { repo.setSourcePriority(priority) } }
                .padding(horizontal = 8.dp),
        ) {
            RadioButton(selected = settings.sourcePriority == priority, onClick = null, modifier = Modifier.padding(8.dp))
            Column {
                Text(priority.label)
                Text(priority.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    SwitchRow(
        "Sincronizar sola",
        "Cada pocas horas, al abrir la app y al revisar capítulos nuevos. Los cambios que hagas se envían al momento.",
        state.autoSync,
    ) { sync.autoSync = it }
    val mal = settings.mal
    val setMal: (com.mangamanhwa.app.data.MalOptions) -> Unit = { scope.launch { repo.setMal(it) } }
    SwitchRow("Capítulos leídos", "Enviar los capítulos que leas. En MyAnimeList solo avanzan: nunca se reducen.", mal.chapters) {
        setMal(mal.copy(chapters = it))
    }
    SwitchRow("Estados de lectura", "Enviar y recibir el estado (Leyendo, Completado, En pausa…).", mal.statuses) {
        setMal(mal.copy(statuses = it))
    }
    SwitchRow("Valoraciones", "Ver en la ficha tu nota de MyAnimeList. Shiori no tiene nota propia: nunca la cambia.", mal.scores) {
        setMal(mal.copy(scores = it))
    }
    SwitchRow(
        "Añadir obras nuevas a tu lista",
        "Al añadir una obra a Shiori, si se reconoce con seguridad, se añade a tu lista de MyAnimeList. " +
            "Si hay dudas, se pregunta en su ficha. Apagado: se vincula, pero solo se añade si la vinculas a mano.",
        mal.autoAdd,
    ) { setMal(mal.copy(autoAdd = it)) }
    SwitchRow(
        "Enviar lo pendiente al volver la conexión",
        "Lo que leas sin internet se envía en cuanto haya conexión, aunque la app esté cerrada.",
        mal.pushOnReconnect,
    ) { setMal(mal.copy(pushOnReconnect = it)) }
    SwitchRow(
        "Traer cambios de MyAnimeList",
        "Lo que cambies allí (estado y capítulos leídos) pasa a Shiori al sincronizar.",
        mal.importRemote,
    ) { setMal(mal.copy(importRemote = it)) }
    androidx.compose.runtime.LaunchedEffect(Unit) { sync.refreshQueue() }
    if (state.pending > 0 || state.toConfirm.isNotEmpty() || state.errors.isNotEmpty()) {
        Section("Pendiente")
        if (state.pending > 0) {
            StatusText(
                if (state.pending == 1) "1 obra con cambios sin enviar a esta cuenta." else "${state.pending} obras con cambios sin enviar a esta cuenta.",
            )
        }
        state.errors.forEach { StatusText("No se pudo enviar $it") }
        if (state.toConfirm.isNotEmpty()) {
            StatusText(
                "Confirma en su ficha con qué obra de MyAnimeList se vinculan (hay más de una parecida): " +
                    state.toConfirm.joinToString(", ") { "«$it»" },
            )
        }
    }
    Text(
        "Las obras se vinculan solas cuando se reconocen con seguridad (por su número en MangaDex o por un " +
            "título que solo coincide con una obra). Si alguna no se encuentra o es otra, puedes vincularla a " +
            "mano desde su ficha. Shiori nunca borra nada de tu lista de MyAnimeList.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(16.dp),
    )

    LinkReviewSection(sync, connected = true)

    Section("Desconectar")
    ActionRow(
        "Desconectar",
        "Shiori deja de enviar cambios a MyAnimeList. Tu lista allí no cambia, y tu biblioteca y tu progreso en Shiori tampoco.",
    ) { confirmLogout = true }

    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text("¿Desconectar MyAnimeList?") },
            text = { Text("Tu biblioteca de Shiori y tu lista de MyAnimeList se quedan como están.") },
            confirmButton = {
                TextButton(onClick = { confirmLogout = false; sync.disconnect() }) { Text("Desconectar") }
            },
            dismissButton = { TextButton(onClick = { confirmLogout = false }) { Text("Cancelar") } },
        )
    }
    state.notFound.takeIf { it.isNotEmpty() || state.suggested.isNotEmpty() }?.let { titles ->
        AlertDialog(
            onDismissRequest = { sync.clearNotFound() },
            title = { Text(if (titles.isEmpty()) "Fuentes con más capítulos" else "Obras sin fuente") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    val (novels, works) = titles.partition { it.endsWith(NOVEL_SUFFIX) }
                    if (works.isNotEmpty()) {
                        Text(
                            "Estas obras están en tu biblioteca con su estado y tus capítulos leídos, pero no se encontraron con capítulos ni en MangaDex ni en tus extensiones. Abre su ficha y pulsa «Buscar dónde leerla» para elegir tú la fuente (o prueba otro título):",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Spacer(Modifier.size(8.dp))
                    }
                    works.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
                    if (state.suggested.isNotEmpty()) {
                        Spacer(Modifier.size(12.dp))
                        Text(
                            "Con una fuente que tiene más capítulos (confírmalo en su ficha; no se cambia sola):",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        state.suggested.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
                    }
                    if (novels.isNotEmpty()) {
                        Spacer(Modifier.size(12.dp))
                        Text("Novelas de tu lista (Shiori lee cómics, así que no se importan):", style = MaterialTheme.typography.bodySmall)
                        novels.forEach { Text("• ${it.removeSuffix(NOVEL_SUFFIX)}", style = MaterialTheme.typography.bodyMedium) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { sync.clearNotFound() }) { Text("Entendido") } },
        )
    }
}

private const val NOVEL_SUFFIX = com.mangamanhwa.app.data.mal.MalSync.NOVEL_SUFFIX

/** «Revisar vínculos» (solo lectura) y, si hay seguimiento de otra cuenta, pasarlo a esta con confirmación. */
@Composable
private fun LinkReviewSection(sync: MalSync, connected: Boolean) {
    val scope = rememberCoroutineScope()
    var review by remember { mutableStateOf<com.mangamanhwa.app.data.mal.LinkReview?>(null) }
    var confirmTransfer by remember { mutableStateOf(false) }
    Section("Vínculos")
    ActionRow(
        "Revisar vínculos",
        "Muestra qué obras están vinculadas con MyAnimeList, de qué cuenta es cada seguimiento y cómo se guarda la sesión. No cambia nada.",
    ) { scope.launch { runCatching { sync.review() }.onSuccess { review = it } } }

    review?.let { r ->
        AlertDialog(
            onDismissRequest = { review = null },
            title = { Text("Vínculos con MyAnimeList") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    val lines = buildList {
                        add("Vínculos guardados: ${r.total}")
                        add("• Encontrados en MyAnimeList: ${r.total - r.notFound}")
                        add("• Buscados y no encontrados: ${r.notFound} (no cuentan en las copias)")
                        add("Obras de tu biblioteca vinculadas: ${r.inLibrary}" + if (r.withoutSource > 0) " (${r.withoutSource} «Sin fuente»)" else "")
                        add("Obras de tu biblioteca aún sin buscar: ${r.libraryWithoutLink}")
                        add("Vínculos de obras que ya no están en tu biblioteca: ${r.orphans.size + r.orphansSameMal.size + r.orphansSameTitle.size}")
                        if (r.orphansSameMal.isNotEmpty() || r.orphansSameTitle.isNotEmpty()) {
                            add("• Obras quitadas: ${r.orphans.size}")
                            add("• Otra identidad de una obra que sí está: ${r.orphansSameMal.size}")
                            add("• Mismo título, otro número de MyAnimeList (revisar): ${r.orphansSameTitle.size}")
                        }
                        add("Cuenta del seguimiento: ${r.thisAccount} de esta cuenta, ${r.otherAccount} de otra cuenta, ${r.noAccount} sin cuenta registrada")
                    }
                    lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    if (r.duplicates.isNotEmpty()) {
                        Spacer(Modifier.size(12.dp))
                        Text("La misma obra de MyAnimeList vinculada a varias obras de tu biblioteca:", style = MaterialTheme.typography.bodySmall)
                        r.duplicates.forEach { (mal, works) ->
                            Text("• $mal → ${works.joinToString(" / ")}", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    if (r.orphans.isNotEmpty()) {
                        Spacer(Modifier.size(12.dp))
                        Text(
                            "Obras que quitaste de la biblioteca (su vínculo se conserva por si vuelves a añadirlas; no se borra nada):",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        r.orphans.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
                    }
                    if (r.orphansSameMal.isNotEmpty()) {
                        Spacer(Modifier.size(12.dp))
                        Text(
                            "Vínculos antiguos de obras que siguen en tu biblioteca con otra identidad (por ejemplo, de antes " +
                                "de cambiarlas de fuente). Es un histórico válido; no se une ni se borra nada:",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        r.orphansSameMal.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
                    }
                    if (r.orphansSameTitle.isNotEmpty()) {
                        Spacer(Modifier.size(12.dp))
                        Text(
                            "Mismo título que una obra de tu biblioteca, pero con otro número de MyAnimeList (otra edición, " +
                                "una adaptación o un vínculo equivocado). Revísalos; no se cambia nada solo:",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        r.orphansSameTitle.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
                    }
                    Spacer(Modifier.size(12.dp))
                    Text("Sesión en este móvil: ${r.storage}", style = MaterialTheme.typography.bodySmall)
                    if (connected && r.foreignInLibrary > 0) {
                        Spacer(Modifier.size(12.dp))
                        Text(
                            "${r.foreignInLibrary} obras de tu biblioteca tienen seguimiento de otra cuenta o sin cuenta registrada: " +
                                "no se envían a la cuenta conectada hasta que lo pidas.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { review = null }) { Text("Cerrar") } },
            dismissButton = if (connected && r.foreignInLibrary > 0) {
                { TextButton(onClick = { confirmTransfer = true }) { Text("Pasar a esta cuenta…") } }
            } else {
                null
            },
        )
    }
    if (confirmTransfer) {
        val count = review?.foreignInLibrary ?: 0
        AlertDialog(
            onDismissRequest = { confirmTransfer = false },
            title = { Text("¿Pasar el seguimiento a esta cuenta?") },
            text = {
                Text(
                    "El seguimiento de $count obras (de otra cuenta o sin cuenta registrada) pasará a la cuenta conectada " +
                        "y se enviará a su lista de MyAnimeList: estado, valoración y capítulos leídos de Shiori. " +
                        "Los capítulos leídos nunca bajan. La otra cuenta no cambia.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmTransfer = false
                    review = null
                    sync.transferToThisAccount()
                }) { Text("Pasar") }
            },
            dismissButton = { TextButton(onClick = { confirmTransfer = false }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun StatusText(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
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

/** Una copia guardada: su tipo con un icono y un color propios, la fecha y los detalles. */
@Composable
private fun BackupRow(kind: com.mangamanhwa.app.data.backup.BackupKind, date: String, details: String, onClick: () -> Unit) {
    val (icon, color) = when (kind) {
        com.mangamanhwa.app.data.backup.BackupKind.AUTO -> Icons.Outlined.Schedule to MaterialTheme.colorScheme.primary
        com.mangamanhwa.app.data.backup.BackupKind.MANUAL -> Icons.Outlined.Backup to MaterialTheme.colorScheme.tertiary
        com.mangamanhwa.app.data.backup.BackupKind.PRE_MIGRATION -> Icons.Outlined.Lock to MaterialTheme.colorScheme.secondary
        com.mangamanhwa.app.data.backup.BackupKind.UNKNOWN -> Icons.AutoMirrored.Outlined.HelpOutline to MaterialTheme.colorScheme.outline
        else -> Icons.Outlined.Description to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(kind.label, color = color, style = MaterialTheme.typography.labelLarge)
            Text(date)
            Text(details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(kind.note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * Abre la carpeta de las copias (la elegida por el usuario) con el gestor de archivos. Solo esa
 * carpeta: los archivos internos de Shiori no se exponen. false si ningún gestor la abre.
 */
private fun openBackupFolder(context: android.content.Context, folder: String?): Boolean {
    val tree = folder?.let(Uri::parse) ?: return false
    return try {
        val doc = android.provider.DocumentsContract.buildDocumentUriUsingTree(
            tree,
            android.provider.DocumentsContract.getTreeDocumentId(tree),
        )
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW)
            .setDataAndType(doc, android.provider.DocumentsContract.Document.MIME_TYPE_DIR)
            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        true
    } catch (_: android.content.ActivityNotFoundException) {
        false
    } catch (_: IllegalArgumentException) {
        false
    } catch (_: SecurityException) {
        false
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

/** Prioridad de cada fuente: principal, secundaria, normal o excluida (de Explorar y Descubrir). */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SourceTiersDialog(
    sources: List<com.mangamanhwa.app.data.extensions.SourceInfo>,
    tiers: Map<Long, com.mangamanhwa.app.data.SourceTier>,
    onDismiss: () -> Unit,
    onSet: (Long, com.mangamanhwa.app.data.SourceTier) -> Unit,
) {
    var filter by remember { mutableStateOf("") }
    val shown = remember(sources, filter) {
        val key = com.mangamanhwa.app.ui.explore.normalizeTitle(filter)
        sources.filter { key.isEmpty() || key in com.mangamanhwa.app.ui.explore.normalizeTitle(it.name) }
            // Por nombre (al cambiar la prioridad no se mueve de sitio).
            .sortedBy { it.name.lowercase() }
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Hecho") } },
        title = { Text("Fuentes de búsqueda") },
        text = {
            Column {
                Text(
                    "Rápida: solo las principales. Ampliada: principales y secundarias. Las excluidas no se consultan " +
                        "en Explorar ni en Descubrir (siguen instaladas y tu biblioteca no cambia). Formato incompatible: " +
                        "la fuente solo publica cómics occidentales o novelas y no se consulta. Mixta: mezcla formatos; " +
                        "se consulta y sus obras se filtran una a una.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                androidx.compose.material3.OutlinedTextField(
                    value = filter,
                    onValueChange = { filter = it },
                    placeholder = { Text("Buscar fuente") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                )
                if (sources.isEmpty()) Text("No hay fuentes de extensiones activadas.")
                androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(shown.size, key = { shown[it].id }) { i ->
                        val src = shown[i]
                        val current = tiers[src.id] ?: com.mangamanhwa.app.data.SourceTier.NORMAL
                        Column(Modifier.padding(vertical = 4.dp)) {
                            Text(src.name, style = MaterialTheme.typography.bodyMedium)
                            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                com.mangamanhwa.app.data.SourceTier.entries.forEach { tier ->
                                    androidx.compose.material3.FilterChip(
                                        selected = current == tier,
                                        onClick = { onSet(src.id, tier) },
                                        label = { Text(tier.label, style = MaterialTheme.typography.labelSmall) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
    )
}

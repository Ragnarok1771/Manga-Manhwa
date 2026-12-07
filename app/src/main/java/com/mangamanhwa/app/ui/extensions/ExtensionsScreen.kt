package com.mangamanhwa.app.ui.extensions

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import com.mangamanhwa.app.data.extensions.ExtensionKind
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil3.compose.AsyncImage
import com.mangamanhwa.app.data.ContentPrefs
import com.mangamanhwa.app.data.SettingsRepository
import com.mangamanhwa.app.data.extensions.AvailableExtension
import com.mangamanhwa.app.ui.components.AdultGateDialog
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.withPermit
import com.mangamanhwa.app.data.extensions.ExtensionManager
import com.mangamanhwa.app.data.extensions.InstalledExtension
import com.mangamanhwa.app.data.extensions.RepoState
import com.mangamanhwa.app.data.extensions.SpanishVariant
import com.mangamanhwa.app.data.extensions.mergeAvailable
import com.mangamanhwa.app.data.backup.BackupManager
import com.mangamanhwa.app.ui.settings.rememberBackupActions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ExtensionsUiState(
    val repos: List<RepoState> = emptyList(),
    val installed: List<InstalledExtension> = emptyList(),
    /** Paquete -> progreso de descarga (0..1) de lo que se está instalando. */
    val installing: Map<String, Float> = emptyMap(),
    val showAdult: Boolean = false,
    val onlyFavorites: Boolean = false,
    /** Tipo de obra elegido en el filtro (null = todos). */
    val kind: ExtensionKind? = null,
    val variants: Set<SpanishVariant> = SpanishVariant.entries.toSet(),
    val filter: String = "",
    val message: String? = null,
    val addingRepo: Boolean = false,
) {
    // Se calculan una sola vez por estado (antes se repetían en cada redibujado, lento con cientos de extensiones).
    private val installedByPkg by lazy { installed.associateBy { it.pkg } }

    val available: List<AvailableExtension> by lazy { mergeAvailable(repos) }

    val anyLoading: Boolean get() = repos.any { it.loading }

    val updates: List<AvailableExtension> by lazy {
        available.filter { av -> installedByPkg[av.pkg]?.let { av.versionCode > it.versionCode } == true }
    }

    val repoNames: Map<String, String> by lazy {
        repos.mapNotNull { r -> r.url?.let { it to (r.info?.name ?: it) } }.toMap()
    }

    val notInstalled: List<AvailableExtension> by lazy {
        val favorites = repos.filter { it.favorite }.mapNotNull { it.url }.toSet()
        available
                .filter { it.pkg !in installedByPkg }
                .filter { showAdult || !it.adult }
                .filter { ext -> ext.sources.isEmpty() || ext.sources.any { SpanishVariant.of(it.lang) in variants } }
                .filter { !onlyFavorites || it.repoUrl in favorites }
                .filter { kind == null || kind in it.kinds }
                .filter { filter.isBlank() || it.name.contains(filter.trim(), ignoreCase = true) }
    }
}

private data class LocalState(
    val installing: Map<String, Float> = emptyMap(),
    val showAdult: Boolean = false,
    val onlyFavorites: Boolean = false,
    val kind: ExtensionKind? = null,
    val filter: String = "",
    val message: String? = null,
    val addingRepo: Boolean = false,
)

class ExtensionsViewModel(
    private val manager: ExtensionManager,
    private val settings: SettingsRepository,
) : ViewModel() {
    private val local = MutableStateFlow(LocalState())

    val state: StateFlow<ExtensionsUiState> =
        combine(manager.repos, manager.installed, manager.variants, ContentPrefs.adult, local) { repos, installed, variants, adult, l ->
            ExtensionsUiState(
                repos = repos,
                installed = installed,
                installing = l.installing,
                showAdult = adult,
                onlyFavorites = l.onlyFavorites,
                kind = l.kind,
                variants = variants,
                filter = l.filter,
                message = l.message,
                addingRepo = l.addingRepo,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ExtensionsUiState())

    init {
        // Al entrar se mira si hay versiones nuevas.
        viewModelScope.launch { manager.refreshRepos() }
    }

    fun addRepo(url: String) {
        if (url.isBlank() || local.value.addingRepo) return
        local.update { it.copy(addingRepo = true) }
        viewModelScope.launch {
            runCatching { manager.addRepo(url) }
                .onSuccess { say("Repositorio añadido: ${it.info?.name ?: it.url}.") }
                .onFailure { e -> say(e.message ?: "No se pudo leer el repositorio.") }
            local.update { it.copy(addingRepo = false) }
        }
    }

    fun refresh() {
        viewModelScope.launch { manager.refreshRepos() }
    }

    fun refresh(url: String) {
        viewModelScope.launch { manager.refreshRepo(url) }
    }

    fun removeRepo(url: String) = manager.removeRepo(url)

    fun setFavorite(url: String, favorite: Boolean) = manager.setFavorite(url, favorite)

    fun setVariant(variant: SpanishVariant, enabled: Boolean) {
        val current = manager.variants.value
        val next = if (enabled) current + variant else current - variant
        if (next.isEmpty()) {
            say("Deja al menos un idioma activado.")
            return
        }
        manager.setVariants(next)
    }

    fun install(ext: AvailableExtension) {
        if (ext.pkg in local.value.installing) return
        local.update { it.copy(installing = it.installing + (ext.pkg to 0f)) }
        viewModelScope.launch {
            runCatching {
                manager.install(ext) { p -> local.update { it.copy(installing = it.installing + (ext.pkg to p)) } }
            }
                .onSuccess { say("${ext.name} instalada.") }
                .onFailure { e -> say("${ext.name}: ${e.message ?: "no se pudo instalar."}") }
            local.update { it.copy(installing = it.installing - ext.pkg) }
        }
    }

    fun updateAll() = state.value.updates.forEach(::install)

    /** Instala todas las de la lista visible (con los filtros actuales), de tres en tres. */
    fun installAll() {
        val pending = state.value.notInstalled.filter { it.pkg !in local.value.installing }
        if (pending.isEmpty()) return
        local.update { l -> l.copy(installing = l.installing + pending.associate { it.pkg to 0f }) }
        viewModelScope.launch {
            val gate = kotlinx.coroutines.sync.Semaphore(3)
            val results = pending.map { ext ->
                async {
                    gate.withPermit {
                        val ok = runCatching {
                            manager.install(ext) { p -> local.update { it.copy(installing = it.installing + (ext.pkg to p)) } }
                        }.isSuccess
                        local.update { it.copy(installing = it.installing - ext.pkg) }
                        ok
                    }
                }
            }.awaitAll()
            val failed = results.count { !it }
            say(
                if (failed == 0) "Instaladas ${results.size} extensiones."
                else "Instaladas ${results.size - failed} de ${results.size}. Las demás no se pudieron instalar.",
            )
        }
    }

    fun uninstall(pkg: String) {
        viewModelScope.launch { manager.uninstall(pkg) }
    }

    fun uninstallAll() {
        val pkgs = state.value.installed.map { it.pkg }
        viewModelScope.launch {
            runCatching { manager.uninstallAll(pkgs) }
                .onSuccess { say("Desinstaladas ${pkgs.size} extensiones.") }
                .onFailure { say("No se pudieron desinstalar todas.") }
        }
    }

    fun setEnabled(pkg: String, enabled: Boolean) = manager.setEnabled(pkg, enabled)

    fun setShowAdult(show: Boolean) {
        viewModelScope.launch { settings.setAdultContent(show) }
    }

    fun setOnlyFavorites(only: Boolean) = local.update { it.copy(onlyFavorites = only) }

    fun setKind(kind: ExtensionKind?) = local.update { it.copy(kind = kind) }

    fun setFilter(text: String) = local.update { it.copy(filter = text) }

    fun clearMessage() = local.update { it.copy(message = null) }

    private fun say(text: String) = local.update { it.copy(message = text) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExtensionsScreen(viewModel: ExtensionsViewModel, onBack: () -> Unit, backupManager: BackupManager? = null) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            viewModel.clearMessage()
        }
    }
    var menu by remember { mutableStateOf(false) }
    var showAddCard by rememberSaveable { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf<RepoState?>(null) }
    var askAge by remember { mutableStateOf(false) }
    var confirmInstallAll by remember { mutableStateOf(false) }
    var confirmUninstallAll by remember { mutableStateOf(false) }
    val backup = backupManager?.let { rememberBackupActions(it) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Extensiones") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Atrás") }
                },
                actions = {
                    if (state.repos.isNotEmpty()) {
                        IconButton(onClick = viewModel::refresh) { Icon(Icons.Filled.Refresh, contentDescription = "Buscar actualizaciones") }
                    }
                    if (backup != null) {
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "Más") }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(
                                    text = { Text("Exportar fuentes") },
                                    onClick = {
                                        menu = false
                                        backup.exportSources()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Importar fuentes") },
                                    onClick = {
                                        menu = false
                                        backup.importSources()
                                    },
                                )
                            }
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            if (state.repos.isNotEmpty()) {
                item(key = "reposTitle") { SectionTitle("Repositorios") }
                items(state.repos, key = { "r-" + it.url }) { repo ->
                    RepoHeader(
                        repo = repo,
                        onFavorite = { repo.url?.let { viewModel.setFavorite(it, !repo.favorite) } },
                        onRetry = { repo.url?.let(viewModel::refresh) },
                        onRemove = { confirmRemove = repo },
                    )
                }
            }
            if (state.repos.isEmpty() || showAddCard) {
                item(key = "add") {
                    AddRepoCard(
                        loading = state.addingRepo,
                        first = state.repos.isEmpty(),
                        onAdd = viewModel::addRepo,
                        onImport = backup?.importSources,
                    )
                }
            } else {
                item(key = "addMore") {
                    TextButton(onClick = { showAddCard = true }) { Text("+ Añadir otro repositorio") }
                }
            }
            if (state.repos.isNotEmpty()) {
                item(key = "variants") {
                    Column {
                        Text(
                            "Idiomas de las fuentes",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SpanishVariant.entries.forEach { variant ->
                                FilterChip(
                                    selected = variant in state.variants,
                                    onClick = { viewModel.setVariant(variant, variant !in state.variants) },
                                    label = { Text(variant.label) },
                                )
                            }
                        }
                    }
                }
            }

            if (state.installed.any { it.enabled && it.sources.isNotEmpty() }) {
                item(key = "hint") {
                    Text(
                        "Las obras de tus extensiones aparecen en Explorar (elige la fuente arriba).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (state.updates.isNotEmpty()) {
                item(key = "updatesTitle") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionTitle("Actualizaciones (${state.updates.size})", Modifier.weight(1f))
                        TextButton(onClick = viewModel::updateAll) { Text("Actualizar todo") }
                    }
                }
            }

            if (state.installed.isNotEmpty()) {
                item(key = "installedTitle") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionTitle("Instaladas (${state.installed.size})", Modifier.weight(1f))
                        if (state.installed.size > 1) {
                            TextButton(onClick = { confirmUninstallAll = true }) { Text("Desinstalar todas") }
                        }
                    }
                }
                items(state.installed, key = { "i-" + it.pkg }) { ext ->
                    val update = state.updates.firstOrNull { it.pkg == ext.pkg }
                    InstalledRow(
                        ext = ext,
                        update = update,
                        progress = state.installing[ext.pkg],
                        onToggle = { viewModel.setEnabled(ext.pkg, it) },
                        onUpdate = { update?.let(viewModel::install) },
                        onUninstall = { viewModel.uninstall(ext.pkg) },
                    )
                }
            }

            if (state.repos.isNotEmpty()) {
                item(key = "availableTitle") {
                    Column {
                        SectionTitle("Disponibles en español")
                        OutlinedTextField(
                            value = state.filter,
                            onValueChange = viewModel::setFilter,
                            placeholder = { Text("Buscar extensión") },
                            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(6.dp))
                        // Tipo de obras que publica cada extensión (según su nombre).
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                        ) {
                            FilterChip(
                                selected = state.kind == null,
                                onClick = { viewModel.setKind(null) },
                                label = { Text("Todas") },
                            )
                            ExtensionKind.entries.forEach { kind ->
                                FilterChip(
                                    selected = state.kind == kind,
                                    onClick = { viewModel.setKind(if (state.kind == kind) null else kind) },
                                    label = { Text(kind.label) },
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = state.showAdult,
                                onClick = { if (state.showAdult) viewModel.setShowAdult(false) else askAge = true },
                                label = { Text("Mostrar +18") },
                            )
                            if (state.repos.size > 1 && state.repos.any { it.favorite }) {
                                FilterChip(
                                    selected = state.onlyFavorites,
                                    onClick = { viewModel.setOnlyFavorites(!state.onlyFavorites) },
                                    label = { Text("Solo favoritos") },
                                )
                            }
                        }
                        val installable = state.notInstalled.count { it.pkg !in state.installing }
                        if (installable > 1) {
                            Spacer(Modifier.height(6.dp))
                            FilledTonalButton(onClick = { confirmInstallAll = true }, modifier = Modifier.fillMaxWidth()) {
                                Text("Instalar todas ($installable)")
                            }
                        }
                    }
                }
                when {
                    state.anyLoading && state.available.isEmpty() -> item(key = "loading") {
                        Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    }
                    state.available.isEmpty() && state.repos.any { it.error != null } -> item(key = "error") {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                            Text("No se pudo leer ningún repositorio.", color = MaterialTheme.colorScheme.error)
                            TextButton(onClick = viewModel::refresh) { Text("Reintentar") }
                        }
                    }
                    state.notInstalled.isEmpty() -> item(key = "none") {
                        Text(
                            "No hay más extensiones en español para instalar.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 12.dp),
                        )
                    }
                    else -> items(state.notInstalled, key = { "a-" + it.pkg }) { ext ->
                        AvailableRow(
                            ext,
                            repoName = if (state.repos.size > 1) state.repoNames[ext.repoUrl] else null,
                            progress = state.installing[ext.pkg],
                            onInstall = { viewModel.install(ext) },
                        )
                    }
                }
            }
        }
    }

    if (askAge) {
        AdultGateDialog(
            onConfirm = {
                askAge = false
                viewModel.setShowAdult(true)
            },
            onDismiss = { askAge = false },
        )
    }
    if (confirmInstallAll) {
        val count = state.notInstalled.count { it.pkg !in state.installing }
        AlertDialog(
            onDismissRequest = { confirmInstallAll = false },
            title = { Text("¿Instalar $count extensiones?") },
            text = {
                Text(
                    "Se instalarán todas las de la lista (con los filtros que tienes puestos). Cada una se descarga de su " +
                        "repositorio y se comprueba su firma. Luego puedes desactivar o quitar las que no quieras.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmInstallAll = false
                    viewModel.installAll()
                }) { Text("Instalar todas") }
            },
            dismissButton = { TextButton(onClick = { confirmInstallAll = false }) { Text("Cancelar") } },
        )
    }

    if (confirmUninstallAll) {
        AlertDialog(
            onDismissRequest = { confirmUninstallAll = false },
            title = { Text("¿Desinstalar las ${state.installed.size} extensiones?") },
            text = {
                Text(
                    "Se quitan todas las extensiones instaladas. Tus repositorios, tu biblioteca y tu progreso no se tocan; " +
                        "las obras de esas fuentes volverán a funcionar si las instalas otra vez.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmUninstallAll = false
                    viewModel.uninstallAll()
                }) { Text("Desinstalar todas") }
            },
            dismissButton = { TextButton(onClick = { confirmUninstallAll = false }) { Text("Cancelar") } },
        )
    }

    confirmRemove?.let { repo ->
        AlertDialog(
            onDismissRequest = { confirmRemove = null },
            title = { Text("¿Quitar este repositorio?") },
            text = {
                Text(
                    "${repo.info?.name ?: repo.url}\n\nLas extensiones que ya instalaste de él siguen funcionando, " +
                        "pero no recibirán actualizaciones hasta que lo vuelvas a añadir.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    repo.url?.let(viewModel::removeRepo)
                    confirmRemove = null
                }) { Text("Quitar") }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = null }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        modifier = modifier.padding(top = 12.dp, bottom = 4.dp),
    )
}

@Composable
private fun AddRepoCard(loading: Boolean, first: Boolean, onAdd: (String) -> Unit, onImport: (() -> Unit)?) {
    var url by rememberSaveable { mutableStateOf("") }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                if (first) "Añadir un repositorio" else "Añadir otro repositorio",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "Shiori es compatible con las extensiones de Mihon, pero no trae ningún repositorio incluido. " +
                    "Pega la dirección del repositorio que quieras usar (termina en index.min.json). " +
                    "Solo se mostrarán las extensiones en español. Se guarda: solo tienes que hacerlo una vez.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                placeholder = { Text("https://…/index.min.json") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onAdd(url) }),
                trailingIcon = {
                    IconButton(onClick = {
                        scope.launch {
                            val text = clipboard.getClipEntry()?.clipData?.takeIf { it.itemCount > 0 }
                                ?.getItemAt(0)?.text?.toString()
                            if (!text.isNullOrBlank()) url = text.trim()
                        }
                    }) { Icon(Icons.Filled.ContentPaste, contentDescription = "Pegar") }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Button(onClick = { onAdd(url) }, enabled = !loading && url.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                if (loading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text("Añadir")
            }
            if (first && onImport != null) {
                TextButton(onClick = onImport, modifier = Modifier.fillMaxWidth()) {
                    Text("¿Tienes una copia? Importar fuentes desde un archivo")
                }
            }
        }
    }
}

@Composable
private fun RepoHeader(repo: RepoState, onFavorite: () -> Unit, onRetry: () -> Unit, onRemove: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 14.dp, top = 6.dp, bottom = 6.dp)) {
            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                Text(repo.info?.name ?: "Repositorio", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(
                    repo.url.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                when {
                    repo.error != null -> Text(
                        repo.error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.clickable(onClick = onRetry),
                    )
                    repo.available.isNotEmpty() -> Text(
                        "${repo.available.size} extensiones en español",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (repo.loading) {
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
            IconButton(onClick = onFavorite) {
                Icon(
                    if (repo.favorite) Icons.Filled.Star else Icons.Outlined.StarBorder,
                    contentDescription = if (repo.favorite) "Quitar de favoritos" else "Marcar como favorito",
                    tint = if (repo.favorite) Color(0xFFFFC107) else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onRemove) { Icon(Icons.Filled.Delete, contentDescription = "Quitar repositorio") }
        }
    }
}

@Composable
private fun ExtIcon(url: String?) {
    Box(
        Modifier
            .size(42.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Filled.Extension, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        if (url != null) AsyncImage(model = url, contentDescription = null, modifier = Modifier.fillMaxSize())
    }
}

@Composable
private fun InstalledRow(
    ext: InstalledExtension,
    update: AvailableExtension?,
    progress: Float?,
    onToggle: (Boolean) -> Unit,
    onUpdate: () -> Unit,
    onUninstall: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            ExtIcon(ext.iconUrl)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(ext.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val detail = when {
                    ext.error != null -> ext.error
                    ext.sources.size == 1 -> "v${ext.versionName}"
                    else -> "v${ext.versionName} · ${ext.sources.size} fuentes"
                }
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (ext.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            when {
                progress != null -> CircularProgressIndicator(progress = { progress }, modifier = Modifier.size(28.dp))
                update != null -> FilledTonalButton(onClick = onUpdate) { Text("Actualizar") }
                else -> Switch(checked = ext.enabled, onCheckedChange = onToggle, enabled = ext.error == null)
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "Opciones") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text("Desinstalar") },
                        leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) },
                        onClick = {
                            menu = false
                            onUninstall()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun AvailableRow(ext: AvailableExtension, repoName: String?, progress: Float?, onInstall: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        ExtIcon(ext.iconUrl)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    ext.name,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (ext.adult) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "+18",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            val sources = ext.sources.map { it.name }.distinct()
            Text(
                buildString {
                    append("v").append(ext.versionName)
                    append(" · ").append(ext.kinds.joinToString("/") { it.label })
                    if (sources.size > 1 || sources.firstOrNull() != ext.name) append(" · ").append(sources.joinToString(", "))
                    if (repoName != null) append(" · ").append(repoName)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        if (progress != null) {
            CircularProgressIndicator(progress = { progress }, modifier = Modifier.size(28.dp))
        } else {
            OutlinedButton(onClick = onInstall) { Text("Instalar") }
        }
    }
}

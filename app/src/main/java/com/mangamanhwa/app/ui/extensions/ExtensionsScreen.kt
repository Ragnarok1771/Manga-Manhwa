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
import androidx.compose.ui.platform.testTag
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Add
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
import com.mangamanhwa.app.data.extensions.SafeMode
import com.mangamanhwa.app.data.extensions.ExtState
import com.mangamanhwa.app.data.extensions.ExtHealthRecord
import com.mangamanhwa.app.data.extensions.ExtensionHealth
import com.mangamanhwa.app.data.extensions.ExtensionCatalog
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalContext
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

/** Filtro por estado de la lista de instaladas. */
enum class InstalledFilter(val label: String) {
    OK("Operativas"),
    SUSPENDED("Suspendidas"),
    ERRORS("Con errores"),
    DISABLED("Deshabilitadas"),
    INCOMPATIBLE("Incompatibles"),
    PENDING("Pendientes"),
    ;

    fun matches(ext: InstalledExtension, state: ExtState): Boolean = when (this) {
        // Operativas también si falla solo una operación concreta (p. ej. busca bien pero no lee alguna ficha).
        OK -> (state == ExtState.OK || state == ExtState.PARTIAL) && ext.error == null
        SUSPENDED -> state == ExtState.SUSPENDED
        ERRORS -> ext.enabled && ext.error == null &&
            state in setOf(ExtState.CONNECTION, ExtState.TIMEOUT, ExtState.SEARCH_ERROR, ExtState.CHAPTERS_ERROR, ExtState.SOURCE_ERROR)
        DISABLED -> state == ExtState.USER_DISABLED
        INCOMPATIBLE -> ext.enabled && (state == ExtState.BINARY || state == ExtState.INIT || (ext.error != null && state != ExtState.SAFE_MODE))
        PENDING -> ext.error == null && (state == ExtState.UNCHECKED || state == ExtState.SAFE_MODE)
    }
}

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
    /** Estado anotado de cada extensión (operativa, errores, incompatibilidad...). */
    val health: Map<String, ExtHealthRecord> = emptyMap(),
    val safeMode: Boolean = false,
    /** Paquetes que se están volviendo a comprobar. */
    val checking: Set<String> = emptySet(),
    val probing: Boolean = false,
    /** Resultado de «Comprobar el motor» (sonda). */
    val probe: String? = null,
    /** Búsqueda por nombre y filtro por estado de las instaladas. */
    val installedQuery: String = "",
    val installedFilter: InstalledFilter? = null,
    /** Extensiones que ya ejecutaron su código en esta sesión (las demás solo están listadas). */
    val initialized: Int = 0,
    /** Comprobación colectiva en curso o la última. */
    val bulk: com.mangamanhwa.app.data.extensions.BulkCheck? = null,
    /** Por qué no se pudo añadir el último repositorio (se ve bajo la dirección). */
    val addError: String? = null,
    /** El usuario cerró la guía de primeros pasos. */
    val guideHidden: Boolean = false,
) {
    /** Las que se ven y se pueden comprobar (activadas: las desactivadas por el usuario no se tocan). */
    val checkableShown: List<InstalledExtension> get() = shownInstalled.filter { it.enabled }

    /** Todas las elegibles: activadas y sin una incompatibilidad confirmada. */
    val checkableAll: List<InstalledExtension>
        get() = installed.filter { it.enabled && displayState[it.pkg] != ExtState.BINARY }

    /** Estado que se enseña de cada instalada. */
    val displayState: Map<String, ExtState> by lazy {
        installed.associate { it.pkg to ExtensionHealth.display(it, health[it.pkg], safeMode) }
    }

    /** Las instaladas que se ven con la búsqueda y el filtro puestos. */
    val shownInstalled: List<InstalledExtension> by lazy {
        val key = installedQuery.trim()
        installed.filter { ext ->
            (key.isEmpty() || ext.name.contains(key, ignoreCase = true) || ext.sources.any { it.name.contains(key, ignoreCase = true) }) &&
                (installedFilter == null || installedFilter.matches(ext, displayState.getValue(ext.pkg)))
        }
    }

    // Se calculan una sola vez por estado (antes se repetían en cada redibujado, lento con cientos de extensiones).
    private val installedByPkg by lazy { installed.associateBy { it.pkg } }

    val available: List<AvailableExtension> by lazy { mergeAvailable(repos) }

    val anyLoading: Boolean get() = repos.any { it.loading }

    val updates: List<AvailableExtension> by lazy {
        available.filter { av -> installedByPkg[av.pkg]?.let { av.versionCode > it.versionCode } == true }
    }

    val repoNames: Map<String, String> by lazy {
        repos.mapNotNull { r -> r.url?.let { it to r.displayName } }.toMap()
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
    val checking: Set<String> = emptySet(),
    val probing: Boolean = false,
    val probe: String? = null,
    val installing: Map<String, Float> = emptyMap(),
    val showAdult: Boolean = false,
    val onlyFavorites: Boolean = false,
    val kind: ExtensionKind? = null,
    val filter: String = "",
    val message: String? = null,
    val addingRepo: Boolean = false,
    val addError: String? = null,
    val installedQuery: String = "",
    val installedFilter: InstalledFilter? = null,
)

class ExtensionsViewModel(
    private val manager: ExtensionManager,
    private val settings: SettingsRepository,
    private val catalog: ExtensionCatalog? = null,
    private val probe: (suspend () -> String)? = null,
) : ViewModel() {
    private val local = MutableStateFlow(LocalState())

    private val status = combine(manager.health.records, SafeMode.active) { health, safe -> health to safe }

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
                checking = l.checking,
                probing = l.probing,
                probe = l.probe,
                installedQuery = l.installedQuery,
                installedFilter = l.installedFilter,
                addError = l.addError,
            )
        }.combine(status) { ui, (health, safe) -> ui.copy(health = health, safeMode = safe) }
            .combine(manager.initializedCount) { ui, count -> ui.copy(initialized = count) }
            .combine(manager.guideHidden) { ui, hidden -> ui.copy(guideHidden = hidden) }
            .combine(catalog?.bulk ?: kotlinx.coroutines.flow.flowOf(null)) { ui, bulk ->
                ui.copy(bulk = bulk, checking = ui.checking + bulk?.current.orEmpty())
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ExtensionsUiState())

    /** Vuelve a comprobar una extensión (quita el bloqueo o la pausa del modo seguro y la prueba). */
    fun recheck(pkg: String) {
        local.update { it.copy(checking = it.checking + pkg) }
        viewModelScope.launch {
            val record = catalog?.check(pkg) ?: run {
                manager.recheck(pkg)
                manager.health.record(pkg)
            }
            local.update { it.copy(checking = it.checking - pkg) }
            val name = manager.installed.value.firstOrNull { it.pkg == pkg }?.name ?: pkg
            say("$name: ${(record?.state ?: ExtState.UNCHECKED).label.lowercase()}")
        }
    }

    fun report(pkg: String): String {
        val ext = manager.installed.value.firstOrNull { it.pkg == pkg }
        return manager.health.report(pkg, ext?.sources?.map { it.id }.orEmpty())
    }

    fun exitSafeMode() {
        viewModelScope.launch { manager.exitSafeMode() }
    }

    /** Prueba el motor de extensiones con la sonda incluida en la app. */
    fun runProbe() {
        val run = probe ?: return
        local.update { it.copy(probing = true, probe = null) }
        viewModelScope.launch {
            val result = runCatching { run() }.getOrElse { "SONDA: FALLO\nNo se pudo ejecutar: $it" }
            local.update { it.copy(probing = false, probe = result) }
        }
    }

    fun closeProbe() = local.update { it.copy(probe = null) }

    init {
        // Al entrar se mira si hay versiones nuevas.
        viewModelScope.launch { manager.refreshRepos() }
    }

    /**
     * Añade un repositorio que escribió el usuario (cierre de M1.1 §10): se comprueba la dirección antes de
     * pedirla y, al leerlo, se dice qué ofrece. No se instala nada: eso lo decide el usuario después.
     */
    fun addRepo(url: String, alias: String? = null) {
        if (local.value.addingRepo) return
        val problem = com.mangamanhwa.app.data.extensions.RepoAddress.problem(url)
        if (problem != null) {
            local.update { it.copy(addError = problem) }
            return
        }
        val base = com.mangamanhwa.app.data.extensions.ExtensionRepoClient.baseUrl(url)
        manager.repos.value.firstOrNull { it.url == base }?.let { known ->
            local.update { it.copy(addError = "Ese repositorio ya está en tu lista (${known.displayName}).") }
            return
        }
        local.update { it.copy(addingRepo = true, addError = null) }
        viewModelScope.launch {
            runCatching { manager.addRepo(url, alias = alias) }
                .onSuccess { repo -> say("Repositorio añadido: ${repo.displayName}. ${repo.compatibility?.note.orEmpty()}".trim()) }
                .onFailure { e -> local.update { it.copy(addError = e.message ?: "No se pudo leer el repositorio.") } }
            local.update { it.copy(addingRepo = false) }
        }
    }

    fun clearAddError() = local.update { it.copy(addError = null) }

    fun setAlias(url: String, alias: String?) = manager.setAlias(url, alias)

    fun setGuideHidden(hidden: Boolean) = manager.setGuideHidden(hidden)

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

    /** Activa o desactiva todas las que se ven ahora (tras confirmarlo). La biblioteca y el progreso no cambian. */
    fun setEnabledShown(enabled: Boolean) {
        val pkgs = state.value.shownInstalled.filter { it.enabled != enabled }.map { it.pkg }
        manager.setEnabled(pkgs, enabled)
        say(if (enabled) "${pkgs.size} extensiones activadas." else "${pkgs.size} extensiones desactivadas.")
    }

    /** Vuelve a comprobar las que se ven (o todas las elegibles), pocas a la vez. */
    fun checkMany(all: Boolean) {
        val pkgs = (if (all) state.value.checkableAll else state.value.checkableShown).map { it.pkg }
        catalog?.checkMany(pkgs)
    }

    fun cancelBulk() {
        catalog?.cancelBulk()
    }

    fun clearBulk() {
        catalog?.clearBulk()
    }

    fun setInstalledQuery(text: String) = local.update { it.copy(installedQuery = text) }

    fun setInstalledFilter(filter: InstalledFilter?) = local.update { it.copy(installedFilter = filter) }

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
    var renaming by remember { mutableStateOf<RepoState?>(null) }
    var showSecurity by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.repos.size) { if (state.repos.isNotEmpty()) showAddCard = false }
    var askAge by remember { mutableStateOf(false) }
    var confirmInstallAll by remember { mutableStateOf(false) }
    var confirmUninstallAll by remember { mutableStateOf(false) }
    var bulk by remember { mutableStateOf<Boolean?>(null) }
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
            if (state.safeMode) {
                item(key = "safeMode") { SafeModeCard(onExit = viewModel::exitSafeMode) }
            }
            if (!state.guideHidden || state.repos.isEmpty()) {
                item(key = "guide") {
                    FirstStepsCard(
                        canHide = state.repos.isNotEmpty(),
                        onHide = { viewModel.setGuideHidden(true) },
                        onSecurity = { showSecurity = true },
                    )
                }
            }
            item(key = "reposTitle") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionTitle("Repositorios", Modifier.weight(1f))
                    IconButton(onClick = { showSecurity = true }) {
                        Icon(Icons.Outlined.Info, contentDescription = "Seguridad y compatibilidad")
                    }
                }
            }
            item(key = "reposAbout") {
                Text(
                    "Un repositorio es una lista de extensiones publicada por terceros. Shiori no trae ninguno ni " +
                        "recomienda ninguno: añade solo los que conozcas y en los que confíes.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (state.repos.isEmpty() && !showAddCard) {
                item(key = "reposEmpty") {
                    Text(
                        "Aún no tienes ningún repositorio. Sin repositorio no hay extensiones ni fuentes de lectura.",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.testTag("repos_empty"),
                    )
                }
            }
            items(state.repos, key = { "r-" + it.url }) { repo ->
                RepoHeader(
                    repo = repo,
                    onFavorite = { repo.url?.let { viewModel.setFavorite(it, !repo.favorite) } },
                    onRetry = { repo.url?.let(viewModel::refresh) },
                    onRemove = { confirmRemove = repo },
                    onRename = { renaming = repo },
                )
            }
            if (state.repos.isEmpty() || showAddCard) {
                item(key = "add") {
                    AddRepoCard(
                        loading = state.addingRepo,
                        first = state.repos.isEmpty(),
                        error = state.addError,
                        onAdd = viewModel::addRepo,
                        onEdit = viewModel::clearAddError,
                        onImport = backup?.importSources,
                    )
                }
            } else {
                item(key = "addMore") {
                    OutlinedButton(onClick = { showAddCard = true }, modifier = Modifier.fillMaxWidth().testTag("repo_add_button")) {
                        Icon(Icons.Filled.Add, contentDescription = null)
                        Spacer(Modifier.size(6.dp))
                        Text("Añadir repositorio")
                    }
                }
            }
            if (backup != null && state.repos.isNotEmpty()) {
                item(key = "reposIo") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = backup.exportSources) { Text("Exportar lista") }
                        TextButton(onClick = backup.importSources) { Text("Importar lista") }
                    }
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
                item(key = "engine") { EngineRow(probing = state.probing, onCheck = viewModel::runProbe) }
                item(key = "installedTools") {
                    InstalledTools(state, viewModel, onBulk = { bulk = it })
                }
                items(state.shownInstalled, key = { "i-" + it.pkg }) { ext ->
                    val update = state.updates.firstOrNull { it.pkg == ext.pkg }
                    val context = LocalContext.current
                    InstalledRow(
                        ext = ext,
                        update = update,
                        progress = state.installing[ext.pkg],
                        health = state.displayState[ext.pkg] ?: ExtensionHealth.display(ext, state.health[ext.pkg], state.safeMode),
                        record = state.health[ext.pkg],
                        checking = ext.pkg in state.checking,
                        onToggle = { viewModel.setEnabled(ext.pkg, it) },
                        onUpdate = { update?.let(viewModel::install) },
                        onUninstall = { viewModel.uninstall(ext.pkg) },
                        onRecheck = { viewModel.recheck(ext.pkg) },
                        onCopyReport = { copyText(context, "Estado de ${ext.name}", viewModel.report(ext.pkg)) },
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

    bulk?.let { enable ->
        val count = state.shownInstalled.count { it.enabled != enable }
        AlertDialog(
            onDismissRequest = { bulk = null },
            title = { Text(if (enable) "¿Activar $count extensiones?" else "¿Desactivar $count extensiones?") },
            text = {
                Text(
                    if (enable) {
                        "Se activan las que se ven en la lista (con la búsqueda y el filtro puestos). Se cargan solo cuando se usan."
                    } else {
                        "Se desactivan las que se ven en la lista. Dejan de usarse (su código no se ejecuta), pero siguen instaladas: " +
                            "tu biblioteca, tus fuentes guardadas y tu progreso no cambian."
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    bulk = null
                    viewModel.setEnabledShown(enable)
                }) { Text(if (enable) "Activar" else "Desactivar") }
            },
            dismissButton = { TextButton(onClick = { bulk = null }) { Text("Cancelar") } },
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

    state.probe?.let { result ->
        val context = LocalContext.current
        AlertDialog(
            onDismissRequest = viewModel::closeProbe,
            title = { Text("Motor de extensiones") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        "Una extensión de prueba incluida en Shiori usa cada biblioteca que comparten las extensiones y " +
                            "provoca a propósito un fallo de compatibilidad para ver que Shiori lo contiene.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(result, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    copyText(context, "Motor de extensiones", result)
                    viewModel.closeProbe()
                }) { Text("Copiar") }
            },
            dismissButton = { TextButton(onClick = viewModel::closeProbe) { Text("Cerrar") } },
        )
    }

    if (showSecurity) SecurityDialog(onDismiss = { showSecurity = false })
    renaming?.let { repo ->
        RenameRepoDialog(
            repo = repo,
            onSave = { name ->
                repo.url?.let { viewModel.setAlias(it, name) }
                renaming = null
            },
            onDismiss = { renaming = null },
        )
    }

    confirmRemove?.let { repo ->
        AlertDialog(
            onDismissRequest = { confirmRemove = null },
            title = { Text("¿Quitar este repositorio?") },
            text = {
                Text(
                    "${repo.displayName}\n\nLas extensiones que ya instalaste de él siguen funcionando, " +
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
private fun AddRepoCard(
    loading: Boolean,
    first: Boolean,
    error: String?,
    onAdd: (String, String?) -> Unit,
    onEdit: () -> Unit,
    onImport: (() -> Unit)?,
) {
    var url by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val submit = { onAdd(url, name.ifBlank { null }) }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                if (first) "Añadir un repositorio" else "Añadir otro repositorio",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "Pega la dirección del repositorio (https://…, suele terminar en index.min.json). Antes de añadirlo " +
                    "se comprueba la dirección y, al leerlo, cuántas extensiones en español ofrece y si firma sus " +
                    "extensiones. Añadirlo no instala nada.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = url,
                onValueChange = {
                    url = it
                    if (error != null) onEdit()
                },
                label = { Text("Dirección") },
                placeholder = { Text("https://…/index.min.json") },
                singleLine = true,
                isError = error != null,
                supportingText = error?.let { e -> { Text(e, modifier = Modifier.testTag("repo_add_error")) } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                trailingIcon = {
                    IconButton(onClick = {
                        scope.launch {
                            val text = clipboard.getClipEntry()?.clipData?.takeIf { it.itemCount > 0 }
                                ?.getItemAt(0)?.text?.toString()
                            if (!text.isNullOrBlank()) {
                                url = text.trim()
                                onEdit()
                            }
                        }
                    }) { Icon(Icons.Filled.ContentPaste, contentDescription = "Pegar") }
                },
                modifier = Modifier.fillMaxWidth().testTag("repo_add_url"),
            )
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(com.mangamanhwa.app.data.extensions.MAX_REPO_ALIAS) },
                label = { Text("Nombre (opcional)") },
                placeholder = { Text("El que da el propio repositorio") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                modifier = Modifier.fillMaxWidth(),
            )
            Button(onClick = submit, enabled = !loading && url.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                if (loading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text("Comprobar y añadir")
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
private fun RepoHeader(repo: RepoState, onFavorite: () -> Unit, onRetry: () -> Unit, onRemove: () -> Unit, onRename: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 14.dp, top = 6.dp, bottom = 6.dp)) {
            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                Text(repo.displayName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                if (repo.alias != null && repo.info?.name != null && repo.info.name != repo.alias) {
                    Text(
                        "Se llama «${repo.info.name}»",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    repo.url.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val compatibility = repo.compatibility
                when {
                    repo.error != null -> Text(
                        repo.error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.clickable(onClick = onRetry),
                    )
                    compatibility != null && (repo.available.isNotEmpty() || !compatibility.usable) -> Text(
                        compatibility.note,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (compatibility.usable) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("repo_compatibility"),
                    )
                }
                if (repo.loading) {
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
            IconButton(onClick = onRename) { Icon(Icons.Filled.Edit, contentDescription = "Cambiar el nombre") }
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

/** Guía de primeros pasos (cierre de M1.1 §10): qué hacer para empezar a leer, sin recomendar repositorios. */
@Composable
private fun FirstStepsCard(canHide: Boolean, onHide: () -> Unit, onSecurity: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier.testTag("first_steps"),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Primeros pasos", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            listOf(
                "Añade un repositorio de extensiones que conozcas (Shiori no trae ninguno).",
                "Instala las extensiones en español que quieras usar: cada una se comprueba con la firma de su repositorio.",
                "Busca obras en Explorar y añádelas a tu Biblioteca.",
                "Elige su estado (Leyendo, Plan para leer…): el Calendario y los avisos siguen las que lees.",
            ).forEachIndexed { i, step ->
                Text("${i + 1}. $step", style = MaterialTheme.typography.bodyMedium)
            }
            Row {
                TextButton(onClick = onSecurity) { Text("Seguridad y compatibilidad") }
                if (canHide) TextButton(onClick = onHide) { Text("Ocultar") }
            }
        }
    }
}

/** Qué comprueba Shiori y qué no (cierre de M1.1 §10). */
@Composable
private fun SecurityDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Seguridad y compatibilidad") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Las extensiones son programas de terceros que Shiori ejecuta para leer cada web. Shiori no trae, " +
                        "no recomienda ni revisa ningún repositorio: que una dirección sea válida no quiere decir que sea " +
                        "segura ni que esté autorizada.",
                )
                Text(
                    "Lo que sí comprueba: solo direcciones https; solo se instala lo que tú eliges; cada extensión debe " +
                        "estar firmada con la llave que publica su repositorio, y las actualizaciones con la misma llave. Si " +
                        "un repositorio no publica su llave, no se puede instalar nada de él.",
                )
                Text(
                    "Permisos: las extensiones no se instalan como aplicaciones en Android ni reciben permisos propios; " +
                        "funcionan dentro de Shiori, que solo usa internet y avisos. Si una falla, se aísla sin cerrar la app " +
                        "(modo seguro).",
                )
                Text(
                    "Compatibilidad: extensiones de Mihon (formatos index.min.json e index.pb). Solo se muestran las " +
                        "fuentes en español. Algunas webs no funcionan fuera de su app o cambian sin aviso.",
                )
                Text(
                    "Tu lista de repositorios puede exportarse e importarse (Exportar lista / Importar lista): al importar " +
                        "se vuelve a comprobar cada dirección y su llave de firma.",
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Entendido") } },
    )
}

@Composable
private fun RenameRepoDialog(repo: RepoState, onSave: (String?) -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable(repo.url) { mutableStateOf(repo.alias.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nombre del repositorio") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(com.mangamanhwa.app.data.extensions.MAX_REPO_ALIAS) },
                    placeholder = { Text(repo.info?.name ?: "Nombre") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "Vacío: se usa el nombre que da el propio repositorio.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(name.ifBlank { null }) }) { Text("Guardar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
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
    health: ExtState,
    record: ExtHealthRecord?,
    checking: Boolean,
    onToggle: (Boolean) -> Unit,
    onUpdate: () -> Unit,
    onUninstall: () -> Unit,
    onRecheck: () -> Unit,
    onCopyReport: () -> Unit,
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
                HealthLine(health, record, checking)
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
                        text = { Text(if (health == ExtState.SAFE_MODE) "Reactivar" else "Volver a comprobar") },
                        enabled = !checking && ext.enabled,
                        onClick = {
                            menu = false
                            onRecheck()
                        },
                    )
                    if (record != null) {
                        DropdownMenuItem(
                            text = { Text("Copiar informe") },
                            onClick = {
                                menu = false
                                onCopyReport()
                            },
                        )
                    }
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

/** Estado de la extensión bajo su nombre (solo si no está "operativa" o "sin comprobar"). */
@Composable
private fun HealthLine(state: ExtState, record: ExtHealthRecord?, checking: Boolean) {
    if (checking) {
        Text("Comprobando…", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        return
    }
    if (state == ExtState.OK || state == ExtState.USER_DISABLED) return
    // "Sin comprobar" solo se explica si viene de antes (cambió su versión o la de Shiori).
    if (state == ExtState.UNCHECKED && record?.note == null) return
    val reason = when (state) {
        ExtState.BINARY -> "se desactivó sola; se volverá a probar si se actualiza ella o Shiori"
        ExtState.SAFE_MODE -> "no se ejecuta hasta que la reactives"
        ExtState.SUSPENDED -> "no se usa en las búsquedas en todas las fuentes durante un rato"
        ExtState.PARTIAL -> record?.operation?.let { "falla al ${it.label}; lo demás funciona" }
        ExtState.UNCHECKED -> record?.note?.substringBefore(':')?.lowercase()
        else -> record?.operation?.let { "al ${it.label}" }
    }
    Text(
        state.label + (reason?.let { " · $it" } ?: ""),
        style = MaterialTheme.typography.labelSmall,
        color = if (state.problem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun SafeModeCard(onExit: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Modo seguro", style = MaterialTheme.typography.titleMedium)
            Text(
                (SafeMode.reason ?: "Shiori se cerró varias veces seguidas.") +
                    " Las extensiones están en pausa: reactívalas de una en una (menú ⋮ de cada una) para dar con la que " +
                    "falla, o sal del modo seguro. Tu biblioteca, progreso, descargas y MyAnimeList no se han tocado.",
                style = MaterialTheme.typography.bodySmall,
            )
            Button(onClick = onExit) { Text("Salir del modo seguro") }
        }
    }
}

@Composable
private fun EngineRow(probing: Boolean, onCheck: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            Text("Motor de extensiones", style = MaterialTheme.typography.bodyLarge)
            Text(
                "Comprueba que esta versión de Shiori es compatible con las extensiones",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (probing) {
            CircularProgressIndicator(modifier = Modifier.size(24.dp))
        } else {
            OutlinedButton(onClick = onCheck) { Text("Comprobar") }
        }
    }
}

private fun copyText(context: android.content.Context, label: String, text: String) {
    val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
    clipboard?.setPrimaryClip(android.content.ClipData.newPlainText(label, text))
    android.widget.Toast.makeText(context, "Copiado", android.widget.Toast.LENGTH_SHORT).show()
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

/** Buscar entre las instaladas, filtrar por estado y activar o desactivar las que se ven. */
@Composable
private fun InstalledTools(state: ExtensionsUiState, viewModel: ExtensionsViewModel, onBulk: (Boolean) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            "Cargadas en esta sesión: ${state.initialized} de ${state.installed.count { it.enabled }} activadas " +
                "(cada una se carga la primera vez que se usa; las desactivadas nunca).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (state.installed.size > 5) {
            OutlinedTextField(
                value = state.installedQuery,
                onValueChange = viewModel::setInstalledQuery,
                placeholder = { Text("Buscar entre las instaladas") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.horizontalScroll(rememberScrollState()),
        ) {
            InstalledFilter.entries.forEach { f ->
                val n = state.installed.count { f.matches(it, state.displayState.getValue(it.pkg)) }
                FilterChip(
                    selected = state.installedFilter == f,
                    onClick = { viewModel.setInstalledFilter(if (state.installedFilter == f) null else f) },
                    label = { Text("${f.label} ($n)") },
                )
            }
        }
        val shown = state.shownInstalled
        if (shown.size != state.installed.size) {
            Text(
                "Se ven ${shown.size} de ${state.installed.size}.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (shown.size > 1) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                if (shown.any { !it.enabled }) TextButton(onClick = { onBulk(true) }) { Text("Activar las que se ven") }
                if (shown.any { it.enabled }) TextButton(onClick = { onBulk(false) }) { Text("Desactivar las que se ven") }
            }
        }
        BulkCheckPanel(state, viewModel)
    }
}

/** Volver a comprobar muchas de una vez: progreso, recuperadas, operativas, fallidas y cancelar. */
@Composable
private fun BulkCheckPanel(state: ExtensionsUiState, viewModel: ExtensionsViewModel) {
    val bulk = state.bulk
    if (bulk == null || (!bulk.running && bulk.done == 0)) {
        val shown = state.checkableShown.size
        val all = state.checkableAll.size
        if (all == 0) return
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
            if (shown in 1 until all) TextButton(onClick = { viewModel.checkMany(all = false) }) { Text("Comprobar las que se ven ($shown)") }
            TextButton(onClick = { viewModel.checkMany(all = true) }) { Text("Comprobar todas ($all)") }
        }
        return
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val title = when {
                bulk.running -> "Comprobando ${bulk.done} de ${bulk.total}…"
                bulk.cancelled -> "Comprobación cancelada: ${bulk.done} de ${bulk.total}"
                else -> "Comprobación terminada: ${bulk.total}"
            }
            Text(title, style = MaterialTheme.typography.titleSmall)
            LinearProgressIndicator(progress = { bulk.done.toFloat() / bulk.total.coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth())
            Text(
                "Recuperadas: ${bulk.recovered} · Operativas: ${bulk.ok} · Siguen fallando: ${bulk.failed}",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                "Se comprueban ${com.mangamanhwa.app.data.extensions.ExtensionCatalog.BULK_PARALLEL} a la vez; puedes seguir usando Shiori. " +
                    "Las desactivadas por ti no se tocan. Las que vuelven a funcionar se usan enseguida en las búsquedas.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (bulk.running) {
                    TextButton(onClick = viewModel::cancelBulk) { Text("Cancelar") }
                } else {
                    TextButton(onClick = viewModel::clearBulk) { Text("Cerrar") }
                }
            }
        }
    }
}

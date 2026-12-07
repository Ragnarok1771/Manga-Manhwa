package com.mangamanhwa.app.ui.extensions

import androidx.compose.foundation.background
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
import com.mangamanhwa.app.data.extensions.AvailableExtension
import com.mangamanhwa.app.data.extensions.ExtensionManager
import com.mangamanhwa.app.data.extensions.InstalledExtension
import com.mangamanhwa.app.data.extensions.RepoState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ExtensionsUiState(
    val repo: RepoState = RepoState(),
    val installed: List<InstalledExtension> = emptyList(),
    /** Paquete -> progreso de descarga (0..1) de lo que se está instalando. */
    val installing: Map<String, Float> = emptyMap(),
    val showAdult: Boolean = false,
    val filter: String = "",
    val message: String? = null,
) {
    private val installedByPkg get() = installed.associateBy { it.pkg }

    val updates: List<AvailableExtension>
        get() = repo.available.filter { av -> installedByPkg[av.pkg]?.let { av.versionCode > it.versionCode } == true }

    val notInstalled: List<AvailableExtension>
        get() = repo.available
            .filter { it.pkg !in installedByPkg }
            .filter { showAdult || !it.adult }
            .filter { filter.isBlank() || it.name.contains(filter.trim(), ignoreCase = true) }
}

private data class LocalState(
    val installing: Map<String, Float> = emptyMap(),
    val showAdult: Boolean = false,
    val filter: String = "",
    val message: String? = null,
)

class ExtensionsViewModel(private val manager: ExtensionManager) : ViewModel() {
    private val local = MutableStateFlow(LocalState())

    val state: StateFlow<ExtensionsUiState> = combine(manager.repo, manager.installed, local) { repo, installed, l ->
        ExtensionsUiState(repo, installed, l.installing, l.showAdult, l.filter, l.message)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ExtensionsUiState())

    init {
        // Al entrar se mira si hay versiones nuevas.
        viewModelScope.launch { manager.refreshRepo() }
    }

    fun addRepo(url: String) {
        if (url.isBlank()) return
        viewModelScope.launch {
            runCatching { manager.setRepoUrl(url) }
                .onSuccess { say("Repositorio añadido.") }
                .onFailure { e -> say(e.message ?: "No se pudo leer el repositorio.") }
        }
    }

    fun refresh() {
        viewModelScope.launch { manager.refreshRepo() }
    }

    fun removeRepo() = manager.removeRepo()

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

    fun uninstall(pkg: String) {
        viewModelScope.launch { manager.uninstall(pkg) }
    }

    fun setEnabled(pkg: String, enabled: Boolean) = manager.setEnabled(pkg, enabled)

    fun setShowAdult(show: Boolean) = local.update { it.copy(showAdult = show) }

    fun setFilter(text: String) = local.update { it.copy(filter = text) }

    fun clearMessage() = local.update { it.copy(message = null) }

    private fun say(text: String) = local.update { it.copy(message = text) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExtensionsScreen(viewModel: ExtensionsViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            viewModel.clearMessage()
        }
    }
    var menu by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Extensiones") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Atrás") }
                },
                actions = {
                    if (state.repo.url != null) {
                        IconButton(onClick = viewModel::refresh) { Icon(Icons.Filled.Refresh, contentDescription = "Buscar actualizaciones") }
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "Más") }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(
                                    text = { Text("Quitar repositorio") },
                                    onClick = {
                                        menu = false
                                        viewModel.removeRepo()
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
            if (state.repo.url == null) {
                item(key = "add") { AddRepoCard(loading = state.repo.loading, onAdd = viewModel::addRepo) }
            } else {
                item(key = "repo") { RepoHeader(state.repo) }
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
                item(key = "installedTitle") { SectionTitle("Instaladas") }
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

            if (state.repo.url != null) {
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
                        FilterChip(
                            selected = state.showAdult,
                            onClick = { viewModel.setShowAdult(!state.showAdult) },
                            label = { Text("Mostrar +18") },
                        )
                    }
                }
                when {
                    state.repo.loading && state.repo.available.isEmpty() -> item(key = "loading") {
                        Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    }
                    state.repo.error != null && state.repo.available.isEmpty() -> item(key = "error") {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                            Text(state.repo.error ?: "", color = MaterialTheme.colorScheme.error)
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
                        AvailableRow(ext, progress = state.installing[ext.pkg], onInstall = { viewModel.install(ext) })
                    }
                }
            }
        }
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
private fun AddRepoCard(loading: Boolean, onAdd: (String) -> Unit) {
    var url by rememberSaveable { mutableStateOf("") }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Añadir un repositorio", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                "Shiori es compatible con las extensiones de Mihon, pero no trae ningún repositorio incluido. " +
                    "Pega la dirección del repositorio que quieras usar (termina en index.min.json). " +
                    "Solo se mostrarán las extensiones en español.",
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
        }
    }
}

@Composable
private fun RepoHeader(repo: RepoState) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Text(repo.info?.name ?: "Repositorio", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(
                repo.url.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (repo.info != null) {
                Text(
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
private fun AvailableRow(ext: AvailableExtension, progress: Float?, onInstall: () -> Unit) {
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
                    if (sources.size > 1 || sources.firstOrNull() != ext.name) append(" · ").append(sources.joinToString(", "))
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

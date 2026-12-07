package com.mangamanhwa.app.ui.update

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.mangamanhwa.app.BuildConfig
import com.mangamanhwa.app.data.SettingsRepository
import com.mangamanhwa.app.data.update.AppUpdate
import com.mangamanhwa.app.data.update.UpdateChecker
import com.mangamanhwa.app.ui.explore.toUserMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class UpdateState(
    val available: AppUpdate? = null,
    val checking: Boolean = false,
    /** Progreso de descarga 0..1, o null si no se está descargando. */
    val downloadProgress: Float? = null,
    val message: String? = null,
)

class UpdateViewModel(
    private val checker: UpdateChecker,
    private val settings: SettingsRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(UpdateState())
    val state: StateFlow<UpdateState> = _state.asStateFlow()
    private var checkedOnStart = false

    /** Comprobación automática al abrir la app (respeta "Omitir esta versión"). */
    fun checkOnStart() {
        if (checkedOnStart) return
        checkedOnStart = true
        viewModelScope.launch {
            val prefs = settings.current()
            if (!prefs.checkUpdates) return@launch
            val update = runCatching { checker.check() }.getOrNull() ?: return@launch
            if (update.tag == prefs.skippedVersion) return@launch
            _state.update { it.copy(available = update) }
        }
    }

    /** Comprobación manual desde Ajustes (muestra el resultado aunque se hubiera omitido). */
    fun checkNow() {
        viewModelScope.launch {
            _state.update { it.copy(checking = true, message = null) }
            runCatching { checker.check() }
                .onSuccess { update ->
                    _state.update {
                        it.copy(
                            checking = false,
                            available = update,
                            message = if (update == null) "Tienes la última versión (${BuildConfig.VERSION_NAME})." else null,
                        )
                    }
                }
                .onFailure { e ->
                    _state.update { it.copy(checking = false, message = "No se pudo comprobar: ${e.toUserMessage()}") }
                }
        }
    }

    fun later() = _state.update { it.copy(available = null) }

    fun skip() {
        val update = _state.value.available ?: return
        viewModelScope.launch { settings.skipVersion(update.tag) }
        _state.update { it.copy(available = null) }
    }

    fun updateNow(context: Context) {
        val update = _state.value.available ?: return
        if (_state.value.downloadProgress != null) return // ya se está descargando
        viewModelScope.launch {
            _state.update { it.copy(downloadProgress = 0f) }
            runCatching { checker.download(context, update) { p -> _state.update { it.copy(downloadProgress = p) } } }
                .mapCatching { apk -> checker.install(context, apk) }
                .onSuccess { _state.update { it.copy(downloadProgress = null, available = null) } }
                .onFailure { e ->
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    _state.update { it.copy(downloadProgress = null, message = "No se pudo actualizar: ${e.toUserMessage()}") }
                }
        }
    }

    fun clearMessage() = _state.update { it.copy(message = null) }
}

@Composable
fun UpdateDialog(viewModel: UpdateViewModel, context: Context) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val update = state.available ?: return
    val downloading = state.downloadProgress != null

    AlertDialog(
        onDismissRequest = { if (!downloading) viewModel.later() },
        title = { Text("Nueva versión disponible") },
        text = {
            Column {
                Text("Versión ${update.tag} (tienes ${BuildConfig.VERSION_NAME}).")
                if (update.notes.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        update.notes,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier
                            .heightIn(max = 200.dp)
                            .verticalScroll(rememberScrollState()),
                    )
                }
                state.message?.let { message ->
                    Spacer(Modifier.height(12.dp))
                    Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                if (downloading) {
                    Spacer(Modifier.height(12.dp))
                    Text("Descargando…", style = MaterialTheme.typography.bodySmall)
                    LinearProgressIndicator(
                        progress = { state.downloadProgress ?: 0f },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { viewModel.updateNow(context) }, enabled = !downloading) {
                Text("Actualizar ahora")
            }
        },
        dismissButton = {
            Column {
                TextButton(onClick = viewModel::later, enabled = !downloading) { Text("Más tarde") }
                TextButton(onClick = viewModel::skip, enabled = !downloading) { Text("Omitir esta versión") }
            }
        },
    )
}

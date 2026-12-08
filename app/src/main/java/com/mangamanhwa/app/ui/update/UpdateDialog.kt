package com.mangamanhwa.app.ui.update

import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Arrangement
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
import com.mangamanhwa.app.data.update.InstallStatus
import com.mangamanhwa.app.data.update.UpdateChecker
import com.mangamanhwa.app.ui.explore.toUserMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class UpdateState(
    val available: AppUpdate? = null,
    val checking: Boolean = false,
    /** Progreso de descarga 0..1, o null si no se está descargando. */
    val downloadProgress: Float? = null,
    /** Descargado: se está pasando a Android para que lo instale. */
    val installing: Boolean = false,
    val message: String? = null,
)

class UpdateViewModel(
    private val checker: UpdateChecker,
    private val settings: SettingsRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(UpdateState())
    val state: StateFlow<UpdateState> = _state.asStateFlow()
    private var checkedOnStart = false

    init {
        // Si Android no pudo instalarla (o se canceló), la ventana vuelve a dejar intentarlo.
        viewModelScope.launch {
            InstallStatus.result.collect { result ->
                if (result == null) return@collect
                InstallStatus.result.value = null
                _state.update {
                    it.copy(installing = false, downloadProgress = null, message = result.ifEmpty { null })
                }
            }
        }
    }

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

    fun later() = _state.update { it.copy(available = null, installing = false) }

    fun skip() {
        val update = _state.value.available ?: return
        viewModelScope.launch { settings.skipVersion(update.tag) }
        _state.update { it.copy(available = null) }
    }

    fun updateNow(context: Context) {
        val update = _state.value.available ?: return
        if (_state.value.downloadProgress != null || _state.value.installing) return // ya está en marcha
        val app = context.applicationContext
        viewModelScope.launch {
            _state.update { it.copy(downloadProgress = 0f, message = null) }
            runCatching {
                val apk = checker.download(app, update) { p ->
                    // Solo cuando cambia el porcentaje (no en cada trozo descargado).
                    val pct = (p * 100).toInt()
                    if (pct != ((_state.value.downloadProgress ?: 0f) * 100).toInt()) {
                        _state.update { it.copy(downloadProgress = p) }
                    }
                }
                _state.update { it.copy(downloadProgress = null, installing = true) }
                // Copiar el APK al instalador es lento: fuera del hilo de la pantalla.
                withContext(Dispatchers.IO) { checker.install(app, apk) }
            }.onFailure { e ->
                if (e is kotlinx.coroutines.CancellationException) throw e
                _state.update {
                    it.copy(downloadProgress = null, installing = false, message = "No se pudo actualizar: ${e.toUserMessage()}")
                }
            }
        }
    }

    fun clearMessage() = _state.update { it.copy(message = null) }
}

/**
 * "Descargando… 42 % (2,9 de 7,0 MB)". El porcentaje se pone aparte: un "%" dentro del patrón de
 * format() lo rompía y cerraba la app al empezar a descargar (versiones 1.0.31 a 1.0.37).
 */
internal fun downloadText(progress: Float, sizeBytes: Long): String {
    val p = progress.coerceIn(0f, 1f)
    val percent = "Descargando… ${(p * 100).toInt()} %"
    val mb = sizeBytes / 1_048_576f
    if (mb <= 0f) return percent
    fun oneDecimal(value: Float) = String.format(java.util.Locale.forLanguageTag("es"), "%.1f", value)
    return "$percent (${oneDecimal(p * mb)} de ${oneDecimal(mb)} MB)"
}

@Composable
fun UpdateDialog(viewModel: UpdateViewModel, context: Context) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val update = state.available ?: return
    val downloading = state.downloadProgress != null
    val busy = downloading || state.installing

    AlertDialog(
        onDismissRequest = { if (!busy) viewModel.later() },
        title = { Text(if (state.installing) "Instalando ${update.tag}…" else "Nueva versión disponible") },
        text = {
            if (state.installing) {
                Column {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "Android está instalando la actualización. Puede tardar un poco porque Play Protect " +
                            "revisa la app (si te pregunta, elige \"Instalar de todas formas\").",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Cuando termine, Shiori se cerrará sola y te llegará una notificación para volver a abrirla.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                return@AlertDialog
            }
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
                    Text(
                        downloadText(state.downloadProgress ?: 0f, update.sizeBytes),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.height(4.dp))
                    LinearProgressIndicator(
                        progress = { state.downloadProgress ?: 0f },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        // Los tres botones en una sola columna, alineados a la derecha y con el mismo espacio entre
        // ellos (antes «Actualizar ahora» iba aparte y quedaba desplazado en algunos móviles).
        confirmButton = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (state.installing) {
                    TextButton(onClick = viewModel::later) { Text("Ocultar") }
                } else {
                    TextButton(onClick = { viewModel.updateNow(context) }, enabled = !busy) {
                        Text(if (downloading) "Descargando…" else "Actualizar ahora", textAlign = TextAlign.End)
                    }
                    TextButton(onClick = viewModel::later, enabled = !busy) { Text("Más tarde", textAlign = TextAlign.End) }
                    TextButton(onClick = viewModel::skip, enabled = !busy) { Text("Omitir esta versión", textAlign = TextAlign.End) }
                }
            }
        },
    )
}

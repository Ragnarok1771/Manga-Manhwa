package com.mangamanhwa.app.ui.update

import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.testTag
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
    /** Lo comprobado de la descarga que se está instalando (null = aún nada). */
    val checked: com.mangamanhwa.app.data.update.DownloadedUpdate? = null,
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
                val downloaded = checker.download(app, update) { p ->
                    // Solo cuando cambia el porcentaje (no en cada trozo descargado).
                    val pct = (p * 100).toInt()
                    if (pct != ((_state.value.downloadProgress ?: 0f) * 100).toInt()) {
                        _state.update { it.copy(downloadProgress = p) }
                    }
                }
                _state.update { it.copy(downloadProgress = null, installing = true, checked = downloaded) }
                // Copiar el APK al instalador es lento: fuera del hilo de la pantalla.
                withContext(Dispatchers.IO) { checker.install(app, downloaded.file) }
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

/** Qué se comprobó de la descarga (nunca se dice que se comprobó la huella si GitHub no la daba). */
internal fun checkedText(sha256Verified: Boolean): String =
    if (sha256Verified) {
        "Comprobado: coincide con la huella SHA-256 publicada en GitHub, es Shiori, es más nueva y está firmada con la misma clave."
    } else {
        "Comprobado: es Shiori, es más nueva y está firmada con la misma clave. GitHub no publica la huella SHA-256 " +
            "de esta versión, así que esa comprobación no se ha podido hacer."
    }

/** Aviso antes de descargar si GitHub no da la huella SHA-256 (o la da mal). null = la da bien. */
internal fun digestText(digest: com.mangamanhwa.app.data.update.DigestState): String? = when (digest) {
    com.mangamanhwa.app.data.update.DigestState.VALID -> null
    com.mangamanhwa.app.data.update.DigestState.ABSENT ->
        "GitHub no publica la huella SHA-256 de esta versión: Shiori comprobará igualmente que es Shiori, que es más " +
            "nueva y que está firmada con la misma clave."
    com.mangamanhwa.app.data.update.DigestState.MALFORMED ->
        "La huella del archivo que da GitHub no se puede leer: por seguridad, esta versión no se descargará."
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
                    state.checked?.let { checked ->
                        Spacer(Modifier.height(8.dp))
                        Text(
                            checkedText(checked.sha256Verified),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("update_checked"),
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Cuando termine, Shiori se cerrará sola y te llegará una notificación para volver a abrirla.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(20.dp))
                    ActionButton("Ocultar", primary = false, enabled = true, tag = "update_hide", onClick = viewModel::later)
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
                digestText(update.digest)?.let { note ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("update_digest"),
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
                Spacer(Modifier.height(20.dp))
                UpdateActions(
                    downloading = downloading,
                    enabled = !busy,
                    onUpdate = { viewModel.updateNow(context) },
                    onLater = viewModel::later,
                    onSkip = viewModel::skip,
                )
            }
        },
        // Los botones van dentro del contenido (no en la fila de botones del diálogo, que los recolocaba
        // al cambiar de estado): siempre en el mismo sitio, también mientras se descarga.
        confirmButton = {},
    )
}

/**
 * Los tres botones del aviso, uno debajo de otro: mismo ancho, misma altura, el mismo espacio entre
 * ellos y el texto a la izquierda. «Actualizar ahora» es la acción principal (relleno); las otras dos,
 * secundarias (con borde). Mientras se descarga no cambian de sitio: solo cambia el texto y se
 * desactivan.
 */
@Composable
fun UpdateActions(downloading: Boolean, enabled: Boolean, onUpdate: () -> Unit, onLater: () -> Unit, onSkip: () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton(if (downloading) "Descargando…" else "Actualizar ahora", primary = true, enabled = enabled, tag = "update_now", onClick = onUpdate)
        ActionButton("Más tarde", primary = false, enabled = enabled, tag = "update_later", onClick = onLater)
        ActionButton("Omitir esta versión", primary = false, enabled = enabled, tag = "update_skip", onClick = onSkip)
    }
}

@Composable
private fun ActionButton(text: String, primary: Boolean, enabled: Boolean, tag: String, onClick: () -> Unit) {
    val modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag)
    val padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 20.dp, vertical = 12.dp)
    val label: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
        Text(text, modifier = Modifier.weight(1f), textAlign = TextAlign.Start)
    }
    if (primary) {
        androidx.compose.material3.Button(onClick = onClick, enabled = enabled, modifier = modifier, contentPadding = padding, content = label)
    } else {
        androidx.compose.material3.OutlinedButton(onClick = onClick, enabled = enabled, modifier = modifier, contentPadding = padding, content = label)
    }
}

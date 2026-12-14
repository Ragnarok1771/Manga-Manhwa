package com.mangamanhwa.app.ui.downloads

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

internal const val DISABLE_AUTO_TAG = "delete-disable-auto"

private fun chapters(n: Int) = if (n == 1) "1 capítulo" else "$n capítulos"

/**
 * Borrar todas las descargas de una obra (cierre de M1.2 §4): qué se borra, cuánto se libera y qué se
 * conserva. Si la obra tiene descarga automática, «Desactivar también la descarga automática» (marcada
 * de serie). [downloaded]: capítulos descargados; [queued]: los que se quitan de la cola.
 */
@Composable
fun DeleteWorkDownloadsDialog(
    title: String,
    downloaded: Int,
    queued: Int,
    bytes: Long,
    autoOn: Boolean,
    onConfirm: (disableAuto: Boolean) -> Unit,
    onDismiss: () -> Unit,
    /** Descargas automáticas de la obra aún en la cola (se quitan si se desactiva). */
    autoQueued: Int = 0,
) {
    var disable by rememberSaveable { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("¿Borrar las descargas de $title?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    buildString {
                        append("Se borrarán ${chapters(downloaded)} descargado${if (downloaded == 1) "" else "s"}")
                        if (queued > 0) append(" y se quitarán ${chapters(queued)} de la cola")
                        append(".")
                        if (bytes > 0) append(" Se liberarán ${formatSize(bytes)}.")
                    },
                )
                Text(
                    "Tu progreso, los capítulos leídos, la Biblioteca, el historial y MyAnimeList se conservan.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (autoOn) {
                    DisableAutoOption(disable, { disable = it }, "Desactivar también la descarga automática", single = true)
                    if (disable && autoQueued > 0) {
                        Text(
                            "También se quitarán de la cola ${chapters(autoQueued)} que había pedido la descarga automática.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(autoOn && disable) }) { Text("Borrar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/**
 * Borrar todas las descargas de Shiori (cierre de M1.2 §7): la misma política que al borrar una obra.
 * [autoWorks]: obras con descarga automática que tienen algo descargado o en cola (las demás no cambian).
 */
@Composable
fun DeleteAllDownloadsDialog(
    downloaded: Int,
    queued: Int,
    works: Int,
    bytes: Long,
    autoWorks: Int,
    onConfirm: (disableAuto: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var disable by rememberSaveable { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("¿Borrar todas las descargas?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    buildString {
                        append("Se borrarán ${chapters(downloaded)} de ${if (works == 1) "1 obra" else "$works obras"}")
                        if (queued > 0) append(" y se quitarán ${chapters(queued)} de la cola")
                        append(".")
                        if (bytes > 0) append(" Se liberarán ${formatSize(bytes)}.")
                    },
                )
                Text(
                    "No se borran tu progreso, los capítulos leídos, la Biblioteca, el historial ni la caché temporal de imágenes.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (autoWorks > 0) {
                    DisableAutoOption(
                        disable, { disable = it },
                        if (autoWorks == 1) "Desactivar también la descarga automática de 1 obra"
                        else "Desactivar también la descarga automática de $autoWorks obras",
                        single = false,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(autoWorks > 0 && disable) }) { Text("Borrar todo") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun DisableAutoOption(checked: Boolean, onChange: (Boolean) -> Unit, label: String, single: Boolean) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox, onValueChange = onChange).testTag(DISABLE_AUTO_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Text(label, Modifier.padding(start = 8.dp))
    }
    Text(
        when {
            checked && single -> "No se descargará nada más de esta obra hasta que la vuelvas a activar. Al activarla podrás recuperar lo borrado."
            checked -> "No se descargará nada más de esas obras hasta que la vuelvas a activar en cada una. Las demás obras con descarga automática no cambian."
            single -> "Seguirá activada: lo borrado no se vuelve a bajar solo, pero sí los capítulos que se publiquen."
            else -> "Seguirán activadas: lo borrado no se vuelve a bajar solo, pero sí los capítulos que se publiquen."
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

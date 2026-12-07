package com.mangamanhwa.app.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mangamanhwa.app.data.backup.BackupManager

/** Acciones de copia de seguridad (cada una abre el selector de archivos del sistema). */
class BackupActions(
    val exportFull: () -> Unit,
    val importFull: () -> Unit,
    val exportSources: () -> Unit,
    val importSources: () -> Unit,
)

private val OPEN_TYPES = arrayOf("application/json", "text/*", "application/octet-stream")

@Composable
fun rememberBackupActions(manager: BackupManager): BackupActions {
    val createFull = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri?.let { manager.export(it, full = true) }
    }
    val createSources = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri?.let { manager.export(it, full = false) }
    }
    val openFull = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { manager.import(it, onlySources = false) }
    }
    val openSources = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { manager.import(it, onlySources = true) }
    }
    return BackupActions(
        exportFull = { createFull.launch(manager.suggestedName(full = true)) },
        importFull = { openFull.launch(OPEN_TYPES) },
        exportSources = { createSources.launch(manager.suggestedName(full = false)) },
        importSources = { openSources.launch(OPEN_TYPES) },
    )
}

/** Progreso y resultado de crear o restaurar una copia (se ve desde cualquier pantalla). */
@Composable
fun BackupStatusDialog(manager: BackupManager) {
    val status by manager.status.collectAsStateWithLifecycle()
    val current = status ?: return
    AlertDialog(
        onDismissRequest = { if (!current.running) manager.dismiss() },
        title = { Text(current.title) },
        text = {
            if (current.running) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                    Spacer(Modifier.width(16.dp))
                    Text(current.message ?: "Un momento…")
                }
            } else {
                Text(current.message.orEmpty())
            }
        },
        confirmButton = {
            if (!current.running) TextButton(onClick = manager::dismiss) { Text("Aceptar") }
        },
    )
}

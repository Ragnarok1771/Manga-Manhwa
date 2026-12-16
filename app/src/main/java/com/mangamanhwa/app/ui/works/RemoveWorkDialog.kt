package com.mangamanhwa.app.ui.works

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mangamanhwa.app.data.works.RemovalResult
import com.mangamanhwa.app.data.works.WorkData

const val REMOVE_DIALOG_TAG = "remove-dialog"
const val REMOVE_ERASE_TAG = "remove-erase"
const val REMOVE_CONFIRM_TAG = "remove-confirm"
const val REMOVE_ERASE_DIALOG_TAG = "remove-erase-dialog"
const val REMOVE_ERASE_CONFIRM_TAG = "remove-erase-confirm"
const val REMOVE_RESULT_TAG = "remove-result"
const val REMOVE_RETRY_TAG = "remove-retry-mal"
const val REMOVE_UNDO_TAG = "remove-undo"
const val REMOVE_CLOSE_TAG = "remove-close"

/** Dónde quitar la obra. */
enum class RemoveTarget(val label: String, val shiori: Boolean, val mal: Boolean) {
    SHIORI("Solo de Shiori", true, false),
    MAL("Solo de MyAnimeList", false, true),
    BOTH("De los dos", true, true),
    ;

    val tag get() = "remove-option-$name"
}

/** Lo que se queda al quitar una obra solo de la Biblioteca (para «Se conserva»). */
private fun keptLines(data: WorkData): List<String> = data.personalLines()

/**
 * Quitar una obra (M3 §21), con tres pasos:
 * 1. Elegir dónde (Shiori, MyAnimeList o los dos; MyAnimeList solo si está en tu lista de la cuenta conectada)
 *    y leer qué se quita y qué se conserva. Borrar todos tus datos es una casilla aparte, sin marcar.
 * 2. Si se marcó esa casilla, una segunda confirmación con la lista de lo que se borrará.
 * 3. El resultado de cada sitio: si MyAnimeList falla, se dice (no se da por hecho) y se ofrece reintentar o
 *    volver a añadirla a Shiori.
 * [data] null: aún se está mirando lo que hay de la obra.
 */
@Composable
fun RemoveWorkDialog(
    data: WorkData?,
    running: Boolean,
    result: RemovalResult?,
    onConfirm: (shiori: Boolean, fromMal: Boolean, erase: Boolean) -> Unit,
    onRetryMal: () -> Unit,
    onUndo: () -> Unit,
    onDismiss: () -> Unit,
) {
    when {
        result != null -> ResultDialog(data, result, running, onRetryMal, onUndo, onDismiss)
        running -> AlertDialog(
            onDismissRequest = {},
            title = { Text("Quitando…") },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(Modifier.size(24.dp))
                    Text("Un momento.")
                }
            },
            confirmButton = {},
        )
        data == null -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Quitar la obra") },
            text = { Text("Comprobando lo que hay de esta obra en este móvil…") },
            confirmButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
        )
        else -> ChooseDialog(data, onConfirm, onDismiss)
    }
}

@Composable
private fun ChooseDialog(data: WorkData, onConfirm: (Boolean, Boolean, Boolean) -> Unit, onDismiss: () -> Unit) {
    val targets = if (data.mal != null) RemoveTarget.entries else listOf(RemoveTarget.SHIORI)
    var target by remember { mutableStateOf(RemoveTarget.SHIORI) }
    var erase by remember { mutableStateOf(false) }
    var confirmErase by remember { mutableStateOf(false) }
    val eraseShown = target.shiori && data.hasPersonalData
    val willErase = erase && eraseShown
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(REMOVE_DIALOG_TAG),
        title = { Text("Quitar «${data.title}»") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (targets.size > 1) {
                    targets.forEach { t ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectable(selected = target == t, role = Role.RadioButton, onClick = { target = t })
                                .testTag(t.tag),
                        ) {
                            RadioButton(selected = target == t, onClick = null)
                            Text(t.label, modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                }
                if (target.shiori) {
                    Paragraph(
                        if (willErase) "Sale de tu Biblioteca de Shiori." else "Sale de tu Biblioteca de Shiori. Se conserva todo lo tuyo:",
                        bold = true,
                    )
                    if (!willErase) {
                        val kept = keptLines(data)
                        if (kept.isEmpty()) Paragraph("No tiene más datos tuyos.") else kept.forEach { Bullet(it) }
                        Paragraph("Si la vuelves a añadir, lo recuperas todo.")
                        if (data.collections > 0) {
                            Paragraph(
                                "En tus colecciones manuales deja de verse mientras no esté en la Biblioteca, y vuelve a su sitio " +
                                    "si la añades de nuevo. De las colecciones inteligentes sale sola.",
                            )
                        }
                    }
                    if (!target.mal && data.mal != null) {
                        Paragraph("En MyAnimeList no cambia nada, y «Importar mi lista» no la volverá a traer: la añades tú cuando quieras.")
                    }
                }
                if (target.mal) {
                    Paragraph("Sale de tu lista de MyAnimeList: allí se borran su estado, los capítulos leídos y tu nota de MyAnimeList.", bold = true)
                    if (!target.shiori) {
                        Paragraph("En Shiori no cambia nada: sigue en tu Biblioteca con todos tus datos, y la sincronización no la volverá a añadir a MyAnimeList.")
                    }
                    Paragraph("Necesita conexión. Si MyAnimeList falla, te lo diremos y podrás reintentarlo.")
                }
                if (eraseShown) {
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.Checkbox) { erase = !erase }
                            .testTag(REMOVE_ERASE_TAG),
                    ) {
                        Checkbox(checked = erase, onCheckedChange = null)
                        Text("Borrar también todos mis datos de esta obra", modifier = Modifier.padding(start = 8.dp))
                    }
                    if (erase) {
                        Paragraph("Se borrará para siempre de este móvil:", bold = true, error = true)
                        data.personalLines().forEach { Bullet(it, error = true) }
                        Paragraph(
                            "Se conservan la identidad de la obra y su vínculo con MyAnimeList (sin enviar nada), por si vuelves a ella. " +
                                "Solo se recupera restaurando una copia de seguridad anterior.",
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { if (willErase) confirmErase = true else onConfirm(target.shiori, target.mal, false) },
                modifier = Modifier.testTag(REMOVE_CONFIRM_TAG),
            ) { Text(if (willErase) "Continuar" else "Quitar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
    if (confirmErase) {
        AlertDialog(
            onDismissRequest = { confirmErase = false },
            modifier = Modifier.testTag(REMOVE_ERASE_DIALOG_TAG),
            title = { Text("¿Borrar para siempre tus datos de «${data.title}»?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    data.personalLines().forEach { Bullet(it, error = true) }
                    Paragraph("Solo esta obra: las demás no cambian. No se puede deshacer salvo restaurando una copia de seguridad anterior.")
                    if (target.mal) Paragraph("Después se quitará de tu lista de MyAnimeList.")
                }
            },
            confirmButton = {
                TextButton(onClick = { confirmErase = false; onConfirm(true, target.mal, true) }, modifier = Modifier.testTag(REMOVE_ERASE_CONFIRM_TAG)) {
                    Text("Borrar todo", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmErase = false }) { Text("Volver") } },
        )
    }
}

@Composable
private fun ResultDialog(
    data: WorkData?,
    result: RemovalResult,
    running: Boolean,
    onRetryMal: () -> Unit,
    onUndo: () -> Unit,
    onDismiss: () -> Unit,
) {
    val malFailed = result.malRequested && !result.malDone
    AlertDialog(
        onDismissRequest = { if (!running) onDismiss() },
        modifier = Modifier.testTag(REMOVE_RESULT_TAG),
        title = { Text(if (malFailed) (if (result.shiori) "Hecho solo en parte" else "No se pudo quitar") else "Hecho") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (result.shiori) {
                    Paragraph(
                        if (result.erased) "✓ Quitada de tu Biblioteca y borrados todos tus datos de esta obra en este móvil."
                        else "✓ Quitada de tu Biblioteca de Shiori. Tus datos se conservan.",
                    )
                }
                if (result.malRequested) {
                    if (result.malDone) {
                        Paragraph("✓ Quitada de tu lista de MyAnimeList.")
                    } else {
                        Paragraph(
                            "✗ No se pudo quitar de tu lista de MyAnimeList" + (result.malError?.let { ": $it" } ?: ".") +
                                " Sigue en tu lista de allí; en MyAnimeList no ha cambiado nada.",
                            error = true,
                        )
                    }
                }
                if (running) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 8.dp)) {
                        CircularProgressIndicator(Modifier.size(20.dp))
                        Text("Reintentando…")
                    }
                } else {
                    if (malFailed && data?.mal != null) {
                        Button(onClick = onRetryMal, modifier = Modifier.padding(top = 8.dp).testTag(REMOVE_RETRY_TAG)) {
                            Text("Reintentar MyAnimeList")
                        }
                    }
                    if (result.shiori && !result.erased) {
                        OutlinedButton(onClick = onUndo, modifier = Modifier.padding(top = 8.dp).testTag(REMOVE_UNDO_TAG)) {
                            Text("Volver a añadir a Shiori")
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, enabled = !running, modifier = Modifier.testTag(REMOVE_CLOSE_TAG)) { Text("Cerrar") }
        },
    )
}

@Composable
private fun Paragraph(text: String, bold: Boolean = false, error: Boolean = false) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = if (bold) FontWeight.SemiBold else null,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 3.dp),
    )
}

@Composable
private fun Bullet(text: String, error: Boolean = false) {
    Text(
        "• $text",
        style = MaterialTheme.typography.bodyMedium,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(start = 8.dp, top = 1.dp, bottom = 1.dp),
    )
}

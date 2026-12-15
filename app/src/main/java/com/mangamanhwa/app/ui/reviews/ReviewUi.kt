package com.mangamanhwa.app.ui.reviews

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mangamanhwa.app.data.reviews.WorkReviewEntity
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

const val REVIEW_ROW_TAG = "review-row"
const val REVIEW_TEXT_TAG = "review-text"
const val REVIEW_SPOILER_TAG = "review-spoiler-hidden"
const val REVIEW_SHOW_TAG = "review-show"
const val REVIEW_SHEET_TAG = "review-sheet"
const val REVIEW_CLOSE_TAG = "review-close"
const val REVIEW_TITLE_FIELD_TAG = "review-title-field"
const val REVIEW_TEXT_FIELD_TAG = "review-text-field"
const val REVIEW_SPOILER_SWITCH_TAG = "review-spoiler-switch"
const val REVIEW_SAVE_TAG = "review-save"
const val REVIEW_DELETE_TAG = "review-delete"
const val REVIEW_DELETE_CONFIRM_TAG = "review-delete-confirm"

private val DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.forLanguageTag("es"))

/** «3 dic 2026». */
fun reviewDate(epochMs: Long): String = DATE.format(Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()))

/** «Escrita el 3 dic 2026 · editada el 10 dic 2026» (la edición solo si cambió algo después). */
fun reviewDates(review: WorkReviewEntity): String {
    val created = "Escrita el ${reviewDate(review.createdAt)}"
    return if (review.updatedAt > review.createdAt) "$created · editada el ${reviewDate(review.updatedAt)}" else created
}

/**
 * Tu reseña en la ficha (M3 §19). Sin reseña: «Escribir una reseña». Con spoilers, el título y el texto quedan
 * ocultos (el título también puede contar algo) hasta pulsar «Mostrar», solo en esta visita: al volver a la ficha
 * se ocultan otra vez. Pulsar la fila la edita.
 */
@Composable
fun ReviewRow(review: WorkReviewEntity?, onClick: () -> Unit) {
    var revealed by remember(review?.workId) { mutableStateOf(false) }
    var expanded by remember(review?.workId) { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 8.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .testTag(REVIEW_ROW_TAG),
    ) {
        Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(12.dp)) {
            Icon(Icons.AutoMirrored.Outlined.Notes, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                if (review == null) {
                    Text("Sin reseña · Escribir una reseña", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Privada: solo en este móvil y en tus copias de seguridad.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    return@Column
                }
                val hidden = review.spoiler && !revealed
                Text(
                    if (hidden) "Tu reseña (con spoilers)" else review.title ?: "Tu reseña",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                if (hidden) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Contiene spoilers: el título y el texto están ocultos.",
                            style = MaterialTheme.typography.bodySmall,
                            fontStyle = FontStyle.Italic,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f).testTag(REVIEW_SPOILER_TAG),
                        )
                        TextButton(onClick = { revealed = true }, modifier = Modifier.testTag(REVIEW_SHOW_TAG)) { Text("Mostrar") }
                    }
                } else {
                    if (review.spoiler) {
                        Text("Contiene spoilers", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                    }
                    Text(
                        review.text,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = if (expanded) Int.MAX_VALUE else 4,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag(REVIEW_TEXT_TAG),
                    )
                    if (review.text.length > 220 || review.text.count { it == '\n' } >= 4) {
                        TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Ver menos" else "Ver completa") }
                    }
                }
                Text(
                    reviewDates(review),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

/**
 * Escribir, cambiar o borrar tu reseña (M3 §19): título opcional, texto y si contiene spoilers. Se guarda solo
 * en el móvil (y en tus copias). Borrar pide confirmación y no toca nada más de la obra.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReviewSheet(
    review: WorkReviewEntity?,
    onSave: (title: String?, text: String, spoiler: Boolean) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    var title by rememberSaveable(review?.workId) { mutableStateOf(review?.title.orEmpty()) }
    var text by rememberSaveable(review?.workId) { mutableStateOf(review?.text.orEmpty()) }
    var spoiler by rememberSaveable(review?.workId) { mutableStateOf(review?.spoiler ?: false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val changed = review == null || title.trim() != review.title.orEmpty() || text.trim() != review.text || spoiler != review.spoiler
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .imePadding()
                .testTag(REVIEW_SHEET_TAG),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 20.dp, end = 8.dp)) {
                Text("Tu reseña", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                TextButton(onClick = onDismiss, modifier = Modifier.testTag(REVIEW_CLOSE_TAG)) { Text("Cerrar") }
            }
            Text(
                "Privada: solo en este móvil y en tus copias de seguridad. No se envía a MyAnimeList ni a ningún sitio. " +
                    "No hace falta haber terminado la obra.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
            if (review != null) {
                Text(
                    reviewDates(review),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                )
            }
            OutlinedTextField(
                value = title,
                onValueChange = { title = it.take(TITLE_MAX) },
                label = { Text("Título (opcional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp).testTag(REVIEW_TITLE_FIELD_TAG),
            )
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.take(TEXT_MAX) },
                label = { Text("Tu reseña") },
                minLines = 5,
                supportingText = { Text("${text.length} / $TEXT_MAX") },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp).testTag(REVIEW_TEXT_FIELD_TAG),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { spoiler = !spoiler }
                    .padding(horizontal = 20.dp, vertical = 6.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Contiene spoilers", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "En la ficha, el título y el texto quedan ocultos hasta que pulses «Mostrar».",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = spoiler, onCheckedChange = { spoiler = it }, modifier = Modifier.testTag(REVIEW_SPOILER_SWITCH_TAG))
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
            ) {
                if (review != null) {
                    OutlinedButton(onClick = { confirmDelete = true }, modifier = Modifier.testTag(REVIEW_DELETE_TAG)) {
                        Text("Borrar", color = MaterialTheme.colorScheme.error)
                    }
                }
                Spacer(Modifier.weight(1f))
                Button(
                    onClick = { onSave(title.trim().ifEmpty { null }, text.trim(), spoiler); onDismiss() },
                    enabled = text.isNotBlank() && changed,
                    modifier = Modifier.testTag(REVIEW_SAVE_TAG),
                ) { Text("Guardar") }
            }
            if (text.isBlank() && review != null) {
                Text(
                    "Sin texto no hay reseña: para quitarla, usa «Borrar».",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
            }
            Spacer(Modifier.height(16.dp))
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("¿Borrar tu reseña?") },
            text = {
                Text(
                    "Se borra la reseña de esta obra en este móvil. Tu valoración, tu progreso, tus marcadores y lo demás " +
                        "no cambian. Si tienes una copia de seguridad anterior, la reseña sigue en ella.",
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; onDelete(); onDismiss() }, modifier = Modifier.testTag(REVIEW_DELETE_CONFIRM_TAG)) {
                    Text("Borrar", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancelar") } },
        )
    }
}

private const val TITLE_MAX = 120
private const val TEXT_MAX = 10_000

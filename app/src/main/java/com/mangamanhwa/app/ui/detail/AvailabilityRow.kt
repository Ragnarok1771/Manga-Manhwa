package com.mangamanhwa.app.ui.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.mangamanhwa.app.data.works.Availability
import com.mangamanhwa.app.data.works.SearchOutcome
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** "12" o "12.5". */
internal fun chapterNumber(value: Double): String =
    if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()

/** Qué se ve en la ficha sobre si se puede seguir leyendo (y por qué no). */
internal fun availabilityText(state: DetailState): String? {
    val availability = state.availability ?: return null
    val entry = state.library ?: return null
    val read = state.readUpTo
    val detail = when (availability) {
        Availability.CONTINUE, Availability.UP_TO_DATE, Availability.INCOMPLETE -> {
            val latest = entry.latestChapter?.let(::chapterNumber)
            listOfNotNull(
                latest?.let { "su fuente llega al cap. $it" },
                read.takeIf { it > 0 }?.let { "vas por el ${chapterNumber(it)}" },
            ).joinToString("; ")
        }
        Availability.NO_SPANISH -> "su fuente no tiene capítulos en español"
        Availability.ERROR -> "la última revisión de capítulos falló; se volverá a intentar"
        Availability.UNCHECKED -> "aún no se han revisado sus capítulos"
        Availability.NO_SOURCE -> "no tiene dónde leerse"
    }
    val check = state.sourceCheck?.takeIf { it.checkedAt > 0 }
    val search = when (check?.outcome) {
        SearchOutcome.NOT_FOUND -> "Última búsqueda de fuente: ${day(check.checkedAt)}, en ${check.sourcesTried} " +
            "${if (check.sourcesTried == 1) "proveedor" else "proveedores"}: no se encontró con seguridad."
        SearchOutcome.NO_BETTER -> "Última búsqueda de otra fuente: ${day(check.checkedAt)}: ninguna tiene más capítulos."
        else -> null
    }
    return listOfNotNull("Disponibilidad: ${availability.label}" + if (detail.isNotEmpty()) " · $detail" else "", search)
        .joinToString("\n")
}

private fun day(epochMs: Long): String =
    DateTimeFormatter.ofPattern("d MMM", Locale.forLanguageTag("es")).format(Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()))

/**
 * Propuesta de una fuente con más capítulos que la activa: solo se cambia si el usuario lo confirma
 * (conserva estado, progreso, historial y vínculos; la identidad de la obra no cambia).
 */
@Composable
internal fun SuggestionCard(state: DetailState, onAccept: () -> Unit, onDismiss: () -> Unit) {
    val manga = state.suggestion ?: return
    val last = state.sourceCheck?.candidateLast
    var confirm by remember { mutableStateOf(false) }
    val where = manga.sourceName ?: "MangaDex"
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp).testTag("source_suggestion"),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(
                "Hay una fuente con más capítulos: «${manga.title}» en $where" +
                    (last?.let { " (hasta el cap. ${chapterNumber(it)})" } ?: "") + ".",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                "Comprobada con MyAnimeList (mismo título, sin contradecir autores ni país). No se cambia sola.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.padding(top = 4.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                Button(onClick = { confirm = true }) { Text("Cambiar a esta fuente") }
                OutlinedButton(onClick = onDismiss) { Text("Descartar") }
            }
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("¿Cambiar de fuente?") },
            text = {
                Text(
                    "Se leerá en $where. Se conservan el estado, la valoración, lo leído, el historial y el " +
                        "vínculo con MyAnimeList; la obra sigue siendo la misma en Shiori.",
                )
            },
            confirmButton = { TextButton(onClick = { confirm = false; onAccept() }) { Text("Cambiar") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancelar") } },
        )
    }
}

package com.mangamanhwa.app.ui.detail

import android.content.ClipData
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** El texto de "Información técnica" (también lo que se copia con "Copiar todo"). */
internal fun technicalText(identity: WorkIdentity): String = buildString {
    appendLine("Identificador de Shiori: ${identity.workId}")
    appendLine("MyAnimeList: ${identity.malId?.let { "nº $it" } ?: "sin vincular"}")
    if (identity.refs.isEmpty()) appendLine("Referencias de proveedores: ninguna (obra sin fuente)")
    malMetaText(identity.malMeta)?.let { appendLine(it) }
    identity.refs.forEach { appendLine("${it.label}${if (it.active) " (activa)" else ""}: ${it.ref}") }
    if (identity.aliases.isNotEmpty()) appendLine("Otros títulos guardados: ${identity.aliases.joinToString(" · ")}")
}.trimEnd()

/** Los metadatos de MyAnimeList en una línea, con su origen y fecha (null si no se saben). */
internal fun malMetaText(meta: com.mangamanhwa.app.data.mal.MalMetaEntity?): String? {
    meta ?: return null
    val date = java.time.Instant.ofEpochMilli(meta.fetchedAt).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
    return buildList {
        meta.mediaType?.let { add("tipo $it") }
        if (meta.genreList.isNotEmpty()) add("géneros ${meta.genreList.joinToString(", ")}")
        add(com.mangamanhwa.app.data.mal.MalAdult.reason(meta).removePrefix("MyAnimeList: ").replaceFirstChar { it.lowercase() })
        if (meta.authorList.isNotEmpty()) add("autores ${meta.authorList.joinToString(", ")}")
        if (meta.numChapters > 0) add("${meta.numChapters} capítulos en MyAnimeList (no cambia los de tus fuentes)")
        if (meta.altTitleList.isNotEmpty()) add("también «${meta.altTitleList.take(3).joinToString("», «")}»")
    }.joinToString(" · ", prefix = "Datos de MyAnimeList (consultados el ${date.dayOfMonth}/${date.monthValue}/${date.year}): ")
}

/**
 * "Información técnica" de la ficha (plegada): el identificador permanente de Shiori, el número de
 * MyAnimeList y las referencias de cada proveedor, por separado y con botón para copiarlos; y el
 * diagnóstico de capítulos y fuentes.
 */
@Composable
internal fun TechnicalInfo(identity: WorkIdentity, diagnosing: String?, onDiagnose: () -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    fun copy(label: String, text: String) = scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(label, text))) }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).testTag("technical_info"),
    ) {
        Column {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Text("Información técnica", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Text(identity.code, style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace)
                Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null)
            }
            AnimatedVisibility(open) {
                Column(Modifier.padding(start = 12.dp, end = 4.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Field(
                        "Identificador de Shiori",
                        identity.workId,
                        "Es el de la obra en Shiori: no cambia al cambiar de fuente.",
                    ) { copy("Identificador de Shiori", identity.workId) }
                    Field(
                        "MyAnimeList",
                        identity.malId?.let { "nº $it" } ?: "Sin vincular",
                        "Número de la obra en MyAnimeList (solo para el seguimiento).",
                        onCopy = identity.malId?.let { id -> { copy("MyAnimeList", id.toString()) } },
                    )
                    malMetaText(identity.malMeta)?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("mal_meta"))
                    }
                    Text("Referencias de proveedores", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    if (identity.refs.isEmpty()) {
                        Text("Ninguna: la obra no tiene fuente.", style = MaterialTheme.typography.bodySmall)
                    }
                    identity.refs.forEach { ref ->
                        Field(ref.label + if (ref.active) " (activa)" else "", ref.ref, null) { copy(ref.label, ref.ref) }
                    }
                    if (identity.aliases.isNotEmpty()) {
                        Text(
                            "Otros títulos guardados: ${identity.aliases.joinToString(" · ")}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { copy("Información técnica", technicalText(identity)) }) { Text("Copiar todo") }
                        OutlinedButton(onClick = onDiagnose, enabled = diagnosing == null, modifier = Modifier.testTag("diagnose")) {
                            Text("Diagnóstico de capítulos")
                        }
                    }
                    if (diagnosing != null) {
                        LinearProgressIndicator(Modifier.fillMaxWidth().padding(end = 8.dp))
                        Text(diagnosing, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun Field(label: String, value: String, hint: String?, onCopy: (() -> Unit)?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            SelectionContainer { Text(value, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
            hint?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        if (onCopy != null) {
            IconButton(onClick = onCopy) { Icon(Icons.Outlined.ContentCopy, contentDescription = "Copiar $label", modifier = Modifier.size(20.dp)) }
        }
    }
}

/** El resultado del diagnóstico, para leerlo y copiarlo. */
@Composable
internal fun DiagnosisDialog(text: String, onDismiss: () -> Unit, title: String = "Diagnóstico de capítulos") {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                Text(
                    "Solo se ha leído: no se cambió nada. Cópialo y envíalo para revisar el problema.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SelectionContainer {
                    Text(text, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(top = 8.dp))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Diagnóstico de Shiori", text))) }
            }) { Text("Copiar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}

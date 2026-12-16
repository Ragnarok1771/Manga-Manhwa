package com.mangamanhwa.app.ui.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.mangamanhwa.app.data.covers.CoverCandidate
import com.mangamanhwa.app.data.covers.CoverOrigin

internal const val COVER_TAG = "detail-cover"
internal const val COVER_SHEET_TAG = "cover-sheet"
internal const val COVER_OPTION_TAG = "cover-option"
internal const val COVER_AUTO_TAG = "cover-automatic"

/**
 * «Portada…» (M4 §5): las portadas compatibles encontradas, cada una con su procedencia, para elegir una.
 * Elegir solo cambia la imagen: la fuente de lectura, los capítulos y el progreso siguen igual.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CoverChooser(
    title: String,
    candidates: List<CoverCandidate>,
    searching: Boolean,
    notice: String?,
    current: String?,
    manual: Boolean,
    onChoose: (CoverCandidate) -> Unit,
    onAutomatic: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, modifier = Modifier.testTag(COVER_SHEET_TAG)) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            Text("Portada", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "Elige una de las portadas compatibles. Solo cambia la imagen: la fuente de lectura, los capítulos y tu " +
                    "progreso no cambian. Una portada elegida por ti no se sustituye sola.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (manual) {
                TextButton(onClick = onAutomatic, enabled = !searching, modifier = Modifier.testTag(COVER_AUTO_TAG)) {
                    Text("Volver a la portada automática")
                }
            }
            if (searching) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 12.dp)) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("Buscando portadas en las fuentes de esta obra…", style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (notice != null) {
                Text(
                    notice,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            }
        }
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp),
        ) {
            items(candidates, key = { it.url }) { c ->
                CoverOption(c, selected = c.url == current, onClick = { onChoose(c) })
            }
        }
    }
}

@Composable
private fun CoverOption(c: CoverCandidate, selected: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = "Usar esta portada", onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .testTag(COVER_OPTION_TAG),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .width(64.dp)
                .height(92.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .then(
                    if (selected) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp))
                    else Modifier,
                ),
        ) {
            Icon(
                Icons.AutoMirrored.Filled.MenuBook,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            )
            AsyncImage(model = c.url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(originText(c), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            c.note?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (selected) {
                Text("La que se ve ahora", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
        }
        if (selected) Icon(Icons.Default.Check, contentDescription = "Seleccionada", tint = MaterialTheme.colorScheme.primary)
    }
}

/** «De la fuente de lectura (Nombre)», «De MyAnimeList»… */
internal fun originText(c: CoverCandidate): String = when (c.origin) {
    CoverOrigin.READ, CoverOrigin.LINKED -> c.origin.label + (c.sourceName?.let { " ($it)" } ?: "")
    else -> c.origin.label
}

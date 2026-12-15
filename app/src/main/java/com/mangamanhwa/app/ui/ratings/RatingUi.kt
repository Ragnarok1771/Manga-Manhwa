package com.mangamanhwa.app.ui.ratings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mangamanhwa.app.data.ratings.RatingCriterion
import com.mangamanhwa.app.data.ratings.RatingMath
import com.mangamanhwa.app.data.ratings.RatingMode
import com.mangamanhwa.app.data.ratings.RatingWeights
import com.mangamanhwa.app.data.ratings.WorkRating
import com.mangamanhwa.app.data.ratings.formatScore
import kotlin.math.roundToInt

const val RATING_ROW_TAG = "rating-row"
const val RATING_SHEET_TAG = "rating-sheet"
const val RATING_CLOSE_TAG = "rating-close"
const val QUICK_SLIDER_TAG = "rating-quick-slider"
const val QUICK_SAVE_TAG = "rating-quick-save"
const val ADVANCED_SAVE_TAG = "rating-advanced-save"
const val ADVANCED_RESULT_TAG = "rating-advanced-result"
const val WEIGHTS_SAVE_TAG = "rating-weights-save"
const val WEIGHTS_SUM_TAG = "rating-weights-sum"

/** "8,5 (rápida)", "8,35 (avanzada)"; null si la obra está sin valorar. */
fun ratingSummary(rating: WorkRating?): String? {
    val score = rating?.effective ?: return null
    val mode = if (rating.effectiveMode == RatingMode.ADVANCED) "avanzada" else "rápida"
    return "${formatScore(score)} ($mode)"
}

/** Un valor del deslizador (1–10) llevado a medios puntos. */
private fun half(value: Float): Double = ((value * 2).roundToInt() / 2.0).coerceIn(1.0, 10.0)

/**
 * La fila de la ficha (M3 §14): tu valoración en Shiori, y aparte, si la hay y se quiere ver, tu nota en
 * MyAnimeList. Nunca se mezclan ni se copian de una a otra.
 */
@Composable
fun RatingRow(rating: WorkRating?, malScore: Int?, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 10.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .testTag(RATING_ROW_TAG),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(12.dp)) {
            val summary = ratingSummary(rating)
            Icon(
                if (summary != null) Icons.Filled.Star else Icons.Outlined.StarOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (summary != null) "Tu valoración en Shiori: $summary" else "Sin valorar en Shiori · Valorar",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                val draft = rating?.takeIf { it.hasAdvanced && !it.advanced.complete }
                if (draft != null) {
                    Text(
                        draft.advanced.missing.size.let { n -> if (n == 1) "Avanzada en borrador: falta 1 criterio" else "Avanzada en borrador: faltan $n criterios" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (malScore != null && malScore > 0) {
                    Text(
                        "Tu nota en MyAnimeList: $malScore/10 (aparte; Shiori no la cambia)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/**
 * Hoja para valorar (M3 §15–18): rápida (1–10 en medios puntos) y avanzada (siete criterios con pesos), cuál es
 * la principal, y quitar cada una con confirmación. Todo se guarda solo en el móvil.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RatingSheet(
    rating: WorkRating?,
    currentWeights: RatingWeights,
    onQuick: (Double) -> Unit,
    onClearQuick: () -> Unit,
    onSaveAdvanced: (Map<RatingCriterion, Double>) -> Unit,
    onClearAdvanced: () -> Unit,
    onPrimary: (RatingMode) -> Unit,
    onApplyWeights: () -> Unit,
    onSaveWeights: (RatingWeights) -> Unit,
    onDismiss: () -> Unit,
) {
    var tab by remember { mutableStateOf(if (rating?.primary == RatingMode.ADVANCED) 1 else 0) }
    var confirm by remember { mutableStateOf<RatingMode?>(null) }
    var editWeights by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .testTag(RATING_SHEET_TAG),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 20.dp, end = 8.dp)) {
                Text("Tu valoración", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                TextButton(onClick = onDismiss, modifier = Modifier.testTag(RATING_CLOSE_TAG)) { Text("Cerrar") }
            }
            Text(
                "Solo de Shiori y de este móvil: no se envía a MyAnimeList ni cambia tu nota de allí.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
            if (rating != null && rating.quick != null && rating.hasAdvanced) {
                PrimaryChooser(rating, onPrimary)
            }
            PrimaryTabRow(selectedTabIndex = tab, modifier = Modifier.padding(top = 8.dp)) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Rápida") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Avanzada") })
            }
            Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                if (tab == 0) {
                    QuickTab(rating, onQuick, onClear = { confirm = RatingMode.QUICK })
                } else {
                    AdvancedTab(
                        rating, currentWeights, onSaveAdvanced,
                        onClear = { confirm = RatingMode.ADVANCED },
                        onApplyWeights = onApplyWeights,
                        onEditWeights = { editWeights = true },
                    )
                }
            }
        }
    }
    confirm?.let { mode ->
        val other = if (mode == RatingMode.QUICK) rating?.hasAdvanced == true else rating?.quick != null
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(if (mode == RatingMode.QUICK) "¿Quitar la valoración rápida?" else "¿Quitar la valoración avanzada?") },
            text = {
                Text(
                    if (other) {
                        "Se quita solo esta. La ${if (mode == RatingMode.QUICK) "avanzada" else "rápida"} se queda y pasa a ser la principal."
                    } else {
                        "La obra quedará sin valorar. No cambia nada en MyAnimeList ni en otras obras."
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (mode == RatingMode.QUICK) onClearQuick() else onClearAdvanced()
                    confirm = null
                }) { Text("Quitar") }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancelar") } },
        )
    }
    if (editWeights) {
        WeightsDialog(
            current = currentWeights,
            preview = rating?.takeIf { it.hasAdvanced }?.scores,
            previewBefore = rating?.advanced?.score,
            onSave = { onSaveWeights(it); editWeights = false },
            onDismiss = { editWeights = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PrimaryChooser(rating: WorkRating, onPrimary: (RatingMode) -> Unit) {
    Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
        Text("Principal", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            RatingMode.entries.forEachIndexed { i, mode ->
                val value = when (mode) {
                    RatingMode.QUICK -> rating.quick?.let(::formatScore)
                    RatingMode.ADVANCED -> rating.advanced.score?.let(::formatScore) ?: "borrador"
                }
                SegmentedButton(
                    selected = rating.primary == mode,
                    onClick = { onPrimary(mode) },
                    shape = SegmentedButtonDefaults.itemShape(i, RatingMode.entries.size),
                    modifier = Modifier.testTag("rating-primary-${mode.name}"),
                ) { Text("${mode.label} · $value") }
            }
        }
        Text(
            buildString {
                append("En la Biblioteca, el orden, los filtros y el Resumen se usa la principal; nunca se suman ni se promedian. ")
                if (rating.effectiveMode != null && rating.effectiveMode != rating.primary) {
                    append("Ahora se usa la ${if (rating.effectiveMode == RatingMode.QUICK) "rápida" else "avanzada"}, porque la principal no tiene nota.")
                }
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.QuickTab(rating: WorkRating?, onQuick: (Double) -> Unit, onClear: () -> Unit) {
    var draft by remember(rating?.quick) { mutableStateOf(rating?.quick) }
    Text(
        draft?.let { formatScore(it) } ?: "Sin valorar",
        style = MaterialTheme.typography.displaySmall,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.align(Alignment.CenterHorizontally).testTag("rating-quick-value"),
    )
    Text(
        "De 1 a 10, en medios puntos. «Sin valorar» no es un 0.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Slider(
        value = (draft ?: 5.5).toFloat(),
        onValueChange = { draft = half(it) },
        valueRange = 1f..10f,
        steps = 17,
        modifier = Modifier.fillMaxWidth().testTag(QUICK_SLIDER_TAG),
    )
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        IconButton(onClick = { draft = ((draft ?: 5.5) - 0.5).coerceAtLeast(1.0) }) { Text("−", style = MaterialTheme.typography.titleLarge) }
        IconButton(onClick = { draft = ((draft ?: 5.5) + 0.5).coerceAtMost(10.0) }) { Text("+", style = MaterialTheme.typography.titleLarge) }
        Spacer(Modifier.weight(1f))
        if (rating?.quick != null) TextButton(onClick = onClear) { Text("Quitar") }
        Button(
            onClick = { draft?.let(onQuick) },
            enabled = draft != null && draft != rating?.quick,
            modifier = Modifier.testTag(QUICK_SAVE_TAG),
        ) { Text("Guardar") }
    }
}

@Composable
private fun AdvancedTab(
    rating: WorkRating?,
    currentWeights: RatingWeights,
    onSave: (Map<RatingCriterion, Double>) -> Unit,
    onClear: () -> Unit,
    onApplyWeights: () -> Unit,
    onEditWeights: () -> Unit,
) {
    // Los pesos de esta valoración: los suyos si ya existe; si es nueva, los generales.
    val weights = if (rating?.hasAdvanced == true) rating.weights else currentWeights
    val draft = remember(rating?.entity?.scores) { mutableStateMapOf<RatingCriterion, Double>().apply { putAll(rating?.scores.orEmpty()) } }
    val result = RatingMath.advanced(draft, weights)

    Text(
        "Puntúa cada criterio de 1 a 10. La nota es la media con los pesos de cada uno. Un criterio sin puntuar no " +
            "cuenta como 0: mientras falte alguno, es un borrador.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    RatingCriterion.entries.forEach { c ->
        val w = weights.of(c)
        val value = draft[c]
        Column(Modifier.padding(top = 10.dp).testTag("criterion-${c.key}")) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${c.label} · $w %", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (w == 0) "${c.hint}. Peso 0: no cuenta." else c.hint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    value?.let { formatScore(it) } ?: "Sin puntuar",
                    style = MaterialTheme.typography.titleMedium,
                    color = if (value == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                )
                if (value != null) {
                    TextButton(onClick = { draft.remove(c) }) { Text("Quitar") }
                }
            }
            Slider(
                value = (value ?: 5.5).toFloat(),
                onValueChange = { draft[c] = half(it) },
                valueRange = 1f..10f,
                steps = 17,
                // Sin puntuar: el deslizador se ve apagado (su posición no es una nota).
                modifier = Modifier.fillMaxWidth().alpha(if (value == null) 0.35f else 1f).testTag("criterion-slider-${c.key}"),
            )
        }
    }
    HorizontalDivider(Modifier.padding(vertical = 8.dp))
    // Desglose: criterio, peso, puntuación y lo que aporta.
    Column(Modifier.testTag(ADVANCED_RESULT_TAG)) {
        Text(
            result.score?.let { "Nota: ${formatScore(it)}" }
                ?: if (draft.isEmpty()) "Aún sin puntuar" else "Borrador: falta ${result.missing.joinToString(", ") { it.label }}",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
        weights.counted.forEach { c ->
            val s = draft[c]
            Text(
                "${c.label}: ${s?.let(::formatScore) ?: "—"} × ${weights.of(c)} %" +
                    (s?.let { " = ${formatScore(java.math.BigDecimal.valueOf(it).multiply(java.math.BigDecimal(weights.of(c))).divide(java.math.BigDecimal(100), 2, java.math.RoundingMode.HALF_UP).toDouble())}" } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    // Pesos: los de esta valoración y, si los generales son otros, recalcular solo si se pide.
    if (rating?.hasAdvanced == true && rating.weights != currentWeights) {
        val withCurrent = RatingMath.advanced(rating.scores, currentWeights).score
        Text(
            "Esta valoración conserva los pesos con los que la hiciste. Con los actuales sería " +
                (withCurrent?.let(::formatScore) ?: "un borrador") + ".",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 8.dp),
        )
        OutlinedButton(onClick = onApplyWeights, modifier = Modifier.testTag("rating-apply-weights")) { Text("Usar los pesos actuales en esta obra") }
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        TextButton(onClick = onEditWeights) { Text("Pesos…") }
        Spacer(Modifier.weight(1f))
        if (rating?.hasAdvanced == true) TextButton(onClick = onClear) { Text("Quitar") }
        Button(
            onClick = { onSave(draft.toMap()) },
            enabled = draft.isNotEmpty() && draft.toMap() != rating?.scores.orEmpty(),
            modifier = Modifier.testTag(ADVANCED_SAVE_TAG),
        ) { Text(if (result.complete) "Guardar" else "Guardar borrador") }
    }
}

/**
 * Pesos de la valoración avanzada (M3 §17): deben sumar exactamente 100 para guardarlos; «Restablecer» vuelve a
 * los originales. [preview]: puntuaciones de la obra abierta, para ver cómo cambiaría su nota. Las valoraciones
 * ya guardadas no cambian (cada una conserva sus pesos).
 */
@Composable
fun WeightsDialog(
    current: RatingWeights,
    preview: Map<RatingCriterion, Double>?,
    previewBefore: Double?,
    onSave: (RatingWeights) -> Unit,
    onDismiss: () -> Unit,
) {
    var weights by remember(current) { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Pesos de la valoración avanzada") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "Se usan en las valoraciones avanzadas nuevas. Las ya guardadas conservan los suyos; para recalcular " +
                        "una, ábrela y pulsa «Usar los pesos actuales».",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                RatingCriterion.entries.forEach { c ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp).testTag("weight-${c.key}")) {
                        Text(c.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        IconButton(onClick = { weights = weights.with(c, weights.of(c) - 1) }, modifier = Modifier.size(36.dp).testTag("weight-minus-${c.key}")) { Text("−") }
                        Text("${weights.of(c)} %", style = MaterialTheme.typography.titleSmall, modifier = Modifier.width(48.dp))
                        IconButton(onClick = { weights = weights.with(c, weights.of(c) + 1) }, modifier = Modifier.size(36.dp).testTag("weight-plus-${c.key}")) { Text("+") }
                    }
                    Slider(
                        value = weights.of(c).toFloat(),
                        onValueChange = { weights = weights.with(c, (it / 5f).roundToInt() * 5) },
                        valueRange = 0f..100f,
                        steps = 19,
                        modifier = Modifier.fillMaxWidth().height(28.dp),
                    )
                }
                val sum = weights.sum
                Text(
                    when {
                        sum == 100 -> "Suma: 100 %"
                        sum < 100 -> "Suma: $sum % (faltan ${100 - sum})"
                        else -> "Suma: $sum % (sobran ${sum - 100})"
                    },
                    style = MaterialTheme.typography.titleSmall,
                    color = if (sum == 100) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 8.dp).testTag(WEIGHTS_SUM_TAG),
                )
                if (preview != null && weights.isValid) {
                    val after = RatingMath.advanced(preview, weights).score
                    Text(
                        "Esta obra con estos pesos: ${after?.let(::formatScore) ?: "borrador"}" +
                            (previewBefore?.let { " (ahora ${formatScore(it)})" } ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                TextButton(onClick = { weights = RatingWeights.DEFAULT }, enabled = !weights.isDefault) { Text("Restablecer los originales") }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(weights) }, enabled = weights.isValid, modifier = Modifier.testTag(WEIGHTS_SAVE_TAG)) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

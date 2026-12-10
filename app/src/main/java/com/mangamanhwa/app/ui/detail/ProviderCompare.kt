package com.mangamanhwa.app.ui.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.mangamanhwa.app.data.WorkFormat
import com.mangamanhwa.app.data.works.CandidateFacts
import com.mangamanhwa.app.data.works.CoverageState
import com.mangamanhwa.app.data.works.MatchLevel
import com.mangamanhwa.app.data.works.ProviderEligibility
import com.mangamanhwa.app.data.works.ProviderCandidate
import com.mangamanhwa.app.data.works.ProviderRanking
import com.mangamanhwa.app.data.works.Recommendation

const val COMPARATOR_TAG = "provider-comparator"
const val RECOMMENDED_TAG = "provider-recommended"
fun coverageTag(ref: String) = "coverage-$ref"

/** Lo que se ve de lo comprobado de una fuente (texto, sin Android: también para las pruebas). */
object CoverageText {
    /** Línea principal: nunca dice 0 si no se ha comprobado o si falló. */
    fun headline(state: CoverageState?): String = when (state) {
        null, CoverageState.Unknown -> "Capítulos sin comprobar"
        CoverageState.Checking -> "Comprobando capítulos…"
        is CoverageState.Failed -> "No se pudo comprobar (error de la fuente): no se sabe cuántos tiene"
        is CoverageState.TimedOut -> "No respondió a tiempo: no se sabe cuántos tiene"
        is CoverageState.Counted -> {
            val c = state.coverage
            when {
                state.isZero && c.excluded > 0 -> "0 capítulos de la historia (comprobado; solo ${c.excluded} avisos o anuncios)"
                state.isZero -> "0 capítulos (comprobado)"
                c.narrative == 0 -> "${c.unknown} sin clasificar (sin número: no se sabe si son de la historia)"
                else -> "${c.narrative} ${if (c.narrative == 1) "capítulo" else "capítulos"} de la historia · último ${number(c.last)}"
            }
        }
    }

    /** Detalles: idioma, huecos, extras, avisos fuera, dudas y la fecha de la comprobación. */
    fun details(state: CoverageState?, now: Long = System.currentTimeMillis()): String? {
        val counted = state as? CoverageState.Counted
        val at = when (state) {
            is CoverageState.Counted -> state.checkedAt
            is CoverageState.Failed -> state.checkedAt
            is CoverageState.TimedOut -> state.checkedAt
            else -> return null
        }
        val parts = buildList {
            if (counted != null && !counted.isZero) {
                val c = counted.coverage
                if (c.languages.isNotEmpty()) add(c.languages.map(::language).distinct().sorted().joinToString("/"))
                if (c.first != null && c.first > 1.0) add("empieza en el ${number(c.first)}")
                when {
                    c.restartedNumbering -> add("numeración por volumen")
                    c.gaps.isEmpty() -> add("sin huecos")
                    else -> add("faltan ${c.missing} (${c.gapsText()})")
                }
                if (c.incompleteSplits.isNotEmpty()) {
                    val n = c.incompleteSplits.size
                    add("$n ${if (n == 1) "capítulo partido incompleto" else "capítulos partidos incompletos"} (${c.incompleteSplits.sorted().take(3).joinToString(", ")})")
                }
                if (c.ineligible > 0) add("${c.ineligible} en otros idiomas (no cuentan)")
                if (c.extras > 0) add("${c.extras} ${if (c.extras == 1) "extra" else "extras"}")
                if (c.excluded > 0) add("${c.excluded} ${if (c.excluded == 1) "aviso" else "avisos"} fuera")
                if (c.unknown > 0 && c.narrative > 0) add("${c.unknown} sin clasificar")
            }
            add("comprobado ${ago(at, now)}")
        }
        return parts.joinToString(" · ")
    }

    /** ¿Tiene el capítulo que le toca al usuario? null si no aplica o no se sabe. */
    fun next(state: CoverageState?, next: Double?): Pair<String, Boolean>? {
        val counted = state as? CoverageState.Counted ?: return null
        val n = next ?: return null
        return if (counted.coverage.has(n) && !counted.coverage.hasComplete(n)) {
            "Solo tiene parte de tu siguiente capítulo (${number(n)})" to false
        } else if (counted.coverage.has(n)) {
            "Tiene tu siguiente capítulo (${number(n)})" to true
        } else {
            "No tiene tu siguiente capítulo (${number(n)})" to false
        }
    }

    fun language(code: String): String = when (code) {
        "es-la", "es-419" -> "ES-LA"
        "es" -> "ES"
        else -> code.uppercase()
    }

    fun number(n: Double?): String = when {
        n == null -> "?"
        n % 1.0 == 0.0 -> n.toLong().toString()
        else -> n.toString()
    }

    fun ago(at: Long, now: Long): String {
        val minutes = ((now - at) / 60_000).coerceAtLeast(0)
        return when {
            minutes < 1 -> "ahora"
            minutes < 60 -> "hace $minutes min"
            minutes < 24 * 60 -> "hace ${minutes / 60} h"
            else -> "el " + java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault())
                .format(java.time.format.DateTimeFormatter.ofPattern("dd/MM"))
        }
    }

    /** "Recomendada" si se comprobó todo; si no, "Mejor comprobada" (no se presume que lo tenga todo). */
    fun badge(r: Recommendation): String = when {
        !r.confirmed -> "Más capítulos · sin confirmar"
        r.complete -> "Recomendada"
        else -> "Mejor comprobada"
    }

    fun retryable(state: CoverageState?): Boolean =
        state == null || state == CoverageState.Unknown || state is CoverageState.Failed || state is CoverageState.TimedOut
}

/** Lo comprobado de una fuente, en dos o tres líneas, con su botón de comprobar si hace falta. */
@Composable
internal fun CoverageLines(ref: String, state: CoverageState?, next: Double?, onCheck: (() -> Unit)?) {
    Column(Modifier.testTag(coverageTag(ref))) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (state == CoverageState.Checking) {
                CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(12.dp))
                Spacer(Modifier.size(6.dp))
            }
            val failed = state is CoverageState.Failed || state is CoverageState.TimedOut
            Text(
                CoverageText.headline(state),
                style = MaterialTheme.typography.bodySmall,
                fontWeight = if (state is CoverageState.Counted && !state.isZero) FontWeight.SemiBold else FontWeight.Normal,
                color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (onCheck != null && CoverageText.retryable(state)) {
                TextButton(onClick = onCheck, modifier = Modifier.heightIn(max = 32.dp)) {
                    Text(if (state == null || state == CoverageState.Unknown) "Comprobar" else "Reintentar", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        CoverageText.next(state, next)?.let { (text, ok) ->
            Text(
                text,
                style = MaterialTheme.typography.bodySmall,
                color = if (ok) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error,
            )
        }
        CoverageText.details(state)?.let {
            Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun Badge(text: String, container: Color, content: Color, tag: String? = null) {
    Surface(
        color = container,
        contentColor = content,
        shape = RoundedCornerShape(6.dp),
        modifier = if (tag != null) Modifier.testTag(tag) else Modifier,
    ) {
        Text(text, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp))
    }
}

/**
 * "Fuentes de esta obra": todas las fuentes vinculadas con lo que tiene cada una, la activa y la
 * recomendada; se cambia sin volver a buscar. Lo guardado se ve al momento; "Actualizar" vuelve a
 * preguntar a todas.
 */
internal const val COMPARATOR_NOTICE_TAG = "comparator-notice"

internal fun detachTag(ref: String) = "detach:$ref"

internal fun verdictTag(ref: String, verdict: MatchLevel?) = "verdict:${verdict?.name ?: "AUTO"}:$ref"

@Composable
internal fun ComparatorDialog(
    refs: List<WorkRef>,
    coverage: Map<String, CoverageState>,
    next: Double?,
    onCheck: (WorkRef) -> Unit,
    onUse: (WorkRef) -> Unit,
    onRefresh: () -> Unit,
    onSearchOthers: () -> Unit,
    onDismiss: () -> Unit,
    facts: Map<String, CandidateFacts> = emptyMap(),
    workTitle: String = "",
    workFormat: WorkFormat? = null,
    workMalId: Int? = null,
    notice: String? = null,
    onDetach: (WorkRef) -> Unit = {},
    onVerdict: (WorkRef, MatchLevel?) -> Unit = { _, _ -> },
) {
    val active = refs.firstOrNull { it.active }?.ref
    // Estar vinculada no prueba que sea el cómic (auditoría v1.0.74 §2): cada fuente se juzga con lo que
    // dice ella misma (su título, formato, número de MyAnimeList y capítulos), no con los datos de la obra.
    // Las que no son la obra no se recomiendan y se ofrece separarlas, sin borrar nada.
    val reference = (active?.let { coverage[it] } as? CoverageState.Counted)?.coverage?.last
    val eligibility = refs.associate { r ->
        val own = ProviderEligibility.withCoverage(facts[r.ref], coverage[r.ref]).copy(linked = true, active = r.active)
        r.ref to ProviderEligibility.judge(own.ownTitle ?: workTitle, true, own, workTitle, workFormat, workMalId, reference)
    }
    val candidates = refs.map { r ->
        ProviderCandidate(r.ref, coverage[r.ref] ?: CoverageState.Unknown, level = eligibility[r.ref]?.level ?: MatchLevel.CONFIRMED)
    }
    var confirmDetach by remember { mutableStateOf<WorkRef?>(null) }
    val recommendation = ProviderRanking.recommend(candidates, next, active)
    val order = ProviderRanking.sorted(candidates, next, active).map { it.ref }
    val sorted = refs.sortedBy { order.indexOf(it.ref) }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(COMPARATOR_TAG),
        title = { Text("Fuentes de esta obra") },
        text = {
            Column {
                Text(
                    "Al cambiar de fuente se conservan el estado, los capítulos leídos, la valoración, el historial, las " +
                        "descargas y los vínculos. La página a medias no pasa a otra fuente (puede estar paginada distinto).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.size(6.dp))
                Text(recommendation.text, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                notice?.let {
                    Spacer(Modifier.size(6.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.testTag(COMPARATOR_NOTICE_TAG))
                }
                Spacer(Modifier.size(8.dp))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.heightIn(max = 420.dp)) {
                    items(sorted, key = { it.ref }) { r ->
                        Column(Modifier.fillMaxWidth()) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(r.label, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f, fill = false))
                                if (r.active) Badge("Activa", MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
                                if (r.ref == recommendation.best) {
                                    Badge(CoverageText.badge(recommendation), Color(0xFFDCEFD9), Color(0xFF1B5E20), RECOMMENDED_TAG)
                                }
                            }
                            val judged = eligibility[r.ref]
                            val verdict = facts[r.ref]?.userVerdict
                            if (judged?.usable != false) CoverageLines(r.ref, coverage[r.ref], next, onCheck = if (r.installed) ({ onCheck(r) }) else null)
                            if (judged != null && !judged.usable) {
                                Text(
                                    "${judged.reason}: revisa esta asociación. No se recomienda.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.testTag(eligibilityTag(r.ref)),
                                )
                                if (r.active) {
                                    Text(
                                        "Para separarla, lee antes en otra fuente.",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                } else {
                                    Row {
                                        TextButton(onClick = { confirmDetach = r }, modifier = Modifier.testTag(detachTag(r.ref))) {
                                            Text("Separar de esta obra")
                                        }
                                        if (verdict == MatchLevel.INCOMPATIBLE) {
                                            TextButton(onClick = { onVerdict(r, null) }, modifier = Modifier.testTag(verdictTag(r.ref, null))) { Text("Deshacer") }
                                        } else {
                                            TextButton(onClick = { onVerdict(r, MatchLevel.CONFIRMED) }, modifier = Modifier.testTag(verdictTag(r.ref, MatchLevel.CONFIRMED))) {
                                                Text("Sí es esta obra")
                                            }
                                        }
                                    }
                                }
                            } else {
                                if (judged != null && judged.level == MatchLevel.UNCERTAIN) {
                                    Text(
                                        judged.reason,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.tertiary,
                                        modifier = Modifier.testTag(eligibilityTag(r.ref)),
                                    )
                                } else if (verdict == MatchLevel.CONFIRMED) {
                                    Text(
                                        "Confirmada por ti como fuente de esta obra.",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (!r.installed) {
                                    Text("Extensión no instalada: se muestra lo último que se supo.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                                }
                                Row {
                                    if (r.installed && !r.active) TextButton(onClick = { onUse(r) }) { Text("Leer en esta fuente") }
                                    if (verdict == MatchLevel.CONFIRMED) {
                                        TextButton(onClick = { onVerdict(r, null) }, modifier = Modifier.testTag(verdictTag(r.ref, null))) { Text("Deshacer") }
                                    } else if (judged?.level == MatchLevel.UNCERTAIN) {
                                        TextButton(onClick = { onVerdict(r, MatchLevel.CONFIRMED) }, modifier = Modifier.testTag(verdictTag(r.ref, MatchLevel.CONFIRMED))) {
                                            Text("Sí es")
                                        }
                                        if (!r.active) {
                                            TextButton(onClick = { onVerdict(r, MatchLevel.INCOMPATIBLE) }, modifier = Modifier.testTag(verdictTag(r.ref, MatchLevel.INCOMPATIBLE))) {
                                                Text("No es")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
        dismissButton = {
            Row {
                TextButton(onClick = onSearchOthers) { Text("Buscar otras") }
                TextButton(onClick = onRefresh) { Text("Actualizar") }
            }
        },
    )
    confirmDetach?.let { r ->
        AlertDialog(
            onDismissRequest = { confirmDetach = null },
            title = { Text("Separar «${r.label}»") },
            text = {
                Text(
                    "Dejará de ser una fuente de esta obra y pasará a ser una obra aparte. No se borra nada: el estado, " +
                        "los capítulos leídos, el historial, las descargas y los vínculos siguen en esta obra.",
                )
            },
            confirmButton = { TextButton(onClick = { confirmDetach = null; onDetach(r) }) { Text("Separar") } },
            dismissButton = { TextButton(onClick = { confirmDetach = null }) { Text("Cancelar") } },
        )
    }
}

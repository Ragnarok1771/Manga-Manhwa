package com.mangamanhwa.app.ui.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import coil3.compose.AsyncImage
import com.mangamanhwa.app.data.Manga
import com.mangamanhwa.app.data.WorkFormat
import com.mangamanhwa.app.data.works.CandidateFacts
import com.mangamanhwa.app.data.works.CoverageState
import com.mangamanhwa.app.data.works.Eligibility
import com.mangamanhwa.app.data.works.MatchLevel
import com.mangamanhwa.app.data.works.ProviderEligibility
import com.mangamanhwa.app.data.works.Editions
import com.mangamanhwa.app.data.works.ProviderCandidate
import com.mangamanhwa.app.data.works.ProviderRanking
import com.mangamanhwa.app.data.works.Recommendation

/**
 * Buscar la obra en las otras fuentes (extensiones instaladas y MangaDex) y pasarla a la elegida.
 * Si está en la biblioteca se conservan su estado, los capítulos leídos y el vínculo con MyAnimeList.
 */
@Composable
internal fun OtherSourcesDialog(
    initialQuery: String,
    inLibrary: Boolean,
    results: List<SourceHit>,
    searching: Boolean,
    progress: String?,
    failed: List<String> = emptyList(),
    onSearch: (String) -> Unit,
    onPick: (SourceHit) -> Unit,
    onDismiss: () -> Unit,
    /** Lo comprobado de cada candidata (por su id) y de la fuente activa. */
    coverage: Map<String, CoverageState> = emptyMap(),
    /** El capítulo que le toca al usuario (se mira si cada una lo tiene). */
    next: Double? = null,
    /** La fuente activa y su nombre (para compararla con las candidatas). */
    activeRef: String? = null,
    activeName: String? = null,
    onCheck: (Manga) -> Unit = {},
    /** Lo comprobado de cada candidata para saber si es la misma obra (formato, MyAnimeList…). */
    facts: Map<String, CandidateFacts> = emptyMap(),
    /** El título, formato y número de MyAnimeList de la obra que se lee. */
    workTitle: String = initialQuery,
    workFormat: WorkFormat? = null,
    workMalId: Int? = null,
) {
    var query by rememberSaveable { mutableStateOf(initialQuery) }
    val ranked = rankHits(results, coverage, next, activeRef, workTitle, facts, workFormat, workMalId)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Buscar en otras fuentes") },
        text = {
            Column {
                Text(
                    if (inLibrary) {
                        "Elige dónde leerla. Se pasa con su estado, los capítulos leídos y el vínculo con MyAnimeList."
                    } else {
                        "Elige dónde leerla."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.size(8.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    label = { Text("Título") },
                    trailingIcon = {
                        IconButton(onClick = { onSearch(query) }) { Icon(Icons.Outlined.Search, contentDescription = "Buscar") }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSearch(query) }),
                    modifier = Modifier.fillMaxWidth(),
                )
                CandidateList(ranked, coverage, next, activeRef, activeName, searching, progress, failed, onPick, onCheck)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}

/**
 * Las candidatas de "Buscar en otras fuentes" con lo comprobado de cada una (antes de elegir), la
 * fuente actual para comparar y la recomendada destacada.
 */
@Composable
internal fun CandidateList(
    ranked: RankedHits,
    coverage: Map<String, CoverageState>,
    next: Double?,
    activeRef: String?,
    activeName: String?,
    searching: Boolean,
    progress: String?,
    failed: List<String>,
    onPick: (SourceHit) -> Unit,
    onCheck: (Manga) -> Unit,
) {
    val visible = ranked.hits
    Column {
        if (activeRef != null) {
            Spacer(Modifier.size(6.dp))
            Text(
                "Tu fuente actual (${activeName ?: "activa"}): " + CoverageText.headline(coverage[activeRef]),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (visible.isNotEmpty()) {
            Spacer(Modifier.size(4.dp))
            Text(ranked.recommendation.text, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
        }
        if (searching) {
            Spacer(Modifier.size(8.dp))
            LinearProgressIndicator(Modifier.fillMaxWidth())
            progress?.let { Text(it, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 4.dp)) }
        }
        Spacer(Modifier.size(8.dp))
        if (!searching && visible.isEmpty()) {
            Text("No se encontró en tus fuentes. Prueba con otro título (en español o en inglés).")
        }
        if (!searching && failed.isNotEmpty()) {
            // Una fuente que falla no dice si tiene la obra: se avisa para no darla por ausente.
            Text(
                "No respondieron (error o más de 12 s), así que no se sabe si la tienen: ${failed.joinToString()}.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(bottom = 6.dp),
            )
        }
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.heightIn(max = 380.dp),
        ) {
            items(visible, key = { it.manga.id }) { hit ->
                val eligibility = ranked.eligibility[hit.manga.id]
                val usable = eligibility?.usable != false
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        // Una novela o una obra distinta no se puede elegir como fuente de esta obra.
                        .clickable(enabled = usable) { onPick(hit) }
                        .alpha(if (usable) 1f else 0.55f)
                        .padding(4.dp),
                ) {
                    AsyncImage(
                        model = hit.manga.coverUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(40.dp, 56.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        if (hit.manga.id == ranked.recommendation.best) {
                            if (ranked.recommendation.confirmed) {
                                Badge(CoverageText.badge(ranked.recommendation), Color(0xFFDCEFD9), Color(0xFF1B5E20), RECOMMENDED_TAG)
                            } else {
                                Badge(CoverageText.badge(ranked.recommendation), Color(0xFFFFF1D6), Color(0xFF7A4B00), RECOMMENDED_TAG)
                            }
                        }
                        Text(
                            hit.manga.title,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = if (hit.exact) FontWeight.Bold else FontWeight.Normal,
                        )
                        Text(
                            (if (hit.exact) "${hit.sourceName} · mismo título" else hit.sourceName) +
                                (Editions.of(hit.manga.title)?.takeIf { hit.manga.id in ranked.otherEdition }?.let { " · otra edición ($it)" } ?: "") +
                                (hit.via?.let { " · buscando «$it»" } ?: ""),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (hit.exact) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                        )
                        eligibility?.takeIf { it.level != MatchLevel.CONFIRMED || hit.manga.id == ranked.recommendation.best }?.let { e ->
                            Text(
                                when (e.level) {
                                    MatchLevel.CONFIRMED -> "Misma obra: ${e.reason.replaceFirstChar { it.lowercase() }}"
                                    MatchLevel.UNCERTAIN -> e.reason
                                    MatchLevel.INCOMPATIBLE -> "${e.reason}: no se puede usar"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (e.level == MatchLevel.CONFIRMED) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                                modifier = Modifier.testTag(eligibilityTag(hit.manga.id)),
                            )
                        }
                        if (usable) CoverageLines(hit.manga.id, coverage[hit.manga.id], next, onCheck = { onCheck(hit.manga) })
                    }
                }
            }
        }
    }
}

/** Las candidatas en orden y la recomendada (sin Android, para las pruebas). */
internal fun eligibilityTag(id: String) = "eligibility:$id"

internal data class RankedHits(
    val hits: List<SourceHit>,
    val recommendation: Recommendation,
    val otherEdition: Set<String>,
    /** Si cada candidata es la misma obra (confirmada, pendiente de confirmar o incompatible). */
    val eligibility: Map<String, Eligibility> = emptyMap(),
)

/**
 * Orden de "Buscar en otras fuentes": primero las confirmadas como la misma obra, luego las pendientes
 * de confirmar y al final las incompatibles; dentro, por lo comprobado (la que tiene el capítulo que toca
 * y más capítulos de la historia primero). Antes de comparar capítulos se mira si es la misma obra
 * ([ProviderEligibility]): formato, edición, MyAnimeList y título. La recomendada sale solo de las
 * confirmadas (y la fuente activa), tengan el título que tengan; una novela nunca se recomienda.
 */
internal fun rankHits(
    hits: List<SourceHit>,
    coverage: Map<String, CoverageState>,
    next: Double?,
    activeRef: String?,
    currentTitle: String,
    facts: Map<String, CandidateFacts> = emptyMap(),
    workFormat: WorkFormat? = null,
    workMalId: Int? = null,
): RankedHits {
    val otherEdition = hits.filter { Editions.differ(it.manga.title, currentTitle) }.mapTo(HashSet()) { it.manga.id }
    // Referencia para «muchos más capítulos»: el último de la fuente que se lee (auditoría v1.0.74 §2).
    val reference = (activeRef?.let { coverage[it] } as? CoverageState.Counted)?.coverage?.last
    val eligibility = hits.associate { hit ->
        val exact = hit.exact && !Editions.differ(hit.manga.title, currentTitle)
        val own = ProviderEligibility.withCoverage(facts[hit.manga.id], coverage[hit.manga.id]).let { f ->
            if (hit.manga.id == activeRef) f.copy(active = true) else f
        }
        hit.manga.id to ProviderEligibility.judge(hit.manga.title, exact, own, currentTitle, workFormat, workMalId, reference)
    }
    fun candidate(id: String) = ProviderCandidate(
        id, coverage[id] ?: CoverageState.Unknown,
        otherEdition = id in otherEdition,
        level = eligibility[id]?.level ?: MatchLevel.UNCERTAIN,
    )
    val order = ProviderRanking.sorted(hits.map { candidate(it.manga.id) }, next, activeRef).map { it.ref }
    val index = order.withIndex().associate { (i, id) -> id to i }
    // Auditoría v1.0.62 §8: el título exacto no ordena por sí solo; una equivalente confirmada con el
    // título traducido (mismo número de MyAnimeList, ya vinculada) compite igual que las demás.
    val sorted = hits.sortedWith(
        compareBy<SourceHit> { eligibility[it.manga.id]?.level?.ordinal ?: 1 }
            .thenBy { index[it.manga.id] ?: Int.MAX_VALUE },
    )
    val pool = hits.map { candidate(it.manga.id) } +
        listOfNotNull(activeRef?.takeIf { ref -> hits.none { it.manga.id == ref } }?.let { ref -> coverage[ref]?.let { ProviderCandidate(ref, it) } })
    return RankedHits(sorted, ProviderRanking.recommend(pool, next, activeRef), otherEdition, eligibility)
}

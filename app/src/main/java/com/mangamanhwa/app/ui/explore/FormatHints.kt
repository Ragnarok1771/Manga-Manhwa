package com.mangamanhwa.app.ui.explore

import com.mangamanhwa.app.data.FormatClassifier
import com.mangamanhwa.app.data.Manga
import com.mangamanhwa.app.data.SourceTier
import com.mangamanhwa.app.data.WorkFormat
import com.mangamanhwa.app.data.extensions.ExtIds
import com.mangamanhwa.app.data.extensions.ExtensionKind
import com.mangamanhwa.app.data.extensions.SourceInfo

/**
 * Fuentes que parecen publicar solo cómics occidentales o novelas, para proponer al usuario marcarlas
 * como de formato incompatible (nunca se marcan solas, y nunca solo por el nombre de la extensión: el
 * nombre solo hace que se pregunte).
 *
 * Se propone una fuente que no tiene ninguna obra compatible entre los resultados y, o bien su nombre lo
 * sugiere («comic», «novel»…), o bien tiene al menos [MIN_EVIDENCE] obras clasificadas como incompatibles.
 * Las que ya marcó el usuario (en cualquier nivel salvo «normal») o descartó en esta sesión no se proponen.
 */
object FormatHints {
    const val MIN_EVIDENCE = 5

    fun suggest(
        items: List<Manga>,
        formatOf: (Manga) -> WorkFormat,
        sources: List<SourceInfo>,
        tiers: Map<Long, SourceTier>,
        dismissed: Set<Long>,
    ): List<SourceInfo> {
        val incompatible = HashMap<Long, Int>()
        val compatible = HashMap<Long, Int>()
        for (m in items) {
            val sourceId = ExtIds.sourceId(m.id) ?: continue
            val format = formatOf(m)
            when {
                format == WorkFormat.INCOMPATIBLE -> incompatible.merge(sourceId, 1, Int::plus)
                format.compatible -> compatible.merge(sourceId, 1, Int::plus)
            }
        }
        val present = items.mapNotNullTo(HashSet()) { ExtIds.sourceId(it.id) }
        return sources.filter { src ->
            src.id in present && tiers[src.id] == null && src.id !in dismissed && (compatible[src.id] ?: 0) == 0 &&
                ((incompatible[src.id] ?: 0) >= MIN_EVIDENCE || nameSuggests(src.name))
        }
    }

    /** El nombre de la fuente sugiere cómics occidentales o novelas (solo para preguntar). */
    fun nameSuggests(name: String): Boolean {
        val simple = FormatClassifier.simple(name)
        return ExtensionKind.COMICS in ExtensionKind.fromNames(listOf(simple)) ||
            listOf("novel", "novela").any { it in simple }
    }
}

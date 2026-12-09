package com.mangamanhwa.app.data.works

import com.mangamanhwa.app.data.Chapter

/** El mismo capítulo en otra fuente vinculada a la obra (para leerlo si en la activa no carga). */
data class AlternativeChapter(
    val ref: String,
    val sourceName: String,
    val chapter: Chapter,
    /**
     * La fuente es de la obra (vinculada a su identidad). false = encontrada en la búsqueda ampliada:
     * mismo título y formato compatible, pero pendiente de confirmar (no se vincula sola).
     */
    val confirmed: Boolean = true,
)

/**
 * Elegir el capítulo equivalente en otra fuente. Solo se ofrece si se puede comprobar que es el mismo:
 * - la otra fuente es de la misma obra (está vinculada a su identidad en Shiori);
 * - tiene el mismo número, y es un capítulo de la historia (no un aviso con ese número);
 * - el volumen no se contradice (si las dos lo dicen);
 * - la estructura encaja: se prefiere el capítulo entero; si allí está partido, solo la misma parte.
 * Se prefiere el mismo idioma (ES / ES-LA) que el que falló. Si no se puede comprobar (sin número),
 * no se ofrece nada: mejor no ofrecer que mezclar capítulos distintos.
 */
object AlternativeChapters {
    fun pick(failed: Chapter, candidates: List<Chapter>): Chapter? {
        val number = failed.numberValue ?: return null
        val failedKind = ChapterClassifier.classifyOne(failed).kind
        if (failedKind.excluded) return null
        val same = ChapterClassifier.classify(candidates)
            .filter { it.kind.narrative && it.chapter.numberValue == number }
            // Solo en un idioma que se puede leer (el mismo, o español si el que falló lo era).
            .filter { c -> c.chapter.language == failed.language || (failed.language.startsWith("es") && c.chapter.language.startsWith("es")) }
            .filter { c -> failed.volume == null || c.chapter.volume == null || c.chapter.volume == failed.volume }
        val whole = same.filter { it.kind != ChapterKind.SPLIT }
        val chosen = whole.ifEmpty {
            // Allí está partido: solo si es la misma parte que la que no cargó.
            val part = partOf(failed.title) ?: return null
            same.filter { partOf(it.chapter.title) == part }
        }.map { it.chapter }
        return chosen.firstOrNull { it.language == failed.language }
            ?: chosen.firstOrNull { it.language == "es-la" }
            ?: chosen.firstOrNull()
    }

    private val PART = Regex("(?:parte|part|pt\\.?)\\s*(\\d+)|\\(\\s*(\\d+)\\s*/\\s*\\d+\\s*\\)", RegexOption.IGNORE_CASE)

    private fun partOf(title: String?): Int? =
        title?.let { PART.find(it) }?.let { m -> (m.groupValues[1].ifEmpty { m.groupValues[2] }).toIntOrNull() }
}

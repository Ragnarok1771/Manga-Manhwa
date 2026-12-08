package com.mangamanhwa.app.data

import com.mangamanhwa.app.data.local.ChapterProgressEntity

/**
 * Equivalencia de capítulos entre dos fuentes de la misma obra. Mismo número no siempre es el mismo
 * capítulo (otro volumen, otra edición, capítulos partidos): solo se da por equivalente lo seguro.
 */
object ChapterMatch {
    /**
     * Capítulos de [target] que equivalen con seguridad a los terminados [done]: el mismo número, sin
     * volúmenes que se contradigan. [oldVolumes]: volumen de cada capítulo terminado en su fuente (si se
     * conoce). Un número que en [target] aparece en volúmenes distintos es dudoso y no se marca.
     * Los capítulos sin número (oneshots) tampoco.
     */
    fun sameChapters(
        done: List<ChapterProgressEntity>,
        target: List<Chapter>,
        oldVolumes: Map<String, String?> = emptyMap(),
    ): List<Chapter> {
        val doneIds = done.mapTo(HashSet()) { it.chapterId }
        val byNumber = target.filter { it.numberValue != null && it.id !in doneIds }.groupBy { it.numberValue!! }
        val out = LinkedHashMap<String, Chapter>()
        for (row in done.filter { it.completed }) {
            val number = row.chapterNumber?.toDoubleOrNull() ?: continue
            val candidates = byNumber[number] ?: continue
            if (candidates.mapNotNull { it.volume?.trim()?.takeIf(String::isNotEmpty) }.distinct().size > 1) continue
            val volume = oldVolumes[row.chapterId]?.trim()?.takeIf { it.isNotEmpty() }
            candidates.filter { c -> volume == null || c.volume.isNullOrBlank() || c.volume.trim() == volume }
                .forEach { out[it.id] = it }
        }
        return out.values.toList()
    }
}

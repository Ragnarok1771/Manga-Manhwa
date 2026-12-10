package com.mangamanhwa.app.data.works

import com.mangamanhwa.app.data.Chapter
import kotlin.math.floor

/**
 * La identidad de un capítulo de la historia (auditoría v1.0.74 §3 y §8): otra traducción del mismo
 * número, una entrada repetida o las partes de un capítulo partido son el mismo capítulo. «140.1» y
 * «140.2» sin un «140» entero son partes del 140; un «10.5» suelto es un capítulo intermedio propio.
 */
object NarrativeKey {
    /** La clave de cada capítulo de la historia de [chapters] (por id); los que no son de la historia no salen. */
    fun keys(chapters: List<Chapter>): Map<String, String> {
        val story = ChapterClassifier.classify(chapters).filter { it.kind.narrative || it.kind == ChapterKind.DUPLICATE }
        val numbers = story.mapNotNull { it.chapter.numberValue }
        val wholes = numbers.filter { it % 1.0 == 0.0 }.map { it.toLong() }.toSet()
        val decimalsByBase = numbers.filter { it % 1.0 != 0.0 }.groupBy { floor(it).toLong() }
        return story.mapNotNull { c ->
            val n = c.chapter.numberValue ?: return@mapNotNull null
            val base = floor(n).toLong()
            val key = when {
                n % 1.0 == 0.0 -> base.toString()
                base in wholes -> n.toString()
                c.kind == ChapterKind.SPLIT || (decimalsByBase[base]?.distinct()?.size ?: 0) >= 2 -> base.toString()
                else -> n.toString()
            }
            c.chapter.id to key
        }.toMap()
    }

    /** El número que representa la clave (para ordenar y para el texto del aviso). */
    fun number(key: String): Double? = key.toDoubleOrNull()
}

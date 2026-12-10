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
 * Resultado de una búsqueda ampliada (auditoría v1.0.74 §7): lo encontrado y cuánto se revisó, para no
 * decir nunca «ninguna fuente lo tiene» tras una búsqueda parcial. [sourcesSearched] de
 * [sourcesAvailable] extensiones consultadas con [queries] títulos; [candidatesChecked] obras con ese
 * título comprobadas. [wide]: búsqueda ya ampliada a petición del usuario.
 */
data class ExtendedSearch(
    val results: List<AlternativeChapter> = emptyList(),
    val sourcesSearched: Int = 0,
    val sourcesAvailable: Int = 0,
    val queries: Int = 0,
    val candidatesChecked: Int = 0,
    val wide: Boolean = false,
) {
    /** Quedan fuentes sin consultar o se puede probar con más títulos: se ofrece «Ampliar búsqueda». */
    val canWiden: Boolean get() = !wide && sourcesAvailable > 0

    /** Qué se revisó, en una frase (sin afirmar que no exista en ninguna otra fuente). */
    fun summary(): String = when {
        sourcesAvailable == 0 -> "No tienes otras extensiones en las que buscar."
        else -> "Se revisaron $sourcesSearched de $sourcesAvailable fuentes con " +
            (if (queries == 1) "1 título" else "$queries títulos") +
            " y se comprobaron $candidatesChecked " + (if (candidatesChecked == 1) "obra candidata" else "obras candidatas") +
            ". Que no aparezca no quiere decir que ninguna otra fuente lo tenga."
    }

    companion object {
        /** Límites de la búsqueda rápida (la que se hace sola). */
        const val QUICK_SOURCES = 12
        const val QUICK_QUERIES = 2
        const val QUICK_CANDIDATES = 4

        /** Límites de «Ampliar búsqueda» (solo si el usuario lo pide). */
        const val WIDE_SOURCES = 40
        const val WIDE_QUERIES = 4
        const val WIDE_CANDIDATES = 10
    }
}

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

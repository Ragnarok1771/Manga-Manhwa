package com.mangamanhwa.app.ui.detail

import com.mangamanhwa.app.data.Chapter
import com.mangamanhwa.app.data.local.ChapterProgressEntity
import com.mangamanhwa.app.data.remote.Chapters
import com.mangamanhwa.app.data.works.ChapterClassifier

/** Orden de la lista de capítulos y búsqueda del capítulo por el que se va (sin Android, para las pruebas). */
object ChapterOrder {
    /**
     * Ordena por número (como número, no como texto: 2 va antes que 10; 10.5 entre 10 y 11). Con el
     * mismo número, por volumen y por idioma. Los que no tienen número (especiales, extras) van al
     * final en el orden en que los da la fuente.
     */
    fun sorted(chapters: List<Chapter>, ascending: Boolean): List<Chapter> {
        val (numbered, others) = chapters.partition { it.numberValue != null }
        val byNumber = compareBy<Chapter> { it.numberValue }
            .thenBy { it.volume?.toDoubleOrNull() ?: Double.MAX_VALUE }
        val ordered = numbered.sortedWith(if (ascending) byNumber else byNumber.reversed())
        // A igual número y volumen, el idioma va siempre igual (es-la primero), en los dos órdenes.
        val stable = ordered.groupByConsecutive { (it.numberValue to it.volume) }
            .flatMap { group -> group.sortedBy { it.language } }
        return stable + others
    }

    private fun <T, K> List<T>.groupByConsecutive(key: (T) -> K): List<List<T>> {
        val out = mutableListOf<MutableList<T>>()
        var last: Any? = Unit
        forEach { item ->
            val k = key(item)
            if (out.isEmpty() || k != last) out += mutableListOf(item) else out.last() += item
            last = k
        }
        return out
    }

    /** El capítulo que corresponde a la posición de lectura ([chapter]) y, si hace falta, un aviso. */
    data class Located(val chapter: Chapter?, val message: String? = null)

    /**
     * Qué capítulo localizar: el que se dejó a medias; si se terminó, el siguiente; si no se ha leído
     * nada en Shiori pero sí en MyAnimeList ([malRead]), el siguiente a ese; si nada, el primero.
     * Si ese capítulo no está en [chapters] (otra fuente, o no está descargado), se busca por número
     * y, si no está, se avisa.
     */
    fun locate(chapters: List<Chapter>, progress: Map<String, ChapterProgressEntity>, malRead: Int = 0): Located {
        if (chapters.isEmpty()) return Located(null, "No hay capítulos en la lista.")
        val latest = latestStoryProgress(chapters, progress)
        if (latest == null) {
            if (malRead > 0) {
                val after = chapters.filter { (it.numberValue ?: return@filter false) > malRead }
                val min = after.minOfOrNull { it.numberValue!! }
                // Con varias traducciones del mismo número, la latinoamericana (como "Empezar a leer").
                val next = after.filter { it.numberValue == min }.let { same -> same.firstOrNull { it.language == "es-la" } ?: same.firstOrNull() }
                return next?.let { Located(it) }
                    ?: Located(chapters.byNumber(malRead.toDouble()), "Has leído hasta el capítulo $malRead (MyAnimeList) y aquí no hay uno posterior.")
            }
            return Located(Chapters.first(chapters))
        }
        val number = latest.chapterNumber?.toDoubleOrNull()
        val same = chapters.firstOrNull { it.id == latest.chapterId } ?: number?.let { chapters.byNumber(it) }
        val label = latest.chapterNumber ?: "?"
        if (!latest.completed) {
            return same?.let { Located(it) } ?: Located(null, "El capítulo $label (a medias) no está en esta lista.")
        }
        val base = same ?: number?.let { n -> chapters.filter { (it.numberValue ?: return@filter false) < n }.maxByOrNull { it.numberValue!! } }
        val next = when {
            same != null -> nextStory(chapters, same)
            number != null -> chapters.filter { (it.numberValue ?: return@filter false) > number }.minByOrNull { it.numberValue!! }
            else -> null
        }
        return when {
            next != null -> Located(next)
            same != null -> Located(same, "Estás al día: el capítulo $label es el último leído.")
            else -> Located(base, "El capítulo siguiente al $label no está en esta lista.")
        }
    }

    private fun List<Chapter>.byNumber(n: Double): Chapter? = firstOrNull { it.numberValue == n }

    /**
     * El siguiente capítulo de la historia después de [current]: se saltan los avisos, anuncios,
     * reseñas y publicidad (siguen en la lista y se pueden abrir, pero no son "el siguiente").
     */
    fun nextStory(all: List<Chapter>, current: Chapter): Chapter? {
        var at = current
        repeat(MAX_SKIPPED) {
            val next = Chapters.next(all, at) ?: return null
            if (!ChapterClassifier.isExcluded(next)) return next
            at = next
        }
        return null
    }

    /** El último progreso que cuenta: el de un aviso abierto no cambia por dónde se va. */
    fun latestStoryProgress(chapters: List<Chapter>, progress: Map<String, ChapterProgressEntity>): ChapterProgressEntity? {
        val byId = chapters.associateBy { it.id }
        return progress.values.filter { p -> byId[p.chapterId]?.let { !ChapterClassifier.isExcluded(it) } ?: true }
            .maxByOrNull { it.updatedAt }
    }

    private const val MAX_SKIPPED = 20
}

package com.mangamanhwa.app.data

import com.mangamanhwa.app.data.extensions.ExtIds

/** Cómo va la búsqueda de capítulos nuevos de la biblioteca. */
data class UpdateProgress(val done: Int, val total: Int, val failed: Int, val found: Int)

/**
 * Cómo terminó una búsqueda de capítulos nuevos: [found] obras con capítulos nuevos, [checked] obras
 * revisadas, [failed] fuentes que fallaron o no respondieron a tiempo, [pending] obras que no se
 * llegaron a revisar (cancelada, tiempo total agotado o sin conexión).
 */
data class UpdateResult(
    val found: List<NewChapters> = emptyList(),
    val total: Int = 0,
    val checked: Int = 0,
    val failed: Int = 0,
    val pending: Int = 0,
    val cancelled: Boolean = false,
    val timedOut: Boolean = false,
    /** Sin conexión: no se preguntó a ninguna fuente y no se tocó nada guardado. */
    val offline: Boolean = false,
) {
    /** Resumen para el usuario. */
    val message: String
        get() = buildString {
            when {
                offline -> return "Sin conexión: se conservan los datos guardados."
                total == 0 -> return "No hay obras con fuente que revisar."
                cancelled -> append("Búsqueda cancelada")
                timedOut -> append("Búsqueda detenida por tiempo")
                else -> append("Biblioteca actualizada")
            }
            append(": ")
            append(
                when (found.size) {
                    0 -> "sin capítulos nuevos"
                    1 -> "1 obra con capítulos nuevos"
                    else -> "${found.size} obras con capítulos nuevos"
                },
            )
            if (failed > 0) append(" · ${if (failed == 1) "1 obra no respondió" else "$failed obras no respondieron"}")
            if (pending > 0) append(" · $pending sin revisar")
            append(".")
        }
}

object LibraryUpdate {
    /** Tiempo máximo por obra: una fuente que no responde no bloquea la búsqueda (las pruebas lo acortan). */
    @Volatile var perWorkMs = 45_000L

    /** Tiempo máximo de la búsqueda entera. */
    @Volatile var totalMs = 10 * 60_000L

    /** Fuentes distintas que se consultan a la vez (las obras de una misma fuente van de una en una). */
    const val PARALLEL_SOURCES = 4

    /** Pausa entre dos obras de la misma fuente (respeta los límites de MangaDex y de las webs). */
    const val SPACING_MS = 300L

    /** La fuente de una referencia: cada extensión es una fuente; MangaDex es otra. */
    fun sourceKey(ref: String): String = ExtIds.parse(ref)?.first?.toString() ?: "mangadex"
}

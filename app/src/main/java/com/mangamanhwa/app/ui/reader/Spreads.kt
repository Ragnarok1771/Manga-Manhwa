package com.mangamanhwa.app.ui.reader

/**
 * Doble página (M2 §8): cómo se agrupan las páginas de un capítulo en pares, sin Android (para las pruebas).
 *
 * - La primera página va sola (suele ser la portada o una página de color).
 * - Una página panorámica (más ancha que alta: ya es una doble página escaneada) va sola, y la que le
 *   tocaba de pareja pasa a ir sola también, para no emparejarla con la siguiente al revés.
 * - El resto, de dos en dos en el orden del capítulo; si al final sobra una, va sola.
 * - Solo se sabe que una página es panorámica cuando se ha cargado: hasta entonces se supone normal. Al
 *   saberlo se vuelven a agrupar (la página que se lee no cambia). No se cargan imágenes solo para medirlas.
 *
 * La dirección (derecha a izquierda o al revés) solo cambia cómo se dibuja cada par, no cómo se agrupa.
 */
object Spreads {
    fun of(count: Int, wide: Set<Int> = emptySet(), coverAlone: Boolean = true): List<List<Int>> {
        if (count <= 0) return emptyList()
        val spreads = ArrayList<List<Int>>()
        var i = 0
        if (coverAlone) {
            spreads += listOf(0)
            i = 1
        }
        while (i < count) {
            val next = i + 1
            when {
                i in wide -> { spreads += listOf(i); i++ }
                next >= count -> { spreads += listOf(i); i++ }
                next in wide -> { spreads += listOf(i); i++ }
                else -> { spreads += listOf(i, next); i += 2 }
            }
        }
        return spreads
    }

    /** El par en el que está la página [page]. */
    fun indexOf(spreads: List<List<Int>>, page: Int): Int =
        spreads.indexOfFirst { page in it }.takeIf { it >= 0 } ?: spreads.lastIndex.coerceAtLeast(0)

    /**
     * La página que cuenta como «vista» al tener delante el par [spread]: la última de las dos (se leen
     * las dos). Así llegar al último par es llegar al final del capítulo.
     */
    fun shownPage(spreads: List<List<Int>>, spread: Int): Int = spreads.getOrNull(spread)?.last() ?: 0

    /**
     * Las páginas de un par en el orden en que se dibujan, de izquierda a derecha: en manga (derecha a
     * izquierda) la primera va a la derecha.
     */
    fun leftToRight(pages: List<Int>, rightToLeft: Boolean): List<Int> = if (rightToLeft) pages.reversed() else pages
}

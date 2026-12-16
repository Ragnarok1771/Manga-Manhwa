package com.mangamanhwa.app.ui.library

import com.mangamanhwa.app.data.ReadingStatus
import com.mangamanhwa.app.data.calendar.PubStatus
import com.mangamanhwa.app.data.local.ChapterProgressEntity
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.ui.explore.normalizeTitle
import java.time.LocalDate
import java.time.ZoneId

/*
 * M3 §8–§10: búsqueda, filtros y orden de la Biblioteca. Todo con lo que ya está guardado en el teléfono:
 * nunca se pregunta a las extensiones ni a internet al filtrar, y lo que cuesta (normalizar títulos, saber
 * hasta dónde se ha leído) se calcula una vez cuando cambian los datos, no en cada tarjeta ni en cada
 * comparación. Los filtros de descubrimiento y +18 nunca se aplican aquí: las obras de la Biblioteca son
 * del usuario.
 */

/** Una obra de la Biblioteca con todo lo que hace falta para filtrarla, ordenarla y pintar su tarjeta. */
data class LibraryItem(
    val entry: LibraryEntity,
    val progress: ChapterProgressEntity?,
    /** Capítulos leídos según MyAnimeList (0 si no está vinculada). */
    val malRead: Int = 0,
    /** Manga, Manhwa o Manhua (o lo que diga su identidad); null si no se sabe. */
    val format: String? = null,
    /** Títulos alternativos y alias confirmados, ya normalizados. */
    val altTitles: List<String> = emptyList(),
    /** Hasta qué capítulo se ha terminado de leer en Shiori (0 si ninguno). */
    val readInShiori: Double = 0.0,
    /** Capítulos descargados que se pueden leer sin conexión. */
    val offlineChapters: Int = 0,
    val pub: PubStatus = PubStatus.UNKNOWN,
    /** Valoración propia de Shiori (M3 §14–18); null = sin valorar. */
    val rating: com.mangamanhwa.app.data.ratings.WorkRating? = null,
    /** M4 §7: los capítulos que tiene de verdad su fuente activa (lo último contado); null = sin contar. */
    val sourceChapters: SourceChapters? = null,
) {
    /** La nota de la obra (la de la valoración principal); null = sin valorar (que no es 0). */
    val score: Double? get() = rating?.effective

    val status: ReadingStatus get() = ReadingStatus.from(entry.status)

    /** Viene de MyAnimeList y aún no tiene dónde leerse. */
    val withoutSource: Boolean get() = entry.sourceId == null

    /** El título principal normalizado (para buscar y ordenar sin repetirlo en cada comparación). */
    val normTitle: String = normalizeTitle(entry.title)

    /** Los mismos géneros que cuenta el Resumen (sin formatos ni repetidos por mayúsculas). */
    val genres: List<String> = cleanGenres(entry.genreList)

    /** Los géneros en minúsculas (para filtrar sin depender de cómo los escribe cada fuente). */
    val genreKeys: Set<String> = genres.mapTo(HashSet()) { it.lowercase() }

    /** Hasta dónde ha leído: en Shiori o en MyAnimeList, lo que sea más (como en la ficha). */
    val readUpTo: Double get() = maxOf(readInShiori, malRead.toDouble())

    /**
     * M4 §7: capítulos por leer. Con la lista de su fuente contada, solo los que existen de verdad (un hueco en
     * la numeración no cuenta): confirmado. Si no, o si se sabe de capítulos más nuevos que lo contado, por la
     * numeración: estimado. Sin fuente o sin revisar: desconocido (null), que no es 0.
     */
    val pendingCount: PendingCount = PendingCount.of(entry.latestChapter, readUpTo, sourceChapters)

    /** El número de [pendingCount] (null = desconocido), para filtrar, ordenar y el Resumen. */
    val pending: Int? = pendingCount.value

    /** Parte leída (0–1) del último capítulo conocido; null si no se sabe el último. */
    val progressFraction: Double? = (entry.latestChapter?.takeIf { it > 0 } ?: sourceChapters?.last?.takeIf { it > 0 })
        ?.let { (readUpTo / it).coerceIn(0.0, 1.0) }

    /** Última vez que se leyó en Shiori (null: nunca). */
    val lastReadAt: Long? get() = progress?.updatedAt

    /** Fecha del último capítulo en español que se conoce (null: no se sabe). */
    val lastReleaseAt: Long? get() = entry.lastChapterAt

    /** "Cap. 12 · Pág. 5/30", "Cap. 12 · Leído", "Cap. 40 · MyAnimeList" o "Sin empezar". */
    val progressText: String
        get() {
            val p = progress ?: return if (malRead > 0) "Cap. $malRead · MyAnimeList" else "Sin empezar"
            val chapter = "Cap. ${p.chapterNumber ?: "?"}"
            return when {
                p.completed -> "$chapter · Leído"
                p.totalPages > 0 -> "$chapter · Pág. ${p.lastPage + 1}/${p.totalPages}"
                else -> chapter
            }
        }

    /** Se busca en el título principal, los alternativos y los alias. */
    fun matches(normQuery: String): Boolean =
        normQuery.isEmpty() || normTitle.contains(normQuery) || altTitles.any { it.contains(normQuery) }
}

/**
 * M4 §7: los capítulos de la historia de una fuente, tal como se contaron de su lista entera ([numbers], de
 * menor a mayor; [last] el último). Viene de lo guardado: ninguna consulta por tarjeta.
 */
class SourceChapters(val ref: String, val numbers: DoubleArray, val last: Double?, val checkedAt: Long) {
    companion object {
        fun parse(ref: String, raw: String, last: Double?, checkedAt: Long): SourceChapters {
            val list = raw.split(',').mapNotNull { it.toDoubleOrNull() }.sorted()
            return SourceChapters(ref, list.toDoubleArray(), last ?: list.lastOrNull(), checkedAt)
        }
    }
}

/** Qué fiabilidad tiene un recuento (M4 §7). */
enum class CountKind { CONFIRMED, ESTIMATED, UNKNOWN }

/** Capítulos por leer y cómo se sabe ([value] null = desconocido). */
data class PendingCount(val value: Int?, val kind: CountKind) {
    /** Lo que dice la tarjeta: «12 por leer» o, si es por la numeración, «≈12 por leer». */
    val text: String? get() = value?.takeIf { it > 0 }?.let { if (kind == CountKind.ESTIMATED) "≈$it por leer" else "$it por leer" }

    companion object {
        val UNKNOWN = PendingCount(null, CountKind.UNKNOWN)

        /**
         * [latest]: el último capítulo conocido de la fuente activa (revisión de la Biblioteca); [readUpTo]: hasta
         * dónde se ha leído (Shiori o MyAnimeList, lo que sea más); [source]: su lista contada. Se cuenta por
         * capítulos enteros (un 10.5 va con el 10), como siempre.
         */
        fun of(latest: Double?, readUpTo: Double, source: SourceChapters?): PendingCount {
            val known = latest?.takeIf { it > 0 }
            val read = kotlin.math.floor(readUpTo)
            if (source == null || source.numbers.isEmpty()) {
                known ?: return UNKNOWN
                return PendingCount((kotlin.math.floor(known) - read).toInt().coerceAtLeast(0), CountKind.ESTIMATED)
            }
            var count = 0
            var previous = Double.NaN
            for (n in source.numbers) {
                val whole = kotlin.math.floor(n)
                if (whole > read && whole != previous) count++
                previous = whole
            }
            val counted = source.last?.let { kotlin.math.floor(it) } ?: source.numbers.last().let { kotlin.math.floor(it) }
            // Se sabe de capítulos más nuevos que la lista contada: esos se estiman por la numeración.
            if (known != null && kotlin.math.floor(known) > counted) {
                val extra = (kotlin.math.floor(known) - maxOf(counted, read)).toInt().coerceAtLeast(0)
                return PendingCount(count + extra, CountKind.ESTIMATED)
            }
            return PendingCount(count, CountKind.CONFIRMED)
        }
    }
}

enum class KindFilter(val label: String, val kind: String?) {
    ALL("Todos los formatos", null),
    MANGA("Manga", "Manga"),
    MANHWA("Manhwa", "Manhwa"),
    MANHUA("Manhua", "Manhua"),
    OTHER("Otros", "Otros"),
    ;

    /** El formato que se ve en la tarjeta: lo que no es manga, manhwa ni manhua cuenta como "Otros". */
    fun accepts(format: String?): Boolean = when (this) {
        ALL -> true
        OTHER -> format !in MAIN_FORMATS
        else -> format == kind
    }

    private companion object {
        val MAIN_FORMATS = setOf("Manga", "Manhwa", "Manhua")
    }
}

/** Capítulos pendientes (según la numeración de su fuente). */
enum class PendingFilter(val label: String, val chip: String) {
    ANY("Cualquiera", ""),
    WITH_PENDING("Con capítulos pendientes", "Con pendientes"),
    UP_TO_DATE("Al día", "Al día"),
    UNKNOWN("Sin datos de capítulos", "Sin datos de capítulos"),
    ;

    fun accepts(pending: Int?): Boolean = when (this) {
        ANY -> true
        WITH_PENDING -> pending != null && pending > 0
        UP_TO_DATE -> pending == 0
        UNKNOWN -> pending == null
    }
}

/** Valoración propia (M3 §15). «Sin valorar» es aparte: nunca cuenta como una nota baja. */
enum class RatingFilter(val label: String, val chip: String, private val min: Double?, private val below: Double?) {
    ANY("Cualquiera", "", null, null),
    RATED("Valoradas", "Valoradas", null, null),
    UNRATED("Sin valorar", "Sin valorar", null, null),
    FROM_9("9 o más", "Nota 9 o más", 9.0, null),
    FROM_8("8 o más", "Nota 8 o más", 8.0, null),
    FROM_7("7 o más", "Nota 7 o más", 7.0, null),
    FROM_5("5 o más", "Nota 5 o más", 5.0, null),
    BELOW_5("Menos de 5", "Nota menor de 5", null, 5.0),
    ;

    fun accepts(score: Double?): Boolean = when (this) {
        ANY -> true
        RATED -> score != null
        UNRATED -> score == null
        else -> score != null && (min == null || score >= min) && (below == null || score < below)
    }
}

/** Capítulos descargados (para leer sin conexión). */
enum class DownloadFilter(val label: String, val chip: String) {
    ANY("Cualquiera", ""),
    WITH_DOWNLOADS("Con capítulos descargados", "Con descargas"),
    WITHOUT_DOWNLOADS("Sin capítulos descargados", "Sin descargas"),
    ;

    fun accepts(offline: Int): Boolean = when (this) {
        ANY -> true
        WITH_DOWNLOADS -> offline > 0
        WITHOUT_DOWNLOADS -> offline == 0
    }
}

/**
 * Criterios de orden (M3 §9). Cada uno tiene su dirección natural (la que se elige al cambiar a él) y su
 * texto para cada dirección. Lo que no se sabe (nunca leída, sin datos de capítulos…) va siempre al final,
 * en las dos direcciones: no se trata como 0. Con empate, por título y después por identidad (estable).
 * No hay orden por estado personal: la Biblioteca ya está agrupada por estado, en el orden elegido.
 */
enum class LibrarySort(val label: String, val naturalAscending: Boolean, private val asc: String, private val desc: String) {
    UPDATED("Actividad reciente", false, "Actualizados hace más tiempo", "Actualizados recientemente"),
    TITLE("Título", true, "Título A–Z", "Título Z–A"),
    ADDED("Fecha en que se añadió", false, "Añadidos hace más tiempo", "Añadidos recientemente"),
    LAST_READ("Última lectura", false, "Leídos hace más tiempo", "Leídos recientemente"),
    LAST_RELEASE("Último capítulo conocido", false, "Último capítulo más antiguo", "Último capítulo más reciente"),
    PENDING("Capítulos pendientes", false, "Menos capítulos pendientes", "Más capítulos pendientes"),
    PROGRESS("Progreso", false, "Menos avanzados", "Más avanzados"),
    RATING("Tu valoración", false, "Peor valoradas primero", "Mejor valoradas primero"),
    ;

    fun text(ascending: Boolean): String = if (ascending) asc else desc

    companion object {
        fun from(raw: String?): LibrarySort = entries.firstOrNull { it.name == raw } ?: UPDATED
    }
}

data class LibraryFilters(
    val query: String = "",
    val status: ReadingStatus? = null,
    val kind: KindFilter = KindFilter.ALL,
    val sort: LibrarySort = LibrarySort.UPDATED,
    /** null = la dirección natural de [sort]. */
    val ascending: Boolean? = null,
    /** Géneros que debe tener (todos los elegidos). */
    val genres: Set<String> = emptySet(),
    /** null = cualquier estado de publicación. */
    val pub: PubStatus? = null,
    val pending: PendingFilter = PendingFilter.ANY,
    val downloads: DownloadFilter = DownloadFilter.ANY,
    val rating: RatingFilter = RatingFilter.ANY,
) {
    val isAscending: Boolean get() = ascending ?: sort.naturalAscending

    val sortText: String get() = sort.text(isAscending)

    /** Filtros de "Más filtros" que están puestos (para el número del botón). */
    val extraCount: Int
        get() = genres.size +
            listOf(pub != null, pending != PendingFilter.ANY, downloads != DownloadFilter.ANY, rating != RatingFilter.ANY).count { it }

    /** Hay algún filtro puesto (la búsqueda y el orden no cuentan: tienen su propio botón). */
    val anyFilter: Boolean get() = status != null || kind != KindFilter.ALL || extraCount > 0

    /** Sin ningún filtro, con la búsqueda y el orden de antes. */
    fun cleared(): LibraryFilters = LibraryFilters(query = query, sort = sort, ascending = ascending)

    fun accepts(item: LibraryItem, normQuery: String): Boolean =
        (status == null || item.status == status) &&
            kind.accepts(item.format) &&
            (genres.isEmpty() || genres.all { it.lowercase() in item.genreKeys }) &&
            (pub == null || item.pub == pub) &&
            pending.accepts(item.pending) &&
            downloads.accepts(item.offlineChapters) &&
            rating.accepts(item.score) &&
            item.matches(normQuery)
}

/** El orden de [filters] (ver [LibrarySort]). [today] y [zone], para la etiqueta "NUEVO" de hoy. */
fun libraryComparator(filters: LibraryFilters, today: LocalDate, zone: ZoneId): Comparator<LibraryItem> {
    val ascending = filters.isAscending
    // Lo conocido en la dirección pedida; lo desconocido (null) siempre detrás.
    fun <T : Comparable<T>> known(selector: (LibraryItem) -> T?): Comparator<LibraryItem> {
        val order: Comparator<T> = if (ascending) naturalOrder() else reverseOrder()
        return Comparator<LibraryItem> { a, b -> (selector(a) == null).compareTo(selector(b) == null) }
            .then(Comparator { a, b ->
                val x = selector(a)
                val y = selector(b)
                if (x == null || y == null) 0 else order.compare(x, y)
            })
    }
    val primary: Comparator<LibraryItem> = when (filters.sort) {
        // Las que tienen la etiqueta "NUEVO" hoy primero; luego lo último leído o cambiado.
        LibrarySort.UPDATED -> {
            val natural = compareByDescending<LibraryItem> { com.mangamanhwa.app.data.NewLabel.count(it.entry, today, zone) > 0 }
                .thenByDescending { maxOf(it.entry.updatedAt, it.progress?.updatedAt ?: 0) }
            if (ascending) natural.reversed() else natural
        }
        LibrarySort.TITLE -> known { it.normTitle }
        LibrarySort.ADDED -> known { it.entry.addedAt }
        LibrarySort.LAST_READ -> known { it.lastReadAt }
        LibrarySort.LAST_RELEASE -> known { it.lastReleaseAt }
        LibrarySort.PENDING -> known { it.pending }
        LibrarySort.PROGRESS -> known { it.progressFraction }
        // «Sin valorar» va al final en los dos sentidos (no es un 0).
        LibrarySort.RATING -> known { it.score }
    }
    return primary.thenBy { it.normTitle }.thenBy { it.entry.mangaId }
}

/** Agrupa por estado (en el orden elegido) lo que pasa los filtros, ordenado. */
fun organizeLibrary(
    all: List<LibraryItem>,
    filters: LibraryFilters,
    statusOrder: List<ReadingStatus>,
    today: LocalDate,
    zone: ZoneId,
): List<LibrarySection> {
    val query = normalizeTitle(filters.query)
    val comparator = libraryComparator(filters, today, zone)
    val grouped = all.filter { filters.accepts(it, query) }.groupBy { it.status }
    return statusOrder.mapNotNull { status -> grouped[status]?.sortedWith(comparator)?.let { LibrarySection(status, it) } }
}

/** Cuántas obras hay de cada opción de los filtros, en toda la Biblioteca (para los menús). */
data class LibraryCounts(
    val byStatus: Map<ReadingStatus, Int> = emptyMap(),
    val byKind: Map<KindFilter, Int> = emptyMap(),
    /** Géneros de las obras de la Biblioteca, de más a menos usados (y por nombre). */
    val genres: List<Pair<String, Int>> = emptyList(),
    val byPub: Map<PubStatus, Int> = emptyMap(),
    val byPending: Map<PendingFilter, Int> = emptyMap(),
    val byDownloads: Map<DownloadFilter, Int> = emptyMap(),
    val byRating: Map<RatingFilter, Int> = emptyMap(),
) {
    companion object {
        fun of(all: List<LibraryItem>): LibraryCounts = LibraryCounts(
            byStatus = all.groupingBy { it.status }.eachCount(),
            byKind = KindFilter.entries.associateWith { k -> all.count { k.accepts(it.format) } },
            genres = genreCounts(all),
            byPub = all.groupingBy { it.pub }.eachCount(),
            byPending = PendingFilter.entries.associateWith { f -> all.count { f.accepts(it.pending) } },
            byDownloads = DownloadFilter.entries.associateWith { f -> all.count { f.accepts(it.offlineChapters) } },
            byRating = RatingFilter.entries.associateWith { f -> all.count { f.accepts(it.score) } },
        )

        /** Cada género con sus obras (sin distinguir mayúsculas), de más a menos obras y después por nombre. */
        fun genreCounts(all: List<LibraryItem>): List<Pair<String, Int>> {
            val counts = LinkedHashMap<String, Int>()
            val labels = HashMap<String, String>()
            all.forEach { item ->
                item.genres.forEach { g ->
                    val key = g.lowercase()
                    counts[key] = (counts[key] ?: 0) + 1
                    labels.putIfAbsent(key, g)
                }
            }
            return counts.map { (key, n) -> labels.getValue(key) to n }
                .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { normalizeTitle(it.first) })
        }
    }
}

package com.mangamanhwa.app.ui.library

import com.mangamanhwa.app.data.ReadingStats
import com.mangamanhwa.app.data.ReadingStatus
import com.mangamanhwa.app.data.kindOf
import com.mangamanhwa.app.data.local.LibraryEntity
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Lo que muestra la pestaña "Resumen". */
data class StatsSummary(
    val totalWorks: Int = 0,
    val byStatus: List<Pair<ReadingStatus, Int>> = emptyList(),
    val byKind: List<Pair<String, Int>> = emptyList(),
    val topGenres: List<Pair<String, Int>> = emptyList(),
    val completedChapters: Int = 0,
    val readingMillis: Long = 0,
    /** Días distintos en los que se leyó algo. */
    val readingDays: Int = 0,
    /** Días desde que se instaló Shiori. */
    val daysWithApp: Int? = null,
    /** De las obras empezadas, qué porcentaje se terminó (null si aún no hay ninguna empezada). */
    val completionRate: Int? = null,
    val currentStreak: Int = 0,
    val bestStreak: Int = 0,
    val chaptersThisWeek: Int = 0,
    val chaptersThisMonth: Int = 0,
    /** Capítulos terminados cada día. */
    val chaptersByDay: Map<LocalDate, Int> = emptyMap(),
    /** Tiempo leído cada día (ms). */
    val timeByDay: Map<LocalDate, Long> = emptyMap(),
    /** Capítulos por leer que se conocen (M3 §13); null mientras no se ha calculado. */
    val pending: PendingSummary? = null,
    /** Valoradas, sin valorar y media de las valoradas (con la valoración principal de cada obra). */
    val ratings: RatingSummary? = null,
    /** Lo descargado (los mismos números que la pestaña Descargas). */
    val downloads: com.mangamanhwa.app.data.DownloadedSummary? = null,
)

/**
 * Capítulos por leer de la Biblioteca, con lo mismo que dicen las tarjetas: [chapters] suma solo las obras cuyo
 * último capítulo se conoce; las que no, van aparte en [unknown] (no cuentan como 0).
 */
data class PendingSummary(val chapters: Int = 0, val works: Int = 0, val upToDate: Int = 0, val unknown: Int = 0) {
    companion object {
        fun of(items: List<LibraryItem>): PendingSummary {
            var chapters = 0
            var works = 0
            var upToDate = 0
            var unknown = 0
            items.forEach { item ->
                when (val p = item.pending) {
                    null -> unknown++
                    0 -> upToDate++
                    else -> { works++; chapters += p }
                }
            }
            return PendingSummary(chapters, works, upToDate, unknown)
        }
    }
}

/** Un grupo de obras al que se llega desde el Resumen (M3 §13). */
sealed interface LibraryGroup {
    data class Status(val status: ReadingStatus) : LibraryGroup
    data class Kind(val kind: KindFilter) : LibraryGroup
    data class Genre(val genre: String) : LibraryGroup
    data class Pending(val pending: PendingFilter) : LibraryGroup
    data class Rating(val rating: RatingFilter) : LibraryGroup
}

/**
 * Valoraciones propias en el Resumen (M3 §13): solo las obras con nota cuentan para la media; las sin valorar
 * van aparte (no son un 0). [average] con dos decimales; null si no hay ninguna valorada.
 */
data class RatingSummary(val rated: Int = 0, val unrated: Int = 0, val average: Double? = null) {
    companion object {
        fun of(items: List<LibraryItem>): RatingSummary {
            val scores = items.mapNotNull { it.score }
            val average = if (scores.isEmpty()) null else scores.fold(java.math.BigDecimal.ZERO) { acc, x -> acc + java.math.BigDecimal.valueOf(x) }
                .divide(java.math.BigDecimal(scores.size), 2, java.math.RoundingMode.HALF_UP).toDouble()
            return RatingSummary(scores.size, items.size - scores.size, average)
        }
    }
}

/**
 * Los géneros de una obra tal y como se cuentan y se filtran: sin vacíos, sin palabras que son el formato
 * ("Manhwa", "Webtoon"…), con mayúscula inicial y una sola vez aunque vengan con distintas mayúsculas.
 */
fun cleanGenres(raw: List<String>): List<String> = raw.map { it.trim() }
    .filter { it.isNotEmpty() && it.lowercase() !in FORMAT_WORDS }
    .map { g -> g.replaceFirstChar { it.uppercase() } }
    .distinctBy { it.lowercase() }

/** 1 de enero de 2024: Shiori no existía antes. */
private const val MIN_INSTALL_TIME = 1_704_067_200_000L

/** Palabras que las webs usan como "género" pero que son el formato de la obra. */
private val FORMAT_WORDS = setOf(
    "manga", "manhwa", "manhua", "webtoon", "webtoons", "long strip", "full color", "a color",
    "web comic", "oneshot", "one shot", "doujinshi", "novela", "novel", "comic", "cómic",
)

fun computeStats(
    library: List<LibraryEntity>,
    stats: ReadingStats,
    order: List<ReadingStatus>,
    installedAt: Long?,
    today: LocalDate = LocalDate.now(),
    zone: ZoneId = ZoneId.systemDefault(),
    /** El formato de cada obra: el mismo que dicen su tarjeta y el filtro de la Biblioteca. */
    formatOf: (LibraryEntity) -> String? = { kindOf(it.originalLanguage) },
): StatsSummary {
    val statusCounts = library.groupingBy { ReadingStatus.from(it.status) }.eachCount()
    // Como el filtro de formato: lo que no es manga, manhwa ni manhua (o no se sabe) va en "Otros".
    val kindCounts = library.groupingBy { e ->
        KindFilter.entries.first { it != KindFilter.ALL && it.accepts(formatOf(e)) }.label
    }.eachCount()
    val kindOrder = listOf(KindFilter.MANGA, KindFilter.MANHWA, KindFilter.MANHUA, KindFilter.OTHER).map { it.label }

    // Géneros: se cuenta cada obra una vez por género, sin distinguir mayúsculas.
    val genreCounts = HashMap<String, Int>()
    val genreLabel = HashMap<String, String>()
    library.forEach { entry ->
        cleanGenres(entry.genreList).forEach { genre ->
            val key = genre.lowercase()
            genreCounts[key] = (genreCounts[key] ?: 0) + 1
            genreLabel.putIfAbsent(key, genre)
        }
    }

    val chaptersByDay = stats.readTimes
        .groupingBy { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
        .eachCount()
    val timeByDay = stats.timeByDay.filterValues { it > 0 }.mapKeys { LocalDate.ofEpochDay(it.key) }
    val activeDays = (chaptersByDay.keys + timeByDay.keys).toSortedSet()

    // Rachas de días seguidos leyendo. La actual sigue viva si se leyó hoy o ayer.
    var best = 0
    var run = 0
    var previous: LocalDate? = null
    activeDays.forEach { day ->
        run = if (previous?.plusDays(1) == day) run + 1 else 1
        best = maxOf(best, run)
        previous = day
    }
    var current = 0
    var cursor = if (today in activeDays) today else today.minusDays(1)
    while (cursor in activeDays) {
        current++
        cursor = cursor.minusDays(1)
    }

    val started = listOf(ReadingStatus.READING, ReadingStatus.PAUSED, ReadingStatus.COMPLETED, ReadingStatus.DROPPED)
        .sumOf { statusCounts[it] ?: 0 }
    val completed = statusCounts[ReadingStatus.COMPLETED] ?: 0
    val weekStart = today.minusDays((today.dayOfWeek.value - 1).toLong())

    return StatsSummary(
        totalWorks = library.size,
        byStatus = order.map { it to (statusCounts[it] ?: 0) },
        byKind = kindOrder.mapNotNull { k -> kindCounts[k]?.let { k to it } },
        topGenres = genreCounts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(10)
            .map { genreLabel.getValue(it.key) to it.value },
        // Incluye los marcados a mano como leídos (y nunca menos que los leídos en el lector).
        completedChapters = maxOf(stats.completedChapters, stats.readTimes.size),
        readingMillis = stats.timeByDay.values.sum(),
        readingDays = activeDays.size,
        // Fechas imposibles (0 o anteriores a 2024) = no se sabe.
        daysWithApp = installedAt?.takeIf { it >= MIN_INSTALL_TIME }?.let {
            val installed = Instant.ofEpochMilli(it).atZone(zone).toLocalDate()
            (today.toEpochDay() - installed.toEpochDay()).toInt().coerceAtLeast(0) + 1
        },
        completionRate = if (started > 0) (completed * 100 + started / 2) / started else null,
        currentStreak = current,
        bestStreak = best,
        chaptersThisWeek = chaptersByDay.filterKeys { !it.isBefore(weekStart) }.values.sum(),
        chaptersThisMonth = chaptersByDay.filterKeys { it.year == today.year && it.month == today.month }.values.sum(),
        chaptersByDay = chaptersByDay,
        timeByDay = timeByDay,
    )
}

/** "2 h 15 min", "45 min", "< 1 min" (corto: cabe en la casilla del Resumen). */
fun formatDuration(millis: Long): String {
    val minutes = millis / 60_000
    return when {
        minutes <= 0 -> if (millis > 0) "< 1 min" else "0 min"
        minutes < 60 -> "$minutes min"
        minutes % 60 == 0L -> "${minutes / 60} h"
        else -> "${minutes / 60} h ${minutes % 60} min"
    }
}

/** Intensidad (0–4) de un día en el mapa de actividad según los capítulos leídos. */
fun activityLevel(chapters: Int): Int = when {
    chapters <= 0 -> 0
    chapters <= 2 -> 1
    chapters <= 9 -> 2
    chapters <= 29 -> 3
    else -> 4
}

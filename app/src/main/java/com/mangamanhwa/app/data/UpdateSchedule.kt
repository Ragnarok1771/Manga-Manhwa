package com.mangamanhwa.app.data

import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/** Ritmo de publicación estimado de una obra (en español). */
enum class UpdatePattern(val label: String) {
    WEEKLY("Semanal"),
    BIWEEKLY("Cada 2 semanas"),
    IRREGULAR("Sin día fijo"),
    INACTIVE("Sin capítulos recientes");

    companion object {
        fun from(name: String?): UpdatePattern? = entries.firstOrNull { it.name == name }
    }
}

data class Schedule(val pattern: UpdatePattern, val day: DayOfWeek?)

/**
 * MangaDex no publica calendarios, así que se estima a partir de las fechas en que
 * salieron los últimos capítulos en español: el día de la semana más repetido y el
 * tiempo típico entre capítulos.
 */
object UpdateSchedule {
    private val RECENT_WINDOW: Duration = Duration.ofDays(90)
    private val INACTIVE_AFTER: Duration = Duration.ofDays(45)

    fun estimate(chapters: List<Chapter>, now: Instant, zone: ZoneId): Schedule {
        // Una fecha por número de capítulo (la primera traducción que salió).
        val releases = chapters
            .groupBy { it.number ?: it.id }
            .mapNotNull { (_, versions) -> versions.mapNotNull { PubDates.parse(it.publishedAt) }.minByOrNull { it.toInstant(zone) } }
            .filter { !it.toInstant(zone).isAfter(now) }
            .sortedByDescending { it.toInstant(zone) }

        val latest = releases.firstOrNull() ?: return Schedule(UpdatePattern.INACTIVE, null)
        if (Duration.between(latest.toInstant(zone), now) > INACTIVE_AFTER) return Schedule(UpdatePattern.INACTIVE, null)

        val recent = releases.filter { Duration.between(it.toInstant(zone), now) <= RECENT_WINDOW }
        if (recent.size < 3) return Schedule(UpdatePattern.IRREGULAR, null)

        // Varios capítulos el mismo día cuentan como una sola publicación.
        val releaseDays = recent.map { it.localDate(zone) }.distinct().sortedDescending()
        if (releaseDays.size < 3) return Schedule(UpdatePattern.IRREGULAR, null)

        val gaps = releaseDays.zipWithNext { a, b -> Duration.between(b.atStartOfDay(), a.atStartOfDay()).toDays() }
            .sorted()
        val medianGap = gaps[gaps.size / 2]
        val byWeekday = releaseDays.groupingBy { it.dayOfWeek }.eachCount()
        val (topDay, topCount) = byWeekday.maxBy { it.value }
        val share = topCount.toDouble() / releaseDays.size

        val pattern = when (medianGap) {
            in 5L..9L -> UpdatePattern.WEEKLY
            in 10L..18L -> UpdatePattern.BIWEEKLY
            else -> UpdatePattern.IRREGULAR
        }
        return if (pattern != UpdatePattern.IRREGULAR && share >= 0.5) {
            Schedule(pattern, topDay)
        } else {
            Schedule(UpdatePattern.IRREGULAR, null)
        }
    }

    /**
     * Un instante para ordenar y comparar. Una fecha sin hora («2026-12-13») cuenta desde el comienzo de
     * ese día en la zona del teléfono (no se convierte desde UTC). Ver [PubDates].
     */
    fun parseInstant(iso: String?): Instant? = PubDates.instant(iso)

    fun dayName(day: DayOfWeek): String = when (day) {
        DayOfWeek.MONDAY -> "Lunes"
        DayOfWeek.TUESDAY -> "Martes"
        DayOfWeek.WEDNESDAY -> "Miércoles"
        DayOfWeek.THURSDAY -> "Jueves"
        DayOfWeek.FRIDAY -> "Viernes"
        DayOfWeek.SATURDAY -> "Sábado"
        DayOfWeek.SUNDAY -> "Domingo"
    }
}

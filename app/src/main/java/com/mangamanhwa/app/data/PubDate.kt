package com.mangamanhwa.app.data

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * Qué se sabe de la fecha de un capítulo (revisión de la v1.0.89 §3). Se guarda tal cual la da el
 * proveedor, sin convertirla, para que la ficha, la lista de capítulos, el Calendario, Inicio, el
 * historial, el diagnóstico y la etiqueta «Nuevo» digan el mismo día.
 */
enum class DatePrecision(val label: String) {
    /** Instante con zona conocida ("2026-12-13T05:09:35+00:00", MangaDex): se pasa a la hora del teléfono. */
    INSTANT("fecha y hora"),

    /** Fecha civil sin hora ("2026-12-13"): es ese día en cualquier zona horaria. */
    DATE("solo el día"),

    /** Fecha y hora sin zona confirmada ("2026-12-13T05:09:35"): se lee como hora del teléfono. */
    UNZONED("fecha y hora sin zona confirmada"),
    ;

    companion object {
        fun from(name: String?): DatePrecision? = entries.firstOrNull { it.name == name }
    }
}

/** Una fecha de publicación con su precisión. Solo uno de [instant], [date] o [local] tiene valor. */
data class PubDate(
    val precision: DatePrecision,
    val instant: Instant? = null,
    val date: LocalDate? = null,
    val local: LocalDateTime? = null,
) {
    /** El día en el calendario del teléfono. Una fecha sin hora conserva su día. */
    fun localDate(zone: ZoneId): LocalDate = when (precision) {
        DatePrecision.INSTANT -> instant!!.atZone(zone).toLocalDate()
        DatePrecision.DATE -> date!!
        DatePrecision.UNZONED -> local!!.toLocalDate()
    }

    /** Un instante para ordenar y comparar (una fecha sin hora: su comienzo en la zona del teléfono). */
    fun toInstant(zone: ZoneId): Instant = when (precision) {
        DatePrecision.INSTANT -> instant!!
        DatePrecision.DATE -> date!!.atStartOfDay(zone).toInstant()
        DatePrecision.UNZONED -> local!!.atZone(zone).toInstant()
    }

    /** El instante solo si se conoce la hora (una fecha sin hora no dice a qué hora salió). */
    fun exactInstant(zone: ZoneId): Instant? = if (precision == DatePrecision.DATE) null else toInstant(zone)

    /** Cómo se guarda (lo que lee [PubDates.parse]). */
    fun encode(): String = when (precision) {
        DatePrecision.INSTANT -> instant.toString()
        DatePrecision.DATE -> date.toString()
        DatePrecision.UNZONED -> local!!.truncatedTo(ChronoUnit.SECONDS).format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)
    }
}

object PubDates {
    private val DISPLAY: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy")

    /** Lee una fecha guardada: "2026-12-13", "2026-12-13T05:09:35Z", "...+02:00" o "2026-12-13T05:09:35". */
    fun parse(raw: String?): PubDate? {
        val text = raw?.trim()?.takeIf { it.length >= 10 } ?: return null
        if (text.length == 10) return runCatching { PubDate(DatePrecision.DATE, date = LocalDate.parse(text)) }.getOrNull()
        runCatching { return PubDate(DatePrecision.INSTANT, instant = OffsetDateTime.parse(text).toInstant()) }
        return runCatching { PubDate(DatePrecision.UNZONED, local = LocalDateTime.parse(text)) }.getOrNull()
    }

    fun localDate(raw: String?, zone: ZoneId = ZoneId.systemDefault()): LocalDate? = parse(raw)?.localDate(zone)

    fun instant(raw: String?, zone: ZoneId = ZoneId.systemDefault()): Instant? = parse(raw)?.toInstant(zone)

    fun exactInstant(raw: String?, zone: ZoneId = ZoneId.systemDefault()): Instant? = parse(raw)?.exactInstant(zone)

    /** "13/12/2026": el mismo día que usa el Calendario. */
    fun display(raw: String?, zone: ZoneId = ZoneId.systemDefault()): String? = localDate(raw, zone)?.format(DISPLAY)

    /**
     * Las fechas que da una extensión (milisegundos) con la precisión que se deduce de toda su lista, no
     * de un valor suelto:
     * - todas a medianoche exacta en UTC (al milisegundo): la web solo da el día y la extensión lo leyó en
     *   UTC → fecha sin hora (ese día);
     * - todas a medianoche exacta en la zona del teléfono: el mismo caso leído en la zona local;
     * - tres o más con la misma hora exacta, que no es medianoche: fechas relativas («hace 3 días»)
     *   calculadas desde la hora de la consulta → solo vale el día;
     * - si no: fecha y hora, sin zona confirmada (la extensión pudo leer la hora de la web en otra zona).
     * Un valor a medianoche entre otros con hora no se trata como fecha sin hora: puede ser un instante real.
     */
    fun fromExtension(values: List<Long>, zone: ZoneId = ZoneId.systemDefault()): (Long) -> String? {
        val valid = values.filter { it > 0 }
        val mode = when {
            valid.isEmpty() -> null
            valid.all { it % DAY_MS == 0L } -> Mode.UTC_DATE
            valid.all { Instant.ofEpochMilli(it).atZone(zone).let { z -> z.toLocalTime().toNanoOfDay() == 0L } } -> Mode.LOCAL_DATE
            sameTimeOfDay(valid, zone) -> Mode.LOCAL_DATE
            else -> Mode.UNZONED
        }
        return { ms ->
            if (ms <= 0 || mode == null) {
                null
            } else {
                val at = Instant.ofEpochMilli(ms)
                when (mode) {
                    Mode.UTC_DATE -> PubDate(DatePrecision.DATE, date = at.atOffset(ZoneOffset.UTC).toLocalDate())
                    Mode.LOCAL_DATE -> PubDate(DatePrecision.DATE, date = at.atZone(zone).toLocalDate())
                    Mode.UNZONED -> PubDate(DatePrecision.UNZONED, local = at.atZone(zone).toLocalDateTime())
                }.encode()
            }
        }
    }

    /** Tres o más fechas de días distintos con la misma hora (± 2 s) y que no es medianoche. */
    private fun sameTimeOfDay(values: List<Long>, zone: ZoneId): Boolean {
        val times = values.map { Instant.ofEpochMilli(it).atZone(zone) }
        if (times.map { it.toLocalDate() }.distinct().size < 3) return false
        val seconds = times.map { it.toLocalTime().toSecondOfDay() }
        if (seconds.first() == 0) return false
        return seconds.max() - seconds.min() <= 2
    }

    private enum class Mode { UTC_DATE, LOCAL_DATE, UNZONED }

    private const val DAY_MS = 86_400_000L
}

package com.mangamanhwa.app.data.backup

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.IsoFields

/** Cada cuánto se hace la copia automática. */
enum class BackupFrequency(val label: String) {
    DAILY("Cada día"),
    WEEKLY("Cada semana"),
    MONTHLY("Cada mes"),
    OFF("Desactivadas"),
    ;

    companion object {
        /**
         * La frecuencia guardada o, si aún no se eligió, la que corresponde al ajuste antiguo «cada
         * tantas horas» (0 = desactivadas, una semana o más = semanal, el resto = diaria).
         */
        fun from(raw: String?, legacyHours: Int?): BackupFrequency =
            entries.firstOrNull { it.name == raw } ?: when {
                legacyHours == null -> DAILY
                legacyHours <= 0 -> OFF
                legacyHours >= 168 -> WEEKLY
                else -> DAILY
            }
    }
}

/** Tipo de una copia, según su nombre. Solo las automáticas se borran solas. */
enum class BackupKind(val prefix: String, val label: String, val note: String) {
    AUTO("shiori-auto-", "Automática", "Se borra sola cuando hay más de las que eliges conservar"),
    MANUAL("shiori-manual-", "Manual", "No se borra sola"),
    /** Copia exacta de la base de datos antes de una migración (carpeta privada «db-copias»). */
    PRE_MIGRATION("", "Protegida · previa a una migración", "Base de datos completa; no se borra sola"),
    /** Guardada a mano en un archivo («Guardar copia en un archivo»). */
    FILE("shiori-copia-", "Guardada en un archivo", "No se borra sola"),
    SOURCES("shiori-fuentes-", "Solo fuentes", "No se borra sola"),
    /** Otro archivo de Shiori que no se reconoce (de versiones antiguas): nunca se borra solo. */
    UNKNOWN("", "Antigua o sin clasificar", "No se reconoce su tipo; nunca se borra sola"),
    ;

    companion object {
        fun of(name: String): BackupKind =
            listOf(AUTO, MANUAL, FILE, SOURCES).firstOrNull { name.startsWith(it.prefix) } ?: UNKNOWN
    }
}

object BackupRetention {
    /** Cuántas copias automáticas se pueden conservar. */
    val KEEP_OPTIONS = listOf(3, 7, 14, 30)
    const val DEFAULT_KEEP = 7

    /**
     * Copias automáticas que sobran después de escribir [newest]: las más viejas de su misma carpeta
     * más allá de [keep] (contando la nueva). Nunca la nueva, ni manuales, ni previas a migraciones,
     * ni archivos sin clasificar.
     */
    fun toDelete(files: List<BackupFile>, keep: Int, newest: BackupFile): List<BackupFile> =
        files.filter { it.kind == BackupKind.AUTO && it.inPrivateFolder == newest.inPrivateFolder && it.uri != newest.uri }
            .sortedByDescending { it.modified }
            .drop((keep - 1).coerceAtLeast(0))

    /**
     * Si toca una copia automática: no si ya hay una del mismo día, semana o mes (según la
     * frecuencia) en esa carpeta. [lastAuto]: fecha de la copia automática más reciente.
     */
    fun isDue(frequency: BackupFrequency, lastAuto: Long?, now: Long, zone: ZoneId = ZoneId.systemDefault()): Boolean {
        if (frequency == BackupFrequency.OFF) return false
        if (lastAuto == null) return true
        val last = Instant.ofEpochMilli(lastAuto).atZone(zone).toLocalDate()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return when (frequency) {
            BackupFrequency.DAILY -> last != today
            BackupFrequency.WEEKLY -> week(last) != week(today)
            BackupFrequency.MONTHLY -> YearMonth.from(last) != YearMonth.from(today)
            BackupFrequency.OFF -> false
        }
    }

    private fun week(date: LocalDate) = date.get(IsoFields.WEEK_BASED_YEAR) to date.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)

    private val FORMAT = Regex("\"format\"\\s*:\\s*(\\d+)")
    private val VERSION = Regex("\"appVersion\"\\s*:\\s*\"([^\"]*)\"")

    /** Versión de la app y formato de una copia, leídos del principio del archivo (null si no se sabe). */
    fun header(start: String): Pair<String?, Int?> =
        VERSION.find(start)?.groupValues?.get(1)?.takeIf { it.isNotBlank() } to FORMAT.find(start)?.groupValues?.get(1)?.toIntOrNull()
}

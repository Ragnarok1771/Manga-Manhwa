package com.mangamanhwa.app.data.calendar

import android.database.sqlite.SQLiteDatabase
import com.mangamanhwa.app.data.UpdatePattern
import com.mangamanhwa.app.data.local.LibraryEntity
import java.io.File
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * El día de publicación que calculaba la versión anterior de Shiori (antes del historial de
 * publicaciones de M1.1). Se recupera de donde siga estando, sin inventar nada:
 * - de la propia biblioteca, si la obra aún no se ha revisado con el seguimiento nuevo (la v1.0.87
 *   reescribía ese día en cuanto revisaba la obra);
 * - de la copia exacta de la base de datos que Shiori guarda antes de cada migración (carpeta
 *   db-copias), que conserva los días de antes de actualizar a la versión con base de datos v18.
 * Solo vale como estimación provisional: en cuanto hay publicaciones nuevas suficientes, manda lo
 * calculado con ellas. Caduca a los [VALID_DAYS] días de la última publicación que se conocía entonces.
 */
object PreviousSchedule {
    /** Con estas publicaciones (o más) lo calculado de nuevo manda aunque diga «sin día fijo». */
    const val ENOUGH_SAMPLES = 4
    const val VALID_DAYS = 60L

    /** Versión de la base de datos desde la que el día ya no es «el de antes». */
    const val FIRST_TRACKING_DB_VERSION = 18

    data class Candidate(
        val workId: String,
        val frequency: Frequency,
        val day: DayOfWeek,
        /** Última publicación que se conocía entonces (o cuándo se revisó). */
        val at: Long?,
        val source: String,
    )

    fun stillValid(prevAt: Long?, today: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Boolean {
        if (prevAt == null) return true
        val date = Instant.ofEpochMilli(prevAt).atZone(zone).toLocalDate()
        return ChronoUnit.DAYS.between(date, today) <= VALID_DAYS
    }

    private fun candidate(workId: String, day: Int?, pattern: String?, at: Long?, source: String): Candidate? {
        val freq = when (UpdatePattern.from(pattern)) {
            UpdatePattern.WEEKLY -> Frequency.WEEKLY
            UpdatePattern.BIWEEKLY -> Frequency.BIWEEKLY
            else -> return null
        }
        val dow = day?.takeIf { it in 1..7 }?.let(DayOfWeek::of) ?: return null
        return Candidate(workId, freq, dow, at, source)
    }

    /** De la biblioteca actual (solo las obras que [notRecomputed] dice que no se han vuelto a calcular). */
    fun fromLibrary(entries: List<LibraryEntity>, notRecomputed: (String) -> Boolean): List<Candidate> =
        entries.filter { notRecomputed(it.mangaId) }.mapNotNull {
            candidate(it.mangaId, it.updateDay, it.updatePattern, it.lastChapterAt ?: it.lastCheckedAt.takeIf { c -> c > 0 }, "base de datos actual")
        }

    /** La copia previa a la migración más reciente de una versión anterior a la v18 (o null). */
    fun latestCopy(copies: List<File>): Pair<File, Int>? = copies.mapNotNull { f ->
        Regex("""-v(\d+)-(\d+)\.db$""").find(f.name)?.let { m -> Triple(f, m.groupValues[1].toInt(), m.groupValues[2].toLongOrNull() ?: f.lastModified()) }
    }.filter { it.second < FIRST_TRACKING_DB_VERSION }.maxByOrNull { it.third }?.let { it.first to it.second }

    /** Lee los días de la biblioteca de una copia de la base de datos (solo lectura; nunca la cambia). */
    fun fromCopy(file: File, version: Int, zone: ZoneId = ZoneId.systemDefault()): List<Candidate> = runCatching {
        val stamp = Regex("""-(\d+)\.db$""").find(file.name)?.groupValues?.get(1)?.toLongOrNull() ?: file.lastModified()
        val date = Instant.ofEpochMilli(stamp).atZone(zone).toLocalDate().format(DateTimeFormatter.ofPattern("dd-MM-yyyy"))
        val label = "copia de la base de datos anterior a la actualización (v$version, $date)"
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("SELECT mangaId, updateDay, updatePattern, lastChapterAt, lastCheckedAt FROM library", null).use { c ->
                buildList {
                    while (c.moveToNext()) {
                        val id = c.getString(0) ?: continue
                        val day = if (c.isNull(1)) null else c.getInt(1)
                        val pattern = if (c.isNull(2)) null else c.getString(2)
                        val at = if (c.isNull(3)) (if (c.isNull(4)) null else c.getLong(4).takeIf { it > 0 }) else c.getLong(3)
                        candidate(id, day, pattern, at, label)?.let(::add)
                    }
                }
            }
        }
    }.getOrDefault(emptyList())
}

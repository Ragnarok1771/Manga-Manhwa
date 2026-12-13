package com.mangamanhwa.app.data

import com.mangamanhwa.app.data.local.LibraryEntity

import com.mangamanhwa.app.data.works.ChapterClassifier
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Etiqueta "NUEVO" (auditoría v1.0.62 §9): dura hasta la medianoche local del día en que salió el
 * capítulo, aunque se abra la ficha, se lea, se cierre la app o se reinicie el teléfono.
 *
 * Son tres cosas distintas:
 * - Publicación reciente: [LibraryEntity.newMarkAt] y [LibraryEntity.newMarkCount] (esta etiqueta).
 * - Capítulos sin ver en la lista: [LibraryEntity.newCount] (se pone a 0 al abrir la ficha).
 * - Leído: el progreso de lectura (no cambia la etiqueta).
 *
 * El momento es la fecha de publicación cuando es fiable; si no, la primera vez que Shiori vio el
 * capítulo. Se fija una sola vez: volver a consultar no lo reinicia. Los avisos y anuncios no cuentan.
 */
object NewLabel {
    /** Cuántos capítulos mostrar en la etiqueta hoy (0 = sin etiqueta). */
    fun count(entry: LibraryEntity, today: LocalDate, zone: ZoneId): Int {
        val at = entry.newMarkAt ?: return 0
        if (entry.newMarkCount <= 0) return 0
        return if (Instant.ofEpochMilli(at).atZone(zone).toLocalDate() == today) entry.newMarkCount else 0
    }

    /** Con la fecha y la zona de ahora (al pintar se usa la de [com.mangamanhwa.app.ui.components.rememberToday]). */
    fun countNow(entry: LibraryEntity): Int = ZoneId.systemDefault().let { count(entry, LocalDate.now(it), it) }

    /**
     * La fecha de publicación solo se usa si es fiable: ni en el futuro, ni anterior a la revisión
     * anterior (si ya existía entonces, la fuente la ha subido tarde con una fecha vieja) ni una fecha
     * sin hora (medianoche exacta en UTC o en la zona local: la hora real se desconoce y el día puede
     * caer en el anterior según la zona).
     */
    fun reliablePublication(published: Instant?, detectedAt: Instant, previousCheckAt: Long, zone: ZoneId): Instant? {
        published ?: return null
        if (published.isAfter(detectedAt.plusSeconds(10 * 60))) return null
        if (previousCheckAt > 0 && published.toEpochMilli() < previousCheckAt) return null
        val utc = published.atOffset(ZoneOffset.UTC)
        val local = published.atZone(zone)
        val dateOnly = (utc.hour == 0 && utc.minute == 0 && utc.second == 0) ||
            (local.hour == 0 && local.minute == 0 && local.second == 0)
        return if (dateOnly) null else published.coerceAtMost(detectedAt)
    }

    /**
     * Los capítulos de la historia que han aparecido desde la revisión anterior (sin avisos), uno por
     * capítulo de la historia: otra traducción o las partes de un capítulo partido no cuentan dos veces
     * ([com.mangamanhwa.app.data.works.NarrativeKey]).
     */
    fun added(chapters: List<Chapter>, previousLatest: Double?): List<Chapter> {
        previousLatest ?: return emptyList()
        val keys = com.mangamanhwa.app.data.works.NarrativeKey.keys(chapters)
        return ChapterClassifier.classify(chapters)
            .filter { it.kind.narrative }
            .map { it.chapter }
            .filter { (it.numberValue ?: return@filter false) > previousLatest }
            .distinctBy { keys[it.id] ?: it.numberValue.toString() }
    }

    /**
     * La marca nueva tras una revisión que ha encontrado [added] capítulos en [at]. El mismo día se
     * suman; un día posterior la sustituye; una fecha anterior a la marca que hay no la retrasa.
     */
    fun merge(previousAt: Long?, previousCount: Int, added: Int, at: Instant, zone: ZoneId): Pair<Long?, Int> {
        if (added <= 0) return previousAt to previousCount
        if (previousAt == null || previousCount <= 0) return at.toEpochMilli() to added
        val prevDay = Instant.ofEpochMilli(previousAt).atZone(zone).toLocalDate()
        val day = at.atZone(zone).toLocalDate()
        return when {
            day == prevDay -> maxOf(previousAt, at.toEpochMilli()) to previousCount + added
            day.isAfter(prevDay) -> at.toEpochMilli() to added
            else -> previousAt to previousCount
        }
    }

    /** Marca tras una revisión: [chapters] de la fuente activa, [previousLatest] el último que había. */
    fun afterCheck(
        current: LibraryEntity,
        chapters: List<Chapter>,
        previousLatest: Double?,
        now: Instant,
        zone: ZoneId,
    ): Pair<Long?, Int> {
        val added = added(chapters, previousLatest)
        if (added.isEmpty()) return current.newMarkAt to current.newMarkCount
        // Solo fechas con hora: una fecha sin hora no dice cuándo salió ese día (se usa la detección).
        val published = added.mapNotNull { PubDates.exactInstant(it.publishedAt, zone) }.maxOrNull()
        val at = reliablePublication(published, now, current.lastCheckedAt, zone) ?: now
        return merge(current.newMarkAt, current.newMarkCount, added.size, at, zone)
    }
}

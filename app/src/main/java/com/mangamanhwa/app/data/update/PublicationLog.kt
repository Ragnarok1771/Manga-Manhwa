package com.mangamanhwa.app.data.update

import com.mangamanhwa.app.data.Chapter
import com.mangamanhwa.app.data.NewLabel
import com.mangamanhwa.app.data.UpdateSchedule
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.works.NarrativeKey

/**
 * Registro único de los capítulos nuevos detectados (auditoría v1.0.74 §3). Lo usan todas las vías que
 * detectan capítulos (la revisión periódica, la manual de Biblioteca, Inicio y Calendario, y abrir la
 * ficha), así un capítulo no se pierde porque otra vía lo viera antes. Distingue:
 * - detectado y pendiente de avisar ([PENDING]);
 * - avisado ([DELIVERED]);
 * - visto ([SEEN]): se abrió la ficha después de avisar (se quita el aviso) o se abrió ese capítulo en el
 *   lector antes de avisar ([note] = «Lo estabas leyendo»);
 * - no avisado ([SKIPPED], con el motivo en [note]): avisos desactivados, sin permiso, obra no seguida
 *   en el Calendario o restaurado de una copia.
 * Abrir la ficha NO quita lo pendiente (M1.1 §22: no se pierden avisos por abrir una ficha).
 * «Leído» sigue en el progreso de lectura: no se duplica aquí. Uno por obra y capítulo de la historia
 * ([NarrativeKey]): otra fuente, otra traducción o las partes del mismo capítulo no repiten el aviso.
 */
class PublicationLog(private val db: AppDatabase) {
    private val dao get() = db.publicationEventDao()

    /**
     * Apunta los capítulos de la historia de [chapters] posteriores a [previousLatest] de la obra
     * [workId]. Los ya apuntados no cambian (ni vuelven a pendientes). [seen]: se detectaron con la
     * ficha abierta: se apuntan igual como pendientes (M1.1 §22), [seen] solo lo usan las restauraciones.
     * [foundIn]: se encontraron en otra fuente vinculada (su nombre). Devuelve los nuevos apuntados.
     */
    suspend fun record(
        workId: String,
        title: String,
        chapters: List<Chapter>,
        previousLatest: Double?,
        via: String,
        seen: Boolean = false,
        now: Long = System.currentTimeMillis(),
        foundIn: String? = null,
    ): List<PublicationEventEntity> {
        val added = NewLabel.added(chapters, previousLatest)
        if (added.isEmpty()) return emptyList()
        val keys = NarrativeKey.keys(chapters)
        val byKey = added.groupBy { keys[it.id] ?: it.numberValue.toString() }
        val events = byKey.map { (key, list) ->
            PublicationEventEntity(
                id = "$workId|$key",
                workId = workId,
                title = title,
                chapterKey = key,
                chapterNumber = NarrativeKey.number(key) ?: list.first().numberValue,
                publishedAt = list.mapNotNull { UpdateSchedule.parseInstant(it.publishedAt)?.toEpochMilli() }.maxOrNull(),
                detectedAt = now,
                via = via,
                state = if (seen) SEEN else PENDING,
                deliveredAt = null,
                foundIn = foundIn,
            )
        }
        val existing = dao.byIds(events.map { it.id }).mapTo(HashSet()) { it.id }
        val fresh = events.filter { it.id !in existing }
        if (fresh.isNotEmpty()) dao.upsertAll(fresh)
        return fresh
    }

    /** Pendientes de avisar, por obra (las más antiguas primero). */
    suspend fun pending(): Map<String, List<PublicationEventEntity>> = dao.inState(PENDING).groupBy { it.workId }

    /** Los avisados o pendientes de una obra que el usuario aún no ha visto (lo que dice su aviso). */
    suspend fun unseen(workId: String): List<PublicationEventEntity> = dao.ofWork(workId, listOf(PENDING, DELIVERED))

    suspend fun markDelivered(events: List<PublicationEventEntity>, at: Long = System.currentTimeMillis()) {
        if (events.isNotEmpty()) dao.setState(events.map { it.id }, DELIVERED, at)
    }

    suspend fun markSkipped(events: List<PublicationEventEntity>, note: String? = null) {
        if (events.isNotEmpty()) dao.setState(events.map { it.id }, SKIPPED, null, note)
    }

    /**
     * El usuario abrió la ficha: lo ya avisado de esa obra está visto (se quita el aviso). Lo pendiente
     * se queda pendiente. Devuelve si había algo avisado.
     */
    suspend fun markSeen(workId: String): Boolean = dao.setStateForWork(workId, listOf(DELIVERED), SEEN) > 0

    /**
     * El usuario abrió en el lector el capítulo [number] de [workId]: su aviso ya sobra (se apunta por qué).
     * Los demás capítulos de la obra se siguen avisando aunque el lector esté abierto. Devuelve si cambió algo.
     */
    suspend fun markRead(workId: String, number: Double): Boolean =
        dao.setStateForNumber(workId, number, listOf(PENDING, DELIVERED), SEEN, NOTE_READING) > 0

    /** Lo que se sabe de los últimos avisos de una obra (para el diagnóstico). */
    suspend fun latestOf(workId: String, limit: Int = 5): List<PublicationEventEntity> = dao.latestOf(workId, limit)

    suspend fun all(): List<PublicationEventEntity> = dao.all()

    /**
     * Restaura el registro de una copia sin repetir avisos antiguos: lo que ya estaba en el móvil no
     * cambia y lo pendiente de la copia queda como no avisado (no sale una avalancha al restaurar).
     */
    suspend fun restore(events: List<PublicationEventEntity>, ids: Map<String, String>): Int {
        val mapped = events.map { e ->
            val workId = ids[e.workId] ?: e.workId
            val restored = e.copy(id = "$workId|${e.chapterKey}", workId = workId)
            if (restored.state == PENDING) restored.copy(state = SKIPPED, note = NOTE_RESTORED) else restored
        }
        val existing = mapped.map { it.id }.chunked(500).flatMap { dao.byIds(it) }.mapTo(HashSet()) { it.id }
        val fresh = mapped.filter { it.id !in existing }
        if (fresh.isNotEmpty()) dao.upsertAll(fresh)
        return fresh.size
    }

    suspend fun recent(limit: Int = 50): List<PublicationEventEntity> = dao.recent(limit)

    /** Los resueltos de hace más de 60 días se olvidan (los pendientes nunca). */
    suspend fun prune(now: Long = System.currentTimeMillis()) = dao.pruneResolved(now - 60L * 24 * 3600_000)

    companion object {
        const val PENDING = "PENDING"
        const val DELIVERED = "DELIVERED"
        const val SEEN = "SEEN"
        const val SKIPPED = "SKIPPED"

        const val VIA_PERIODIC = "PERIODIC"
        const val VIA_MANUAL = "MANUAL"
        const val VIA_DETAIL = "DETAIL"

        const val NOTE_DISABLED = "Avisos de capítulos nuevos desactivados en Ajustes"
        const val NOTE_NO_PERMISSION = "Android no da permiso para avisar (o el canal está desactivado)"
        const val NOTE_READING = "Lo estabas leyendo: el aviso sobraba"
        const val NOTE_RESTORED = "Restaurado de una copia (no se avisa de lo antiguo)"
        const val NOTE_SECURITY = "Android rechazó el aviso"

        /** Motivo de no avisar de una obra que el Calendario no sigue. */
        fun noteNotFollowed(reason: String) = "Obra no seguida: $reason"
    }
}

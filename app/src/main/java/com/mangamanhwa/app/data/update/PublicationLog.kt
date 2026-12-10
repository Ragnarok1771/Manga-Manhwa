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
 * - visto en la ficha ([SEEN]: ya no hace falta avisar, y se quita el aviso que hubiera);
 * - no avisado porque los avisos están desactivados o sin permiso ([SKIPPED]).
 * «Leído» sigue en el progreso de lectura: no se duplica aquí. Uno por obra y capítulo de la historia
 * ([NarrativeKey]): otra fuente, otra traducción o las partes del mismo capítulo no repiten el aviso.
 */
class PublicationLog(private val db: AppDatabase) {
    private val dao get() = db.publicationEventDao()

    /**
     * Apunta los capítulos de la historia de [chapters] posteriores a [previousLatest] de la obra
     * [workId]. Los ya apuntados no cambian (ni vuelven a pendientes). [seen]: se detectaron con la
     * ficha abierta (el usuario ya los está viendo). Devuelve los nuevos apuntados.
     */
    suspend fun record(
        workId: String,
        title: String,
        chapters: List<Chapter>,
        previousLatest: Double?,
        via: String,
        seen: Boolean = false,
        now: Long = System.currentTimeMillis(),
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

    suspend fun markSkipped(events: List<PublicationEventEntity>) {
        if (events.isNotEmpty()) dao.setState(events.map { it.id }, SKIPPED, null)
    }

    /** El usuario abrió la ficha: lo de esa obra ya está visto. Devuelve si había algo avisado o pendiente. */
    suspend fun markSeen(workId: String): Boolean = dao.setStateForWork(workId, listOf(PENDING, DELIVERED), SEEN) > 0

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
    }
}

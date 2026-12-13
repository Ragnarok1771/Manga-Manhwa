package com.mangamanhwa.app.data.calendar

import com.mangamanhwa.app.data.update.PublicationEventEntity
import com.mangamanhwa.app.data.update.PublicationLog
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Diagnóstico de publicaciones de una obra (Anexo II §23): por qué está o no en el Calendario, qué día
 * se espera, de dónde sale cada dato, cuándo se comprobó y qué pasó con sus últimos avisos. Solo lee lo
 * guardado (no hace peticiones). No lleva credenciales ni datos de la cuenta.
 */
object PublicationDiagnosis {
    data class Input(
        val work: TrackedWork,
        val tracking: WorkTrackingEntity?,
        val malId: Int?,
        val activeSource: String?,
        /** Otras fuentes vinculadas y compatibles (nombres), consultables si falta el capítulo. */
        val alternatives: List<String>,
        val nextCheck: Long?,
        val latestRelease: ReleaseEntity?,
        val events: List<PublicationEventEntity>,
        val notificationsEnabled: Boolean,
        val notificationsPermitted: Boolean,
        val prefs: TrackingPrefs,
        /** Lo guardado de los catálogos públicos (MangaUpdates...). */
        val catalogs: List<com.mangamanhwa.app.data.meta.ExternalMetaEntity> = emptyList(),
        val now: Instant = Instant.now(),
        val zone: ZoneId = ZoneId.systemDefault(),
    )

    private val stamp = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
    private val dateOnly = DateTimeFormatter.ofPattern("dd/MM/yyyy")

    private fun time(ms: Long?, zone: ZoneId): String =
        if (ms == null || ms <= 0) "—" else stamp.format(Instant.ofEpochMilli(ms).atZone(zone))

    private fun num(n: Double?): String = when {
        n == null -> "—"
        n % 1.0 == 0.0 -> n.toLong().toString()
        else -> n.toString()
    }

    fun text(input: Input): String {
        val w = input.work
        val t = input.tracking
        val zone = input.zone
        return buildString {
            appendLine("Diagnóstico de publicaciones · Shiori")
            appendLine("Obra: ${w.entry.title}")
            appendLine("Identidad: ${w.workId.removePrefix(com.mangamanhwa.app.data.works.WorkIds.PREFIX).take(8)}" + (input.malId?.let { " · MyAnimeList $it" } ?: " · sin MyAnimeList confirmado"))
            appendLine()
            appendLine("— Estados")
            appendLine("Publicación original: ${w.pub.label} (${w.pubOrigin.label}${w.pubCheckedAt?.let { ", comprobado " + time(it, zone) } ?: ""})")
            w.pubNote?.let { appendLine("Catálogos: $it") }
            input.catalogs.forEach { c ->
                val name = Origin.from(c.service).label
                if (c.externalId == null) {
                    appendLine("$name: sin datos (${c.error ?: c.matchNote ?: "—"}), consultado ${time(c.fetchedAt, zone)}")
                } else {
                    appendLine(
                        "$name: ${PubStatus.from(c.status)?.label ?: "estado no indicado"} · «${c.statusText ?: "—"}» · identidad " +
                            Confidence.from(c.identity).label.lowercase() + " (${c.matchNote ?: "—"})" +
                            " · ficha editada ${time(c.dataUpdatedAt, zone)} · consultado ${time(c.fetchedAt, zone)}",
                    )
                }
            }
            appendLine("Lectura personal: ${w.personal.label}")
            appendLine("Traducción: ${w.translation.label}" + (w.translationDetail?.let { " · $it" } ?: ""))
            appendLine()
            appendLine("— Calendario")
            appendLine((if (w.inclusion.included) "Incluida: " else "Excluida: ") + w.inclusion.reason)
            appendLine("Comprobación periódica: ${w.inclusion.level.label}")
            val schedule = when {
                w.frequency.hasDays && w.days.isNotEmpty() ->
                    "${w.frequency.label} · " + w.days.sorted().joinToString(", ") { PublicationPattern.dayName(it).lowercase() }
                else -> w.frequency.label
            }
            appendLine("Ritmo: $schedule (${w.kind.label}; ${w.scheduleOrigin.label}, confianza ${w.confidence.label.lowercase()}" + (t?.samples?.takeIf { it > 0 && !w.manualSchedule }?.let { ", $it publicaciones" } ?: "") + ")")
            appendLine("Motivo: ${w.scheduleReason}")
            if (t?.prevFrequency != null) {
                appendLine(
                    "Día de la versión anterior: ${Frequency.from(t.prevFrequency).label} · " +
                        DayBits.days(t.prevDays).joinToString(", ") { PublicationPattern.dayName(it) } +
                        " (${t.prevSource ?: "—"}; última publicación conocida entonces ${time(t.prevAt, zone)})" +
                        if (w.scheduleOrigin == Origin.PREVIOUS) " · en uso como provisional" else " · ya no se usa (hay datos nuevos)",
                )
            }
            appendLine("Historial importado: " + (t?.historyImportedAt?.let { time(it, zone) + " · " + (t.historyNote ?: "") } ?: "aún no (pendiente de la revisión prioritaria)"))
            appendLine("Próxima fecha prevista: " + (w.next?.let { dateOnly.format(it) + " (${w.kind.badge.lowercase()})" } ?: "sin fecha"))
            if (!input.prefs.showEstimated && !w.confirmed && w.next != null) appendLine("Las fechas estimadas están ocultas en Ajustes.")
            appendLine()
            appendLine("— Comprobaciones")
            appendLine("Última comprobación: ${time(w.entry.lastCheckedAt, zone)}")
            appendLine("Próxima comprobación estimada: " + (input.nextCheck?.let { time(it, zone) + " (Android decide la hora exacta)" } ?: "solo a mano"))
            appendLine("Fuente activa: ${input.activeSource ?: "—"}")
            if (!input.prefs.altSources) {
                appendLine("Fuentes alternativas: desactivadas en Ajustes")
            } else if (input.alternatives.isEmpty()) {
                appendLine("Fuentes alternativas: ninguna vinculada y compatible")
            } else {
                appendLine("Fuentes alternativas (hasta 3, el día previsto o con retraso): ${input.alternatives.joinToString(", ")}")
                appendLine(
                    "Última consulta de alternativas: ${time(t?.altCheckedAt, zone)}" +
                        (t?.altSource?.let { " · encontrado el ${num(t.altChapter)} en $it" } ?: if (t?.altCheckedAt != null) " · sin novedad" else ""),
                )
            }
            appendLine()
            appendLine("— Capítulos")
            appendLine("Último conocido (visto): ${num(w.entry.knownChapter)}")
            appendLine("Último detectado: ${num(w.entry.latestChapter)}")
            input.latestRelease?.let { r ->
                appendLine(
                    "Última publicación registrada: ${r.chapterKey} · fecha ${time(r.publishedAt, zone)}" +
                        (DateKind.from(r.dateKind)?.let { " (${it.label}" + (r.dateSource?.let { s -> ", $s" } ?: "") + ")" } ?: "") +
                        " · primera detección de Shiori ${time(r.detectedAt, zone)}" +
                        if (r.bulk && r.publishedAt == null) " (ya estaba o llegó tarde y sin fecha: no cuenta para el ritmo)" else "",
                )
            }
            appendLine()
            appendLine("— Avisos")
            appendLine(
                "Avisos de capítulos nuevos: " + when {
                    !input.notificationsEnabled -> "desactivados en Ajustes"
                    !input.notificationsPermitted -> "sin permiso de Android"
                    else -> "activados"
                },
            )
            if (input.events.isEmpty()) appendLine("Sin publicaciones detectadas recientes.")
            input.events.forEach { e ->
                appendLine(
                    "Cap. ${e.chapterKey}: ${stateLabel(e.state)} · detectado ${time(e.detectedAt, zone)} (${viaLabel(e.via)})" +
                        (e.deliveredAt?.let { " · avisado ${time(it, zone)}" } ?: "") +
                        (e.foundIn?.let { " · encontrado en $it" } ?: "") +
                        (e.note?.let { " · $it" } ?: ""),
                )
            }
            appendLine()
            appendLine("Descarga automática: " + if (w.autoDownload) "activada (independiente del Calendario y de los avisos)" else "desactivada")
            append("Zona horaria: ${zone.id}")
        }
    }

    fun stateLabel(state: String): String = when (state) {
        PublicationLog.PENDING -> "pendiente de avisar"
        PublicationLog.DELIVERED -> "avisado"
        PublicationLog.SEEN -> "visto"
        PublicationLog.SKIPPED -> "no avisado"
        else -> state
    }

    fun viaLabel(via: String): String = when (via) {
        PublicationLog.VIA_PERIODIC -> "revisión automática"
        PublicationLog.VIA_MANUAL -> "actualización manual"
        PublicationLog.VIA_DETAIL -> "al abrir la ficha"
        else -> via
    }

    /** Para mostrar una fecha sin hora (p. ej. la de referencia). */
    fun date(day: LocalDate): String = dateOnly.format(day)
}

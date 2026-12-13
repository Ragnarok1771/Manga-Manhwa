package com.mangamanhwa.app.data.calendar

import com.mangamanhwa.app.data.Chapter
import com.mangamanhwa.app.data.extensions.ExtIds
import com.mangamanhwa.app.data.ReadingStatus
import com.mangamanhwa.app.data.UpdatePattern
import com.mangamanhwa.app.data.UpdateSchedule
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.data.works.ChapterClassifier
import com.mangamanhwa.app.data.works.Coverage
import com.mangamanhwa.app.data.works.NarrativeKey
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Cómo sale una obra en el Calendario (todo lo que hace falta para mostrarla y explicarla). */
data class TrackedWork(
    val entry: LibraryEntity,
    val personal: ReadingStatus,
    val pub: PubStatus,
    val pubOrigin: Origin,
    val pubCheckedAt: Long?,
    val translation: TranslationState,
    val translationDetail: String?,
    val inclusion: Inclusion,
    val frequency: Frequency,
    val days: Set<DayOfWeek>,
    val confidence: Confidence,
    val scheduleOrigin: Origin,
    val manualSchedule: Boolean,
    val scheduleReason: String,
    /** Próxima fecha prevista (hoy incluido); null = sin fecha. */
    val next: LocalDate?,
    val lastRelease: Instant?,
    val altSource: String?,
    val altChapter: Double?,
    val autoDownload: Boolean,
    /** Ya se ha revisado alguna vez (si no, aún no hay nada que decir de su ritmo). */
    val checked: Boolean = true,
) {
    val workId: String get() = entry.mangaId

    /** Confirmada: puesta a mano o con confianza alta. Si no, estimada. */
    val confirmed: Boolean get() = manualSchedule || confidence == Confidence.HIGH

    /** Tiene una fecha que mostrar en los días del Calendario. */
    val scheduled: Boolean get() = next != null

    companion object {
        /** Lo que dice el Calendario de una obra, sin tocar la base de datos (para las pruebas). */
        fun build(
            entry: LibraryEntity,
            tracking: WorkTrackingEntity?,
            malStatus: String?,
            malCheckedAt: Long?,
            autoDownload: Boolean,
            prefs: TrackingPrefs,
            today: LocalDate,
        ): TrackedWork {
            val personal = ReadingStatus.from(entry.status)
            val (pub, origin) = PubStatusResolver.resolve(tracking?.manualStatus, malStatus, tracking?.sourceStatus, Origin.from(tracking?.sourceOrigin))
            val checkedAt = when (origin) {
                Origin.MANUAL -> tracking?.manualStatusAt
                Origin.MAL -> malCheckedAt
                Origin.NONE -> null
                else -> tracking?.sourceStatusAt
            }
            val translation = TranslationState.from(tracking?.translation).takeIf { pub.ended } ?: TranslationState.UNKNOWN
            val inclusion = TrackingPolicy.decide(personal, prefs, pub, translation, autoDownload)
            val manual = tracking?.scheduleManual == true
            val frequency = if (manual) Frequency.from(tracking?.manualFrequency) else Frequency.from(tracking?.frequency)
            val days = DayBits.days(if (manual) tracking?.manualDays ?: 0 else tracking?.days ?: 0)
            val confidence = if (manual) Confidence.HIGH else Confidence.from(tracking?.confidence)
            val lastRelease = tracking?.lastRelease?.let(Instant::ofEpochMilli)
            val reference = if (manual) {
                tracking?.manualReference?.let(LocalDate::ofEpochDay)
            } else {
                lastRelease?.atZone(ZoneId.systemDefault())?.toLocalDate()
            }
            val gap = when (frequency) {
                Frequency.MONTHLY -> if (manual) null else 30L
                else -> null
            }
            // En hiatus, sin seguir o terminada sin traducción pendiente: sin próxima fecha (no se inventa).
            val next = if (pub.paused || !inclusion.included || (pub.ended && translation != TranslationState.PENDING)) {
                null
            } else {
                PublicationPattern.nextDate(frequency, days, reference, gap, today)
            }
            val reason = when {
                manual -> "Programación puesta a mano (no prueba que haya salido nada)."
                else -> tracking?.scheduleReason ?: "Aún no se ha revisado."
            }
            return TrackedWork(
                entry = entry,
                personal = personal,
                pub = pub,
                pubOrigin = origin,
                pubCheckedAt = checkedAt,
                translation = translation,
                translationDetail = tracking?.translationDetail,
                inclusion = inclusion,
                frequency = frequency,
                days = days,
                confidence = confidence,
                scheduleOrigin = if (manual) Origin.MANUAL else Origin.from(tracking?.scheduleOrigin),
                manualSchedule = manual,
                scheduleReason = reason,
                next = next,
                lastRelease = lastRelease,
                altSource = tracking?.altSource,
                altChapter = tracking?.altChapter,
                autoDownload = autoDownload,
                checked = manual || tracking?.computedAt != null || entry.lastCheckedAt > 0,
            )
        }
    }
}

/**
 * Seguimiento de las publicaciones de las obras (M1.1): guarda el historial de publicaciones, calcula
 * el ritmo y la traducción en cada revisión, y dice qué obras sigue el Calendario y cuándo toca
 * comprobarlas. No hace peticiones propias: usa lo que ya trae cada revisión.
 */
class PublicationTracker(
    private val db: AppDatabase,
    private val prefs: suspend () -> TrackingPrefs,
) {
    private val dao get() = db.trackingDao()

    /** Qué obras tienen descarga automática (para no dejar de comprobarlas aunque no se sigan). */
    @Volatile var autoDownloadWorks: suspend () -> Set<String> = {
        runCatching { db.autoDownloadDao().all().mapTo(HashSet()) { it.workId } }.getOrDefault(emptySet())
    }

    suspend fun get(workId: String): WorkTrackingEntity? = dao.get(workId)

    fun observe(workId: String) = dao.observe(workId)

    fun observeAll() = dao.observeAll()

    /**
     * Apunta las publicaciones de [chapters] (lista de la fuente activa) que aún no estaban. [baseline]:
     * primera revisión de la obra (lo que ya había no dice nada del ritmo si no tiene fecha).
     */
    suspend fun recordReleases(workId: String, chapters: List<Chapter>, baseline: Boolean, previousLatest: Double?, now: Long = System.currentTimeMillis()) {
        val keys = NarrativeKey.keys(chapters)
        if (keys.isEmpty()) return
        val byKey = chapters.filter { it.id in keys }.groupBy { keys.getValue(it.id) }
        val ids = byKey.keys.map { "$workId|$it" }
        val known = ids.chunked(500).flatMap { dao.knownReleases(it) }.toHashSet()
        val fresh = byKey.mapNotNull { (key, list) ->
            val id = "$workId|$key"
            if (id in known) return@mapNotNull null
            val number = NarrativeKey.number(key) ?: list.first().numberValue
            ReleaseEntity(
                id = id,
                workId = workId,
                chapterKey = key,
                chapterNumber = number,
                publishedAt = list.mapNotNull { UpdateSchedule.parseInstant(it.publishedAt)?.toEpochMilli() }.minOrNull(),
                detectedAt = now,
                // Ya estaban al empezar, o es un capítulo antiguo que llegó tarde: su detección no marca el ritmo.
                bulk = baseline || (number != null && previousLatest != null && number <= previousLatest),
            )
        }
        if (fresh.isNotEmpty()) dao.upsertReleases(fresh)
    }

    /**
     * Recalcula el ritmo, la traducción y lo que dice la fuente tras revisar [workId] con [chapters]
     * (null = solo con el historial guardado, p. ej. al cambiar de zona horaria). Devuelve el ritmo.
     */
    suspend fun refresh(
        workId: String,
        chapters: List<Chapter>?,
        malChapters: Int?,
        pub: PubStatus,
        now: Instant = Instant.now(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): PatternResult {
        val pattern = PublicationPattern.estimate(PublicationPattern.observations(dao.releases(workId)), now, zone)
        val current = dao.get(workId) ?: WorkTrackingEntity(workId)
        val (translation, detail) = if (chapters != null) {
            TranslationCheck.of(pub, Coverage.of(chapters), malChapters)
        } else {
            TranslationState.from(current.translation) to current.translationDetail
        }
        dao.upsert(
            listOf(
                current.copy(
                    frequency = pattern.frequency.name,
                    days = DayBits.of(pattern.days),
                    confidence = pattern.confidence.name,
                    scheduleOrigin = pattern.origin.name,
                    samples = pattern.samples,
                    scheduleReason = pattern.reason,
                    lastRelease = pattern.lastRelease?.toEpochMilli(),
                    computedAt = now.toEpochMilli(),
                    zone = zone.id,
                    translation = translation.name,
                    translationDetail = detail,
                ),
            ),
        )
        return pattern
    }

    /** Lo que dice la ficha de la fuente activa (MangaDex o la extensión) sobre la publicación. */
    suspend fun recordSourceStatus(workId: String, ref: String, status: String?, now: Long = System.currentTimeMillis()) {
        if (PubStatus.fromSource(status) == null) return
        val current = dao.get(workId) ?: WorkTrackingEntity(workId)
        val origin = if (ExtIds.isExt(ref)) Origin.SOURCE else Origin.MANGADEX
        dao.upsert(listOf(current.copy(sourceStatus = status, sourceOrigin = origin.name, sourceStatusAt = now)))
    }

    suspend fun setManualStatus(workId: String, status: PubStatus?, now: Long = System.currentTimeMillis()) {
        val current = dao.get(workId) ?: WorkTrackingEntity(workId)
        dao.upsert(listOf(current.copy(manualStatus = status?.name, manualStatusAt = status?.let { now })))
    }

    /** Programación a mano (null = volver a la detección automática). */
    suspend fun setManualSchedule(workId: String, frequency: Frequency?, days: Set<DayOfWeek> = emptySet(), reference: LocalDate? = null) {
        val current = dao.get(workId) ?: WorkTrackingEntity(workId)
        dao.upsert(
            listOf(
                if (frequency == null) {
                    current.copy(scheduleManual = false, manualFrequency = null, manualDays = 0, manualReference = null)
                } else {
                    current.copy(scheduleManual = true, manualFrequency = frequency.name, manualDays = DayBits.of(days), manualReference = reference?.toEpochDay())
                },
            ),
        )
    }

    /** Lo encontrado en otra fuente vinculada (o nada: se borra). */
    suspend fun recordAlternative(workId: String, source: String?, chapter: Double?, now: Long = System.currentTimeMillis()) {
        val current = dao.get(workId) ?: WorkTrackingEntity(workId)
        dao.upsert(listOf(current.copy(altSource = source, altChapter = chapter, altCheckedAt = now)))
    }

    /** Estado de MyAnimeList (solo con la identidad confirmada: la referencia «mal:» de la obra). */
    suspend fun malMeta(workId: String): com.mangamanhwa.app.data.mal.MalMetaEntity? {
        val malId = db.workDao().refsOf(workId).firstOrNull { it.provider == com.mangamanhwa.app.data.works.Providers.MAL }
            ?.ref?.let(com.mangamanhwa.app.data.MalIds::parse) ?: return null
        return runCatching { db.malMetaDao().get(malId) }.getOrNull()
    }

    suspend fun pubStatus(workId: String): PubStatus {
        val t = dao.get(workId)
        return PubStatusResolver.resolve(t?.manualStatus, malMeta(workId)?.status, t?.sourceStatus, Origin.from(t?.sourceOrigin)).first
    }

    /** Todas las obras de la biblioteca tal como las ve el Calendario. */
    suspend fun tracked(library: List<LibraryEntity>, today: LocalDate): List<TrackedWork> {
        val prefs = prefs()
        val tracking = dao.all().associateBy { it.workId }
        val auto = autoDownloadWorks()
        return library.map { entry ->
            val meta = malMeta(entry.mangaId)
            TrackedWork.build(entry, tracking[entry.mangaId], meta?.status, meta?.fetchedAt, entry.mangaId in auto, prefs, today)
        }
    }

    /** Las obras a las que les toca la revisión periódica ahora (agrupadas en la misma tarea de siempre). */
    suspend fun duePeriodic(library: List<LibraryEntity>, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): List<LibraryEntity> {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val prefs = prefs()
        return tracked(library, today).filter { w ->
            val expectedToday = w.next == today
            TrackingPolicy.due(w.entry.lastCheckedAt, TrackingPolicy.intervalHours(w.inclusion.level, expectedToday, prefs), now)
        }.map { it.entry }
    }

    /** Cuándo toca la siguiente comprobación periódica de una obra (para el diagnóstico); null = nunca. */
    fun nextCheck(work: TrackedWork, today: LocalDate, prefs: TrackingPrefs): Long? {
        val hours = TrackingPolicy.intervalHours(work.inclusion.level, work.next == today, prefs) ?: return null
        return if (work.entry.lastCheckedAt <= 0) System.currentTimeMillis() else work.entry.lastCheckedAt + hours * 3_600_000L
    }

    /** La zona horaria cambió desde el último cálculo: se rehacen los días con el historial (sin peticiones). */
    suspend fun recomputeIfZoneChanged(zone: ZoneId = ZoneId.systemDefault()): Int {
        val stale = dao.all().filter { it.zone != null && it.zone != zone.id }
        stale.forEach { t -> refresh(t.workId, null, null, pubStatus(t.workId), zone = zone) }
        return stale.size
    }

    /** Ritmo antiguo de la biblioteca (Inicio y la ficha lo siguen usando): coherente con el nuevo. */
    fun legacy(pattern: PatternResult, now: Instant): Pair<Int?, String> {
        val stale = pattern.lastRelease?.let { java.time.Duration.between(it, now).toDays() > 45 } ?: true
        val legacyPattern = when {
            stale && pattern.frequency != Frequency.UNKNOWN -> UpdatePattern.INACTIVE
            pattern.lastRelease == null -> UpdatePattern.INACTIVE
            pattern.frequency == Frequency.WEEKLY -> UpdatePattern.WEEKLY
            pattern.frequency == Frequency.BIWEEKLY -> UpdatePattern.BIWEEKLY
            else -> UpdatePattern.IRREGULAR
        }
        val day = pattern.days.singleOrNull()?.value?.takeIf { legacyPattern == UpdatePattern.WEEKLY || legacyPattern == UpdatePattern.BIWEEKLY }
        return day to legacyPattern.name
    }

    /** La publicación más reciente registrada de la obra (la de capítulo más alto). */
    suspend fun latestRelease(workId: String): ReleaseEntity? =
        dao.releases(workId).maxWithOrNull(compareBy<ReleaseEntity>({ it.chapterNumber ?: -1.0 }, { it.detectedAt }))

    suspend fun prune(now: Long = System.currentTimeMillis()) = dao.pruneReleases(now - 400L * 24 * 3_600_000)

    // ---- Copias de seguridad ----

    /** Solo lo que no se puede recalcular: correcciones y programaciones del usuario, y el historial. */
    suspend fun exportManual(): List<WorkTrackingEntity> = dao.all().filter { it.manualStatus != null || it.scheduleManual }
        .map { WorkTrackingEntity(it.workId, manualStatus = it.manualStatus, manualStatusAt = it.manualStatusAt, scheduleManual = it.scheduleManual, manualFrequency = it.manualFrequency, manualDays = it.manualDays, manualReference = it.manualReference) }

    suspend fun exportReleases(): List<ReleaseEntity> = dao.allReleases()

    /** Restaura sin pisar lo del móvil: las correcciones que falten y el historial que falte. */
    suspend fun restore(manual: List<WorkTrackingEntity>, releases: List<ReleaseEntity>, ids: Map<String, String>): Int {
        var restored = 0
        manual.forEach { m ->
            val workId = ids[m.workId] ?: m.workId
            val current = dao.get(workId) ?: WorkTrackingEntity(workId)
            val merged = current.copy(
                manualStatus = current.manualStatus ?: m.manualStatus,
                manualStatusAt = current.manualStatusAt ?: m.manualStatusAt,
                scheduleManual = current.scheduleManual || m.scheduleManual,
                manualFrequency = if (current.scheduleManual) current.manualFrequency else m.manualFrequency,
                manualDays = if (current.scheduleManual) current.manualDays else m.manualDays,
                manualReference = if (current.scheduleManual) current.manualReference else m.manualReference,
            )
            if (merged != current) {
                dao.upsert(listOf(merged))
                restored++
            }
        }
        val mapped = releases.map { r ->
            val workId = ids[r.workId] ?: r.workId
            r.copy(id = "$workId|${r.chapterKey}", workId = workId)
        }
        val known = mapped.map { it.id }.chunked(500).flatMap { dao.knownReleases(it) }.toHashSet()
        dao.upsertReleases(mapped.filter { it.id !in known })
        return restored
    }

    companion object {
        /** Capítulos de la historia más altos de una lista (para comparar fuentes). */
        fun latestNarrative(chapters: List<Chapter>): Double? = ChapterClassifier.narrativeNumbers(chapters).maxOrNull()
    }
}

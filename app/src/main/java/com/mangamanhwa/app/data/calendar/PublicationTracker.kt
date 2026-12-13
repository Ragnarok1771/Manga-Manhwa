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
    /** Clase de programación (manual, habitual, estimada, provisional...). */
    val kind: ScheduleKind = ScheduleKind.UNKNOWN,
    /** Si hubo desacuerdo entre catálogos sobre el estado, qué dijo cada uno. */
    val pubNote: String? = null,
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
            catalogs: List<StatusClaim> = emptyList(),
        ): TrackedWork {
            val personal = ReadingStatus.from(entry.status)
            val malClaim = PubStatus.fromMal(malStatus)?.let { StatusClaim(Origin.MAL, it, Confidence.HIGH, checkedAt = malCheckedAt) }
            val resolution = PubStatusResolver.resolveAll(
                tracking?.manualStatus, listOfNotNull(malClaim) + catalogs, tracking?.sourceStatus, Origin.from(tracking?.sourceOrigin),
            )
            val pub = resolution.status
            val origin = resolution.origin
            val checkedAt = when (origin) {
                Origin.MANUAL -> tracking?.manualStatusAt
                Origin.MAL -> malCheckedAt
                Origin.MANGAUPDATES, Origin.ANILIST -> catalogs.firstOrNull { it.origin == origin }?.checkedAt
                Origin.NONE, Origin.CATALOGS -> null
                else -> tracking?.sourceStatusAt
            }
            val translation = TranslationState.from(tracking?.translation).takeIf { pub.ended } ?: TranslationState.UNKNOWN
            val inclusion = TrackingPolicy.decide(personal, prefs, pub, translation, autoDownload)
            val manual = tracking?.scheduleManual == true
            val computed = Frequency.from(tracking?.frequency)
            // Sin datos nuevos suficientes, el día que calculó la versión anterior sirve de estimación provisional.
            val previous = Frequency.from(tracking?.prevFrequency).takeIf { it == Frequency.WEEKLY || it == Frequency.BIWEEKLY }
            val usePrevious = !manual && previous != null && (tracking?.prevDays ?: 0) != 0 &&
                PreviousSchedule.stillValid(tracking?.prevAt, today) &&
                (computed == Frequency.UNKNOWN || (computed == Frequency.IRREGULAR && (tracking?.samples ?: 0) < PreviousSchedule.ENOUGH_SAMPLES))
            val frequency = when {
                manual -> Frequency.from(tracking?.manualFrequency)
                usePrevious -> previous!!
                else -> computed
            }
            val days = DayBits.days(
                when {
                    manual -> tracking?.manualDays ?: 0
                    usePrevious -> tracking?.prevDays ?: 0
                    else -> tracking?.days ?: 0
                },
            )
            val confidence = when {
                manual -> Confidence.HIGH
                usePrevious -> Confidence.LOW
                else -> Confidence.from(tracking?.confidence)
            }
            val lastRelease = tracking?.lastRelease?.let(Instant::ofEpochMilli)
            val reference = when {
                manual -> tracking?.manualReference?.let(LocalDate::ofEpochDay)
                usePrevious -> tracking?.prevAt?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate() }
                else -> lastRelease?.atZone(ZoneId.systemDefault())?.toLocalDate()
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
                usePrevious -> "Día que calculó la versión anterior de Shiori (${tracking?.prevSource ?: "base de datos"}); provisional hasta tener publicaciones nuevas."
                else -> tracking?.scheduleReason ?: "Aún no se ha revisado."
            }
            val kind = when {
                manual -> ScheduleKind.MANUAL
                usePrevious -> ScheduleKind.PROVISIONAL
                frequency.hasDays || frequency == Frequency.MONTHLY -> when (confidence) {
                    Confidence.HIGH -> ScheduleKind.PATTERN
                    Confidence.MEDIUM -> ScheduleKind.ESTIMATED
                    else -> ScheduleKind.PROVISIONAL
                }
                frequency == Frequency.IRREGULAR -> ScheduleKind.IRREGULAR
                else -> ScheduleKind.UNKNOWN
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
                scheduleOrigin = when {
                    manual -> Origin.MANUAL
                    usePrevious -> Origin.PREVIOUS
                    else -> Origin.from(tracking?.scheduleOrigin)
                },
                manualSchedule = manual,
                scheduleReason = reason,
                next = next,
                lastRelease = lastRelease,
                altSource = tracking?.altSource,
                altChapter = tracking?.altChapter,
                autoDownload = autoDownload,
                // Revisada con el seguimiento nuevo (lo revisado antes de actualizar no cuenta: no tiene historial).
                checked = manual || usePrevious || tracking?.computedAt != null,
                kind = kind,
                pubNote = resolution.note,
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

    /** Lo guardado de los catálogos públicos de una obra (MangaUpdates...). */
    fun observeCatalogs(workId: String) = db.externalMetaDao().observe(workId)

    /** Cualquier cambio del seguimiento o de los catálogos guardados (el Calendario se rehace). */
    fun observeChanges(): kotlinx.coroutines.flow.Flow<Any> =
        kotlinx.coroutines.flow.combine(dao.observeAll(), db.externalMetaDao().observeAll()) { a, b -> a to b }

    /**
     * Apunta las publicaciones de [chapters] (lista de la fuente activa) que aún no estaban. [baseline]:
     * primera revisión de la obra (lo que ya había no dice nada del ritmo si no tiene fecha).
     */
    suspend fun recordReleases(
        workId: String,
        chapters: List<Chapter>,
        baseline: Boolean,
        previousLatest: Double?,
        now: Long = System.currentTimeMillis(),
        kind: DateKind = DateKind.AVAILABLE_ES,
    ) {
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
                dateKind = kind.name,
            )
        }.map { r -> if (r.publishedAt == null) r.copy(dateKind = null) else r }
        if (fresh.isNotEmpty()) dao.upsertReleases(fresh)
    }

    /**
     * Importación del historial (cierre de M1.1 §3): pone la fecha de otra fuente vinculada en español a
     * los capítulos ya apuntados que no la tienen (la fuente activa no la da). Solo capítulos de la
     * historia, en español; no crea capítulos nuevos, ni avisos, ni descargas. Devuelve cuántas fechas puso.
     */
    suspend fun fillDates(workId: String, chapters: List<Chapter>, source: String): Int {
        val spanish = chapters.filter { it.language.lowercase().startsWith("es") }
        val keys = NarrativeKey.keys(spanish)
        if (keys.isEmpty()) return 0
        val dates = spanish.filter { it.id in keys }.groupBy { keys.getValue(it.id) }
            .mapValues { (_, list) -> list.mapNotNull { UpdateSchedule.parseInstant(it.publishedAt)?.toEpochMilli() }.minOrNull() }
        val missing = dao.releases(workId).filter { it.publishedAt == null }
        val filled = missing.mapNotNull { r ->
            dates[r.chapterKey]?.let { at -> r.copy(publishedAt = at, dateKind = DateKind.ALT_AVAILABLE_ES.name, dateSource = source) }
        }
        if (filled.isNotEmpty()) dao.upsertReleases(filled)
        return filled.size
    }

    /** Fechas reales (de la fuente o de otra en español) de los últimos [days] días que sirven para el ritmo. */
    suspend fun datedReleases(workId: String, now: Long = System.currentTimeMillis(), days: Long = 180): Int {
        val history = dao.releases(workId)
        val retro = PublicationPattern.retroactive(history)
        return history.count { it.publishedAt != null && it.id !in retro && now - it.publishedAt <= days * 86_400_000L }
    }

    suspend fun markHistoryImported(workId: String, note: String, now: Long = System.currentTimeMillis()) {
        val current = dao.get(workId) ?: WorkTrackingEntity(workId)
        dao.upsert(listOf(current.copy(historyImportedAt = now, historyNote = note)))
    }

    /**
     * Guarda el día de la versión anterior de las obras que aún no lo tienen (no se pisa nada: ni lo que ya
     * hubiera ni lo puesto a mano). Devuelve cuántas obras lo recuperaron.
     */
    suspend fun recordPrevious(candidates: List<PreviousSchedule.Candidate>): Int {
        var n = 0
        candidates.groupBy { it.workId }.forEach { (workId, list) ->
            val c = list.first()
            val current = dao.get(workId) ?: WorkTrackingEntity(workId)
            if (current.prevFrequency != null) return@forEach
            dao.upsert(listOf(current.copy(prevFrequency = c.frequency.name, prevDays = DayBits.of(setOf(c.day)), prevAt = c.at ?: System.currentTimeMillis(), prevSource = c.source)))
            n++
        }
        return n
    }

    /** Si hay obras sin historial importado (tras actualizar Shiori): hace falta recuperar lo anterior. */
    suspend fun needsRecovery(library: List<LibraryEntity>): Boolean {
        val tracking = dao.all().associateBy { it.workId }
        return library.any { tracking[it.mangaId]?.historyImportedAt == null }
    }

    /** Si la obra aún no se ha calculado con el seguimiento nuevo (su día en la biblioteca sigue siendo el de antes). */
    suspend fun notRecomputed(workId: String): Boolean = dao.get(workId)?.computedAt == null

    /**
     * Obras que necesitan una revisión prioritaria (tras actualizar Shiori, o al pasar a seguirse): las que
     * se comprueban (seguidas o con descarga automática) y aún no tienen su historial importado.
     */
    suspend fun needsPriority(library: List<LibraryEntity>, today: LocalDate = LocalDate.now()): List<LibraryEntity> =
        tracked(library.filter { it.sourceId != null }, today)
            .filter { it.inclusion.level != CheckLevel.NONE }
            .filter { dao.get(it.workId)?.historyImportedAt == null }
            .map { it.entry }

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
        val mal = PubStatus.fromMal(malMeta(workId)?.status)?.let { StatusClaim(Origin.MAL, it, Confidence.HIGH) }
        val catalogs = runCatching { db.externalMetaDao().of(workId) }.getOrDefault(emptyList()).mapNotNull { it.claim() }
        return PubStatusResolver.resolveAll(t?.manualStatus, listOfNotNull(mal) + catalogs, t?.sourceStatus, Origin.from(t?.sourceOrigin)).status
    }

    /**
     * Capítulos de la obra original: de MyAnimeList; si no lo da, de otro catálogo con la identidad
     * confirmada que la dé por terminada (para saber si la traducción está completa).
     */
    suspend fun originalChapters(workId: String): Int? =
        malMeta(workId)?.numChapters?.takeIf { it > 0 }
            ?: runCatching { db.externalMetaDao().of(workId) }.getOrDefault(emptyList())
                .filter { it.identity == Confidence.HIGH.name || it.identity == Confidence.MEDIUM.name }
                .firstNotNullOfOrNull { it.totalChapters?.takeIf { n -> n > 0 } }

    /** Todas las obras de la biblioteca tal como las ve el Calendario. */
    suspend fun tracked(library: List<LibraryEntity>, today: LocalDate): List<TrackedWork> {
        val prefs = prefs()
        val tracking = dao.all().associateBy { it.workId }
        val auto = autoDownloadWorks()
        val catalogs = runCatching { db.externalMetaDao().all() }.getOrDefault(emptyList()).groupBy { it.workId }
        return library.map { entry ->
            val meta = malMeta(entry.mangaId)
            TrackedWork.build(
                entry, tracking[entry.mangaId], meta?.status, meta?.fetchedAt, entry.mangaId in auto, prefs, today,
                catalogs[entry.mangaId].orEmpty().mapNotNull { it.claim() },
            )
        }
    }

    /** Las obras a las que les toca la revisión periódica ahora (agrupadas en la misma tarea de siempre). */
    suspend fun duePeriodic(library: List<LibraryEntity>, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): List<LibraryEntity> {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val prefs = prefs()
        val rows = dao.all().associateBy { it.workId }
        return tracked(library, today).filter { w ->
            val expectedToday = w.next == today
            val hours = TrackingPolicy.intervalHours(w.inclusion.level, expectedToday, prefs)
            // Sin historial importado (recién actualizado Shiori): toca ya, aunque se revisara antes de actualizar.
            // (Como mucho una vez por hora: si su fuente falla, no se insiste más.)
            (hours != null && rows[w.workId]?.historyImportedAt == null && TrackingPolicy.due(w.entry.lastCheckedAt, 1, now)) ||
                TrackingPolicy.due(w.entry.lastCheckedAt, hours, now)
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

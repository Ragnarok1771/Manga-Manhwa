package com.mangamanhwa.app.data.calendar

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import com.mangamanhwa.app.data.ReadingStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/*
 * M1.1 (Anexo II): calendario, publicaciones y avisos. Se separan tres cosas que antes se mezclaban:
 * la publicación original ([PubStatus]), la lectura personal ([ReadingStatus]) y la disponibilidad de
 * la traducción ([TranslationState]).
 */

/** Estado de la publicación original de la obra. */
/**
 * Estado de publicación original de la obra (no el de lectura del usuario ni el de la traducción). M4 §10:
 * los nombres son los mismos en la ficha, el Calendario, los filtros y las etiquetas de la Biblioteca;
 * [short] es el de la etiqueta de la tarjeta (con 4 columnas no cabe más).
 */
enum class PubStatus(val label: String, val short: String) {
    ONGOING("En emisión", "En emisión"),
    FINISHED("Finalizada", "Finalizada"),
    HIATUS("En pausa", "En pausa"),
    SEASON_BREAK("Entre temporadas", "Entre temporadas"),
    CANCELLED("Cancelada", "Cancelada"),
    UPCOMING("Próximamente", "Próximamente"),
    /** Los catálogos se contradicen (p. ej. uno la da por terminada y otro en publicación) y no se sabe cuál acierta. */
    DISPUTED("Pendiente de confirmar", "Sin confirmar"),
    UNKNOWN("Desconocido", "Desconocido");

    /** Terminó de publicarse (ya no saldrá nada más salvo que se anuncie). */
    val ended: Boolean get() = this == FINISHED || this == CANCELLED

    /** Parada por un tiempo: se comprueba menos. */
    val paused: Boolean get() = this == HIATUS || this == SEASON_BREAK

    companion object {
        fun from(name: String?): PubStatus? = entries.firstOrNull { it.name == name }

        /** De MyAnimeList (finished, currently_publishing, on_hiatus, discontinued, not_yet_published). */
        fun fromMal(status: String?): PubStatus? = when (status) {
            "finished" -> FINISHED
            "currently_publishing" -> ONGOING
            "on_hiatus" -> HIATUS
            "discontinued" -> CANCELLED
            "not_yet_published" -> UPCOMING
            else -> null
        }

        /** De MangaDex o de una extensión (ongoing, completed, hiatus, cancelled). */
        fun fromSource(status: String?): PubStatus? = when (status?.lowercase()) {
            "ongoing" -> ONGOING
            "completed" -> FINISHED
            "hiatus" -> HIATUS
            "cancelled" -> CANCELLED
            else -> null
        }

        /**
         * De MangaUpdates: el estado va entre paréntesis al final de la primera línea del texto
         * («Prologue + 317 Chapters (Ongoing)», «179 Chapters (Complete)»...). Su campo «completed» dice
         * si la traducción inglesa está completa, no la publicación: no se usa.
         */
        fun fromMangaUpdates(text: String?): PubStatus? {
            val first = text?.lineSequence()?.firstOrNull { it.isNotBlank() } ?: return null
            val tag = Regex("""\(([^()]*)\)\s*$""").find(first.trim())?.groupValues?.get(1)?.trim()?.lowercase() ?: return null
            return when {
                tag.startsWith("ongoing") -> ONGOING
                tag.startsWith("complete") || tag == "finished" || tag == "end" || tag == "ended" -> FINISHED
                tag.startsWith("hiatus") || tag == "on hiatus" -> HIATUS
                tag.startsWith("cancel") || tag.startsWith("discontinued") || tag == "axed" || tag == "dropped" -> CANCELLED
                tag.contains("season") -> SEASON_BREAK
                else -> null
            }
        }

        /** Capítulos de la obra original según MangaUpdates (solo si la da por terminada): «179 Chapters (Complete)». */
        fun mangaUpdatesChapters(text: String?): Int? {
            val first = text?.lineSequence()?.firstOrNull { it.isNotBlank() } ?: return null
            if (fromMangaUpdates(first) != FINISHED) return null
            return Regex("""(\d+)\s+Chapters?""", RegexOption.IGNORE_CASE).findAll(first).mapNotNull { it.groupValues[1].toIntOrNull() }.maxOrNull()
        }
    }
}

/** De dónde sale un estado o una programación. */
enum class Origin(val label: String) {
    MANUAL("Corregido a mano"),
    MAL("MyAnimeList (identidad confirmada)"),
    MANGAUPDATES("MangaUpdates"),
    ANILIST("AniList"),
    /** Los catálogos no coinciden: se dice cada uno y se espera a confirmar. */
    CATALOGS("Catálogos en desacuerdo"),
    MANGADEX("MangaDex"),
    SOURCE("La fuente de lectura"),
    TRANSLATION_DATES("Fechas de los capítulos en español"),
    /** Fechas de otra fuente vinculada y compatible, en español (la activa no las da). */
    ALT_DATES("Fechas de otra fuente vinculada en español"),
    DETECTED("Fechas en que Shiori los detectó"),
    /** El día que calculó la versión anterior de Shiori (provisional hasta tener datos nuevos). */
    PREVIOUS("Calculado por la versión anterior de Shiori"),
    NONE("Sin datos");

    companion object {
        fun from(name: String?): Origin = entries.firstOrNull { it.name == name } ?: NONE
    }
}

/** Si la traducción (lo que se puede leer en español) cubre la obra. */
enum class TranslationState(val label: String) {
    COMPLETE("Traducción completa"),
    PENDING("Traducción pendiente"),
    UNKNOWN("No se sabe si la traducción está completa");

    companion object {
        fun from(name: String?): TranslationState = entries.firstOrNull { it.name == name } ?: UNKNOWN
    }
}

/** Ritmo de publicación. */
enum class Frequency(val label: String) {
    WEEKLY("Semanal"),
    BIWEEKLY("Quincenal"),
    MONTHLY("Mensual"),
    MULTI_WEEKLY("Varios días por semana"),
    IRREGULAR("Sin día fijo"),
    UNKNOWN("Sin datos suficientes");

    /** Tiene días concretos (cada semana o cada dos). */
    val hasDays: Boolean get() = this == WEEKLY || this == BIWEEKLY || this == MULTI_WEEKLY

    companion object {
        fun from(name: String?): Frequency = entries.firstOrNull { it.name == name } ?: UNKNOWN

        /** Las que se pueden elegir a mano. */
        val MANUAL = listOf(WEEKLY, BIWEEKLY, MONTHLY, IRREGULAR)
    }
}

enum class Confidence(val label: String) {
    HIGH("Alta"),
    MEDIUM("Media"),
    LOW("Baja"),
    NONE("Sin estimación");

    companion object {
        fun from(name: String?): Confidence = entries.firstOrNull { it.name == name } ?: NONE
    }
}

/** Días de la semana guardados como bits (lunes = 1, martes = 2, miércoles = 4...). */
object DayBits {
    fun of(days: Collection<DayOfWeek>): Int = days.fold(0) { acc, d -> acc or (1 shl (d.value - 1)) }
    fun days(bits: Int): Set<DayOfWeek> = DayOfWeek.entries.filterTo(LinkedHashSet()) { bits and (1 shl (it.value - 1)) != 0 }
}

/**
 * Seguimiento de una obra (una fila por obra de Shiori): lo averiguado (estado, ritmo, traducción) y
 * las correcciones del usuario, que mandan sobre lo estimado. Lo calculado se rehace en cada revisión;
 * lo manual ([manualStatus], [scheduleManual]...) solo lo cambia el usuario y va en las copias.
 */
@Serializable
@Entity(tableName = "work_tracking")
data class WorkTrackingEntity(
    @PrimaryKey val workId: String,
    /** Lo que dice la fuente de lectura (MangaDex o la extensión) y cuándo se vio. */
    val sourceStatus: String? = null,
    val sourceOrigin: String? = null,
    val sourceStatusAt: Long? = null,
    /** Estado corregido a mano (manda sobre todo lo demás). */
    val manualStatus: String? = null,
    val manualStatusAt: Long? = null,
    /** Programación manual: frecuencia, días (bits) y fecha de referencia (día de época). */
    @ColumnInfo(defaultValue = "0") val scheduleManual: Boolean = false,
    val manualFrequency: String? = null,
    @ColumnInfo(defaultValue = "0") val manualDays: Int = 0,
    val manualReference: Long? = null,
    /** Lo estimado con el historial (ver [PublicationPattern]). */
    val frequency: String? = null,
    @ColumnInfo(defaultValue = "0") val days: Int = 0,
    val confidence: String? = null,
    val scheduleOrigin: String? = null,
    @ColumnInfo(defaultValue = "0") val samples: Int = 0,
    val scheduleReason: String? = null,
    val lastRelease: Long? = null,
    val computedAt: Long? = null,
    /** Zona horaria con la que se calcularon los días (si cambia, se recalcula). */
    val zone: String? = null,
    /** Si la traducción está completa y por qué. */
    val translation: String? = null,
    val translationDetail: String? = null,
    /** Lo encontrado en otra fuente vinculada (no se cambia de fuente: solo se dice). */
    val altSource: String? = null,
    val altChapter: Double? = null,
    @ColumnInfo(defaultValue = "0") val altCheckedAt: Long = 0,
    /**
     * El día que tenía calculado la versión anterior (antes del historial de publicaciones): se usa como
     * estimación provisional mientras no haya datos nuevos suficientes. [prevSource] dice de dónde se
     * recuperó (la base de datos actual o la copia previa a la actualización) y [prevAt] cuándo salió el
     * último capítulo que se conocía entonces.
     */
    val prevFrequency: String? = null,
    @ColumnInfo(defaultValue = "0") val prevDays: Int = 0,
    val prevAt: Long? = null,
    val prevSource: String? = null,
    /** Cuándo se importaron las fechas de los capítulos ya publicados (null = aún no: revisión prioritaria). */
    val historyImportedAt: Long? = null,
    /** Cómo se importó el historial (cuántas fechas y de dónde), para el diagnóstico. */
    val historyNote: String? = null,
    /**
     * Revisión de la v1.0.89 (§3-§7): cuándo se volvieron a leer las fechas del historial con el modelo
     * nuevo (null = pendiente: revisión prioritaria); estado de la importación ([HistoryStatus]); intentos
     * fallidos y cuándo reintentar (una importación que falló no se da por hecha); última tanda de la
     * búsqueda ampliada de fechas.
     */
    val datesReviewedAt: Long? = null,
    val historyStatus: String? = null,
    @ColumnInfo(defaultValue = "0") val historyAttempts: Int = 0,
    val historyRetryAt: Long? = null,
    val extendedAt: Long? = null,
)

/** El día civil de la fecha si no tiene hora (o no tiene zona confirmada): no se convierte de zona. */
fun ReleaseEntity.civilDate(): LocalDate? =
    publishedDate?.takeIf { datePrecision == com.mangamanhwa.app.data.DatePrecision.DATE.name || datePrecision == com.mangamanhwa.app.data.DatePrecision.UNZONED.name }
        ?.let(LocalDate::ofEpochDay)

/** El día de la publicación en el calendario del teléfono (el mismo que la lista de capítulos). */
fun ReleaseEntity.localDate(zone: ZoneId): LocalDate? =
    civilDate() ?: publishedAt?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }

/** Cómo terminó la importación del historial de fechas de una obra. */
enum class HistoryStatus(val label: String) {
    /** Hay un ritmo fiable con las fechas encontradas. */
    PATTERN("Ritmo encontrado"),
    /** Se consultó todo lo previsto: hay fechas, pero no forman un ritmo fiable. */
    NO_PATTERN("Fechas sin ritmo fiable"),
    /** Se consultó todo lo previsto y ninguna fuente da fechas. */
    NO_DATES("Ninguna fuente da fechas"),
    /** Alguna consulta falló (sin conexión, error o tiempo agotado): se reintentará. */
    INCOMPLETE("Consulta incompleta: se reintentará"),
    ;

    companion object {
        fun from(name: String?): HistoryStatus? = entries.firstOrNull { it.name == name }
    }
}

/**
 * Lo consultado en cada fuente vinculada para buscar fechas (revisión de la v1.0.89 §6): cuándo, qué
 * salió ([DateSourceResult]) y cuántas fechas válidas dio. Sirve para decir qué fuentes se consultaron,
 * cuáles faltan y por qué no hay programación; no va en las copias (se puede volver a consultar).
 */
@Entity(tableName = "date_sources", primaryKeys = ["workId", "ref"])
data class DateSourceEntity(
    val workId: String,
    val ref: String,
    val name: String,
    val checkedAt: Long,
    val result: String,
    @ColumnInfo(defaultValue = "0") val dates: Int = 0,
    val note: String? = null,
)

enum class DateSourceResult(val label: String) {
    DATES("Con fechas"),
    NO_DATES("Sin fechas"),
    NOT_SPANISH("Sin capítulos en español"),
    ERROR("Error de consulta"),
    TIMEOUT("No respondió a tiempo"),
    ;

    val failed: Boolean get() = this == ERROR || this == TIMEOUT

    companion object {
        fun from(name: String?): DateSourceResult? = entries.firstOrNull { it.name == name }
    }
}

@Dao
interface DateSourceDao {
    @Query("SELECT * FROM date_sources WHERE workId = :workId ORDER BY checkedAt DESC")
    suspend fun of(workId: String): List<DateSourceEntity>

    @Query("SELECT * FROM date_sources WHERE workId = :workId ORDER BY checkedAt DESC")
    fun observe(workId: String): Flow<List<DateSourceEntity>>

    @Upsert
    suspend fun upsert(items: List<DateSourceEntity>)
}

/**
 * Cuándo salió cada capítulo de la historia de una obra (uno por capítulo: las partes, traducciones y
 * fuentes del mismo capítulo son uno). [publishedAt]: la fecha que da la fuente (null si no la da);
 * [detectedAt]: cuándo lo vio Shiori. [bulk]: estaba ya al empezar a seguirla o llegó de golpe con
 * otros antiguos (no dice nada del ritmo si no tiene fecha propia).
 */
@Serializable
@Entity(tableName = "release_history", indices = [Index("workId")])
data class ReleaseEntity(
    /** "workId|chapterKey". */
    @PrimaryKey val id: String,
    val workId: String,
    val chapterKey: String,
    val chapterNumber: Double?,
    val publishedAt: Long?,
    val detectedAt: Long,
    val bulk: Boolean,
    /** Qué fecha es [publishedAt] ([DateKind]); null en lo guardado antes de la v19 (fecha de la fuente). */
    val dateKind: String? = null,
    /** De qué fuente sale [publishedAt] si no es la activa (nombre legible). */
    val dateSource: String? = null,
    /**
     * Revisión de la v1.0.89 §3: la precisión de la fecha ([com.mangamanhwa.app.data.DatePrecision]; null =
     * guardada antes de la v20, sin saber si tenía hora) y, si es una fecha sin hora o sin zona, su día
     * civil (día de época), que se conserva en cualquier zona horaria.
     */
    val datePrecision: String? = null,
    val publishedDate: Long? = null,
)

/**
 * Qué significa cada fecha (no se mezclan). Para el ritmo solo cuentan las que dicen cuándo se pudo
 * leer el capítulo en español; la detección de Shiori, solo para lo detectado al salir.
 * Ni la fecha de creación de una entrada en un catálogo ni la de su última edición se usan nunca.
 */
enum class DateKind(val label: String) {
    /** MangaDex: «readableAt» (cuándo se pudo leer en español). */
    AVAILABLE_ES("Disponible en español (fecha de la fuente)"),
    /** Extensión: fecha de subida del capítulo a esa web (en su idioma, español). */
    UPLOADED_ES("Subido a la fuente en español"),
    /** Fecha de otra fuente vinculada en español (la activa no la da). */
    ALT_AVAILABLE_ES("Disponible en español en otra fuente vinculada"),
    /** Primera detección de Shiori (no es la fecha de publicación). */
    DETECTED("Primera detección de Shiori"),
    ;

    companion object {
        fun from(name: String?): DateKind? = entries.firstOrNull { it.name == name }
    }
}

@Dao
interface TrackingDao {
    @Query("SELECT * FROM work_tracking WHERE workId = :workId")
    suspend fun get(workId: String): WorkTrackingEntity?

    @Query("SELECT * FROM work_tracking WHERE workId = :workId")
    fun observe(workId: String): Flow<WorkTrackingEntity?>

    @Query("SELECT * FROM work_tracking")
    suspend fun all(): List<WorkTrackingEntity>

    @Query("SELECT * FROM work_tracking")
    fun observeAll(): Flow<List<WorkTrackingEntity>>

    @Upsert
    suspend fun upsert(items: List<WorkTrackingEntity>)

    @Query("SELECT * FROM release_history WHERE workId = :workId")
    suspend fun releases(workId: String): List<ReleaseEntity>

    @Query("SELECT * FROM release_history")
    suspend fun allReleases(): List<ReleaseEntity>

    @Query("SELECT id FROM release_history WHERE id IN (:ids)")
    suspend fun knownReleases(ids: List<String>): List<String>

    @Query("SELECT * FROM release_history WHERE id IN (:ids)")
    suspend fun releasesByIds(ids: List<String>): List<ReleaseEntity>

    /** Publicaciones con fecha o detectadas desde [since] (para los días pasados y de hoy del Calendario). */
    @Query("SELECT * FROM release_history WHERE COALESCE(publishedAt, detectedAt) >= :since")
    suspend fun releasesSince(since: Long): List<ReleaseEntity>

    @Upsert
    suspend fun upsertReleases(items: List<ReleaseEntity>)

    /** Se guardan los de los últimos 400 días (bastan para cualquier ritmo). */
    @Query("DELETE FROM release_history WHERE COALESCE(publishedAt, detectedAt) < :before")
    suspend fun pruneReleases(before: Long): Int
}

/**
 * Una publicación observada: cuándo y si la fecha es la de la fuente ([real]) o la de detección. [date]:
 * el día civil cuando la fecha no tiene hora (se usa tal cual, sin convertir de zona); [legacy]: fecha
 * guardada antes de la v20 que no se ha podido volver a leer (pesa menos y cede ante fechas verificadas).
 */
data class Observation(val at: Instant, val real: Boolean, val alt: Boolean = false, val date: LocalDate? = null, val legacy: Boolean = false)

data class PatternResult(
    val frequency: Frequency,
    val days: Set<DayOfWeek>,
    val confidence: Confidence,
    val origin: Origin,
    /** Días de publicación distintos que se usaron. */
    val samples: Int,
    /** Por qué no hay día (o en qué se basa). */
    val reason: String,
    val lastRelease: Instant?,
    /** Mediana de días entre publicaciones (para quincenal y mensual). */
    val gapDays: Long? = null,
)

/**
 * Ritmo de publicación calculado en el móvil (Anexo II §17), sin inventar fechas:
 * - una publicación por día (varias el mismo día cuentan como una); un día con 4 o más capítulos es
 *   una importación de golpe y no cuenta;
 * - semanal con 4 publicaciones o más; quincenal y mensual con 3 o más; varios días por semana con 6
 *   o más. Una sola publicación nunca fija un día;
 * - si solo se sabe cuándo lo detectó Shiori (la fuente no da fechas), la confianza baja;
 * - lo publicado cerca de la medianoche (2 horas) cuenta también para el día de al lado;
 * - si las 4 últimas cambian de día, manda el día nuevo.
 */
object PublicationPattern {
    private const val WINDOW_DAYS = 180L
    private const val MAX_DAYS = 16
    private const val BULK_PER_DAY = 4
    private const val NEAR_MIDNIGHT_MIN = 120L

    /**
     * Las publicaciones que sirven para el ritmo. Se descartan las subidas a destiempo (un capítulo
     * antiguo resubido o corregido después de otros posteriores: su fecha es más de un día posterior a
     * la de un capítulo de número mayor) y lo detectado de golpe sin fecha propia.
     */
    fun observations(history: List<ReleaseEntity>): List<Observation> {
        val retro = retroactive(history)
        return history.mapNotNull { r ->
            when {
                r.id in retro -> null
                r.publishedAt != null -> Observation(
                    Instant.ofEpochMilli(r.publishedAt),
                    real = true,
                    alt = r.dateKind == DateKind.ALT_AVAILABLE_ES.name,
                    date = r.civilDate(),
                    legacy = r.datePrecision == null,
                )
                !r.bulk -> Observation(Instant.ofEpochMilli(r.detectedAt), real = false)
                else -> null
            }
        }
    }

    /** Ids de los capítulos con fecha posterior (en más de un día) a la de alguno de número mayor. */
    fun retroactive(history: List<ReleaseEntity>): Set<String> {
        val dated = history.filter { it.publishedAt != null && it.chapterNumber != null }.sortedByDescending { it.chapterNumber }
        val out = HashSet<String>()
        var earliestHigher = Long.MAX_VALUE
        for (r in dated) {
            val at = r.publishedAt!!
            if (earliestHigher != Long.MAX_VALUE && at > earliestHigher + RETRO_SLACK_MS) out += r.id else earliestHigher = minOf(earliestHigher, at)
        }
        return out
    }

    private const val RETRO_SLACK_MS = 24L * 3_600_000

    fun estimate(observations: List<Observation>, now: Instant, zone: ZoneId): PatternResult {
        val usable = observations.filter { !it.at.isAfter(now.plus(Duration.ofHours(1))) && Duration.between(it.at, now).toDays() <= WINDOW_DAYS }
        if (usable.isEmpty()) {
            return PatternResult(Frequency.UNKNOWN, emptySet(), Confidence.NONE, Origin.NONE, 0, "No hay fechas de publicación recientes.", observations.maxOfOrNull { it.at })
        }
        // Por día: las importaciones de golpe (muchos capítulos el mismo día) no cuentan. Una fecha sin
        // hora es su día civil (sin convertir de zona).
        val byDate = usable.groupBy { it.date ?: it.at.atZone(zone).toLocalDate() }
        val bulkDays = byDate.filterValues { it.size >= BULK_PER_DAY }.keys
        val all = byDate.filterKeys { it !in bulkDays }
            .map { (date, list) ->
                Release(date, list.minBy { it.at }.at, list.all { it.real }, list.all { it.alt }, list.all { it.legacy }, list.all { it.date != null })
            }
            .sortedByDescending { it.date }
        // Fechas antiguas sin verificar (guardadas antes de la v20 y que la fuente ya no da): ceden ante tres
        // o más fechas verificadas, para que un patrón aprendido con fechas desplazadas se corrija solo.
        val verified = all.filter { !it.legacy }
        val releases = (if (verified.size >= 3) verified else all).take(MAX_DAYS)
        val legacyShare = releases.count { it.legacy }.toDouble() / releases.size.coerceAtLeast(1)
        val last = usable.maxOf { it.at }
        if (releases.isEmpty()) {
            return PatternResult(Frequency.UNKNOWN, emptySet(), Confidence.NONE, Origin.NONE, 0, "Los capítulos llegaron de golpe (importación): no indican un ritmo.", last)
        }
        val realShare = releases.count { it.real }.toDouble() / releases.size
        val altShare = releases.count { it.alt }.toDouble() / releases.size
        val origin = when {
            realShare >= 0.5 && altShare >= 0.5 -> Origin.ALT_DATES
            realShare >= 0.5 -> Origin.TRANSLATION_DATES
            else -> Origin.DETECTED
        }
        val n = releases.size
        if (n == 1) {
            return PatternResult(Frequency.UNKNOWN, emptySet(), Confidence.NONE, origin, 1, "Solo hay 1 publicación: no basta para fijar un día.", last)
        }
        val gaps = releases.zipWithNext { a, b -> ChronoUnit.DAYS.between(b.date, a.date) }
        val median = gaps.sorted()[gaps.size / 2]

        fun confidence(share: Double, min: Int): Confidence = when {
            origin == Origin.DETECTED -> Confidence.LOW
            // La mayoría son fechas antiguas sin verificar: provisional hasta tener fechas verificadas.
            legacyShare >= 0.5 -> Confidence.LOW
            n >= min + 2 && share >= 0.75 -> Confidence.HIGH
            else -> Confidence.MEDIUM
        }

        // Cambio de día: las 4 últimas, semanales y en el mismo día.
        if (n >= 4) {
            val recent = releases.take(4)
            val recentGaps = recent.zipWithNext { a, b -> ChronoUnit.DAYS.between(b.date, a.date) }
            val (day, share) = topDay(recent, zone)
            if (recentGaps.all { it in 5L..9L } && share >= 1.0) {
                val whole = topDay(releases, zone)
                if (whole.first != day) {
                    return PatternResult(
                        Frequency.WEEKLY, setOf(day), if (origin == Origin.DETECTED || legacyShare >= 0.5) Confidence.LOW else Confidence.MEDIUM, origin, n,
                        "Cambió de día: las 4 últimas salieron en ${dayName(day)}.", last, 7,
                    )
                }
            }
        }
        val (topDay, topShare) = topDay(releases, zone)
        return when {
            median in 5L..9L && n >= 4 && topShare >= 0.6 ->
                PatternResult(Frequency.WEEKLY, setOf(topDay), confidence(topShare, 4), origin, n, "$n publicaciones, la mayoría en ${dayName(topDay)}.", last, median)
            // Tres publicaciones coherentes (cada semana, el mismo día): estimación provisional, no confirmada.
            median in 5L..9L && n == 3 && gaps.all { it in 5L..9L } && topShare >= 0.99 ->
                PatternResult(Frequency.WEEKLY, setOf(topDay), Confidence.LOW, origin, n, "Estimación provisional: solo 3 publicaciones, las tres en ${dayName(topDay)}.", last, median)
            median in 5L..9L && n < 4 ->
                PatternResult(Frequency.IRREGULAR, emptySet(), Confidence.NONE, origin, n, "Solo $n publicaciones: hacen falta más para un ritmo semanal.", last, median)
            median in 12L..17L && n >= 3 && topShare >= 0.6 ->
                PatternResult(Frequency.BIWEEKLY, setOf(topDay), confidence(topShare, 3), origin, n, "$n publicaciones, cada dos semanas.", last, median)
            median in 25L..35L && n >= 3 ->
                PatternResult(Frequency.MONTHLY, emptySet(), confidence(1.0, 3), origin, n, "$n publicaciones, una al mes.", last, median)
            median <= 4L && n >= 6 -> {
                val counts = weekdayScores(releases, zone)
                val days = counts.filter { it.value / n >= 0.2 && it.value >= 2 }.keys
                if (days.size in 2..4) {
                    PatternResult(Frequency.MULTI_WEEKLY, days.toSortedSet(), confidence(days.sumOf { counts[it] ?: 0.0 } / n, 6), origin, n, "$n publicaciones en varios días de la semana.", last, median)
                } else {
                    PatternResult(Frequency.IRREGULAR, emptySet(), Confidence.NONE, origin, n, "Publica a menudo, pero en días variables.", last, median)
                }
            }
            n < 3 -> PatternResult(Frequency.IRREGULAR, emptySet(), Confidence.NONE, origin, n, "Solo $n publicaciones: no basta para fijar un día.", last, median)
            else -> PatternResult(Frequency.IRREGULAR, emptySet(), Confidence.NONE, origin, n, "$n publicaciones en días y plazos variables.", last, median)
        }
    }

    private data class Release(
        val date: LocalDate,
        val at: Instant,
        val real: Boolean,
        val alt: Boolean = false,
        val legacy: Boolean = false,
        /** Fecha sin hora: su día es exacto y no hay «cerca de medianoche». */
        val dateOnly: Boolean = false,
    )

    /**
     * Cuántas publicaciones hay de cada día (las de cerca de medianoche cuentan también para el de al lado,
     * salvo las fechas sin hora, que no tienen hora que pueda caer cerca de medianoche).
     */
    private fun weekdayScores(releases: List<Release>, zone: ZoneId): Map<DayOfWeek, Double> {
        val scores = HashMap<DayOfWeek, Double>()
        releases.forEach { r ->
            val day = r.date.dayOfWeek
            scores[day] = (scores[day] ?: 0.0) + 1.0
            if (r.dateOnly) return@forEach
            val local = r.at.atZone(zone)
            val minutes = local.hour * 60L + local.minute
            if (minutes < NEAR_MIDNIGHT_MIN) scores[day.minus(1)] = (scores[day.minus(1)] ?: 0.0) + 0.5
            if (24 * 60 - minutes <= NEAR_MIDNIGHT_MIN) scores[day.plus(1)] = (scores[day.plus(1)] ?: 0.0) + 0.5
        }
        return scores
    }

    private fun topDay(releases: List<Release>, zone: ZoneId): Pair<DayOfWeek, Double> {
        val scores = weekdayScores(releases, zone)
        // A igualdad, el día en que de verdad salieron más (sin contar la tolerancia).
        val exact = releases.groupingBy { it.date.dayOfWeek }.eachCount()
        val best = scores.entries.maxWith(compareBy<Map.Entry<DayOfWeek, Double>> { it.value }.thenBy { exact[it.key] ?: 0 })
        return best.key to (best.value / releases.size).coerceAtMost(1.0)
    }

    /** La próxima fecha prevista (hoy incluido) según el ritmo; null si no hay ninguna. */
    fun nextDate(frequency: Frequency, days: Set<DayOfWeek>, reference: LocalDate?, gapDays: Long?, today: LocalDate): LocalDate? = when (frequency) {
        Frequency.WEEKLY, Frequency.MULTI_WEEKLY ->
            (0L..6L).map { today.plusDays(it) }.firstOrNull { it.dayOfWeek in days }
        Frequency.BIWEEKLY -> {
            if (reference == null) {
                (0L..6L).map { today.plusDays(it) }.firstOrNull { it.dayOfWeek in days }
            } else {
                var d: LocalDate = reference
                while (d.isBefore(today)) d = d.plusDays(14)
                d
            }
        }
        Frequency.MONTHLY -> reference?.let { ref ->
            if (gapDays != null && gapDays in 25L..35L && days.isEmpty()) {
                var d: LocalDate = ref
                while (d.isBefore(today)) d = d.plusDays(gapDays)
                d
            } else {
                var d: LocalDate = ref
                while (d.isBefore(today)) d = d.plusMonths(1)
                d
            }
        }
        else -> null
    }

    fun dayName(day: DayOfWeek): String = com.mangamanhwa.app.data.UpdateSchedule.dayName(day).lowercase()
}

/** Preferencias del Calendario (Ajustes › Calendario y avisos). */
data class TrackingPrefs(
    val includePaused: Boolean = true,
    val includePlanned: Boolean = false,
    val altSources: Boolean = true,
    val showEstimated: Boolean = true,
    /** Cada cuántas horas se mira el día previsto (1, 3 o 6). */
    val expectedDayHours: Int = 3,
    /** Consultar catálogos públicos (MangaUpdates) para el estado de publicación. */
    val catalogs: Boolean = true,
) {
    companion object {
        val EXPECTED_DAY_OPTIONS = listOf(1, 3, 6)
    }
}

/** Cuánto se comprueba una obra. */
enum class CheckLevel(val label: String) {
    FULL("Habitual (y más a menudo el día previsto)"),
    REDUCED("Menos a menudo (una vez al día)"),
    MINIMAL("Solo lo mínimo para su descarga automática (una vez al día)"),
    NONE("Sin comprobaciones periódicas (solo al actualizar a mano o abrir la ficha)"),
}

data class Inclusion(val included: Boolean, val reason: String, val level: CheckLevel)

/**
 * Qué obras sigue el Calendario y cuánto se comprueban (Anexo II §14, §15, §21, §25). Nunca borra
 * nada ni toca MyAnimeList: solo decide qué se muestra, qué se avisa y cada cuánto se pregunta.
 */
object TrackingPolicy {
    const val NORMAL_HOURS = 6
    const val REDUCED_HOURS = 24

    fun decide(
        personal: ReadingStatus,
        prefs: TrackingPrefs,
        pub: PubStatus,
        translation: TranslationState,
        autoDownload: Boolean,
    ): Inclusion {
        val keep = if (autoDownload) CheckLevel.MINIMAL else CheckLevel.NONE
        val autoNote = if (autoDownload) " Se sigue comprobando una vez al día por su descarga automática." else ""
        return when {
            personal == ReadingStatus.COMPLETED ->
                Inclusion(false, "La has terminado de leer (Completado).$autoNote", keep)
            personal == ReadingStatus.DROPPED ->
                Inclusion(false, "Está en Abandonado.$autoNote", keep)
            personal == ReadingStatus.PLANNED && !prefs.includePlanned ->
                Inclusion(false, "Está en Plan para leer (se puede incluir en Ajustes › Calendario y avisos).$autoNote", keep)
            personal == ReadingStatus.PAUSED && !prefs.includePaused ->
                Inclusion(false, "Está en pausa (se puede incluir en Ajustes › Calendario y avisos).$autoNote", keep)
            pub.ended && translation == TranslationState.COMPLETE ->
                Inclusion(false, "${pub.label} y con la traducción completa: no saldrá nada más.$autoNote", keep)
            pub.ended && translation == TranslationState.PENDING ->
                Inclusion(true, "${pub.label}, pero falta traducir capítulos.", CheckLevel.FULL)
            pub.ended ->
                Inclusion(true, "${pub.label}; no se sabe si la traducción está completa.", CheckLevel.REDUCED)
            pub.paused ->
                Inclusion(true, "${pub.label}: se comprueba menos.", CheckLevel.REDUCED)
            else -> Inclusion(true, "Está en ${personal.label}.", CheckLevel.FULL)
        }
    }

    /**
     * Cada cuánto se comprueba (en horas) según el nivel y si hoy es el día previsto; null = nunca
     * (solo a mano).
     */
    fun intervalHours(level: CheckLevel, expectedToday: Boolean, prefs: TrackingPrefs): Int? = when (level) {
        CheckLevel.FULL -> if (expectedToday) prefs.expectedDayHours else NORMAL_HOURS
        CheckLevel.REDUCED, CheckLevel.MINIMAL -> REDUCED_HOURS
        CheckLevel.NONE -> null
    }

    /** Le toca comprobarse en la revisión periódica. */
    fun due(lastCheckedAt: Long, intervalHours: Int?, now: Long): Boolean =
        intervalHours != null && (lastCheckedAt <= 0 || now - lastCheckedAt >= intervalHours * 3_600_000L - 5 * 60_000L)

    /** Días que suelen pasar entre capítulos según la frecuencia (null = no se sabe). */
    fun typicalGapDays(frequency: Frequency): Long? = when (frequency) {
        Frequency.WEEKLY -> 7
        Frequency.BIWEEKLY -> 14
        Frequency.MONTHLY -> 31
        Frequency.MULTI_WEEKLY -> 3
        else -> null
    }

    /**
     * Si toca mirar en las otras fuentes vinculadas (§20): obra seguida del todo y, o bien hoy es su día
     * previsto, o bien ya se ha retrasado (pasó su intervalo habitual y un día más sin capítulo nuevo).
     */
    fun altWindow(work: TrackedWork, today: java.time.LocalDate, now: java.time.Instant): Boolean {
        if (!work.inclusion.included || work.inclusion.level != CheckLevel.FULL) return false
        if (work.next == today) return true
        val gap = typicalGapDays(work.frequency) ?: return false
        val last = work.lastRelease ?: return false
        return java.time.Duration.between(last, now).toDays() > gap + 1
    }
}

/**
 * Lo que dice un catálogo (MyAnimeList, MangaUpdates...) del estado de una obra: con qué seguridad es
 * la misma obra ([identity]) y cuándo se editó por última vez su ficha allí ([dataUpdatedAt], si se sabe).
 */
data class StatusClaim(
    val origin: Origin,
    val status: PubStatus,
    val identity: Confidence,
    val dataUpdatedAt: Long? = null,
    /** Cuándo lo consultó Shiori. */
    val checkedAt: Long? = null,
)

/**
 * Qué clase de programación tiene una obra (cierre de M1.1 §4): de dónde sale y cuánto se puede
 * fiar. Hoy Shiori no tiene ninguna fuente oficial de fechas integrada ([OFFICIAL] queda previsto).
 */
enum class ScheduleKind(val label: String, val badge: String) {
    OFFICIAL("Fecha confirmada por una fuente oficial", "Oficial"),
    MANUAL("Programación puesta a mano", "Manual"),
    PATTERN("Patrón histórico de alta confianza", "Habitual"),
    ESTIMATED("Estimación (confianza media)", "Estimada"),
    PROVISIONAL("Estimación provisional", "Provisional"),
    IRREGULAR("Publicación irregular", "Irregular"),
    UNKNOWN("Fecha desconocida", "Sin fecha"),
}

/** El estado que manda, de dónde sale y, si hubo desacuerdo, qué dijo cada catálogo. */
data class PubResolution(val status: PubStatus, val origin: Origin, val note: String? = null)

/**
 * Estado de publicación que manda (Anexo II §13 y cierre de M1.1 §6), sin votación simple:
 * 1. la corrección manual;
 * 2. los catálogos con la identidad confirmada (alta o media). Si coinciden, ese. Si difieren poco
 *    (en publicación frente a hiatus o entre temporadas), el que tenga la ficha editada hace menos de
 *    [RECENT_DAYS] días y más reciente que los demás; si no se sabe, MyAnimeList (fuente preferente);
 * 3. si uno da la obra por terminada o cancelada y otro no, y no hay forma fiable de decidir (una ficha
 *    editada hace poco, frente a otra con al menos [STALE_GAP_DAYS] días menos), queda «Pendiente de
 *    confirmar» y se explica;
 * 4. sin catálogos, lo que diga la fuente de lectura; si no, desconocido.
 */
object PubStatusResolver {
    const val RECENT_DAYS = 120L
    const val STALE_GAP_DAYS = 180L
    private const val DAY_MS = 86_400_000L

    fun resolve(manual: String?, mal: String?, source: String?, sourceOrigin: Origin): Pair<PubStatus, Origin> =
        resolveAll(manual, listOfNotNull(PubStatus.fromMal(mal)?.let { StatusClaim(Origin.MAL, it, Confidence.HIGH) }), source, sourceOrigin)
            .let { it.status to it.origin }

    private enum class Group { ENDED, ACTIVE, PAUSED }

    private fun group(s: PubStatus): Group? = when (s) {
        PubStatus.FINISHED, PubStatus.CANCELLED -> Group.ENDED
        PubStatus.ONGOING, PubStatus.UPCOMING -> Group.ACTIVE
        PubStatus.HIATUS, PubStatus.SEASON_BREAK -> Group.PAUSED
        else -> null
    }

    fun resolveAll(manual: String?, claims: List<StatusClaim>, source: String?, sourceOrigin: Origin, now: Long = System.currentTimeMillis()): PubResolution {
        PubStatus.from(manual)?.let { return PubResolution(it, Origin.MANUAL) }
        val usable = claims.filter { (it.identity == Confidence.HIGH || it.identity == Confidence.MEDIUM) && group(it.status) != null }
            // MyAnimeList primero (fuente preferente con la identidad confirmada), luego la identidad más segura.
            .sortedWith(compareBy<StatusClaim>({ if (it.origin == Origin.MAL) 0 else 1 }, { it.identity.ordinal }))
        if (usable.isEmpty()) {
            PubStatus.fromSource(source)?.let { return PubResolution(it, sourceOrigin) }
            return PubResolution(PubStatus.UNKNOWN, Origin.NONE)
        }
        val summary = usable.joinToString("; ") { "${it.origin.label}: ${it.status.label}" }
        if (usable.all { it.status == usable.first().status }) {
            val note = if (usable.size > 1) "Coinciden: $summary." else null
            return PubResolution(usable.first().status, usable.first().origin, note)
        }
        val fresh = usable.filter { it.dataUpdatedAt != null && now - it.dataUpdatedAt <= RECENT_DAYS * DAY_MS }
            .maxByOrNull { it.dataUpdatedAt!! }
        val groups = usable.mapNotNull { group(it.status) }.toSet()
        if (Group.ENDED !in groups || groups.size == 1) {
            // Diferencia menor (en publicación o parada; o terminada frente a cancelada).
            val pick = fresh ?: usable.first()
            return PubResolution(pick.status, pick.origin, "No coinciden del todo ($summary); se usa ${pick.origin.label}.")
        }
        // Terminada frente a en publicación (o parada): solo decide una ficha reciente frente a otras muy viejas.
        if (fresh != null && fresh.identity == Confidence.HIGH) {
            val others = usable.filter { it !== fresh }
            val clearlyNewer = others.all { it.dataUpdatedAt != null && fresh.dataUpdatedAt!! - it.dataUpdatedAt >= STALE_GAP_DAYS * DAY_MS }
            if (clearlyNewer) return PubResolution(fresh.status, fresh.origin, "No coinciden ($summary); ${fresh.origin.label} está más actualizado.")
        }
        return PubResolution(PubStatus.DISPUTED, Origin.CATALOGS, "Se contradicen: $summary. Se puede corregir a mano.")
    }
}

/**
 * Si la traducción está completa (Anexo II §15): con el número de capítulos de MyAnimeList y la
 * cobertura de la fuente activa (capítulos de la historia, huecos, partes que faltan, numeración por
 * volumen), no solo el número más alto. Sin datos suficientes, la duda se conserva.
 */
object TranslationCheck {
    fun of(pub: PubStatus, coverage: com.mangamanhwa.app.data.works.Coverage, malChapters: Int?): Pair<TranslationState, String> {
        if (!pub.ended) return TranslationState.UNKNOWN to "Sigue publicándose."
        if (coverage.narrative == 0) return TranslationState.UNKNOWN to "La fuente no tiene capítulos de la historia."
        if (coverage.restartedNumbering) return TranslationState.UNKNOWN to "La numeración empieza de nuevo en cada tomo: no se puede comparar."
        val total = malChapters?.takeIf { it > 0 }
            ?: return TranslationState.UNKNOWN to "No se sabe cuántos capítulos tiene la obra original."
        val last = coverage.last ?: 0.0
        val missing = coverage.missing + coverage.incompleteSplits.size + if ((coverage.first ?: 1.0) > 1.0) (coverage.first!!.toInt() - 1) else 0
        return when {
            last < total -> TranslationState.PENDING to "Hay hasta el capítulo ${fmt(last)} de $total."
            missing > 0 -> TranslationState.PENDING to "Llega al final ($total), pero faltan $missing capítulos o partes por medio."
            else -> TranslationState.COMPLETE to "Los $total capítulos, sin huecos."
        }
    }

    private fun fmt(n: Double) = if (n % 1.0 == 0.0) n.toLong().toString() else n.toString()
}

package com.mangamanhwa.app.data

import android.Manifest
import androidx.room.Room
import com.mangamanhwa.app.data.calendar.Confidence
import com.mangamanhwa.app.data.calendar.DateKind
import com.mangamanhwa.app.data.calendar.DateSourceResult
import com.mangamanhwa.app.data.calendar.Frequency
import com.mangamanhwa.app.data.calendar.HistoryStatus
import com.mangamanhwa.app.data.calendar.Observation
import com.mangamanhwa.app.data.calendar.PublicationPattern
import com.mangamanhwa.app.data.calendar.PublicationTracker
import com.mangamanhwa.app.data.calendar.ReleaseEntity
import com.mangamanhwa.app.data.calendar.ScheduleKind
import com.mangamanhwa.app.data.calendar.TrackedWork
import com.mangamanhwa.app.data.calendar.TrackingPrefs
import com.mangamanhwa.app.data.calendar.WorkTrackingEntity
import com.mangamanhwa.app.data.calendar.localDate
import com.mangamanhwa.app.data.extensions.ChapterReport
import com.mangamanhwa.app.data.extensions.ExtensionCatalog
import com.mangamanhwa.app.data.extensions.ExtensionManager
import com.mangamanhwa.app.data.extensions.ExtensionRepoClient
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.data.remote.MangaDexApi
import com.mangamanhwa.app.data.update.PublicationLog
import com.mangamanhwa.app.ui.calendar.CalendarViewModel
import com.mangamanhwa.app.ui.calendar.DayBadge
import eu.kanade.tachiyomi.source.model.SChapter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.temporal.TemporalAdjusters
import java.util.TimeZone

/**
 * Revisión de la v1.0.89 (§30-§31): el modelo de fechas (fecha sin hora, instante, hora sin zona), la
 * corrección de historiales, lo publicado frente a lo previsto, la eliminación de «No se siguen» y la
 * búsqueda ampliada de fechas. Los días concretos de los ejemplos del usuario son casos de regresión (por
 * fecha y día de la semana, nunca por título). Datos simulados: ninguna petición real.
 */
@RunWith(RobolectricTestRunner::class)
class RevisionV1089Test {
    private val context = RuntimeEnvironment.getApplication()
    private val json = Json { ignoreUnknownKeys = true }
    private lateinit var db: AppDatabase
    private lateinit var repository: MangaRepository
    private lateinit var extensions: ExtensionManager
    private var prefs = TrackingPrefs()
    private val originalZone: TimeZone = TimeZone.getDefault()

    private val santiago: ZoneId = ZoneId.of("America/Santiago")
    /** Domingo 13 de diciembre de 2026, a las 15:00 en Santiago (el día de los ejemplos). */
    private val sunday13: Instant = ZonedDateTime.of(2026, 12, 13, 15, 0, 0, 0, santiago).toInstant()
    private val dec13: LocalDate = LocalDate.of(2026, 12, 13)

    /** MangaDex simulado: capítulos por obra (número, fecha tal como la da la fuente o null) y fuentes que fallan. */
    private val feeds = HashMap<String, List<Pair<String, String?>>>()
    private val failing = HashSet<String>()
    private val asked = mutableListOf<String>()

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val url = request.url
        if (url.host == "api.mangaupdates.com") {
            return@addInterceptor Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(500).message("x")
                .body("{}".toResponseBody("application/json".toMediaType())).build()
        }
        val id = url.pathSegments.getOrNull(1).orEmpty()
        if (url.pathSegments.lastOrNull() == "feed") synchronized(asked) { asked += id }
        if (id in failing) {
            return@addInterceptor Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(500).message("x")
                .body("{}".toResponseBody("application/json".toMediaType())).build()
        }
        val items = feeds[id].orEmpty().joinToString(",") { (n, date) ->
            val d = date?.let { ""","readableAt":"$it"""" } ?: ""
            """{"id":"$id-$n","attributes":{"chapter":"$n","translatedLanguage":"es","pages":20$d}}"""
        }
        val body = if (url.pathSegments.lastOrNull() == "feed") """{"data":[$items],"total":${feeds[id].orEmpty().size}}""" else "{}"
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }.build()

    @Before fun setUp() {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        extensions = ExtensionManager(context, ExtensionRepoClient(client, json), client).also { it.start() }
        runBlocking { withTimeout(20_000) { extensions.ready.first { it } } }
        repository = MangaRepository(MangaDexApi(client, json), db, ExtensionCatalog(extensions)).also {
            it.trackingPrefs = { prefs }
            it.isOnline = { true }
        }
    }

    @After fun tearDown() {
        TimeZone.setDefault(originalZone)
        db.close()
    }

    // ---- Ayudas ----

    private fun utcMidnight(date: LocalDate): Long = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    private fun estimate(observations: List<Observation>, zone: ZoneId = santiago, now: Instant = sunday13) =
        PublicationPattern.estimate(observations, now, zone)

    /** Observaciones como las deja el historial con fechas sin hora (el día civil). */
    private fun civil(vararg dates: LocalDate, zone: ZoneId = santiago) =
        dates.map { Observation(it.atStartOfDay(zone).toInstant(), real = true, date = it) }

    /** Las mismas fechas guardadas como antes de la v20: medianoche UTC leída como instante. */
    private fun asOldInstants(vararg dates: LocalDate) = dates.map { Observation(Instant.ofEpochMilli(utcMidnight(it)), real = true, legacy = true) }

    private fun sChapter(n: Int, date: Long) = SChapter.create().apply {
        url = "/c/$n"
        name = "Capítulo $n"
        chapter_number = n.toFloat()
        date_upload = date
    }

    private fun entry(id: String, status: ReadingStatus = ReadingStatus.READING) =
        LibraryEntity(id, "Obra $id", null, "ko", status.name, 1, 1, sourceId = "md-$id")

    private fun weeklyWork(id: String, day: DayOfWeek, today: LocalDate, status: ReadingStatus = ReadingStatus.READING): TrackedWork =
        TrackedWork.build(
            entry(id, status),
            WorkTrackingEntity(
                id, frequency = Frequency.WEEKLY.name, days = com.mangamanhwa.app.data.calendar.DayBits.of(setOf(day)),
                confidence = Confidence.HIGH.name, computedAt = 1, lastRelease = today.atStartOfDay(santiago).toInstant().toEpochMilli(),
            ),
            null, null, false, prefs, today,
        )

    private fun lastSunday(): LocalDate = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY))

    private suspend fun libraryWork(source: String, title: String, chapters: List<Pair<String, String?>>, latest: Double? = null): String {
        val workId = repository.works.ensure(source, title)
        feeds[source] = chapters
        db.libraryDao().upsert(LibraryEntity(workId, title, null, "ko", ReadingStatus.READING.name, 1, 1, sourceId = source, latestChapter = latest, knownChapter = latest))
        return workId
    }

    private suspend fun tracked(workId: String, today: LocalDate = LocalDate.now()): TrackedWork =
        repository.tracking.tracked(listOf(db.libraryDao().get(workId)!!), today).single()

    // ---- §30: modelo de fechas ----

    @Test fun d01_dateWithoutTimeInSantiagoKeepsItsDay() {
        val d = PubDates.parse("2026-12-13")!!
        assertEquals(DatePrecision.DATE, d.precision)
        assertEquals(dec13, d.localDate(santiago))
        assertEquals(DayOfWeek.SUNDAY, d.localDate(santiago).dayOfWeek)
        assertEquals("13/12/2026", PubDates.display("2026-12-13", santiago))
        assertNull("una fecha sin hora no tiene instante exacto", d.exactInstant(santiago))
        // Una extensión que solo da el día lo deja a medianoche UTC: se reconoce por toda la lista.
        val values = listOf(dec13, dec13.minusDays(7), dec13.minusDays(14)).map(::utcMidnight)
        val encode = PubDates.fromExtension(values, santiago)
        assertEquals("2026-12-13", encode(values[0]))
        // Antes (v1.0.89) ese valor, leído como instante, caía en el sábado 12 en Santiago.
        assertEquals(LocalDate.of(2026, 12, 12), Instant.ofEpochMilli(values[0]).atZone(santiago).toLocalDate())
    }

    @Test fun d02_dateWithoutTimeInOtherZones() {
        listOf("Asia/Tokyo", "Europe/Madrid", "America/Los_Angeles", "UTC", "Pacific/Kiritimati", "Pacific/Pago_Pago").forEach { id ->
            val zone = ZoneId.of(id)
            assertEquals(id, dec13, PubDates.localDate("2026-12-13", zone))
            // Extensión que lee el día en la zona local (medianoche local): también ese día.
            val values = listOf(dec13, dec13.minusDays(7)).map { it.atStartOfDay(zone).toInstant().toEpochMilli() }
            assertEquals(id, "2026-12-13", PubDates.fromExtension(values, zone)(values[0]))
        }
    }

    @Test fun d03_realInstantAtUtcMidnightIsConverted() {
        val d = PubDates.parse("2026-12-13T00:00:00Z")!!
        assertEquals(DatePrecision.INSTANT, d.precision)
        assertEquals(LocalDate.of(2026, 12, 12), d.localDate(santiago))
        assertEquals(dec13, d.localDate(ZoneId.of("Europe/Madrid")))
        // Un valor a medianoche UTC entre otros con hora no se toma por fecha sin hora.
        val values = listOf(utcMidnight(dec13), utcMidnight(dec13.minusDays(7)) + 5 * 3_600_000L + 17_000, utcMidnight(dec13.minusDays(14)) + 3_600_000L)
        val encoded = PubDates.fromExtension(values, santiago)(values[0])!!
        assertEquals(DatePrecision.UNZONED, PubDates.parse(encoded)!!.precision)
        assertEquals(LocalDate.of(2026, 12, 12), PubDates.localDate(encoded, santiago))
    }

    @Test fun d04_dateWithExplicitOffset() {
        val raw = "2026-12-13T01:30:00+09:00"
        assertEquals(DatePrecision.INSTANT, PubDates.parse(raw)!!.precision)
        assertEquals(LocalDate.of(2026, 12, 12), PubDates.localDate(raw, santiago))
        assertEquals(dec13, PubDates.localDate(raw, ZoneId.of("Asia/Tokyo")))
        assertEquals("12/12/2026", PubDates.display(raw, santiago))
    }

    @Test fun d05_dateAndTimeWithoutZone() {
        val raw = "2026-12-13T23:30:00"
        val d = PubDates.parse(raw)!!
        assertEquals(DatePrecision.UNZONED, d.precision)
        assertEquals(dec13, d.localDate(santiago))
        assertEquals(dec13, d.localDate(ZoneId.of("Asia/Tokyo")))
        // Extensión con horas distintas: fecha y hora sin zona confirmada, leída en la hora del teléfono.
        val at = dec13.atTime(23, 30).atZone(santiago).toInstant().toEpochMilli()
        val values = listOf(at, at - 7 * 86_400_000L + 3_600_000L)
        assertEquals("2026-12-13T23:30:00", PubDates.fromExtension(values, santiago)(at))
    }

    @Test fun d06_timeZoneChange() {
        val sundays = (0L..4L).map { dec13.minusWeeks(it) }.toTypedArray()
        // Fechas sin hora: domingo en cualquier zona.
        assertEquals(setOf(DayOfWeek.SUNDAY), estimate(civil(*sundays), santiago).days)
        assertEquals(setOf(DayOfWeek.SUNDAY), estimate(civil(*sundays, zone = ZoneId.of("Asia/Tokyo")), ZoneId.of("Asia/Tokyo"), sunday13.plusSeconds(86_400)).days)
        // Instantes reales (lunes 02:00 UTC): domingo por la noche en Santiago, lunes en Madrid.
        val instants = sundays.map { Observation(it.plusDays(1).atTime(2, 0).toInstant(ZoneOffset.UTC), real = true) }
        assertEquals(setOf(DayOfWeek.SUNDAY), estimate(instants, santiago, sunday13.plusSeconds(3 * 86_400)).days)
        assertEquals(setOf(DayOfWeek.MONDAY), estimate(instants, ZoneId.of("Europe/Madrid"), sunday13.plusSeconds(3 * 86_400)).days)
    }

    @Test fun d07_daylightSavingTime() {
        // Chile cambia de hora el domingo 6 de septiembre de 2026: los domingos siguen siendo domingo.
        val sundays = (0L..7L).map { LocalDate.of(2026, 9, 27).minusWeeks(it) }
        val now = ZonedDateTime.of(2026, 9, 30, 12, 0, 0, 0, santiago).toInstant()
        assertEquals(setOf(DayOfWeek.SUNDAY), estimate(civil(*sundays.toTypedArray()), santiago, now).days)
        val noon = sundays.map { Observation(it.atTime(12, 0).atZone(santiago).toInstant(), real = true) }
        val result = estimate(noon, santiago, now)
        assertEquals(Frequency.WEEKLY, result.frequency)
        assertEquals(setOf(DayOfWeek.SUNDAY), result.days)
        // Y en abril (fin del horario de verano, domingo 5).
        val april = (0L..5L).map { LocalDate.of(2026, 4, 19).minusWeeks(it) }
        assertEquals(setOf(DayOfWeek.SUNDAY), estimate(civil(*april.toTypedArray()), santiago, ZonedDateTime.of(2026, 4, 20, 12, 0, 0, 0, santiago).toInstant()).days)
    }

    @Test fun d08_closeToMidnight() {
        val saturdays = (0L..5L).map { LocalDate.of(2026, 12, 12).minusWeeks(it) }
        // Con hora, a las 23:30 del sábado: sábado (cuenta medio para el domingo, pero gana el día real).
        val late = saturdays.map { Observation(it.atTime(23, 30).atZone(santiago).toInstant(), real = true) }
        assertEquals(setOf(DayOfWeek.SATURDAY), estimate(late).days)
        // Sin hora, el domingo: domingo con toda la confianza (no hay «cerca de medianoche»).
        val result = estimate(civil(*saturdays.map { it.plusDays(1) }.toTypedArray()))
        assertEquals(setOf(DayOfWeek.SUNDAY), result.days)
        assertEquals(Confidence.HIGH, result.confidence)
    }

    @Test fun d09_chapterListAndCalendarSayTheSameDay() {
        TimeZone.setDefault(TimeZone.getTimeZone(santiago))
        val sundays = (0L..4L).map { dec13.minusWeeks(it) }
        val report = ChapterReport.of(sundays.mapIndexed { i, d -> sChapter(10 - i, utcMidnight(d)) }, 5L, "ext:5:/m", "es", null)
        val ch = report.chapters.first { it.number == "10" }
        assertEquals("2026-12-13", ch.publishedAt)
        assertEquals("13/12/2026", PubDates.display(ch.publishedAt, santiago))
        // Lo que guarda el historial con esa fecha: el mismo día (domingo), que es el que usa el Calendario.
        val row = with(PublicationTracker) {
            ReleaseEntity("w|10", "w", "10", 10.0, null, sunday13.toEpochMilli(), false).withDate(PubDates.parse(ch.publishedAt), santiago)
        }
        assertEquals(dec13, row.localDate(santiago))
        assertEquals(dec13, row.localDate(ZoneId.of("Asia/Tokyo")))
        val rows = report.chapters.map { c ->
            with(PublicationTracker) {
                ReleaseEntity("w|${c.number}", "w", c.number!!, c.numberValue, null, sunday13.toEpochMilli(), false, DateKind.UPLOADED_ES.name)
                    .withDate(PubDates.parse(c.publishedAt), santiago)
            }
        }
        assertEquals(setOf(DayOfWeek.SUNDAY), estimate(PublicationPattern.observations(rows)).days)
    }

    @Test fun d10_sundayPattern_realReleaseTodayAndNextWeek() {
        // Patrón dominical con publicación real hoy (domingo 13): hoy «Disponible», el 20 la próxima prevista.
        val w = weeklyWork("a", DayOfWeek.SUNDAY, dec13)
        assertEquals(dec13, w.next)
        val state = CalendarViewModel.build(listOf(w), prefs, dec13, santiago, released = mapOf("a" to setOf(dec13, dec13.minusDays(7))))
        assertEquals(DayBadge.AVAILABLE, state.days[0].items.single().badge)
        assertTrue(state.days.drop(1).all { it.items.isEmpty() })
        val next = state.weeks.getValue(1)
        assertEquals(LocalDate.of(2026, 12, 20), next[0].date)
        assertEquals(DayBadge.HABITUAL, next[0].items.single().badge)
        // La semana pasada muestra lo publicado de verdad (domingo 6), no una previsión.
        val past = state.weeks.getValue(-1).single { it.date == LocalDate.of(2026, 12, 6) }
        assertEquals(DayBadge.PUBLISHED, past.items.single().badge)
        assertTrue(state.weeks.getValue(-1).filter { it.date != LocalDate.of(2026, 12, 6) }.all { it.items.isEmpty() })
    }

    @Test fun d11_thursdayPattern_isNotWednesday() {
        // 12, 19 y 26 de noviembre, 4 y 10 de diciembre (jueves, salvo el 4, viernes).
        val dates = arrayOf(LocalDate.of(2026, 11, 12), LocalDate.of(2026, 11, 19), LocalDate.of(2026, 11, 26), LocalDate.of(2026, 12, 4), LocalDate.of(2026, 12, 10))
        val fixed = estimate(civil(*dates))
        assertEquals(Frequency.WEEKLY, fixed.frequency)
        assertEquals(setOf(DayOfWeek.THURSDAY), fixed.days)
        assertEquals(LocalDate.of(2026, 12, 17), PublicationPattern.nextDate(fixed.frequency, fixed.days, null, null, dec13))
        // El fallo de la v1.0.89: las mismas fechas como medianoche UTC caían en miércoles.
        assertEquals(setOf(DayOfWeek.WEDNESDAY), estimate(asOldInstants(*dates).map { it.copy(legacy = false) }).days)
    }

    @Test fun d12_sundayRelease_isNotSaturday19() {
        val sundays = (0L..4L).map { dec13.minusWeeks(it) }.toTypedArray()
        val fixed = estimate(civil(*sundays))
        assertEquals(setOf(DayOfWeek.SUNDAY), fixed.days)
        assertEquals(dec13, PublicationPattern.nextDate(fixed.frequency, fixed.days, null, null, dec13))
        // v1.0.89: sábado, y la próxima el sábado 19.
        val old = estimate(asOldInstants(*sundays).map { it.copy(legacy = false) })
        assertEquals(setOf(DayOfWeek.SATURDAY), old.days)
        assertEquals(LocalDate.of(2026, 12, 19), PublicationPattern.nextDate(old.frequency, old.days, null, null, dec13))
    }

    @Test fun d13_oldHistoryIsCorrectedWithoutNotices() = runBlocking {
        TimeZone.setDefault(TimeZone.getTimeZone(santiago))
        val sundays = (0L..4L).map { lastSunday().minusWeeks(it) }.reversed()
        val a = libraryWork("md-a", "Obra Alfa", sundays.mapIndexed { i, d -> "${i + 1}" to d.toString() }, latest = 5.0)
        // Lo que dejó la v1.0.89: fechas a medianoche UTC sin precisión, historial ya importado.
        db.trackingDao().upsertReleases(
            sundays.mapIndexed { i, d ->
                ReleaseEntity("$a|${i + 1}", a, "${i + 1}", (i + 1).toDouble(), utcMidnight(d), 1, false, DateKind.AVAILABLE_ES.name)
            },
        )
        db.trackingDao().upsert(listOf(WorkTrackingEntity(a, historyImportedAt = 1, computedAt = 1)))
        repository.tracking.refresh(a, null, null, repository.tracking.pubStatus(a))
        assertEquals("antes de corregir: el día desplazado", setOf(DayOfWeek.SATURDAY), tracked(a).days)
        assertTrue(repository.tracking.needsPriority(db.libraryDao().getAll()).any { it.mangaId == a })
        repository.priorityCheck()
        val rows = db.trackingDao().releases(a)
        assertTrue(rows.all { it.datePrecision == DatePrecision.DATE.name })
        assertEquals(sundays.toSet(), rows.map { it.localDate(santiago) }.toSet())
        val w = tracked(a)
        assertEquals(setOf(DayOfWeek.SUNDAY), w.days)
        assertNotNull(db.trackingDao().get(a)!!.datesReviewedAt)
        // Corregir fechas no avisa ni descarga nada.
        assertTrue(repository.publications.all().none { it.workId == a })
        assertTrue(db.downloadDao().forManga(a).isEmpty())
        // Y no se vuelve a hacer en cada arranque.
        assertTrue(repository.tracking.needsPriority(db.libraryDao().getAll()).none { it.mangaId == a })
    }

    @Test fun d14_unrecoverableOldDates_evidenceOrReducedConfidence() = runBlocking {
        TimeZone.setDefault(TimeZone.getTimeZone(santiago))
        val sundays = (1L..5L).map { lastSunday().minusWeeks(it) }.reversed()
        // La fuente ya no da esos capítulos: todos a medianoche UTC exacta → eran fechas sin hora.
        val a = libraryWork("md-a", "Obra Alfa", listOf("9" to null), latest = 9.0)
        db.trackingDao().upsertReleases(sundays.mapIndexed { i, d -> ReleaseEntity("$a|${i + 1}", a, "${i + 1}", (i + 1).toDouble(), utcMidnight(d), 1, false) })
        db.trackingDao().upsert(listOf(WorkTrackingEntity(a, historyImportedAt = 1, computedAt = 1)))
        repository.priorityCheck()
        assertTrue(db.trackingDao().releases(a).filter { it.publishedAt != null }.all { it.datePrecision == DatePrecision.DATE.name })
        assertEquals(setOf(DayOfWeek.SUNDAY), tracked(a).days)
        // Otra obra con fechas antiguas con hora (sin pruebas de que fueran solo el día): quedan sin verificar,
        // con confianza reducida (provisional).
        val b = libraryWork("md-b", "Obra Beta", listOf("9" to null), latest = 9.0)
        db.trackingDao().upsertReleases(
            sundays.mapIndexed { i, d ->
                ReleaseEntity("$b|${i + 1}", b, "${i + 1}", (i + 1).toDouble(), d.atTime(15, 0).atZone(santiago).toInstant().toEpochMilli(), 1, false)
            },
        )
        db.trackingDao().upsert(listOf(WorkTrackingEntity(b, historyImportedAt = 1, computedAt = 1)))
        repository.priorityCheck()
        assertTrue(db.trackingDao().releases(b).filter { it.publishedAt != null }.all { it.datePrecision == null })
        val wb = tracked(b)
        assertEquals("${db.trackingDao().get(b)} ${db.trackingDao().releases(b)}", setOf(DayOfWeek.SUNDAY), wb.days)
        assertEquals(Confidence.LOW, wb.confidence)
        assertEquals(ScheduleKind.PROVISIONAL, wb.kind)
    }

    @Test fun d15_newVerifiedDatesReplaceAWrongOldPattern() {
        // Cinco fechas antiguas sin verificar en sábado; tres nuevas verificadas en domingo: manda el domingo.
        val old = (3L..7L).map { Observation(LocalDate.of(2026, 12, 12).minusWeeks(it).atTime(21, 0).atZone(santiago).toInstant(), real = true, legacy = true) }
        val fresh = civil(dec13, dec13.minusWeeks(1), dec13.minusWeeks(2))
        assertEquals(setOf(DayOfWeek.SATURDAY), estimate(old).days)
        val mixed = estimate(old + fresh)
        assertEquals(setOf(DayOfWeek.SUNDAY), mixed.days)
    }

    @Test fun d16_manualScheduleSurvivesTheCorrection() = runBlocking {
        TimeZone.setDefault(TimeZone.getTimeZone(santiago))
        val sundays = (0L..4L).map { lastSunday().minusWeeks(it) }.reversed()
        val a = libraryWork("md-a", "Obra Alfa", sundays.mapIndexed { i, d -> "${i + 1}" to d.toString() }, latest = 5.0)
        db.trackingDao().upsertReleases(sundays.mapIndexed { i, d -> ReleaseEntity("$a|${i + 1}", a, "${i + 1}", (i + 1).toDouble(), utcMidnight(d), 1, false) })
        repository.tracking.setManualSchedule(a, Frequency.WEEKLY, setOf(DayOfWeek.MONDAY))
        repository.priorityCheck()
        val w = tracked(a)
        assertEquals(ScheduleKind.MANUAL, w.kind)
        assertEquals(setOf(DayOfWeek.MONDAY), w.days)
        assertTrue(db.trackingDao().releases(a).all { it.datePrecision == DatePrecision.DATE.name })
    }

    @Test fun d17_notFollowedWorksAreNotInTheCalendar() {
        val today = dec13
        val reading = weeklyWork("r", DayOfWeek.MONDAY, today)
        val completed = weeklyWork("c", DayOfWeek.MONDAY, today, ReadingStatus.COMPLETED)
        val dropped = weeklyWork("d", DayOfWeek.MONDAY, today, ReadingStatus.DROPPED)
        val planned = weeklyWork("p", DayOfWeek.MONDAY, today, ReadingStatus.PLANNED)
        val state = CalendarViewModel.build(listOf(reading, completed, dropped, planned), prefs, today, santiago)
        val everywhere = state.weeks.values.flatten().flatMap { d -> d.items.map { it.work.workId } } + state.others.flatMap { g -> g.items.map { it.first.workId } }
        assertEquals(setOf("r"), everywhere.toSet())
        assertTrue(state.others.none { it.title == "No se siguen" })
        // Plan para leer con su seguimiento activado sí sale.
        prefs = TrackingPrefs(includePlanned = true)
        val plannedOn = weeklyWork("p", DayOfWeek.MONDAY, today, ReadingStatus.PLANNED)
        val withPlanned = CalendarViewModel.build(listOf(reading, plannedOn), prefs, today, santiago)
        assertEquals(setOf("r", "p"), withPlanned.days.flatMap { it.items }.map { it.work.workId }.toSet())
        // Si no se sigue ninguna, el Calendario lo dice (y no lista las excluidas).
        val none = CalendarViewModel.build(listOf(completed, dropped), TrackingPrefs(), today, santiago)
        assertTrue(none.noneFollowed)
        assertTrue(none.others.isEmpty())
    }

    @Test fun d18_weekNavigationDatesAndToday() {
        val w = weeklyWork("a", DayOfWeek.THURSDAY, dec13)
        val state = CalendarViewModel.build(listOf(w), prefs, dec13, santiago)
        assertEquals(CalendarViewModel.WEEKS.toList(), state.weeks.keys.sorted())
        state.weeks.forEach { (week, days) ->
            assertEquals(7, days.size)
            assertEquals(dec13.plusDays(7L * week), days.first().date)
            days.zipWithNext { x, y -> assertEquals(x.date.plusDays(1), y.date) }
        }
        assertEquals("HOY", CalendarViewModel.shortName(dec13, dec13))
        assertEquals("JUE", CalendarViewModel.shortName(LocalDate.of(2026, 12, 17), dec13))
        // Jueves 17 y 24 previstos; ninguna previsión en días pasados.
        assertEquals(1, state.days.single { it.date == LocalDate.of(2026, 12, 17) }.items.size)
        assertEquals(1, state.weeks.getValue(1).single { it.date == LocalDate.of(2026, 12, 24) }.items.size)
        assertTrue(state.weeks.getValue(-1).all { it.items.isEmpty() })
        // Llegar al día previsto no inventa una publicación: «Pendiente», no «Disponible».
        val thursday = CalendarViewModel.build(listOf(weeklyWork("a", DayOfWeek.THURSDAY, LocalDate.of(2026, 12, 17))), prefs, LocalDate.of(2026, 12, 17), santiago)
        assertEquals(DayBadge.PENDING, thursday.days[0].items.single().badge)
    }

    // ---- §31: búsqueda ampliada, reintentos y servicios no disponibles ----

    @Test fun e01_extendedSearchBeyondThreeSources() = runBlocking {
        val a = libraryWork("md-a", "Obra Alfa", (1..8).map { "$it" to null })
        listOf("md-b", "md-c", "md-d", "md-e").forEach { repository.works.attach(a, it); feeds[it] = (1..8).map { n -> "$n" to null } }
        repository.works.attach(a, "md-f")
        feeds["md-f"] = (1..8).map { n -> "$n" to lastSunday().minusWeeks(8L - n).toString() }
        repository.checkUpdates(listOf(a), via = PublicationLog.VIA_PERIODIC)
        // La revisión rápida mira la activa y 3 vinculadas, no más.
        val first = db.dateSourceDao().of(a)
        assertEquals(4, first.size)
        assertEquals(HistoryStatus.NO_DATES.name, db.trackingDao().get(a)!!.historyStatus)
        assertEquals(2, repository.pendingDateSources(a).size)
        assertNull(tracked(a).next)
        // «Ampliar búsqueda de fechas»: consulta las que faltan y encuentra el ritmo.
        val summary = repository.reviewSchedule(a)
        assertTrue(summary, summary.startsWith("Revisadas"))
        assertTrue(repository.pendingDateSources(a).isEmpty())
        assertTrue(db.dateSourceDao().of(a).any { it.ref == "md-f" && it.result == DateSourceResult.DATES.name })
        val w = tracked(a)
        assertEquals(Frequency.WEEKLY, w.frequency)
        assertEquals(setOf(DayOfWeek.SUNDAY), w.days)
        assertEquals(HistoryStatus.PATTERN.name, db.trackingDao().get(a)!!.historyStatus)
        // Ni avisos por fechas antiguas ni cambio de fuente.
        assertTrue(repository.publications.all().none { it.workId == a })
        assertEquals("md-a", db.libraryDao().get(a)!!.sourceId)
    }

    @Test fun e02_fourDatesAreNotEnoughWithoutAPattern() = runBlocking {
        val now = LocalDate.now()
        // Cuatro fechas a intervalos 2, 11 y 20 días: no forman un ritmo.
        val irregular = listOf(33L, 13L, 2L, 0L).mapIndexed { i, ago -> "${i + 1}" to now.minusDays(ago).toString() }
        val a = libraryWork("md-a", "Obra Alfa", irregular)
        repository.works.attach(a, "md-b")
        feeds["md-b"] = (1..6).map { n -> "$n" to lastSunday().minusWeeks(6L - n).toString() }
        asked.clear()
        repository.checkUpdates(listOf(a), via = PublicationLog.VIA_PERIODIC)
        assertTrue("con 4 fechas sin ritmo se mira otra fuente: $asked", "md-b" in asked)
    }

    @Test fun e03_failedImportIsRetriedNotMarkedDone() = runBlocking {
        val a = libraryWork("md-a", "Obra Alfa", (1..6).map { "$it" to null })
        repository.works.attach(a, "md-b")
        feeds["md-b"] = (1..6).map { n -> "$n" to lastSunday().minusWeeks(6L - n).toString() }
        failing += "md-b"
        repository.checkUpdates(listOf(a), via = PublicationLog.VIA_PERIODIC)
        val row = db.trackingDao().get(a)!!
        assertNull("una importación que falló no se da por hecha", row.historyImportedAt)
        assertEquals(HistoryStatus.INCOMPLETE.name, row.historyStatus)
        assertEquals(1, row.historyAttempts)
        val retryAt = row.historyRetryAt!!
        assertFalse(repository.tracking.historyDue(row, retryAt - 1))
        assertTrue(repository.tracking.historyDue(row, retryAt + 1))
        assertTrue(db.dateSourceDao().of(a).any { it.ref == "md-b" && DateSourceResult.from(it.result)!!.failed })
        // Vuelve la conexión y llega la hora del reintento: se completa.
        failing.clear()
        db.trackingDao().upsert(listOf(row.copy(historyRetryAt = 1)))
        repository.checkUpdates(listOf(a), via = PublicationLog.VIA_PERIODIC)
        val done = db.trackingDao().get(a)!!
        assertNotNull(done.historyImportedAt)
        assertEquals(HistoryStatus.PATTERN.name, done.historyStatus)
        assertEquals(setOf(DayOfWeek.SUNDAY), tracked(a).days)
    }

    @Test fun e04_retriesStopAfterTheLimit() = runBlocking {
        val a = libraryWork("md-a", "Obra Alfa", (1..6).map { "$it" to null })
        repository.works.attach(a, "md-b")
        failing += "md-b"
        repeat(PublicationTracker.HISTORY_MAX_ATTEMPTS) {
            db.trackingDao().get(a)?.let { db.trackingDao().upsert(listOf(it.copy(historyRetryAt = 1))) }
            repository.checkUpdates(listOf(a), via = PublicationLog.VIA_PERIODIC)
        }
        val row = db.trackingDao().get(a)!!
        assertNotNull("tras el límite deja de reintentar sola", row.historyImportedAt)
        assertEquals(HistoryStatus.INCOMPLETE.name, row.historyStatus)
        assertTrue(row.historyNote!!.contains("No se completó"))
    }

    @Test fun e05_metadataServicesUnavailable() = runBlocking {
        // MangaUpdates responde con error (y no hay MyAnimeList): el Calendario sigue con las fechas de la fuente.
        val a = libraryWork("md-a", "Obra Alfa", (1..6).map { n -> "$n" to lastSunday().minusWeeks(6L - n).toString() })
        repository.checkUpdates(listOf(a), via = PublicationLog.VIA_PERIODIC)
        repository.refreshCatalogs(listOf(a))
        val w = tracked(a)
        assertEquals(setOf(DayOfWeek.SUNDAY), w.days)
        assertNotNull(w.next)
    }

    @Test fun e06_personalStatusChangeUpdatesInclusionAtOnce() = runBlocking {
        val a = libraryWork("md-a", "Obra Alfa", (1..6).map { n -> "$n" to lastSunday().minusWeeks(6L - n).toString() })
        repository.checkUpdates(listOf(a), via = PublicationLog.VIA_PERIODIC)
        val today = LocalDate.now()
        fun inCalendar() = runBlocking {
            val state = CalendarViewModel.build(repository.tracking.tracked(db.libraryDao().getAll(), today), prefs, today)
            (state.weeks.values.flatten().flatMap { d -> d.items.map { it.work.workId } } + state.others.flatMap { g -> g.items.map { it.first.workId } }).contains(a)
        }
        assertTrue(inCalendar())
        repository.setStatus(listOf(a), ReadingStatus.COMPLETED)
        assertFalse(inCalendar())
        repository.setStatus(listOf(a), ReadingStatus.READING)
        assertTrue(inCalendar())
    }
}

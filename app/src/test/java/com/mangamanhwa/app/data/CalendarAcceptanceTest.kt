package com.mangamanhwa.app.data

import android.Manifest
import android.app.NotificationManager
import androidx.room.Room
import com.mangamanhwa.app.data.calendar.CheckLevel
import com.mangamanhwa.app.data.calendar.Confidence
import com.mangamanhwa.app.data.calendar.Frequency
import com.mangamanhwa.app.data.calendar.Observation
import com.mangamanhwa.app.data.calendar.Origin
import com.mangamanhwa.app.data.calendar.PubStatus
import com.mangamanhwa.app.data.calendar.PublicationPattern
import com.mangamanhwa.app.data.calendar.TrackedWork
import com.mangamanhwa.app.data.calendar.TrackingPolicy
import com.mangamanhwa.app.data.calendar.TrackingPrefs
import com.mangamanhwa.app.data.calendar.TranslationState
import com.mangamanhwa.app.data.extensions.ExtensionCatalog
import com.mangamanhwa.app.data.extensions.ExtensionManager
import com.mangamanhwa.app.data.extensions.ExtensionRepoClient
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.data.mal.MalMetaEntity
import com.mangamanhwa.app.data.remote.MangaDexApi
import com.mangamanhwa.app.data.update.PublicationLog
import com.mangamanhwa.app.data.update.PublicationNotifier
import com.mangamanhwa.app.ui.calendar.CalendarViewModel
import com.mangamanhwa.app.ui.calendar.DayBadge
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

/**
 * Pruebas de aceptación del Calendario y los avisos (M1.1, Anexo II §27), numeradas como allí. Datos
 * controlados: una fuente MangaDex simulada (capítulos con la fecha que se quiera), MyAnimeList guardado
 * en la base de datos y el reloj real del móvil simulado. Son simulaciones, no pruebas en el teléfono.
 */
@RunWith(RobolectricTestRunner::class)
class CalendarAcceptanceTest {
    private val context = RuntimeEnvironment.getApplication()
    private val json = Json { ignoreUnknownKeys = true }
    private lateinit var db: AppDatabase
    private lateinit var repository: MangaRepository
    private lateinit var extensions: ExtensionManager
    private var prefs = TrackingPrefs()
    private val notifications get() = shadowOf(context.getSystemService(NotificationManager::class.java))
    private val zone: ZoneId = ZoneId.systemDefault()
    private val today: LocalDate get() = LocalDate.now(zone)

    /** Capítulos de cada obra: (número, título, fecha ISO o null). */
    private val feeds = HashMap<String, List<Triple<String?, String?, String?>>>()

    /** Referencias que han pedido sus capítulos (para comprobar qué se consulta). */
    private val asked = mutableListOf<String>()

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val url = chain.request().url
        val id = url.pathSegments.getOrNull(1).orEmpty()
        val list = feeds[id].orEmpty()
        val items = list.mapIndexed { i, (n, title, date) ->
            val t = title?.let { ""","title":"$it"""" } ?: ""
            val num = n?.let { "\"$it\"" } ?: "null"
            val d = date?.let { ""","readableAt":"$it"""" } ?: ""
            """{"id":"$id-${n ?: "x$i"}","attributes":{"chapter":$num$t,"translatedLanguage":"es","pages":20$d}}"""
        }.joinToString(",")
        val body = if (url.pathSegments.lastOrNull() == "feed") {
            synchronized(asked) { asked += id }
            """{"data":[$items],"total":${list.size}}"""
        } else {
            "{}"
        }
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }.build()

    @Before fun setUp() {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        extensions = ExtensionManager(context, ExtensionRepoClient(client, json), client).also { it.start() }
        runBlocking { withTimeout(20_000) { extensions.ready.first { it } } }
        repository = newRepository()
    }

    private fun newRepository() = MangaRepository(MangaDexApi(client, json), db, ExtensionCatalog(extensions)).also {
        it.trackingPrefs = { prefs }
    }

    @After fun tearDown() = db.close()

    // ---- Ayudas ----

    /** Fecha ISO de hace [daysAgo] días a las [hour] (hora del móvil). */
    private fun ago(daysAgo: Long, hour: Int = 12): String = today.minusDays(daysAgo).atTime(hour, 0).atZone(zone).toInstant().toString()

    /** Capítulos 1..n, uno cada [every] días, el último hace [lastAgo] días. */
    private fun regular(n: Int, every: Long, lastAgo: Long = 0): List<Triple<String?, String?, String?>> =
        (1..n).map { i -> Triple("$i", null, ago(lastAgo + (n - i) * every)) }

    private suspend fun work(
        source: String,
        title: String,
        chapters: List<Triple<String?, String?, String?>>,
        status: ReadingStatus = ReadingStatus.READING,
    ): String {
        val workId = repository.works.ensure(source, title)
        db.libraryDao().upsert(LibraryEntity(workId, title, null, "ko", status.name, 1, 1, sourceId = source))
        feeds[source] = chapters
        repository.checkUpdates(listOf(workId), via = PublicationLog.VIA_PERIODIC) // punto de partida
        return workId
    }

    private suspend fun mal(workId: String, malId: Int, status: String, chapters: Int) {
        repository.works.attach(workId, MalIds.of(malId))
        db.malMetaDao().upsert(MalMetaEntity(malId, "t", "", "manga", "", null, "", chapters, status, System.currentTimeMillis()))
    }

    private suspend fun tracked(workId: String): TrackedWork =
        repository.tracking.tracked(listOf(db.libraryDao().get(workId)!!), today).single()

    private suspend fun calendar() = CalendarViewModel.build(repository.tracking.tracked(db.libraryDao().getAll(), today), prefs, today, zone)

    private suspend fun deliver() = PublicationNotifier.deliverPending(context, repository.publications, true) { repository.notFollowedReason(it) }

    private fun shown(workId: String) = notifications.getNotification(PublicationNotifier.idFor(workId))

    private suspend fun events(workId: String) = repository.publications.all().filter { it.workId == workId }

    private fun obs(vararg daysAgo: Long, hour: Int = 12, real: Boolean = true) =
        // Nunca en el futuro: de madrugada, «hoy a las 12» aún no ha llegado y la estimación la descartaría.
        daysAgo.map { Observation(minOf(today.minusDays(it).atTime(hour, 0).atZone(zone).toInstant(), Instant.now()), real) }

    private val now: Instant get() = Instant.now()

    // ---- 1-5: estado de publicación y traducción ----

    @Test fun t01_finishedWithCompleteTranslationIsNotFollowed() = runBlocking {
        val a = work("md-a", "A", regular(50, 7))
        mal(a, 1, "finished", 50)
        repository.checkUpdates(listOf(a), via = PublicationLog.VIA_MANUAL)
        val w = tracked(a)
        assertEquals(PubStatus.FINISHED, w.pub)
        assertEquals(Origin.MAL, w.pubOrigin)
        assertEquals(TranslationState.COMPLETE, w.translation)
        assertFalse(w.inclusion.included)
        assertEquals(CheckLevel.NONE, w.inclusion.level)
        // Sin comprobaciones periódicas: aunque haga mucho que no se revisa, no le toca.
        db.libraryDao().upsert(db.libraryDao().get(a)!!.copy(lastCheckedAt = 1))
        assertTrue(repository.tracking.duePeriodic(db.libraryDao().getAll()).isEmpty())
        // No sale en ninguna parte del Calendario (revisión de la v1.0.89 §9): su motivo está en la ficha.
        assertTrue(calendar().others.none { g -> g.items.any { it.first.workId == a } })
        assertTrue(calendar().weeks.values.flatten().none { d -> d.items.any { it.work.workId == a } })
    }

    @Test fun t02_finishedWithPendingTranslationIsFollowed() = runBlocking {
        val a = work("md-a", "A", regular(40, 7))
        mal(a, 1, "finished", 50)
        repository.checkUpdates(listOf(a), via = PublicationLog.VIA_MANUAL)
        val w = tracked(a)
        assertEquals(TranslationState.PENDING, w.translation)
        assertTrue(w.inclusion.included)
        assertEquals(CheckLevel.FULL, w.inclusion.level)
        // Y la traducción sigue saliendo cada semana: tiene fecha prevista.
        assertEquals(Frequency.WEEKLY, w.frequency)
        assertNotNull(w.next)
    }

    @Test fun t03_activeWorkIsFollowedWithItsDay() = runBlocking {
        val a = work("md-a", "A", regular(8, 7, lastAgo = 3))
        mal(a, 1, "currently_publishing", 0)
        repository.checkUpdates(listOf(a), via = PublicationLog.VIA_MANUAL)
        val w = tracked(a)
        assertEquals(PubStatus.ONGOING, w.pub)
        assertTrue(w.inclusion.included)
        assertEquals(Frequency.WEEKLY, w.frequency)
        assertEquals(setOf(today.minusDays(3).dayOfWeek), w.days)
        assertEquals(today.plusDays(4), w.next)
        assertTrue(calendar().days[4].items.any { it.work.workId == a })
    }

    @Test fun t04_hiatusIsCheckedLessAndHasNoInventedDate() = runBlocking {
        val a = work("md-a", "A", regular(8, 7, lastAgo = 60))
        mal(a, 1, "on_hiatus", 0)
        val w = tracked(a)
        assertEquals(PubStatus.HIATUS, w.pub)
        assertTrue(w.inclusion.included)
        assertEquals(CheckLevel.REDUCED, w.inclusion.level)
        assertNull(w.next)
        assertEquals(24, TrackingPolicy.intervalHours(w.inclusion.level, false, prefs))
        assertTrue(calendar().others.single { it.title == "Hiatus o entre temporadas" }.items.any { it.first.workId == a })
    }

    @Test fun t05_seasonBreakIsNotTheEndOfTheWork() = runBlocking {
        // Final de temporada: todos los capítulos traducidos, pero la obra no ha terminado.
        val a = work("md-a", "A", regular(50, 7, lastAgo = 20))
        mal(a, 1, "currently_publishing", 50)
        repository.tracking.setManualStatus(a, PubStatus.SEASON_BREAK)
        repository.checkUpdates(listOf(a), via = PublicationLog.VIA_MANUAL)
        val w = tracked(a)
        assertEquals(PubStatus.SEASON_BREAK, w.pub)
        assertFalse(w.pub.ended)
        assertTrue(w.inclusion.included)
        assertEquals(TranslationState.UNKNOWN, w.translation) // sin terminar no hay traducción «completa»
        // Tampoco la ausencia larga de capítulos la da por terminada.
        assertFalse(PubStatus.ONGOING.ended)
    }

    // ---- 6-10: estado personal ----

    @Test fun t06_completedIsExcluded() = runBlocking {
        val a = work("md-a", "A", regular(8, 7), ReadingStatus.COMPLETED)
        val w = tracked(a)
        assertFalse(w.inclusion.included)
        assertTrue(w.inclusion.reason.contains("Completado"))
        assertTrue(calendar().days.none { d -> d.items.any { it.work.workId == a } })
    }

    @Test fun t07_droppedIsExcluded() = runBlocking {
        val a = work("md-a", "A", regular(8, 7), ReadingStatus.DROPPED)
        assertFalse(tracked(a).inclusion.included)
        assertEquals(CheckLevel.NONE, tracked(a).inclusion.level)
    }

    @Test fun t08_plannedIsExcludedByDefault() = runBlocking {
        val a = work("md-a", "A", regular(8, 7, lastAgo = 1), ReadingStatus.PLANNED)
        assertFalse(TrackingPrefs().includePlanned)
        assertFalse(tracked(a).inclusion.included)
        // Un capítulo nuevo se detecta igual, pero no se avisa (con el motivo apuntado).
        feeds["md-a"] = regular(9, 7, lastAgo = 0)
        repository.checkUpdates(listOf(a), via = PublicationLog.VIA_MANUAL)
        assertEquals(0, deliver())
        val e = events(a).single()
        assertEquals(PublicationLog.SKIPPED, e.state)
        assertTrue(e.note!!.startsWith("Obra no seguida"))
    }

    @Test fun t09_plannedIsFollowedWhenEnabled() = runBlocking {
        prefs = prefs.copy(includePlanned = true)
        val a = work("md-a", "A", regular(8, 7, lastAgo = 1), ReadingStatus.PLANNED)
        assertTrue(tracked(a).inclusion.included)
        feeds["md-a"] = regular(9, 7, lastAgo = 0)
        repository.checkUpdates(listOf(a), via = PublicationLog.VIA_MANUAL)
        assertEquals(1, deliver())
        assertNotNull(shown(a))
    }

    @Test fun t10_changingThePersonalStatusUpdatesTheCalendar() = runBlocking {
        val a = work("md-a", "A", regular(8, 7, lastAgo = 2))
        assertTrue(calendar().days.any { d -> d.items.any { it.work.workId == a } })
        db.libraryDao().upsert(db.libraryDao().get(a)!!.copy(status = ReadingStatus.COMPLETED.name))
        assertTrue(calendar().days.none { d -> d.items.any { it.work.workId == a } })
        assertNotNull(repository.notFollowedReason(a))
        // Nada se borra: sigue en la biblioteca con su progreso, y vuelve al cambiar de nuevo.
        db.libraryDao().upsert(db.libraryDao().get(a)!!.copy(status = ReadingStatus.READING.name))
        assertTrue(calendar().days.any { d -> d.items.any { it.work.workId == a } })
        assertNull(repository.notFollowedReason(a))
    }

    // ---- 11-17: ritmo ----

    @Test fun t11_weeklyPattern() {
        val r = PublicationPattern.estimate(obs(0, 7, 14, 21, 28, 35), now, zone)
        assertEquals(Frequency.WEEKLY, r.frequency)
        assertEquals(setOf(today.dayOfWeek), r.days)
        assertEquals(Confidence.HIGH, r.confidence)
        assertEquals(Origin.TRANSLATION_DATES, r.origin)
        // Con solo las fechas de detección (la fuente no da fechas), la confianza baja.
        assertEquals(Confidence.LOW, PublicationPattern.estimate(obs(0, 7, 14, 21, 28, 35, real = false), now, zone).confidence)
    }

    @Test fun t12_biweeklyAndMonthlyPatterns() {
        val biweekly = PublicationPattern.estimate(obs(0, 14, 28, 42, 56), now, zone)
        assertEquals(Frequency.BIWEEKLY, biweekly.frequency)
        val monthly = PublicationPattern.estimate(obs(0, 30, 60, 90), now, zone)
        assertEquals(Frequency.MONTHLY, monthly.frequency)
        // Y en el Calendario cada una sale en su próxima fecha, no cada semana.
        assertEquals(today.plusDays(14), PublicationPattern.nextDate(Frequency.BIWEEKLY, biweekly.days, today.minusDays(14), 14, today.plusDays(1)))
        assertEquals(today.plusDays(30), PublicationPattern.nextDate(Frequency.MONTHLY, emptySet(), today, 30, today.plusDays(1)))
    }

    @Test fun t13_changeOfTheUsualDay() {
        // Ocho semanas el mismo día y las 4 últimas, dos días después.
        val old = (0L..7L).map { 42 + it * 7 }.toLongArray() // otro día de la semana que las recientes
        val recent = longArrayOf(5, 12, 19, 26)
        val r = PublicationPattern.estimate(obs(*recent) + obs(*old), now, zone)
        assertEquals(Frequency.WEEKLY, r.frequency)
        assertEquals(setOf(today.minusDays(5).dayOfWeek), r.days)
        assertTrue(r.reason.startsWith("Cambió de día"))
    }

    @Test fun t14_aSingleReleaseIsNotAFixedDay() = runBlocking {
        val r = PublicationPattern.estimate(obs(2), now, zone)
        assertEquals(Frequency.UNKNOWN, r.frequency)
        assertTrue(r.days.isEmpty())
        val a = work("md-a", "A", listOf(Triple("1", null, ago(2))))
        assertNull(tracked(a).next)
        assertTrue(calendar().others.single { it.title == "Sin día fijo" }.items.any { it.first.workId == a })
    }

    @Test fun t15_noticesAndReviewsDoNotCountForThePattern() = runBlocking {
        val chapters = regular(6, 7) + listOf(
            Triple(null, "Aviso: pausa de una semana", ago(3)),
            Triple(null, "Anuncio importante", ago(10)),
        )
        val a = work("md-a", "A", chapters)
        val history = db.trackingDao().releases(a)
        assertEquals(6, history.size)
        assertEquals(Frequency.WEEKLY, tracked(a).frequency)
    }

    @Test fun t16_massImportDoesNotAlterThePattern() = runBlocking {
        // 30 capítulos antiguos subidos el mismo día y luego 5 semanales.
        val old = (1..30).map { Triple<String?, String?, String?>("$it", null, ago(60, hour = 9)) }
        val weekly = (31..35).map { i -> Triple<String?, String?, String?>("$i", null, ago((35L - i) * 7)) }
        val a = work("md-a", "A", old + weekly)
        val w = tracked(a)
        assertEquals(Frequency.WEEKLY, w.frequency)
        assertEquals(setOf(today.dayOfWeek), w.days)
        // Y lo que ya estaba al empezar a seguirla no cuenta como detectado ese día.
        assertTrue(db.trackingDao().releases(a).all { it.bulk })
    }

    @Test fun t17_manualCorrectionWinsAndCanBeUndone() = runBlocking {
        val a = work("md-a", "A", regular(8, 7, lastAgo = 1))
        mal(a, 1, "currently_publishing", 0)
        repository.tracking.setManualStatus(a, PubStatus.FINISHED)
        assertEquals(PubStatus.FINISHED, tracked(a).pub)
        assertEquals(Origin.MANUAL, tracked(a).pubOrigin)
        repository.tracking.setManualStatus(a, null)
        assertEquals(PubStatus.ONGOING, tracked(a).pub)
        // Programación a mano: los lunes; manda sobre la detección y se marca confirmada.
        repository.tracking.setManualSchedule(a, Frequency.WEEKLY, setOf(DayOfWeek.MONDAY))
        val w = tracked(a)
        assertTrue(w.manualSchedule)
        assertTrue(w.confirmed)
        assertEquals(setOf(DayOfWeek.MONDAY), w.days)
        assertEquals(DayOfWeek.MONDAY, w.next!!.dayOfWeek)
        // Pero no prueba que haya salido nada: no hay ningún aviso.
        assertTrue(events(a).isEmpty())
        repository.tracking.setManualSchedule(a, null)
        assertFalse(tracked(a).manualSchedule)
        assertEquals(setOf(today.minusDays(1).dayOfWeek), tracked(a).days)
    }

    // ---- 18-20 ----

    @Test fun t18_preferencesAndHistoryAreRestoredWithoutAnAvalanche() = runBlocking {
        val settings = SettingsRepository(context)
        settings.setCalendarIncludePlanned(true)
        settings.setCalendarExpectedDayHours(1)
        val a = work("md-a", "A", regular(8, 7, lastAgo = 1))
        repository.tracking.setManualStatus(a, PubStatus.HIATUS)
        repository.tracking.setManualSchedule(a, Frequency.WEEKLY, setOf(DayOfWeek.FRIDAY))
        feeds["md-a"] = regular(9, 7, lastAgo = 0)
        repository.checkUpdates(listOf(a), via = PublicationLog.VIA_PERIODIC)
        assertEquals(PublicationLog.PENDING, events(a).single().state)
        val backups = com.mangamanhwa.app.data.backup.BackupManager(context, db, settings, extensions)
        val copy = backups.decode(backups.encode(backups.build(full = true)))
        assertEquals(1, copy.workTracking.size)
        // Copias anteriores (sin estos campos) se siguen leyendo.
        assertTrue(backups.decode("""{"app":"${com.mangamanhwa.app.data.backup.ShioriBackup.APP_ID}","format":1}""").workTracking.isEmpty())

        db.clearAllTables()
        settings.setCalendarIncludePlanned(false)
        settings.setCalendarExpectedDayHours(3)
        backups.restoreData(copy)
        val restored = repository.works.workIdOf("md-a")!!
        assertTrue(settings.current().tracking.includePlanned)
        assertEquals(1, settings.current().tracking.expectedDayHours)
        val t = db.trackingDao().get(restored)!!
        assertEquals(PubStatus.HIATUS.name, t.manualStatus)
        assertTrue(t.scheduleManual)
        assertEquals(9, db.trackingDao().releases(restored).size)
        // Lo que estaba pendiente en la copia no se avisa de golpe al restaurar.
        assertEquals(PublicationLog.SKIPPED, events(restored).single().state)
        assertEquals(0, deliver())
        // Y la siguiente revisión solo fija el punto de partida (sin avisar de lo publicado desde la copia).
        feeds["md-a"] = regular(12, 7, lastAgo = 0)
        repository.checkUpdates(listOf(restored), via = PublicationLog.VIA_PERIODIC)
        assertEquals(0, deliver())
        assertEquals(1, events(restored).size)
    }

    @Test fun t19_anExpectedReleaseThatDoesNotHappen() = runBlocking {
        // Sale cada semana el día de ayer; ayer no salió nada.
        val a = work("md-a", "A", regular(8, 7, lastAgo = 8))
        repository.checkUpdates(listOf(a), via = PublicationLog.VIA_PERIODIC)
        assertTrue(events(a).isEmpty())
        assertEquals(0, deliver())
        val w = tracked(a)
        assertEquals(today.plusDays(6), w.next) // pasa a la semana siguiente, sin inventar nada
        assertTrue(calendar().days.flatMap { it.items }.none { it.badge == DayBadge.AVAILABLE })
    }

    @Test fun t20_originalReleasedButNoTranslationYet() = runBlocking {
        // Hoy es su día, pero el capítulo en español aún no está: «Pendiente», nunca «Disponible» ni aviso.
        val a = work("md-a", "A", regular(8, 7, lastAgo = 7))
        mal(a, 1, "currently_publishing", 0)
        val item = calendar().days[0].items.single { it.work.workId == a }
        assertEquals(DayBadge.PENDING, item.badge)
        assertTrue(events(a).isEmpty())
    }

    // ---- 21-25: detección ----

    @Test fun t21_releaseOnTheActiveSource() = runBlocking {
        val a = work("md-a", "A", regular(8, 7, lastAgo = 7))
        feeds["md-a"] = regular(9, 7, lastAgo = 0)
        repository.checkUpdates(listOf(a), via = PublicationLog.VIA_PERIODIC)
        val e = events(a).single()
        assertNull(e.foundIn)
        assertEquals(1, deliver())
        assertFalse(shadowOf(shown(a)).contentText.toString().contains("(en "))
        assertEquals(DayBadge.AVAILABLE, calendar().days[0].items.single { it.work.workId == a }.badge)
    }

    @Test fun t22_releaseFoundInALinkedAlternative() = runBlocking {
        val a = work("md-a", "A", regular(8, 7, lastAgo = 7))
        repository.works.attach(a, "md-b")
        feeds["md-b"] = regular(9, 7, lastAgo = 0)
        repository.checkUpdates(listOf(a), via = PublicationLog.VIA_PERIODIC)
        val e = events(a).single()
        assertEquals(9.0, e.chapterNumber!!, 0.0)
        assertEquals("MangaDex", e.foundIn)
        // No cambia de fuente ni da el capítulo por leído en la activa.
        val entry = db.libraryDao().get(a)!!
        assertEquals("md-a", entry.sourceId)
        assertEquals(8.0, entry.latestChapter!!, 0.0)
        assertEquals("MangaDex", db.trackingDao().get(a)!!.altSource)
        assertEquals(1, deliver())
        assertTrue(shadowOf(shown(a)).contentText.toString().contains("(en MangaDex)"))
        // Como mucho cada 6 horas: otra revisión enseguida no vuelve a preguntar a la alternativa.
        asked.clear()
        repository.checkUpdates(listOf(a), via = PublicationLog.VIA_PERIODIC)
        assertFalse("md-b" in asked)
    }

    @Test fun t23_noDuplicateBetweenProviders() = runBlocking {
        val a = work("md-a", "A", regular(8, 7, lastAgo = 7))
        repository.works.attach(a, "md-b")
        feeds["md-b"] = regular(9, 7, lastAgo = 0)
        repository.checkUpdates(listOf(a), via = PublicationLog.VIA_PERIODIC)
        assertEquals(1, deliver())
        // Luego llega a la fuente activa: es el mismo capítulo, no se avisa otra vez.
        feeds["md-a"] = regular(9, 7, lastAgo = 0)
        repository.checkUpdates(listOf(a), via = PublicationLog.VIA_PERIODIC)
        assertEquals(1, events(a).size)
        assertEquals(0, deliver())
    }

    @Test fun t24_detectionByManualUpdate() = runBlocking {
        val a = work("md-a", "A", regular(8, 7, lastAgo = 1))
        val done = work("md-c", "C", regular(8, 7, lastAgo = 1), ReadingStatus.COMPLETED)
        feeds["md-a"] = regular(9, 7, lastAgo = 0)
        feeds["md-c"] = regular(9, 7, lastAgo = 0)
        asked.clear()
        repository.checkUpdates(via = PublicationLog.VIA_MANUAL)
        // La actualización manual revisa todas, también las que no se siguen.
        assertTrue("md-a" in asked && "md-c" in asked)
        assertEquals(PublicationLog.VIA_MANUAL, events(a).single().via)
        assertEquals(1, deliver())
        assertNotNull(shown(a))
        assertNull(shown(done))
        assertTrue(events(done).single().note!!.startsWith("Obra no seguida"))
    }

    @Test fun t25_automaticDetectionChecksOnlyWhatIsDue() = runBlocking {
        val a = work("md-a", "A", regular(8, 7, lastAgo = 1))
        val b = work("md-b", "B", regular(8, 7, lastAgo = 1))
        val c = work("md-c", "C", regular(8, 7, lastAgo = 1), ReadingStatus.DROPPED)
        // A se revisó hace 7 horas (le toca), B hace un momento (no), C no se sigue (nunca).
        val old = System.currentTimeMillis() - 7 * 3_600_000L
        db.libraryDao().upsert(db.libraryDao().get(a)!!.copy(lastCheckedAt = old))
        db.libraryDao().upsert(db.libraryDao().get(c)!!.copy(lastCheckedAt = old))
        feeds["md-a"] = regular(9, 7, lastAgo = 0)
        asked.clear()
        repository.checkDue()
        assertEquals(listOf("md-a"), asked.distinct())
        assertEquals(PublicationLog.VIA_PERIODIC, events(a).single().via)
        assertTrue(events(b).isEmpty())
        // El día previsto se mira más a menudo (3 horas de serie).
        val w = tracked(b)
        assertEquals(3, TrackingPolicy.intervalHours(w.inclusion.level, true, prefs))
        assertEquals(6, TrackingPolicy.intervalHours(w.inclusion.level, false, prefs))
    }

    // ---- 26-30 ----

    @Test fun t26_pendingNoticeSurvivesARestart() = runBlocking {
        val a = work("md-a", "A", regular(8, 7, lastAgo = 7))
        feeds["md-a"] = regular(9, 7, lastAgo = 0)
        repository.checkUpdates(listOf(a), via = PublicationLog.VIA_PERIODIC)
        // La app se cierra antes de avisar: otro proceso (repositorio nuevo) con la misma base de datos.
        repository = newRepository()
        assertEquals(PublicationLog.PENDING, events(a).single().state)
        assertEquals(1, deliver())
        assertNotNull(shown(a))
    }

    @Test fun t27_coexistenceWithAutomaticDownloads() = runBlocking {
        // Terminada de leer pero con descarga automática: no sale en el Calendario ni avisa, pero se sigue
        // comprobando una vez al día y la descarga recibe los capítulos nuevos.
        val a = work("md-a", "A", regular(8, 7, lastAgo = 1), ReadingStatus.COMPLETED)
        repository.tracking.autoDownloadWorks = { setOf(a) }
        val w = tracked(a)
        assertFalse(w.inclusion.included)
        assertEquals(CheckLevel.MINIMAL, w.inclusion.level)
        db.libraryDao().upsert(db.libraryDao().get(a)!!.copy(lastCheckedAt = System.currentTimeMillis() - 25 * 3_600_000L))
        val received = mutableListOf<String>()
        repository.onChaptersChecked = { workId, _ -> received += workId }
        feeds["md-a"] = regular(9, 7, lastAgo = 0)
        repository.checkDue()
        assertEquals(listOf(a), received)
        assertEquals(0, deliver())
        assertEquals(PublicationLog.SKIPPED, events(a).single().state)
    }

    @Test fun t28_longReadingSessionDoesNotHideOtherNotices() = runBlocking {
        val a = work("md-a", "A", regular(8, 7, lastAgo = 7))
        val reading = Chapter("md-a-5", "md-a", "5", null, null, "es", listOf("g"), 20, ago(21))
        repository.saveProgress(reading, 3, 20)
        feeds["md-a"] = regular(9, 7, lastAgo = 0)
        repository.checkUpdates(listOf(a), via = PublicationLog.VIA_PERIODIC)
        // Leyendo otro capítulo de la misma obra: el aviso del 9 sale igual.
        assertEquals(PublicationLog.PENDING, events(a).single().state)
        // Si se abre el 9 en el lector antes de avisar, ese aviso sobra (se apunta por qué) y no sale.
        repository.saveProgress(Chapter("md-a-9", "md-a", "9", null, null, "es", listOf("g"), 20, ago(0)), 0, 20)
        val e = events(a).single()
        assertEquals(PublicationLog.SEEN, e.state)
        assertEquals(PublicationLog.NOTE_READING, e.note)
        assertEquals(0, deliver())
    }

    @Test fun t29_lossOfConnection() = runBlocking {
        val a = work("md-a", "A", regular(8, 7, lastAgo = 1))
        val before = db.libraryDao().get(a)!!
        db.libraryDao().upsert(before.copy(lastCheckedAt = 1))
        repository.isOnline = { false }
        feeds["md-a"] = regular(9, 7, lastAgo = 0)
        asked.clear()
        val result = repository.checkDue()
        assertTrue(result.offline)
        assertTrue(asked.isEmpty())
        assertTrue(events(a).isEmpty())
        assertEquals(1L, db.libraryDao().get(a)!!.lastCheckedAt) // sigue pendiente de revisar
        repository.isOnline = { true }
        repository.checkDue()
        assertEquals(1, events(a).size)
    }

    @Test fun t30_dayAndTimeZoneChanges() = runBlocking {
        // Publicaciones a las 23:30 UTC: en Tokio son ya el día siguiente.
        val utc = ZoneId.of("UTC")
        val tokyo = ZoneId.of("Asia/Tokyo")
        val base = LocalDate.now(utc)
        val list = (0L..5L).map { Observation(base.minusDays(it * 7).atTime(23, 30).atZone(utc).toInstant(), true) }
        val inUtc = PublicationPattern.estimate(list, now, utc)
        val inTokyo = PublicationPattern.estimate(list, now, tokyo)
        assertEquals(setOf(base.dayOfWeek), inUtc.days)
        assertEquals(setOf(base.dayOfWeek.plus(1)), inTokyo.days)
        // Al cambiar de zona, lo guardado se recalcula sin peticiones.
        val a = work("md-a", "A", regular(8, 7, lastAgo = 2))
        val other = if (zone.id == "Asia/Tokyo") utc else tokyo
        asked.clear()
        assertEquals(1, repository.tracking.recomputeIfZoneChanged(other))
        assertTrue(asked.isEmpty())
        assertEquals(other.id, db.trackingDao().get(a)!!.zone)
        // Cambio de día: lo previsto para mañana pasa a «hoy» en el Calendario de mañana.
        repository.tracking.recomputeIfZoneChanged(zone)
        val w = tracked(a)
        val tomorrow = CalendarViewModel.build(listOf(w.copy(next = w.next)), prefs, w.next!!.minusDays(1), zone)
        assertTrue(tomorrow.days[1].items.any { it.work.workId == a })
    }
}

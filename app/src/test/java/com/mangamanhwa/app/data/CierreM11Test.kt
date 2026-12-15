package com.mangamanhwa.app.data

import android.Manifest
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import com.mangamanhwa.app.data.calendar.Confidence
import com.mangamanhwa.app.data.calendar.DateKind
import com.mangamanhwa.app.data.calendar.Frequency
import com.mangamanhwa.app.data.calendar.Origin
import com.mangamanhwa.app.data.calendar.PubStatus
import com.mangamanhwa.app.data.calendar.PubStatusResolver
import com.mangamanhwa.app.data.calendar.ScheduleKind
import com.mangamanhwa.app.data.calendar.StatusClaim
import com.mangamanhwa.app.data.calendar.TrackedWork
import com.mangamanhwa.app.data.calendar.TrackingPrefs
import com.mangamanhwa.app.data.calendar.WorkTrackingEntity
import com.mangamanhwa.app.data.extensions.ExtensionCatalog
import com.mangamanhwa.app.data.extensions.ExtensionManager
import com.mangamanhwa.app.data.extensions.ExtensionRepoClient
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.data.mal.MalMetaEntity
import com.mangamanhwa.app.data.meta.CatalogMatcher
import com.mangamanhwa.app.data.meta.CatalogQuery
import com.mangamanhwa.app.data.meta.ExternalMetaEntity
import com.mangamanhwa.app.data.meta.MangaUpdatesApi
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
import okio.Buffer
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
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId

/**
 * Cierre correctivo de M1.1: las 25 pruebas de regresión y las 5 de los avisos mientras se lee, con datos
 * controlados (MangaDex y MangaUpdates simulados; ninguna petición real). Las que necesitan la cola de
 * descargas de verdad están en [AutoDownloadsTest] (13, 20, 23 y aviso 5); las del gestor de repositorios
 * (24 y 25), en [RepoManagerTest]. Son simulaciones, no pruebas en el teléfono.
 */
@RunWith(RobolectricTestRunner::class)
class CierreM11Test {
    private val context = RuntimeEnvironment.getApplication()
    private val json = Json { ignoreUnknownKeys = true }
    private lateinit var db: AppDatabase
    private lateinit var repository: MangaRepository
    private lateinit var extensions: ExtensionManager
    private var prefs = TrackingPrefs()
    private val zone: ZoneId = ZoneId.systemDefault()
    private val today: LocalDate get() = LocalDate.now(zone)

    /** Capítulos de cada obra en MangaDex simulado: (número, fecha ISO o null). */
    private val feeds = HashMap<String, List<Pair<String, String?>>>()
    /** Idioma de los capítulos de cada obra (español si no se dice). */
    private val langs = HashMap<String, String>()
    /** Referencias que han pedido sus capítulos. */
    private val asked = mutableListOf<String>()
    /** Se llama al pedir capítulos (para mirar el Calendario mientras se revisa). */
    private var onFeed: (() -> Unit)? = null

    /** MangaUpdates simulado: respuestas por ruta y peticiones recibidas. */
    private val mu = HashMap<String, Pair<Int, String>>()
    private val muRequests = mutableListOf<okhttp3.Request>()

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val url = request.url
        if (url.host == "api.mangaupdates.com") {
            synchronized(muRequests) { muRequests += request }
            val key = request.method + " " + url.encodedPath
            val (code, body) = mu[key] ?: (404 to "{}")
            return@addInterceptor Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("x")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }
        val id = url.pathSegments.getOrNull(1).orEmpty()
        val list = feeds[id].orEmpty()
        val lang = langs[id] ?: "es"
        val items = list.joinToString(",") { (n, date) ->
            val d = date?.let { ""","readableAt":"$it"""" } ?: ""
            """{"id":"$id-$n","attributes":{"chapter":"$n","translatedLanguage":"$lang","pages":20$d}}"""
        }
        val body = if (url.pathSegments.lastOrNull() == "feed") {
            synchronized(asked) { asked += id }
            onFeed?.invoke()
            """{"data":[$items],"total":${list.size}}"""
        } else {
            "{}"
        }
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
            it.mangaUpdates = MangaUpdatesApi(client, json)
        }
    }

    @After fun tearDown() = db.close()

    // ---- Ayudas ----

    private fun ago(daysAgo: Long, hour: Int = 12): String = today.minusDays(daysAgo).atTime(hour, 0).atZone(zone).toInstant().toString()

    private fun millisAgo(daysAgo: Long): Long = today.minusDays(daysAgo).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

    /** Capítulos 1..n, uno cada [every] días, el último hace [lastAgo] días. */
    private fun regular(n: Int, every: Long, lastAgo: Long = 0, from: Int = 1): List<Pair<String, String?>> =
        (from until from + n).map { i -> "$i" to ago(lastAgo + (from + n - 1 - i) * every) }

    /** Capítulos 1..n sin fecha (la fuente no la da). */
    private fun undated(n: Int) = (1..n).map { "$it" to null as String? }

    /**
     * Una obra en la biblioteca como la deja la versión anterior: sin revisar con el seguimiento nuevo
     * (sin historial importado). [latest]: el último capítulo que ya conocía; [checkedAgoMs]: hace cuánto
     * se revisó por última vez.
     */
    private suspend fun legacyWork(
        source: String,
        title: String,
        chapters: List<Pair<String, String?>>,
        status: ReadingStatus = ReadingStatus.READING,
        latest: Double? = chapters.lastOrNull()?.first?.toDouble(),
        checkedAgoMs: Long = 10 * 60_000L,
        updateDay: Int? = null,
        updatePattern: String? = null,
    ): String {
        val workId = repository.works.ensure(source, title)
        feeds[source] = chapters
        db.libraryDao().upsert(
            LibraryEntity(
                workId, title, null, "ko", status.name, 1, 1,
                latestChapter = latest,
                sourceId = source,
                updateDay = updateDay,
                updatePattern = updatePattern,
                lastCheckedAt = System.currentTimeMillis() - checkedAgoMs,
            ),
        )
        return workId
    }

    /** Una obra nueva añadida y revisada por primera vez (la revisión hace la importación del historial). */
    private suspend fun work(source: String, title: String, chapters: List<Pair<String, String?>>, status: ReadingStatus = ReadingStatus.READING): String {
        val workId = repository.works.ensure(source, title)
        db.libraryDao().upsert(LibraryEntity(workId, title, null, "ko", status.name, 1, 1, sourceId = source))
        feeds[source] = chapters
        repository.checkUpdates(listOf(workId), via = PublicationLog.VIA_PERIODIC)
        return workId
    }

    /** Copia de la base de datos previa a la migración (como la de db-copias), con los días de entonces. */
    private fun preMigrationCopy(rows: List<Triple<String, Int, String>>, lastChapterAt: Long, version: Int = 17): File {
        val dir = File(context.filesDir, "db-copias-test").apply { mkdirs() }
        val file = File(dir, "manga-v$version-${System.currentTimeMillis() - 86_400_000L}.db")
        file.delete()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { d ->
            d.execSQL("CREATE TABLE library (mangaId TEXT PRIMARY KEY NOT NULL, title TEXT, updateDay INTEGER, updatePattern TEXT, lastChapterAt INTEGER, lastCheckedAt INTEGER NOT NULL DEFAULT 0)")
            rows.forEach { (id, day, pattern) ->
                d.execSQL("INSERT INTO library VALUES (?, 't', ?, ?, ?, 5)", arrayOf<Any>(id, day, pattern, lastChapterAt))
            }
        }
        return file
    }

    private suspend fun tracked(workId: String): TrackedWork =
        repository.tracking.tracked(listOf(db.libraryDao().get(workId)!!), today).single()

    private suspend fun calendar() = CalendarViewModel.build(repository.tracking.tracked(db.libraryDao().getAll(), today), prefs, today, zone)

    private suspend fun onADay(workId: String) = calendar().days.flatMap { it.items }.firstOrNull { it.work.workId == workId }

    private suspend fun deliver() = PublicationNotifier.deliverPending(context, repository.publications, true) { repository.notFollowedReason(it) }

    private suspend fun events(workId: String) = repository.publications.all().filter { it.workId == workId }

    private suspend fun mal(workId: String, malId: Int, status: String, chapters: Int = 0) {
        repository.works.attach(workId, MalIds.of(malId))
        db.malMetaDao().upsert(MalMetaEntity(malId, "t", "", "manhwa", "", null, "", chapters, status, System.currentTimeMillis()))
    }

    private fun muSearch(vararg hits: Triple<Long, String, String>) {
        mu["POST /v1/series/search"] = 200 to """{"results":[${hits.joinToString(",") { (id, title, type) ->
            """{"record":{"series_id":$id,"title":"$title","type":"$type","year":"2020"},"hit_title":"$title"}"""
        }}]}"""
    }

    private fun muSeries(id: Long, title: String, type: String, status: String, authors: List<String>, updatedDaysAgo: Long = 2) {
        val ts = (System.currentTimeMillis() - updatedDaysAgo * 86_400_000L) / 1000
        mu["GET /v1/series/$id"] = 200 to """{"series_id":$id,"title":"$title","url":"https://www.mangaupdates.com/series/x","type":"$type","year":"2020",""" +
            """"status":"${status.replace("\n", "\\n")}","associated":[],"authors":[${authors.joinToString(",") { """{"name":"$it","type":"Author"}""" }}],""" +
            """"last_updated":{"timestamp":$ts}}"""
    }

    private fun chapter(source: String, n: String, daysAgo: Long = 0) = Chapter("$source-$n", source, n, null, null, "es", listOf("g"), 20, ago(daysAgo))

    // ---- 1-4: el Calendario tras actualizar ----

    @Test fun r01_migrationWithPreviouslyCalculatedDates() = runBlocking {
        // Días que no son hoy: el día de su publicación, mientras no sale nada, la etiqueta es «Pendiente»
        // (antes la prueba fijaba martes y viernes y fallaba esos días de la semana).
        val dayA = today.plusDays(2).dayOfWeek
        val dayB = today.plusDays(4).dayOfWeek
        // La v1.0.87 ya revisó A (su día se perdió en la biblioteca: lo reescribió); B aún no se revisó.
        val a = legacyWork("md-a", "A", undated(20))
        db.trackingDao().upsert(listOf(WorkTrackingEntity(a, frequency = Frequency.UNKNOWN.name, computedAt = 1)))
        val b = legacyWork("md-b", "B", undated(10), updateDay = dayB.value, updatePattern = "WEEKLY")
        val copy = preMigrationCopy(listOf(Triple(a, dayA.value, "WEEKLY")), lastChapterAt = millisAgo(6))
        val before = copy.readBytes()
        assertEquals(2, repository.recoverPreviousSchedules(listOf(copy)))
        // La copia solo se lee: no cambia.
        assertTrue(before.contentEquals(copy.readBytes()))
        val wa = tracked(a)
        assertEquals(Frequency.WEEKLY, wa.frequency)
        assertEquals(setOf(dayA), wa.days)
        assertEquals(ScheduleKind.PROVISIONAL, wa.kind)
        assertEquals(Origin.PREVIOUS, wa.scheduleOrigin)
        assertEquals(Confidence.LOW, wa.confidence)
        assertTrue(wa.scheduleReason.contains("copia de la base de datos anterior"))
        val wb = tracked(b)
        assertEquals(setOf(dayB), wb.days)
        assertTrue(wb.scheduleReason.contains("base de datos actual"))
        // Y en el Calendario, en su día, marcadas como provisionales (no «Sin día fijo»).
        assertEquals(DayBadge.PROVISIONAL, onADay(a)!!.badge)
        assertEquals(DayBadge.PROVISIONAL, onADay(b)!!.badge)
        assertTrue(calendar().others.none { g -> g.items.any { it.first.workId == a || it.first.workId == b } })
    }

    @Test fun r02_manualSchedulesAreKept() = runBlocking {
        val a = legacyWork("md-a", "A", undated(20))
        // Días que no son hoy: el día de su publicación, mientras no sale nada, la etiqueta es «Pendiente».
        val manualDay = today.plusDays(2).dayOfWeek
        repository.tracking.setManualSchedule(a, Frequency.WEEKLY, setOf(manualDay))
        repository.tracking.setManualStatus(a, PubStatus.ONGOING)
        val copy = preMigrationCopy(listOf(Triple(a, today.plusDays(3).dayOfWeek.value, "WEEKLY")), lastChapterAt = millisAgo(6))
        repository.recoverPreviousSchedules(listOf(copy))
        repository.priorityCheck()
        val w = tracked(a)
        assertEquals(ScheduleKind.MANUAL, w.kind)
        assertEquals(setOf(manualDay), w.days)
        assertEquals(PubStatus.ONGOING, w.pub)
        assertEquals(Origin.MANUAL, w.pubOrigin)
        assertEquals(DayBadge.MANUAL, onADay(a)!!.badge)
    }

    @Test fun r03_calendarIsNotEmptyDuringTheFirstCheck() = runBlocking {
        val ids = (1..4).map { i -> legacyWork("md-$i", "Obra $i", undated(10)) }
        val copy = preMigrationCopy(ids.map { Triple(it, today.plusDays(2).dayOfWeek.value, "WEEKLY") }, lastChapterAt = millisAgo(3))
        repository.recoverPreviousSchedules(listOf(copy))
        assertTrue(ids.all { runBlocking { onADay(it) } != null })
        // Mientras se revisan (cada vez que se piden capítulos), el Calendario sigue con sus días.
        val seen = mutableListOf<Int>()
        onFeed = { seen += runBlocking { calendar().days.sumOf { d -> d.items.count { it.work.workId in ids } } } }
        repository.priorityCheck()
        onFeed = null
        assertEquals(4, seen.size)
        assertTrue("Calendario durante la revisión: $seen", seen.all { it == 4 })
        // Después, la fuente no da fechas: el día anterior sigue como provisional.
        assertTrue(ids.all { runBlocking { onADay(it)?.badge } == DayBadge.PROVISIONAL })
    }

    @Test fun r04_priorityCheckRightAfterUpdating() = runBlocking {
        // Revisada hace 10 minutos con la versión anterior: igualmente se revisa ya (no a las 6 horas).
        val a = legacyWork("md-a", "A", regular(8, 7, lastAgo = 2))
        val dropped = legacyWork("md-d", "D", regular(8, 7, lastAgo = 2), status = ReadingStatus.DROPPED)
        asked.clear()
        repository.priorityCheck()
        assertEquals(listOf("md-a"), asked.distinct()) // las que no se siguen no se revisan
        assertNotNull(db.trackingDao().get(a)!!.historyImportedAt)
        assertNull(db.trackingDao().get(dropped)?.historyImportedAt)
        val w = tracked(a)
        assertEquals(Frequency.WEEKLY, w.frequency)
        assertEquals(setOf(today.minusDays(2).dayOfWeek), w.days)
        // Hecha una vez: no se repite.
        asked.clear()
        repository.priorityCheck()
        assertTrue(asked.isEmpty())
        assertTrue(repository.tracking.duePeriodic(db.libraryDao().getAll()).none { it.mangaId == a })
    }

    // ---- 5-13: historial y confianza ----

    @Test fun r05_historicalDatesAreImported() = runBlocking {
        val a = work("md-a", "A", regular(6, 7, lastAgo = 1))
        val t = db.trackingDao().get(a)!!
        assertNotNull(t.historyImportedAt)
        assertTrue(t.historyNote!!, t.historyNote!!.startsWith("6 fechas de MangaDex"))
        val history = db.trackingDao().releases(a).sortedBy { it.chapterNumber }
        assertEquals(6, history.size)
        // La fecha es la de la fuente (disponible en español), nunca la de la revisión.
        history.forEachIndexed { i, r ->
            assertEquals(java.time.Instant.parse(ago(1 + (5 - i) * 7L)).toEpochMilli(), r.publishedAt)
            assertEquals(DateKind.AVAILABLE_ES.name, r.dateKind)
        }
    }

    @Test fun r06_immediatePatternWithEnoughEvidence() = runBlocking {
        val a = work("md-a", "A", regular(8, 7, lastAgo = 3))
        val w = tracked(a)
        assertEquals(Frequency.WEEKLY, w.frequency)
        assertEquals(Confidence.HIGH, w.confidence)
        assertEquals(ScheduleKind.PATTERN, w.kind)
        assertEquals(today.plusDays(4), w.next)
        assertEquals(DayBadge.HABITUAL, calendar().days[4].items.single { it.work.workId == a }.badge)
    }

    @Test fun r07_provisionalEstimate() = runBlocking {
        val a = work("md-a", "A", regular(3, 7, lastAgo = 2))
        val w = tracked(a)
        assertEquals(Frequency.WEEKLY, w.frequency)
        assertEquals(Confidence.LOW, w.confidence)
        assertEquals(ScheduleKind.PROVISIONAL, w.kind)
        assertTrue(w.scheduleReason.startsWith("Estimación provisional"))
        assertEquals(DayBadge.PROVISIONAL, onADay(a)!!.badge)
        // Una sola publicación no es un patrón.
        val b = work("md-b", "B", regular(1, 7, lastAgo = 2))
        assertEquals(Frequency.UNKNOWN, tracked(b).frequency)
        assertNull(onADay(b))
    }

    @Test fun r08_workWithoutDates() = runBlocking {
        val a = work("md-a", "A", undated(30))
        val w = tracked(a)
        assertEquals(Frequency.UNKNOWN, w.frequency)
        assertNull(w.next)
        assertEquals(ScheduleKind.UNKNOWN, w.kind)
        assertTrue(db.trackingDao().get(a)!!.historyNote!!.startsWith("Ninguna fuente consultada da fechas"))
        assertTrue(db.trackingDao().releases(a).all { it.publishedAt == null && it.dateKind == null })
        assertTrue(calendar().others.single { it.title == "Sin día fijo" }.items.any { it.first.workId == a })
    }

    @Test fun r09_irregularWork() = runBlocking {
        val gaps = listOf(0L, 3, 12, 14, 29, 33, 50, 61, 64, 80)
        val a = work("md-a", "A", gaps.reversed().mapIndexed { i, d -> "${i + 1}" to ago(d) })
        val w = tracked(a)
        assertEquals(Frequency.IRREGULAR, w.frequency)
        assertEquals(ScheduleKind.IRREGULAR, w.kind)
        assertNull(w.next)
        assertNull(onADay(a))
    }

    @Test fun r10_datesFromACompatibleAlternative() = runBlocking {
        // La fuente activa no da fechas; la otra fuente vinculada (en español) sí.
        val workId = repository.works.ensure("md-a", "A")
        repository.works.attach(workId, "md-b")
        feeds["md-b"] = regular(8, 7, lastAgo = 1)
        val a = work("md-a", "A", undated(8))
        assertEquals(workId, a)
        val history = db.trackingDao().releases(a)
        assertTrue(history.all { it.dateKind == DateKind.ALT_AVAILABLE_ES.name && it.dateSource == "MangaDex" })
        val w = tracked(a)
        assertEquals(Frequency.WEEKLY, w.frequency)
        assertEquals(setOf(today.minusDays(1).dayOfWeek), w.days)
        assertEquals(Origin.ALT_DATES, w.scheduleOrigin)
        assertTrue(db.trackingDao().get(a)!!.historyNote!!.contains("8 de MangaDex"))
        // Solo su lista de capítulos: ningún capítulo de la otra fuente se apunta como nuevo.
        assertTrue(events(a).isEmpty())
        assertEquals("md-a", db.libraryDao().get(a)!!.sourceId)
    }

    @Test fun r11_originalOrOtherLanguageDatesAreNotSpanishDates() = runBlocking {
        // La otra fuente tiene el capítulo en inglés (otra traducción): no dice cuándo salió en español.
        val workId = repository.works.ensure("md-a", "A")
        repository.works.attach(workId, "md-b")
        feeds["md-b"] = regular(8, 7, lastAgo = 1)
        langs["md-b"] = "en"
        val a = work("md-a", "A", undated(8))
        assertTrue(db.trackingDao().releases(a).all { it.publishedAt == null })
        assertEquals(Frequency.UNKNOWN, tracked(a).frequency)
        // Ni los capítulos de la obra original (MyAnimeList) cuentan como publicados en español.
        mal(a, 1, "currently_publishing", 0)
        assertEquals(Frequency.UNKNOWN, tracked(a).frequency)
    }

    @Test fun r12_historicalImportDoesNotNotifyOldReleases() = runBlocking {
        // Antes de actualizar ya se conocía hasta el 20; la importación trae las fechas de los 20.
        val a = legacyWork("md-a", "A", regular(20, 7, lastAgo = 1))
        repository.priorityCheck()
        assertEquals(20, db.trackingDao().releases(a).count { it.publishedAt != null })
        assertTrue(events(a).isEmpty())
        assertEquals(0, deliver())
        // Una obra nueva tampoco avisa de lo ya publicado al añadirla.
        val b = work("md-b", "B", regular(12, 7, lastAgo = 0))
        assertTrue(events(b).isEmpty())
        // Lo publicado después, sí.
        feeds["md-a"] = regular(21, 7, lastAgo = 0)
        repository.checkUpdates(listOf(a), via = PublicationLog.VIA_PERIODIC)
        assertEquals(listOf(21.0), events(a).map { it.chapterNumber })
    }

    // 13 (sin descargas duplicadas por la importación): AutoDownloadsTest.cierre13_historicalImportQueuesNoDownloads

    // ---- 14-17: catálogos públicos ----

    @Test fun r14_catalogContradictions() = runBlocking {
        val now = System.currentTimeMillis()
        val day = 86_400_000L
        fun claim(o: Origin, s: PubStatus, updatedDaysAgo: Long?, id: Confidence = Confidence.HIGH) =
            StatusClaim(o, s, id, updatedDaysAgo?.let { now - it * day }, now)
        // Terminada en uno y en publicación en otro, ambos recientes: queda pendiente de confirmar.
        val disputed = PubStatusResolver.resolveAll(null, listOf(claim(Origin.MAL, PubStatus.FINISHED, 10), claim(Origin.MANGAUPDATES, PubStatus.ONGOING, 2)), null, Origin.NONE, now)
        assertEquals(PubStatus.DISPUTED, disputed.status)
        assertEquals(Origin.CATALOGS, disputed.origin)
        assertTrue(disputed.note!!.startsWith("Se contradicen"))
        // No es una votación: dos catálogos contra uno no deciden.
        val two = PubStatusResolver.resolveAll(
            null,
            listOf(claim(Origin.MAL, PubStatus.FINISHED, 10), claim(Origin.MANGAUPDATES, PubStatus.ONGOING, 2), claim(Origin.ANILIST, PubStatus.ONGOING, 3)),
            null, Origin.NONE, now,
        )
        assertEquals(PubStatus.DISPUTED, two.status)
        // Una ficha reciente frente a otra de hace más de medio año: manda la reciente.
        val stale = PubStatusResolver.resolveAll(null, listOf(claim(Origin.MAL, PubStatus.ONGOING, 400), claim(Origin.MANGAUPDATES, PubStatus.FINISHED, 5)), null, Origin.NONE, now)
        assertEquals(PubStatus.FINISHED, stale.status)
        // Diferencia menor (en publicación frente a hiatus): la más reciente.
        val minor = PubStatusResolver.resolveAll(null, listOf(claim(Origin.MAL, PubStatus.ONGOING, 300), claim(Origin.MANGAUPDATES, PubStatus.HIATUS, 4)), null, Origin.NONE, now)
        assertEquals(PubStatus.HIATUS, minor.status)
        // Una identidad dudosa no cuenta.
        val weak = PubStatusResolver.resolveAll(null, listOf(claim(Origin.MAL, PubStatus.ONGOING, 10), claim(Origin.MANGAUPDATES, PubStatus.FINISHED, 1, Confidence.LOW)), null, Origin.NONE, now)
        assertEquals(PubStatus.ONGOING, weak.status)
        // Lo puesto a mano manda siempre.
        assertEquals(Origin.MANUAL, PubStatusResolver.resolveAll(PubStatus.HIATUS.name, listOf(claim(Origin.MAL, PubStatus.FINISHED, 1)), null, Origin.NONE, now).origin)

        // En la obra: MyAnimeList dice terminada y MangaUpdates en publicación → «Pendiente de confirmar»,
        // y se sigue comprobando (no se excluye por una contradicción).
        val a = work("md-a", "A", regular(8, 7, lastAgo = 2))
        mal(a, 1, "finished", 8)
        db.externalMetaDao().upsert(
            ExternalMetaEntity(a, Origin.MANGAUPDATES.name, "9", null, "A", "Manhwa", 2020, PubStatus.ONGOING.name, "8 Chapters (Ongoing)", null, "", "", Confidence.HIGH.name, "Mismo título, formato y autor.", now - 3 * day, now, null),
        )
        val w = tracked(a)
        assertEquals(PubStatus.DISPUTED, w.pub)
        assertTrue(w.inclusion.included)
        assertTrue(w.pubNote!!.contains("Se puede corregir a mano"))
        repository.tracking.setManualStatus(a, PubStatus.FINISHED)
        assertEquals(PubStatus.FINISHED, tracked(a).pub)
    }

    @Test fun r15_novelIsNotItsIllustratedAdaptation() {
        val manhwa = CatalogQuery(listOf("Lector Omnisciente"), WorkFormat.MANHWA, emptyList())
        val novel = MangaUpdatesApi.Hit(1, "Lector Omnisciente", null, "Novel", 2018)
        val comic = MangaUpdatesApi.Hit(2, "Lector Omnisciente", null, "Manhwa", 2020)
        assertEquals(2L, CatalogMatcher.pick(manhwa, listOf(novel, comic)).hit!!.id)
        // Si solo está la novela, no se elige nada.
        val onlyNovel = CatalogMatcher.pick(manhwa, listOf(novel))
        assertNull(onlyNovel.hit)
        assertTrue(onlyNovel.note.contains("otro formato"))
        // Y al revés: buscando la novela no vale el manhwa.
        val novelQuery = manhwa.copy(format = WorkFormat.INCOMPATIBLE)
        assertEquals(1L, CatalogMatcher.pick(novelQuery, listOf(novel, comic)).hit!!.id)
        // MangaUpdates añade el formato a algunos títulos («… (Novel)»): sigue siendo el mismo título.
        val tagged = MangaUpdatesApi.Hit(4, "Lector Omnisciente (Novel)", null, "Novel", 2018)
        assertEquals(4L, CatalogMatcher.pick(novelQuery, listOf(comic, tagged)).hit!!.id)
        assertEquals(2L, CatalogMatcher.pick(manhwa, listOf(comic, tagged)).hit!!.id)
        // Dos obras con el mismo título y formato: ninguna.
        assertNull(CatalogMatcher.pick(manhwa, listOf(comic, comic.copy(id = 3))).hit)
        // Identidad: con autor que coincide, alta; con autores distintos, baja (no se usan sus datos).
        val series = MangaUpdatesApi.Series(2, "Lector Omnisciente", null, "Manhwa", 2020, "Ongoing", emptyList(), listOf("Autora Ficticia (Story)"), null, emptyList())
        assertEquals(Confidence.HIGH, CatalogMatcher.verify(manhwa.copy(authors = listOf("Autora Ficticia")), series).identity)
        assertEquals(Confidence.LOW, CatalogMatcher.verify(manhwa.copy(authors = listOf("Otra Persona")), series).identity)
        assertEquals(Confidence.MEDIUM, CatalogMatcher.verify(manhwa, series.copy(authors = emptyList())).identity)
    }

    @Test fun r16_metadataServiceUnavailable() = runBlocking {
        val a = work("md-a", "Obra Alfa", regular(8, 7, lastAgo = 2))
        mal(a, 1, "currently_publishing", 0)
        // Primero responde bien: se guarda.
        muSearch(Triple(77L, "Obra Alfa", "Manhwa"))
        muSeries(77L, "Obra Alfa", "Manhwa", "8 Chapters (Ongoing)", emptyList())
        val ok = repository.refreshCatalog(a, force = true)!!
        assertEquals("77", ok.externalId)
        assertEquals(PubStatus.ONGOING.name, ok.status)
        // Luego el servicio falla: se conserva lo que había y todo sigue igual.
        mu["POST /v1/series/search"] = 503 to "{}"
        val kept = repository.refreshCatalog(a, force = true)!!
        assertEquals("77", kept.externalId)
        assertEquals(PubStatus.ONGOING, tracked(a).pub)
        assertEquals(Frequency.WEEKLY, tracked(a).frequency)
        // Sin conexión: no se pregunta.
        muRequests.clear()
        repository.isOnline = { false }
        assertNull(repository.refreshCatalog(a, force = true))
        assertTrue(muRequests.isEmpty())
        // Una obra nueva con el servicio caído: queda el error, sin estado inventado.
        repository.isOnline = { true }
        val b = work("md-b", "Obra Beta", regular(8, 7, lastAgo = 2))
        val failed = repository.refreshCatalog(b, force = true)!!
        assertNull(failed.externalId)
        assertNull(failed.status)
        assertTrue(failed.error!!.startsWith("Error"))
        assertEquals(PubStatus.UNKNOWN, tracked(b).pub)
    }

    @Test fun r17_publicQueriesWithoutAnAccount() = runBlocking {
        val a = work("md-a", "Obra Ficticia", regular(8, 7, lastAgo = 2))
        muSearch(Triple(5L, "Obra Ficticia", "Manhwa"), Triple(6L, "Obra Ficticia", "Novel"))
        muSeries(5L, "Obra Ficticia", "Manhwa", "Prologue + 120 Chapters (Complete)\n3 Volumes (Complete)", emptyList())
        muRequests.clear()
        val row = repository.refreshCatalog(a, force = true)!!
        assertEquals("5", row.externalId)
        assertEquals(PubStatus.FINISHED.name, row.status)
        assertEquals(120, row.totalChapters)
        assertEquals(Confidence.MEDIUM.name, row.identity)
        // Sin cuenta ni claves: ninguna cabecera de autorización, solo la API pública.
        assertTrue(muRequests.isNotEmpty())
        assertTrue(muRequests.all { it.header("Authorization") == null && it.url.host == "api.mangaupdates.com" })
        assertEquals(listOf("POST /v1/series/search", "GET /v1/series/5"), muRequests.map { it.method + " " + it.url.encodedPath })
        val search = Buffer().also { muRequests.first().body!!.writeTo(it) }.readUtf8()
        assertTrue(search.contains("Obra Ficticia"))
        // Caché: dentro de su plazo no se vuelve a preguntar.
        muRequests.clear()
        repository.refreshCatalog(a)
        assertTrue(muRequests.isEmpty())
        // El estado de MangaUpdates se usa (con su identidad suficiente) si MyAnimeList no dice nada.
        assertEquals(PubStatus.FINISHED, tracked(a).pub)
        assertEquals(Origin.MANGAUPDATES, tracked(a).pubOrigin)
    }

    // ---- 18-19 ----

    @Test fun r18_planToReadToReading() = runBlocking {
        val a = legacyWork("md-a", "A", regular(8, 7, lastAgo = 3), status = ReadingStatus.PLANNED, latest = 6.0)
        assertFalse(tracked(a).inclusion.included)
        asked.clear()
        repository.setStatus(listOf(a), ReadingStatus.READING)
        repository.statusChecks.forEach { it.join() }
        // Se revisa ya, sin esperar a la siguiente revisión periódica, y sale en su día.
        assertEquals(listOf("md-a"), asked.distinct())
        val w = tracked(a)
        assertTrue(w.inclusion.included)
        assertEquals(setOf(today.minusDays(3).dayOfWeek), w.days)
        assertNotNull(onADay(a))
        // Sin avisar de lo publicado mientras no se seguía (el 7 y el 8).
        assertTrue(events(a).isEmpty())
        assertEquals(0, deliver())
        // Volver a «Plan para leer» no borra nada.
        repository.setStatus(listOf(a), ReadingStatus.PLANNED)
        repository.statusChecks.forEach { it.join() }
        assertNotNull(db.trackingDao().get(a)!!.historyImportedAt)
        assertEquals(8, db.trackingDao().releases(a).size)
    }

    @Test fun r19_suppressionOnlyForTheChapterOpened() = runBlocking {
        val a = work("md-a", "A", regular(8, 7, lastAgo = 14))
        feeds["md-a"] = regular(10, 7, lastAgo = 0)
        repository.checkUpdates(listOf(a), via = PublicationLog.VIA_PERIODIC)
        assertEquals(2, events(a).size)
        repository.saveProgress(chapter("md-a", "9", 7), 0, 20)
        val byNumber = events(a).associateBy { it.chapterNumber }
        assertEquals(PublicationLog.SEEN, byNumber[9.0]!!.state)
        assertEquals(PublicationLog.NOTE_READING, byNumber[9.0]!!.note)
        assertEquals(PublicationLog.PENDING, byNumber[10.0]!!.state)
        assertEquals(1, deliver())
    }

    // 20 (terminadas con descarga automática): AutoDownloadsTest.cierre20_completedWorkWithAutoDownload

    // ---- 21-22 ----

    @Test fun r21_settingsPersist() = runBlocking {
        val settings = SettingsRepository(context)
        settings.setCalendarCatalogs(false)
        settings.setCalendarShowEstimated(false)
        val again = SettingsRepository(context).current().tracking
        assertFalse(again.catalogs)
        assertFalse(again.showEstimated)
        // Con la consulta desactivada no se pregunta a MangaUpdates.
        prefs = again
        val a = work("md-a", "A", regular(8, 7, lastAgo = 2))
        muRequests.clear()
        assertNull(repository.refreshCatalog(a, force = true))
        repository.refreshCatalogs(listOf(a))
        assertTrue(muRequests.isEmpty())
        settings.setCalendarCatalogs(true)
        settings.setCalendarShowEstimated(true)
        assertTrue(SettingsRepository(context).current().tracking.catalogs)
    }

    @Test fun r22_oldBackupsStillRestore() = runBlocking {
        val settings = SettingsRepository(context)
        val backups = com.mangamanhwa.app.data.backup.BackupManager(context, db, settings, extensions)
        // Copia hecha con la v1.0.87 (historial sin el tipo de fecha ni el día anterior).
        val workId = "w:copia"
        val old = """{"app":"${com.mangamanhwa.app.data.backup.ShioriBackup.APP_ID}","format":3,""" +
            """"library":[{"mangaId":"$workId","title":"Copia","coverUrl":null,"originalLanguage":"ko","status":"READING","addedAt":1,"updatedAt":1,"sourceId":"md-x","latestChapter":3.0}],""" +
            """"works":[{"id":"$workId","title":"Copia","createdAt":1}],""" +
            """"workRefs":[{"ref":"md-x","workId":"$workId","provider":"mangadex","kind":"READ","confirmed":true,"priority":0,"addedAt":1}],""" +
            """"workTracking":[{"workId":"$workId","scheduleManual":true,"manualFrequency":"WEEKLY","manualDays":4}],""" +
            """"releaseHistory":[""" + (1..3).joinToString(",") {
                """{"id":"$workId|$it","workId":"$workId","chapterKey":"$it","chapterNumber":$it.0,"publishedAt":${millisAgo(7L * (3 - it))},"detectedAt":5,"bulk":false}"""
            } + "]}"
        val copy = backups.decode(old)
        assertEquals(3, copy.releaseHistory.size)
        assertNull(copy.releaseHistory.first().dateKind)
        backups.restoreData(copy)
        val restored = repository.works.workIdOf("md-x")!!
        val t = db.trackingDao().get(restored)!!
        assertTrue(t.scheduleManual)
        assertNull(t.prevFrequency)
        assertNull(t.historyImportedAt) // se importará en su primera revisión
        assertEquals(3, db.trackingDao().releases(restored).size)
        // Y una copia nueva lleva el tipo de cada fecha.
        val a = work("md-a", "A", regular(4, 7, lastAgo = 1))
        val fresh = backups.decode(backups.encode(backups.build(full = true)))
        assertTrue(fresh.releaseHistory.filter { it.workId == a }.all { it.dateKind == DateKind.AVAILABLE_ES.name })
    }

    // 23 (lector y descargas automáticas a la vez): AutoDownloadsTest.cierre23_readerAndAutoDownloadsTogether
    // 24-25 (repositorios): RepoManagerTest

    // ---- Avisos mientras se lee (cierre de M1.1 §7) ----

    @Test fun n1_readingChapter3WhileChapter253IsPublished() = runBlocking {
        val a = work("md-a", "A", regular(252, 7, lastAgo = 7))
        repository.saveProgress(chapter("md-a", "3", 1500), 5, 20)
        feeds["md-a"] = regular(253, 7, lastAgo = 0)
        repository.checkUpdates(listOf(a), via = PublicationLog.VIA_PERIODIC)
        assertEquals(PublicationLog.PENDING, events(a).single().state)
        assertEquals(1, deliver())
        assertEquals(PublicationLog.DELIVERED, events(a).single().state)
    }

    @Test fun n2_openingTheDetailBeforeTheNoticeDoesNotSuppressIt() = runBlocking {
        val a = work("md-a", "A", regular(252, 7, lastAgo = 7))
        feeds["md-a"] = regular(253, 7, lastAgo = 0)
        repository.checkUpdates(listOf(a), via = PublicationLog.VIA_PERIODIC)
        val list = repository.chapters("md-a", refresh = true)
        repository.markSeen("md-a", 253.0, list)
        assertEquals(PublicationLog.PENDING, events(a).single().state)
        assertEquals(1, deliver())
    }

    @Test fun n3_openingChapter253DirectlyBeforeTheNotice() = runBlocking {
        val a = work("md-a", "A", regular(252, 7, lastAgo = 7))
        feeds["md-a"] = regular(253, 7, lastAgo = 0)
        repository.checkUpdates(listOf(a), via = PublicationLog.VIA_PERIODIC)
        repository.saveProgress(chapter("md-a", "253"), 0, 20)
        val e = events(a).single()
        assertEquals(PublicationLog.SEEN, e.state)
        assertEquals(PublicationLog.NOTE_READING, e.note) // el motivo queda apuntado
        assertEquals(0, deliver())
        // El registro y la etiqueta «Nuevo» no dependen del aviso.
        assertEquals(253.0, db.trackingDao().releases(a).maxOf { it.chapterNumber!! }, 0.0)
        assertTrue((db.libraryDao().get(a)!!.newMarkCount) > 0)
    }

    @Test fun n4_readingAnotherWorkWhileAReleaseIsDetected() = runBlocking {
        val a = work("md-a", "A", regular(8, 7, lastAgo = 7))
        work("md-b", "B", regular(40, 7, lastAgo = 3))
        repository.saveProgress(chapter("md-b", "12", 200), 4, 20)
        feeds["md-a"] = regular(9, 7, lastAgo = 0)
        repository.checkUpdates(listOf(a), via = PublicationLog.VIA_PERIODIC)
        assertEquals(PublicationLog.PENDING, events(a).single().state)
        assertEquals(1, deliver())
    }

    // Aviso 5 (suprimir el aviso no frena la descarga automática): AutoDownloadsTest.cierreN5_suppressedNoticeStillDownloads
}

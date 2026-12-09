package com.mangamanhwa.app.data

import androidx.room.Room
import com.mangamanhwa.app.data.extensions.ExtensionCatalog
import com.mangamanhwa.app.data.extensions.ExtensionManager
import com.mangamanhwa.app.data.extensions.ExtensionRepoClient
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.data.remote.MangaDexApi
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Auditoría v1.0.62 §9: "NUEVO" dura hasta la medianoche local. Abrir la ficha, leer o volver a
 * consultar no la quitan; los avisos no la crean; cambia sola con el día y con la zona horaria.
 */
@RunWith(RobolectricTestRunner::class)
class NewLabelTest {
    private val context = RuntimeEnvironment.getApplication()
    private val json = Json { ignoreUnknownKeys = true }
    private lateinit var db: AppDatabase
    private lateinit var repository: MangaRepository

    /** Capítulos de cada obra: (número, título, fecha de publicación). */
    private val feeds = HashMap<String, List<Triple<Int, String, String>>>()

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val url = chain.request().url
        val id = url.pathSegments.getOrNull(1).orEmpty()
        val items = feeds[id].orEmpty().joinToString(",") { (n, title, at) ->
            """{"id":"$id-$n","attributes":{"chapter":"$n","title":"$title","translatedLanguage":"es-la","pages":20,"readableAt":"$at"}}"""
        }
        val body = if (url.pathSegments.lastOrNull() == "feed") """{"data":[$items],"total":${feeds[id].orEmpty().size}}""" else "{}"
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }.build()

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val manager = ExtensionManager(context, ExtensionRepoClient(client, json), client).also { it.start() }
        runBlocking { withTimeout(20_000) { manager.ready.first { it } } }
        repository = MangaRepository(MangaDexApi(client, json), db, ExtensionCatalog(manager))
    }

    @After fun tearDown() = db.close()

    private val old = "2020-01-01T10:00:00+00:00"

    @Test fun labelSurvivesOpeningTheWorkAndRechecksAndIgnoresNotices() = runBlocking {
        val workId = repository.works.ensure("md-a", "Mago Infinito")
        db.libraryDao().upsert(LibraryEntity(workId, "Mago Infinito", null, "ko", ReadingStatus.READING.name, 1, 1, sourceId = "md-a"))
        feeds["md-a"] = (1..10).map { Triple(it, "", old) }

        // La primera revisión solo fija el punto de partida: sin etiqueta.
        repository.checkUpdates()
        assertEquals(0, NewLabel.countNow(db.libraryDao().get(workId)!!))

        // Un aviso con número no crea la etiqueta ni cuenta como capítulo.
        feeds["md-a"] = feeds["md-a"]!! + Triple(11, "Aviso: la serie entra en pausa", old)
        repository.checkUpdates()
        assertEquals(0, NewLabel.countNow(db.libraryDao().get(workId)!!))

        // Un capítulo de verdad (la fuente lo fecha hace años: no es fiable, vale la detección).
        feeds["md-a"] = feeds["md-a"]!! + Triple(12, "", old)
        repository.checkUpdates()
        val marked = db.libraryDao().get(workId)!!
        assertEquals(1, NewLabel.countNow(marked))
        val markAt = marked.newMarkAt

        // Abrir la ficha: deja de estar "sin ver", pero la etiqueta sigue.
        repository.markSeen("md-a", 12.0)
        val seen = db.libraryDao().get(workId)!!
        assertEquals(0, seen.newCount)
        assertEquals(1, NewLabel.countNow(seen))

        // Volver a consultar no reinicia la fecha ni el número.
        repository.checkUpdates()
        val again = db.libraryDao().get(workId)!!
        assertEquals(markAt, again.newMarkAt)
        assertEquals(1, NewLabel.countNow(again))

        // Otro capítulo el mismo día: se suman.
        feeds["md-a"] = feeds["md-a"]!! + Triple(13, "", old)
        repository.checkUpdates()
        assertEquals(2, NewLabel.countNow(db.libraryDao().get(workId)!!))

        // La ficha ve el capítulo 14 antes que la revisión de fondo: la etiqueta se pone igual.
        feeds["md-a"] = feeds["md-a"]!! + Triple(14, "", old)
        val listed = repository.chapters("md-a", refresh = true)
        repository.markSeen("md-a", 14.0, listed)
        assertEquals(3, NewLabel.countNow(db.libraryDao().get(workId)!!))
        repository.checkUpdates()
        assertEquals(3, NewLabel.countNow(db.libraryDao().get(workId)!!))

        // Mañana ya no hay etiqueta (sin tocar nada guardado).
        val zone = ZoneId.systemDefault()
        assertEquals(0, NewLabel.count(db.libraryDao().get(workId)!!, LocalDate.now(zone).plusDays(1), zone))
    }

    @Test fun reliablePublicationDateIsUsedOnlyWhenItIsTrustworthy() {
        val zone = ZoneId.of("America/Bogota")
        val now = Instant.parse("2026-12-09T20:00:00Z")
        val previousCheck = Instant.parse("2026-12-09T12:00:00Z").toEpochMilli()
        val good = Instant.parse("2026-12-09T15:42:10Z")
        assertEquals(good, NewLabel.reliablePublication(good, now, previousCheck, zone))
        // En el futuro: no.
        assertNull(NewLabel.reliablePublication(Instant.parse("2026-12-10T15:00:00Z"), now, previousCheck, zone))
        // Sin hora (medianoche exacta en UTC o en la zona local): no.
        assertNull(NewLabel.reliablePublication(Instant.parse("2026-12-09T00:00:00Z"), now, previousCheck, zone))
        assertNull(NewLabel.reliablePublication(Instant.parse("2026-12-09T05:00:00Z"), now, previousCheck, zone))
        // Anterior a la revisión anterior (la fuente lo subió tarde con una fecha vieja): no.
        assertNull(NewLabel.reliablePublication(Instant.parse("2026-12-08T15:42:10Z"), now, previousCheck, zone))
        assertNull(NewLabel.reliablePublication(null, now, previousCheck, zone))
    }

    @Test fun marksAddUpOnTheSameDayAndALaterDayReplacesThem() {
        val zone = ZoneId.of("Europe/Madrid")
        val morning = Instant.parse("2026-12-09T08:00:00Z")
        val evening = Instant.parse("2026-12-09T19:00:00Z")
        val tomorrow = Instant.parse("2026-12-10T09:00:00Z")
        val first = NewLabel.merge(null, 0, 1, morning, zone)
        assertEquals(morning.toEpochMilli() to 1, first)
        assertEquals(evening.toEpochMilli() to 3, NewLabel.merge(first.first, first.second, 2, evening, zone))
        assertEquals(tomorrow.toEpochMilli() to 1, NewLabel.merge(first.first, first.second, 1, tomorrow, zone))
        // Una fecha anterior a la marca no la retrasa; sin capítulos nuevos no cambia.
        assertEquals(first, NewLabel.merge(first.first, first.second, 1, Instant.parse("2026-12-08T09:00:00Z"), zone))
        assertEquals(first, NewLabel.merge(first.first, first.second, 0, evening, zone))
    }

    @Test fun theLabelFollowsTheLocalDayAndTheTimeZone() {
        // 03:30 UTC del día 10 = 22:30 del día 9 en Bogotá.
        val at = Instant.parse("2026-12-10T03:30:00Z").toEpochMilli()
        val entry = LibraryEntity("w:1", "Obra", null, "ko", ReadingStatus.READING.name, 1, 1, newMarkAt = at, newMarkCount = 2)
        val bogota = ZoneId.of("America/Bogota")
        val madrid = ZoneId.of("Europe/Madrid")
        assertEquals(2, NewLabel.count(entry, LocalDate.of(2026, 12, 9), bogota))
        assertEquals(0, NewLabel.count(entry, LocalDate.of(2026, 12, 10), bogota))
        assertEquals(2, NewLabel.count(entry, LocalDate.of(2026, 12, 10), madrid))
        assertEquals(0, NewLabel.count(entry.copy(newMarkCount = 0), LocalDate.of(2026, 12, 9), bogota))
        assertEquals(0, NewLabel.count(entry.copy(newMarkAt = null), LocalDate.of(2026, 12, 9), bogota))
    }

    @Test fun theClockWakesUpJustAfterLocalMidnight() {
        val now = ZonedDateTime.of(2026, 12, 9, 23, 59, 0, 0, ZoneId.of("America/Bogota"))
        assertEquals(61_000L, Today.millisToNextMidnight(now))
        val day = LocalDay.now()
        assertNotNull(day.zone)
        assertTrue(Today.day.value.date == day.date || Today.day.value.date == day.date.minusDays(1))
    }
}

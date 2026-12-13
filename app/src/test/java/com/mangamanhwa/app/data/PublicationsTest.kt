package com.mangamanhwa.app.data

import android.Manifest
import android.app.NotificationManager
import androidx.room.Room
import com.mangamanhwa.app.data.extensions.ExtensionCatalog
import com.mangamanhwa.app.data.extensions.ExtensionManager
import com.mangamanhwa.app.data.extensions.ExtensionRepoClient
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.data.remote.MangaDexApi
import com.mangamanhwa.app.data.update.PublicationLog
import com.mangamanhwa.app.data.update.PublicationNotifier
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
import org.robolectric.Shadows.shadowOf

/**
 * Auditoría v1.0.74 §3: los avisos de capítulos nuevos salen de un registro único, sea cual sea la vía
 * que los detecta, sin perderse al abrir la ficha, al cerrar la app o con otra revisión, sin repetirse
 * por fuentes, traducciones o partes, y un aviso no borra el de otra obra.
 */
@RunWith(RobolectricTestRunner::class)
class PublicationsTest {
    private val context = RuntimeEnvironment.getApplication()
    private val json = Json { ignoreUnknownKeys = true }
    private lateinit var db: AppDatabase
    private lateinit var repository: MangaRepository
    private val notifications get() = shadowOf(context.getSystemService(NotificationManager::class.java))

    /** Capítulos de cada obra de MangaDex: número → título. */
    private val feeds = HashMap<String, List<Pair<String, String?>>>()

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val url = chain.request().url
        val id = url.pathSegments.getOrNull(1).orEmpty()
        val items = feeds[id].orEmpty().joinToString(",") { (n, title) ->
            val t = title?.let { ""","title":"$it"""" } ?: ""
            """{"id":"$id-$n","attributes":{"chapter":"$n"$t,"translatedLanguage":"es","pages":20,"readableAt":"2030-01-01T10:00:00+00:00"}}"""
        }
        val body = if (url.pathSegments.lastOrNull() == "feed") """{"data":[$items],"total":${feeds[id].orEmpty().size}}""" else "{}"
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }.build()

    @Before fun setUp() {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val manager = ExtensionManager(context, ExtensionRepoClient(client, json), client).also { it.start() }
        runBlocking { withTimeout(20_000) { manager.ready.first { it } } }
        repository = MangaRepository(MangaDexApi(client, json), db, ExtensionCatalog(manager))
    }

    @After fun tearDown() = db.close()

    private suspend fun work(source: String, title: String, chapters: Int): String {
        val workId = repository.works.ensure(source, title)
        db.libraryDao().upsert(LibraryEntity(workId, title, null, "ko", ReadingStatus.READING.name, 1, 1, sourceId = source))
        feeds[source] = (1..chapters).map { "$it" to null }
        repository.checkUpdates(via = PublicationLog.VIA_PERIODIC) // punto de partida
        return workId
    }

    private fun chapter(source: String, n: String, lang: String = "es", title: String? = null) =
        Chapter("$source-$n-$lang", source, n, null, title, lang, listOf("g"), 20, "2030-01-01T10:00:00+00:00")

    private suspend fun deliver(enabled: Boolean = true) = PublicationNotifier.deliverPending(context, repository.publications, enabled)

    private fun shown(workId: String) = notifications.getNotification(PublicationNotifier.idFor(workId))

    @Test fun detailSeesFirstAndNothingIsLost() = runBlocking {
        val a = work("md-a", "Lector Omnisciente", 10)
        val b = work("md-b", "Cómo criar villanos", 10)
        // La ficha de A ve el 11 antes que la revisión: queda apuntado y pendiente de avisar (M1.1 §22:
        // abrir una ficha no hace perder el aviso).
        feeds["md-a"] = feeds["md-a"]!! + ("11" to null)
        repository.markSeen("md-a", 11.0, (1..11).map { chapter("md-a", "$it") })
        assertEquals(PublicationLog.PENDING, repository.publications.recent().single { it.workId == a }.state)
        // Después sale el 11 de B: la revisión lo ve. Se avisan los dos (el de A no se perdió).
        feeds["md-b"] = feeds["md-b"]!! + ("11" to null)
        repository.checkUpdates(via = PublicationLog.VIA_PERIODIC)
        assertEquals(2, deliver())
        assertNotNull(shown(b))
        assertNotNull(shown(a))
        assertEquals(2, repository.publications.recent().size)
        // Abrir la ficha de B (ya avisado) quita su aviso; el de A sigue.
        var cancelled: String? = null
        repository.onSeen = { cancelled = it }
        repository.markSeen("md-b", 11.0, (1..11).map { chapter("md-b", "$it") })
        assertEquals(b, cancelled)
        assertEquals(PublicationLog.SEEN, repository.publications.recent().single { it.workId == b }.state)
        assertEquals(PublicationLog.DELIVERED, repository.publications.recent().single { it.workId == a }.state)
    }

    @Test fun manualUpdateDetectsAndNotifies() = runBlocking {
        val a = work("md-a", "Haimiya", 5)
        var called = 0
        repository.onPublications = { called++ }
        feeds["md-a"] = feeds["md-a"]!! + ("6" to null) + ("7" to "Aviso: hiatus")
        repository.updateLibrary(via = PublicationLog.VIA_MANUAL)
        assertEquals(1, called)
        val pending = repository.publications.pending()[a]!!
        assertEquals(listOf("6"), pending.map { it.chapterKey }) // el aviso no cuenta
        assertEquals(PublicationLog.VIA_MANUAL, pending.single().via)
        assertEquals(1, deliver())
        val n = shown(a)!!
        assertEquals("Capítulo 6 nuevo", n.extras.getCharSequence("android.text").toString())
    }

    @Test fun appClosedBeforeDeliveryStillNotifies() = runBlocking {
        val a = work("md-a", "Obra", 5)
        feeds["md-a"] = feeds["md-a"]!! + ("6" to null)
        repository.checkUpdates(via = PublicationLog.VIA_PERIODIC)
        // Se cerró la app: un registro nuevo sobre la misma base de datos lo sigue teniendo pendiente.
        val after = PublicationLog(db)
        assertEquals(1, after.pending()[a]?.size)
        assertEquals(1, PublicationNotifier.deliverPending(context, after, enabled = true))
        assertNotNull(shown(a))
        assertEquals(0, after.pending().size)
        // Otra revisión sin novedades no lo vuelve a avisar.
        repository.checkUpdates(via = PublicationLog.VIA_PERIODIC)
        assertEquals(0, deliver())
    }

    @Test fun twoWorksInOneCheckGetTheirOwnNotices() = runBlocking {
        val a = work("md-a", "A", 3)
        val b = work("md-b", "B", 3)
        feeds["md-a"] = feeds["md-a"]!! + ("4" to null)
        feeds["md-b"] = feeds["md-b"]!! + ("4" to null) + ("5" to null)
        repository.checkUpdates(via = PublicationLog.VIA_PERIODIC)
        assertEquals(2, deliver())
        assertTrue(PublicationNotifier.idFor(a) != PublicationNotifier.idFor(b))
        assertEquals("Capítulo 4 nuevo", shown(a)!!.extras.getCharSequence("android.text").toString())
        assertEquals("2 capítulos nuevos: 4, 5", shown(b)!!.extras.getCharSequence("android.text").toString())
        assertNotNull(notifications.getNotification(PublicationNotifier.SUMMARY_ID))
    }

    @Test fun samePublicationOnSeveralProvidersTranslationsAndPartsIsOneEvent() = runBlocking {
        val log = repository.publications
        val first = log.record("w1", "Obra", listOf(chapter("md-a", "12"), chapter("md-a", "12", "es-la")), 11.0, PublicationLog.VIA_PERIODIC)
        assertEquals(1, first.size)
        // Otra fuente de la misma obra trae el mismo 12 (y partes del 13 sin 13 entero).
        val again = log.record(
            "w1", "Obra",
            listOf(chapter("ext:1:x", "12"), chapter("ext:1:x", "13.1"), chapter("ext:1:x", "13.2")),
            11.0, PublicationLog.VIA_MANUAL,
        )
        assertEquals(listOf("13"), again.map { it.chapterKey })
        assertEquals(2, log.pending()["w1"]!!.size)
        // «Nuevo» tampoco cuenta las partes dos veces.
        assertEquals(1, NewLabel.added(listOf(chapter("s", "13.1"), chapter("s", "13.2")), 12.0).size)
    }

    @Test fun secondNoticeDoesNotEraseTheFirst() = runBlocking {
        val a = work("md-a", "A", 3)
        val b = work("md-b", "B", 3)
        feeds["md-a"] = feeds["md-a"]!! + ("4" to null)
        repository.checkUpdates(via = PublicationLog.VIA_PERIODIC)
        deliver()
        feeds["md-b"] = feeds["md-b"]!! + ("4" to null)
        repository.checkUpdates(via = PublicationLog.VIA_PERIODIC)
        deliver()
        assertNotNull(shown(a))
        assertNotNull(shown(b))
        // Otro de A sin haberlo visto: su aviso dice los dos.
        feeds["md-a"] = feeds["md-a"]!! + ("5" to null)
        repository.checkUpdates(via = PublicationLog.VIA_PERIODIC)
        deliver()
        assertEquals("2 capítulos nuevos: 4, 5", shown(a)!!.extras.getCharSequence("android.text").toString())
        assertNotNull(shown(b))
    }

    @Test fun disabledNotificationsAreNotQueuedForLater() = runBlocking {
        val a = work("md-a", "A", 3)
        feeds["md-a"] = feeds["md-a"]!! + ("4" to null)
        repository.checkUpdates(via = PublicationLog.VIA_PERIODIC)
        assertEquals(0, deliver(enabled = false))
        assertNull(shown(a))
        assertEquals(PublicationLog.SKIPPED, repository.publications.recent().single().state)
        // Al volver a activarlos no salen de golpe los de antes.
        assertEquals(0, deliver(enabled = true))
        assertNull(shown(a))
    }
}

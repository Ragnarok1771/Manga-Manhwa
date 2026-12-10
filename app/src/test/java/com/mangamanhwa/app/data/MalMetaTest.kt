package com.mangamanhwa.app.data

import androidx.room.Room
import com.mangamanhwa.app.data.extensions.AdultRating
import com.mangamanhwa.app.data.extensions.ExtMetaEntity
import com.mangamanhwa.app.data.extensions.ExtensionCatalog
import com.mangamanhwa.app.data.extensions.ExtensionManager
import com.mangamanhwa.app.data.extensions.ExtensionRepoClient
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.mal.MalAdult
import com.mangamanhwa.app.data.mal.MalMetaEntity
import com.mangamanhwa.app.data.mal.MalMetaStore
import com.mangamanhwa.app.data.remote.MangaDexApi
import com.mangamanhwa.app.ui.explore.LocalFilters
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.IOException

/**
 * Auditoría v1.0.74 §4-5: MyAnimeList como referencia de metadatos (por número conocido, guardado, pocas
 * peticiones) y la clasificación sexual separada de la madurez: Berserk y Vagabond no son +18.
 */
@RunWith(RobolectricTestRunner::class)
class MalMetaTest {
    private val context = RuntimeEnvironment.getApplication()
    private val json = Json { ignoreUnknownKeys = true }
    private lateinit var db: AppDatabase
    private var clock = 1_000_000_000_000L

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(404).message("No")
            .body("{}".toResponseBody("application/json".toMediaType())).build()
    }.build()

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    }

    @After fun tearDown() = db.close()

    private fun meta(id: Int, nsfw: String?, vararg genres: String, at: Long = clock) =
        MalMetaEntity(id, "Obra $id", "", "manga", genres.joinToString("|"), nsfw, "Kentarou Miura", 0, "finished", at)

    /** Datos de prueba al estilo de Berserk (sin consultar MyAnimeList): «gray», Gore, Horror y Seinen, sin Hentai ni Erotica. */
    private val berserk = meta(2, "gray", "Action", "Adventure", "Drama", "Fantasy", "Horror", "Gore", "Seinen")
    private val vagabond = meta(656, "gray", "Action", "Adventure", "Award Winning", "Historical", "Samurai", "Seinen")

    @Test fun malDecidesSexualNotMature() {
        assertFalse(MalAdult.isAdult(berserk))
        assertFalse(MalAdult.isAdult(vagabond))
        assertTrue(MalAdult.isAdult(meta(1, "black", "Romance")))
        assertTrue(MalAdult.isAdult(meta(3, "gray", "Hentai")))
        assertTrue(MalAdult.isAdult(meta(4, "white", "Erotica")))
        assertFalse(MalAdult.isAdult(meta(5, "gray", "Ecchi", "Romance")))
        assertEquals(AdultRating.NO, MalAdult.rating(berserk))
    }

    @Test fun sourceTagsSeparateSexualFromMaturity() {
        // «Adulto» con violencia, seinen, ecchi o desnudos: madurez, no +18 (queda sin clasificar).
        listOf(
            listOf("Adulto", "Gore", "Seinen"),
            listOf("+18", "Ecchi", "Acción"),
            listOf("Adulto", "Desnudos", "Drama"),
        ).forEach { tags -> assertEquals(tags.toString(), AdultRating.UNKNOWN, AdultRating.of(null, tags)) }
        // Romance, ecchi o gore solos no dicen nada de adultos.
        assertEquals(AdultRating.UNKNOWN, AdultRating.of(null, listOf("Romance", "Ecchi", "Gore")))
        // Sexual explícito o claro: +18.
        assertEquals(AdultRating.YES, AdultRating.of(null, listOf("Hentai")))
        assertEquals(AdultRating.YES, AdultRating.of(null, listOf("Adulto", "Contenido sexual")))
        // MangaDex sugerente: no; erótica: sí (salvo que MyAnimeList diga otra cosa, ver abajo).
        assertEquals(AdultRating.NO, AdultRating.of("suggestive", listOf("Adulto", "Ecchi")))
        assertEquals(AdultRating.YES, AdultRating.of("erotica", emptyList()))
        // Las señales se distinguen.
        val s = AdultRating.signals(listOf("Adulto", "Gore", "Seinen", "Ecchi"))
        assertEquals(
            setOf(AdultRating.Signal.GRAPHIC_VIOLENCE, AdultRating.Signal.DEMOGRAPHIC, AdultRating.Signal.SUGGESTIVE, AdultRating.Signal.GENERAL_MATURE),
            s,
        )
        assertTrue(AdultRating.Signal.RELIABLE_EROTICA in AdultRating.signals(emptyList(), malAdult = true))
    }

    @Test fun onlyAdultUsesMalOverMangaDex() {
        val md = Manga("md-berserk", "Berserk", null, "", null, null, "ja", emptyList(), emptyList(), contentRating = "erotica", malId = 2)
        // Sin saber MyAnimeList: lo que dice MangaDex.
        assertTrue(LocalFilters.isSurelyAdult(md, null))
        // MyAnimeList dice que no es sexual explícita: fuera de «Solo +18».
        assertFalse(LocalFilters.keep(md, null, ComicKind.ALL, emptyList(), PublicationStatus.ANY, adultNow = true, onlyAdult = true, malAdult = false))
        // Y una que MyAnimeList marca como +18 no se ve con el +18 apagado.
        assertFalse(LocalFilters.keep(md.copy(contentRating = "safe"), null, ComicKind.ALL, emptyList(), PublicationStatus.ANY, adultNow = false, malAdult = true))
        assertTrue(LocalFilters.keep(md.copy(contentRating = "safe"), null, ComicKind.ALL, emptyList(), PublicationStatus.ANY, adultNow = false, malAdult = false))
    }

    @Test fun cacheConcurrencyAndBackoff() = runBlocking {
        val store = MalMetaStore(db, now = { clock })
        var calls = 0
        var fail: Exception? = null
        store.fetcher = { id ->
            calls++
            delay(50)
            fail?.let { throw it }
            meta(id, "gray", "Seinen", at = clock)
        }
        // Varias tarjetas a la vez: una sola petición.
        val results = (1..5).map { async { store.get(2) } }.awaitAll()
        assertEquals(1, calls)
        assertTrue(results.all { it?.malId == 2 })
        // Guardado y reciente: no se vuelve a pedir (tampoco tras «reiniciar»).
        assertEquals(2, MalMetaStore(db, now = { clock }).also { it.fetcher = { error("no") } }.get(2)?.malId)
        store.get(2)
        assertEquals(1, calls)
        // A los 30 días se renueva.
        clock += MalMetaStore.TTL_MS + 1
        store.get(2)
        assertEquals(2, calls)
        // Si MyAnimeList falla: lo guardado, y se deja de preguntar un rato.
        clock += MalMetaStore.TTL_MS + 1
        fail = IOException("MyAnimeList no responde ahora mismo (error 503).")
        assertEquals(2, store.get(2)?.malId)
        assertNull(store.get(99))
        assertEquals(3, calls)
        clock += MalMetaStore.BACKOFF_MS + 1
        fail = IOException("Esa obra no existe en MyAnimeList.")
        assertNull(store.get(99))
        assertNull(store.get(99))
        assertEquals(4, calls)
        // Sin Client ID ni cuenta (sin [fetcher]): nada de red, lo guardado.
        val offline = MalMetaStore(db, now = { clock })
        assertEquals(2, offline.get(2)?.malId)
    }

    @Test fun extensionWorkRatedByMalUnlessExplicitTags() = runBlocking {
        val manager = ExtensionManager(context, ExtensionRepoClient(client, json), client).also { it.start() }
        withTimeout(20_000) { manager.ready.first { it } }
        val repository = MangaRepository(MangaDexApi(client, json), db, ExtensionCatalog(manager))
        repository.malMeta.fetcher = { id -> if (id == 2) berserk else meta(id, "gray", "Romance") }
        // Berserk en una fuente en español: «Adulto», «Gore», «Seinen»; MangaDex la dio por erótica.
        db.extMetaDao().upsert(ExtMetaEntity("ext:1:berserk", true, "ja", "Adulto|Gore|Seinen", 2, 1, AdultRating.YES, mdOrigin = "ja", mdChecked = true))
        val m = Manga("ext:1:berserk", "Berserk", null, "", null, null, null, emptyList(), emptyList(), sourceName = "Fuente")
        assertEquals(AdultRating.NO, repository.extMeta.check(m)!!.rating)
        assertTrue(repository.extMeta.saved("ext:1:berserk")!!.malRated)
        // Abrir su ficha (con la etiqueta «Adulto») no la vuelve +18.
        repository.extMeta.record(m.copy(genres = listOf("Adulto", "Gore", "Seinen")))
        assertEquals(AdultRating.NO, repository.extMeta.saved("ext:1:berserk")!!.rating)
        // Con una etiqueta explícita de la propia fuente, MyAnimeList no la quita del +18.
        db.extMetaDao().upsert(ExtMetaEntity("ext:1:h", true, "ja", "Hentai", 5, 1, AdultRating.YES, mdChecked = true))
        val h = Manga("ext:1:h", "Otra", null, "", null, null, null, emptyList(), emptyList(), sourceName = "Fuente")
        assertEquals(AdultRating.YES, repository.extMeta.check(h)!!.rating)
        // Revisión de una sola vez: las +18 decididas por MyAnimeList no se tocan.
        assertEquals(0, repository.extMeta.reviseAdultRatingsV1074())
    }
}

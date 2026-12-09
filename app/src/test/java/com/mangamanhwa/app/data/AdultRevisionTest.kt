package com.mangamanhwa.app.data

import androidx.room.Room
import com.mangamanhwa.app.data.extensions.AdultRating
import com.mangamanhwa.app.data.extensions.ExtMetaEntity
import com.mangamanhwa.app.data.extensions.ExtMetaStore
import com.mangamanhwa.app.data.extensions.ExtensionCatalog
import com.mangamanhwa.app.data.extensions.ExtensionManager
import com.mangamanhwa.app.data.extensions.ExtensionRepoClient
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.remote.MangaDexApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Auditoría v1.0.62 §11: lo guardado como +18 solo por «Adulto»/«+18» con las reglas anteriores se
 * vuelve a comprobar una vez (sin tocar las explícitas); y una etiqueta genérica hace preguntar a MangaDex.
 */
@RunWith(RobolectricTestRunner::class)
class AdultRevisionTest {
    private val context = RuntimeEnvironment.getApplication()
    private lateinit var db: AppDatabase
    private lateinit var store: ExtMetaStore

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val client = OkHttpClient()
        val json = Json { ignoreUnknownKeys = true }
        val manager = ExtensionManager(context, ExtensionRepoClient(client, json), client).also { it.start() }
        runBlocking { withTimeout(20_000) { manager.ready.first { it } } }
        store = ExtMetaStore(db, ExtensionCatalog(manager), MangaDexApi(client, json))
    }

    @After fun tearDown() = db.close()

    private fun row(id: String, genres: String, rating: Int, mdChecked: Boolean) =
        ExtMetaEntity(id, adult = true, originalLanguage = "ja", genres = genres, malId = null, checkedAt = 1, rating = rating, mdOrigin = "ja", mdChecked = mdChecked)

    @Test fun genericAdultRatingsAreRecheckedOnceAndExplicitOnesKept() = runBlocking {
        val dao = db.extMetaDao()
        dao.upsert(row("ext:1:/berserk", "Acción|Gore|Seinen|Adulto", AdultRating.YES, mdChecked = true))
        dao.upsert(row("ext:1:/hentai", "Romance|Hentai", AdultRating.YES, mdChecked = true))
        dao.upsert(row("ext:1:/normal", "Acción", AdultRating.NO, mdChecked = true))

        assertEquals(1, store.reviseGenericAdultRatings())
        val berserk = dao.get("ext:1:/berserk")!!
        assertEquals(AdultRating.UNKNOWN, berserk.rating)
        assertFalse(berserk.mdChecked)
        // Nada más cambia (ni géneros ni país): solo se vuelve a comprobar.
        assertEquals("Acción|Gore|Seinen|Adulto", berserk.genres)
        assertEquals(AdultRating.YES, dao.get("ext:1:/hentai")!!.rating)
        assertEquals(AdultRating.NO, dao.get("ext:1:/normal")!!.rating)
        // Con las reglas nuevas, sin MangaDex queda sin clasificar y pide comprobarse.
        val meta = store.saved("ext:1:/berserk")!!
        assertEquals(AdultRating.UNKNOWN, meta.rating)
        assertTrue(store.needsMangaDex(meta))
        // Una segunda pasada no encuentra nada más.
        assertEquals(0, store.reviseGenericAdultRatings())
    }

    @Test fun genericLabelsAskMangaDexEvenWhenAlreadyRated() = runBlocking {
        db.extMetaDao().upsert(row("ext:1:/adulto", "Romance|Adulto", AdultRating.YES, mdChecked = false))
        val meta = store.saved("ext:1:/adulto")!!
        assertTrue(store.needsMangaDex(meta))
        assertFalse(store.needsMangaDex(meta.copy(mdChecked = true)))
    }
}

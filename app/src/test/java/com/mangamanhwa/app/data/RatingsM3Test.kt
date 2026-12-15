package com.mangamanhwa.app.data

import android.os.Looper
import androidx.room.Room
import com.mangamanhwa.app.data.backup.BackupManager
import com.mangamanhwa.app.data.extensions.ExtensionCatalog
import com.mangamanhwa.app.data.extensions.ExtensionManager
import com.mangamanhwa.app.data.extensions.ExtensionRepoClient
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.data.mal.MalLinkEntity
import com.mangamanhwa.app.data.ratings.RatingCriterion
import com.mangamanhwa.app.data.ratings.RatingCriterion.ART
import com.mangamanhwa.app.data.ratings.RatingCriterion.CHARACTERS
import com.mangamanhwa.app.data.ratings.RatingCriterion.IMPACT
import com.mangamanhwa.app.data.ratings.RatingCriterion.NARRATIVE
import com.mangamanhwa.app.data.ratings.RatingCriterion.PACING
import com.mangamanhwa.app.data.ratings.RatingCriterion.STORY
import com.mangamanhwa.app.data.ratings.RatingCriterion.WORLD
import com.mangamanhwa.app.data.ratings.RatingMath
import com.mangamanhwa.app.data.ratings.RatingMode
import com.mangamanhwa.app.data.ratings.RatingStore
import com.mangamanhwa.app.data.ratings.RatingWeights
import com.mangamanhwa.app.data.ratings.WorkRatingEntity
import com.mangamanhwa.app.data.ratings.formatScore
import com.mangamanhwa.app.data.remote.MangaDexApi
import com.mangamanhwa.app.ui.library.LibrarySort
import com.mangamanhwa.app.ui.library.LibraryViewModel
import com.mangamanhwa.app.ui.library.RatingFilter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * M3 §14–18 (pruebas de aceptación 7, 8, 14–21, 24, 25 y 28–30 de §24, en lo que toca a las valoraciones):
 * valoración rápida en medios puntos, avanzada con pesos, borradores, pesos que no suman 100, pesos de cada
 * valoración, principal, MyAnimeList intacto, copias de seguridad y migración. Base de datos real en memoria y
 * sin red (todas las peticiones fallan: así se comprueba que todo funciona sin conexión).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RatingsM3Test {
    private val context = RuntimeEnvironment.getApplication()
    private lateinit var db: AppDatabase
    private lateinit var manager: ExtensionManager
    private lateinit var repository: MangaRepository
    private lateinit var settings: SettingsRepository
    private val collectors = mutableListOf<Job>()
    private var now = 1_000_000L
    private lateinit var store: RatingStore

    /** Puntuaciones completas: 9·25 + 8·20 + 7.5·15 + 9.5·15 + 6·10 + 8·10 + 10·5 = 830 → 8,3. */
    private val full = mapOf(STORY to 9.0, CHARACTERS to 8.0, NARRATIVE to 7.5, ART to 9.5, WORLD to 6.0, PACING to 8.0, IMPACT to 10.0)

    @Before fun setUp() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val offline = OkHttpClient.Builder().addInterceptor { throw java.net.UnknownHostException("sin red") }.build()
        manager = ExtensionManager(context, ExtensionRepoClient(offline, Json), offline).also { it.start() }
        withTimeout(20_000) { manager.ready.first { it } }
        repository = MangaRepository(MangaDexApi(offline, Json), db, ExtensionCatalog(manager))
        settings = SettingsRepository(context)
        store = RatingStore(db) { now }
    }

    @After fun tearDown() = runBlocking {
        collectors.forEach { it.cancel() }
        settings.setRatingWeights(null)
        settings.setLibrarySort(LibrarySort.UPDATED.name, false)
        db.close()
    }

    private fun await(what: String, done: () -> Boolean) {
        val limit = System.nanoTime() + 20_000_000_000L
        while (!done()) {
            shadowOf(Looper.getMainLooper()).idle()
            if (System.nanoTime() > limit) throw AssertionError("No se cumplió: $what")
            Thread.sleep(2)
        }
    }

    // ---- §24.14 / §15: rápida de 1 a 10 en medios puntos ----

    @Test fun t14_quickRatingInHalfPoints() = runBlocking {
        listOf(1.0, 1.5, 7.5, 10.0).forEach { assertTrue(RatingMath.isValidScore(it)) }
        listOf(0.0, 0.5, 7.25, 10.5, 11.0, -1.0).forEach { assertFalse("$it", RatingMath.isValidScore(it)) }
        store.setQuick("w:1", 7.5)
        val r = store.get("w:1")!!
        assertEquals(7.5, r.quick!!, 0.0)
        assertEquals(RatingMode.QUICK, r.primary)
        assertEquals(7.5, r.effective!!, 0.0)
        assertEquals("7,5", formatScore(r.effective!!))
        // Lo que no está en medios puntos no se guarda (y no cambia lo que había).
        runCatching { store.setQuick("w:1", 7.3) }.onSuccess { fail("7,3 no es válida") }
        assertEquals(7.5, store.get("w:1")!!.quick!!, 0.0)
        // Una obra sin valorar no es un 0.
        assertNull(store.get("w:2"))
    }

    // ---- §24.15: modificar y quitar; quitar no toca otras obras ----

    @Test fun t15_editAndDeleteRatings() = runBlocking {
        store.setQuick("w:1", 6.0)
        store.setQuick("w:2", 9.0)
        now += 1000
        store.setQuick("w:1", 8.5)
        assertEquals(8.5, store.get("w:1")!!.quick!!, 0.0)
        assertEquals(now, store.get("w:1")!!.entity.updatedAt)
        store.clearQuick("w:1")
        assertNull(store.get("w:1"))
        assertEquals(9.0, store.get("w:2")!!.quick!!, 0.0)

        // Con las dos: quitar una deja la otra, que pasa a ser la principal.
        store.setQuick("w:3", 7.0)
        store.setAdvanced("w:3", full, RatingWeights.DEFAULT)
        store.clearQuick("w:3")
        val left = store.get("w:3")!!
        assertNull(left.quick)
        assertEquals(RatingMode.ADVANCED, left.primary)
        assertEquals(8.3, left.effective!!, 0.0)
        store.clearAdvanced("w:3")
        assertNull(store.get("w:3"))
        assertTrue(store.delete("w:2"))
        assertTrue(store.all().isEmpty())
    }

    // ---- §24.16 / §16: media ponderada, desglose y redondeo ----

    @Test fun t16_weightedCalculation() {
        val result = RatingMath.advanced(full, RatingWeights.DEFAULT)
        assertTrue(result.complete)
        assertEquals(8.3, result.score!!, 0.0)
        assertEquals("8,3", formatScore(result.score!!))
        // Todo un 7: un 7 exacto (sin errores de coma flotante).
        assertEquals(7.0, RatingMath.advanced(RatingCriterion.entries.associateWith { 7.0 }, RatingWeights.DEFAULT).score!!, 0.0)
        // Más precisa que medio punto: 8·25+8·20+8·15+8·15+8·10+8·10+8.5·5 = 802,5 → 8,03 (la mitad, hacia arriba).
        val almost = RatingCriterion.entries.associateWith { 8.0 } + (IMPACT to 8.5)
        assertEquals(8.03, RatingMath.advanced(almost, RatingWeights.DEFAULT).score!!, 0.0)
        assertEquals("8,03", formatScore(8.03))
        assertEquals("8", formatScore(8.0))
        // Pesos originales: suman 100 y son los de la especificación.
        assertEquals(listOf(25, 20, 15, 15, 10, 10, 5), RatingCriterion.entries.map { RatingWeights.DEFAULT.of(it) })
        assertEquals(100, RatingWeights.DEFAULT.sum)
    }

    // ---- §24.17 / §17: pesos que no suman 100 ----

    @Test fun t17_weightsThatDoNotAddUpTo100AreRejected() = runBlocking {
        val bad = RatingWeights.DEFAULT.with(STORY, 30)
        assertEquals(105, bad.sum)
        assertFalse(bad.isValid)
        assertNull(RatingMath.advanced(full, bad).score)
        // No se guardan como generales (el ViewModel ni lo intenta; y leídos, valen los originales).
        assertNull(RatingWeights.decode(bad.encode()))
        assertNull(RatingWeights.decode("historia=50,personajes=20"))
        assertNull(RatingWeights.decode("basura"))
        assertFalse(store.applyWeights("w:1", bad))
        // Y una con peso 0 que sí suma 100 vale: ese criterio no cuenta.
        val noImpact = RatingWeights.DEFAULT.with(IMPACT, 0).with(STORY, 30)
        assertTrue(noImpact.isValid)
        assertEquals(noImpact, RatingWeights.decode(noImpact.encode()))
        val result = RatingMath.advanced(full - IMPACT, noImpact)
        assertTrue(result.complete)
        // 9·30 + 8·20 + 7.5·15 + 9.5·15 + 6·10 + 8·10 = 825 → 8,25
        assertEquals(8.25, result.score!!, 0.0)
    }

    // ---- §24.18 / §16: un criterio sin puntuar no es 0; es un borrador ----

    @Test fun t18_unscoredCriteriaMakeADraft() = runBlocking {
        val partial = full - ART - IMPACT
        val result = RatingMath.advanced(partial, RatingWeights.DEFAULT)
        assertNull(result.score)
        assertEquals(listOf(ART, IMPACT), result.missing)
        assertTrue(result.started)
        store.setAdvanced("w:1", partial, RatingWeights.DEFAULT)
        val r = store.get("w:1")!!
        assertTrue(r.hasAdvanced)
        assertFalse(r.advanced.complete)
        // Solo un borrador: la obra sigue sin nota (no cuenta como baja).
        assertNull(r.effective)
        assertFalse(RatingFilter.FROM_5.accepts(r.effective))
        assertTrue(RatingFilter.UNRATED.accepts(r.effective))
        // Con una rápida, se usa la rápida mientras la avanzada sea un borrador.
        store.setQuick("w:1", 6.5)
        assertEquals(RatingMode.QUICK, store.get("w:1")!!.effectiveMode)
        assertEquals(6.5, store.get("w:1")!!.effective!!, 0.0)
        // Al completarla, cuenta la avanzada (es la principal).
        store.setAdvanced("w:1", full, RatingWeights.DEFAULT)
        assertEquals(8.3, store.get("w:1")!!.effective!!, 0.0)
        // Guardar sin ninguna puntuación quita la avanzada.
        store.setAdvanced("w:1", emptyMap(), RatingWeights.DEFAULT)
        assertFalse(store.get("w:1")!!.hasAdvanced)
    }

    // ---- §24.19 / §17: restablecer los pesos originales ----

    @Test fun t19_resetWeights() = runBlocking {
        val custom = RatingWeights.DEFAULT.with(STORY, 20).with(ART, 20)
        assertTrue(custom.isValid)
        settings.setRatingWeights(custom.encode())
        assertEquals(custom, RatingWeights.decode(settings.settings.first().ratingWeights))
        settings.setRatingWeights(null)
        assertNull(settings.settings.first().ratingWeights)
        assertEquals(RatingWeights.DEFAULT, RatingWeights.decode(settings.settings.first().ratingWeights) ?: RatingWeights.DEFAULT)
        assertTrue((RatingWeights.decode(null) ?: RatingWeights.DEFAULT).isDefault)
    }

    // ---- §24.20 / §17: cada valoración conserva sus pesos; recalcular solo si se pide ----

    @Test fun t20_historicalWeightsAreKept() = runBlocking {
        store.setAdvanced("w:1", full, RatingWeights.DEFAULT)
        val custom = RatingWeights.DEFAULT.with(STORY, 15).with(ART, 25)
        // Cambiar los generales no cambia la ya guardada, ni al editar sus puntuaciones.
        store.setAdvanced("w:1", full + (PACING to 9.0), custom)
        val kept = store.get("w:1")!!
        assertEquals(RatingWeights.DEFAULT, kept.weights)
        // 830 + 1·10 = 840 → 8,4
        assertEquals(8.4, kept.effective!!, 0.0)
        // Una nueva sí se hace con los generales de ahora.
        store.setAdvanced("w:2", full, custom)
        assertEquals(custom, store.get("w:2")!!.weights)
        // Recalcular a petición, solo esa obra.
        assertTrue(store.applyWeights("w:1", custom))
        val recalculated = store.get("w:1")!!
        assertEquals(custom, recalculated.weights)
        // 9·15 + 8·20 + 7.5·15 + 9.5·25 + 6·10 + 9·10 + 10·5 = 845 → 8,45
        assertEquals(8.45, recalculated.effective!!, 0.0)
        assertEquals(custom, store.get("w:2")!!.weights)
        // Sin avanzada no hay nada que recalcular.
        store.setQuick("w:3", 5.0)
        assertFalse(store.applyWeights("w:3", custom))
    }

    // ---- §24.21 / §18: rápida y avanzada en la misma obra; nunca se mezclan ----

    @Test fun t21_quickAndAdvancedChoice() = runBlocking {
        store.setQuick("w:1", 6.0)
        store.setAdvanced("w:1", full, RatingWeights.DEFAULT)
        val both = store.get("w:1")!!
        // La primera que se hizo es la principal; no se suman ni se promedian.
        assertEquals(RatingMode.QUICK, both.primary)
        assertEquals(6.0, both.effective!!, 0.0)
        store.setPrimary("w:1", RatingMode.ADVANCED)
        val switched = store.get("w:1")!!
        assertEquals(8.3, switched.effective!!, 0.0)
        // Cambiar de principal no borra nada.
        assertEquals(6.0, switched.quick!!, 0.0)
        assertEquals(full, switched.scores)
        // Una obra empezada por la avanzada la tiene como principal.
        store.setAdvanced("w:2", full, RatingWeights.DEFAULT)
        store.setQuick("w:2", 4.0)
        assertEquals(RatingMode.ADVANCED, store.get("w:2")!!.primary)
        assertEquals(8.3, store.get("w:2")!!.effective!!, 0.0)
    }

    // ---- §24.24 y §24.25: sin conexión y sin tocar MyAnimeList ----

    @Test fun t24_t25_offlineAndIndependentFromMal() = runBlocking {
        val work = repository.works.ensure("md1", "Obra", null, "ko")
        val link = MalLinkEntity(work, 42, "Obra en MAL", 10, checkedAt = 5, malScore = 7)
        db.malLinkDao().upsert(link)
        // Todo funciona con la red caída (el cliente de las pruebas no tiene conexión).
        repository.ratings.setQuick(work, 9.5)
        repository.ratings.setAdvanced(work, full, RatingWeights.DEFAULT)
        repository.ratings.setPrimary(work, RatingMode.ADVANCED)
        repository.ratings.clearQuick(work)
        // La nota de MyAnimeList (y el resto del vínculo) sigue igual: ni se cambia ni se marca para enviar.
        assertEquals(link, db.malLinkDao().get(work))
        // Y la de Shiori no es la de MyAnimeList.
        assertEquals(8.3, repository.ratings.get(work)!!.effective!!, 0.0)
    }

    // ---- §24.7 y §24.8: ordenar y filtrar por tu valoración; «Sin valorar» aparte ----

    @Test fun t7_t8_libraryFiltersSortsAndSummarizesRatings() = runBlocking {
        fun entry(id: String, title: String) = LibraryEntity(
            mangaId = id, title = title, coverUrl = null, originalLanguage = "ko", status = ReadingStatus.READING.name,
            addedAt = now, updatedAt = now, sourceId = "md-$id",
        )
        listOf(entry("w:a", "Alfa"), entry("w:b", "Beta"), entry("w:c", "Gamma"), entry("w:d", "Delta")).forEach { db.libraryDao().upsert(it) }
        repository.ratings.setQuick("w:a", 9.5)
        repository.ratings.setQuick("w:b", 4.0)
        repository.ratings.setAdvanced("w:c", full, RatingWeights.DEFAULT)
        // w:d sin valorar.
        val vm = LibraryViewModel(repository, settings)
        collectors += CoroutineScope(Dispatchers.Main).launch { vm.state.collect {} }
        collectors += CoroutineScope(Dispatchers.Main).launch { vm.stats.collect {} }
        await("Biblioteca cargada") { vm.state.value.totalInLibrary == 4 && vm.stats.value?.ratings?.rated == 3 }
        fun ids() = vm.state.value.sections.flatMap { s -> s.items.map { it.entry.mangaId } }

        vm.setSort(LibrarySort.RATING)
        await("mejor valoradas primero; sin valorar al final") { ids() == listOf("w:a", "w:c", "w:b", "w:d") }
        vm.setAscending(true)
        // Al invertir, las sin valorar siguen al final (no son un 0).
        await("peor valoradas primero") { ids() == listOf("w:b", "w:c", "w:a", "w:d") }

        vm.setRating(RatingFilter.UNRATED)
        await("solo sin valorar") { ids() == listOf("w:d") }
        vm.setRating(RatingFilter.BELOW_5)
        await("menos de 5: no incluye las sin valorar") { ids() == listOf("w:b") }
        vm.setRating(RatingFilter.FROM_8)
        await("8 o más") { ids().toSet() == setOf("w:a", "w:c") }
        assertEquals(3, vm.state.value.counts.byRating[RatingFilter.RATED])
        assertEquals(1, vm.state.value.counts.byRating[RatingFilter.UNRATED])
        vm.clearFilters()
        await("sin filtros") { ids().size == 4 }

        // Resumen: valoradas, sin valorar y la media de las valoradas (las sin valorar no cuentan).
        val summary = vm.stats.value!!.ratings!!
        assertEquals(3, summary.rated)
        assertEquals(1, summary.unrated)
        // (9,5 + 4 + 8,3) / 3 = 7,2666… → 7,27
        assertEquals(7.27, summary.average!!, 0.0)

        // Un cambio en la ficha se ve al momento en la Biblioteca.
        repository.ratings.setQuick("w:d", 10.0)
        await("valorada al momento") { vm.stats.value?.ratings?.rated == 4 }
    }

    // ---- §24.28 y §24.29: copias con valoraciones; las anteriores se siguen restaurando ----

    @Test fun t28_t29_backupsKeepRatings() = runBlocking {
        val work = repository.works.ensure("md1", "Obra de prueba", null, "ko")
        repository.ratings.setQuick(work, 8.5)
        repository.ratings.setAdvanced(work, full - IMPACT, RatingWeights.DEFAULT.with(STORY, 20).with(PACING, 15))
        settings.setRatingWeights(RatingWeights.DEFAULT.with(STORY, 20).with(ART, 20).encode())
        val backups = BackupManager(context, db, settings, manager)
        val text = backups.encode(backups.build(full = true))
        assertTrue(text.contains("\"ratings\""))
        assertTrue(text.contains("\"rating_weights\""))
        val decoded = backups.decode(text)
        assertEquals(repository.ratings.all(), decoded.ratings)

        val other = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        try {
            val report = BackupManager(context, other, settings, manager).restoreData(decoded)
            assertEquals(1, report.ratings)
            assertTrue(report.lines().any { it == "1 valoración tuya recuperada" })
            val there = other.workDao().ref("md1")!!.workId
            val restored = RatingStore(other).get(there)!!
            assertEquals(8.5, restored.quick!!, 0.0)
            // Los pesos de la valoración (no los generales) y su borrador vuelven igual.
            assertEquals(repository.ratings.get(work)!!.weights, restored.weights)
            assertEquals(listOf(IMPACT), restored.advanced.missing)
            // Restaurar otra vez no duplica; lo cambiado después en el móvil no lo pisa una copia más antigua.
            BackupManager(context, other, settings, manager).restoreData(decoded)
            assertEquals(1, other.ratingDao().all().size)
            RatingStore(other) { restored.entity.updatedAt + 10_000 }.setQuick(there, 3.0)
            BackupManager(context, other, settings, manager).restoreData(decoded)
            assertEquals(3.0, RatingStore(other).get(there)!!.quick!!, 0.0)
        } finally {
            other.close()
        }

        // Una copia de antes de M3 (sin valoraciones) se lee y se restaura sin quitar las del móvil.
        val old = text.replace(Regex(",\"ratings\":\\[.*?]"), "")
        assertFalse(old.contains("\"ratings\""))
        val legacy = backups.decode(old)
        assertTrue(legacy.ratings.isEmpty())
        val report = backups.restoreData(legacy)
        assertEquals(0, report.ratings)
        assertEquals(8.5, repository.ratings.get(work)!!.quick!!, 0.0)

        // Valoraciones que no se entienden se ignoran sin romper la restauración.
        val broken = decoded.copy(ratings = listOf(WorkRatingEntity("w:x", quick = 42.0, createdAt = 1), WorkRatingEntity("w:y", scores = "nada=3", createdAt = 1)))
        assertEquals(0, backups.restoreData(broken).ratings)
        assertNull(repository.ratings.get("w:x"))
    }

    // ---- §24.30: migración 23 → 24, sin tocar nada ----

    @Test fun t30_migration23To24AddsRatingsWithoutTouchingData() = runBlocking {
        val name = "migration-v24-test.db"
        context.deleteDatabase(name)
        Room.databaseBuilder(context, AppDatabase::class.java, name).build().apply {
            openHelper.writableDatabase.apply {
                execSQL("DROP TABLE work_ratings")
                execSQL(
                    "INSERT INTO chapter_progress (chapterId, mangaId, chapterNumber, lastPage, totalPages, completed, updatedAt, sourceId, pageOffset) " +
                        "VALUES ('c1', 'w:1', '1', 3, 4, 1, 5, 'md1', 0)",
                )
                execSQL(
                    "INSERT INTO bookmarks (id, workId, sourceId, chapterId, chapterNumber, chapterTitle, page, totalPages, pageOffset, note, createdAt, updatedAt) " +
                        "VALUES ('b1', 'w:1', 'md1', 'c1', '1', NULL, 2, 4, 0, 'nota', 1, 1)",
                )
                version = 23
            }
            close()
        }
        val migrated = Room.databaseBuilder(context, AppDatabase::class.java, name).addMigrations(AppDatabase.MIGRATION_23_24, AppDatabase.MIGRATION_24_25).build()
        try {
            assertEquals(25, migrated.openHelper.readableDatabase.version)
            assertTrue(migrated.progressDao().get("c1")!!.completed)
            assertEquals("nota", migrated.bookmarkDao().all().single().note)
            assertTrue(migrated.ratingDao().all().isEmpty())
            RatingStore(migrated).setQuick("w:1", 7.0)
            assertEquals(7.0, RatingStore(migrated).get("w:1")!!.quick!!, 0.0)
        } finally {
            migrated.close()
            context.deleteDatabase(name)
        }
    }
}

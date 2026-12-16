package com.mangamanhwa.app.ui.collections

import android.os.Looper
import androidx.room.Room
import com.mangamanhwa.app.data.ReadingStatus
import com.mangamanhwa.app.data.SettingsRepository
import com.mangamanhwa.app.data.calendar.PubStatus
import com.mangamanhwa.app.data.collections.CollectionKind
import com.mangamanhwa.app.data.collections.CollectionStore
import com.mangamanhwa.app.data.collections.RuleCondition
import com.mangamanhwa.app.data.collections.RuleField
import com.mangamanhwa.app.data.collections.SmartRules
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.local.ChapterProgressEntity
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.data.ratings.WorkRating
import com.mangamanhwa.app.data.ratings.WorkRatingEntity
import com.mangamanhwa.app.data.works.WorkRemoval
import com.mangamanhwa.app.ui.library.CountKind
import com.mangamanhwa.app.ui.library.LibraryFilters
import com.mangamanhwa.app.ui.library.LibraryItem
import com.mangamanhwa.app.ui.library.LibrarySort
import com.mangamanhwa.app.ui.library.PendingCount
import com.mangamanhwa.app.ui.library.SourceChapters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
 * M4 §12–27 (pruebas de aceptación 17–38 y 42 de §30): colecciones manuales e inteligentes, condiciones, vista
 * previa, actualización automática, exclusiones, orden y filtros temporales, cambio de fuente, quitar y volver a
 * añadir, borrar los datos de una obra, persistencia y bibliotecas grandes. Base de datos real en memoria (o en
 * archivo, para el reinicio) y obras inventadas.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CollectionsM4Test {
    private val context = RuntimeEnvironment.getApplication()
    private lateinit var db: AppDatabase
    private lateinit var store: CollectionStore
    private var now = 1_000_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        store = CollectionStore(db) { now }
    }

    @After fun tearDown() = runBlocking {
        scope.cancel()
        SettingsRepository(context).apply { setCollectionsSort(CollectionListSort.CUSTOM.name); setCollectionsKind(null) }
        db.close()
    }

    private fun await(what: String, done: () -> Boolean) {
        val limit = System.nanoTime() + 15_000_000_000L
        while (!done()) {
            shadowOf(Looper.getMainLooper()).idle()
            if (System.nanoTime() > limit) throw AssertionError("No se cumplió: $what")
            Thread.sleep(2)
        }
    }

    /** Una obra de la Biblioteca tal como la ven las tarjetas, los filtros y las colecciones. */
    private fun item(
        id: String,
        status: ReadingStatus = ReadingStatus.READING,
        format: String? = "Manhwa",
        genres: String = "Acción|Fantasía",
        pub: PubStatus = PubStatus.ONGOING,
        score: Double? = null,
        latest: Double? = 50.0,
        read: Double = 0.0,
        offline: Int = 0,
        source: String? = "ext:1:$id",
        chapters: SourceChapters? = null,
        title: String = "Obra $id",
    ) = LibraryItem(
        entry = LibraryEntity(id, title, null, "ko", status.name, 1, 1, latestChapter = latest, genres = genres, sourceId = source),
        progress = null,
        format = format,
        readInShiori = read,
        offlineChapters = offline,
        pub = pub,
        rating = score?.let { WorkRating(WorkRatingEntity(id, quick = it, createdAt = 1)) },
        sourceChapters = chapters,
    )

    private fun cond(field: RuleField, vararg values: String, min: Double? = null, max: Double? = null, exclude: Boolean = false) =
        RuleCondition(field.name, values.toList(), min, max, exclude)

    private fun ids(items: List<LibraryItem>) = items.map { it.entry.mangaId }.toSet()

    private suspend fun libraryRow(id: String, status: ReadingStatus = ReadingStatus.READING, source: String = "ext:1:$id") =
        db.libraryDao().upsert(LibraryEntity(id, "Obra $id", null, "ko", status.name, 1, 1, latestChapter = 10.0, sourceId = source))

    // ---- 17: crear y editar colecciones manuales ----

    @Test fun t17_createAndEditManualCollections() = runBlocking {
        try {
            store.create("   ", CollectionKind.MANUAL)
            fail("El nombre es obligatorio")
        } catch (_: IllegalArgumentException) {
        }
        val id = store.create("  Favoritas  ", CollectionKind.MANUAL, "Las mejores", icon = "heart", color = 0xFFE57373)
        val c = store.get(id)!!
        assertEquals("Favoritas", c.name)
        assertEquals("Las mejores", c.description)
        assertEquals("heart", c.icon)
        assertEquals(CollectionKind.MANUAL, c.kindOf)
        now += 10
        store.edit(id, name = "Favoritas de verdad", description = "", icon = null, color = null, clearIcon = true, clearColor = true)
        val edited = store.get(id)!!
        assertEquals(id, edited.id)
        assertEquals("Favoritas de verdad", edited.name)
        assertNull(edited.icon)
        assertNull(edited.color)
        assertEquals(c.createdAt, edited.createdAt)
        assertTrue(edited.updatedAt > c.updatedAt)
        // Nombre y descripción con un máximo.
        val long = store.create("x".repeat(200), CollectionKind.MANUAL, "y".repeat(1000))
        assertEquals(CollectionStore.MAX_NAME, store.get(long)!!.name.length)
        assertEquals(CollectionStore.MAX_DESCRIPTION, store.get(long)!!.description.length)
    }

    // ---- 18: añadir y quitar obras no cambia nada más de ellas ----

    @Test fun t18_addingAndRemovingChangesNothingElse() = runBlocking {
        libraryRow("w:1")
        db.progressDao().upsert(ChapterProgressEntity("c1", "w:1", "1", 19, 20, true, 5))
        db.ratingDao().upsert(WorkRatingEntity("w:1", quick = 8.0, createdAt = 1))
        val before = Triple(db.libraryDao().get("w:1"), db.progressDao().get("c1"), db.ratingDao().get("w:1"))
        val id = store.create("Lista", CollectionKind.MANUAL)
        assertEquals(1, store.addWorks(id, listOf("w:1")))
        store.removeWorks(id, listOf("w:1"))
        assertEquals(before, Triple(db.libraryDao().get("w:1"), db.progressDao().get("c1"), db.ratingDao().get("w:1")))
        assertTrue(db.collectionDao().worksOf(id).isEmpty())
    }

    // ---- 19: varias obras a la vez ----

    @Test fun t19_multiSelectAddsSeveralWorks() = runBlocking {
        val id = store.create("Lote", CollectionKind.MANUAL)
        assertEquals(3, store.addWorks(id, listOf("w:1", "w:2", "w:3", "w:2")))
        assertEquals(listOf("w:1", "w:2", "w:3"), db.collectionDao().worksOf(id).map { it.workId })
        store.removeWorks(id, listOf("w:1", "w:3"))
        assertEquals(listOf("w:2"), db.collectionDao().worksOf(id).map { it.workId })
    }

    // ---- 20: una obra en varias colecciones ----

    @Test fun t20_oneWorkInSeveralCollections() = runBlocking {
        val a = store.create("A", CollectionKind.MANUAL)
        val b = store.create("B", CollectionKind.MANUAL)
        val c = store.create("C", CollectionKind.MANUAL)
        store.addWorks(a, listOf("w:1"))
        store.addWorks(b, listOf("w:1"))
        assertEquals(setOf(a, b), db.collectionDao().collectionsOf("w:1").map { it.collectionId }.toSet())
        // Desde la ficha: exactamente estas.
        store.setCollectionsOf("w:1", setOf(b, c))
        assertEquals(setOf(b, c), db.collectionDao().collectionsOf("w:1").map { it.collectionId }.toSet())
    }

    // ---- 21: sin duplicados ----

    @Test fun t21_noDuplicates() = runBlocking {
        val id = store.create("Única", CollectionKind.MANUAL)
        assertEquals(1, store.addWorks(id, listOf("w:1")))
        assertEquals(0, store.addWorks(id, listOf("w:1")))
        assertEquals(1, db.collectionDao().worksOf(id).size)
        // A una inteligente no se añade nada a mano (no hay contradicción invisible con sus condiciones).
        val smart = store.create("Lista", CollectionKind.SMART, rules = SmartRules(true, listOf(cond(RuleField.STATUS, "READING"))))
        assertEquals(0, store.addWorks(smart, listOf("w:1")))
        assertTrue(db.collectionDao().worksOf(smart).isEmpty())
    }

    // ---- 22: borrar una colección no borra obras ----

    @Test fun t22_deletingACollectionKeepsTheWorks() = runBlocking {
        libraryRow("w:1")
        libraryRow("w:2")
        val keep = store.create("Otra", CollectionKind.MANUAL)
        val gone = store.create("Se va", CollectionKind.MANUAL)
        store.addWorks(gone, listOf("w:1", "w:2"))
        store.addWorks(keep, listOf("w:1"))
        val smart = store.create("Lista", CollectionKind.SMART, rules = SmartRules(true, listOf(cond(RuleField.STATUS, "READING"))))
        store.exclude(smart, listOf("w:2"))
        store.delete(gone)
        store.delete(smart)
        assertNull(store.get(gone))
        assertNotNull(db.libraryDao().get("w:1"))
        assertNotNull(db.libraryDao().get("w:2"))
        assertEquals(listOf("w:1"), db.collectionDao().worksOf(keep).map { it.workId })
        assertTrue(db.collectionDao().allExclusions().isEmpty())
    }

    // ---- 23: crear y editar inteligentes sin crear otra ----

    @Test fun t23_createAndEditSmartCollections() = runBlocking {
        val rules = SmartRules(true, listOf(cond(RuleField.FORMAT, "Manhwa"), cond(RuleField.PENDING, min = 1.0)))
        val id = store.create("Manhwa pendientes", CollectionKind.SMART, rules = rules)
        assertEquals(rules, store.get(id)!!.smartRules)
        val changed = rules.copy(matchAll = false, conditions = rules.conditions + cond(RuleField.DOWNLOADS, "yes"))
        store.edit(id, rules = changed)
        assertEquals(1, store.all().size)
        assertEquals(changed, store.get(id)!!.smartRules)
        // Las reglas se guardan en un formato que lee también una versión que no conozca algún dato.
        assertEquals(changed, SmartRules.parse(changed.encode()))
        assertEquals(SmartRules(), SmartRules.parse("basura"))
    }

    // ---- 24: cada condición, sola y combinadas; lo desconocido nunca cumple ----

    @Test fun t24_individualAndCombinedRules() {
        val r = CollectionRules
        val manhwa = item("a", format = "Manhwa", genres = "Acción|Romance", score = 9.0, latest = 50.0, read = 40.0, offline = 3)
        val manga = item("b", format = "Manga", status = ReadingStatus.COMPLETED, pub = PubStatus.FINISHED, latest = 30.0, read = 30.0)
        val unknown = item("c", format = null, genres = "", pub = PubStatus.UNKNOWN, latest = null, source = null)
        // Estado, formato, géneros, publicación.
        assertTrue(r.test(cond(RuleField.STATUS, "READING"), manhwa))
        assertFalse(r.test(cond(RuleField.STATUS, "READING"), manga))
        assertTrue(r.test(cond(RuleField.FORMAT, "Manga", "Manhwa"), manga))
        assertFalse(r.test(cond(RuleField.FORMAT, "Manga"), unknown))
        assertFalse(r.test(cond(RuleField.FORMAT, "Manga", exclude = true), unknown)) // ni su contraria
        assertTrue(r.test(cond(RuleField.GENRE, "acción", "Romance"), manhwa))
        assertFalse(r.test(cond(RuleField.GENRE, "Acción", "Terror"), manhwa))
        assertFalse(r.test(cond(RuleField.GENRE, "Acción", exclude = true), unknown))
        assertTrue(r.test(cond(RuleField.PUB, "FINISHED"), manga))
        assertFalse(r.test(cond(RuleField.PUB, "FINISHED", exclude = true), unknown))
        assertTrue(r.test(cond(RuleField.PUB, "UNKNOWN"), unknown)) // solo si se elige «Desconocido»
        // Valoración: sin valorar no es una nota baja ni alta.
        assertTrue(r.test(cond(RuleField.RATING, min = 8.0), manhwa))
        assertFalse(r.test(cond(RuleField.RATING, max = 4.0), unknown))
        assertFalse(r.test(cond(RuleField.RATING, max = 4.0, exclude = true), unknown))
        assertTrue(r.test(cond(RuleField.RATED, "no"), unknown))
        assertTrue(r.test(cond(RuleField.RATED, "yes"), manhwa))
        // Pendientes, al día, sin datos.
        assertTrue(r.test(cond(RuleField.PENDING, min = 10.0, max = 10.0), manhwa))
        assertTrue(r.test(cond(RuleField.UP_TO_DATE), manga))
        assertFalse(r.test(cond(RuleField.UP_TO_DATE), unknown)) // sin datos nunca está al día
        assertFalse(r.test(cond(RuleField.UP_TO_DATE, exclude = true), unknown))
        assertTrue(r.test(cond(RuleField.NO_CHAPTER_DATA), unknown))
        assertFalse(r.test(cond(RuleField.NO_CHAPTER_DATA), manhwa))
        // Progreso, empezada, descargas.
        assertTrue(r.test(cond(RuleField.PROGRESS, min = 75.0, max = 85.0), manhwa))
        assertFalse(r.test(cond(RuleField.PROGRESS, min = 0.0), unknown))
        assertTrue(r.test(cond(RuleField.STARTED, "yes"), manhwa))
        assertTrue(r.test(cond(RuleField.STARTED, "no"), unknown))
        assertTrue(r.test(cond(RuleField.DOWNLOADS, "yes"), manhwa))
        assertTrue(r.test(cond(RuleField.DOWNLOADS, "no"), manga))
        // Combinadas, con una excluida.
        val rules = SmartRules(true, listOf(cond(RuleField.FORMAT, "Manhwa"), cond(RuleField.STATUS, "COMPLETED", exclude = true), cond(RuleField.RATING, min = 8.0)))
        assertEquals(setOf("a"), ids(listOf(manhwa, manga, unknown).filter { r.matches(rules, it) }))
        // Una condición a medias (sin nada elegido) no cuenta.
        assertFalse(cond(RuleField.STATUS).let { com.mangamanhwa.app.data.collections.SmartRules(true, listOf(it)).valid.isNotEmpty() })
    }

    // ---- 25: todas o cualquiera ----

    @Test fun t25_allVersusAny() {
        val a = item("a", format = "Manhwa", score = 9.0)
        val b = item("b", format = "Manga", score = 9.0)
        val c = item("c", format = "Manhwa", score = null)
        val conditions = listOf(cond(RuleField.FORMAT, "Manhwa"), cond(RuleField.RATING, min = 8.0))
        assertEquals(setOf("a"), ids(listOf(a, b, c).filter { CollectionRules.matches(SmartRules(true, conditions), it) }))
        assertEquals(setOf("a", "b", "c"), ids(listOf(a, b, c).filter { CollectionRules.matches(SmartRules(false, conditions), it) }))
    }

    // ---- 26: la vista previa es la colección guardada ----

    @Test fun t26_previewMatchesTheSavedCollection() = runBlocking {
        val all = (1..40).map { i -> item("w:$i", format = if (i % 2 == 0) "Manhwa" else "Manga", score = if (i % 3 == 0) null else (i % 10).toDouble().coerceAtLeast(1.0), offline = i % 4) }
        val rules = SmartRules(true, listOf(cond(RuleField.FORMAT, "Manhwa"), cond(RuleField.RATING, min = 5.0), cond(RuleField.DOWNLOADS, "yes")))
        val id = store.create("Prueba", CollectionKind.SMART, rules = rules)
        // w:26 cumple las condiciones; w:8 no (sin descargas), pero sigue excluida y se puede recuperar.
        store.exclude(id, listOf("w:26", "w:8"))
        val excluded = db.collectionDao().allExclusions().map { it.workId }.toSet()
        val preview = SmartPreview.of(rules, all, excluded)
        val saved = CollectionContent.of(store.get(id)!!, all.associateBy { it.entry.mangaId }, all, emptyList(), excluded)
        assertEquals(ids(preview.items), ids(saved.visible))
        assertEquals(setOf("w:26"), ids(preview.excluded))
        assertEquals(setOf("w:26", "w:8"), ids(saved.excluded))
        assertTrue(preview.items.isNotEmpty())
        // Cada condición dice cuántas la cumplen y cuántas no se saben.
        val rating = preview.stats.first { it.condition.fieldOf == RuleField.RATING }
        assertEquals(all.count { it.score == null }, rating.unknown)
    }

    // ---- 27: colecciones vacías, con su motivo ----

    @Test fun t27_emptyCollectionsSayWhy() = runBlocking {
        val all = listOf(item("a", format = "Manga"), item("b", format = "Manga", score = null))
        assertEquals("Añade al menos una condición.", SmartPreview.of(SmartRules(), all, emptySet()).emptyReason)
        val none = SmartPreview.of(SmartRules(true, listOf(cond(RuleField.FORMAT, "Manhua"))), all, emptySet())
        assertTrue(none.items.isEmpty())
        assertTrue(none.emptyReason!!.startsWith("Ninguna obra cumple: Formato: Manhua"))
        val rated = SmartPreview.of(SmartRules(true, listOf(cond(RuleField.RATING, min = 9.0))), all, emptySet())
        assertTrue(rated.emptyReason!!.contains("sin valorar"))
        val both = SmartPreview.of(SmartRules(true, listOf(cond(RuleField.FORMAT, "Manga"), cond(RuleField.RATED, "yes"))), listOf(item("a", format = "Manhwa", score = 7.0), item("b", format = "Manga")), emptySet())
        assertEquals("Hay obras que cumplen cada condición, pero ninguna las cumple todas a la vez.", both.emptyReason)
        // Se puede guardar igual (y una manual vacía también existe).
        val id = store.create("Vacía", CollectionKind.SMART, rules = SmartRules(true, listOf(cond(RuleField.FORMAT, "Manhua"))))
        assertNotNull(store.get(id))
        assertEquals("Tu Biblioteca está vacía.", SmartPreview.of(SmartRules(true, listOf(cond(RuleField.FORMAT, "Manhua"))), emptyList(), emptySet()).emptyReason)
    }

    // ---- 28, 29, 30: se actualizan solas (progreso, valoración, publicación) ----

    @Test fun t28_t29_t30_smartCollectionsUpdateThemselves() = runBlocking {
        val items = MutableStateFlow(listOf(item("w:1", latest = 20.0, read = 5.0, score = null, pub = PubStatus.ONGOING), item("w:2", latest = 20.0, read = 20.0, score = 6.0, pub = PubStatus.ONGOING)))
        val model = CollectionsModel(store, SettingsRepository(context), items, scope)
        val upToDate = store.create("Al día", CollectionKind.SMART, rules = SmartRules(true, listOf(cond(RuleField.UP_TO_DATE))))
        val best = store.create("Las mejores", CollectionKind.SMART, rules = SmartRules(true, listOf(cond(RuleField.RATING, min = 8.0))))
        val finished = store.create("Terminadas", CollectionKind.SMART, rules = SmartRules(true, listOf(cond(RuleField.PUB, "FINISHED"))))
        scope.launch { model.all.collect {} }
        fun members(id: String) = model.all.value.firstOrNull { it.collection.id == id }?.visible?.map { it.entry.mangaId }?.toSet()
        await("cálculo inicial") { members(upToDate) == setOf("w:2") && members(best) == emptySet<String>() && members(finished) == emptySet<String>() }
        // 28: lee hasta el final → entra en «Al día».
        items.value = listOf(items.value[0].copy(readInShiori = 20.0), items.value[1])
        await("por progreso") { members(upToDate) == setOf("w:1", "w:2") }
        // 29: la valoras con un 9 → entra en «Las mejores»; le bajas la nota → sale.
        items.value = listOf(items.value[0].copy(rating = WorkRating(WorkRatingEntity("w:1", quick = 9.0, createdAt = 1))), items.value[1])
        await("por valoración") { members(best) == setOf("w:1") }
        items.value = listOf(items.value[0], items.value[1].copy(rating = WorkRating(WorkRatingEntity("w:2", quick = 8.5, createdAt = 1))))
        await("otra valoración") { members(best) == setOf("w:1", "w:2") }
        // 30: termina su publicación → entra en «Terminadas».
        items.value = listOf(items.value[0].copy(pub = PubStatus.FINISHED), items.value[1])
        await("por publicación") { members(finished) == setOf("w:1") }
    }

    // ---- 31: pendientes con numeración incompleta ----

    @Test fun t31_pendingWithIncompleteNumbering() {
        // La fuente tiene 1–104 menos el 83 (hueco): leído hasta el 80 → 23 de verdad, no 24.
        val numbers = (1..104).filter { it != 83 }.map { it.toDouble() } + listOf(50.5)
        val source = SourceChapters.parse("ext:1:x", numbers.joinToString(","), 104.0, 1)
        val counted = PendingCount.of(104.0, 80.0, source)
        assertEquals(23, counted.value)
        assertEquals(CountKind.CONFIRMED, counted.kind)
        assertEquals("23 por leer", counted.text)
        // Sabe de un capítulo más nuevo que la lista contada: estimado (y se dice).
        val newer = PendingCount.of(106.0, 80.0, source)
        assertEquals(25, newer.value)
        assertEquals(CountKind.ESTIMATED, newer.kind)
        assertEquals("≈25 por leer", newer.text)
        // Sin lista contada: por la numeración, estimado; sin nada: desconocido (no 0).
        assertEquals(CountKind.ESTIMATED, PendingCount.of(104.0, 80.0, null).kind)
        assertEquals(PendingCount.UNKNOWN, PendingCount.of(null, 80.0, null))
        // Y las condiciones usan lo mismo: con la lista contada, al día aunque falte un número intermedio.
        val done = item("x", latest = 104.0, read = 104.0, chapters = source)
        assertTrue(CollectionRules.test(cond(RuleField.UP_TO_DATE), done))
        assertTrue(CollectionRules.test(cond(RuleField.PENDING, min = 23.0, max = 23.0), item("y", latest = 104.0, read = 80.0, chapters = source)))
    }

    // ---- 32, 33: exclusiones y recuperarlas ----

    @Test fun t32_t33_exclusionsAndRecovery() = runBlocking {
        val all = listOf(item("w:1"), item("w:2"), item("w:3", format = "Manga"))
        val id = store.create("Manhwa", CollectionKind.SMART, rules = SmartRules(true, listOf(cond(RuleField.FORMAT, "Manhwa"))))
        fun content() = runBlocking {
            CollectionContent.of(store.get(id)!!, all.associateBy { it.entry.mangaId }, all, emptyList(), db.collectionDao().allExclusions().filter { it.collectionId == id }.map { it.workId }.toSet())
        }
        assertEquals(setOf("w:1", "w:2"), ids(content().visible))
        store.exclude(id, listOf("w:2"))
        assertEquals(setOf("w:1"), ids(content().visible))
        assertEquals(setOf("w:2"), ids(content().excluded))
        // Solo de esta colección: no es una exclusión de descargas ni de MyAnimeList.
        assertTrue(db.autoDownloadDao().allExclusions().isEmpty())
        val other = store.create("Otra", CollectionKind.SMART, rules = SmartRules(true, listOf(cond(RuleField.FORMAT, "Manhwa"))))
        assertTrue(db.collectionDao().allExclusions().none { it.collectionId == other })
        // Una excluida que ya no cumple las condiciones también se puede recuperar.
        store.exclude(id, listOf("w:3"))
        assertEquals(setOf("w:2", "w:3"), ids(content().excluded))
        store.restoreExcluded(id, listOf("w:2", "w:3"))
        assertEquals(setOf("w:1", "w:2"), ids(content().visible))
        assertTrue(content().excluded.isEmpty())
    }

    // ---- 34: orden y filtros temporales ----

    @Test fun t34_sortAndTemporaryFilters() = runBlocking {
        val items = MutableStateFlow(listOf(item("w:1", title = "Beta"), item("w:2", title = "Alfa", status = ReadingStatus.PAUSED), item("w:3", title = "Gamma")))
        val model = CollectionsModel(store, SettingsRepository(context), items, scope)
        val id = store.create("Mía", CollectionKind.MANUAL)
        store.addWorks(id, listOf("w:3", "w:1", "w:2"))
        scope.launch { model.detail.collect {} }
        model.open(id)
        fun order() = model.detail.value?.items?.map { it.entry.mangaId }
        await("orden personalizado") { order() == listOf("w:3", "w:1", "w:2") }
        assertTrue(model.detail.value!!.sort.custom)
        // Cambiar el orden a mano.
        model.moveWork(id, "w:2", -2)
        await("movida") { order() == listOf("w:2", "w:3", "w:1") }
        // Por título en las dos direcciones; se recuerda en la colección.
        model.setSort(id, false, LibrarySort.TITLE, true)
        await("A–Z") { order() == listOf("w:2", "w:1", "w:3") }
        model.setSort(id, false, LibrarySort.TITLE, false)
        await("Z–A") { order() == listOf("w:3", "w:1", "w:2") }
        assertEquals(LibrarySort.TITLE.name, store.get(id)!!.sort)
        // Filtro temporal: no cambia la colección.
        model.updateFilters { it.copy(status = ReadingStatus.PAUSED) }
        await("filtrada") { order() == listOf("w:2") }
        assertEquals(3, model.detail.value!!.content.count)
        assertEquals(3, db.collectionDao().worksOf(id).size)
        model.updateFilters { LibraryFilters() }
        await("sin filtros") { order()?.size == 3 }
        // Y en una inteligente, un filtro temporal no cambia sus condiciones.
        val smart = store.create("Leyendo", CollectionKind.SMART, rules = SmartRules(true, listOf(cond(RuleField.STATUS, "READING"))))
        val rulesBefore = store.get(smart)!!.rules
        model.open(smart)
        model.updateFilters { it.copy(query = "gam") }
        await("buscar") { order() == listOf("w:3") }
        assertEquals(rulesBefore, store.get(smart)!!.rules)
        // La lista de colecciones recuerda su orden y su filtro.
        val settings = SettingsRepository(context)
        model.setListSort(CollectionListSort.NAME)
        model.setKind(CollectionKindFilter.SMART)
        await("recordados") { runBlocking { settings.settings.first() }.let { it.collectionsSort == "NAME" && it.collectionsKind == "SMART" } }
    }

    // ---- 35: cambiar de fuente no cambia sus colecciones ----

    @Test fun t35_changingProviderKeepsCollections() = runBlocking {
        libraryRow("w:1", source = "ext:1:vieja")
        val manual = store.create("Mía", CollectionKind.MANUAL)
        store.addWorks(manual, listOf("w:1"))
        val smart = store.create("Leyendo", CollectionKind.SMART, rules = SmartRules(true, listOf(cond(RuleField.STATUS, "READING"))))
        store.exclude(smart, listOf("w:1"))
        // Cambio de fuente: misma identidad, otra referencia de lectura.
        db.libraryDao().upsert(db.libraryDao().get("w:1")!!.copy(sourceId = "ext:9:nueva"))
        assertEquals(listOf(manual), db.collectionDao().collectionsOf("w:1").map { it.collectionId })
        assertEquals(listOf("w:1"), db.collectionDao().allExclusions().map { it.workId })
    }

    // ---- 36: quitar de la Biblioteca y volver a añadir ----

    @Test fun t36_removeFromLibraryAndAddBack() = runBlocking {
        val inLibrary = MutableStateFlow(listOf(item("w:1"), item("w:2")))
        val id = store.create("Mía", CollectionKind.MANUAL)
        store.addWorks(id, listOf("w:1", "w:2"))
        val smart = store.create("Manhwa", CollectionKind.SMART, rules = SmartRules(true, listOf(cond(RuleField.FORMAT, "Manhwa"))))
        val model = CollectionsModel(store, SettingsRepository(context), inLibrary, scope)
        scope.launch { model.all.collect {} }
        fun of(cid: String) = model.all.value.firstOrNull { it.collection.id == cid }
        await("inicial") { of(id)?.count == 2 && of(smart)?.count == 2 }
        inLibrary.value = listOf(item("w:2")) // se quita w:1 de la Biblioteca
        await("quitada") { of(id)?.count == 1 && of(id)?.hidden == 1 && of(smart)?.count == 1 }
        // La asociación de la manual se conserva (oculta) y vuelve a su sitio.
        assertEquals(listOf("w:1", "w:2"), db.collectionDao().worksOf(id).map { it.workId })
        inLibrary.value = listOf(item("w:1"), item("w:2"))
        await("de vuelta") { of(id)?.visible?.map { it.entry.mangaId } == listOf("w:1", "w:2") && of(id)?.hidden == 0 && of(smart)?.count == 2 }
    }

    // ---- 37: borrar todos los datos de una obra solo toca esa obra ----

    @Test fun t37_eraseOnlyTouchesThatWork() = runBlocking {
        libraryRow("w:1")
        libraryRow("w:2")
        val a = store.create("A", CollectionKind.MANUAL)
        store.addWorks(a, listOf("w:1", "w:2"))
        val smart = store.create("S", CollectionKind.SMART, rules = SmartRules(true, listOf(cond(RuleField.STATUS, "READING"))))
        store.exclude(smart, listOf("w:1", "w:2"))
        val removal = WorkRemoval(db, null, null)
        val data = removal.data("w:1")
        assertEquals(1, data.collections)
        assertEquals(1, data.collectionExclusions)
        assertTrue(data.personalLines().contains("Su lugar en 1 colección manual"))
        assertTrue(data.personalLines().contains("Su exclusión de 1 colección inteligente"))
        removal.eraseAll("w:1")
        assertEquals(listOf("w:2"), db.collectionDao().worksOf(a).map { it.workId })
        assertEquals(listOf("w:2"), db.collectionDao().allExclusions().map { it.workId })
        assertEquals(2, store.all().size)
        // Quitar solo de la Biblioteca (sin borrar) no toca las colecciones.
        removal.removeFromShiori("w:2")
        assertEquals(listOf("w:2"), db.collectionDao().worksOf(a).map { it.workId })
    }

    // ---- 38: todo sigue tras reiniciar ----

    @Test fun t38_persistsAfterRestart() = runBlocking {
        val name = "collections-restart-test.db"
        context.deleteDatabase(name)
        var file = Room.databaseBuilder(context, AppDatabase::class.java, name).allowMainThreadQueries().build()
        val s1 = CollectionStore(file)
        val manual = s1.create("Mía", CollectionKind.MANUAL, icon = "star")
        s1.addWorks(manual, listOf("w:2", "w:1"))
        val rules = SmartRules(false, listOf(cond(RuleField.RATING, min = 8.0), cond(RuleField.DOWNLOADS, "yes", exclude = true)))
        val smart = s1.create("Lista", CollectionKind.SMART, rules = rules)
        s1.exclude(smart, listOf("w:3"))
        s1.setSort(smart, LibrarySort.TITLE.name, true)
        file.close()
        file = Room.databaseBuilder(context, AppDatabase::class.java, name).allowMainThreadQueries().build()
        try {
            val s2 = CollectionStore(file)
            assertEquals(listOf("Mía", "Lista"), s2.all().map { it.name })
            assertEquals(listOf("w:2", "w:1"), file.collectionDao().worksOf(manual).map { it.workId })
            assertEquals(rules, s2.get(smart)!!.smartRules)
            assertEquals(LibrarySort.TITLE.name, s2.get(smart)!!.sort)
            assertEquals(listOf("w:3"), file.collectionDao().allExclusions().map { it.workId })
        } finally {
            file.close()
            context.deleteDatabase(name)
        }
    }

    // ---- 42: bibliotecas grandes ----

    @Test fun t42_largeLibraries() = runBlocking {
        val all = (1..2_000).map { i ->
            item("w:$i", format = listOf("Manga", "Manhwa", "Manhua")[i % 3], score = if (i % 4 == 0) null else (i % 10 + 1).toDouble(), latest = (i % 200).toDouble(), read = (i % 150).toDouble(), offline = i % 5, pub = PubStatus.entries[i % PubStatus.entries.size])
        }
        val byId = all.associateBy { it.entry.mangaId }
        val collections = (1..10).map { n ->
            val rules = SmartRules(n % 2 == 0, listOf(cond(RuleField.FORMAT, "Manhwa"), cond(RuleField.RATING, min = n.toDouble()), cond(RuleField.PENDING, min = 1.0)))
            store.create("S$n", CollectionKind.SMART, rules = rules)
        } + (1..5).map { n -> store.create("M$n", CollectionKind.MANUAL).also { store.addWorks(it, (1..400).map { i -> "w:${i * n}" }) } }
        val works = db.collectionDao().allWorks().groupBy { it.collectionId }.mapValues { (_, l) -> l.sortedBy { it.position }.map { it.workId } }
        val start = System.nanoTime()
        val contents = store.all().map { CollectionContent.of(it, byId, all, works[it.id].orEmpty(), emptySet()) }
        val ms = (System.nanoTime() - start) / 1_000_000
        println("15 colecciones sobre 2.000 obras: $ms ms")
        assertEquals(15, contents.size)
        contents.filter { it.collection.kindOf == CollectionKind.SMART }.forEach { c ->
            assertEquals(all.count { CollectionRules.matches(c.collection.smartRules, it) }, c.count)
        }
        assertEquals(400, contents.first { it.collection.name == "M1" }.count)
        // Un margen amplio solo para detectar algo desproporcionado (los tiempos reales van en el informe de rendimiento).
        assertTrue("$ms ms", ms < 5_000)
    }
}

package com.mangamanhwa.app.data

import com.mangamanhwa.app.data.extensions.AdultRating
import com.mangamanhwa.app.data.extensions.ExtMeta
import com.mangamanhwa.app.data.extensions.ExtensionIndex
import com.mangamanhwa.app.data.extensions.IndexEntry
import com.mangamanhwa.app.data.extensions.OnDemand
import com.mangamanhwa.app.data.extensions.SourceInfo
import com.mangamanhwa.app.data.extensions.SourceMeta
import com.mangamanhwa.app.ui.explore.LocalFilters
import com.mangamanhwa.app.ui.explore.interleaveInto
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

/** Etapa B: clasificación, modalidades de búsqueda, consultas a muchas fuentes, carga diferida y filtros. */
@OptIn(ExperimentalCoroutinesApi::class)
class StageBTest {

    // ---- Formato ----

    @Test fun formatComesFromReliableDataOnly() {
        // MangaDex manda sobre las etiquetas; "webtoon" no implica Corea.
        assertEquals(WorkFormat.MANHWA, FormatClassifier.classify("ko", emptyList()))
        assertEquals(WorkFormat.MANGA, FormatClassifier.classify("ja", listOf("Webtoon")))
        assertEquals(WorkFormat.UNKNOWN, FormatClassifier.classify(null, listOf("Webtoon", "Acción")))
        assertEquals(WorkFormat.MANHUA, FormatClassifier.classify(null, listOf("Manhua", "Cultivo")))
        assertEquals(WorkFormat.MANHWA, FormatClassifier.classify(null, listOf("Coreano")))
        // Origen occidental según MangaDex: incompatible.
        assertEquals(WorkFormat.INCOMPATIBLE, FormatClassifier.classify("en", emptyList()))
        // Sin datos: sin clasificar (nunca por el nombre de la fuente ni su idioma).
        assertEquals(WorkFormat.UNKNOWN, FormatClassifier.classify(null, emptyList()))
        // Etiquetas contradictorias: sin clasificar.
        assertEquals(WorkFormat.UNKNOWN, FormatClassifier.classify(null, listOf("Manga", "Manhwa")))
    }

    @Test fun novelsAndWesternComicsAreIncompatibleButAdaptationsAreNot() {
        assertEquals(WorkFormat.INCOMPATIBLE, FormatClassifier.classify(null, listOf("Novela", "Fantasía")))
        assertEquals(WorkFormat.INCOMPATIBLE, FormatClassifier.classify(null, listOf("Light Novel")))
        assertEquals(WorkFormat.INCOMPATIBLE, FormatClassifier.classify(null, listOf("Web Novel")))
        // La novela gana aunque MangaDex conozca el manhwa con el mismo título (es otra obra).
        assertEquals(WorkFormat.INCOMPATIBLE, FormatClassifier.classify("ko", listOf("Novela")))
        // Adaptación de novela a manhwa: compatible.
        assertEquals(WorkFormat.MANHWA, FormatClassifier.classify(null, listOf("Manhwa", "Novela")))
        assertEquals(WorkFormat.INCOMPATIBLE, FormatClassifier.classify(null, listOf("Cómic", "Superhéroes")))
        assertEquals(WorkFormat.MANHUA, FormatClassifier.classify(null, listOf("Comic", "Manhua")))
        // "Western" (del oeste) es un género de manga, no un cómic occidental.
        assertEquals(WorkFormat.MANGA, FormatClassifier.classify(null, listOf("Manga", "Western")))
        assertEquals(WorkFormat.UNKNOWN, FormatClassifier.classify(null, listOf("Western")))
    }

    @Test fun manualFormatWinsAndSurvivesProviderChange() {
        val manual = mapOf("ext:1:/a" to WorkFormat.MANHUA)
        assertEquals(WorkFormat.MANHUA, FormatStore.resolve("ext:1:/a", WorkFormat.MANHWA, manual, emptyMap()))
        // Obra de la biblioteca: la nueva fuente (otra referencia) hereda el formato guardado en la identidad.
        val saved = mapOf("ext:2:/b" to (WorkFormat.MANGA to false), "ext:3:/c" to (WorkFormat.MANHWA to true))
        assertEquals(WorkFormat.MANGA, FormatStore.resolve("ext:2:/b", WorkFormat.UNKNOWN, emptyMap(), saved))
        assertEquals(WorkFormat.MANGA, FormatStore.resolve("ext:2:/b", null, emptyMap(), saved))
        // Una corrección manual guardada no la cambia ninguna clasificación automática posterior.
        assertEquals(WorkFormat.MANHWA, FormatStore.resolve("ext:3:/c", WorkFormat.MANGA, emptyMap(), saved))
        assertEquals(WorkFormat.UNKNOWN, FormatStore.resolve("x", null, emptyMap(), emptyMap()))
    }

    // ---- Filtros de Explorar ----

    private fun ext(id: String, cover: String? = "c", genres: List<String> = emptyList()) =
        Manga("ext:7:$id", id, cover, "", null, null, null, genres, emptyList())

    private fun md(id: String, origin: String?) = Manga(id, id, "c", "", null, null, origin, emptyList(), emptyList())

    private fun meta(rating: Int = AdultRating.UNKNOWN, mdOrigin: String? = null, genres: List<String> = emptyList(), chapters: Int = -1) =
        ExtMeta(adult = false, originalLanguage = null, genres = genres, malId = null, rating = rating, mdOrigin = mdOrigin, chapters = chapters)

    private fun keep(
        m: Manga,
        meta: ExtMeta?,
        adultNow: Boolean = false,
        strict: Boolean = false,
        quality: QualityFilters = QualityFilters(),
        chapters: Int? = null,
        kind: ComicKind = ComicKind.ALL,
        coverMissing: Boolean = false,
    ) = LocalFilters.keep(
        m, meta, kind, emptyList(), PublicationStatus.ANY, adultNow,
        strict = strict, quality = quality, chapters = chapters, coverMissing = coverMissing,
    )

    @Test fun incompatibleFormatsNeverShowEvenWithAdult() {
        assertFalse(keep(ext("/novela"), meta(genres = listOf("Novela")), adultNow = true))
        assertFalse(keep(md("en-comic", "en"), null, adultNow = true))
        assertTrue(keep(md("jp", "ja"), null))
    }

    @Test fun adultModes() {
        // Equilibrado: se ocultan las adultas identificadas; las desconocidas se ven.
        assertFalse(keep(ext("/a"), meta(AdultRating.YES)))
        assertTrue(keep(ext("/a"), meta(AdultRating.UNKNOWN)))
        assertTrue(keep(ext("/a"), null))
        // Estricto: también las desconocidas (y las aún sin comprobar).
        assertFalse(keep(ext("/a"), meta(AdultRating.UNKNOWN), strict = true))
        assertFalse(keep(ext("/a"), null, strict = true))
        assertTrue(keep(ext("/a"), meta(AdultRating.NO), strict = true))
        // +18 activado: todas (dentro de los formatos compatibles).
        assertTrue(keep(ext("/a"), meta(AdultRating.YES), adultNow = true, strict = true))
        // MangaDex ya filtra en su servidor: el modo estricto no oculta sus obras.
        assertTrue(keep(md("x", "ko"), null, strict = true))
    }

    @Test fun qualityFiltersDistinguishConfirmedFromPending() {
        val defaults = QualityFilters()
        // Por defecto se ocultan solo las de cero capítulos comprobados; sin comprobar (o con error) se ven.
        assertFalse(keep(ext("/a"), meta(), quality = defaults, chapters = 0))
        assertTrue(keep(ext("/a"), meta(), quality = defaults, chapters = null))
        assertTrue(keep(ext("/a"), meta(), quality = defaults, chapters = 3))
        val strictQ = QualityFilters(hideUnchecked = true, hideNoCover = true, hideUnknownFormat = true)
        assertFalse(keep(ext("/a"), meta(), quality = strictQ, chapters = null))
        assertFalse(keep(ext("/a", genres = listOf("Manhwa")), meta(genres = listOf("Manhwa")), quality = strictQ, chapters = 3, coverMissing = true))
        assertFalse(keep(ext("/a"), meta(), quality = strictQ, chapters = 3))
        assertTrue(keep(ext("/a"), meta(genres = listOf("Manhwa")), quality = strictQ, chapters = 3))
    }

    @Test fun kindFilterUsesClassificationNotGuesses() {
        assertFalse(keep(ext("/a"), meta(mdOrigin = "ko"), kind = ComicKind.MANGA))
        assertTrue(keep(ext("/a"), meta(mdOrigin = "ko"), kind = ComicKind.MANHWA))
        // Formato desconocido: no se quita por el tipo (lo explica el aviso).
        assertTrue(keep(ext("/a"), meta(), kind = ComicKind.MANGA))
    }

    // ---- Modalidades de búsqueda ----

    private val sources = (1..30).map { SourceInfo(it.toLong(), "Fuente %02d".format(it)) }

    @Test fun searchModesPickTheRightSources() {
        val rank: (SourceInfo) -> Long = { 0 }
        // Sin elegir: las que mejor responden.
        assertEquals(SourcePlan.QUICK_FALLBACK, SourcePlan.targets(sources, emptyMap(), SearchMode.QUICK, rank).size)
        assertEquals(SourcePlan.EXTENDED_FALLBACK, SourcePlan.targets(sources, emptyMap(), SearchMode.EXTENDED, rank).size)
        assertEquals(30, SourcePlan.targets(sources, emptyMap(), SearchMode.EXHAUSTIVE, rank).size)
        val tiers = mapOf(3L to SourceTier.PRIMARY, 5L to SourceTier.SECONDARY, 7L to SourceTier.EXCLUDED, 9L to SourceTier.PRIMARY)
        assertEquals(listOf(3L, 9L), SourcePlan.targets(sources, tiers, SearchMode.QUICK, rank).map { it.id })
        assertEquals(listOf(3L, 9L, 5L), SourcePlan.targets(sources, tiers, SearchMode.EXTENDED, rank).map { it.id })
        val all = SourcePlan.targets(sources, tiers, SearchMode.EXHAUSTIVE, rank)
        assertEquals(29, all.size)
        assertFalse(all.any { it.id == 7L })
        assertEquals(listOf(3L, 9L, 5L), all.take(3).map { it.id })
        // Las suspendidas o que fallan no se consultan.
        assertEquals(listOf(9L), SourcePlan.targets(sources, tiers, SearchMode.QUICK, rank, skip = { it.id == 3L }).map { it.id })
    }

    @Test fun tiersAndModesAreSavedAsText() {
        val tiers = mapOf(1L to SourceTier.PRIMARY, -5L to SourceTier.EXCLUDED, 9L to SourceTier.NORMAL)
        val text = SourceTier.encode(tiers)
        assertEquals(mapOf(1L to SourceTier.PRIMARY, -5L to SourceTier.EXCLUDED), SourceTier.parse(text))
        assertEquals(emptyMap<Long, SourceTier>(), SourceTier.parse("basura;1:Z;:P"))
        // La exhaustiva nunca queda guardada como modalidad por defecto.
        assertEquals(SearchMode.EXTENDED, SearchMode.from("EXHAUSTIVE"))
        assertEquals(SearchMode.QUICK, SearchMode.from("QUICK"))
        assertEquals(LibraryLayout.GRID3, LibraryLayout.from(null))
        assertEquals(LibraryLayout.LIST, LibraryLayout.from("LIST"))
        assertEquals(AdultMode.BALANCED, AdultMode.from(null))
    }

    // ---- Consultas a muchas fuentes ----

    @Test fun fanOutDeliversProgressivelyAndCountsEveryOutcome() = runTest {
        val latency = mapOf(1L to 100L, 2L to 300L, 3L to 50_000L, 4L to 200L, 5L to 150L)
        val arrivals = mutableListOf<Pair<Long, Long>>()
        val running = AtomicInteger()
        var peak = 0
        val count = fanOut(
            ids = latency.keys.toList(),
            parallel = 2,
            perSourceMs = { 1_000 },
            totalMs = 10_000,
            isEmpty = { items: List<String> -> items.isEmpty() },
            call = { id ->
                peak = maxOf(peak, running.incrementAndGet())
                try {
                    delay(latency.getValue(id))
                    if (id == 4L) error("fallo de la fuente")
                    if (id == 5L) emptyList() else listOf("obra $id")
                } finally {
                    running.decrementAndGet()
                }
            },
        ) { id, _, _ -> arrivals += id to currentTime }
        assertEquals(5, count.total)
        assertEquals(2, count.withResults)
        assertEquals(1, count.empty)
        assertEquals(1, count.failed)
        assertEquals(1, count.timedOut)
        assertEquals(0, count.pending)
        assertTrue("como mucho 2 a la vez", peak <= 2)
        // La primera llega a los 100 ms, sin esperar a la lenta.
        assertEquals(1L to 100L, arrivals.first())
    }

    @Test fun fanOutStopsAtTheTotalLimitAndCancelsTheRest() = runTest {
        val started = AtomicInteger()
        val count = fanOut(
            ids = (1L..10L).toList(),
            parallel = 2,
            perSourceMs = { 60_000 },
            totalMs = 5_000,
            isEmpty = { _: Int -> false },
            call = {
                started.incrementAndGet()
                delay(4_000)
                1
            },
        )
        assertEquals(5_000L, currentTime)
        assertEquals(2, count.withResults)
        assertEquals(8, count.timedOut)
        // No se empezaron consultas nuevas después del límite.
        assertEquals(4, started.get())
    }

    @Test fun cancellingASearchCancelsPendingQueries() = runTest {
        val finished = AtomicInteger()
        val started = AtomicInteger()
        val job = launch {
            fanOut(
                ids = (1L..20L).toList(),
                parallel = 4,
                perSourceMs = { 60_000 },
                totalMs = 60_000,
                isEmpty = { _: Int -> false },
                call = {
                    started.incrementAndGet()
                    delay(2_000)
                    finished.incrementAndGet()
                    1
                },
            )
        }
        advanceTimeBy(1_000)
        job.cancel()
        advanceTimeBy(60_000)
        assertEquals(4, started.get())
        assertEquals(0, finished.get())
    }

    // ---- Carga diferida ----

    @Test fun onDemandCreatesEachOnceAndLimitsConcurrency() = runTest {
        val created = AtomicInteger()
        val running = AtomicInteger()
        var peak = 0
        val lazy = OnDemand<String, String>(this, parallel = 3) { key ->
            created.incrementAndGet()
            peak = maxOf(peak, running.incrementAndGet())
            delay(100)
            running.decrementAndGet()
            if (key == "rota") null else "fuente $key"
        }
        val keys = (1..10).map { "ext$it" }
        // Varias peticiones a la vez de la misma extensión: se crea una sola vez.
        val results = (keys + keys).map { k -> async { lazy.get(k) } }.awaitAll()
        assertEquals(10, created.get())
        assertTrue(peak <= 3)
        assertEquals("fuente ext1", results.first())
        assertEquals(10, lazy.count.value)
        // Si falla no se guarda (se reintenta la próxima vez).
        assertNull(lazy.get("rota"))
        assertNull(lazy.get("rota"))
        assertEquals(12, created.get())
        lazy.forget("ext1")
        assertFalse(lazy.isReady("ext1"))
        assertEquals(9, lazy.count.value)
    }

    @Test fun onDemandKeepsCreatingWhenTheCallerIsCancelled() = runTest {
        val lazy = OnDemand<String, String>(this, parallel = 1) { delay(500); "ok" }
        val caller = launch { lazy.get("a") }
        advanceTimeBy(100)
        caller.cancel()
        advanceTimeBy(1_000)
        runCurrent()
        assertTrue(lazy.isReady("a"))
    }

    @Test fun onDemandDropsWhatWasBeingCreatedWhenForgotten() = runTest {
        // Se desactiva una extensión mientras se está cargando: su fuente no queda guardada como creada.
        val lazy = OnDemand<String, String>(this, parallel = 1) { delay(500); "ok" }
        val caller = async { lazy.get("a") }
        advanceTimeBy(100)
        lazy.forget("a")
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals("ok", caller.await())
        assertFalse(lazy.isReady("a"))
        assertEquals(0, lazy.count.value)
        // La siguiente petición vuelve a crearla con normalidad.
        val again = async { lazy.get("a") }
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals("ok", again.await())
        assertTrue(lazy.isReady("a"))
    }

    @Test fun indexIsValidOnlyForTheSameFile() {
        val dir = Files.createTempDirectory("indice").toFile()
        val ext = File(dir, "eu.kanade.prueba.ext").apply { writeText("v1") }
        val file = File(dir, "indice.json")
        val entry = IndexEntry(
            "eu.kanade.prueba", "Prueba", 3, "1.4.3", ext.length(), ext.lastModified(), listOf("abc"), ".Prueba",
            listOf(SourceMeta(42, "Prueba", "es")), nsfw = true,
        )
        ExtensionIndex(file).put(entry)
        // Se lee de disco en otra sesión.
        val again = ExtensionIndex(file)
        assertEquals(entry, again.get("eu.kanade.prueba", ext))
        assertTrue(again.nsfw("eu.kanade.prueba"))
        // Otra versión del archivo: la entrada ya no vale (hay que volver a cargarla).
        ext.writeText("versión 2 más larga")
        assertNull(again.get("eu.kanade.prueba", ext))
        again.remove(listOf("eu.kanade.prueba"))
        assertEquals(0, ExtensionIndex(file).size)
        dir.deleteRecursively()
    }

    @Test fun boundedCacheForgetsTheLeastRecentlyUsed() {
        val cache = boundedCache<String, Int>(3)
        cache["a"] = 1
        cache["b"] = 2
        cache["c"] = 3
        cache["a"]
        cache["d"] = 4
        assertEquals(setOf("a", "c", "d"), cache.keys.toSet())
        assertEquals(5, cache.merge("a", 4, Int::plus))
        assertEquals(4, cache.putIfAbsent("d", 9))
    }

    @Test fun newResultsAreAppendedWithoutMovingWhatIsShown() {
        fun m(id: String, title: String = id): Pair<Manga, Readability?> = Manga(id, title, null, "", null, null, null, emptyList(), emptyList()) to null
        val long = "Una obra con un titulo largo"
        val items = mutableListOf(m("x1", long), m("x2"))
        val captions = HashMap<String, String>()
        val grouper = com.mangamanhwa.app.data.works.WorkGrouper()
        items.forEach { grouper.add(it.first, "A") }
        interleaveInto(listOf("A" to listOf(m("a1"), m("a2")), "B" to listOf(m("b1"), m("x1dup", long))), items, captions, grouper)
        assertEquals(listOf("x1", "x2", "a1", "b1", "a2"), items.map { it.first.id })
        assertEquals("A", captions["a1"])
        // La misma obra en otra fuente suma una fuente a la tarjeta que ya se veía.
        assertEquals("2 fuentes", captions["x1"])
    }

    @Test fun countDescriptionNeverCallsATimeoutAnEmptyResult() {
        val text = FanoutCount(total = 10, withResults = 4, empty = 2, failed = 1, timedOut = 1).describe()
        assertEquals("4 con resultados · 2 sin resultados · 1 con error · 1 sin respuesta a tiempo · 2 pendientes", text)
    }
}

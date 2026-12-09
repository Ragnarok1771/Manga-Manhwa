package com.mangamanhwa.app.data

import com.mangamanhwa.app.data.works.ChapterClassifier
import com.mangamanhwa.app.data.works.ChapterKind
import com.mangamanhwa.app.data.works.Coverage
import com.mangamanhwa.app.data.works.CoverageChecker
import com.mangamanhwa.app.data.works.CoverageState
import com.mangamanhwa.app.data.works.Editions
import com.mangamanhwa.app.data.works.ProviderCandidate
import com.mangamanhwa.app.data.works.ProviderCoverageEntity
import com.mangamanhwa.app.data.works.ProviderRanking
import com.mangamanhwa.app.ui.detail.ChapterOrder
import com.mangamanhwa.app.ui.detail.CoverageText
import com.mangamanhwa.app.ui.detail.SourceHit
import com.mangamanhwa.app.ui.detail.rankHits
import com.mangamanhwa.app.data.local.ChapterProgressEntity
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/**
 * Etapa C.2: clasificación de capítulos (§7), recomendación de fuente (§8) y comparación de fuentes
 * antes de vincular (§19). Sin red: listas de capítulos inventadas.
 */
class ChapterCoverageTest {
    private fun ch(n: String?, title: String? = null, lang: String = "es", group: String = "g1", id: String? = null) =
        Chapter(id ?: "c-$n-$title-$lang-$group", "src", n, null, title, lang, listOf(group), 0, null)

    private fun story(range: IntRange, lang: String = "es", group: String = "g1") = range.map { ch("$it", lang = lang, group = group) }

    // ---- §7: clasificación ----

    @Test fun noticesAnnouncementsReviewsAndAdsAreNotStory() {
        val cases = mapOf(
            "Aviso" to ChapterKind.NOTICE,
            "AVISO IMPORTANTE: nos vamos de vacaciones" to ChapterKind.NOTICE,
            "[Aviso] el scan se pausa" to ChapterKind.NOTICE,
            "Hiatus" to ChapterKind.NOTICE,
            "Notice: season 2" to ChapterKind.NOTICE,
            "Break" to ChapterKind.NOTICE,
            "Información" to ChapterKind.NOTICE,
            "Anuncio: nueva temporada" to ChapterKind.ANNOUNCEMENT,
            "Announcement" to ChapterKind.ANNOUNCEMENT,
            "Recap de la temporada 1" to ChapterKind.REVIEW,
            "Resumen" to ChapterKind.REVIEW,
            "Publicidad" to ChapterKind.AD,
            "Patreon" to ChapterKind.AD,
            "Reclutamiento: buscamos traductores" to ChapterKind.AD,
        )
        cases.forEach { (title, kind) ->
            val c = ChapterClassifier.classifyOne(ch("50", title))
            assertEquals(title, kind, c.kind)
            assertTrue(title, c.kind.excluded)
            assertFalse(title, c.kind.narrative)
        }
    }

    @Test fun storyTitlesThatMentionTheWordsStayChapters() {
        // Solo mencionarlo, o una palabra que también es un título normal, no lo convierte en aviso.
        listOf("El aviso del rey", "Break the limit", "Información clasificada", "Resumen de una vida", "Un poder extra inesperado", "Anunciación")
            .forEach { title -> assertEquals(title, ChapterKind.NARRATIVE, ChapterClassifier.classifyOne(ch("7", title)).kind) }
    }

    @Test fun decimalsSplitsExtrasAndUnknown() {
        assertEquals(ChapterKind.DECIMAL, ChapterClassifier.classifyOne(ch("10.5")).kind)
        assertEquals(ChapterKind.SPLIT, ChapterClassifier.classifyOne(ch("11", "Parte 2")).kind)
        assertEquals(ChapterKind.SPLIT, ChapterClassifier.classifyOne(ch("11.2", "El duelo (2/2)")).kind)
        assertEquals(ChapterKind.SIDE_STORY, ChapterClassifier.classifyOne(ch("3", "Side Story 3")).kind)
        assertEquals(ChapterKind.SIDE_STORY, ChapterClassifier.classifyOne(ch(null, "Historia paralela: la infancia")).kind)
        assertEquals(ChapterKind.SPECIAL, ChapterClassifier.classifyOne(ch("20.5", "Especial de Navidad")).kind)
        val unknown = ChapterClassifier.classifyOne(ch(null, "Oneshot sin número"))
        assertEquals(ChapterKind.UNKNOWN, unknown.kind)
        assertFalse("lo dudoso se marca como dudoso", unknown.sure)
    }

    @Test fun translationsCountOnceAndRepeatsAreDuplicates() {
        val list = story(1..5, "es-la") + story(1..5, "es", "g2") + listOf(ch("3", lang = "es-la", id = "repetido"))
        val classified = ChapterClassifier.classify(list)
        assertEquals(1, classified.count { it.kind == ChapterKind.DUPLICATE })
        val c = Coverage.of(list)
        assertEquals("otra traducción no cuenta dos veces", 5, c.narrative)
        assertEquals(1, c.duplicates)
        assertEquals(setOf("es", "es-la"), c.languages)
    }

    @Test fun coverageCountsStoryChaptersGapsAndExcluded() {
        val list = story(1..10) - setOf(story(4..6).toSet()).flatten().toSet() +
            listOf(ch("10.5"), ch("11", "Parte 1"), ch("11", "Parte 2"), ch("12", "Aviso"), ch(null, "Side story"))
        val c = Coverage.of(list)
        // 1-3, 7-10, 10.5, 11 (partido, una vez); el 12 es un aviso.
        assertEquals(9, c.narrative)
        assertEquals(11.0, c.last)
        assertEquals(listOf(4..6), c.gaps)
        assertEquals(3, c.missing)
        assertEquals(1, c.excluded)
        assertEquals(1, c.extras)
        assertTrue(c.has(11.0))
        assertFalse("un aviso con número no es ese capítulo", c.has(12.0))
        assertFalse(c.has(5.0))
    }

    @Test fun storyNumbersIgnoreNoticesForLatestAndNewChapters() {
        val list = story(1..40) + ch("41", "Aviso: hiatus hasta marzo")
        assertEquals(40.0, ChapterClassifier.narrativeNumbers(list).maxOrNull())
    }

    @Test fun nextChapterSkipsNoticesButTheyStayInTheList() {
        val list = story(1..3) + ch("3.5", "Aviso") + ch("4")
        val third = list.first { it.number == "3" }
        assertEquals("4", ChapterOrder.nextStory(list, third)?.number)
        // Abrir el aviso no cambia por dónde se va.
        val progress = mapOf(
            third.id to ChapterProgressEntity(third.id, "w", "3", 19, 20, completed = true, updatedAt = 1),
            "c-3.5-Aviso-es-g1" to ChapterProgressEntity("c-3.5-Aviso-es-g1", "w", null, 0, 1, completed = true, updatedAt = 2),
        )
        assertEquals("4", ChapterOrder.locate(list, progress).chapter?.number)
    }

    // ---- §8: recomendación ----

    private fun counted(list: List<Chapter>, tookMs: Long = 0) = CoverageState.Counted(Coverage.of(list), 0, tookMs)

    @Test fun moreStoryChaptersWinsAndTiesKeepTheActive() {
        val a = ProviderCandidate("a", counted(story(1..100)))
        val b = ProviderCandidate("b", counted(story(1..102)))
        assertEquals("102 frente a 100 equivalentes: la de 102", "b", ProviderRanking.recommend(listOf(a, b), null, "a").best)
        val same = ProviderCandidate("c", counted(story(1..100)))
        assertEquals("a igualdad se queda la activa", "a", ProviderRanking.recommend(listOf(same, a), null, "a").best)
    }

    @Test fun notByTotalEntriesNorByHighestNumberAlone() {
        // Muchas entradas (traducciones, avisos, repetidos) pero menos capítulos de la historia.
        val noisy = story(1..60) + story(1..60, "es-la", "g2") + (61..80).map { ch("$it", "Aviso") }
        // Un número altísimo suelto no hace que tenga más.
        val oneHigh = story(1..20) + ch("500")
        val solid = story(1..90)
        val r = ProviderRanking.recommend(
            listOf(ProviderCandidate("noisy", counted(noisy)), ProviderCandidate("high", counted(oneHigh)), ProviderCandidate("solid", counted(solid))),
            null, null,
        )
        assertEquals("solid", r.best)
    }

    @Test fun havingTheUsersNextChapterComesFirst() {
        val many = ProviderCandidate("many", counted(story(1..80)))
        val recent = ProviderCandidate("recent", counted(story(81..95)))
        assertEquals("recent", ProviderRanking.recommend(listOf(many, recent), next = 86.0, active = null).best)
    }

    @Test fun otherEditionIsNotComparedAsEqual() {
        val color = ProviderCandidate("color", counted(story(1..120)), otherEdition = true)
        val normal = ProviderCandidate("normal", counted(story(1..110)))
        assertEquals("normal", ProviderRanking.recommend(listOf(color, normal), null, null).best)
        assertEquals("color", Editions.of("Solo Leveling (Full Color)"))
        assertTrue(Editions.differ("Solo Leveling (Color)", "Solo Leveling"))
        assertFalse(Editions.differ("Colorful days", "Colorful days"))
    }

    @Test fun incompleteComparisonIsSaidAndNeverClaimsEverything() {
        val ok = ProviderCandidate("ok", counted(story(1..50)))
        val pending = ProviderCandidate("pending", CoverageState.Checking)
        val failed = ProviderCandidate("failed", CoverageState.TimedOut(0))
        val r = ProviderRanking.recommend(listOf(ok, pending, failed), null, null)
        assertEquals("ok", r.best)
        assertFalse(r.complete)
        assertTrue(r.text, r.text.contains("incompleta"))
        assertEquals("Mejor comprobada", CoverageText.badge(r))
        val all = ProviderRanking.recommend(listOf(ok), null, null)
        assertTrue(all.complete)
        assertEquals("Recomendada", CoverageText.badge(all))
    }

    @Test fun neverShowsZeroWhenNotKnown() {
        listOf(CoverageState.Unknown, CoverageState.Checking, CoverageState.Failed("x", 0), CoverageState.TimedOut(0), null).forEach { s ->
            val text = CoverageText.headline(s)
            assertFalse("$s: $text", Regex("(?<![\\d.])0 cap").containsMatchIn(text))
        }
        assertTrue(CoverageText.headline(counted(emptyList())).startsWith("0 capítulos (comprobado)"))
        assertTrue(CoverageText.headline(counted(listOf(ch("1", "Aviso")))).contains("solo 1 avisos"))
        assertEquals("21 capítulos de la historia · último 21", CoverageText.headline(counted(story(1..21))))
    }

    // ---- §19: comprobación antes de vincular ----

    @Test fun checkerCachesLimitsConcurrencyAndSeparatesErrorsAndTimeouts() = runBlocking {
        var now = 1_000L
        val running = AtomicInteger()
        var peak = 0
        val calls = HashMap<String, Int>()
        val checker = CoverageChecker(
            dao = null,
            fetch = { ref ->
                synchronized(calls) { calls[ref] = (calls[ref] ?: 0) + 1 }
                val r = running.incrementAndGet()
                synchronized(this) { peak = maxOf(peak, r) }
                try {
                    when {
                        ref == "slow" -> { delay(5_000); emptyList() }
                        ref == "broken" -> throw IOException("HTTP 500")
                        ref == "empty" -> emptyList()
                        else -> { delay(50); story(1..10) }
                    }
                } finally {
                    running.decrementAndGet()
                }
            },
            parallel = 2,
            timeoutMs = 300,
            now = { now },
        )
        val refs = listOf("a", "b", "c", "d", "slow", "broken", "empty")
        val states = refs.map { r -> async { r to checker.check(r) } }.awaitAll().toMap()
        assertTrue("no más de 2 a la vez (fueron $peak)", peak <= 2)
        assertEquals(10, (states["a"] as CoverageState.Counted).coverage.narrative)
        assertTrue(states["slow"] is CoverageState.TimedOut)
        assertTrue(states["broken"] is CoverageState.Failed)
        assertTrue("cero confirmado", (states["empty"] as CoverageState.Counted).isZero)
        // Lo comprobado hace poco no se vuelve a pedir; lo que falló, sí.
        checker.check("a")
        checker.check("broken")
        assertEquals(1, calls["a"])
        assertEquals(2, calls["broken"])
        // Pasado el tiempo, o si se pide, se vuelve a comprobar.
        now += 7 * 60 * 60 * 1000L
        checker.check("a")
        checker.check("b", force = true)
        assertEquals(2, calls["a"])
        assertEquals(2, calls["b"])
    }

    @Test fun storedCoverageRoundTrips() {
        val list = story(1..10) - story(4..5).toSet() + ch("10.5") + ch("11", "Aviso") + ch(null, "Especial")
        val state = CoverageState.Counted(Coverage.of(list), 123, 45)
        val back = ProviderCoverageEntity.of("ref", state)!!.toState() as CoverageState.Counted
        assertEquals(state.coverage, back.coverage)
        assertEquals(123, back.checkedAt)
        assertTrue(ProviderCoverageEntity.of("x", CoverageState.TimedOut(5))!!.toState() is CoverageState.TimedOut)
        assertEquals("HTTP 500", (ProviderCoverageEntity.of("x", CoverageState.Failed("HTTP 500", 5))!!.toState() as CoverageState.Failed).message)
        assertNull("lo que no se sabe no se guarda", ProviderCoverageEntity.of("x", CoverageState.Checking))
    }

    /**
     * Aceptación de §19: con 3 resultados de 3 extensiones, sin elegir ninguno, se ve cuál cubre más;
     * la mejor se destaca sin decir que lo tenga todo mientras falte alguna por comprobar.
     */
    @Test fun threeResultsShowWhichCoversMoreWithoutPickingAny() {
        fun hit(id: String, source: String) = SourceHit(Manga(id, "Latna Saga", null, "", null, null, "ko", emptyList(), emptyList(), sourceName = source), source, exact = true)
        val hits = listOf(hit("ext:1:a", "Fuente A"), hit("ext:2:b", "Fuente B"), hit("ext:3:c", "Fuente C"))
        val coverage = mapOf(
            "ext:1:a" to counted(story(1..80) + (81..85).map { ch("$it", "Aviso") }),
            "ext:2:b" to counted(story(1..120)),
            "ext:3:c" to CoverageState.Checking,
        )
        // Formato comprobado (manhwa) en las tres: son la misma obra confirmada (auditoría v1.0.62, P0).
        val facts = hits.associate { it.manga.id to com.mangamanhwa.app.data.works.CandidateFacts(com.mangamanhwa.app.data.WorkFormat.MANHWA) }
        val ranked = rankHits(hits, coverage, next = 101.0, activeRef = null, currentTitle = "Latna Saga", facts = facts)
        assertEquals(listOf("ext:2:b", "ext:1:a", "ext:3:c"), ranked.hits.map { it.manga.id })
        assertEquals("ext:2:b", ranked.recommendation.best)
        assertFalse(ranked.recommendation.complete)
        assertEquals("Mejor comprobada", CoverageText.badge(ranked.recommendation))
        assertEquals("Tiene tu siguiente capítulo (101)" to true, CoverageText.next(coverage["ext:2:b"], 101.0))
        assertEquals("No tiene tu siguiente capítulo (101)" to false, CoverageText.next(coverage["ext:1:a"], 101.0))
        assertEquals("Comprobando capítulos…", CoverageText.headline(coverage["ext:3:c"]))
        assertTrue(CoverageText.details(coverage["ext:1:a"])!!.contains("5 avisos fuera"))
        // Si la fuente activa cubre más que todas, no se recomienda cambiar.
        val active = "md-1" to counted(story(1..130))
        val withActive = rankHits(hits, coverage + active, next = null, activeRef = "md-1", currentTitle = "Latna Saga", facts = facts)
        assertEquals("md-1", withActive.recommendation.best)
    }
}

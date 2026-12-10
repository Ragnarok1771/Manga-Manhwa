package com.mangamanhwa.app.data

import com.mangamanhwa.app.data.works.CandidateFacts
import com.mangamanhwa.app.data.works.Coverage
import com.mangamanhwa.app.data.works.CoverageState
import com.mangamanhwa.app.data.works.Editions
import com.mangamanhwa.app.data.works.MatchLevel
import com.mangamanhwa.app.data.works.ProviderCandidate
import com.mangamanhwa.app.data.works.ProviderEligibility
import com.mangamanhwa.app.data.works.ProviderRanking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Auditoría v1.0.62, P0: identidad, formato y edición antes de comparar cobertura. */
class ProviderEligibilityTest {
    private fun story(range: IntRange) = range.map { Chapter("c$it", "s", "$it", null, null, "es", listOf("g"), 0, null) }
    private fun counted(n: Int) = CoverageState.Counted(Coverage.of(story(1..n)), System.currentTimeMillis())
    private fun judge(title: String, facts: CandidateFacts?, exact: Boolean = true, work: String = "El mejor de la academia", format: WorkFormat? = WorkFormat.MANHWA, mal: Int? = null) =
        ProviderEligibility.judge(title, exact, facts, work, format, mal)

    @Test fun incompatibleFormatIsExcludedWhateverTheTitle() {
        val e = judge("El mejor de la academia", CandidateFacts(WorkFormat.INCOMPATIBLE))
        assertEquals(MatchLevel.INCOMPATIBLE, e.level)
        assertFalse(e.usable)
        assertFalse(e.recommendable)
    }

    @Test fun novelInTitleIsExcludedEvenWithUnknownFormat() {
        for (t in listOf("El mejor de la academia (Novela)", "El mejor de la academia [Novel]", "Academy's Best - Light Novel", "El mejor de la academia - Novela", "Academia WN")) {
            assertEquals(t, MatchLevel.INCOMPATIBLE, judge(t, CandidateFacts(null), exact = false).level)
        }
        // «Novela gráfica» y «adaptación de la novela» no son la novela.
        assertFalse(Editions.isNovel("La novela gráfica del héroe"))
        assertFalse(Editions.isNovel("Adaptación de la novela X"))
        // Si la obra que se lee es la novela, otra novela no se descarta por eso.
        assertEquals(MatchLevel.UNCERTAIN, judge("X (Novela)", CandidateFacts(null), work = "X (Novela)", format = null).level)
    }

    @Test fun differentMalIdIsAnotherWork() {
        assertEquals(MatchLevel.INCOMPATIBLE, judge("El mejor de la academia", CandidateFacts(WorkFormat.MANHWA, malId = 2), mal = 1).level)
        assertEquals(MatchLevel.CONFIRMED, judge("Best of the Academy", CandidateFacts(null, malId = 1), exact = false, mal = 1).level)
    }

    @Test fun titleAloneIsNotProof() {
        assertEquals(MatchLevel.UNCERTAIN, judge("El mejor de la academia", CandidateFacts(null)).level)
        assertEquals("Comprobando el formato…", judge("El mejor de la academia", CandidateFacts(checking = true)).reason)
        assertEquals(MatchLevel.UNCERTAIN, judge("Otra cosa", CandidateFacts(WorkFormat.MANHWA), exact = false).level)
        assertEquals(MatchLevel.UNCERTAIN, judge("El mejor de la academia", CandidateFacts(WorkFormat.MANGA)).level)
        assertEquals(MatchLevel.UNCERTAIN, judge("El mejor de la academia [Full Color]", CandidateFacts(WorkFormat.MANHWA)).level)
        assertEquals(MatchLevel.CONFIRMED, judge("El mejor de la academia", CandidateFacts(WorkFormat.MANHWA)).level)
    }

    /**
     * Auditoría v1.0.74 §2: estar vinculada ya no confirma por sí solo (una novela vinculada por error se
     * recomendaba). Hace falta lo que dice la propia fuente (su formato) o el mismo número de MyAnimeList.
     */
    @Test fun linkedSourceNeedsItsOwnEvidence() {
        assertEquals(MatchLevel.UNCERTAIN, judge("El mejor de la academia", CandidateFacts(null, linked = true)).level)
        assertEquals(MatchLevel.CONFIRMED, judge("El mejor de la academia", CandidateFacts(WorkFormat.MANHWA, linked = true)).level)
        assertEquals(MatchLevel.INCOMPATIBLE, judge("El mejor de la academia", CandidateFacts(WorkFormat.INCOMPATIBLE, linked = true)).level)
    }

    /** El caso del teléfono: la novela de 211 capítulos frente al manhwa de 70. */
    @Test fun novelWith211ChaptersNeverWins() {
        val candidates = listOf(
            ProviderCandidate("novel", counted(211), level = MatchLevel.INCOMPATIBLE),
            ProviderCandidate("manhwa", counted(70), level = MatchLevel.CONFIRMED),
        )
        val r = ProviderRanking.recommend(candidates, next = 71.0, active = null)
        assertEquals("manhwa", r.best)
        assertTrue(r.confirmed)
        assertTrue(r.text, r.text.contains("1 descartada por formato u obra distinta"))
        // Solo la novela: no se recomienda nada.
        val alone = ProviderRanking.recommend(candidates.take(1), next = 71.0, active = null)
        assertNull(alone.best)
    }

    @Test fun uncertainIsShownButNotAsConfirmed() {
        val candidates = listOf(ProviderCandidate("dudosa", counted(120), level = MatchLevel.UNCERTAIN))
        val r = ProviderRanking.recommend(candidates, next = null, active = null)
        assertEquals("dudosa", r.best)
        assertFalse(r.confirmed)
        assertFalse(r.complete)
        assertEquals("Más capítulos · sin confirmar", com.mangamanhwa.app.ui.detail.CoverageText.badge(r))
        // Con una confirmada, la recomendada es la confirmada aunque cubra menos.
        val both = ProviderRanking.recommend(candidates + ProviderCandidate("ok", counted(60)), next = null, active = null)
        assertEquals("ok", both.best)
        assertTrue(both.confirmed)
    }

    /** §8: una equivalente confirmada con el título traducido (mismo MyAnimeList) compite y puede ganar. */
    @Test fun translatedTitleConfirmedByMalCanBeRecommended() {
        fun hit(id: String, title: String, exact: Boolean) = com.mangamanhwa.app.ui.detail.SourceHit(
            Manga(id, title, null, "", null, null, "ko", emptyList(), emptyList(), sourceName = id), id, exact = exact,
        )
        val hits = listOf(hit("ext:1:a", "Superhuman Battlefield", true), hit("ext:2:b", "Campo de Batalla Superhumano", false))
        val coverage = mapOf("ext:1:a" to counted(40), "ext:2:b" to counted(90))
        val facts = mapOf(
            "ext:1:a" to CandidateFacts(WorkFormat.MANHWA, malId = 9),
            "ext:2:b" to CandidateFacts(null, malId = 9),
        )
        val ranked = com.mangamanhwa.app.ui.detail.rankHits(hits, coverage, next = 41.0, activeRef = null, currentTitle = "Superhuman Battlefield", facts = facts, workMalId = 9)
        assertEquals(MatchLevel.CONFIRMED, ranked.eligibility["ext:2:b"]?.level)
        assertEquals("ext:2:b", ranked.recommendation.best)
        assertEquals(listOf("ext:2:b", "ext:1:a"), ranked.hits.map { it.manga.id })
    }
}

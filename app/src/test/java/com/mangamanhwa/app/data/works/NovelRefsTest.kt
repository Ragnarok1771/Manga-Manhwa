package com.mangamanhwa.app.data.works

import com.mangamanhwa.app.data.Chapter
import com.mangamanhwa.app.data.FormatClassifier
import com.mangamanhwa.app.data.FormatStore
import com.mangamanhwa.app.data.Manga
import com.mangamanhwa.app.data.WorkFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Auditoría v1.0.74 §2 (P0): «Yo maté al jugador de la academia» tenía vinculada una fuente con 211
 * capítulos de la novela (el 142, texto) y se recomendaba. Las seis situaciones que pide la auditoría.
 */
class NovelRefsTest {
    private val work = "Yo maté al jugador de la academia"

    private fun ch(n: String, title: String? = null, id: String = "c-$n-$title") = Chapter(id, "src", n, null, title, "es", listOf("g"), 0, null)

    private fun judge(f: CandidateFacts, reference: Double? = 140.0, workMalId: Int? = null, title: String = work) =
        ProviderEligibility.judge(title, true, f, work, WorkFormat.MANHWA, workMalId, reference)

    private fun candidate(ref: String, last: Double, level: MatchLevel) =
        ProviderCandidate(ref, CoverageState.Counted(Coverage(last.toInt(), 1.0, last, emptyList(), 0, 0, 0, 0, setOf("es"), (1..last.toInt()).map { it.toDouble() }.toSet()), 0), level = level)

    /** 1. Novela ya vinculada por error: estar vinculada ya no la confirma ni la recomienda. */
    @Test fun novelLinkedByMistakeIsNoLongerConfirmed() {
        // Sin nada que diga qué es (la fuente no da su formato) y con 211 frente a los 140 de la activa.
        val linked = CandidateFacts(linked = true, ownTitle = work, storyChapters = 211, storyLast = 211.0)
        val verdict = judge(linked)
        assertEquals(MatchLevel.UNCERTAIN, verdict.level)
        assertTrue(verdict.reason, verdict.reason.contains("muchos más capítulos"))
        // Si su propia ficha dice «Novela», es incompatible y se ofrece separarla.
        assertEquals(MatchLevel.INCOMPATIBLE, judge(linked.copy(format = FormatClassifier.classify(null, listOf("Novela", "Fantasía")))).level)
        // Y nunca sale recomendada aunque tenga más capítulos.
        val rec = ProviderRanking.recommend(
            listOf(candidate("novel", 211.0, verdict.level), candidate("active", 140.0, MatchLevel.CONFIRMED)),
            next = 141.0, active = "active",
        )
        assertEquals("active", rec.best)
        // Sin datos propios (ni título ni formato) y sin capítulos contados: pendiente, no compatible.
        assertEquals(MatchLevel.UNCERTAIN, judge(CandidateFacts(linked = true)).level)
        // La fuente que se está leyendo sí cuenta como de la obra si nada dice lo contrario.
        assertEquals(MatchLevel.CONFIRMED, judge(CandidateFacts(linked = true, active = true, storyLast = 140.0)).level)
    }

    /** 2. Título sin «novela»: deciden sus etiquetas, sus capítulos de texto o MyAnimeList. */
    @Test fun novelWithoutTheWordInItsTitle() {
        val plain = CandidateFacts(ownTitle = work, linked = true)
        assertEquals(MatchLevel.INCOMPATIBLE, judge(plain.copy(format = FormatClassifier.classify(null, listOf("Web Novel")))).level)
        assertEquals(MatchLevel.INCOMPATIBLE, judge(plain.copy(malType = "light_novel")).level)
        assertEquals(MatchLevel.INCOMPATIBLE, judge(plain.copy(textChapters = 200, storyChapters = 0)).level)
        // Capítulos marcados como novela en su título no cuentan como capítulos del cómic.
        listOf("[Novela] Capítulo 142", "Capítulo 142 (LN)", "Novela: capítulo 3", "Light Novel 12", "Cap. 7 (Web Novel)").forEach { t ->
            assertEquals(t, ChapterKind.TEXT, ChapterClassifier.classifyOne(ch("142", t)).kind)
        }
        // Un capítulo que solo habla de una novela sigue siendo un capítulo.
        listOf("La novela del rey", "Novelas y espadas", "El escritor de novelas ligeras").forEach { t ->
            assertEquals(t, ChapterKind.NARRATIVE, ChapterClassifier.classifyOne(ch("5", t)).kind)
        }
        assertEquals(WorkFormat.INCOMPATIBLE, WorkFormat.fromMalType("novel"))
        assertEquals(WorkFormat.MANHWA, WorkFormat.fromMalType("manhwa"))
        assertNull(WorkFormat.fromMalType("raro"))
    }

    /** 3. Una referencia que heredaba el formato de la obra ya no lo usa como prueba. */
    @Test fun inheritedFormatIsNotEvidence() {
        val saved = mapOf("work" to (WorkFormat.MANHWA to true), "ext:1:novela" to (WorkFormat.MANHWA to true))
        val manual = mapOf("work" to WorkFormat.MANHWA, "ext:1:novela" to WorkFormat.MANHWA)
        // Lo que se ve de la obra sigue siendo manhwa…
        assertEquals(WorkFormat.MANHWA, FormatStore.resolve("ext:1:novela", null, manual, saved))
        // …pero la fuente, por sí misma, no dice nada: la corrección se hizo en la obra entera.
        assertNull(FormatStore.own("ext:1:novela", null, manual, saved))
        assertEquals(MatchLevel.UNCERTAIN, judge(CandidateFacts(format = FormatStore.own("ext:1:novela", null, manual, saved), linked = true)).level)
        // Lo que dice ella misma sí cuenta, y marcarla como incompatible también.
        assertEquals(WorkFormat.MANHWA, FormatStore.own("ext:1:novela", WorkFormat.MANHWA, manual, saved))
        assertEquals(WorkFormat.INCOMPATIBLE, FormatStore.own("ext:1:novela", null, mapOf("ext:1:novela" to WorkFormat.INCOMPATIBLE), saved))
        // Una corrección hecha en una fuente suelta (sin obra) es suya.
        assertEquals(WorkFormat.MANGA, FormatStore.own("ext:2:x", null, mapOf("ext:2:x" to WorkFormat.MANGA), emptyMap()))
        // Con etiquetas propias de manhwa y vinculada: confirmada.
        assertEquals(MatchLevel.CONFIRMED, judge(CandidateFacts(format = WorkFormat.MANHWA, linked = true, storyLast = 140.0)).level)
    }

    /** 4. Catálogo mixto: los capítulos de texto no cuentan y la fuente queda pendiente de confirmar. */
    @Test fun mixedCatalog() {
        val chapters = (1..140).map { ch("$it") } + (1..71).map { ch("$it", "[Novela] Capítulo $it", id = "n-$it") }
        val coverage = Coverage.of(chapters)
        assertEquals(140, coverage.narrative)
        assertEquals(71, coverage.textChapters)
        assertEquals(140.0, coverage.last!!, 0.0)
        // Se guarda y se lee igual.
        val stored = ProviderCoverageEntity.of("ref", CoverageState.Counted(coverage, 1))!!.toState() as CoverageState.Counted
        assertEquals(71, stored.coverage.textChapters)
        val facts = ProviderEligibility.withCoverage(CandidateFacts(format = WorkFormat.MANHWA, linked = true), stored)
        val verdict = judge(facts)
        assertEquals(MatchLevel.UNCERTAIN, verdict.level)
        assertTrue(verdict.reason, verdict.reason.startsWith("Catálogo mixto"))
        // Solo texto: incompatible.
        val onlyText = ProviderEligibility.withCoverage(CandidateFacts(linked = true), CoverageState.Counted(Coverage.of(chapters.drop(140)), 1))
        assertEquals(MatchLevel.INCOMPATIBLE, judge(onlyText).level)
        // El usuario puede decir que sí es (o que no).
        assertEquals(MatchLevel.CONFIRMED, judge(facts.copy(userVerdict = MatchLevel.CONFIRMED)).level)
        assertEquals(MatchLevel.INCOMPATIBLE, judge(CandidateFacts(format = WorkFormat.MANHWA, userVerdict = MatchLevel.INCOMPATIBLE)).level)
    }

    /** 5. Novela con más capítulos: muchos más que la activa la deja pendiente aunque diga «manhwa». */
    @Test fun novelWithMoreChapters() {
        val mislabeled = CandidateFacts(format = WorkFormat.MANHWA, linked = true, storyChapters = 211, storyLast = 211.0)
        assertEquals(MatchLevel.UNCERTAIN, judge(mislabeled).level)
        // Algo más que la activa (va por delante) sigue confirmada.
        assertEquals(MatchLevel.CONFIRMED, judge(mislabeled.copy(storyChapters = 160, storyLast = 160.0)).level)
        assertFalse(ProviderEligibility.tooMany(180.0, 140.0))
        assertTrue(ProviderEligibility.tooMany(181.0, 140.0))
        // Con su propio número de MyAnimeList igual al de la obra, la diferencia no la descarta.
        assertEquals(MatchLevel.CONFIRMED, judge(mislabeled.copy(malId = 7), workMalId = 7).level)
        // Con el de otra obra, incompatible.
        assertEquals(MatchLevel.INCOMPATIBLE, judge(mislabeled.copy(malId = 8), workMalId = 7).level)
    }

    /** 6. Dos adaptaciones distintas con el mismo título: ni se confirman ni se agrupan. */
    @Test fun twoAdaptationsWithTheSameTitle() {
        assertEquals(MatchLevel.UNCERTAIN, judge(CandidateFacts(format = WorkFormat.MANGA, linked = true)).level)
        fun m(id: String) = Manga(id, "Solo Leveling", null, "", null, null, null, emptyList(), emptyList())
        val formats = mapOf("ext:1:a" to WorkFormat.MANGA, "ext:2:b" to WorkFormat.MANHWA, "ext:3:n" to WorkFormat.INCOMPATIBLE)
        val grouper = WorkGrouper(identityOf = { if (it == "ext:3:n" || it == "ext:2:b") "w1" else null }, formatOf = { formats[it] })
        assertEquals(WorkGrouper.Match.DIFFERENT, grouper.compare(m("ext:1:a"), m("ext:2:b")))
        // La novela vinculada a la misma obra por error tampoco se agrupa con el cómic.
        assertEquals(WorkGrouper.Match.DIFFERENT, grouper.compare(m("ext:3:n"), m("ext:2:b")))
    }
}

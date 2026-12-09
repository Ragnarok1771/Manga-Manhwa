package com.mangamanhwa.app.data

import com.mangamanhwa.app.data.works.ChapterClassifier
import com.mangamanhwa.app.data.works.ChapterKind
import com.mangamanhwa.app.data.works.ChapterKindOverrides
import com.mangamanhwa.app.data.works.Coverage
import com.mangamanhwa.app.data.works.CoverageState
import com.mangamanhwa.app.data.works.ProviderCandidate
import com.mangamanhwa.app.data.works.ProviderCoverageEntity
import com.mangamanhwa.app.data.works.ProviderRanking
import com.mangamanhwa.app.ui.detail.CoverageText
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Auditoría v1.0.62 §7: partes, volúmenes, idiomas y correcciones a mano en la cobertura. */
class CoverageV062Test {
    private fun ch(n: String?, title: String? = null, lang: String = "es", volume: String? = null, src: String = "a") =
        Chapter("$src-$n-$title-$lang-$volume", src, n, volume, title, lang, emptyList(), 0, null)

    @After fun clear() {
        ChapterKindOverrides.map.value.keys.toList().forEach { ChapterKindOverrides.set(it, null) }
    }

    /** Lo que se vio en el móvil (v1.0.62): 140.1, 140.2, 141.1, 141.2. Son partes del 140 y del 141. */
    @Test fun decimalPartsCountOnceAsTheirChapter() {
        val list = (1..139).map { ch("$it") } + ch("140.1") + ch("140.2") + ch("141.1") + ch("141.2")
        val c = Coverage.of(list)
        assertEquals(141, c.narrative)
        assertEquals(141.0, c.last)
        assertTrue(c.gaps.isEmpty())
        assertTrue(c.incompleteSplits.isEmpty())
        // Se sigue sabiendo si tiene el 140.1 (el número que da la fuente) y el 141 entero.
        assertTrue(c.has(140.1))
        assertTrue(c.hasComplete(141.0))
        // La evidencia anterior se mantiene: un «140.1: Aviso» no es un capítulo.
        val old = (1..140).map { ch("$it") } + ch("140.1", "Aviso") + ch("141", "Reseña")
        assertEquals(140, Coverage.of(old).narrative)
    }

    @Test fun knownMissingPartMeansIncomplete() {
        // Con el patrón de partes visto, un 141.1 sin el 141.2 está incompleto.
        val decimals = (1..139).map { ch("$it") } + ch("140.1") + ch("140.2") + ch("141.1")
        val c = Coverage.of(decimals)
        assertEquals(setOf(141), c.incompleteSplits)
        assertTrue(c.has(141.1))
        assertFalse(c.hasComplete(141.0))
        assertEquals("Solo tiene parte de tu siguiente capítulo (141)" to false, CoverageText.next(CoverageState.Counted(c, 0), 141.0))
        assertTrue(CoverageText.details(CoverageState.Counted(c, 0), 0)!!.contains("1 capítulo partido incompleto (141)"))
        // «(1/2)» sin el «(2/2)», y «Parte 1» y «Parte 3» sin la 2.
        assertEquals(setOf(12), Coverage.of((1..11).map { ch("$it") } + ch("12", "El duelo (1/2)")).incompleteSplits)
        assertEquals(setOf(12), Coverage.of((1..11).map { ch("$it") } + ch("12", "Parte 1") + ch("12", "Parte 3")).incompleteSplits)
        assertTrue(Coverage.of((1..11).map { ch("$it") } + ch("12", "(1/2)") + ch("12", "(2/2)")).incompleteSplits.isEmpty())
        // Un 10.5 suelto (sin patrón de partes) sigue siendo un capítulo intermedio, no una parte.
        val half = Coverage.of((1..12).map { ch("$it") } + ch("10.5"))
        assertEquals(13, half.narrative)
        assertTrue(half.incompleteSplits.isEmpty())
    }

    @Test fun completeSourceWinsOverOneMissingAPart() {
        fun counted(list: List<Chapter>) = CoverageState.Counted(Coverage.of(list), 0)
        val whole = counted((1..141).map { ch("$it", src = "b") })
        val partial = counted((1..139).map { ch("$it") } + ch("140.1") + ch("140.2") + ch("141.1"))
        val r = ProviderRanking.recommend(listOf(ProviderCandidate("partial", partial), ProviderCandidate("whole", whole)), next = 141.0, active = "partial")
        assertEquals("whole", r.best)
    }

    @Test fun restartedNumberingIsCountedPerVolume() {
        val list = (1..10).map { ch("$it", volume = "1") } + (1..8).map { ch("$it", volume = "2") }
        val c = Coverage.of(list)
        assertTrue(c.restartedNumbering)
        assertEquals(18, c.narrative)
        assertTrue(c.gaps.isEmpty())
        // Volúmenes con numeración continua: no es reinicio.
        val continuous = Coverage.of((1..10).map { ch("$it", volume = "1") } + (11..18).map { ch("$it", volume = "2") })
        assertFalse(continuous.restartedNumbering)
        assertEquals(18, continuous.narrative)
    }

    @Test fun unreadableLanguagesDoNotCount() {
        val list = (1..50).map { ch("$it") } + (51..90).map { ch("$it", lang = "en") } + (51..55).map { ch("$it", lang = "es-la") }
        val c = Coverage.of(list)
        assertEquals(55, c.narrative)
        assertEquals(55.0, c.last)
        assertEquals(40, c.ineligible)
        assertTrue(CoverageText.details(CoverageState.Counted(c, 0), 0)!!.contains("40 en otros idiomas (no cuentan)"))
    }

    @Test fun newFieldsSurviveTheCacheWithoutMigration() {
        val c = Coverage.of((1..139).map { ch("$it") } + ch("140.1") + ch("140.2") + ch("141.1") + (1..3).map { ch("${200 + it}", lang = "en") })
        val back = (ProviderCoverageEntity.of("ref", CoverageState.Counted(c, 5))!!.toState() as CoverageState.Counted).coverage
        assertEquals(c.incompleteSplits, back.incompleteSplits)
        assertEquals(c.ineligible, back.ineligible)
        assertEquals(c.narrative, back.narrative)
        // Una fila de antes (sin esos datos) se sigue leyendo.
        val old = ProviderCoverageEntity("ref", ProviderCoverageEntity.COUNTED, narrative = 3, numbers = "1,2,3", checkedAt = 1).toState() as CoverageState.Counted
        assertTrue(old.coverage.incompleteSplits.isEmpty())
    }

    @Test fun manualCorrectionWinsOverTheRules() {
        val notice = ch("141", "Reseña")
        assertEquals(ChapterKind.REVIEW, ChapterClassifier.classifyOne(notice).kind)
        ChapterKindOverrides.set(notice.id, ChapterKind.NARRATIVE)
        assertEquals(ChapterKind.NARRATIVE, ChapterClassifier.classifyOne(notice).kind)
        assertEquals("Corregido a mano", ChapterClassifier.classifyOne(notice).reason)
        assertEquals(ChapterKind.REVIEW, ChapterClassifier.byRules(notice).kind)
        assertEquals(141, Coverage.of((1..140).map { ch("$it") } + notice).narrative)
        ChapterKindOverrides.set(notice.id, null)
        assertEquals(140, Coverage.of((1..140).map { ch("$it") } + notice).narrative)
    }
}

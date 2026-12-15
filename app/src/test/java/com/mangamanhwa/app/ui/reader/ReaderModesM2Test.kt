package com.mangamanhwa.app.ui.reader

import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.ContentScale
import com.mangamanhwa.app.data.AutoMode
import com.mangamanhwa.app.data.DoublePage
import com.mangamanhwa.app.data.PageFit
import com.mangamanhwa.app.data.ReaderMode
import com.mangamanhwa.app.data.ReaderOption
import com.mangamanhwa.app.data.ReaderOrientation
import com.mangamanhwa.app.data.ReaderPrefLayers
import com.mangamanhwa.app.data.ReaderPrefs
import com.mangamanhwa.app.data.ReaderScope
import com.mangamanhwa.app.data.SystemBars
import com.mangamanhwa.app.data.WorkFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** M2 §7-§11, §15-§17, §22: modos, doble página, preferencias por niveles y textos del final. */
class ReaderModesM2Test {

    // --- Doble página (§8) ---

    @Test fun coverGoesAloneAndTheRestInPairs() {
        assertEquals(listOf(listOf(0), listOf(1, 2), listOf(3, 4), listOf(5, 6)), Spreads.of(7))
    }

    @Test fun oddCountLeavesTheLastPageAlone() {
        assertEquals(listOf(listOf(0), listOf(1, 2), listOf(3, 4), listOf(5)), Spreads.of(6))
        assertEquals(listOf(listOf(0)), Spreads.of(1))
        assertEquals(emptyList<List<Int>>(), Spreads.of(0))
    }

    @Test fun panoramaGoesAloneAndItsPartnerToo() {
        // La 2 es panorámica: va sola, y la 1 (que iba con ella) también; después se sigue de dos en dos.
        assertEquals(listOf(listOf(0), listOf(1), listOf(2), listOf(3, 4), listOf(5)), Spreads.of(6, setOf(2)))
        assertEquals(listOf(listOf(0), listOf(1, 2), listOf(3), listOf(4, 5)), Spreads.of(6, setOf(3)))
        // Varias panorámicas seguidas, la última página panorámica y una portada panorámica.
        assertEquals(listOf(listOf(0), listOf(1), listOf(2), listOf(3), listOf(4)), Spreads.of(5, setOf(2, 3, 4)))
        assertEquals(listOf(listOf(0), listOf(1, 2)), Spreads.of(3, setOf(0)))
    }

    @Test fun withoutLoneCoverEverythingIsPaired() {
        assertEquals(listOf(listOf(0, 1), listOf(2, 3), listOf(4)), Spreads.of(5, coverAlone = false))
    }

    @Test fun everyPageIsInExactlyOneSpreadInOrder() {
        for (count in 1..40) for (w in listOf(emptySet(), setOf(1), setOf(5, 6), (0 until count step 3).toSet())) {
            val flat = Spreads.of(count, w).flatten()
            assertEquals("count=$count wide=$w", (0 until count).toList(), flat)
            assertTrue(Spreads.of(count, w).all { it.size in 1..2 && (it.size == 1 || it.none { p -> p in w }) })
        }
    }

    @Test fun directionOnlyChangesHowAPairIsDrawn() {
        assertEquals(listOf(4, 3), Spreads.leftToRight(listOf(3, 4), rightToLeft = true))
        assertEquals(listOf(3, 4), Spreads.leftToRight(listOf(3, 4), rightToLeft = false))
        val spreads = Spreads.of(7)
        assertEquals(2, Spreads.indexOf(spreads, 3))
        assertEquals(2, Spreads.indexOf(spreads, 4))
        assertEquals(4, Spreads.shownPage(spreads, 2))
        // Una página que no existe (el capítulo cambió de tamaño): el último par, no un fallo.
        assertEquals(spreads.lastIndex, Spreads.indexOf(spreads, 99))
    }

    @Test fun doublePageOnlyWhenAsked() {
        assertFalse(DoublePage.OFF.active(true))
        assertTrue(DoublePage.LANDSCAPE.active(true))
        assertFalse(DoublePage.LANDSCAPE.active(false))
        assertTrue(DoublePage.ALWAYS.active(false))
    }

    @Test fun readingPairByPairIsNaturalReading() {
        // 12 páginas: de par en par se avanza dos páginas cada vez; llegar al final así es leer.
        val tracker = ChapterReadTracker(12)
        val spreads = Spreads.of(12)
        var arrival: ChapterReadTracker.Arrival? = null
        spreads.forEachIndexed { i, s ->
            val r = tracker.onView(s.last(), endVisible = i == spreads.lastIndex, userDriven = true, firstVisible = s.first())
            if (r != null) arrival = r
        }
        assertEquals(ChapterReadTracker.Arrival.NATURAL, arrival)
    }

    @Test fun skippingPairsIsStillAJump() {
        val tracker = ChapterReadTracker(40)
        tracker.onView(2, endVisible = false, userDriven = true, firstVisible = 1)
        // De las páginas 2-3 a la 39 de golpe: no es leer.
        assertEquals(ChapterReadTracker.Arrival.JUMP, tracker.onView(39, endVisible = true, userDriven = true, firstVisible = 39))
    }

    // --- Modo automático (§7) ---

    @Test fun autoUsesTheCheckedFormatNotOnlyTheLanguage() {
        // El caso de Mieruko-chan: obra de una extensión, sin idioma original, pero con su formato
        // comprobado (manga): antes iba al scroll vertical; ahora, páginas de derecha a izquierda.
        val d = AutoMode.decide(WorkFormat.MANGA, emptyList(), null)
        assertEquals(ReaderMode.PAGED_RTL, d.mode)
        assertTrue(d.reliable)
        assertEquals(ReaderMode.VERTICAL, AutoMode.decide(WorkFormat.MANHWA, emptyList(), null).mode)
        assertEquals(ReaderMode.VERTICAL, AutoMode.decide(WorkFormat.MANHUA, emptyList(), null).mode)
    }

    @Test fun autoPrefersTheShapeOfThePagesFromTheSource() {
        // Un manga publicado como tira vertical (webtoon) se lee en vertical.
        assertEquals(ReaderMode.VERTICAL, AutoMode.decide(WorkFormat.MANGA, listOf("Acción", "Webtoon"), "ja").mode)
        assertEquals(ReaderMode.VERTICAL, AutoMode.decide(null, listOf("Long Strip"), null).mode)
    }

    @Test fun autoFallsBackToLanguageAndThenToVertical() {
        assertEquals(ReaderMode.PAGED_RTL, AutoMode.decide(null, emptyList(), "ja").mode)
        assertEquals(ReaderMode.VERTICAL, AutoMode.decide(null, emptyList(), "ko").mode)
        val unknown = AutoMode.decide(null, listOf("Comedia"), null)
        assertEquals(ReaderMode.VERTICAL, unknown.mode)
        assertFalse(unknown.reliable)
        assertTrue(unknown.reason.contains("no hay datos fiables"))
    }

    // --- Preferencias por niveles (§22) ---

    @Test fun mostSpecificLevelWins() {
        val general = mapOf(ReaderOption.MODE to "VERTICAL", ReaderOption.FIT to "WIDTH", ReaderOption.BRIGHTNESS to "0.40")
        val work = mapOf(ReaderOption.MODE to "PAGED_RTL", ReaderOption.BRIGHTNESS to "0.90")
        val session = mapOf(ReaderOption.FIT to "HEIGHT")
        val p = ReaderPrefs.resolve(general, work, session)
        assertEquals(ReaderMode.PAGED_RTL, p.mode)
        assertEquals(PageFit.HEIGHT, p.fit)
        // El brillo es del móvil, no de una obra: lo de la obra no cuenta.
        assertEquals(0.40f, p.brightness!!, 0.001f)
    }

    @Test fun defaultsAreTheBehaviourBeforeM2() {
        val p = ReaderPrefs.resolve(emptyMap())
        assertEquals(ReaderPrefs(), p)
        assertEquals(ReaderMode.AUTO, p.mode)
        assertEquals(DoublePage.OFF, p.doublePage)
        assertEquals(ReaderOrientation.AUTO, p.orientation)
        assertEquals(PageFit.SCREEN, p.fit)
        assertNull(p.brightness)
        assertEquals(SystemBars.WITH_MENU, p.systemBars)
    }

    @Test fun badOrUnknownValuesFallBackSafely() {
        val p = ReaderPrefs.resolve(
            mapOf(
                ReaderOption.MODE to "NO_EXISTE",
                ReaderOption.DOUBLE_PAGE to "",
                ReaderOption.BRIGHTNESS to "7",
                ReaderOption.ORIENTATION to "SIDEWAYS",
            ),
        )
        assertEquals(ReaderPrefs(), p)
        assertNull(ReaderPrefs.brightnessOf("0.01"))
        assertNull(ReaderPrefs.brightnessOf(ReaderPrefs.SYSTEM_BRIGHTNESS))
        assertEquals(0.05f, ReaderPrefs.brightnessOf("0.05")!!, 0.0001f)
    }

    @Test fun systemBrightnessInASessionOverridesAGeneralBrightness() {
        val layers = ReaderPrefLayers(
            general = mapOf(ReaderOption.BRIGHTNESS to "0.30"),
            session = mapOf(ReaderOption.BRIGHTNESS to ReaderPrefs.SYSTEM_BRIGHTNESS),
        )
        assertNull(layers.effective.brightness)
        assertEquals(ReaderScope.SESSION, layers.scopeOf(ReaderOption.BRIGHTNESS))
    }

    @Test fun scopeSaysWhereEachValueComesFrom() {
        val layers = ReaderPrefLayers(
            general = mapOf(ReaderOption.FIT to "WIDTH", ReaderOption.SYSTEM_BARS to "HIDDEN"),
            work = mapOf(ReaderOption.MODE to "PAGED_LTR", ReaderOption.SYSTEM_BARS to "WITH_MENU"),
        )
        assertEquals(ReaderScope.WORK, layers.scopeOf(ReaderOption.MODE))
        assertEquals(ReaderScope.GENERAL, layers.scopeOf(ReaderOption.FIT))
        // Las barras del sistema no son de una obra: manda la general.
        assertEquals(ReaderScope.GENERAL, layers.scopeOf(ReaderOption.SYSTEM_BARS))
        assertEquals(SystemBars.HIDDEN, layers.effective.systemBars)
        assertNull(layers.scopeOf(ReaderOption.ORIENTATION))
    }

    @Test fun brightnessIsStoredWithADotWhateverTheLanguage() {
        val before = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("es-ES"))
            assertEquals("0.55", brightnessText(0.55f))
            assertEquals("0.05", brightnessText(0f))
            assertEquals("1.00", brightnessText(3f))
        } finally {
            java.util.Locale.setDefault(before)
        }
    }

    // --- Ajuste de la página (§16) ---

    @Test fun fitsNeverDistortThePage() {
        assertEquals(ContentScale.Fit, PageFits.scale(PageFit.SCREEN))
        assertEquals(ContentScale.FillWidth, PageFits.scale(PageFit.WIDTH))
        assertEquals(ContentScale.FillHeight, PageFits.scale(PageFit.HEIGHT))
        assertEquals(ContentScale.None, PageFits.scale(PageFit.ORIGINAL))
        assertEquals(Alignment.TopCenter, PageFits.alignment(PageFit.WIDTH))
        // Ninguno estira la imagen por un solo eje.
        assertTrue(PageFit.entries.none { PageFits.scale(it) == ContentScale.FillBounds })
    }

    // --- Final del capítulo (§10-§11) ---

    @Test fun endTextsDistinguishUpToDateFromFinished() {
        assertEquals("Estás al día: no hay más capítulos en esta fuente por ahora.", ChapterEnd.noNext("ongoing"))
        assertEquals("Estás al día: no hay más capítulos en esta fuente por ahora.", ChapterEnd.noNext(null))
        assertTrue(ChapterEnd.noNext("completed").startsWith("La obra está finalizada"))
        assertTrue(ChapterEnd.finished(" Finalizado "))
        assertFalse(ChapterEnd.finished("hiatus"))
    }

    @Test fun readStatusNeverClaimsReadWithoutReason() {
        assertEquals("Leído", ChapterEnd.readStatus(true, null))
        assertEquals("Aún no consta como leído.", ChapterEnd.readStatus(false, null))
        assertEquals("1 página no cargó. Aún no consta como leído.", ChapterEnd.readStatus(false, "1 página no cargó."))
    }
}

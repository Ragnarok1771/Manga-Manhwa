package com.mangamanhwa.app.data

import com.mangamanhwa.app.ui.reader.PageInfo
import com.mangamanhwa.app.ui.reader.PageLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Correcciones de cierre de la etapa B: lector vertical (alto reservado, tiras altas y diagnóstico). */
class StageBReaderTest {
    @Test fun tallStripsAreCutIntoSlicesThatFitATexture() {
        assertEquals(listOf(0 to 1600), PageLayout.slices(1600))
        assertEquals(listOf(0 to 4096), PageLayout.slices(4096))
        val cuts = PageLayout.slices(10_000)
        assertEquals(3, cuts.size)
        assertTrue(cuts.all { it.second in 1..PageLayout.MAX_SLICE })
        // Sin huecos ni solapes: cubren la imagen entera.
        assertEquals(10_000, cuts.sumOf { it.second })
        cuts.zipWithNext().forEach { (a, b) -> assertEquals(a.first + a.second, b.first) }
        assertEquals(PageLayout.MAX_HEIGHT, PageLayout.slices(PageLayout.MAX_HEIGHT).sumOf { it.second })
    }

    @Test fun aReleasedPageKeepsItsHeight() {
        // Antes: 520 dp mientras cargaba y luego su alto real (el scroll saltaba al volver hacia arriba).
        val strip = PageInfo(loadedWidth = 720, loadedHeight = 10_000)
        assertEquals(0.072f, PageLayout.ratioFor(strip), 0.0001f)
        assertEquals(PageLayout.DEFAULT_RATIO, PageLayout.ratioFor(null))
        assertEquals(PageLayout.DEFAULT_RATIO, PageLayout.ratioFor(PageInfo(0, 0)), 0f)
    }

    @Test fun diagnosisSaysWhoLimitsTheQuality() {
        val lowSource = PageLayout.diagnosis("Fuente", "Cap. 1", 0, 20, PageInfo(400, 600, 400, 600), "img.fuente.test", 1080)
        assertTrue("poca resolución" in lowSource)
        assertTrue("Página: 1 de 20" in lowSource)
        val reduced = PageLayout.diagnosis("Fuente", null, 0, 1, PageInfo(500, 16_384, 1080, 35_000, slices = 4), null, 1080)
        assertTrue("redujo" in reduced)
        assertTrue("4 trozos" in reduced)
        val fine = PageLayout.diagnosis("Fuente", null, 0, 1, PageInfo(1080, 1600, 1440, 2133), null, 1080)
        assertTrue("mejor calidad" in fine)
        assertTrue("aún no" in PageLayout.diagnosis(null, null, 3, 5, null, null, 1080))
    }
}

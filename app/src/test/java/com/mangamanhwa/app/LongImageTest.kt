package com.mangamanhwa.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.mangamanhwa.app.ui.reader.LongImage
import com.mangamanhwa.app.ui.reader.PageInfo
import com.mangamanhwa.app.ui.reader.PageLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs

/**
 * Tiras de más de 16 384 px de alto: se decodifican por partes (BitmapRegionDecoder) en los trozos del
 * lector, sin ampliarlas, sin reducirlas si caben en el límite de memoria de siempre, y reduciéndolas lo
 * justo (y diciéndolo en el diagnóstico) si no.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class LongImageTest {
    @Test fun onlyVeryTallStripsAreDecodedByParts() {
        assertFalse(LongImage.needed(720, 10_000, 1080))
        assertFalse(LongImage.needed(720, 16_384, 1080))
        assertTrue(LongImage.needed(720, 30_000, 1080))
        // Más ancha que la pantalla: cuenta el alto ya ajustado al ancho (2000×30 000 en 1080 → 16 200).
        assertFalse(LongImage.needed(2000, 30_000, 1080))
        assertTrue(LongImage.needed(2000, 40_000, 1080))
        assertFalse(LongImage.needed(0, 0, 1080))
    }

    @Test fun aTallStripKeepsItsWidthInsideTheSameMemoryLimit() {
        // Antes: 720×24 000 se reducía a 16 384 de alto → 491 px de ancho. Ahora, 720 px (sin reducir).
        val plan = LongImage.plan(720, 24_000, 1080)
        assertEquals(720, plan.outWidth)
        assertEquals(24_000, plan.outHeight)
        assertEquals(1, plan.sample)
        assertFalse(plan.reducedForMemory)
        assertTrue(plan.outWidth.toLong() * plan.outHeight <= LongImage.budget(1080))
        assertTrue(plan.strips.all { it.second <= PageLayout.MAX_SLICE })
        assertEquals(24_000, plan.strips.sumOf { it.second })
    }

    @Test fun neverUpscalesAndReducesOnlyWhatIsNeeded() {
        // 720×30 000 pasa un poco del límite (ancho de pantalla × 16 384 px): se reduce lo justo, a ~652 px
        // de ancho (antes, 393).
        val tall = LongImage.plan(720, 30_000, 1080)
        assertTrue(tall.reducedForMemory)
        assertTrue("ancho ${tall.outWidth}", tall.outWidth in 640..720)
        // Más ancha que la pantalla: nunca más ancha que la pantalla, leída por muestreo para gastar menos.
        val wide = LongImage.plan(2160, 40_000, 1080)
        assertTrue(wide.outWidth <= 1080)
        assertTrue("ancho ${wide.outWidth}", wide.outWidth > 884) // antes: 16 384 de alto → 884 px
        assertEquals(2, wide.sample)
        // Una imagen estrecha nunca se amplía.
        assertEquals(300, LongImage.plan(300, 20_000, 1080).outWidth)
        // Enorme (720×80 000): se reduce lo justo.
        val huge = LongImage.plan(720, 80_000, 1080)
        assertTrue(huge.reducedForMemory)
        assertTrue(huge.outWidth < 720)
        assertTrue(huge.outWidth.toLong() * huge.outHeight <= LongImage.budget(1080) * 101 / 100)
        // Aun así, mucho más nítida que antes (16 384 de alto → 147 px de ancho).
        assertTrue("ancho ${huge.outWidth}", huge.outWidth > 300)
        // Proporción conservada.
        assertEquals(720f / 80_000, huge.outWidth.toFloat() / huge.outHeight, 0.0005f)
        assertTrue(huge.strips.all { (it.second * huge.scale) <= PageLayout.MAX_SLICE + 1 })
    }

    @Test fun decodesByPartsWithTheRightPixels() {
        val width = 300
        val height = 20_000
        val file = File.createTempFile("tira", ".png")
        try {
            // Una tira con franjas de colores cada 1000 px.
            val source = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(source)
            val paint = Paint()
            for (i in 0 until height / 1000) {
                paint.color = if (i % 2 == 0) Color.RED else Color.BLUE
                canvas.drawRect(0f, i * 1000f, width.toFloat(), (i + 1) * 1000f, paint)
            }
            file.outputStream().use { source.compress(Bitmap.CompressFormat.PNG, 100, it) }
            source.recycle()

            assertTrue(LongImage.needed(width, height, 300))
            val plan = LongImage.plan(width, height, 300)
            val strips = LongImage.decode(file.path, plan)
            assertNotNull(strips)
            strips!!
            assertEquals(5, strips.size)
            assertTrue(strips.all { it.width == width && it.height <= PageLayout.MAX_SLICE })
            assertEquals(height, strips.sumOf { it.height })
            // El píxel de la fila 4500 (franja 4, roja) y de la 5500 (franja 5, azul), donde caigan.
            fun pixelAt(y: Int): Int {
                var top = 0
                for (s in strips) {
                    if (y < top + s.height) return s.getPixel(width / 2, y - top)
                    top += s.height
                }
                error("fuera")
            }
            assertTrue(close(Color.RED, pixelAt(4500)))
            assertTrue(close(Color.BLUE, pixelAt(5500)))
            assertTrue(close(Color.BLUE, pixelAt(19_999)))
        } finally {
            file.delete()
        }
    }

    @Test fun unsupportedFilesFallBack() {
        val file = File.createTempFile("no-imagen", ".png")
        try {
            file.writeText("<html>no es una imagen</html>")
            assertEquals(null, LongImage.decode(file.path, LongImage.plan(300, 20_000, 300)))
        } finally {
            file.delete()
        }
    }

    @Test fun diagnosisSaysHowItWasDecoded() {
        val info = PageInfo(720, 30_000, 720, 30_000, slices = 8, origin = "red", byParts = true)
        val text = PageLayout.diagnosis("Fuente", "1", 0, 10, info, "ejemplo.org", 720)
        assertTrue(text, "decodificada por partes, sin reducir" in text)
        assertTrue(text, "mejor calidad" in text)
        val reduced = PageLayout.diagnosis("Fuente", "1", 0, 10, info.copy(loadedWidth = 470, loadedHeight = 19_600, reducedForMemory = true, originalHeight = 46_000), "ejemplo.org", 1080)
        assertTrue(reduced, "reducida para no pasar del límite de memoria" in reduced)
    }

    private fun close(expected: Int, actual: Int) =
        abs(Color.red(expected) - Color.red(actual)) < 8 && abs(Color.blue(expected) - Color.blue(actual)) < 8
}

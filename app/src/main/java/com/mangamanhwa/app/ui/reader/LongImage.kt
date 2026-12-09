package com.mangamanhwa.app.ui.reader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.os.Build
import androidx.core.graphics.scale
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Tiras verticales muy largas (más de 16 384 px de alto al ancho de la pantalla). Antes se decodificaban
 * de una vez con el alto limitado a 16 384 px, así que una tira de 720×30 000 se reducía a 393 px de
 * ancho (borrosa). Ahora se decodifican por partes con BitmapRegionDecoder, directamente en los trozos
 * que ya usa el lector ([PageLayout.MAX_SLICE]), con el mismo límite de memoria que antes (el ancho de la
 * pantalla × 16 384 píxeles por página): solo si aún así no cabe se reduce, lo justo y en las dos
 * dimensiones, y se indica en el diagnóstico. Nunca se amplía.
 */
object LongImage {
    /** Píxeles como mucho por página: los mismos que ya se permitían (ancho de pantalla × alto máximo). */
    fun budget(screenWidth: Int): Long = screenWidth.coerceAtLeast(MIN_WIDTH).toLong() * PageLayout.MAX_HEIGHT

    /**
     * Cómo decodificar una imagen de [width]×[height] px para una pantalla de [screenWidth] px:
     * [scale] final (≤ 1), [sample] (potencia de 2 para que el decodificador lea menos) y los cortes en
     * coordenadas de la imagen original, cada uno de como mucho [PageLayout.MAX_SLICE] px una vez escalado.
     */
    data class Plan(
        val width: Int,
        val height: Int,
        val scale: Float,
        val sample: Int,
        val outWidth: Int,
        val outHeight: Int,
        val strips: List<Pair<Int, Int>>,
        /** Además de ajustarla al ancho, se redujo para no pasar del límite de memoria. */
        val reducedForMemory: Boolean,
    )

    /** Hace falta decodificar por partes: al ancho de la pantalla, pasa del alto máximo de una sola vez. */
    fun needed(width: Int, height: Int, screenWidth: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        val fit = minOf(1f, screenWidth.coerceAtLeast(1).toFloat() / width)
        return height * fit > PageLayout.MAX_HEIGHT
    }

    fun plan(width: Int, height: Int, screenWidth: Int): Plan {
        val fit = minOf(1f, screenWidth.coerceAtLeast(1).toFloat() / width)
        val pixels = width.toDouble() * fit * height * fit
        val budget = budget(screenWidth).toDouble()
        val memory = if (pixels > budget) sqrt(budget / pixels).toFloat() else 1f
        val scale = fit * memory
        var sample = 1
        while (sample * 2 <= 1f / scale) sample *= 2
        val outWidth = max(1, (width * scale).roundToInt())
        // Alto de cada corte en la imagen original para que, escalado, no pase de MAX_SLICE.
        val step = max(1, floor(PageLayout.MAX_SLICE / scale).toInt())
        val strips = PageLayout.slices(height, step)
        val outHeight = strips.sumOf { max(1, (it.second * scale).roundToInt()) }
        return Plan(width, height, scale, sample, outWidth, outHeight, strips, reducedForMemory = memory < 0.999f)
    }

    /**
     * Decodifica [path] por partes según [plan]. Null si el formato no lo admite (p. ej. GIF) o falla:
     * entonces se usa la imagen decodificada de una vez. Si [active] deja de ser cierto (la página dejó de
     * verse al desplazarse rápido), para entre trozos y libera lo hecho.
     */
    fun decode(path: String, plan: Plan, active: () -> Boolean = { true }): List<Bitmap>? {
        val decoder = runCatching { open(path) }.getOrNull() ?: return null
        val done = ArrayList<Bitmap>(plan.strips.size)
        return try {
            for ((top, h) in plan.strips) {
                if (!active()) error("Cancelada")
                val options = BitmapFactory.Options().apply {
                    inSampleSize = plan.sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val raw = decoder.decodeRegion(Rect(0, top, plan.width, top + h), options) ?: error("Trozo vacío")
                val targetHeight = max(1, (h * plan.scale).roundToInt())
                val strip = if (raw.width == plan.outWidth && raw.height == targetHeight) {
                    raw
                } else {
                    raw.scale(plan.outWidth, targetHeight).also { if (it !== raw) raw.recycle() }
                }
                done += strip
            }
            done
        } catch (_: Throwable) {
            // También OutOfMemoryError: se libera lo hecho y se sigue con la imagen de una sola vez.
            done.forEach { it.recycle() }
            null
        } finally {
            decoder.recycle()
        }
    }

    private fun open(path: String): BitmapRegionDecoder? =
        if (Build.VERSION.SDK_INT >= 31) {
            BitmapRegionDecoder.newInstance(path)
        } else {
            @Suppress("DEPRECATION")
            BitmapRegionDecoder.newInstance(path, false)
        }

    private const val MIN_WIDTH = 720
}

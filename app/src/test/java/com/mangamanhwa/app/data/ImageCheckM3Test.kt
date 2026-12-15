package com.mangamanhwa.app.data

import com.mangamanhwa.app.data.download.ImageCheck
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * M3 §4: la validación de imágenes tiene en cuenta qué formatos abre cada versión de Android (Shiori
 * funciona desde Android 8). HEIF necesita Android 9 y AVIF Android 12; los demás, todos. Sigue siendo una
 * comprobación estructural (no decodifica).
 */
class ImageCheckM3Test {
    private fun heif(): ByteArray {
        fun be32(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
        val ftyp = be32(20) + "ftypheic".toByteArray() + be32(0) + "mif1".toByteArray()
        val mdat = be32(16) + "mdat".toByteArray() + ByteArray(8) { 3 }
        return ftyp + mdat
    }

    @Test fun commonFormatsAreAcceptedOnEveryAndroidVersion() {
        listOf(TestImages.jpeg("a"), TestImages.png(), TestImages.gif(), TestImages.webp()).forEach { image ->
            assertTrue(ImageCheck.check(image, sdk = 26) is ImageCheck.Result.Valid)
        }
    }

    @Test fun avifOnlyFromAndroid12() {
        val avif = TestImages.avif()
        assertEquals(ImageCheck.Result.Invalid(ImageCheck.unsupported(ImageCheck.Format.AVIF)), ImageCheck.check(avif, sdk = 30))
        assertEquals(
            "La imagen está en formato AVIF, que este Android no puede mostrar (hace falta Android 12 o posterior).",
            ImageCheck.unsupported(ImageCheck.Format.AVIF),
        )
        assertTrue(ImageCheck.check(avif, sdk = 31) is ImageCheck.Result.Valid)
        assertTrue(ImageCheck.check(avif, sdk = 36) is ImageCheck.Result.Valid)
    }

    @Test fun heifOnlyFromAndroid9() {
        val heif = heif()
        assertEquals(ImageCheck.Format.HEIF, ImageCheck.formatOf(heif))
        assertEquals(ImageCheck.Result.Invalid(ImageCheck.unsupported(ImageCheck.Format.HEIF)), ImageCheck.check(heif, sdk = 27))
        assertTrue(ImageCheck.check(heif, sdk = 28) is ImageCheck.Result.Valid)
    }

    /** Un archivo cortado sigue diciendo que está cortado (no que el formato no se admite). */
    @Test fun structureIsCheckedFirst() {
        val avif = TestImages.avif()
        assertEquals(ImageCheck.Result.Invalid(ImageCheck.TRUNCATED), ImageCheck.check(avif.copyOf(avif.size - 3), sdk = 26))
    }
}

package com.mangamanhwa.app.data

import com.mangamanhwa.app.data.download.PartialPages
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * M3 §4: lo bajado de un capítulo que no se completó se guarda copiando cada imagen del archivo a medias
 * directamente a su archivo (sin tener el capítulo entero en memoria), con los mismos límites y la misma
 * limpieza de antes. La memoria se mide aparte (PartialMemoryBenchmark, bajo demanda).
 */
class PartialPagesM3Test {
    private val tmp: File = Files.createTempDirectory("parciales-m3").toFile()

    @After fun clean() {
        tmp.deleteRecursively()
    }

    private fun zip(vararg entries: Pair<String, ByteArray>): File = File(tmp, "cap.cbz.part").apply {
        ZipOutputStream(outputStream()).use { z ->
            entries.forEach { (name, bytes) ->
                z.putNextEntry(ZipEntry(name))
                z.write(bytes)
                z.closeEntry()
            }
        }
    }

    private fun urlOf(urls: List<String>): (String) -> String? = { name -> name.substringBefore('.').toIntOrNull()?.minus(1)?.let(urls::getOrNull) }

    @Test fun copiesEveryKnownImageAndSkipsTheRest() {
        val urls = listOf("u1", "u2", "u3")
        val a = TestImages.jpeg("uno")
        val c = TestImages.png("tres".toByteArray())
        val part = zip("0001.jpg" to a, "0003.png" to c, "0009.jpg" to TestImages.jpeg("fuera"), "basura.txt" to "x".toByteArray())
        val store = PartialPages(File(tmp, "store"))
        assertEquals(2, store.saveFromZip("cap", part, urlOf = urlOf(urls)))
        assertArrayEquals(a, store.get("cap", "u1"))
        assertNull(store.get("cap", "u2"))
        assertArrayEquals(c, store.get("cap", "u3"))
        assertEquals(2, store.count("cap"))
        // Ningún archivo temporal a medias.
        assertTrue(File(tmp, "store").walkTopDown().none { it.name.endsWith(".tmp") })
    }

    @Test fun repeatingIsHarmlessAndKeepsWhatWasAlreadyThere() {
        val urls = listOf("u1", "u2")
        val store = PartialPages(File(tmp, "store"))
        store.saveFromZip("cap", zip("0001.jpg" to TestImages.jpeg("a")), urlOf = urlOf(urls))
        store.saveFromZip("cap", zip("0001.jpg" to TestImages.jpeg("a"), "0002.jpg" to TestImages.jpeg("b")), urlOf = urlOf(urls))
        assertEquals(2, store.count("cap"))
    }

    @Test fun aBrokenPartialFileSavesNothingAndDoesNotThrow() {
        val broken = File(tmp, "roto.part").apply { writeBytes(ByteArray(500) { 7 }) }
        val store = PartialPages(File(tmp, "store"))
        assertEquals(0, store.saveFromZip("cap", broken) { "u" })
        assertEquals(0, store.count("cap"))
        assertEquals(0, store.saveFromZip("cap", File(tmp, "no-existe")) { "u" })
    }

    @Test fun theSpaceLimitStillApplies() {
        val store = PartialPages(File(tmp, "store"), maxBytes = 1_000, maxAgeMs = 100_000)
        store.saveFromZip("viejo", zip("0001.jpg" to ByteArray(600) { 1 }), now = 1_000) { "u1" }
        store.saveFromZip("nuevo", zip("0001.jpg" to ByteArray(600) { 2 }), now = 2_000) { "u1" }
        // Más de 1000 bytes: se va lo más antiguo.
        assertEquals(0, store.count("viejo"))
        assertEquals(1, store.count("nuevo"))
    }

    /** Un capítulo largo (300 imágenes) se copia entero, imagen a imagen. */
    @Test fun aLongChapterIsCopiedCompletely() {
        val urls = List(300) { "u$it" }
        val part = zip(*Array(300) { "%04d.jpg".format(it + 1) to TestImages.jpeg("pagina-$it") })
        val store = PartialPages(File(tmp, "store"))
        assertEquals(300, store.saveFromZip("largo", part, urlOf = urlOf(urls)))
        assertArrayEquals(TestImages.jpeg("pagina-299"), store.get("largo", "u299"))
    }
}

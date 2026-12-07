package com.mangamanhwa.app.data

import com.mangamanhwa.app.data.extensions.ExtIds
import com.mangamanhwa.app.data.extensions.ExtImages
import com.mangamanhwa.app.data.extensions.ExtensionRepoClient
import com.mangamanhwa.app.data.extensions.Proto
import com.mangamanhwa.app.data.extensions.isSpanish
import com.mangamanhwa.app.data.extensions.toChapter
import com.mangamanhwa.app.ui.explore.normalizeTitle
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
class ExtensionsTest {

    @Test fun idsRoundTrip() {
        val id = ExtIds.of(1234567890123L, "/manga/solo-leveling:parte-2?x=1")
        assertTrue(ExtIds.isExt(id))
        assertEquals(1234567890123L to "/manga/solo-leveling:parte-2?x=1", ExtIds.parse(id))
        // Los UUID de MangaDex nunca se confunden con obras de extensiones.
        assertFalse(ExtIds.isExt("32d76d19-8a05-4db0-9fc2-e0b0648fe9d0"))
        assertNull(ExtIds.parse("ext:no-es-numero:/x"))
    }

    @Test fun imageUrisKeepTheirData() {
        val cover = ExtImages.cover(42L, "https://web.com/cover 1.jpg?a=b&c=d")
        assertTrue(cover.startsWith("shiori-ext://cover/42"))
        assertEquals("https://web.com/cover 1.jpg?a=b&c=d", ExtImages.originalCover(cover))
        assertEquals("https://x/y.jpg", ExtImages.originalCover("https://x/y.jpg"))

        val page = android.net.Uri.parse(ExtImages.page(42L, Page(3, "/cap/1?p=3", null)))
        assertEquals("page", page.authority)
        assertEquals("42", page.pathSegments.first())
        assertEquals("3", page.getQueryParameter("i"))
        assertEquals("/cap/1?p=3", page.getQueryParameter("p"))
        assertEquals("", page.getQueryParameter("u"))
    }

    @Test fun repoUrlBase() {
        assertEquals("https://raw.example.com/repo", ExtensionRepoClient.baseUrl("https://raw.example.com/repo/index.min.json"))
        assertEquals("https://raw.example.com/repo", ExtensionRepoClient.baseUrl(" raw.example.com/repo/ "))
        assertEquals("https://raw.example.com/repo", ExtensionRepoClient.baseUrl("https://raw.example.com/repo/index.pb"))
    }

    @Test fun spanishOnly() {
        assertTrue(isSpanish("es"))
        assertTrue(isSpanish("es-419"))
        assertFalse(isSpanish("en"))
        assertFalse(isSpanish("all"))
        assertFalse(isSpanish(null))
    }

    @Test fun protoDecodesNestedMessages() {
        // Index { name = "Repo"; extensionList = { extensions = [ { name = "Uno"; versionCode = 7 } ] } }
        val ext = msg { str(1, "Uno"); varint(5, 7) }
        val list = msg { bytes(1, ext) }
        val index = msg { str(1, "Repo"); str(3, "AB:cd"); bytes(101, list) }
        val decoded = Proto.decode(index)
        assertEquals("Repo", decoded.string(1))
        val first = decoded.message(101)!!.messages(1).single()
        assertEquals("Uno", first.string(1))
        assertEquals(7L, first.long(5))
        with(ExtensionRepoClient.Companion) { assertEquals("abcd", "AB:cd".normalizeKey()) }
    }

    @Test fun chapterNumbersAndTitles() {
        fun chapter(name: String, number: Float = -1f) = SChapter.create().apply {
            url = "/c/$name"
            this.name = name
            chapter_number = number
            date_upload = 1_700_000_000_000L
        }.toChapter(5L, "ext:5:/m", "es")

        chapter("Capítulo 12").let {
            assertEquals("12", it.number)
            assertNull(it.title) // no repetir "Capítulo 12 · Capítulo 12"
            assertEquals("Capítulo 12", it.displayName)
        }
        chapter("Capitulo 12.5: El regreso").let {
            assertEquals("12.5", it.number)
            assertEquals("El regreso", it.title)
        }
        chapter("Cap. 3 - Inicio", number = 3f).let {
            assertEquals("3", it.number)
            assertEquals("Inicio", it.title)
        }
        chapter("Prólogo").let {
            assertNull(it.number)
            assertEquals("Prólogo", it.title)
        }
        assertEquals("ext:5:/c/Capítulo 12", chapter("Capítulo 12").id)
        assertTrue(chapter("Capítulo 1").publishedAt!!.startsWith("2023-11-14"))
    }

    @Test fun titlesMatchAcrossSources() {
        assertEquals(normalizeTitle("Solo Leveling"), normalizeTitle("solo leveling"))
        assertEquals(normalizeTitle("¡Kimetsu no Yaiba!"), normalizeTitle("Kimetsu No Yaiba"))
        assertEquals(normalizeTitle("Él regresó"), normalizeTitle("El regreso"))
    }

    // ---- Pequeño escritor de protobuf para las pruebas ----

    private class Writer {
        val out = ByteArrayOutputStream()
        private fun raw(value: Long) {
            var v = value
            while (true) {
                if (v and 0x7fL.inv() == 0L) {
                    out.write(v.toInt())
                    return
                }
                out.write(((v and 0x7f) or 0x80).toInt())
                v = v ushr 7
            }
        }
        fun varint(field: Int, value: Long) { raw((field.toLong() shl 3) or 0); raw(value) }
        fun bytes(field: Int, value: ByteArray) { raw((field.toLong() shl 3) or 2); raw(value.size.toLong()); out.write(value) }
        fun str(field: Int, value: String) = bytes(field, value.toByteArray())
    }

    private fun msg(build: Writer.() -> Unit): ByteArray = Writer().apply(build).out.toByteArray()
}

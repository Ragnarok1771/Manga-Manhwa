package com.mangamanhwa.app.data

import com.mangamanhwa.app.data.remote.Chapters
import com.mangamanhwa.app.data.remote.MangaDexApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChaptersTest {
    private fun ch(id: String, number: String?, lang: String = "es-la", group: String = "A") =
        Chapter(id, "m", number, null, null, lang, listOf(group), 10, null)

    private val all = listOf(
        ch("c3", "3"), ch("c2b", "2", "es", "B"), ch("c2", "2"), ch("c1", "1"), ch("c1.5", "1.5"),
    ).sortedWith(Chapters.descending)

    @Test fun nextPrefersSameGroupAndLanguage() {
        assertEquals("c1.5", Chapters.next(all, ch("c1", "1"))?.id)
        assertEquals("c2", Chapters.next(all, ch("c1.5", "1.5"))?.id)
        assertEquals("c2b", Chapters.next(all, ch("x", "1.5", "es", "B"))?.id)
        assertNull(Chapters.next(all, ch("c3", "3")))
    }

    @Test fun previousAndFirst() {
        assertEquals("c2", Chapters.previous(all, ch("c3", "3"))?.id)
        assertNull(Chapters.previous(all, ch("c1", "1")))
        assertEquals("c1", Chapters.first(all)?.id)
    }

    @Test fun descendingOrder() {
        assertEquals(listOf("3", "2", "2", "1.5", "1"), all.map { it.number })
    }

    @Test fun cleansMarkdownDescription() {
        val raw = "**Hola** mundo\n\n---\n- [Web oficial](https://example.com)"
        assertEquals("Hola mundo\n\n- Web oficial", MangaDexApi.cleanDescription(raw))
    }
}

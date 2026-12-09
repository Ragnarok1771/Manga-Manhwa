package com.mangamanhwa.app.data

import com.mangamanhwa.app.data.local.ChapterProgressEntity
import com.mangamanhwa.app.ui.detail.ChapterOrder
import com.mangamanhwa.app.ui.reader.ChapterSearch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Etapa B.1 §5-§7: orden numérico de capítulos, localizar el actual y buscar en el lector. */
class ChapterOrderTest {
    private fun ch(id: String, number: String?, volume: String? = null, lang: String = "es", title: String? = null) =
        Chapter(id, "md1", number, volume, title, lang, emptyList(), 10, null)

    private fun done(id: String, number: String, at: Long, completed: Boolean = true) =
        ChapterProgressEntity(id, "w:1", number, 9, 10, completed, at)

    private val list = listOf(
        ch("c10", "10"), ch("c2", "2"), ch("c1", "1"), ch("c10.5", "10.5"), ch("c11", "11"),
        ch("extra", null, title = "Extra"), ch("c3la", "3", lang = "es-la"), ch("c3", "3"),
    )

    @Test fun numbersAreSortedAsNumbersNotText() {
        val asc = ChapterOrder.sorted(list, ascending = true).map { it.id }
        // 2 antes que 10, el 10.5 entre el 10 y el 11; los especiales al final.
        assertEquals(listOf("c1", "c2", "c3", "c3la", "c10", "c10.5", "c11", "extra"), asc)
        val desc = ChapterOrder.sorted(list, ascending = false).map { it.id }
        assertEquals(listOf("c11", "c10.5", "c10", "c3", "c3la", "c2", "c1", "extra"), desc)
    }

    @Test fun volumesBreakTiesBetweenRepeatedNumbers() {
        val chapters = listOf(ch("v2c1", "1", volume = "2"), ch("v1c1", "1", volume = "1"))
        assertEquals(listOf("v1c1", "v2c1"), ChapterOrder.sorted(chapters, ascending = true).map { it.id })
    }

    @Test fun locateFindsThePartlyReadChapter() {
        val progress = mapOf("c3" to done("c3", "3", 50, completed = false), "c2" to done("c2", "2", 40))
        assertEquals("c3", ChapterOrder.locate(list, progress).chapter?.id)
    }

    @Test fun locateFindsTheNextChapterAfterAFinishedOne() {
        val progress = mapOf("c10" to done("c10", "10", 50))
        val located = ChapterOrder.locate(list, progress)
        assertEquals("c10.5", located.chapter?.id)
        assertNull(located.message)
    }

    @Test fun locateWhenUpToDateExplainsIt() {
        val located = ChapterOrder.locate(list, mapOf("c11" to done("c11", "11", 5)))
        assertEquals("c11", located.chapter?.id)
        assertTrue(located.message!!.contains("al día"))
    }

    @Test fun locateUsesTheNumberWhenReadInAnotherSource() {
        // Se leyó el capítulo 2 en otra fuente (otro identificador): se localiza el 3 de esta.
        val located = ChapterOrder.locate(list, mapOf("other-2" to done("other-2", "2", 9)))
        assertEquals("c3", located.chapter?.id)
    }

    @Test fun locateWithOnlyMyAnimeListProgress() {
        // Hay dos traducciones del 3: la latinoamericana, como al empezar a leer.
        assertEquals("c3la", ChapterOrder.locate(list, emptyMap(), malRead = 2).chapter?.id)
        val missing = ChapterOrder.locate(list, emptyMap(), malRead = 40)
        assertTrue(missing.message!!.contains("MyAnimeList"))
    }

    @Test fun locateSaysWhenTheChapterIsNotInTheList() {
        // Solo descargados: el 7 a medias no está entre ellos.
        val located = ChapterOrder.locate(list, mapOf("c7" to done("c7", "7", 9, completed = false)))
        assertNull(located.chapter)
        assertTrue(located.message!!.contains("no está"))
    }

    @Test fun nothingReadLocatesTheFirst() {
        assertEquals("c1", ChapterOrder.locate(list, emptyMap()).chapter?.id)
    }

    @Test fun readerSearchByNumberOrName() {
        assertEquals(listOf("c10", "c10.5"), ChapterSearch.filter(list, "10").map { it.id })
        assertEquals(listOf("c10.5"), ChapterSearch.filter(list, "cap 10,5").map { it.id })
        assertEquals(listOf("extra"), ChapterSearch.filter(list, "extra").map { it.id })
        assertEquals(list, ChapterSearch.filter(list, "  "))
    }
}

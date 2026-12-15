package com.mangamanhwa.app.ui.reader

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import com.mangamanhwa.app.data.bookmarks.BookmarkEntity
import com.mangamanhwa.app.data.bookmarks.ChapterNoteEntity
import com.mangamanhwa.app.ui.bookmarks.BookmarksSheet
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** M2 §13-14: la hoja de marcadores y notas (lector y ficha). Datos ficticios. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BookmarksSheetTest {
    @get:Rule val rule = createComposeRule()

    private fun mark(id: String, chapter: String, page: Int, source: String = "md1", note: String? = null) = BookmarkEntity(
        id = id, workId = "w:1", sourceId = source, chapterId = "c$chapter", chapterNumber = chapter, chapterTitle = null,
        page = page, totalPages = 20, pageOffset = 0, note = note, createdAt = 1_700_000_000_000,
    )

    @Test fun listsOpensEditsAndDeletesOneByOne() {
        val marks = mutableStateListOf(mark("a", "3", 4, note = "Escena importante"), mark("b", "9", 0, source = "ext:otra"))
        val notes = mutableStateListOf(ChapterNoteEntity("c5", "w:1", "md1", "5", null, "Nota del 5", 1, 1))
        val opened = mutableListOf<String>()
        val savedNotes = mutableListOf<String?>()
        var marked = 0
        rule.setContent {
            BookmarksSheet(
                bookmarks = marks,
                notes = notes,
                onOpen = { opened += it.id },
                onDelete = { b -> marks.removeAll { it.id == b.id } },
                onSaveNote = { _, text -> savedNotes += text },
                onOpenChapterNote = null,
                onSaveChapterNoteOf = { n, text -> if (text == null) notes.remove(n) },
                onDismiss = {},
                currentSource = "md1",
                onMarkHere = { marked++ },
            )
        }
        val list = rule.onNodeWithTag("lista-marcadores")
        rule.onNodeWithText("Cap. 3 · Página 5 de 20").assertIsDisplayed()
        rule.onNodeWithText("Escena importante").assertIsDisplayed()
        rule.onNodeWithText("En otra fuente (se abre en la suya)", substring = true).assertIsDisplayed()
        list.performScrollToNode(hasText("Nota del 5"))
        rule.onNodeWithText("Nota del 5").assertIsDisplayed()
        list.performScrollToNode(hasTestTag("marcador-4"))

        // Abrir.
        rule.onNodeWithTag("marcador-4").performClick()
        assertEquals(listOf("a"), opened)

        // Marcar la página que se ve.
        rule.onNodeWithText("Marcar esta página").performClick()
        assertEquals(1, marked)

        // La nota del primero: el diálogo la muestra y se puede borrar.
        rule.onAllNodesWithContentDescription("Editar nota")[0].performClick()
        rule.onNodeWithText("Nota del marcador").assertIsDisplayed()
        rule.onNodeWithText("Borrar nota").performClick()
        rule.waitForIdle()
        assertEquals(listOf<String?>(null), savedNotes)

        // Borrar pide confirmación y borra solo ese.
        rule.onAllNodesWithContentDescription("Borrar marcador")[1].performClick()
        rule.onNodeWithText("¿Borrar este marcador?").assertIsDisplayed()
        rule.onNodeWithText("Cancelar").performClick()
        assertEquals(2, marks.size)
        rule.onAllNodesWithContentDescription("Borrar marcador")[1].performClick()
        rule.onNodeWithText("Borrar").performClick()
        rule.waitForIdle()
        assertEquals(listOf("a"), marks.map { it.id })

        // Borrar la nota del capítulo.
        list.performScrollToNode(hasText("Nota del 5"))
        rule.onNodeWithContentDescription("Borrar nota").performClick()
        rule.waitForIdle()
        assertEquals(0, notes.size)
    }

    @Test fun noteDialogWritesAndSaves() {
        var saved: String? = "sin guardar"
        rule.setContent {
            com.mangamanhwa.app.ui.bookmarks.NoteDialog("Nota del capítulo", "Cap. 5", "", onSave = { saved = it }, onDismiss = {})
        }
        rule.onNodeWithText("Borrar nota").assertDoesNotExist()
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("texto-nota").performTextInput("Releer")
        rule.mainClock.advanceTimeBy(500)
        rule.onNodeWithText("Guardar").performClick()
        rule.mainClock.advanceTimeBy(500)
        assertEquals("Releer", saved)
    }
}

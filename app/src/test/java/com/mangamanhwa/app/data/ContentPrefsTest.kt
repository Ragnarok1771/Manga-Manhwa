package com.mangamanhwa.app.data

import com.mangamanhwa.app.data.backup.ShioriBackup
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.data.remote.GenreNames
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContentPrefsTest {
    @After
    fun reset() {
        ContentPrefs.adult.value = false
    }

    @Test
    fun adultContentOnlyWhenEnabled() {
        ContentPrefs.adult.value = false
        assertEquals(listOf("safe", "suggestive"), ContentPrefs.ratings())
        ContentPrefs.adult.value = true
        assertEquals(ContentPrefs.ALL_RATINGS, ContentPrefs.ratings())
    }

    @Test
    fun ecchiIsAGenre() {
        assertEquals("Ecchi", GenreNames.spanishOrNull("Ecchi"))
        assertTrue(GenreNames.isAdult("Gore"))
        assertFalse(GenreNames.isAdult("Action"))
    }

    @Test
    fun emptyBackupIsDetected() {
        assertTrue(ShioriBackup().isEmpty)
        assertFalse(ShioriBackup(library = listOf(sampleEntry())).isEmpty)
    }

    private fun sampleEntry(): LibraryEntity =
        LibraryEntity(mangaId = "x", title = "X", coverUrl = null, originalLanguage = "ja", status = "READING", addedAt = 1, updatedAt = 1)
}

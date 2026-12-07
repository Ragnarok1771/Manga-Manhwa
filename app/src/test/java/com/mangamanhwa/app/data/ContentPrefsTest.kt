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
        ContentPrefs.showAdult.value = false
    }

    @Test
    fun adultContentNeedsAgeAndButton() {
        ContentPrefs.adult.value = false
        ContentPrefs.showAdult.value = true
        assertEquals(listOf("safe", "suggestive"), ContentPrefs.ratings())
        // Con la edad confirmada pero el botón "+18" apagado, sigue sin verse.
        ContentPrefs.adult.value = true
        ContentPrefs.showAdult.value = false
        assertEquals(listOf("safe", "suggestive"), ContentPrefs.ratings())
        ContentPrefs.showAdult.value = true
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

    @Test
    fun homeLayoutKeepsNewSections() {
        val parsed = HomeSection.parseOrder("GENRES,CONTINUE,NOPE")
        assertEquals(HomeSection.GENRES, parsed.first())
        assertEquals(HomeSection.entries.size, parsed.size)
        assertEquals(setOf(HomeSection.TOP10), HomeSection.parseSet("TOP10,,X"))
    }

    private fun sampleEntry(): LibraryEntity =
        LibraryEntity(mangaId = "x", title = "X", coverUrl = null, originalLanguage = "ja", status = "READING", addedAt = 1, updatedAt = 1)
}

package com.mangamanhwa.app

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.mangamanhwa.app.data.Chapter
import com.mangamanhwa.app.data.works.AlternativeChapter
import com.mangamanhwa.app.ui.reader.LocalPageActions
import com.mangamanhwa.app.ui.reader.PAGE_DIAGNOSE_TAG
import com.mangamanhwa.app.ui.reader.PAGE_FIND_ALTERNATIVE_TAG
import com.mangamanhwa.app.ui.reader.PageActions
import com.mangamanhwa.app.ui.reader.PageAlternative
import com.mangamanhwa.app.ui.reader.PageAlternativeDialog
import com.mangamanhwa.app.ui.reader.PageErrors
import com.mangamanhwa.app.ui.reader.PageFailedBox
import com.mangamanhwa.app.ui.reader.PageRetry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Auditoría v1.0.62 §5: una página que no carga ofrece reintentarla, buscar alternativa y diagnóstico. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class PageAlternativeScreensTest {
    @get:Rule val rule = createComposeRule()
    private val outDir = System.getProperty("screenshots")?.let { File(it).apply { mkdirs() } }

    private fun shot(name: String) {
        rule.waitForIdle()
        val dir = outDir ?: return
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun ch(id: String, n: String, lang: String = "es") = Chapter(id, "src", n, null, null, lang, listOf("g"), 0, null)

    @Test fun failedPageOffersRetryAlternativeAndDiagnosis() {
        var asked: Int? = null
        var diagnosed: Int? = null
        var retried = false
        rule.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalPageActions provides PageActions({ asked = it }, { diagnosed = it })) {
                    Box(Modifier.background(Color.Black)) {
                        PageFailedBox(4, PageRetry(failure = PageErrors.describe(java.io.IOException("HTTP 404"))), onRetry = { retried = true })
                    }
                }
            }
        }
        rule.onNodeWithText("No cargó la página 5").assertIsDisplayed()
        shot("cc4_pagina_fallida")
        rule.onNodeWithText("Reintentar página").performClick()
        rule.onNodeWithTag(PAGE_FIND_ALTERNATIVE_TAG).performClick()
        rule.onNodeWithTag(PAGE_DIAGNOSE_TAG).performClick()
        assertEquals(true, retried)
        assertEquals(4, asked)
        assertEquals(4, diagnosed)
    }

    @Test fun dialogShowsLinkedFirstAndUnconfirmedMarked() {
        var opened: AlternativeChapter? = null
        val linked = AlternativeChapter("ext:2:/b", "Fuente B", ch("b12", "12"))
        val extended = AlternativeChapter("ext:3:/c", "Fuente C", ch("c12", "12"), confirmed = false)
        rule.setContent {
            MaterialTheme {
                PageAlternativeDialog(
                    PageAlternative("c12", 4, linked = listOf(linked), extended = listOf(extended)),
                    onOpen = { opened = it }, onDismiss = {},
                )
            }
        }
        rule.onNodeWithText("En tus fuentes de esta obra:").assertIsDisplayed()
        rule.onNodeWithText("En otras fuentes (pendiente de confirmar que es la misma obra):").assertIsDisplayed()
        rule.onNodeWithText("sin confirmar", substring = true).assertIsDisplayed()
        shot("cc4_alternativa_pagina")
        rule.onNodeWithText("Leer en Fuente B", substring = true).performClick()
        assertEquals("b12", opened?.chapter?.id)
    }

    @Test fun dialogSaysWhenNothingWasFound() {
        rule.setContent {
            MaterialTheme { PageAlternativeDialog(PageAlternative("c12", 0, linked = emptyList(), extended = emptyList()), onOpen = {}, onDismiss = {}) }
        }
        rule.onNodeWithText("No se encontró este capítulo", substring = true).assertIsDisplayed()
    }

    /** Solo se ofrece el capítulo en un idioma legible (no el inglés si falló uno en español). */
    @Test fun alternativeMustBeInAReadableLanguage() {
        val failed = ch("a12", "12", "es-la")
        assertEquals(null, com.mangamanhwa.app.data.works.AlternativeChapters.pick(failed, listOf(ch("x12", "12", "en"))))
        assertEquals("y12", com.mangamanhwa.app.data.works.AlternativeChapters.pick(failed, listOf(ch("x12", "12", "en"), ch("y12", "12", "es")))?.id)
    }
}

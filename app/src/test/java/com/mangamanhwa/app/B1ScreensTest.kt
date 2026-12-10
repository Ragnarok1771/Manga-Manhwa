package com.mangamanhwa.app

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.foundation.background
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.mangamanhwa.app.data.Chapter
import com.mangamanhwa.app.data.UpdateProgress
import com.mangamanhwa.app.data.download.DownloadEntity
import com.mangamanhwa.app.data.download.DownloadState
import com.mangamanhwa.app.ui.detail.ChaptersHeader
import com.mangamanhwa.app.ui.detail.DetailState
import com.mangamanhwa.app.ui.detail.LOCATE_TAG
import com.mangamanhwa.app.ui.detail.SORT_TAG
import com.mangamanhwa.app.ui.library.UpdateBanner
import com.mangamanhwa.app.ui.reader.CHAPTER_SEARCH_TAG
import com.mangamanhwa.app.ui.reader.ChapterMarks
import com.mangamanhwa.app.ui.reader.ChapterPickerContent
import com.mangamanhwa.app.ui.reader.PageFailedBox
import com.mangamanhwa.app.ui.reader.PageFailure
import com.mangamanhwa.app.ui.reader.PageFailureKind
import com.mangamanhwa.app.ui.reader.PageRetry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Piezas nuevas de la etapa B.1 vistas como en el móvil: cabecera de capítulos de la ficha (orden,
 * localizar, solo descargados), selector de capítulos del lector (con y sin conexión, búsqueda), aviso de
 * búsqueda de capítulos nuevos y página que no cargó. Con -Dscreenshots=/carpeta guarda capturas.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class B1ScreensTest {
    @get:Rule val rule = createComposeRule()

    private val outDir = System.getProperty("screenshots")?.let { File(it).apply { mkdirs() } }

    private fun shot(name: String) {
        rule.waitForIdle()
        val dir = outDir ?: return
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun chapter(n: String, title: String? = null) = Chapter("c$n", "md1", n, null, title, "es", emptyList(), 20, null)

    private val chapters = listOf("1", "2", "3", "4", "5", "5.5", "6", "7", "8", "9", "10").map { chapter(it, if (it == "5.5") "Especial" else null) }

    private fun download(id: String) = DownloadEntity(
        chapterId = id, mangaId = "w1", mangaTitle = "Obra", coverUrl = null, originalLanguage = "ko",
        chapterNumber = id.removePrefix("c"), chapterVolume = null, chapterTitle = null, language = "es", groups = "",
        publishedAt = null, state = DownloadState.DONE.name, pagesDone = 20, pageCount = 20, createdAt = 0,
    )

    @Test fun chaptersHeaderWithSortLocateAndDownloadedFilter() {
        var toggled = 0
        var located = 0
        var only: Boolean? = null
        rule.setContent {
            MaterialTheme {
                Surface {
                    ChaptersHeader(
                        state = DetailState(
                            chapters = chapters,
                            chaptersLoading = false,
                            downloads = listOf("c3", "c4").associateWith { download(it) },
                        ),
                        onToggleOrder = { toggled++ },
                        onLocate = { located++ },
                        onDownloadedOnly = { only = it },
                    )
                }
            }
        }
        shot("ficha-cabecera-capitulos")
        rule.onNodeWithText("11 capítulos · 2 descargados").assertExists()
        rule.onNodeWithTag(SORT_TAG).performClick()
        rule.onNodeWithTag(LOCATE_TAG).performClick()
        rule.onNodeWithText("Solo descargados (2)").performClick()
        assertEquals(1, toggled)
        assertEquals(1, located)
        assertEquals(true, only)
    }

    @Test fun readerChapterPickerOnline() {
        var picked: Chapter? = null
        rule.setContent {
            MaterialTheme {
                Surface {
                    ChapterPickerContent(
                        chapters = chapters,
                        current = chapters[6],
                        marks = ChapterMarks(downloaded = setOf("c7", "c8"), read = setOf("c1", "c2", "c3", "c4", "c5", "c5.5")),
                        online = true,
                        onPick = { picked = it },
                    )
                }
            }
        }
        shot("lector-selector-capitulos")
        // El actual se marca y no se puede volver a abrir; los demás sí.
        rule.onNodeWithText("Leyendo ahora", substring = true).assertExists()
        rule.onNodeWithText("Capítulo 8", substring = true).performClick()
        assertEquals("c8", picked?.id)
        // Búsqueda por número (con coma decimal) o por nombre.
        rule.onNodeWithTag(CHAPTER_SEARCH_TAG).performTextInput("5,5")
        rule.waitForIdle()
        assertTrue(rule.onAllNodesWithText("Especial", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("Capítulo 9", substring = true).fetchSemanticsNodes().isEmpty())
        shot("lector-selector-busqueda")
    }

    @Test fun readerChapterPickerOffline() {
        var picked: Chapter? = null
        rule.setContent {
            MaterialTheme {
                Surface {
                    ChapterPickerContent(
                        chapters = chapters,
                        current = chapters[6],
                        marks = ChapterMarks(downloaded = setOf("c7", "c8"), ascending = true),
                        online = false,
                        onPick = { picked = it },
                    )
                }
            }
        }
        shot("lector-selector-sin-conexion")
        rule.onNodeWithText("Sin conexión: solo se pueden abrir los descargados.").assertExists()
        // Uno no descargado no se abre sin conexión; uno descargado sí.
        rule.onNodeWithText("Capítulo 9", substring = true).performClick()
        assertEquals(null, picked)
        rule.onNodeWithText("Capítulo 8", substring = true).performClick()
        assertEquals("c8", picked?.id)
    }

    @Test fun updateBannerAndFailedPage() {
        var cancelled = false
        var retried = 0
        rule.setContent {
            MaterialTheme {
                Surface {
                    Column {
                        UpdateBanner(UpdateProgress(done = 7, total = 23, failed = 1, found = 2), onCancel = { cancelled = true }, modifier = Modifier.padding(12.dp))
                        Box(Modifier.fillMaxWidth().background(Color.Black)) {
                            PageFailedBox(
                                index = 4,
                                retry = PageRetry(
                                    attempts = 1,
                                    failure = PageFailure(PageFailureKind.NOT_FOUND, "HTTP 404"),
                                    lastAction = "nueva descarga de la imagen sin caché",
                                    note = "La fuente da la misma dirección para esta página.",
                                ),
                                onRetry = { retried++ },
                            )
                        }
                    }
                }
            }
        }
        shot("actualizacion-y-pagina-fallida")
        rule.onNodeWithText("Cancelar").performClick()
        rule.onNodeWithText("Reintentar página").performClick()
        assertTrue(cancelled)
        assertEquals(1, retried)
    }
}

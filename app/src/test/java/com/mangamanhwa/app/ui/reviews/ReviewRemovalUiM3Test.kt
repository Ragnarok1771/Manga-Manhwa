package com.mangamanhwa.app.ui.reviews

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import com.mangamanhwa.app.data.mal.MalLinkEntity
import com.mangamanhwa.app.data.reviews.WorkReviewEntity
import com.mangamanhwa.app.data.works.RemovalResult
import com.mangamanhwa.app.data.works.WorkData
import com.mangamanhwa.app.ui.theme.MangaTheme
import com.mangamanhwa.app.ui.works.REMOVE_CONFIRM_TAG
import com.mangamanhwa.app.ui.works.REMOVE_ERASE_CONFIRM_TAG
import com.mangamanhwa.app.ui.works.REMOVE_ERASE_DIALOG_TAG
import com.mangamanhwa.app.ui.works.REMOVE_ERASE_TAG
import com.mangamanhwa.app.ui.works.REMOVE_RETRY_TAG
import com.mangamanhwa.app.ui.works.REMOVE_UNDO_TAG
import com.mangamanhwa.app.ui.works.RemoveTarget
import com.mangamanhwa.app.ui.works.RemoveWorkDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/**
 * M3 §19 y §21 en la interfaz: la reseña en la ficha (spoilers ocultos hasta «Mostrar», fechas), el editor
 * (título opcional, spoilers, guardar, borrar con confirmación) y la ventana de quitar una obra (tres modos, lo
 * que se conserva, borrar todo con un consentimiento aparte, fallo de MyAnimeList con reintento y deshacer).
 * Datos inventados; con -Dscreenshots=<carpeta> guarda las capturas.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class ReviewRemovalUiM3Test {
    @get:Rule val rule = createComposeRule()
    private val outDir = System.getProperty("screenshots")?.let { File(it).apply { mkdirs() } }

    private fun day(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun review(spoiler: Boolean, edited: Boolean = true) = WorkReviewEntity(
        "w:1", "Un final que no esperaba",
        "La historia empieza despacio, pero el segundo arco lo compensa. Los personajes secundarios tienen su propio peso " +
            "y el dibujo mejora capítulo a capítulo.",
        spoiler, createdAt = day(2026, 11, 3), updatedAt = if (edited) day(2026, 12, 10) else day(2026, 11, 3),
    )

    private fun shot(name: String, node: SemanticsNodeInteraction? = null) {
        rule.waitForIdle()
        val dir = outDir ?: return
        val bitmap = (node ?: rule.onAllNodes(isRoot())[0]).captureToImage().asAndroidBitmap()
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun data(mal: Boolean, empty: Boolean = false) = WorkData(
        workId = "w:1", title = "La torre del alba", inLibrary = true,
        progress = if (empty) 0 else 24, completed = if (empty) 0 else 22, history = if (empty) 0 else 18, reads = if (empty) 0 else 22,
        rating = !empty, review = !empty, bookmarks = if (empty) 0 else 3, notes = if (empty) 0 else 1,
        downloads = if (empty) 0 else 6, downloadBytes = 48_500_000, queued = 0, autoDownload = !empty,
        mal = if (mal) MalLinkEntity("w:1", 4242, "La torre del alba", 22, checkedAt = 1, syncedStatus = "READING", account = 1) else null,
    )

    // ---- La fila de la ficha ----

    @Test fun rowHidesSpoilersUntilAskedAndShowsDates() {
        rule.setContent {
            MangaTheme {
                Surface {
                    Column {
                        ReviewRow(review = review(spoiler = true), onClick = {})
                        ReviewRow(review = null, onClick = {})
                    }
                }
            }
        }
        // El título también puede contar algo: se oculta con el texto.
        rule.onNodeWithText("Un final que no esperaba", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText("Tu reseña (con spoilers)", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag(REVIEW_SPOILER_TAG, useUnmergedTree = true).assertExists()
        rule.onNodeWithTag(REVIEW_TEXT_TAG, useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText("Escrita el 3 nov 2026 · editada el 10 dic 2026").assertExists()
        rule.onNodeWithText("Sin reseña · Escribir una reseña").assertExists()
        shot("resena-spoiler")
        rule.onNodeWithTag(REVIEW_SHOW_TAG, useUnmergedTree = true).performClick()
        rule.onNodeWithTag(REVIEW_TEXT_TAG, useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Un final que no esperaba", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Contiene spoilers", useUnmergedTree = true).assertExists()
        shot("resena-fila")
    }

    @Test fun rowWithoutSpoilersShowsTheTextAndOnlyTheCreationDate() {
        rule.setContent { MangaTheme { Surface { ReviewRow(review = review(spoiler = false, edited = false), onClick = {}) } } }
        rule.onNodeWithTag(REVIEW_TEXT_TAG, useUnmergedTree = true).assertExists()
        rule.onNodeWithTag(REVIEW_SPOILER_TAG, useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText("Escrita el 3 nov 2026").assertExists()
    }

    // ---- El editor ----

    @Test fun editorCreatesWithOptionalTitleAndSpoilers() {
        var saved: Triple<String?, String, Boolean>? = null
        rule.setContent {
            MangaTheme { Surface { ReviewSheet(review = null, onSave = { t, x, s -> saved = Triple(t, x, s) }, onDelete = {}, onDismiss = {}) } }
        }
        // Sin texto no se puede guardar; el título no hace falta.
        rule.onNodeWithTag(REVIEW_SAVE_TAG).assertIsNotEnabled()
        rule.onNodeWithTag(REVIEW_TEXT_FIELD_TAG).performTextInput("  Muy recomendable.  ")
        rule.onNodeWithTag(REVIEW_SPOILER_SWITCH_TAG).performClick()
        rule.onNodeWithTag(REVIEW_DELETE_TAG).assertDoesNotExist()
        rule.onNodeWithTag(REVIEW_SAVE_TAG).assertIsEnabled().performClick()
        assertEquals(Triple(null, "Muy recomendable.", true), saved)
    }

    @Test fun editorEditsAndDeletesWithConfirmation() {
        var saved: Triple<String?, String, Boolean>? = null
        var deleted = false
        rule.setContent {
            var open by remember { mutableStateOf(true) }
            MangaTheme {
                Surface {
                    if (open) ReviewSheet(review = review(spoiler = true), onSave = { t, x, s -> saved = Triple(t, x, s) }, onDelete = { deleted = true }, onDismiss = { open = false })
                }
            }
        }
        rule.onNodeWithText("Escrita el 3 nov 2026 · editada el 10 dic 2026").assertExists()
        // Sin cambios, «Guardar» no hace nada.
        rule.onNodeWithTag(REVIEW_SAVE_TAG).assertIsNotEnabled()
        shot("resena-editor", rule.onNodeWithTag(REVIEW_SHEET_TAG))
        rule.onNodeWithTag(REVIEW_TITLE_FIELD_TAG).performTextClearance()
        rule.onNodeWithTag(REVIEW_SAVE_TAG).assertIsEnabled()
        // Borrar pide confirmación y explica que lo demás no cambia.
        rule.onNodeWithTag(REVIEW_DELETE_TAG).performClick()
        rule.onNodeWithText("¿Borrar tu reseña?").assertExists()
        rule.onNodeWithText("Tu valoración, tu progreso, tus marcadores y lo demás no cambian", substring = true).assertExists()
        shot("resena-borrar", rule.onNode(isDialog()))
        assertFalse(deleted)
        rule.onNodeWithTag(REVIEW_DELETE_CONFIRM_TAG).performClick()
        assertTrue(deleted)
        assertNull(saved)
    }

    // ---- Quitar una obra ----

    private class Removal {
        var confirmed: Triple<Boolean, Boolean, Boolean>? = null
        var retried = false
        var undone = false
    }

    private fun removal(data: WorkData, result: RemovalResult? = null): Pair<Removal, (RemovalResult?) -> Unit> {
        val calls = Removal()
        var setResult: (RemovalResult?) -> Unit = {}
        rule.setContent {
            var r by remember { mutableStateOf(result) }
            setResult = { r = it }
            MangaTheme {
                Surface {
                    RemoveWorkDialog(
                        data = data, running = false, result = r,
                        onConfirm = { s, m, e -> calls.confirmed = Triple(s, m, e) },
                        onRetryMal = { calls.retried = true },
                        onUndo = { calls.undone = true },
                        onDismiss = {},
                    )
                }
            }
        }
        rule.waitForIdle()
        return calls to { value -> setResult(value) }
    }

    @Test fun removeOnlyFromShioriExplainsWhatIsKept() {
        val (calls, _) = removal(data(mal = true))
        RemoveTarget.entries.forEach { rule.onNodeWithTag(it.tag).assertExists() }
        rule.onNodeWithText("Sale de tu Biblioteca de Shiori. Se conserva todo lo tuyo:").assertExists()
        rule.onNodeWithText("• 24 capítulos con progreso (22 terminados)").assertExists()
        rule.onNodeWithText("• Tu reseña").assertExists()
        rule.onNodeWithText("«Importar mi lista» no la volverá a traer", substring = true).assertExists()
        shot("quitar-shiori", rule.onNode(isDialog()))
        rule.onNodeWithTag(REMOVE_CONFIRM_TAG).performClick()
        assertEquals(Triple(true, false, false), calls.confirmed)
    }

    @Test fun removeOnlyFromMalLeavesShioriAlone() {
        val (calls, _) = removal(data(mal = true))
        rule.onNodeWithTag(RemoveTarget.MAL.tag).performClick()
        rule.onNodeWithText("En Shiori no cambia nada", substring = true).assertExists()
        // Sin la casilla de borrar datos: no se toca nada de Shiori.
        rule.onNodeWithTag(REMOVE_ERASE_TAG).assertDoesNotExist()
        shot("quitar-mal", rule.onNode(isDialog()))
        rule.onNodeWithTag(REMOVE_CONFIRM_TAG).performClick()
        assertEquals(Triple(false, true, false), calls.confirmed)
    }

    @Test fun withoutMalOnlyShioriIsOffered() {
        removal(data(mal = false))
        rule.onNodeWithTag(RemoveTarget.MAL.tag).assertDoesNotExist()
        rule.onNodeWithTag(RemoveTarget.BOTH.tag).assertDoesNotExist()
        rule.onNodeWithText("Sale de tu Biblioteca de Shiori. Se conserva todo lo tuyo:").assertExists()
    }

    @Test fun eraseNeedsItsOwnBoxAndASecondConfirmation() {
        val (calls, _) = removal(data(mal = true))
        rule.onNodeWithTag(RemoveTarget.BOTH.tag).performClick()
        rule.onNodeWithTag(REMOVE_ERASE_TAG).performClick()
        rule.onNodeWithText("Se borrará para siempre de este móvil:").assertExists()
        rule.onNodeWithText("Continuar").assertExists()
        shot("quitar-borrar", rule.onNode(isDialog()))
        rule.onNodeWithTag(REMOVE_CONFIRM_TAG).performClick()
        // Aún no se hizo nada: falta la segunda confirmación, con la lista.
        assertNull(calls.confirmed)
        rule.onNodeWithTag(REMOVE_ERASE_DIALOG_TAG).assertExists()
        rule.onNodeWithText("¿Borrar para siempre tus datos de «La torre del alba»?").assertExists()
        rule.onNodeWithText("Después se quitará de tu lista de MyAnimeList.").assertExists()
        rule.onNodeWithTag(REMOVE_ERASE_CONFIRM_TAG).performClick()
        assertEquals(Triple(true, true, true), calls.confirmed)
    }

    @Test fun eraseIsNotOfferedWithoutPersonalData() {
        removal(data(mal = false, empty = true))
        rule.onNodeWithText("No tiene más datos tuyos.").assertExists()
        rule.onNodeWithTag(REMOVE_ERASE_TAG).assertDoesNotExist()
    }

    @Test fun partialFailureIsNotShownAsDoneAndOffersRetryAndUndo() {
        val (calls, set) = removal(data(mal = true), RemovalResult(shiori = true, malRequested = true, malDone = false, malError = "MyAnimeList no responde ahora mismo (error 503)."))
        rule.onNodeWithText("Hecho solo en parte").assertExists()
        rule.onNodeWithText("✓ Quitada de tu Biblioteca de Shiori. Tus datos se conservan.").assertExists()
        rule.onNodeWithText("✗ No se pudo quitar de tu lista de MyAnimeList", substring = true).assertExists()
        rule.onNodeWithText("en MyAnimeList no ha cambiado nada", substring = true).assertExists()
        shot("quitar-parcial", rule.onNode(isDialog()))
        rule.onNodeWithTag(REMOVE_RETRY_TAG).performClick()
        assertTrue(calls.retried)
        rule.onNodeWithTag(REMOVE_UNDO_TAG).performClick()
        assertTrue(calls.undone)
        // Tras reintentar con éxito: «Hecho», sin botón de reintento.
        set(RemovalResult(shiori = true, malRequested = true, malDone = true))
        rule.waitForIdle()
        rule.onNodeWithText("Hecho").assertExists()
        rule.onNodeWithText("✓ Quitada de tu lista de MyAnimeList.").assertExists()
        rule.onNodeWithTag(REMOVE_RETRY_TAG).assertDoesNotExist()
        assertEquals(0, rule.onAllNodesWithText("✗", substring = true).fetchSemanticsNodes().size)
    }

    @Test fun malOnlyFailureSaysNothingWasRemoved() {
        removal(data(mal = true), RemovalResult(malRequested = true, malDone = false, malError = "sin conexión"))
        rule.onNodeWithText("No se pudo quitar").assertExists()
        rule.onNodeWithTag(REMOVE_RETRY_TAG).assertExists()
        // No se quitó de Shiori: no hay nada que deshacer.
        rule.onNodeWithTag(REMOVE_UNDO_TAG).assertDoesNotExist()
    }
}

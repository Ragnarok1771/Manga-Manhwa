package com.mangamanhwa.app.ui.ratings

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.mangamanhwa.app.data.ratings.RatingCriterion
import com.mangamanhwa.app.data.ratings.RatingMath
import com.mangamanhwa.app.data.ratings.RatingMode
import com.mangamanhwa.app.data.ratings.RatingWeights
import com.mangamanhwa.app.data.ratings.WorkRating
import com.mangamanhwa.app.data.ratings.WorkRatingEntity
import com.mangamanhwa.app.ui.theme.MangaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * M3 §14–18 en la interfaz: la fila de la ficha (Shiori y MyAnimeList por separado), la hoja con «Rápida» y
 * «Avanzada» (medios puntos, borrador, desglose, principal, quitar con confirmación) y el editor de pesos (suma
 * 100, restablecer, efecto en la nota). Datos inventados; con -Dscreenshots=<carpeta> guarda las capturas.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class RatingUiM3Test {
    @get:Rule val rule = createComposeRule()
    private val outDir = System.getProperty("screenshots")?.let { File(it).apply { mkdirs() } }

    private val full = mapOf(
        RatingCriterion.STORY to 9.0, RatingCriterion.CHARACTERS to 8.0, RatingCriterion.NARRATIVE to 7.5, RatingCriterion.ART to 9.5,
        RatingCriterion.WORLD to 6.0, RatingCriterion.PACING to 8.0, RatingCriterion.IMPACT to 10.0,
    )

    private fun rating(quick: Double? = null, scores: Map<RatingCriterion, Double> = emptyMap(), weights: RatingWeights = RatingWeights.DEFAULT, primary: RatingMode = RatingMode.QUICK) =
        WorkRating(
            WorkRatingEntity(
                "w:1", quick = quick, scores = RatingMath.encodeScores(scores), weights = weights.encode().takeIf { scores.isNotEmpty() },
                primary = primary.name, createdAt = 1,
            ),
        )

    private fun shot(name: String, node: androidx.compose.ui.test.SemanticsNodeInteraction? = null) {
        rule.waitForIdle()
        val dir = outDir ?: return
        val bitmap = (node ?: rule.onAllNodes(isRoot())[0]).captureToImage().asAndroidBitmap()
        File(dir, "valoracion-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private class Calls {
        var quick: Double? = null
        var clearedQuick = false
        var advanced: Map<RatingCriterion, Double>? = null
        var primary: RatingMode? = null
        var applied = false
        var weights: RatingWeights? = null
    }

    private fun sheet(initial: WorkRating?, current: RatingWeights = RatingWeights.DEFAULT): Calls {
        val calls = Calls()
        rule.setContent {
            var r by androidx.compose.runtime.remember { mutableStateOf(initial) }
            MangaTheme {
                Surface {
                    RatingSheet(
                        rating = r,
                        currentWeights = current,
                        onQuick = { calls.quick = it },
                        onClearQuick = { calls.clearedQuick = true },
                        onSaveAdvanced = { calls.advanced = it },
                        onClearAdvanced = {},
                        onPrimary = { calls.primary = it },
                        onApplyWeights = { calls.applied = true },
                        onSaveWeights = { calls.weights = it },
                        onDismiss = {},
                    )
                }
            }
        }
        rule.waitForIdle()
        return calls
    }

    @Test fun rowShowsShioriAndMalSeparately() {
        rule.setContent {
            MangaTheme {
                Surface {
                    Column {
                        RatingRow(rating = rating(quick = 6.0, scores = full, primary = RatingMode.ADVANCED), malScore = 7, onClick = {})
                        RatingRow(rating = null, malScore = null, onClick = {})
                        RatingRow(rating = rating(scores = full - RatingCriterion.ART), malScore = 0, onClick = {})
                    }
                }
            }
        }
        rule.onNodeWithText("Tu valoración en Shiori: 8,3 (avanzada)").assertExists()
        rule.onNodeWithText("Tu nota en MyAnimeList: 7/10 (aparte; Shiori no la cambia)").assertExists()
        // Un borrador no da nota: la obra sigue sin valorar, con el aviso de lo que falta.
        assertEquals(2, rule.onAllNodesWithText("Sin valorar en Shiori · Valorar").fetchSemanticsNodes().size)
        rule.onNodeWithText("Avanzada en borrador: falta 1 criterio").assertExists()
        shot("fila")
    }

    @Test fun quickInHalfPointsAndConfirmedDelete() {
        val calls = sheet(rating(quick = 7.0))
        rule.onNodeWithTag("rating-quick-value").assertExists()
        rule.onNodeWithText("7").assertExists()
        rule.onNodeWithTag(QUICK_SAVE_TAG).assertIsNotEnabled()
        rule.onNodeWithText("+").performClick()
        rule.onNodeWithText("7,5").assertExists()
        shot("rapida", rule.onNodeWithTag(RATING_SHEET_TAG))
        rule.onNodeWithTag(QUICK_SAVE_TAG).assertIsEnabled().performClick()
        assertEquals(7.5, calls.quick!!, 0.0)
        // Quitar pide confirmación.
        rule.onNodeWithText("Quitar").performClick()
        rule.onNodeWithText("¿Quitar la valoración rápida?").assertExists()
        assertTrue(!calls.clearedQuick)
        rule.onAllNodesWithText("Quitar").let { it[it.fetchSemanticsNodes().size - 1] }.performClick()
        assertTrue(calls.clearedQuick)
    }

    @Test fun advancedDraftBreakdownAndHistoricalWeights() {
        val own = RatingWeights.DEFAULT.with(RatingCriterion.STORY, 30).with(RatingCriterion.PACING, 5)
        val calls = sheet(rating(quick = 6.0, scores = full - RatingCriterion.ART, weights = own, primary = RatingMode.ADVANCED))
        // Las dos existen: se elige la principal, con la explicación de lo que se usa.
        rule.onNodeWithTag("rating-primary-QUICK").assertExists()
        rule.onNodeWithText("Ahora se usa la rápida, porque la principal no tiene nota.", substring = true).assertExists()
        rule.onNodeWithText("Avanzada").performClick()
        rule.waitForIdle()
        val scroll = rule.onNodeWithTag(RATING_SHEET_TAG)
        scroll.performScrollToNode(hasTestTag(ADVANCED_RESULT_TAG))
        rule.onNodeWithText("Borrador: falta Arte").assertExists()
        rule.onNodeWithText("Historia: 9 × 30 % = 2,7").assertExists()
        rule.onNodeWithText("Arte: — × 15 %").assertExists()
        shot("avanzada-borrador", rule.onNodeWithTag(RATING_SHEET_TAG))
        // Sus pesos no son los generales: se ofrece recalcular, sin hacerlo solo.
        scroll.performScrollToNode(hasTestTag("rating-apply-weights"))
        rule.onNodeWithText("Esta valoración conserva los pesos con los que la hiciste. Con los actuales sería un borrador.").assertExists()
        assertTrue(!calls.applied)
        rule.onNodeWithTag("rating-apply-weights").performClick()
        assertTrue(calls.applied)
        scroll.performScrollToNode(hasTestTag("rating-primary-QUICK"))
        rule.onNodeWithTag("rating-primary-QUICK").performClick()
        assertEquals(RatingMode.QUICK, calls.primary)
    }

    @Test fun advancedCompleteShowsTheScore() {
        val calls = sheet(rating(scores = full, primary = RatingMode.ADVANCED))
        rule.onNodeWithTag(RATING_SHEET_TAG).performScrollToNode(hasTestTag(ADVANCED_RESULT_TAG))
        rule.onNodeWithText("Nota: 8,3").assertExists()
        rule.onNodeWithText("Impacto emocional: 10 × 5 % = 0,5").assertExists()
        shot("avanzada", rule.onNodeWithTag(RATING_SHEET_TAG))
        assertNull(calls.advanced)
    }

    @Test fun weightsMustAddUpTo100AndCanBeReset() {
        var saved: RatingWeights? = null
        rule.setContent {
            MangaTheme {
                Surface {
                    WeightsDialog(
                        current = RatingWeights.DEFAULT, preview = full, previewBefore = 8.3,
                        onSave = { saved = it }, onDismiss = {},
                    )
                }
            }
        }
        rule.onNodeWithText("Suma: 100 %").assertExists()
        rule.onNodeWithTag("weight-plus-historia").performClick()
        rule.onNodeWithText("Suma: 101 % (sobran 1)").assertExists()
        rule.onNodeWithTag(WEIGHTS_SAVE_TAG).assertIsNotEnabled()
        rule.onNodeWithTag("weight-minus-impacto").performClick()
        rule.onNodeWithText("Suma: 100 %").assertExists()
        // El efecto en la nota de la obra abierta: 830 + 9 − 10 = 829 → 8,29.
        rule.onNodeWithText("Esta obra con estos pesos: 8,29 (ahora 8,3)").assertExists()
        shot("pesos", rule.onNode(androidx.compose.ui.test.isDialog()))
        rule.onNodeWithText("Restablecer los originales").performClick()
        rule.onNodeWithText("Esta obra con estos pesos: 8,3 (ahora 8,3)").assertExists()
        rule.onNodeWithTag("weight-plus-historia").performClick()
        rule.onNodeWithTag("weight-minus-impacto").performClick()
        rule.onNodeWithTag(WEIGHTS_SAVE_TAG).assertIsEnabled().performClick()
        assertEquals(26, saved!!.of(RatingCriterion.STORY))
        assertEquals(4, saved!!.of(RatingCriterion.IMPACT))
        assertTrue(saved!!.isValid)
    }
}

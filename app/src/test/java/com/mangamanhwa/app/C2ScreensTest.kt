package com.mangamanhwa.app

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertCountEquals
import com.mangamanhwa.app.data.Chapter
import com.mangamanhwa.app.data.Manga
import com.mangamanhwa.app.data.WorkFormat
import com.mangamanhwa.app.data.works.CandidateFacts
import com.mangamanhwa.app.data.works.Coverage
import com.mangamanhwa.app.ui.detail.detachTag
import com.mangamanhwa.app.ui.detail.eligibilityTag
import com.mangamanhwa.app.ui.detail.COMPARATOR_NOTICE_TAG
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import com.mangamanhwa.app.data.works.CoverageState
import com.mangamanhwa.app.ui.detail.ComparatorDialog
import com.mangamanhwa.app.ui.detail.CandidateList
import com.mangamanhwa.app.ui.detail.rankHits
import androidx.compose.material3.Surface
import com.mangamanhwa.app.ui.detail.RECOMMENDED_TAG
import com.mangamanhwa.app.ui.detail.SourceHit
import com.mangamanhwa.app.ui.detail.WorkRef
import com.mangamanhwa.app.ui.detail.coverageTag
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
 * Etapa C.2 vista como en el móvil: "Buscar en otras fuentes" con lo que tiene cada candidata antes de
 * elegirla (§19) y "Fuentes de esta obra" (§9). Con -Dscreenshots=/carpeta guarda capturas.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class C2ScreensTest {
    @get:Rule val rule = createComposeRule()

    private val outDir = System.getProperty("screenshots")?.let { File(it).apply { mkdirs() } }

    private fun shot(name: String) {
        rule.waitForIdle()
        val dir = outDir ?: return
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun story(range: IntRange, lang: String = "es") = range.map { Chapter("c$it-$lang", "s", "$it", null, null, lang, listOf("g"), 0, null) }
    private fun notice(n: Int) = Chapter("n$n", "s", "$n", null, "Aviso", "es", listOf("g"), 0, null)
    private val now = System.currentTimeMillis()
    private fun counted(list: List<Chapter>) = CoverageState.Counted(Coverage.of(list), now - 5 * 60_000)

    private fun hit(id: String, source: String, title: String = "Latna Saga: Return of the Sword") =
        SourceHit(Manga(id, title, null, "", null, null, "ko", emptyList(), emptyList(), sourceName = source), source, exact = true)

    @Test fun searchShowsCoverageOfEachCandidateBeforePicking() {
        val hits = listOf(hit("ext:1:a", "Fuente A"), hit("ext:2:b", "Fuente B"), hit("ext:3:c", "Fuente C"), hit("ext:4:d", "Fuente D"))
        val coverage = mapOf(
            "md-active" to counted(story(1..60)),
            "ext:1:a" to counted(story(1..80) + (81..83).map(::notice)),
            "ext:2:b" to counted(story(1..120) - story(40..42).toSet()),
            "ext:3:c" to CoverageState.Checking,
            "ext:4:d" to CoverageState.TimedOut(now),
        )
        var picked: SourceHit? = null
        // "Comprobando" lleva un indicador que no para: el reloj se avanza a mano.
        rule.mainClock.autoAdvance = false
        rule.setContent {
            MaterialTheme {
                Surface {
                    // El contenido del diálogo (el campo de texto del diálogo no se deja probar aquí).
                    val facts = hits.associate { it.manga.id to CandidateFacts(WorkFormat.MANHWA) }
                    val ranked = rankHits(hits, coverage, next = 101.0, activeRef = "md-active", currentTitle = "Latna Saga: Return of the Sword", facts = facts)
                    CandidateList(ranked, coverage, 101.0, "md-active", "MangaDex", searching = false, progress = null, failed = emptyList(), onPick = { picked = it }, onCheck = {})
                }
            }
        }
        rule.mainClock.advanceTimeBy(500)
        // Sin elegir ninguna se ve cuántos tiene cada una, y la mejor de las comprobadas destacada.
        rule.onNodeWithText("117 capítulos de la historia · último 120").assertIsDisplayed()
        rule.onNodeWithText("80 capítulos de la historia · último 80").assertIsDisplayed()
        rule.onNodeWithText("Comprobando capítulos…").assertIsDisplayed()
        rule.onNodeWithText("No respondió a tiempo: no se sabe cuántos tiene").assertIsDisplayed()
        rule.onNodeWithText("Mejor comprobada").assertIsDisplayed()
        rule.onAllNodesWithTag(RECOMMENDED_TAG, useUnmergedTree = true).assertCountEquals(1)
        rule.onNodeWithText("Tiene tu siguiente capítulo (101)").assertIsDisplayed()
        rule.onNodeWithText("Tu fuente actual (MangaDex): 60 capítulos de la historia · último 60").assertIsDisplayed()
        assertEquals("nada se vincula solo", null, picked)
        shot("c2_buscar_fuentes")
    }

    @Test fun comparatorListsLinkedSourcesAndSwitchesWithoutSearching() {
        val refs = listOf(
            WorkRef("MangaDex", "md-1", active = true),
            WorkRef("Fuente B", "ext:2:b", active = false),
            WorkRef("Fuente vieja", "ext:9:z", active = false, installed = false),
        )
        val coverage = mapOf(
            "md-1" to counted(story(1..60) + notice(61)),
            "ext:2:b" to counted(story(1..118, "es-la")),
            "ext:9:z" to counted(story(1..40)),
        )
        var used: WorkRef? = null
        rule.setContent {
            MaterialTheme {
                ComparatorDialog(
                    refs = refs,
                    coverage = coverage,
                    next = 61.0,
                    onCheck = {},
                    onUse = { used = it },
                    onRefresh = {},
                    onSearchOthers = {},
                    onDismiss = {},
                )
            }
        }
        rule.onNodeWithText("Activa").assertIsDisplayed()
        rule.onNodeWithText("Recomendada").assertIsDisplayed()
        // La activa (el 61 es un aviso: no cuenta) y la desinstalada no lo tienen.
        rule.onAllNodesWithText("No tiene tu siguiente capítulo (61)").assertCountEquals(2)
        rule.onNodeWithText("Tiene tu siguiente capítulo (61)").assertIsDisplayed()
        rule.onNodeWithText("Extensión no instalada: se muestra lo último que se supo.").assertIsDisplayed()
        shot("c2_fuentes_de_la_obra")
        rule.onNodeWithText("Leer en esta fuente").performClick()
        assertEquals("ext:2:b", used?.ref)
        assertTrue(rule.onAllNodesWithTag(coverageTag("md-1")).fetchSemanticsNodes().isNotEmpty())
    }

    /**
     * Auditoría v1.0.62 (P0): «El mejor de la academia» como novela de 211 capítulos salió recomendada
     * para el manhwa. La novela se ve descartada (no se puede elegir) y la recomendada es la confirmada.
     */
    @Test fun novelWithMoreChaptersIsNeverRecommended() {
        val hits = listOf(
            hit("ext:1:novel", "Fuente N", "El mejor de la academia"),
            hit("ext:2:manhwa", "Fuente M", "El mejor de la academia"),
            hit("ext:3:otro", "Fuente O", "El mejor de la academia"),
        )
        val coverage = mapOf(
            "ext:1:novel" to counted(story(1..211)),
            "ext:2:manhwa" to counted(story(1..70)),
            "ext:3:otro" to counted(story(1..90)),
        )
        val facts = mapOf(
            "ext:1:novel" to CandidateFacts(WorkFormat.INCOMPATIBLE),
            "ext:2:manhwa" to CandidateFacts(WorkFormat.MANHWA),
            // Sin comprobar el formato: pendiente de confirmar, aunque tenga más que la confirmada.
            "ext:3:otro" to CandidateFacts(null),
        )
        var picked: SourceHit? = null
        val ranked = rankHits(hits, coverage, next = 71.0, activeRef = null, currentTitle = "El mejor de la academia", facts = facts, workFormat = WorkFormat.MANHWA)
        assertEquals("ext:2:manhwa", ranked.recommendation.best)
        assertEquals(listOf("ext:2:manhwa", "ext:3:otro", "ext:1:novel"), ranked.hits.map { it.manga.id })
        rule.setContent {
            MaterialTheme { Surface { CandidateList(ranked, coverage, 71.0, null, null, searching = false, progress = null, failed = emptyList(), onPick = { picked = it }, onCheck = {}) } }
        }
        rule.onNodeWithTag(eligibilityTag("ext:1:novel"), useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Formato incompatible (novela o cómic occidental): no se puede usar").assertIsDisplayed()
        rule.onNodeWithText("Formato sin comprobar: pendiente de confirmar").assertIsDisplayed()
        // La novela no muestra su recuento como opción, y tocarla no hace nada.
        rule.onAllNodesWithText("211 capítulos de la historia", substring = true).assertCountEquals(0)
        rule.onNodeWithText("Formato incompatible (novela o cómic occidental): no se puede usar").performClick()
        assertEquals(null, picked)
        shot("cc1_novela_descartada")
    }

    /** Una fuente vinculada por error (formato incompatible) se marca y se puede separar sin borrar nada. */
    @Test fun comparatorFlagsIncompatibleLinkedSourceAndOffersToDetach() {
        val refs = listOf(
            WorkRef("MangaDex", "md-1", active = true),
            WorkRef("Novelas X", "ext:5:n", active = false),
        )
        val coverage = mapOf("md-1" to counted(story(1..60)), "ext:5:n" to counted(story(1..211)))
        var detached: WorkRef? = null
        rule.setContent {
            MaterialTheme {
                ComparatorDialog(
                    refs = refs, coverage = coverage, next = 61.0,
                    onCheck = {}, onUse = {}, onRefresh = {}, onSearchOthers = {}, onDismiss = {},
                    facts = mapOf("ext:5:n" to CandidateFacts(WorkFormat.INCOMPATIBLE)),
                    workTitle = "Latna Saga", workFormat = WorkFormat.MANHWA,
                    onDetach = { detached = it },
                )
            }
        }
        rule.onNodeWithTag(eligibilityTag("ext:5:n"), useUnmergedTree = true).assertIsDisplayed()
        // La novela tiene 211 pero no es la recomendada: la activa sigue siendo la mejor confirmada.
        rule.onNodeWithText("Tu fuente actual es la mejor de las confirmadas.", substring = true).assertIsDisplayed()
        shot("cc1_fuente_mal_vinculada")
        rule.onNodeWithTag(detachTag("ext:5:n"), useUnmergedTree = true).performClick()
        assertEquals("se pide confirmación antes", null, detached)
        rule.onNodeWithText("Separar").performClick()
        assertEquals("ext:5:n", detached?.ref)
    }
}

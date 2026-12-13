package com.mangamanhwa.app

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import com.mangamanhwa.app.data.SettingsRepository
import com.mangamanhwa.app.ui.tutorials.WelcomeGate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Revisión de v1.0.89 §31 con la app entera: bienvenida en la primera instalación, que no vuelve tras
 * omitirla y reiniciar, ni tras actualizar; acceso a Tutoriales desde Inicio y desde Ajustes, y un acceso
 * de un tutorial que abre su página de Ajustes.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class TutorialAccessTest {
    @get:Rule val rule = createEmptyComposeRule()

    private val context = RuntimeEnvironment.getApplication()
    private val settings = SettingsRepository(context)

    @After fun reset() {
        WelcomeGate.testInstallTimes = null
    }

    private fun launch(installed: Long, updated: Long, seen: Boolean): ActivityScenario<MainActivity> {
        runBlocking { if (seen) settings.setWelcomeSeen() else settings.forgetWelcome() }
        WelcomeGate.testInstallTimes = installed to updated
        return ActivityScenario.launch(MainActivity::class.java)
    }

    @Test fun firstInstallShowsWelcomeOnceAndSkippingSticks() {
        val first = launch(1_000, 1_000, seen = false)
        rule.waitUntil(10_000) { runCatching { rule.onNodeWithTag("welcome").assertExists() }.isSuccess }
        rule.onNodeWithText("Tu próxima historia comienza aquí").assertExists()
        rule.onNodeWithTag("welcome_skip").performClick()
        rule.onNodeWithTag("welcome").assertDoesNotExist()
        assertEquals(true, runBlocking { settings.welcomeSeen.first() })
        first.close()
        // Se vuelve a abrir la app (misma instalación): no sale.
        val again = ActivityScenario.launch(MainActivity::class.java)
        rule.waitForIdle()
        rule.onNodeWithTag("home_tutorials").assertExists()
        rule.onNodeWithTag("welcome").assertDoesNotExist()
        again.close()
    }

    @Test fun updatingShioriDoesNotShowTheWelcome() {
        val s = launch(1_000, 5_000, seen = false)
        rule.waitForIdle()
        rule.onNodeWithTag("home_tutorials").assertExists()
        rule.onNodeWithTag("welcome").assertDoesNotExist()
        s.close()
    }

    @Test fun learnOpensTheTutorials() {
        val s = launch(2_000, 2_000, seen = false)
        rule.waitUntil(10_000) { runCatching { rule.onNodeWithTag("welcome_learn").assertExists() }.isSuccess }
        rule.onNodeWithTag("welcome_learn").performClick()
        rule.onNodeWithTag("tutorials_center").assertExists()
        s.close()
    }

    @Test fun tutorialsFromHomeAndSettingsAndActionOpensSettingsPage() {
        val s = launch(1_000, 9_000, seen = true)
        rule.waitForIdle()
        // Inicio: el birrete.
        rule.onNodeWithTag("home_tutorials").performClick()
        rule.onNodeWithTag("tutorials_center").assertExists()
        rule.onNodeWithTag("tutorials_back").performClick()
        rule.onNodeWithTag("home_tutorials").assertExists()
        // Ajustes: la primera fila.
        rule.onAllNodesWithText("Ajustes").onFirst().performClick()
        rule.onNodeWithTag("settings_tutorials").performClick()
        rule.onNodeWithTag("tutorials_center").assertExists()
        // Lector › Lectura horizontal y vertical › «Abrir Ajustes › Lector».
        rule.onNodeWithTag("tutorials_center").performScrollToNode(hasTestTag("tutorial_category_lector"))
        rule.onNodeWithTag("tutorial_category_lector").performClick()
        rule.onNodeWithTag("tutorial_topic_lector/modos").performClick()
        rule.onNodeWithTag("tutorial_topic_view").performScrollToNode(hasTestTag("tutorial_action_SETTINGS_READER"))
        rule.onNodeWithTag("tutorial_action_SETTINGS_READER").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Modo de lectura por defecto").assertExists()
        s.close()
    }
}

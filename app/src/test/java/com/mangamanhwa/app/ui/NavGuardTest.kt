package com.mangamanhwa.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.mangamanhwa.app.ui.components.NavGuard
import kotlinx.serialization.Serializable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Serializable internal data object ExploreTab
@Serializable internal data object LibraryTab
@Serializable internal data class Work(val id: String)

/**
 * Auditoría v1.0.62 §10: al pasar de Explorar a Biblioteca deprisa, un toque en la pantalla que se
 * está desvaneciendo no abre su obra; la pantalla nueva responde enseguida.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NavGuardTest {
    @get:Rule val rule = createComposeRule()

    private lateinit var nav: NavHostController
    private val opened = mutableListOf<String>()

    private fun setUp() {
        rule.setContent {
            nav = rememberNavController()
            NavHost(nav, startDestination = ExploreTab, enterTransition = NavGuard.enter, exitTransition = NavGuard.exit) {
                composable<ExploreTab> { entry ->
                    // Más abajo que la de Biblioteca: el toque solo puede caer en la pantalla que se deja.
                    Column(Modifier.padding(top = 200.dp)) { Text("Obra de Explorar", Modifier.clickable { if (NavGuard.navigate(nav, entry, Work("explorar"))) opened += "explorar" }) }
                }
                composable<LibraryTab> { entry ->
                    Column { Text("Obra de Biblioteca", Modifier.clickable { if (NavGuard.navigate(nav, entry, Work("biblioteca"))) opened += "biblioteca" }) }
                }
                composable<Work> { entry ->
                    Text("Ficha ${entry.toRoute<Work>().id}", Modifier.clickable { NavGuard.back(nav, entry) })
                }
            }
        }
        rule.waitForIdle()
    }

    @Test fun tapOnTheScreenBeingLeftDoesNotOpenItsWork() {
        setUp()
        rule.mainClock.autoAdvance = false
        rule.runOnIdle { nav.navigate(LibraryTab) }
        // A mitad del fundido las dos pantallas están dibujadas.
        rule.mainClock.advanceTimeBy(40)
        rule.onNodeWithText("Obra de Explorar").performClick()
        rule.mainClock.advanceTimeBy(40)
        assertEquals(emptyList<String>(), opened)
        assertTrue(nav.currentBackStackEntry?.destination?.route.orEmpty().contains("LibraryTab"))

        // La pantalla nueva responde sin esperar a que termine el fundido.
        rule.onNodeWithText("Obra de Biblioteca").performClick()
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertEquals(listOf("biblioteca"), opened)
        rule.onNodeWithText("Ficha biblioteca").assertExists()
    }

    @Test fun backFromAScreenThatIsNoLongerActiveDoesNothing() {
        setUp()
        rule.runOnIdle { nav.navigate(Work("x")) }
        rule.waitForIdle()
        val work = nav.currentBackStackEntry!!
        rule.runOnIdle { nav.navigate(LibraryTab) }
        rule.waitForIdle()
        // Un segundo "atrás" desde la ficha que ya no está arriba no cierra Biblioteca.
        rule.runOnIdle { assertFalse(NavGuard.back(nav, work)) }
        assertTrue(nav.currentBackStackEntry?.destination?.route.orEmpty().contains("LibraryTab"))
    }
}

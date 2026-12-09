package com.mangamanhwa.app.ui.components

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController

/**
 * Navegación rápida (auditoría v1.0.62 §10): al cambiar de pestaña, la pantalla anterior sigue
 * dibujándose un momento mientras se desvanece y podía recibir el toque, de modo que se abría una
 * obra de la pantalla que se estaba dejando. Solo la pantalla activa navega; las demás ignoran el
 * toque. No hay esperas: la pantalla nueva es la activa desde el primer instante.
 */
object NavGuard {
    /** [entry] es la pantalla activa (la de arriba de la pila). */
    fun isActive(controller: NavController, entry: NavBackStackEntry): Boolean =
        controller.currentBackStackEntry?.id == entry.id

    /** Navega a [route] solo si el toque viene de la pantalla activa. */
    fun navigate(controller: NavController, from: NavBackStackEntry, route: Any): Boolean {
        if (!isActive(controller, from)) return false
        controller.navigate(route)
        return true
    }

    /** Vuelve atrás solo desde la pantalla activa (un segundo toque en "atrás" no cierra otra). */
    fun back(controller: NavController, from: NavBackStackEntry): Boolean =
        isActive(controller, from) && controller.popBackStack()

    // Fundidos cortos (antes, los de por defecto: 700 ms con las dos pantallas encima).
    private const val ENTER_MS = 180
    private const val EXIT_MS = 90

    val enter: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = { fadeIn(tween(ENTER_MS)) }
    val exit: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = { fadeOut(tween(EXIT_MS)) }
}

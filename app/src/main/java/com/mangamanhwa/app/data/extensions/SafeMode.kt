package com.mangamanhwa.app.data.extensions

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Modo seguro: si Shiori se cierra varias veces seguidas, la siguiente vez arranca sin ejecutar ninguna
 * extensión. La biblioteca, el progreso, las descargas, los ajustes y MyAnimeList no dependen de las
 * extensiones y siguen como estaban. El usuario puede reactivar las extensiones de una en una (para dar
 * con la que falla) o salir del modo seguro.
 *
 * Cuándo se activa (al abrir la app):
 * - 3 cierres en los últimos [WINDOW_MS], o
 * - 2 cierres seguidos en los primeros [EARLY_MS] tras abrir (la app no llega ni a usarse).
 *
 * Solo cuenta los cierres que pasan por el registro de errores de Java/Kotlin; un fallo nativo (por
 * ejemplo dentro de una biblioteca .so) cierra el proceso sin avisar y no se puede contar.
 */
// commit() a propósito: se escribe justo antes de que el proceso muera o antes de cargar extensiones.
@SuppressLint("ApplySharedPref")
object SafeMode {
    const val WINDOW_MS = 15 * 60_000L
    const val EARLY_MS = 30_000L
    private const val PREFS = "modo_seguro"
    private const val KEY_CRASHES = "cierres"
    private const val KEY_ACTIVE = "activo"
    private const val KEY_REASON = "motivo"
    private const val KEY_ALLOWED = "permitidas"
    private const val KEY_SUSPECTS = "sospechosas"

    private var prefs: SharedPreferences? = null
    private val _active = MutableStateFlow(false)
    val active: StateFlow<Boolean> = _active.asStateFlow()
    private val _allowed = MutableStateFlow<Set<String>>(emptySet())
    val allowed: StateFlow<Set<String>> = _allowed.asStateFlow()

    var now: () -> Long = System::currentTimeMillis

    fun init(context: Context) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        _active.value = p.getBoolean(KEY_ACTIVE, false)
        _allowed.value = p.getStringSet(KEY_ALLOWED, emptySet()).orEmpty().toSet()
    }

    val reason: String? get() = prefs?.getString(KEY_REASON, null)

    /** Extensiones a las que se atribuyeron los últimos cierres (paquetes). */
    val suspects: List<String> get() = prefs?.getString(KEY_SUSPECTS, null)?.split(',')?.filter { it.isNotBlank() }.orEmpty()

    /**
     * Anota un cierre. Se llama desde el registro de errores justo antes de que el proceso muera, así que
     * escribe en el acto (commit). [uptimeMs]: cuánto llevaba abierta la app.
     */
    fun crashed(uptimeMs: Long, suspect: String?) {
        val p = prefs ?: return
        val list = crashes(p).filter { now() - it.first < WINDOW_MS }.takeLast(9) + (now() to uptimeMs)
        val suspects = (this.suspects + listOfNotNull(suspect)).distinct().takeLast(5)
        p.edit()
            .putString(KEY_CRASHES, list.joinToString(";") { "${it.first}:${it.second}" })
            .putString(KEY_SUSPECTS, suspects.joinToString(","))
            .commit()
    }

    /** Al abrir la app, antes de cargar las extensiones: decide si toca arrancar en modo seguro. */
    fun evaluateAtStart(): Boolean {
        val p = prefs ?: return false
        if (_active.value) return true
        val recent = crashes(p).filter { now() - it.first < WINDOW_MS }
        val loop = recent.size >= 2 && recent.takeLast(2).all { it.second < EARLY_MS }
        if (recent.size >= 3 || loop) {
            val reason = if (loop) {
                "Shiori se cerró ${recent.size} veces seguidas nada más abrirse."
            } else {
                "Shiori se cerró ${recent.size} veces en los últimos ${WINDOW_MS / 60_000} minutos."
            }
            p.edit().putBoolean(KEY_ACTIVE, true).putString(KEY_REASON, reason).remove(KEY_CRASHES)
                .putStringSet(KEY_ALLOWED, emptySet()).commit()
            _active.value = true
            _allowed.value = emptySet()
        }
        return _active.value
    }

    /** Ejecutar esta extensión aunque el modo seguro siga activo. */
    fun allow(pkg: String) {
        val p = prefs ?: return
        val set = _allowed.value + pkg
        p.edit().putStringSet(KEY_ALLOWED, set).commit()
        _allowed.value = set
    }

    fun isPaused(pkg: String): Boolean = _active.value && pkg !in _allowed.value

    /** Vuelve al funcionamiento normal (las extensiones se cargan todas). */
    fun exit() {
        val p = prefs ?: return
        p.edit().putBoolean(KEY_ACTIVE, false).remove(KEY_REASON).remove(KEY_CRASHES).remove(KEY_SUSPECTS)
            .putStringSet(KEY_ALLOWED, emptySet()).commit()
        _active.value = false
        _allowed.value = emptySet()
    }

    private fun crashes(p: SharedPreferences): List<Pair<Long, Long>> =
        p.getString(KEY_CRASHES, null).orEmpty().split(';').mapNotNull { item ->
            val parts = item.split(':')
            val at = parts.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
            at to (parts.getOrNull(1)?.toLongOrNull() ?: Long.MAX_VALUE)
        }
}

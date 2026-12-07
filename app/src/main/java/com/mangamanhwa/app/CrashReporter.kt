package com.mangamanhwa.app

import android.content.Context
import android.os.Build
import android.os.Looper
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.time.LocalDateTime

/**
 * Guarda el motivo de un cierre inesperado para enseñarlo al abrir la app la siguiente vez
 * (así el usuario puede copiarlo y mandarlo).
 *
 * Además, un fallo en un hilo secundario que venga del código de una extensión no cierra Shiori:
 * se anota y se ignora, porque una extensión mal hecha no debería tumbar la app entera.
 */
object CrashReporter {
    private const val FILE = "last_crash.txt"
    private const val TAG = "Shiori"

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            val fromExtension = thread !== Looper.getMainLooper().thread && error.comesFromExtension()
            runCatching { save(app, thread, error, survived = fromExtension) }
            if (fromExtension) {
                Log.w(TAG, "Fallo de una extensión ignorado en ${thread.name}", error)
            } else {
                previous?.uncaughtException(thread, error)
            }
        }
    }

    /** El informe del último cierre, o null si no hubo ninguno. */
    fun pending(context: Context): String? =
        runCatching { File(context.filesDir, FILE).takeIf { it.exists() }?.readText() }.getOrNull()

    fun clear(context: Context) {
        runCatching { File(context.filesDir, FILE).delete() }
    }

    private fun save(context: Context, thread: Thread, error: Throwable, survived: Boolean) {
        // Un fallo ignorado de una extensión no sustituye al informe de un cierre de verdad.
        val file = File(context.filesDir, FILE)
        if (survived && file.exists()) return
        val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
        file.writeText(
            buildString {
                appendLine("Shiori ${BuildConfig.VERSION_NAME} · Android ${Build.VERSION.RELEASE} (${Build.MODEL})")
                appendLine(LocalDateTime.now().toString().take(19) + " · hilo " + thread.name)
                if (survived) appendLine("(Fallo de una extensión; Shiori siguió abierta)")
                append(trace.take(12_000))
            },
        )
    }

    private fun Throwable.comesFromExtension(): Boolean {
        if (this is OutOfMemoryError) return false
        var e: Throwable? = this
        var depth = 0
        while (e != null && depth < 8) {
            if (e.stackTrace.any { frame -> EXTENSION_PACKAGES.any { frame.className.startsWith(it) } }) return true
            e = e.cause
            depth++
        }
        return false
    }

    /** Paquetes del código de las extensiones (no de Shiori ni de la parte de Mihon incluida en ella). */
    private val EXTENSION_PACKAGES = listOf("eu.kanade.tachiyomi.extension.", "eu.kanade.tachiyomi.multisrc.", "keiyoushi.")
}

package com.mangamanhwa.app

import android.content.Context
import android.os.Build
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.mangamanhwa.app.data.extensions.ExtensionHealth
import com.mangamanhwa.app.data.extensions.SafeMode
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.time.LocalDateTime

/**
 * Guarda el motivo de un cierre inesperado para enseñarlo al abrir la app la siguiente vez
 * (así el usuario puede copiarlo y mandarlo), y cuenta los cierres para el [SafeMode].
 *
 * Contención: un fallo en un hilo secundario que se puede atribuir a una extensión concreta no cierra
 * Shiori: se anota en el estado de esa extensión (una incompatibilidad la desactiva sola) y el hilo
 * termina. Solo se contienen excepciones, LinkageError y StackOverflowError; los errores graves de la
 * máquina virtual (falta de memoria, etc.) y cualquier fallo del hilo principal cierran la app como
 * siempre, porque después el estado de la app no sería fiable.
 */
object CrashReporter {
    private const val FILE = "last_crash.txt"
    private const val TAG = "Shiori"
    private val started = SystemClock.elapsedRealtime()

    /** Atribuye un error a una extensión (paquete) y lo anota en su estado. Lo pone la app al arrancar. */
    @Volatile
    var extensions: ExtensionHooks? = null

    interface ExtensionHooks {
        fun ownerOf(error: Throwable): String?
        /** Anota el fallo de la extensión [pkg]; [sync]: escribir ya (el proceso va a cerrarse). */
        fun record(pkg: String, error: Throwable, sync: Boolean)
    }

    /**
     * Instala el registro de cierres. Si ya estaba instalado (en el móvil no pasa: se llama una vez por
     * proceso; en las pruebas, cada app nueva lo vuelve a llamar), sustituye al anterior en vez de envolverlo:
     * envuelto, un mismo cierre se anotaba una vez por cada instalación (M3 §4) y podía activar solo el modo
     * seguro.
     */
    fun install(context: Context) {
        val current = Thread.getDefaultUncaughtExceptionHandler()
        val previous = if (current is Handler) current.previous else current
        Thread.setDefaultUncaughtExceptionHandler(Handler(context.applicationContext, previous))
    }

    private class Handler(private val app: Context, val previous: Thread.UncaughtExceptionHandler?) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(thread: Thread, error: Throwable) {
            val hooks = extensions
            val owner = runCatching { hooks?.ownerOf(error) }.getOrNull()
            val contained = owner != null && thread !== Looper.getMainLooper().thread && containable(error)
            runCatching { hooks?.takeIf { owner != null }?.record(owner!!, error, sync = !contained) }
            runCatching { save(app, thread, error, survived = contained, owner = owner) }
            if (contained) {
                Log.w(TAG, "Fallo de la extensión $owner contenido en ${thread.name}", error)
            } else {
                runCatching { SafeMode.crashed(SystemClock.elapsedRealtime() - started, owner) }
                previous?.uncaughtException(thread, error)
            }
        }
    }

    /** Lo que se puede dejar atrás sin cerrar la app (si viene de una extensión y no del hilo principal). */
    fun containable(error: Throwable): Boolean =
        error is Exception || error is LinkageError || error is StackOverflowError

    /** El informe del último cierre, o null si no hubo ninguno. */
    fun pending(context: Context): String? =
        runCatching { File(context.filesDir, FILE).takeIf { it.exists() }?.readText() }.getOrNull()

    fun clear(context: Context) {
        runCatching { File(context.filesDir, FILE).delete() }
    }

    private fun save(context: Context, thread: Thread, error: Throwable, survived: Boolean, owner: String?) {
        // Un fallo contenido de una extensión no sustituye al informe de un cierre de verdad.
        val file = File(context.filesDir, FILE)
        if (survived && file.exists()) return
        val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
        file.writeText(
            buildString {
                appendLine("Shiori ${BuildConfig.VERSION_NAME} · Android ${Build.VERSION.RELEASE} (${Build.MODEL})")
                appendLine(LocalDateTime.now().toString().take(19) + " · hilo " + thread.name)
                owner?.let { appendLine("Extensión: $it") }
                if (survived) appendLine("(Fallo de una extensión; Shiori siguió abierta)")
                append(ExtensionHealth.sanitize(trace).take(12_000))
            },
        )
    }
}

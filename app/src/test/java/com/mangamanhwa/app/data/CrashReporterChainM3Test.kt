package com.mangamanhwa.app.data

import com.mangamanhwa.app.CrashReporter
import com.mangamanhwa.app.data.extensions.SafeMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * M3 §4, investigación de `ExtensionStabilityTest.oldOrLateCrashesDoNotStartSafeMode` (fallo intermitente
 * en la suite completa de M2). En las pruebas, cada una crea de nuevo la app (Robolectric) y
 * `CrashReporter.install` se ejecuta otra vez en el mismo proceso. Estas pruebas comprueban que un cierre
 * cuenta una sola vez aunque se haya instalado varias veces y muestran por qué una excepción suelta de un
 * hilo que dejó otra prueba basta para activar el modo seguro en esa prueba.
 */
@RunWith(RobolectricTestRunner::class)
class CrashReporterChainM3Test {
    private val context = RuntimeEnvironment.getApplication()
    private var clock = 5_000_000L
    private lateinit var original: Thread.UncaughtExceptionHandler
    private val reachedBase = java.util.concurrent.atomic.AtomicInteger()

    @Before fun setUp() {
        original = Thread.getDefaultUncaughtExceptionHandler()!!
        // Base que no hace nada (en vez del manejador de la JVM), para poder lanzar el «cierre» en la prueba.
        Thread.setDefaultUncaughtExceptionHandler { _, _ -> reachedBase.incrementAndGet() }
        SafeMode.now = { clock }
        SafeMode.init(context)
        SafeMode.exit()
    }

    @After fun tearDown() {
        Thread.setDefaultUncaughtExceptionHandler(original)
        SafeMode.exit()
        SafeMode.now = System::currentTimeMillis
        CrashReporter.clear(context)
    }

    private fun crashes(): Int =
        context.getSharedPreferences("modo_seguro", android.content.Context.MODE_PRIVATE).getString("cierres", null)
            ?.split(';')?.count { it.isNotBlank() } ?: 0

    private fun uncaught() {
        val thread = Thread { }
        Thread.getDefaultUncaughtExceptionHandler()!!.uncaughtException(thread, IllegalStateException("prueba"))
    }

    /** Instalado varias veces (como hacen las pruebas, una por cada app): un cierre cuenta una sola vez. */
    @Test fun aCrashCountsOnceEvenIfInstalledSeveralTimes() {
        repeat(4) { CrashReporter.install(context) }
        uncaught()
        assertEquals(1, crashes())
        // La cadena llega una vez al manejador anterior (el del sistema, que cierra el proceso en el móvil).
        assertEquals(1, reachedBase.get())
        assertFalse(SafeMode.evaluateAtStart())
    }

    /**
     * El mecanismo del fallo intermitente: dos cierres anotados por la propia prueba y una excepción no
     * capturada de cualquier hilo mientras dura → tres cierres recientes → modo seguro. No prueba que esto
     * pasara en la ejecución que falló (no quedó traza), solo que basta con una excepción suelta.
     */
    @Test fun oneStrayUncaughtExceptionIsEnoughToReachThreeCrashes() {
        CrashReporter.install(context)
        SafeMode.crashed(600_000, null); clock += 1_000
        SafeMode.crashed(600_000, null); clock += 1_000
        uncaught()
        assertEquals(3, crashes())
        assertTrue(SafeMode.evaluateAtStart())
        assertTrue(CrashReporter.pending(context)!!.contains("prueba"))
    }
}

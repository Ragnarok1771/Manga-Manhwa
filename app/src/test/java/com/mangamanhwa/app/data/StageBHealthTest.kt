package com.mangamanhwa.app.data

import com.mangamanhwa.app.data.extensions.ExtIdentity
import com.mangamanhwa.app.data.extensions.ExtOp
import com.mangamanhwa.app.data.extensions.ExtState
import com.mangamanhwa.app.data.extensions.ExtensionHealth
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.io.IOException

/**
 * Correcciones de cierre de la etapa B: una extensión que funciona en una operación pero falla en otra
 * no se da por inoperativa («Operativa con fallos»), y vuelve a «Operativa» cuando esa operación sale bien.
 */
@RunWith(RobolectricTestRunner::class)
class StageBHealthTest {
    private val context = RuntimeEnvironment.getApplication()
    private var clock = 10_000_000L
    private lateinit var file: File
    private val ext = ExtIdentity("eu.kanade.tachiyomi.extension.es.prueba", "Prueba", "1.4.9", 9)

    private fun health() = ExtensionHealth(file, "1.0.57", now = { clock }, writer = { it.run() })

    @Before fun setUp() { file = File(context.filesDir, "estado-bc.json").also { it.delete() } }
    @After fun tearDown() { file.delete() }

    @Test fun aSingleFailingOperationIsPartialNotBroken() {
        val h = health()
        h.success(ext, 1, ExtOp.SEARCH)
        clock += 60_000
        val failed = h.failure(ext, 1, ExtOp.CHAPTERS, IOException("La fuente no pudo leer los capítulos"))
        assertEquals(ExtState.PARTIAL, failed.state)
        assertFalse(failed.state.problem)
        assertEquals(ExtOp.CHAPTERS, failed.operation)
        // Otra búsqueda bien: sigue «con fallos» (los capítulos aún no se han vuelto a probar).
        clock += 60_000
        h.success(ext, 1, ExtOp.SEARCH)
        assertEquals(ExtState.PARTIAL, h.record(ext.pkg)!!.state)
        // Los capítulos salen bien: operativa.
        clock += 60_000
        h.success(ext, 1, ExtOp.CHAPTERS)
        assertEquals(ExtState.OK, h.record(ext.pkg)!!.state)
    }

    @Test fun withoutAnyRecentSuccessItIsAnError() {
        val h = health()
        val failed = h.failure(ext, 1, ExtOp.CHAPTERS, IOException("La fuente no pudo leer los capítulos"))
        assertEquals(ExtState.CHAPTERS_ERROR, failed.state)
        // Un éxito de hace más de 3 días no cuenta.
        h.success(ext, 1, ExtOp.SEARCH)
        clock += 4 * 24 * 60 * 60_000L
        assertEquals(ExtState.CHAPTERS_ERROR, h.failure(ext, 1, ExtOp.CHAPTERS, IOException("x")).state)
    }

    @Test fun connectionProblemsAreNotHiddenAsPartial() {
        val h = health()
        h.success(ext, 1, ExtOp.SEARCH)
        val failed = h.failure(ext, 1, ExtOp.CHAPTERS, java.net.SocketTimeoutException("timeout"))
        assertEquals(ExtState.TIMEOUT, failed.state)
    }
}

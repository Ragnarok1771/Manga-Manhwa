package com.mangamanhwa.app

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.mangamanhwa.app.ui.detail.EndedUnmarkedCard
import com.mangamanhwa.app.ui.reader.EndOfferBanner
import com.mangamanhwa.app.ui.reader.FrameStats
import com.mangamanhwa.app.ui.reader.ReaderMetrics
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Fase previa a M1 vista como en el móvil: capítulos terminados sin marcar (ficha), aviso del lector
 * cuando faltaron páginas y la sección de fluidez del diagnóstico (con datos de ejemplo de la prueba,
 * no medidos en un teléfono). Con -Dscreenshots=/carpeta guarda capturas.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class PreM1ScreensTest {
    @get:Rule val rule = createComposeRule()

    private val outDir = System.getProperty("screenshots")?.let { File(it).apply { mkdirs() } }

    private fun shot(name: String) {
        rule.waitForIdle()
        val dir = outDir ?: return
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun endedButUnmarkedChaptersCard() {
        var marked = 0
        rule.setContent { MaterialTheme { Surface { Column { EndedUnmarkedCard(3, onMark = { marked++ }, onLater = {}) } } } }
        shot("previa-1-capitulos-terminados-sin-marcar")
        rule.onNodeWithText("Marcarlos como leídos").performClick()
        assertEquals(1, marked)
    }

    @Test fun endOfferWhenPagesFailed() {
        rule.setContent {
            MaterialTheme {
                Box(Modifier.background(Color.Black).padding(16.dp)) {
                    EndOfferBanner(onMark = {}, onDismiss = {}, reason = "2 páginas no cargaron.")
                }
            }
        }
        rule.onNodeWithText("2 páginas no cargaron.", substring = true).assertExists()
        shot("previa-2-aviso-paginas-que-faltaron")
    }

    @Test fun smoothnessDiagnosis() {
        val m = ReaderMetrics()
        val mb = 1024L * 1024
        m.markStart(ReaderMetrics.RuntimeSnapshot(60 * mb, gcCount = 40, gcBlockingCount = 0, gcTimeMs = 300))
        repeat(12) { m.transition(400) }
        listOf(120L, 90L, 300L, 60L).zip(listOf("disco (caché)", "memoria", "red", "disco (descarga)")).forEach { (ms, o) -> m.pageShown(ms, o) }
        m.frames.budgetMs = 1000.0 / 120
        repeat(950) { m.frames.add(6.5) }
        repeat(40) { m.frames.add(19.0, FrameStats.Context(visibleLoading = true)) }
        repeat(10) { m.frames.add(55.0, FrameStats.Context(prefetching = true)) }
        val text = m.describe(
            120 * mb, 250 * mb, 90 * mb, 512 * mb,
            now = ReaderMetrics.RuntimeSnapshot(140 * mb, 70, 1, 520, 48 * mb, 102 * mb, thermal = 0),
        )
        rule.setContent {
            MaterialTheme {
                Surface {
                    Column(Modifier.fillMaxWidth().padding(24.dp).verticalScroll(rememberScrollState())) {
                        Text("Calidad de la página", style = MaterialTheme.typography.headlineSmall)
                        Text(text, Modifier.padding(top = 16.dp))
                    }
                }
            }
        }
        rule.onNodeWithText("Con tirón: 50", substring = true).assertExists()
        shot("previa-3-diagnostico-fluidez-ejemplo")
    }
}

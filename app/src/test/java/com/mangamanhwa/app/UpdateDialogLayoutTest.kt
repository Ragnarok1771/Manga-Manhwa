package com.mangamanhwa.app

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.mangamanhwa.app.ui.update.UpdateActions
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
 * Distribución de los botones del aviso de actualización: mismo ancho, texto alineado a la izquierda,
 * el mismo espacio entre ellos y sin moverse al empezar la descarga. En pantalla estrecha y con el
 * texto grande. Con -Dscreenshots=<carpeta> guarda capturas para revisarlas a ojo.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w320dp-h640dp-xhdpi")
class UpdateDialogLayoutTest {
    @get:Rule val rule = createComposeRule()

    private val outDir = System.getProperty("screenshots")?.let { File(it).apply { mkdirs() } }

    private fun check(fontScale: Float, name: String) {
        val downloading = mutableStateOf(false)
        // Tamaño de letra del sistema (Ajustes de Android → Tamaño de fuente).
        org.robolectric.RuntimeEnvironment.setFontScale(fontScale)
        rule.setContent {
            run {
                MaterialTheme {
                    AlertDialog(
                        onDismissRequest = {},
                        title = { Text("Nueva versión disponible") },
                        text = {
                            Column {
                                Text("Versión v1.0.49 (tienes 1.0.47).")
                                androidx.compose.foundation.layout.Spacer(Modifier.height(20.dp))
                                UpdateActions(downloading.value, enabled = !downloading.value, onUpdate = {}, onLater = {}, onSkip = {})
                            }
                        },
                        confirmButton = {},
                    )
                }
            }
        }
        val tags = listOf("update_now", "update_later", "update_skip")
        fun bounds() = tags.map { rule.onNodeWithTag(it).getBoundsInRoot() }
        val before = bounds()
        // Mismo ancho, mismo borde izquierdo, misma altura (al menos 48 dp) y el mismo espacio entre ellos.
        assertEquals(1, before.map { it.left }.distinct().size)
        assertEquals(1, before.map { it.right }.distinct().size)
        before.forEach { assertTrue(it.bottom - it.top >= 48.dp) }
        assertEquals(before[1].top - before[0].bottom, before[2].top - before[1].bottom)
        // Los textos empiezan en el mismo sitio (alineados a la izquierda) y caben enteros.
        val texts = listOf("Actualizar ahora", "Más tarde", "Omitir esta versión").map { rule.onNodeWithText(it).getBoundsInRoot() }
        assertEquals(1, texts.map { it.left }.distinct().size)
        texts.zip(before).forEach { (t, b) -> assertTrue(t.right <= b.right && t.left >= b.left) }
        save("$name-antes")

        // Al empezar la descarga, ningún botón se mueve.
        downloading.value = true
        rule.waitForIdle()
        assertEquals(before, bounds())
        rule.onNodeWithText("Descargando…").assertExists()
        save("$name-descargando")
    }

    private fun save(name: String) {
        val dir = outDir ?: return
        val image = rule.onNode(isDialog()).captureToImage().asAndroidBitmap()
        File(dir, "aviso-$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun normalText() = check(1f, "texto-normal")

    @Test fun largeText() = check(1.6f, "texto-grande")
}

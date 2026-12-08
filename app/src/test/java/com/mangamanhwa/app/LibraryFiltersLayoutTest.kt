package com.mangamanhwa.app

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.mangamanhwa.app.data.ReadingStatus
import com.mangamanhwa.app.ui.library.LibraryFilterBar
import com.mangamanhwa.app.ui.library.LibraryFilters
import com.mangamanhwa.app.ui.library.LibrarySort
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
 * Filtros de la biblioteca en dos filas: estado y formato a partes iguales, el orden a todo el ancho
 * y nada fuera de la pantalla (sin desplazamiento lateral). En pantalla estrecha y con letra grande.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w320dp-h640dp-xhdpi")
class LibraryFiltersLayoutTest {
    @get:Rule val rule = createComposeRule()

    private val outDir = System.getProperty("screenshots")?.let { File(it).apply { mkdirs() } }

    private fun check(fontScale: Float, name: String) {
        org.robolectric.RuntimeEnvironment.setFontScale(fontScale)
        val filters = mutableStateOf(LibraryFilters())
        rule.setContent {
            MaterialTheme {
                Surface {
                    Box(Modifier.padding(horizontal = 12.dp).testTag("bar")) {
                        LibraryFilterBar(
                            filters = filters.value,
                            statusOrder = ReadingStatus.DEFAULT_ORDER,
                            onStatus = { filters.value = filters.value.copy(status = it) },
                            onKind = {},
                            onSort = { filters.value = filters.value.copy(sort = it) },
                        )
                    }
                }
            }
        }
        val bar = rule.onNodeWithTag("bar").getBoundsInRoot()
        val status = rule.onNodeWithTag("filter_status").getBoundsInRoot()
        val kind = rule.onNodeWithTag("filter_kind").getBoundsInRoot()
        val sort = rule.onNodeWithTag("filter_sort").getBoundsInRoot()
        // Fila 1: estado a la izquierda, formato a la derecha, mismo ancho y misma altura.
        assertEquals(bar.left, status.left)
        assertEquals(bar.right, kind.right)
        assertEquals((status.right - status.left).value, (kind.right - kind.left).value, 0.5f)
        assertEquals(status.top, kind.top)
        assertEquals(status.bottom, kind.bottom)
        // Fila 2: el orden debajo, a todo el ancho.
        assertTrue(sort.top >= status.bottom)
        assertEquals(bar.left, sort.left)
        assertEquals(bar.right, sort.right)
        // Todo dentro de la pantalla (320 dp) y los textos dentro de su selector.
        assertTrue(bar.right <= 320.dp)
        listOf("Todos los estados" to status, "Todos los formatos" to kind, "Actualizados recientemente" to sort).forEach { (text, box) ->
            val t = rule.onNodeWithText(text).getBoundsInRoot()
            assertTrue(text, t.left >= box.left && t.right <= box.right && t.top >= box.top && t.bottom <= box.bottom)
        }
        // El texto del orden va centrado.
        val sortText = rule.onNodeWithText("Actualizados recientemente").getBoundsInRoot()
        assertEquals(((sort.left + sort.right) / 2).value, ((sortText.left + sortText.right) / 2).value, 16f)
        save("$name-por-defecto")

        // Con un estado elegido y otro orden, nada se mueve de fila.
        filters.value = LibraryFilters(status = ReadingStatus.PLANNED, sort = LibrarySort.TITLE)
        rule.waitForIdle()
        assertEquals(status.left, rule.onNodeWithTag("filter_status").getBoundsInRoot().left)
        assertEquals(sort.left, rule.onNodeWithTag("filter_sort").getBoundsInRoot().left)
        save("$name-elegidos")
    }

    private fun save(name: String) {
        val dir = outDir ?: return
        val image = rule.onNodeWithTag("bar").captureToImage().asAndroidBitmap()
        File(dir, "filtros-$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun normalText() = check(1f, "texto-normal")

    @Test fun largeText() = check(1.6f, "texto-grande")
}

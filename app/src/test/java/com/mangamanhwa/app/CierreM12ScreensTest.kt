package com.mangamanhwa.app

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.mangamanhwa.app.data.Chapter
import com.mangamanhwa.app.data.Manga
import com.mangamanhwa.app.data.download.AutoDownloadMode
import com.mangamanhwa.app.data.download.AutoDownloadPlan
import com.mangamanhwa.app.ui.detail.AutoConfirm
import com.mangamanhwa.app.ui.detail.AutoDownloadConfirmDialog
import com.mangamanhwa.app.ui.detail.ChaptersHeader
import com.mangamanhwa.app.ui.detail.DetailState
import com.mangamanhwa.app.ui.downloads.DeleteAllDownloadsDialog
import com.mangamanhwa.app.ui.downloads.DeleteWorkDownloadsDialog
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Cierre de M1.2: los diálogos nuevos (borrar las descargas de una obra o todas, activar la descarga
 * automática con lo borrado antes) y el aviso de lista guardada en la ficha, vistos como en el móvil.
 * Datos inventados. Con -Dscreenshots=/carpeta guarda capturas (en el ordenador, no del teléfono).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class CierreM12ScreensTest {
    @get:Rule val rule = createComposeRule()

    private val outDir = System.getProperty("screenshots")?.let { File(it).apply { mkdirs() } }

    private fun shot(name: String) {
        rule.waitForIdle()
        val dir = outDir ?: return
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun deletingAWorkOffersToDisableItsAutoDownloadCheckedByDefault() {
        val confirmed = mutableListOf<Boolean>()
        rule.setContent {
            MaterialTheme {
                DeleteWorkDownloadsDialog(
                    title = "Espadas de Ceniza", downloaded = 42, queued = 3, bytes = 612L * 1024 * 1024, autoOn = true,
                    onConfirm = { confirmed += it }, onDismiss = {}, autoQueued = 3,
                )
            }
        }
        rule.onNodeWithText("Se borrarán 42 capítulos descargados y se quitarán 3 capítulos de la cola", substring = true).assertExists()
        rule.onNodeWithText("Se liberarán", substring = true).assertExists()
        rule.onNodeWithText("Tu progreso, los capítulos leídos, la Biblioteca, el historial y MyAnimeList se conservan.").assertExists()
        rule.onNodeWithTag("delete-disable-auto").assertIsOn()
        rule.onNodeWithText("No se descargará nada más de esta obra", substring = true).assertExists()
        shot("cierre-m1-2-borrar-obra-desactivar")
        // Sin desactivar: se explica que lo publicado después sí se baja.
        rule.onNodeWithTag("delete-disable-auto").performClick()
        rule.onNodeWithTag("delete-disable-auto").assertIsOff()
        rule.onNodeWithText("Seguirá activada", substring = true).assertExists()
        shot("cierre-m1-2-borrar-obra-conservar")
        rule.onNodeWithText("Borrar").performClick()
        rule.onNodeWithTag("delete-disable-auto").performClick()
        rule.onNodeWithText("Borrar").performClick()
        assertEquals(listOf(false, true), confirmed)
    }

    @Test fun aWorkWithoutAutoDownloadHasNoOption() {
        var confirmed: Boolean? = null
        rule.setContent {
            MaterialTheme {
                DeleteWorkDownloadsDialog("Obra de prueba", 5, 0, 0, autoOn = false, onConfirm = { confirmed = it }, onDismiss = {})
            }
        }
        rule.onNodeWithTag("delete-disable-auto").assertDoesNotExist()
        rule.onNodeWithText("Borrar").performClick()
        assertEquals(false, confirmed)
    }

    @Test fun deletingEverythingSaysHowManyAutoWorksAreAffected() {
        var confirmed: Boolean? = null
        rule.setContent {
            MaterialTheme {
                DeleteAllDownloadsDialog(
                    downloaded = 130, queued = 12, works = 7, bytes = 2L * 1024 * 1024 * 1024, autoWorks = 3,
                    onConfirm = { confirmed = it }, onDismiss = {},
                )
            }
        }
        rule.onNodeWithText("Se borrarán 130 capítulos de 7 obras", substring = true).assertExists()
        rule.onNodeWithText("ni la caché temporal de imágenes", substring = true).assertExists()
        rule.onNodeWithText("Desactivar también la descarga automática de 3 obras").assertExists()
        rule.onNodeWithTag("delete-disable-auto").assertIsOn()
        rule.onNodeWithText("Las demás obras con descarga automática no cambian", substring = true).assertExists()
        shot("cierre-m1-2-borrar-todo")
        rule.onNodeWithText("Borrar todo").performClick()
        assertEquals(true, confirmed)
    }

    /** Activar con capítulos borrados antes: el desglose y «Permitir volver a descargar capítulos eliminados». */
    @Test fun activatingWithDeletedChaptersShowsTheBreakdownAndTheRecoverOption() {
        val chapters = (1..60).map { Chapter("c$it", "m", "$it", null, null, "es", listOf("g"), 20, null) }
        val read = (1..20).map { "c$it" }.toSet()
        val deleted = (15..40).map { "c$it" }.toSet()
        val downloaded = (41..45).map { Chapter("c$it", "m", "$it", null, null, "es", listOf("g"), 20, null) }
        val previews = AutoDownloadMode.entries.flatMap { m ->
            listOf(false, true).map { r ->
                (m to r) to AutoDownloadPlan.breakdown(
                    chapters, m, completedIds = read, present = downloaded, presentDone = downloaded.mapTo(HashSet()) { it.id },
                    excluded = deleted, recoverExcluded = r,
                )
            }
        }.toMap()
        val modes = mutableListOf<AutoDownloadMode>()
        rule.setContent {
            var confirm by remember {
                mutableStateOf(
                    AutoConfirm(
                        previews = previews, generalMode = AutoDownloadMode.PENDING, mode = AutoDownloadMode.PENDING,
                        excludedCount = deleted.size, recover = true, wifiOnly = true, inLibrary = true, title = "Espadas de Ceniza",
                    ),
                )
            }
            MaterialTheme {
                AutoDownloadConfirmDialog(
                    confirm,
                    onMode = { modes += it; confirm = confirm.copy(mode = it) },
                    onRecover = { confirm = confirm.copy(recover = it) },
                    onConfirm = {},
                    onDismiss = {},
                )
            }
        }
        // Capítulos pendientes, recuperando: lo leído (1-20) no; lo borrado y no leído (21-40) vuelve; 41-45 ya están.
        val pendingRecover = previews[AutoDownloadMode.PENDING to true]!!
        rule.onNodeWithTag("auto-recover").assertIsOn()
        rule.onNodeWithText("Se pondrán en cola ${pendingRecover.count} capítulos ahora", substring = true).assertExists()
        rule.onNodeWithText("(${pendingRecover.recovered} de ellos los habías borrado)", substring = true).assertExists()
        rule.onNodeWithText("· Ya leídos (no se descargan con «Capítulos pendientes»): ${pendingRecover.read}").assertExists()
        rule.onNodeWithText("${deleted.size - pendingRecover.recovered} de ellos no se ponen en cola (ya leídos", substring = true).assertExists()
        shot("cierre-m1-2-activar-recuperando")
        // Sin recuperar: los borrados se cuentan aparte y no se ponen en cola.
        rule.onNodeWithTag("auto-recover").performClick()
        val pendingKeep = previews[AutoDownloadMode.PENDING to false]!!
        rule.onNodeWithText("· Borrados por ti (no se vuelven a bajar): ${pendingKeep.deleted}").assertExists()
        rule.onNodeWithText("Se pondrán en cola ${pendingKeep.count} capítulos ahora", substring = true).assertExists()
        shot("cierre-m1-2-activar-sin-recuperar")
        // Obra completa solo para esta obra.
        rule.onNodeWithText("Obra completa").performClick()
        rule.onNodeWithText("Solo para esta obra", substring = true).assertExists()
        assertEquals(listOf(AutoDownloadMode.WHOLE), modes)
        val wholeKeep = previews[AutoDownloadMode.WHOLE to false]!!
        rule.onNodeWithText("Se pondrán en cola ${wholeKeep.count} capítulos ahora", substring = true).assertExists()
        shot("cierre-m1-2-activar-obra-completa")
    }

    /** La lista guardada se ve con su fecha y «comprobando novedades»; nunca «0 capítulos» mientras carga. */
    @Test fun theSavedListIsMarkedAsSuch() {
        val manga = Manga("md1", "Obra de prueba", null, "", null, null, "ko", emptyList(), emptyList())
        val chapters = (1..40).map { Chapter("c$it", "md1", "$it", null, null, "es", listOf("g"), 20, null) }
        var state by mutableStateOf(
            DetailState(
                manga = manga, loading = false, chapters = chapters, chaptersLoading = false,
                chaptersSavedAt = System.currentTimeMillis() - 3_600_000, chaptersRefreshing = true,
            ),
        )
        rule.setContent {
            MaterialTheme { Surface { ChaptersHeader(state, onToggleOrder = {}, onLocate = {}, onDownloadedOnly = {}) } }
        }
        rule.onNodeWithText("40 capítulos en español").assertExists()
        rule.onNodeWithText("Lista guardada", substring = true).assertExists()
        rule.onNodeWithText("comprobando novedades…", substring = true).assertExists()
        shot("cierre-m1-2-ficha-lista-guardada")
        state = state.copy(chaptersRefreshing = false, chaptersRefreshError = "Sin conexión a internet.")
        rule.onNodeWithText("no se pudo comprobar si hay capítulos nuevos", substring = true).assertExists()
        shot("cierre-m1-2-ficha-lista-guardada-sin-conexion")
        state = state.copy(chaptersSavedAt = null, chaptersRefreshError = null)
        rule.onNodeWithTag("chapters-freshness").assertDoesNotExist()
        // Mientras carga sin lista: «Capítulos», no «0 capítulos».
        state = state.copy(chapters = emptyList(), chaptersLoading = true)
        rule.onNodeWithText("Capítulos").assertExists()
        rule.onNodeWithText("0 capítulos", substring = true).assertDoesNotExist()
    }
}

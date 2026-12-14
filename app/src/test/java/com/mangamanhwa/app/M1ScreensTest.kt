package com.mangamanhwa.app

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.mangamanhwa.app.data.Chapter
import com.mangamanhwa.app.data.Manga
import com.mangamanhwa.app.data.Settings
import com.mangamanhwa.app.data.SettingsRepository
import com.mangamanhwa.app.data.download.AutoDownloadMode
import com.mangamanhwa.app.data.download.DownloadEntity
import com.mangamanhwa.app.data.download.DownloadState
import com.mangamanhwa.app.ui.detail.AutoConfirm
import com.mangamanhwa.app.ui.detail.AutoDownloadConfirmDialog
import com.mangamanhwa.app.ui.detail.ChaptersHeader
import com.mangamanhwa.app.ui.detail.DetailState
import com.mangamanhwa.app.ui.downloads.QueueRow
import com.mangamanhwa.app.ui.downloads.RestoredAutoCard
import com.mangamanhwa.app.ui.settings.AutoDownloadsPage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * M1 vista como en el móvil: el botón de descarga automática de la ficha (activada y desactivada), la
 * confirmación al activarla, Ajustes › Descargas automáticas y la cola de Descargas con sus estados.
 * Con -Dscreenshots=/carpeta guarda capturas.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class M1ScreensTest {
    @get:Rule val rule = createComposeRule()

    private val outDir = System.getProperty("screenshots")?.let { File(it).apply { mkdirs() } }

    private fun shot(name: String) {
        rule.waitForIdle()
        val dir = outDir ?: return
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private val manga = Manga("md1", "Obra de prueba", null, "", null, null, "ko", emptyList(), emptyList())
    private val chapters = (1..40).map { Chapter("c$it", "md1", "$it", null, null, "es", listOf("g"), 20, null) }

    private fun state(on: Boolean) = DetailState(manga = manga, loading = false, chapters = chapters, chaptersLoading = false, autoDownload = on)

    @Test fun detailButtonShowsItsState() {
        var clicks = 0
        rule.setContent {
            MaterialTheme {
                Surface {
                    Column {
                        Text("Desactivada", Modifier.padding(start = 16.dp, top = 12.dp), style = MaterialTheme.typography.labelLarge)
                        ChaptersHeader(state(false), onToggleOrder = {}, onLocate = {}, onDownloadedOnly = {}, onAutoDownload = { clicks++ })
                        HorizontalDivider(Modifier.padding(vertical = 12.dp))
                        Text("Activada", Modifier.padding(start = 16.dp), style = MaterialTheme.typography.labelLarge)
                        ChaptersHeader(state(true), onToggleOrder = {}, onLocate = {}, onDownloadedOnly = {}, onAutoDownload = { clicks++ })
                    }
                }
            }
        }
        rule.onNodeWithContentDescription("Descarga automática desactivada. Activar").assertIsDisplayed().performClick()
        rule.onNodeWithContentDescription("Descarga automática activada. Desactivar").assertIsDisplayed()
        assertEquals(1, clicks)
        shot("m1-1-boton-ficha-desactivada-y-activada")
    }

    @Test fun confirmationBeforeABigDownload() {
        var confirmed = false
        rule.setContent {
            MaterialTheme {
                val preview = com.mangamanhwa.app.data.download.AutoDownloadPreview(
                    story = 50, incompatible = 0, downloaded = 3, queued = 0, read = 10, deleted = 0, recovered = 0,
                    toQueue = List(37) { i -> com.mangamanhwa.app.data.Chapter(id = "c$i", mangaId = "m", number = "${i + 14}", volume = null, title = null, language = "es", groups = emptyList(), pages = 10, publishedAt = null) },
                )
                AutoDownloadConfirmDialog(
                    AutoConfirm(
                        previews = mapOf((AutoDownloadMode.PENDING to false) to preview, (AutoDownloadMode.PENDING to true) to preview),
                        generalMode = AutoDownloadMode.PENDING, mode = AutoDownloadMode.PENDING, excludedCount = 0, recover = true,
                        wifiOnly = true, inLibrary = true, title = "Obra de prueba",
                    ),
                    onConfirm = { confirmed = true },
                    onDismiss = {},
                )
            }
        }
        rule.onNodeWithText("Se pondrán en cola 37 capítulos", substring = true).assertExists()
        rule.onNodeWithText("Capítulos pendientes (la general)", substring = true).assertExists()
        shot("m1-2-confirmacion-al-activar")
        rule.onNodeWithText("Activar").performClick()
        assertEquals(true, confirmed)
    }

    @Test fun settingsPage() {
        val repo = SettingsRepository(RuntimeEnvironment.getApplication())
        rule.setContent {
            MaterialTheme {
                Surface {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text("Descargas automáticas", Modifier.padding(16.dp), style = MaterialTheme.typography.titleLarge)
                        AutoDownloadsPage(Settings(), repo, null)
                    }
                }
            }
        }
        rule.onNodeWithText("Obra completa").assertExists()
        rule.onNodeWithText("Capítulos pendientes").assertExists()
        rule.onNodeWithText("Solo con Wi-Fi").assertExists()
        shot("m1-3-ajustes")
    }

    @Test fun downloadsQueueStates() {
        fun row(n: Int, state: DownloadState, auto: Boolean, done: Int = 0, error: String? = null) = DownloadEntity(
            chapterId = "c$n", mangaId = "w:1", mangaTitle = "Obra de prueba", coverUrl = null, originalLanguage = "ko",
            chapterNumber = "$n", chapterVolume = null, chapterTitle = null, language = "es", groups = "",
            publishedAt = null, state = state.name, pagesDone = done, pageCount = 20, createdAt = n.toLong(), auto = auto, error = error,
        )
        var cancelled = 0
        rule.setContent {
            MaterialTheme {
                Surface {
                    Column(Modifier.fillMaxWidth().padding(12.dp)) {
                        RestoredAutoCard(3, onStart = {}, onDecline = {})
                        Text("En cola (6)", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                        QueueRow(row(12, DownloadState.RUNNING, auto = true, done = 7), onCancel = {})
                        QueueRow(row(13, DownloadState.QUEUED, auto = true), onCancel = { cancelled++ })
                        QueueRow(row(14, DownloadState.PAUSED_NETWORK, auto = true), onCancel = {})
                        QueueRow(row(15, DownloadState.PAUSED_SPACE, auto = true), onCancel = {})
                        QueueRow(row(16, DownloadState.FAILED, auto = false, error = "La fuente no respondió."), onCancel = {})
                        QueueRow(row(17, DownloadState.QUEUED, auto = false), onCancel = {})
                    }
                }
            }
        }
        rule.onNodeWithText("Pausada: esperando conexión", substring = true).assertExists()
        rule.onNodeWithText("Pausada: falta espacio", substring = true).assertExists()
        rule.onNodeWithText("Error: La fuente no respondió.").assertExists()
        shot("m1-4-descargas-estados")
    }
}

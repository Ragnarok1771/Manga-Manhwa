package com.mangamanhwa.app.ui.library

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import com.mangamanhwa.app.data.LibraryLayout
import com.mangamanhwa.app.data.MangaRepository
import com.mangamanhwa.app.data.ReadingStatus
import com.mangamanhwa.app.data.SettingsRepository
import com.mangamanhwa.app.data.calendar.PubStatus
import com.mangamanhwa.app.data.calendar.WorkTrackingEntity
import com.mangamanhwa.app.data.download.DownloadManager
import com.mangamanhwa.app.data.extensions.ExtensionCatalog
import com.mangamanhwa.app.data.extensions.ExtensionManager
import com.mangamanhwa.app.data.extensions.ExtensionRepoClient
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.data.remote.MangaDexApi
import com.mangamanhwa.app.ui.downloads.DownloadsViewModel
import com.mangamanhwa.app.ui.theme.MangaTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * M4 §10–11 y §12 en la pantalla de verdad (pruebas 13–16 de §30): el estado de publicación en las tarjetas de la
 * cuadrícula y de la lista, el mismo dato que el filtro, «Desconocido» cuando no se sabe, independiente del estado
 * personal; y la pestaña «Colecciones» entre las cinco de la Biblioteca. Datos inventados.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
// Pantalla alta: las cinco tarjetas a la vista a la vez (la cuadrícula es perezosa).
@Config(sdk = [35], qualifiers = "w411dp-h1800dp-xxhdpi")
class LibraryPubM4Test {
    @get:Rule val rule = createComposeRule()
    private val context = RuntimeEnvironment.getApplication()
    private val outDir = System.getProperty("screenshots")?.let { File(it).apply { mkdirs() } }
    private lateinit var db: AppDatabase
    private lateinit var repository: MangaRepository
    private lateinit var settings: SettingsRepository
    private lateinit var downloads: DownloadManager
    private val now = System.currentTimeMillis()

    private fun entry(id: String, title: String, status: ReadingStatus) = LibraryEntity(
        mangaId = id, title = title, coverUrl = null, originalLanguage = "ko", status = status.name, addedAt = now, updatedAt = now,
        latestChapter = 20.0, genres = "Fantasía", sourceId = "md-$id",
    )

    @Before fun setUp() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val offline = OkHttpClient.Builder().addInterceptor { throw java.net.UnknownHostException("sin red") }.build()
        val manager = ExtensionManager(context, ExtensionRepoClient(offline, Json), offline).also { it.start() }
        withTimeout(20_000) { manager.ready.first { it } }
        downloads = DownloadManager(context, db)
        repository = MangaRepository(MangaDexApi(offline, Json), db, ExtensionCatalog(manager), downloads = downloads)
        settings = SettingsRepository(context)
        settings.setLibrarySort(LibrarySort.TITLE.name, true)
        settings.setLibraryLayout(LibraryLayout.GRID3)
        // Personal y publicación son cosas distintas: pausada por ti pero en emisión; leyendo pero finalizada…
        db.libraryDao().upsert(entry("w:a", "Arena Roja", ReadingStatus.PAUSED))
        db.libraryDao().upsert(entry("w:b", "Bosque Azul", ReadingStatus.READING))
        db.libraryDao().upsert(entry("w:c", "Cielo Gris", ReadingStatus.READING))
        db.libraryDao().upsert(entry("w:d", "Duna Verde", ReadingStatus.COMPLETED))
        db.libraryDao().upsert(entry("w:e", "Eco Blanco", ReadingStatus.PLANNED))
        db.trackingDao().upsert(
            listOf(
                WorkTrackingEntity("w:a", manualStatus = PubStatus.ONGOING.name, manualStatusAt = now),
                WorkTrackingEntity("w:b", manualStatus = PubStatus.FINISHED.name, manualStatusAt = now),
                WorkTrackingEntity("w:c", manualStatus = PubStatus.HIATUS.name, manualStatusAt = now),
                WorkTrackingEntity("w:d", manualStatus = PubStatus.ONGOING.name, manualStatusAt = now),
                // w:e: no se sabe → «Desconocido».
            ),
        )
    }

    @After fun tearDown() = runBlocking {
        settings.setLibrarySort(LibrarySort.UPDATED.name, false)
        settings.setLibraryLayout(LibraryLayout.GRID3)
        db.close()
    }

    private fun shot(name: String) {
        val dir = outDir ?: return
        val bitmap = rule.onAllNodes(isRoot())[0].captureToImage().asAndroidBitmap()
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun until(timeout: Long = 5_000, condition: () -> Boolean) = rule.waitUntil(timeout) {
        rule.onAllNodes(isRoot()).fetchSemanticsNodes()
        condition()
    }

    private fun show(): LibraryViewModel {
        val vm = LibraryViewModel(repository, settings, backgroundWork = false)
        val dvm = DownloadsViewModel(downloads, settings, repository)
        rule.setContent { MangaTheme { androidx.compose.material3.Surface { LibraryScreen(vm, dvm, onOpenManga = {}, onRead = { _, _, _ -> }) } } }
        until(15_000) { vm.state.value.loaded && vm.state.value.totalInLibrary == 5 }
        until(5_000) { vm.state.value.sections.flatMap { it.items }.count { it.pub != PubStatus.UNKNOWN } == 4 }
        rule.waitForIdle()
        return vm
    }

    private fun pills(label: String) =
        rule.onAllNodes(hasTestTag(CARD_PUB_TAG) and hasContentDescription("Publicación: $label"), useUnmergedTree = true).fetchSemanticsNodes().size

    // ---- 13 y 15: en la cuadrícula y en la lista; «Desconocido» también se ve ----

    @Test fun t13_t15_labelsInGridAndList() = runBlocking {
        show()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag(CARD_PUB_TAG, useUnmergedTree = true).fetchSemanticsNodes().size == 5 }
        assertEquals(2, pills("En emisión"))
        assertEquals(1, pills("Finalizada"))
        assertEquals(1, pills("En pausa"))
        assertEquals(1, pills("Desconocido"))
        shot("biblioteca-publicacion-cuadricula")
        settings.setLibraryLayout(LibraryLayout.LIST)
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Finalizada", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag(CARD_PUB_TAG, useUnmergedTree = true).fetchSemanticsNodes().size == 5 }
        assertEquals(1, pills("Desconocido"))
        rule.onAllNodesWithText("Desconocido", useUnmergedTree = true).fetchSemanticsNodes().let { assertEquals(1, it.size) }
        shot("biblioteca-publicacion-lista")
        settings.setLibraryLayout(LibraryLayout.GRID2)
        rule.waitUntil(5_000) { rule.onAllNodesWithTag(CARD_PUB_TAG, useUnmergedTree = true).fetchSemanticsNodes().size == 5 }
    }

    // ---- 14: las etiquetas dicen lo mismo que el filtro ----

    @Test fun t14_labelsMatchTheFilter() {
        val vm = show()
        val counts = vm.state.value.counts.byPub
        assertEquals(2, counts[PubStatus.ONGOING])
        assertEquals(1, counts[PubStatus.FINISHED])
        assertEquals(1, counts[PubStatus.HIATUS])
        assertEquals(1, counts[PubStatus.UNKNOWN])
        PubStatus.entries.forEach { status ->
            vm.setPub(status)
            until(5_000) { vm.state.value.filters.pub == status && vm.state.value.resultCount == (counts[status] ?: 0) }
            val shown = vm.state.value.sections.flatMap { it.items }
            assertEquals(status.name, (counts[status] ?: 0), shown.size)
            shown.forEach { assertEquals(status, it.pub) }
            if (shown.isNotEmpty()) {
                rule.waitUntil(5_000) { pills(status.label) == shown.size && rule.onAllNodesWithTag(CARD_PUB_TAG, useUnmergedTree = true).fetchSemanticsNodes().size == shown.size }
            }
        }
        vm.setPub(null)
        until(5_000) { vm.state.value.resultCount == 5 }
    }

    // ---- 16: estado personal ≠ estado de publicación ----

    @Test fun t16_personalStatusIsNotPublicationStatus() = runBlocking {
        val vm = show()
        // «Pausada» por ti y «En emisión» en su publicación: el filtro de cada uno ve solo lo suyo.
        vm.setStatusFilter(ReadingStatus.PAUSED)
        until(5_000) { vm.state.value.resultCount == 1 }
        assertEquals(PubStatus.ONGOING, vm.state.value.sections.flatMap { it.items }.single().pub)
        rule.waitUntil(5_000) { pills("En emisión") == 1 }
        vm.setStatusFilter(null)
        vm.setPub(PubStatus.HIATUS)
        until(5_000) { vm.state.value.resultCount == 1 }
        assertEquals(ReadingStatus.READING.name, vm.state.value.sections.flatMap { it.items }.single().entry.status)
        vm.setPub(null)
        // Cambiar tu estado no cambia el de publicación (ni al revés).
        repository.setStatus(listOf("w:d"), ReadingStatus.PAUSED)
        until(5_000) { vm.state.value.sections.flatMap { it.items }.first { it.entry.mangaId == "w:d" }.entry.status == ReadingStatus.PAUSED.name }
        assertEquals(PubStatus.ONGOING, vm.state.value.sections.flatMap { it.items }.first { it.entry.mangaId == "w:d" }.pub)
    }

    // ---- §12: «Colecciones» entre las cinco pestañas; crear una desde ahí ----

    @Test fun fiveTabsAndCollectionsTab() {
        val vm = show()
        listOf("Biblioteca", "Colecciones", "Historial", "Descargas", "Resumen").forEach { rule.onNodeWithText(it).assertExists() }
        rule.onNodeWithText("Colecciones").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Aún no tienes colecciones").fetchSemanticsNodes().isNotEmpty() }
        shot("colecciones-vacia")
        rule.onNodeWithTag(com.mangamanhwa.app.ui.collections.COLLECTION_NEW_TAG).assertExists()
        // El diálogo de crear (con su campo de texto) no se puede manejar en Robolectric: cualquier diálogo con un
        // campo de texto no llega a quedar inactivo, también uno vacío de Material. Se crea como lo hace el diálogo
        // al pulsar «Guardar» y se comprueba la pantalla (escribir el nombre: en el checklist del teléfono).
        vm.collections.create("Para el fin de semana", com.mangamanhwa.app.data.collections.CollectionKind.MANUAL, "", "moon", null)
        rule.waitUntil(10_000) { rule.onAllNodesWithTag(com.mangamanhwa.app.ui.collections.COLLECTION_DETAIL_TAG).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Para el fin de semana").assertExists()
        rule.onNodeWithText("Esta colección está vacía", substring = true).assertExists()
        assertEquals(1, runBlocking { db.collectionDao().all() }.size)
        rule.onNodeWithContentDescription("Volver a Colecciones").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag(com.mangamanhwa.app.ui.collections.COLLECTION_ROW_TAG).fetchSemanticsNodes().size == 1 }
        // Las demás pestañas siguen funcionando.
        rule.onNodeWithText("Resumen").performClick()
        rule.onNodeWithText("Biblioteca").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag(MORE_FILTERS_TAG).fetchSemanticsNodes().isNotEmpty() }
    }
}

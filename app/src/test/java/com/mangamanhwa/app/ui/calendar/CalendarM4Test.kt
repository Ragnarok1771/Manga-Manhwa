package com.mangamanhwa.app.ui.calendar

import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import com.mangamanhwa.app.data.MangaRepository
import com.mangamanhwa.app.data.ReadingStatus
import com.mangamanhwa.app.data.extensions.ExtensionCatalog
import com.mangamanhwa.app.data.extensions.ExtensionManager
import com.mangamanhwa.app.data.extensions.ExtensionRepoClient
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.data.remote.MangaDexApi
import com.mangamanhwa.app.ui.theme.MangaTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * M4 §8–9 (pruebas de aceptación 8–12 de §30): el Calendario no se vacía ni enseña «no hay obras» mientras se
 * actualiza; un cálculo que falla conserva lo anterior marcado como guardado; sin conexión no cambia nada; la
 * primera carga es «cargando», no «vacío»; y la semana elegida se conserva. Base de datos real en memoria, sin red.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class CalendarM4Test {
    @get:Rule val rule = createComposeRule()
    private val context = RuntimeEnvironment.getApplication()
    private lateinit var db: AppDatabase
    private lateinit var repository: MangaRepository
    private val now = System.currentTimeMillis()
    private val emptyText = "Añade obras a tu biblioteca"

    @Before fun setUp() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val offline = OkHttpClient.Builder().addInterceptor { throw java.net.UnknownHostException("sin red") }.build()
        val manager = ExtensionManager(context, ExtensionRepoClient(offline, Json), offline).also { it.start() }
        withTimeout(20_000) { manager.ready.first { it } }
        repository = MangaRepository(MangaDexApi(offline, Json), db, ExtensionCatalog(manager))
    }

    @After fun tearDown() = db.close()

    private suspend fun seed(n: Int = 6) {
        repeat(n) { i ->
            db.libraryDao().upsert(
                LibraryEntity(
                    "w:cal$i", "Obra de calendario $i", null, "ko", ReadingStatus.READING.name, now, now,
                    latestChapter = 10.0 + i, updateDay = (i % 7) + 1, updatePattern = "WEEKLY", sourceId = "md-$i",
                ),
            )
        }
    }

    private fun until(timeout: Long = 10_000, condition: () -> Boolean) = rule.waitUntil(timeout) {
        rule.onAllNodes(isRoot()).fetchSemanticsNodes()
        condition()
    }

    private fun show(vm: CalendarViewModel) {
        rule.setContent { MangaTheme { androidx.compose.material3.Surface { CalendarScreen(vm, onOpenManga = {}) } } }
    }

    private fun noEmptyNorLoading() {
        assertTrue(rule.onAllNodesWithTag(CALENDAR_LOADING_TAG).fetchSemanticsNodes().isEmpty())
        assertTrue(rule.onAllNodesWithText(emptyText, substring = true).fetchSemanticsNodes().isEmpty())
    }

    // ---- 8: el Calendario se mantiene durante una actualización ----

    @Test fun t08_calendarStaysVisibleWhileTheLibraryChanges() = runBlocking {
        seed()
        val vm = CalendarViewModel(repository)
        show(vm)
        until { vm.state.value != null }
        rule.onNodeWithText("Esta semana").assertExists()
        // Una búsqueda de capítulos cambia la Biblioteca muchas veces seguidas.
        repeat(25) { round ->
            db.libraryDao().upsert(
                LibraryEntity(
                    "w:cal${round % 6}", "Obra de calendario ${round % 6}", null, "ko", ReadingStatus.READING.name, now, now + round,
                    latestChapter = 11.0 + round, updateDay = (round % 6 % 7) + 1, updatePattern = "WEEKLY", sourceId = "md-${round % 6}",
                ),
            )
            rule.waitForIdle()
            noEmptyNorLoading()
            assertFalse(vm.state.value!!.isEmpty)
        }
    }

    // ---- 9: un cálculo que falla conserva lo anterior, marcado ----

    @Test fun t09_partialFailureKeepsTheLastValidCalendar() = runBlocking {
        seed()
        var fail = false
        val vm = CalendarViewModel(repository) { lib, day -> if (fail) error("fallo simulado") else repository.tracking.tracked(lib, day) }
        show(vm)
        until { vm.state.value != null }
        val before = vm.state.value!!
        assertFalse(before.stale)
        fail = true
        db.libraryDao().upsert(LibraryEntity("w:cal0", "Obra de calendario 0", null, "ko", ReadingStatus.READING.name, now, now + 5, latestChapter = 12.0, updateDay = 1, updatePattern = "WEEKLY", sourceId = "md-0"))
        until { vm.state.value?.stale == true }
        val kept = vm.state.value!!
        assertEquals(before.days.map { d -> d.items.map { it.work.workId } }, kept.days.map { d -> d.items.map { it.work.workId } })
        rule.onNodeWithTag(CALENDAR_STALE_TAG).assertExists()
        noEmptyNorLoading()
        // Al volver a calcularse bien, deja de estar marcado.
        fail = false
        db.libraryDao().upsert(LibraryEntity("w:cal0", "Obra de calendario 0", null, "ko", ReadingStatus.READING.name, now, now + 6, latestChapter = 12.0, updateDay = 1, updatePattern = "WEEKLY", sourceId = "md-0"))
        until { vm.state.value?.stale == false }
    }

    // ---- 10: sin conexión se conserva todo y se dice ----

    @Test fun t10_offlineRefreshKeepsSavedData() = runBlocking {
        seed()
        val vm = CalendarViewModel(repository)
        show(vm)
        until { vm.state.value != null }
        val before = vm.state.value
        vm.refresh(online = false)
        until { vm.updateMessage.value != null }
        assertTrue(vm.updateMessage.value!!.contains("Sin conexión"))
        // No se empezó ninguna búsqueda (ni descargas ni avisos por refrescar la vista).
        assertNull(repository.updateProgress.value)
        assertEquals(before, vm.state.value)
        rule.onNodeWithTag(CALENDAR_MESSAGE_TAG).assertExists()
        noEmptyNorLoading()
    }

    // ---- 11: «cargando» no es «vacío» ----

    @Test fun t11_loadingIsNotEmpty() = runBlocking {
        seed()
        val gate = CompletableDeferred<Unit>()
        val vm = CalendarViewModel(repository) { lib, day -> gate.await(); repository.tracking.tracked(lib, day) }
        show(vm)
        rule.waitForIdle()
        rule.onNodeWithTag(CALENDAR_LOADING_TAG).assertExists()
        assertTrue(rule.onAllNodesWithText(emptyText, substring = true).fetchSemanticsNodes().isEmpty())
        gate.complete(Unit)
        until { vm.state.value != null }
        noEmptyNorLoading()
        rule.onNodeWithText("Esta semana").assertExists()
        Unit
    }

    @Test fun t11b_trulyEmptyLibrarySaysSo() {
        val vm = CalendarViewModel(repository)
        show(vm)
        until { vm.state.value != null }
        assertTrue(vm.state.value!!.isEmpty)
        rule.onNodeWithText(emptyText, substring = true).assertExists()
        assertTrue(rule.onAllNodesWithTag(CALENDAR_LOADING_TAG).fetchSemanticsNodes().isEmpty())
    }

    // ---- 12: la semana elegida se conserva al llegar datos nuevos ----

    @Test fun t12_selectedWeekIsKeptDuringUpdates() = runBlocking {
        seed()
        val vm = CalendarViewModel(repository)
        show(vm)
        until { vm.state.value != null }
        rule.onNodeWithTag("week_next").performClick()
        rule.onNodeWithText("Semana siguiente").assertExists()
        repeat(10) { round ->
            db.libraryDao().upsert(LibraryEntity("w:cal1", "Obra de calendario 1", null, "ko", ReadingStatus.READING.name, now, now + round, latestChapter = 20.0 + round, updateDay = 2, updatePattern = "WEEKLY", sourceId = "md-1"))
            rule.waitForIdle()
        }
        rule.onNodeWithText("Semana siguiente").assertExists()
        rule.onNodeWithTag("week_today").assertExists()
        noEmptyNorLoading()
    }
}

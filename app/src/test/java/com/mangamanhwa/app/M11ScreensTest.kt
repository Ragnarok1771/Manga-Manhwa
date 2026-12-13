package com.mangamanhwa.app

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.mangamanhwa.app.data.ReadingStatus
import com.mangamanhwa.app.data.Settings
import com.mangamanhwa.app.data.SettingsRepository
import com.mangamanhwa.app.data.calendar.Confidence
import com.mangamanhwa.app.data.calendar.DayBits
import com.mangamanhwa.app.data.calendar.Frequency
import com.mangamanhwa.app.data.calendar.Origin
import com.mangamanhwa.app.data.calendar.PubStatus
import com.mangamanhwa.app.data.calendar.PublicationDiagnosis
import com.mangamanhwa.app.data.calendar.TrackedWork
import com.mangamanhwa.app.data.calendar.TrackingPrefs
import com.mangamanhwa.app.data.calendar.TranslationState
import com.mangamanhwa.app.data.calendar.WorkTrackingEntity
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.data.update.PublicationEventEntity
import com.mangamanhwa.app.data.update.PublicationLog
import com.mangamanhwa.app.ui.calendar.CalendarContent
import com.mangamanhwa.app.ui.calendar.CalendarViewModel
import com.mangamanhwa.app.ui.calendar.DayBadge
import com.mangamanhwa.app.ui.detail.DiagnosisDialog
import com.mangamanhwa.app.ui.detail.PublicationSection
import com.mangamanhwa.app.ui.detail.ScheduleDialog
import com.mangamanhwa.app.ui.settings.CalendarPage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * M1.1 vista como en el móvil (con datos inventados, no los de ninguna biblioteca): el Calendario con
 * sus marcas, la pestaña «Otros» con los motivos, la sección «Publicación» de la ficha, la programación
 * a mano, el diagnóstico y Ajustes › Calendario y avisos. Con -Dscreenshots=/carpeta guarda capturas.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class M11ScreensTest {
    @get:Rule val rule = createComposeRule()

    private val outDir = System.getProperty("screenshots")?.let { File(it).apply { mkdirs() } }
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now(zone)
    private val prefs = TrackingPrefs()

    private fun shot(name: String) {
        rule.waitForIdle()
        val dir = outDir ?: return
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun entry(n: Int, status: ReadingStatus = ReadingStatus.READING, newToday: Boolean = false) = LibraryEntity(
        "w:$n", "Obra ${'A' + n}", null, if (n % 2 == 0) "ko" else "ja", status.name, 1, 1, sourceId = "md-$n",
        latestChapter = 40.0, knownChapter = 40.0, lastCheckedAt = System.currentTimeMillis(),
        newMarkAt = if (newToday) System.currentTimeMillis() else null, newMarkCount = if (newToday) 1 else 0,
    )

    private fun lastRelease(daysAgo: Long) = today.minusDays(daysAgo).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

    private fun weekly(n: Int, daysAgo: Long, confidence: Confidence, samples: Int) = WorkTrackingEntity(
        "w:$n", frequency = Frequency.WEEKLY.name, days = DayBits.of(setOf(today.minusDays(daysAgo).dayOfWeek)),
        confidence = confidence.name, scheduleOrigin = Origin.TRANSLATION_DATES.name, samples = samples,
        scheduleReason = "$samples publicaciones, la mayoría en ese día.", lastRelease = lastRelease(daysAgo), computedAt = 1, zone = zone.id,
    )

    private fun works(): List<TrackedWork> {
        fun build(e: LibraryEntity, t: WorkTrackingEntity?, mal: String? = null, auto: Boolean = false) =
            TrackedWork.build(e, t, mal, if (mal != null) System.currentTimeMillis() else null, auto, prefs, today)
        return listOf(
            build(entry(0, newToday = true), weekly(0, 0, Confidence.HIGH, 12), "currently_publishing"),
            build(entry(1), weekly(1, 7, Confidence.MEDIUM, 5)),
            build(entry(2), weekly(2, 5, Confidence.HIGH, 9)), // dentro de 2 días, confirmada
            build(entry(3), weekly(3, 3, Confidence.LOW, 4)), // dentro de 4 días, estimada
            build(entry(4), WorkTrackingEntity("w:4", scheduleManual = true, manualFrequency = Frequency.WEEKLY.name, manualDays = DayBits.of(setOf(today.plusDays(2).dayOfWeek)), computedAt = 1)),
            build(entry(5), WorkTrackingEntity("w:5", frequency = Frequency.IRREGULAR.name, scheduleReason = "7 publicaciones en días y plazos variables.", computedAt = 1)),
            build(entry(6), WorkTrackingEntity("w:6", frequency = Frequency.UNKNOWN.name, scheduleReason = "Solo hay 1 publicación: no basta para fijar un día.", computedAt = 1)),
            build(entry(7), WorkTrackingEntity("w:7", computedAt = 1), "on_hiatus"),
            build(entry(8, ReadingStatus.COMPLETED), weekly(8, 2, Confidence.HIGH, 10)),
            build(entry(9, ReadingStatus.DROPPED), null, "currently_publishing"),
            build(entry(10, ReadingStatus.PLANNED), null),
            build(entry(11), WorkTrackingEntity("w:11", translation = TranslationState.COMPLETE.name, computedAt = 1), "finished", auto = true),
        )
    }

    @Test fun calendarDaysWithBadges() {
        val state = CalendarViewModel.build(works(), prefs, today, zone)
        assertEquals(DayBadge.AVAILABLE, state.days[0].items.single { it.work.workId == "w:0" }.badge)
        assertEquals(DayBadge.PENDING, state.days[0].items.single { it.work.workId == "w:1" }.badge)
        rule.setContent { MaterialTheme { Surface { CalendarContent(state, 0, {}, null, {}, {}, {}) } } }
        rule.onNodeWithText("Disponible").assertExists()
        rule.onNodeWithText("Pendiente").assertExists()
        shot("m11-1-calendario-hoy")
    }

    @Test fun calendarLaterDay() {
        val state = CalendarViewModel.build(works(), prefs, today, zone)
        rule.setContent { MaterialTheme { Surface { CalendarContent(state, 2, {}, null, {}, {}, {}) } } }
        // Cierre de M1.1: «Confirmada» queda para el calendario oficial; el ritmo comprobado es «Habitual».
        rule.onNodeWithText("Habitual").assertExists()
        rule.onNodeWithText("Manual").assertExists()
        rule.onAllNodesWithText("Confirmada").assertCountEquals(0)
        shot("m11-2-calendario-otro-dia")
    }

    /**
     * Cierre de M1.1: recién actualizado Shiori, sin publicaciones nuevas aún. Las obras conservan el día que
     * calculaba la versión anterior (marcado «Provisional») y las que tienen ritmo, el suyo; el Calendario no
     * queda vacío ni todo en «Sin día fijo».
     */
    @Test fun calendarRightAfterUpdating() {
        fun previous(n: Int, daysAgo: Long) = WorkTrackingEntity(
            "w:$n", frequency = Frequency.UNKNOWN.name, computedAt = 1, scheduleReason = "Sin fechas aún.",
            prevFrequency = Frequency.WEEKLY.name, prevDays = DayBits.of(setOf(today.minusDays(daysAgo).dayOfWeek)),
            prevAt = lastRelease(daysAgo), prevSource = "copia de la base de datos anterior a la actualización",
        )
        fun build(e: LibraryEntity, t: WorkTrackingEntity?) = TrackedWork.build(e, t, null, null, false, prefs, today)
        val list = listOf(
            build(entry(0), previous(0, 5)),
            build(entry(1), previous(1, 5)),
            build(entry(2), weekly(2, 5, Confidence.HIGH, 9)),
            build(entry(3), previous(3, 3)),
            build(entry(4), WorkTrackingEntity("w:4", frequency = Frequency.WEEKLY.name, days = DayBits.of(setOf(today.minusDays(5).dayOfWeek)), confidence = Confidence.LOW.name, samples = 3, scheduleReason = "Estimación provisional: solo 3 publicaciones.", lastRelease = lastRelease(5), computedAt = 1, zone = zone.id)),
        )
        val state = CalendarViewModel.build(list, prefs, today, zone)
        assertEquals(4, state.days[2].items.size)
        assertEquals(3, state.days[2].items.count { it.badge == DayBadge.PROVISIONAL })
        assertEquals(DayBadge.HABITUAL, state.days[2].items.single { it.work.workId == "w:2" }.badge)
        assertEquals(0, state.others.sumOf { it.items.size })
        rule.setContent { MaterialTheme { Surface { CalendarContent(state, 2, {}, null, {}, {}, {}) } } }
        rule.onAllNodesWithText("Provisional").assertCountEquals(3)
        shot("cm11-calendario-tras-actualizar")
    }

    @Test fun calendarOthersWithReasons() {
        val state = CalendarViewModel.build(works(), prefs, today, zone)
        rule.setContent { MaterialTheme { Surface { CalendarContent(state, 7, {}, null, {}, {}, {}) } } }
        rule.onNodeWithText("Hiatus o entre temporadas (1)").assertExists()
        rule.onNodeWithText("Sin día fijo (2)").assertExists()
        shot("m11-3-calendario-otros")
    }

    @Test fun publicationSectionInTheDetail() {
        val work = works()[1]
        rule.setContent {
            MaterialTheme {
                Surface {
                    Column(Modifier.padding(top = 12.dp)) {
                        PublicationSection(work, onSetStatus = {}, onSetSchedule = { _, _, _ -> }, onDiagnose = {})
                    }
                }
            }
        }
        rule.onNodeWithText("Publicación").performClick()
        rule.onNodeWithTag("publication_diagnose").assertExists()
        shot("m11-4-ficha-publicacion")
    }

    @Test fun manualSchedule() {
        rule.setContent { MaterialTheme { ScheduleDialog(works()[6], onDismiss = {}, onSave = { _, _, _ -> }) } }
        rule.onNodeWithText("Semanal").assertExists()
        shot("m11-5-programacion-manual")
    }

    @Test fun diagnosis() {
        val work = works()[1]
        val text = PublicationDiagnosis.text(
            PublicationDiagnosis.Input(
                work = work,
                tracking = weekly(1, 7, Confidence.MEDIUM, 5),
                malId = null,
                activeSource = "MangaDex",
                alternatives = listOf("Fuente B"),
                nextCheck = System.currentTimeMillis() + 3 * 3_600_000L,
                latestRelease = null,
                events = listOf(
                    PublicationEventEntity(
                        "w:1|40", "w:1", "Obra B", "40", 40.0, lastRelease(7), lastRelease(7) + 3_600_000L,
                        PublicationLog.VIA_PERIODIC, PublicationLog.DELIVERED, lastRelease(7) + 3_700_000L,
                    ),
                ),
                notificationsEnabled = true,
                notificationsPermitted = true,
                prefs = prefs,
                now = Instant.now(),
            ),
        )
        rule.setContent { MaterialTheme { DiagnosisDialog(text, onDismiss = {}, title = "Diagnóstico de publicaciones") } }
        rule.onNodeWithText("Copiar").assertExists()
        shot("m11-6-diagnostico")
    }

    @Test fun settingsPage() {
        val repo = SettingsRepository(RuntimeEnvironment.getApplication())
        rule.setContent {
            MaterialTheme {
                Surface {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text("Calendario y avisos", Modifier.padding(16.dp), style = MaterialTheme.typography.titleLarge)
                        CalendarPage(Settings(), repo)
                    }
                }
            }
        }
        rule.onNodeWithText("Incluir Plan para leer").assertExists()
        rule.onNodeWithText("Cada 3 horas").assertExists()
        shot("m11-7-ajustes")
    }
}

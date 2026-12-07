package com.mangamanhwa.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

class UpdateScheduleTest {
    private val zone = ZoneId.of("America/Lima")
    // Sábado 5 de diciembre de 2026, 20:00 en Lima.
    private val now = LocalDateTime.of(2026, 12, 5, 20, 0).atZone(zone).toInstant()

    private fun chapter(number: Int, daysAgo: Long, group: String = "A") = Chapter(
        id = "c$number$group", mangaId = "m", number = "$number", volume = null, title = null,
        language = "es-la", groups = listOf(group), pages = 10,
        publishedAt = now.minusSeconds(daysAgo * 86_400).atOffset(ZoneOffset.UTC).toString(),
    )

    @Test fun weeklyOnSaturdays() {
        val chapters = (0 until 8).map { chapter(100 - it, daysAgo = it * 7L) }
        val s = UpdateSchedule.estimate(chapters, now, zone)
        assertEquals(UpdatePattern.WEEKLY, s.pattern)
        assertEquals(DayOfWeek.SATURDAY, s.day)
    }

    @Test fun firstTranslationOfEachChapterCounts() {
        // El grupo B traduce cada capítulo 3 días antes (miércoles) que el grupo A (sábado).
        val chapters = (0 until 6).flatMap { listOf(chapter(50 - it, it * 7L, "A"), chapter(50 - it, it * 7L + 3, "B")) }
        val s = UpdateSchedule.estimate(chapters, now, zone)
        assertEquals(UpdatePattern.WEEKLY, s.pattern)
        assertEquals(DayOfWeek.WEDNESDAY, s.day)
    }

    @Test fun biweekly() {
        val chapters = (0 until 5).map { chapter(20 - it, daysAgo = it * 14L) }
        val s = UpdateSchedule.estimate(chapters, now, zone)
        assertEquals(UpdatePattern.BIWEEKLY, s.pattern)
        assertEquals(DayOfWeek.SATURDAY, s.day)
    }

    @Test fun irregular() {
        val chapters = listOf(1L, 4L, 13L, 17L, 30L, 33L).mapIndexed { i, d -> chapter(10 - i, d) }
        val s = UpdateSchedule.estimate(chapters, now, zone)
        assertEquals(UpdatePattern.IRREGULAR, s.pattern)
        assertNull(s.day)
    }

    @Test fun inactive() {
        val chapters = (0 until 5).map { chapter(5 - it, daysAgo = 60L + it * 7) }
        assertEquals(UpdatePattern.INACTIVE, UpdateSchedule.estimate(chapters, now, zone).pattern)
    }
}

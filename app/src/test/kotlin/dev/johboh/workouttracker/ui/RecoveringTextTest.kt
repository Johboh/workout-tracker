package dev.johboh.workouttracker.ui

import dev.johboh.workouttracker.domain.stats.Readiness.Recovering
import dev.johboh.workouttracker.ui.muscles.recoveringText
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

class RecoveringTextTest {
    private val today = LocalDate.of(2026, 12, 31)
    private fun at(day: Int, hour: Int) = LocalDateTime.of(2026, 12, day, hour, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
    private fun text(vararg m: Pair<String, Long>) = recoveringText(m.map { Recovering(it.first, it.second) }, today, ZoneOffset.UTC)

    @Test fun `what was trained, and the day`() {
        assertEquals("", text())
        assertEquals("Chest trained yesterday", text("Chest" to at(30, 23)))
        assertEquals("Quads and Glutes trained 2 days ago", text("Quads" to at(29, 20), "Glutes" to at(29, 19)))
        assertEquals("Chest, Lats and Abs trained today", text("Chest" to at(31, 6), "Lats" to at(31, 6), "Abs" to at(31, 6)))
        assertEquals("Glutes trained today · Quads trained yesterday", text("Glutes" to at(31, 6), "Quads" to at(30, 6)))
    }
}

package dev.johboh.workouttracker.domain.stats

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WeeksTest {
    private val zone: ZoneId = ZoneOffset.UTC
    private fun at(date: String, hour: Int = 12) = LocalDate.parse(date).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    // 2026-12-14 and 2026-12-21 are Mondays.
    @Test fun `target is the usual count, the streak the weeks meeting it`() {
        val starts = listOf(
            "2026-11-23", "2026-11-25", "2026-11-27", // 3
            "2026-11-30", "2026-12-02", "2026-12-04", // 3
            "2026-12-07", "2026-12-09", // 2: breaks the run
            "2026-12-14", "2026-12-15", "2026-12-17", // 3
            "2026-12-21", "2026-12-22", // 2 so far this week
        ).map { at(it) }
        val w = Weeks.of(starts, at("2026-12-22", 20), zone)
        assertEquals(2, w.count)
        assertEquals(3, w.target)
        assertEquals("this week not met yet: last week's run", 1, w.streak)
        assertFalse(w.met)
        val more = Weeks.of(starts + at("2026-12-23"), at("2026-12-23", 20), zone)
        assertTrue(more.met)
        assertEquals("this week counts once met", 2, more.streak)
    }

    @Test fun `Sunday night belongs to the week before`() {
        val sunday = at("2026-12-20", 23)
        assertEquals(LocalDate.parse("2026-12-14"), Weeks.monday(sunday, zone))
        assertEquals(LocalDate.parse("2026-12-21"), Weeks.monday(at("2026-12-21", 0), zone))
    }

    @Test fun `nothing done - a target of one and no streak`() {
        val w = Weeks.of(emptyList(), at("2026-12-22"), zone)
        assertEquals(Weeks.Week(0, 1, 0), w)
    }
}

package dev.johboh.workouttracker.ui.history

import dev.johboh.workouttracker.data.db.SyncState
import dev.johboh.workouttracker.data.db.WorkoutEntity
import dev.johboh.workouttracker.data.db.WorkoutSource
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class HistoryGroupingTest {
    private val zone = ZoneId.of("Europe/Stockholm")

    private fun w(key: String, y: Int, m: Int, d: Int, h: Int) = WorkoutEntity(
        key = key, source = WorkoutSource.App, clientId = key,
        start = ZonedDateTime.of(y, m, d, h, 0, 0, 0, zone).toInstant().toEpochMilli(), end = null,
        name = key, comment = null, syncState = SyncState.Uploaded, setCount = 1, exercises = emptyList(), structure = null,
    )

    @Test fun `months then days, newest first, in the phone's time zone`() {
        val months = HistoryGrouping.group(
            listOf(w("a", 2026, 11, 30, 23), w("b", 2026, 12, 1, 0), w("c", 2026, 12, 10, 7), w("d", 2026, 12, 10, 18)),
            zone = zone,
        )
        assertEquals(listOf(YearMonth.of(2026, 12), YearMonth.of(2026, 11)), months.map { it.month })
        assertEquals(listOf(LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 1)), months[0].days.map { it.date })
        assertEquals(listOf("d", "c"), months[0].days[0].workouts.map { it.key })
        assertEquals(3, months[0].count)
        assertEquals("December 2026 · 3 workouts", HistoryGrouping.label(months[0]))
        assertEquals("November 2026 · 1 workout", HistoryGrouping.label(months[1]))
    }

    @Test fun `other apps' activities go in between, without counting as workouts`() {
        val run = dev.johboh.workouttracker.data.health.HealthActivity(
            id = "r1", start = ZonedDateTime.of(2026, 12, 10, 12, 0, 0, 0, zone).toInstant().toEpochMilli(),
            end = ZonedDateTime.of(2026, 12, 10, 12, 42, 0, 0, zone).toInstant().toEpochMilli(),
            type = androidx.health.connect.client.records.ExerciseSessionRecord.EXERCISE_TYPE_RUNNING, app = "Fitbit",
        )
        val months = HistoryGrouping.group(listOf(w("c", 2026, 12, 10, 7), w("d", 2026, 12, 10, 18)), listOf(run), zone)
        assertEquals(listOf("d", "hc_r1", "c"), months[0].days[0].items.map { it.key })
        assertEquals(2, months[0].count)
        assertEquals("December 2026 · 2 workouts · 1 activity", HistoryGrouping.label(months[0]))
        assertEquals("Run", run.label)
    }

    @Test fun `search - every word somewhere in the name, the exercises or the comment`() {
        val a = w("Day A", 2026, 12, 1, 7).copy(exercises = listOf("Dumbbell Row", "Front Plank"), comment = "Tired")
        fun found(q: String) = HistorySearch.matches(a, HistorySearch.words(q))
        assertEquals(listOf(true, true, true, true, false), listOf("", "dumb row", "day PLANK", "tired, ", "day squat").map(::found))
    }
}

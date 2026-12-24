package dev.johboh.workouttracker.domain.stats

import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.stats.Progress.Metric
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProgressTest {
    private fun e(start: Long, weight: Double? = null, reps: Int? = null, warmup: Boolean = false, time: String? = null, pace: Double? = null, km: Double? = null) =
        Entry(workout = "W", start = start, exercise = "X", weight = weight, reps = reps, warmup = warmup, time = time, timePer500 = pace, distanceKM = km)

    @Test fun `estimated 1RM per workout from sets of up to 12 reps, warm-ups left out`() {
        val s = Progress.series(
            listOf(
                "b" to listOf(e(2_000, 20.0, 10, warmup = true), e(2_000, 60.0, 8), e(2_000, 65.0, 5)),
                "a" to listOf(e(1_000, 50.0, 10), e(1_000, 100.0, 15)), // 15 reps: too many for the estimate
            ),
        )!!
        assertEquals(Metric.E1rm, s.metric)
        assertEquals(listOf("a", "b"), s.points.map { it.key })
        assertEquals(50 * (1 + 10 / 30.0), s.points[0].value, 1e-9)
        assertEquals(60 * (1 + 8 / 30.0), s.points[1].value, 1e-9) // 76.0 beats 65 × 5 = 75.83
        assertEquals("b", s.best!!.key)
        assertEquals(100.0, Progress.epley(100.0, 1), 1e-9)
    }

    @Test fun `without reps the heaviest, without weight reps, time or pace`() {
        assertEquals(Metric.Heaviest, Progress.series(listOf("a" to listOf(e(1, 32.0), e(1, 40.0))))!!.metric)
        assertEquals(Metric.Reps, Progress.series(listOf("a" to listOf(e(1, reps = 12))))!!.metric)
        val plank = Progress.series(listOf("a" to listOf(e(1, time = "00:01:00"), e(1, time = "00:01:30"))))!!
        assertEquals(Metric.Time, plank.metric)
        assertEquals(90.0, plank.points.single().value, 1e-9)
        val row = Progress.series(listOf("a" to listOf(e(1, pace = 125.0, km = 5.0)), "b" to listOf(e(2, pace = 121.0, km = 5.0))))!!
        assertEquals(Metric.Pace, row.metric)
        assertEquals("lower is better", "b", row.best!!.key)
        assertNull(Progress.series(listOf("a" to listOf(e(1)))))
    }

    @Test fun `the pace comes from distance and time, as logged only without them`() {
        val s = Progress.series(
            listOf(
                "a" to listOf(e(1, pace = 123.0, km = 5.0, time = "00:21:20")), // the pace typed was off
                "b" to listOf(e(2, pace = 0.0, km = 2.0, time = "00:08:00")), // not filled in
                "c" to listOf(e(3, pace = 119.0)),
            ),
        )!!
        assertEquals(Metric.Pace, s.metric)
        assertEquals(listOf(128.0, 120.0, 119.0), s.points.map { it.value })
        // A run has no such column: its time, not a pace per 500 m.
        assertEquals(Metric.Time, Progress.series(listOf("a" to listOf(e(1, km = 5.0, time = "00:25:00"))))!!.metric)
    }

    @Test fun `records - the heaviest for each number of reps, first done`() {
        val r = Progress.records(
            listOf(
                "a" to listOf(e(1_000, 60.0, 8), e(1_000, 70.0, 5), e(1_000, 20.0, 5, warmup = true)),
                "b" to listOf(e(2_000, 60.0, 8), e(2_000, 72.5, 5), e(2_000, 80.0, 30)),
            ),
        )
        assertEquals(listOf(5 to 72.5, 8 to 60.0), r.map { it.reps to it.load })
        assertEquals("a tie keeps the first time", "a", r[1].key)
    }
}

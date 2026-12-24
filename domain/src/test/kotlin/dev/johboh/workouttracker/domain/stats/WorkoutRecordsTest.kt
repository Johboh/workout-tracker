package dev.johboh.workouttracker.domain.stats

import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.Field
import org.junit.Assert.assertEquals
import org.junit.Test

class WorkoutRecordsTest {
    private val fields = mapOf(
        "Squat" to listOf(Field.Weight, Field.Reps),
        "Plank" to listOf(Field.Bodyweight, Field.ExtraWeight, Field.Time),
        "Rowing" to listOf(Field.DistanceM, Field.Time),
    )

    private fun set(w: Int, exercise: String, weight: Double? = null, reps: Int? = null, time: String? = null, warmup: Boolean = false) =
        "w$w" to Entry(workout = "W", start = w * 1000L, exercise = exercise, weight = weight, reps = reps, time = time, warmup = warmup)

    private fun of(vararg sets: Pair<String, Entry>) = WorkoutRecords.of(sets.toList()) { fields.getValue(it) }

    @Test fun `heavier, or more reps at that load or more, but not equalling, and warm-ups do not count`() {
        assertEquals(
            mapOf("w1" to 1, "w3" to 1, "w4" to 1),
            of(
                set(1, "Squat", 100.0, 5), set(1, "Squat", 100.0, 5),
                set(2, "Squat", 100.0, 5), set(2, "Squat", 90.0, 5), set(2, "Squat", 150.0, 5, warmup = true),
                set(3, "Squat", 90.0, 6),
                set(4, "Squat", 102.5, 1),
            ),
        )
    }

    @Test fun `counted per exercise, by its own amount, none without a load`() {
        assertEquals(
            mapOf("w1" to 2, "w2" to 1),
            of(
                set(1, "Squat", 60.0, 5), set(1, "Plank", time = "00:01:00"), set(1, "Rowing", time = "00:10:00"),
                set(2, "Squat", 60.0, 4), set(2, "Plank", time = "00:01:10"), set(2, "Rowing", time = "00:12:00"),
            ),
        )
    }

    @Test fun `the same answer as PrIndex, workout by workout`() {
        val r = java.util.Random(7)
        val sets = (1..60).flatMap { w -> List(3) { set(w, "Squat", 40.0 + 2.5 * r.nextInt(12), 3 + r.nextInt(8), warmup = r.nextInt(5) == 0) } }
        val expected = (1..60).filter { w ->
            val index = PrIndex.of(sets.filter { it.second.start < w * 1000L }.map { it.second })
            sets.filter { it.first == "w$w" }.any { (_, e) -> index.isPr(e.weight, e.reps, e.warmup) }
        }.map { "w$it" }.toSet()
        assertEquals(expected, of(*sets.toTypedArray()).keys)
    }
}

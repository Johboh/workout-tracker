package dev.johboh.workouttracker.domain.stats

import dev.johboh.workouttracker.domain.stats.Readiness.Set
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadinessTest {
    private val h = 3_600_000L
    private val day = 24 * h
    private val now = 100 * day

    private val library = mapOf(
        "Squat" to Muscles.Info("strength", listOf("Quads", "Glutes"), listOf("Lower Back")),
        "Bench Press" to Muscles.Info("strength", listOf("Chest"), listOf("Triceps", "Front Deltoids")),
        "Deadlift" to Muscles.Info("strength", listOf("Hamstrings", "Glutes"), listOf("Lower Back")),
        "Rowing" to Muscles.Info("cardio", listOf("Lats"), emptyList()),
        "Couch Stretch" to Muscles.Info("mobility", listOf("Hip flexor"), emptyList()),
    )

    private fun of(vararg sets: Set) = Readiness.of(sets.toList(), library::get, now)

    @Test fun `primary in the last 48 h is recovering, 48 to 96 h almost ready, secondary alone almost ready`() {
        val v = of(Set("Squat", now - 20 * h, false), Set("Bench Press", now - 60 * h, false))
        assertEquals(listOf("Glutes", "Quads"), v.recovering)
        // Lower Back only as secondary within 48 h; Chest primary 60 h ago; its secondaries 60 h ago are rested.
        assertEquals(listOf("Chest", "Lower Back"), v.almostReady)
        assertTrue(v.restedLong.isEmpty())
    }

    @Test fun `the latest time counts, warm-ups and cardio and mobility do not`() {
        val v = of(
            Set("Deadlift", now - 10 * day, false),
            Set("Squat", now - 30 * h, false),
            Set("Bench Press", now - 2 * h, true),
            Set("Rowing", now - 2 * h, false),
            Set("Couch Stretch", now - 2 * h, false),
        )
        assertEquals(listOf("Glutes", "Quads"), v.recovering)
        assertEquals(listOf("Lower Back"), v.almostReady)
        assertEquals(listOf("Hamstrings" to 10), v.restedLong)
    }

    @Test fun `rested a week or more - the longest first, older than 6 weeks forgotten`() {
        val v = of(Set("Bench Press", now - 8 * day, false), Set("Deadlift", now - 20 * day, false), Set("Squat", now - 50 * day, false))
        assertEquals(listOf("Glutes" to 20, "Hamstrings" to 20, "Chest" to 8), v.restedLong)
        assertTrue(v.recovering.isEmpty() && v.almostReady.isEmpty())
    }

    @Test fun `nothing recent - empty`() {
        assertTrue(of(Set("Unknown", now, false)).isEmpty)
        assertTrue(of().isEmpty)
    }
}

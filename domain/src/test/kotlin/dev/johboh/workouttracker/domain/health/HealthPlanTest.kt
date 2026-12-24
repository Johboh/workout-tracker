package dev.johboh.workouttracker.domain.health

import dev.johboh.workouttracker.domain.health.HealthPlan.Kind
import dev.johboh.workouttracker.domain.health.HealthPlan.Segment
import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.stats.Muscles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthPlanTest {
    private val t0 = 1_000_000_000L
    private fun e(exercise: String, checked: Long? = null, reps: Int? = 8, time: String? = null, special: String? = null, km: Double? = null) =
        Entry(workout = "W", start = t0, end = t0 + 3_600_000, exercise = exercise, reps = reps, time = time, checked = checked, specialset = special, distanceKM = km)

    private val types = mapOf(
        "Rowing (Machine)" to Muscles.CARDIO, "SkiErg" to Muscles.CARDIO, "Squat" to Muscles.STRENGTH,
        "Burpee" to Muscles.STRENGTH, "Plank" to Muscles.STRENGTH, "Hip Circles" to Muscles.MOBILITY,
    )
    private val type: (String) -> String? = { types[it] }

    @Test fun `the kind of session`() {
        assertEquals(Kind.Strength, HealthPlan.kind("Day A", listOf(e("Rowing (Machine)"), e("Squat"), e("Squat")), type))
        assertEquals(Kind.Rowing, HealthPlan.kind("Row", listOf(e("Rowing (Machine)"), e("Rowing (Machine)")), type))
        assertEquals(Kind.Other, HealthPlan.kind("Cardio", listOf(e("Rowing (Machine)"), e("SkiErg")), type))
        assertEquals(Kind.Other, HealthPlan.kind("Mobility", listOf(e("Hip Circles")), type))
        assertEquals(Kind.BootCamp, HealthPlan.kind("Hyrox race", listOf(e("Squat")), type))
        assertEquals(Kind.Hiit, HealthPlan.kind("EMOM", listOf(e("Burpee", special = "emom"), e("Squat", special = "emom"), e("Squat")), type))
        assertEquals(
            "mostly circuits with cardio in them",
            Kind.BootCamp,
            HealthPlan.kind("Circuit", listOf(e("SkiErg", special = "c1"), e("Burpee", special = "c1"), e("SkiErg", special = "c1"), e("Squat")), type),
        )
        assertEquals("unknown exercises count as strength", Kind.Strength, HealthPlan.kind("X", listOf(e("Mystery")), type))
    }

    @Test fun `a segment per set ending at its tick, rests between`() {
        val s = t0
        val entries = listOf(
            e("Rowing (Machine)", checked = s + 600_000, reps = null, time = "00:08:00"),
            e("Squat", checked = s + 700_000),
            e("Squat", checked = s + 800_000),
            e("Plank", checked = s + 803_000, reps = null, time = "00:01:00"), // 3 s after: no rest, starts at the last tick
        )
        val segs = HealthPlan.segments(entries, s, s + 900_000)
        assertEquals(
            listOf(
                Segment(s + 120_000, s + 600_000, "Rowing (Machine)", 0, 0),
                Segment(s + 600_000, s + 660_000, null),
                Segment(s + 660_000, s + 700_000, "Squat", 8, 1),
                Segment(s + 700_000, s + 760_000, null),
                Segment(s + 760_000, s + 800_000, "Squat", 8, 2),
                Segment(s + 800_000, s + 803_000, "Plank", 0, 3),
            ),
            segs,
        )
        segs.zipWithNext().forEach { (a, b) -> assertTrue("no overlap", a.end <= b.start) }
    }

    @Test fun `no segments for sets without a time of their own`() {
        val s = t0
        assertEquals("marked all done at once", emptyList<Segment>(), HealthPlan.segments(listOf(e("Squat", s + 5_000), e("Squat", s + 5_000)), s, s + 10_000))
        assertEquals("mostly not ticked", emptyList<Segment>(), HealthPlan.segments(listOf(e("Squat", s + 5_000), e("Squat"), e("Squat")), s, s + 10_000))
        assertEquals("a tick outside the workout", 2, HealthPlan.segments(listOf(e("Squat", s + 20_000), e("Squat", s + 50_000), e("Squat", s + 99_000_000)), s, s + 60_000).size)
    }

    @Test fun `cardio distances with their times, calories from the kind`() {
        val s = t0
        val entries = listOf(e("Rowing (Machine)", checked = s + 600_000, reps = null, time = "00:08:00", km = 2.0), e("Squat", checked = s + 700_000, km = 1.0))
        val segs = HealthPlan.segments(entries, s, s + 900_000)
        assertEquals(listOf(HealthPlan.Piece(2000.0, s + 120_000, s + 600_000)), HealthPlan.distances(entries, segs, type))
        assertEquals(2.5 * 80 * 0.5, HealthPlan.calories(Kind.Strength, 80.0, 1_800_000)!!, 1e-9)
        assertNull(HealthPlan.calories(Kind.Strength, null, 1_800_000))
    }
}

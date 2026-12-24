package dev.johboh.workouttracker.domain.stats

import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.TBlock
import dev.johboh.workouttracker.domain.model.TExercise
import dev.johboh.workouttracker.domain.model.TSet
import dev.johboh.workouttracker.domain.model.Template
import org.junit.Assert.assertEquals
import org.junit.Test

class EstimateTest {
    private val t = Template(
        name = "TEST",
        blocks = listOf(
            TBlock(BlockType.Exercise, exercises = listOf(TExercise("Bench Press", sets = listOf(TSet(warmup = true), TSet(), TSet())))),
            TBlock(BlockType.Exercise, exercises = listOf(TExercise("Rowing (Machine)", sets = listOf(TSet(time = "00:08:00"))))),
            TBlock(BlockType.Emom, rounds = 5, intervalSeconds = 60, exercises = listOf(TExercise("Burpee", sets = List(5) { TSet() }), TExercise("Plank", sets = List(5) { TSet() }))),
            TBlock(BlockType.Circuit, rounds = 2, exercises = listOf(TExercise("Air Squat", sets = List(2) { TSet() }))),
        ),
    )

    @Test fun `the plan - sets, timed sets, EMOM intervals and circuit rounds`() {
        // 1.5 + 2.5 + 2.5 min, 8 min, 10 × 1 min, 2 × 1.5 min = 27.5 min
        assertEquals(1_650_000L, Estimate.fromPlan(t))
        assertEquals(Estimate.Result(1_650_000L, 0), Estimate.of(t, emptyList()))
    }

    @Test fun `the history wins, as the median of the last five`() {
        val min = 60_000L
        assertEquals(Estimate.Result(40 * min, 5), Estimate.of(t, listOf(40L, 38, 90, 41, 39, 10).map { it * min }))
        assertEquals(Estimate.Result(39 * min, 2), Estimate.of(t, listOf(38L, 40).map { it * min }))
    }

    @Test fun `labels are rounded to five minutes`() {
        assertEquals("About 30 min", Estimate.label(1_650_000))
        assertEquals("About 5 min", Estimate.label(10_000))
        assertEquals("About 1 h", Estimate.label(61 * 60_000L))
        assertEquals("About 1 h 20 min", Estimate.label(79 * 60_000L))
    }
}

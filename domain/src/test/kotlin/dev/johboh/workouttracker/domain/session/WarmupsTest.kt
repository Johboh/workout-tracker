package dev.johboh.workouttracker.domain.session

import dev.johboh.workouttracker.domain.model.ExerciseKind
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.SetValues
import dev.johboh.workouttracker.domain.session.Warmups.Set
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class WarmupsTest {
    @Test fun `a barbell - the bar, then 40, 60 and 80 percent for falling reps`() {
        assertEquals(listOf(Set(20.0, 10), Set(40.0, 5), Set(60.0, 3), Set(80.0, 2)), Warmups.plan(100.0, 20.0))
    }

    @Test fun `steps of 2_5 kg above the bar, and none that would not be heavier`() {
        // 40 % of 47.5 is under the bar; 60 % is 28.5, 80 % 38.
        assertEquals(listOf(Set(20.0, 10), Set(27.5, 3), Set(37.5, 2)), Warmups.plan(47.5, 20.0))
        assertEquals(listOf(Set(15.0, 10), Set(20.0, 5), Set(30.0, 3), Set(40.0, 2)), Warmups.plan(50.0, 15.0))
        assertEquals(listOf(Set(20.0, 10)), Warmups.plan(22.5, 20.0))
        assertEquals(emptyList<Set>(), Warmups.plan(20.0, 20.0))
    }

    @Test fun `without a bar the steps start from zero`() {
        assertEquals(listOf(Set(12.5, 5), Set(17.5, 3), Set(25.0, 2)), Warmups.plan(30.0, null))
        assertEquals(listOf(Set(2.5, 5)), Warmups.plan(4.0, null))
        assertEquals(emptyList<Set>(), Warmups.plan(0.0, null))
    }

    private fun session(vararg sets: SetValues, warmups: Int = 0): Session {
        var s = Session(clientId = "c", name = "W", startedAt = 0, bodyweight = 72.0)
        s = SessionOps.addExerciseBlock(s, ExerciseRef("Squat", ExerciseKind.WeightReps.fields), sets.toList())
        val ex = s.blocks.first().exercises.first()
        repeat(warmups) { s = SessionOps.addWarmup(s, ex.id) }
        return s
    }

    @Test fun `added before the first working set, after the warm-ups already there`() {
        val s0 = session(SetValues(weight = 100.0, reps = 5), SetValues(weight = 100.0, reps = 5), warmups = 1)
        val exId = s0.blocks.first().exercises.first().id
        val s = SessionOps.addWarmups(s0, exId, 20.0)
        val sets = s.blocks.first().exercises.first().sets
        assertEquals(listOf(100.0, 20.0, 40.0, 60.0, 80.0, 100.0, 100.0), sets.map { it.values.weight })
        assertEquals(listOf(5, 10, 5, 3, 2, 5, 5), sets.map { it.values.reps })
        assertTrue(sets.take(5).all { it.warmup && it.added && !it.done })
        assertEquals(sets.size, sets.map { it.id }.distinct().size)
        assertEquals(s0.nextId + 4, s.nextId)
    }

    @Test fun `nothing to go by - unchanged`() {
        val s0 = session(SetValues(reps = 5))
        assertSame(s0, SessionOps.addWarmups(s0, s0.blocks.first().exercises.first().id, 20.0))
    }
}

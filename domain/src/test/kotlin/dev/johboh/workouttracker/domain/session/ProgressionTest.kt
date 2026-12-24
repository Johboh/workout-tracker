package dev.johboh.workouttracker.domain.session

import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.SExercise
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.SetValues
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ProgressionTest {
    private val squat = ExerciseRef("Squat", listOf(Field.Weight, Field.Reps))
    private val raise = ExerciseRef("Hanging Leg Raise", listOf(Field.Bodyweight, Field.ExtraWeight, Field.Reps))
    private val plank = ExerciseRef("Plank", listOf(Field.Bodyweight, Field.ExtraWeight, Field.Time))

    private fun session(ref: ExerciseRef, vararg sets: SetValues): Session =
        SessionOps.addExerciseBlock(Session(clientId = "c", name = "W", startedAt = 0, bodyweight = 72.0), ref, sets.toList())

    private fun exercise(ref: ExerciseRef, vararg sets: SetValues): SExercise = session(ref, *sets).blocks[0].exercises[0]

    private fun done(weight: Double? = null, reps: Int? = null, extra: Double? = null, time: String? = null, distanceM: Double? = null, fail: Boolean = false, warmup: Boolean = false) =
        Entry(workout = "W", start = 1, exercise = "X", weight = weight, reps = reps, extraWeight = extra, time = time, distanceM = distanceM, fail = fail, warmup = warmup)

    /** A session at [kg] with these reps. */
    private fun at(kg: Double, vararg reps: Int) = reps.map { done(kg, it) }

    private fun three(kg: Double, reps: Int) = exercise(squat, *Array(3) { SetValues(weight = kg, reps = reps) })

    @Test fun `the same weight four times - try the next, on the working sets only`() {
        var s = session(squat, *Array(3) { SetValues(weight = 55.0, reps = 10) })
        s = SessionOps.addWarmup(s, s.blocks[0].exercises[0].id)
        s = SessionOps.setValue(s, s.blocks[0].exercises[0].sets[0].id, Field.Weight, 20.0)
        val past = List(4) { listOf(done(20.0, 10, warmup = true)) + at(55.0, 10, 10, 10) }
        val g = Progression.suggest(s.blocks[0].exercises[0], past, every = 4)!!
        assertEquals(Field.Weight, g.field)
        assertEquals(57.5, g.to!!, 0.0)
        assertEquals(2.5, g.step!!, 0.0)
        assertEquals(4, g.times)
        val out = Progression.apply(s, g).blocks[0].exercises[0]
        assertEquals(listOf(57.5, 57.5, 57.5), out.sets.filter { !it.warmup }.map { it.values.weight })
        assertEquals(listOf<Double?>(20.0), out.sets.filter { it.warmup }.map { it.values.weight })
        assertNull("taken: no longer offered", Progression.suggest(out, past, every = 4))
    }

    @Test fun `reminds at 4, 8 and 12 times, not in between, and never when off`() {
        val ex = three(55.0, 10)
        val shown = (1..13).filter { n -> Progression.suggest(ex, List(n) { at(55.0, 10, 10, 10) }, every = 4) != null }
        assertEquals(listOf(4, 8, 12), shown)
        assertEquals(8, Progression.suggest(ex, List(8) { at(55.0, 10, 10, 10) }, every = 4)!!.times)
        assertNull(Progression.suggest(ex, List(4) { at(55.0, 10, 10, 10) }, every = 0))
        assertNull(Progression.suggest(ex, emptyList(), every = 4))
    }

    @Test fun `a new weight or more reps starts the count over, fewer reps do not`() {
        val ex = three(35.0, 8)
        fun times(vararg past: List<Entry>) = Progression.standstill(past.toList(), Field.Weight, Field.Reps)
        assertEquals(1, times(at(35.0, 8, 8, 8), at(35.0, 8, 8, 7), at(35.0, 8, 8, 7)))
        assertEquals(2, times(at(35.0, 8, 8, 8), at(35.0, 8, 8, 8), at(32.5, 8, 8, 8)))
        assertEquals(3, times(at(35.0, 8, 8, 7), at(35.0, 8, 8, 8), at(35.0, 8, 8, 8)))
        assertEquals("a set more is progress", 1, times(at(35.0, 8, 8, 8), at(35.0, 8, 8)))
        assertEquals("a lighter set raised is progress", 1, times(at(24.0, 8) + at(22.0, 10), at(24.0, 8) + at(20.0, 10)))
        assertNull(Progression.suggest(ex, listOf(at(35.0, 8, 8, 8), at(35.0, 8, 8, 7)), every = 2))
        assertNotNull(Progression.suggest(ex, listOf(at(35.0, 8, 8, 8), at(35.0, 8, 8, 8)), every = 2))
    }

    @Test fun `sets that differ, a set to failure, or a plan that moved - stay`() {
        fun suggest(ex: SExercise, last: List<Entry>) = Progression.suggest(ex, List(4) { last }, every = 4)
        val uneven = exercise(squat, SetValues(weight = 35.0, reps = 8), SetValues(weight = 35.0, reps = 8), SetValues(weight = 35.0, reps = 7))
        assertNull("the last rep first", suggest(uneven, at(35.0, 8, 8, 7)))
        assertNull("short of the plan", suggest(three(55.0, 10), at(55.0, 9, 9, 9)))
        assertNull("to failure", suggest(three(55.0, 10), at(55.0, 10, 10) + done(55.0, 10, fail = true)))
        assertNull("planned heavier", suggest(three(55.0, 10), at(52.5, 10, 10, 10)))
        assertNull("planned lighter", suggest(three(50.0, 10), at(52.5, 10, 10, 10)))
        assertNull("fewer sets last time", suggest(three(55.0, 10), at(55.0, 10, 10)))
    }

    @Test fun `nothing once a set of it is done`() {
        var s = session(squat, SetValues(weight = 55.0, reps = 10))
        s = SessionOps.tick(s, s.blocks[0].exercises[0].sets[0].id, 5)
        assertNull(Progression.suggest(s.blocks[0].exercises[0], List(4) { at(55.0, 10) }, every = 4))
    }

    @Test fun `dumbbells go to the next one there is`() {
        val mine = listOf(9.0, 10.0, 11.0, 12.5, 21.0, 23.5, 31.0, 48.0)
        assertEquals(23.5, Progression.nextWeight(21.0, mine), 0.0)
        assertEquals(11.0, Progression.nextWeight(10.0, mine), 0.0)
        assertEquals("too far: a gap in the log", 26.0, Progression.nextWeight(23.5, mine), 0.0)
        assertEquals("the heaviest so far", 50.5, Progression.nextWeight(48.0, mine), 0.0)

        val row = ExerciseRef("Dumbbell Row", listOf(Field.Weight, Field.Reps))
        val pyramid = exercise(row, SetValues(weight = 10.0, reps = 10), SetValues(weight = 21.0, reps = 8))
        val g = Progression.suggest(pyramid, List(4) { at(10.0, 10) + at(21.0, 8) }, every = 4, weights = mine)!!
        assertEquals(listOf(11.0, 23.5), g.values.values.toList())
        assertNull(g.to)
        assertNull(g.step)
    }

    @Test fun `bodyweight with no extra weight - one more rep, a plank 5 s more, max sets left out`() {
        val r = Progression.suggest(exercise(raise, SetValues(extraWeight = 0.0, reps = 10)), List(4) { listOf(done(reps = 10, extra = 0.0)) }, every = 4)!!
        assertEquals(Field.Reps, r.field)
        assertEquals(11.0, r.to!!, 0.0)

        val p = exercise(plank, SetValues(extraWeight = 0.0, timeSec = 45))
        assertEquals(50.0, Progression.suggest(p, List(4) { listOf(done(extra = 0.0, time = "00:00:45")) }, every = 4)!!.to!!, 0.0)

        var s = session(raise, SetValues(extraWeight = 0.0, reps = 8))
        s = SessionOps.setMax(s, s.blocks[0].exercises[0].sets[0].id, true)
        assertNull("as many as possible: no target to beat", Progression.suggest(s.blocks[0].exercises[0], List(4) { listOf(done(reps = 9, extra = 0.0)) }, every = 4))
    }

    @Test fun `extra weight goes up when there is some`() {
        val ex = exercise(raise, SetValues(extraWeight = 5.0, reps = 10))
        val g = Progression.suggest(ex, List(4) { listOf(done(reps = 10, extra = 5.0)) }, every = 4)!!
        assertEquals(Field.ExtraWeight, g.field)
        assertEquals(7.5, g.to!!, 0.0)
    }

    @Test fun `a carry gets heavier, cardio gets nothing`() {
        val carry = ExerciseRef("Suitcase Carry", listOf(Field.Weight, Field.DistanceM))
        val c = exercise(carry, SetValues(weight = 24.0, distanceM = 32.0))
        assertEquals(26.5, Progression.suggest(c, List(4) { listOf(done(24.0, distanceM = 32.0)) }, every = 4)!!.to!!, 0.0)

        val row = ExerciseRef("Rowing (Machine)", listOf(Field.DistanceKM, Field.Time))
        val r = exercise(row, SetValues(distanceKM = 2.0, timeSec = 480))
        val rows = List(4) { listOf(Entry(workout = "W", start = 1, exercise = "Rowing (Machine)", distanceKM = 2.0, time = "00:08:00")) }
        assertNull(Progression.suggest(r, rows, every = 4))
    }
}

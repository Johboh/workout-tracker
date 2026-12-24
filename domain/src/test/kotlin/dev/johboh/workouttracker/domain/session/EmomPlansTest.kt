package dev.johboh.workouttracker.domain.session

import dev.johboh.workouttracker.domain.model.ExerciseKind
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.SessionMode
import dev.johboh.workouttracker.domain.model.SetValues
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmomPlansTest {
    private val carry = ExerciseRef("Suitcase Carry", ExerciseKind.WeightDistance.fields, 2)
    private val plank = ExerciseRef("Plank", ExerciseKind.BodyweightTime.fields)
    private val rdl = ExerciseRef("Romanian Deadlift", ExerciseKind.WeightReps.fields)
    private fun empty(mode: SessionMode = SessionMode.Live) = Session(clientId = "c", name = "W", startedAt = 0, bodyweight = 72.0, mode = mode)

    @Test fun `a plank done as 3_00 and 2_30 does not go into a 1_00 EMOM`() {
        val p = EmomPlans.prefill(plank.fields, emom = null, last = listOf(SetValues(timeSec = 180, extraWeight = 0.0), SetValues(timeSec = 150, extraWeight = 0.0)), intervalSec = 60) { "${it / 60}:${"%02d".format(it % 60)}" }
        assertNull(p.values.timeSec)
        assertEquals(0.0, p.values.extraWeight)
        assertEquals("Last time 3:00: longer than the interval, so left empty", p.note)
    }

    @Test fun `the last EMOM wins over the last time, and its most used values are taken`() {
        val emom = listOf(SetValues(weight = 24.0, distanceM = 32.0), SetValues(weight = 28.0, distanceM = 32.0), SetValues(weight = 28.0, distanceM = 32.0))
        val p = EmomPlans.prefill(carry.fields, emom, last = listOf(SetValues(weight = 40.0, distanceM = 20.0)), 60, emomWhen = "on 12 Dec")
        assertEquals(SetValues(weight = 28.0, distanceM = 32.0), p.values)
        assertEquals("From an EMOM on 12 Dec", p.note)
        // Not done in an EMOM: the most used working set; on a tie the first. Unplanned fields go.
        val last = EmomPlans.prefill(rdl.fields, null, listOf(SetValues(weight = 80.0, reps = 8, rpm = 3.0), SetValues(weight = 70.0, reps = 10)), 60)
        assertEquals(SetValues(weight = 80.0, reps = 8), last.values)
        assertEquals(SetValues(), EmomPlans.prefill(rdl.fields, null, null, 60).values)
    }

    @Test fun `a new EMOM gets about 10 minutes, and the same values in every minute`() {
        val plan = EmomPlans.forNew(listOf(carry, plank), mapOf("Plank" to EmomPlans.Prefill(SetValues(extraWeight = 0.0, timeSec = 45), null)))
        assertEquals(5, plan.rounds)
        assertEquals(4, EmomPlans.forNew(listOf(carry, plank, rdl)).rounds) // 12 min: whole rounds
        val s = EmomPlans.apply(empty(), plan, 0)
        val b = s.blocks.single()
        assertEquals(5, b.rounds)
        assertEquals(60, b.intervalSec)
        assertTrue(b.exercises[1].sets.all { it.values.timeSec == 45 })
        assertTrue(b.exercises[0].sets.all { it.values == SetValues() })
    }

    @Test fun `editing writes a changed line into every minute, and leaves a varying field alone`() {
        var s = EmomPlans.apply(empty(SessionMode.Edit(0, 1)), EmomPlans.forNew(listOf(carry, plank)), 0)
        val b = s.blocks.single()
        val carrySets = b.exercises[0].sets
        s = SessionOps.setValue(s, carrySets[0].id, Field.Weight, 24.0)
        s = SessionOps.setValue(s, carrySets[1].id, Field.Weight, 28.0)
        val plan = EmomPlans.forBlock(s, b.id)!!
        val line = plan.lines[0]
        assertEquals(setOf(Field.Weight), line.varies)
        assertNull(line.values.weight)
        // Distance typed, weight left empty ("varies"): weights stay as they were.
        val edited = plan.copy(lines = listOf(line.copy(values = line.values.copy(distanceM = 32.0)), plan.lines[1]))
        val out = EmomPlans.apply(s, edited, 0).blocks.single().exercises[0].sets
        assertEquals(listOf(24.0, 28.0, null, null, null), out.map { it.values.weight })
        assertTrue(out.all { it.values.distanceM == 32.0 })
        // A weight typed: every minute gets it.
        val weight = plan.copy(lines = listOf(line.copy(values = line.values.copy(weight = 20.0)), plan.lines[1]))
        assertTrue(EmomPlans.apply(s, weight, 0).blocks.single().exercises[0].sets.all { it.values.weight == 20.0 })
    }

    @Test fun `in a workout, done minutes keep their values and rounds, and the interval locks once started`() {
        var s = EmomPlans.apply(empty(), EmomPlans.forNew(listOf(carry, plank)), 0)
        val id = s.blocks.single().id
        s = SessionOps.startEmom(s, id, 1_000)
        // 2 min 30 s in: minutes 1 and 2 (round 1) ticked, round 2 running.
        s = SessionOps.reconcile(s, 151_000)
        val plan = EmomPlans.forBlock(s, id)!!
        assertTrue(EmomPlans.intervalLocked(s, plan))
        assertEquals(2, EmomPlans.minRounds(s, plan, 151_000))
        val line = plan.lines[0]
        val edited = plan.copy(intervalSec = 90, rounds = 1, lines = listOf(line.copy(values = line.values.copy(weight = 24.0)), plan.lines[1]))
        val b = EmomPlans.apply(s, edited, 151_000).blocks.single()
        assertEquals(60, b.intervalSec)
        assertEquals(2, b.rounds)
        assertEquals(listOf(null, 24.0), b.exercises[0].sets.map { it.values.weight })
    }

    @Test fun `more rounds copy the last, fewer go from the end, and added exercises get their line`() {
        var s = EmomPlans.apply(empty(SessionMode.Edit(0, 1)), EmomPlans.forNew(listOf(carry), minutes = 3), 0)
        val id = s.blocks.single().id
        val plan = EmomPlans.forBlock(s, id)!!
        val added = EmomPlans.withAdded(plan, listOf(plank, carry), mapOf("Plank" to EmomPlans.Prefill(SetValues(timeSec = 40), null)))
        assertEquals(listOf("Suitcase Carry", "Plank"), added.lines.map { it.ref.name })
        s = EmomPlans.apply(s, added.copy(rounds = 4), 0)
        val b = s.blocks.single()
        assertEquals(4, b.rounds)
        assertTrue(b.exercises[1].sets.all { it.values.timeSec == 40 })
        assertEquals(0, b.selectedInterval)
        val fewer = EmomPlans.apply(s, EmomPlans.forBlock(s, id)!!.copy(rounds = 2), 0).blocks.single()
        assertEquals(2, fewer.rounds)
        assertTrue(fewer.exercises.all { it.sets.size == 2 })
        assertFalse(EmomPlans.intervalLocked(s, added))
    }

    @Test fun `a value copied to the other minutes, or only to those after, and never over a done one`() {
        var s = EmomPlans.apply(empty(), EmomPlans.forNew(listOf(carry, plank)), 0) // 5 rounds
        val id = s.blocks.single().id
        val sets = { s.blocks.single().exercises[0].sets }
        s = SessionOps.setValue(s, sets()[2].id, Field.Weight, 28.0)
        s = SessionOps.setValue(s, sets()[2].id, Field.DistanceM, 32.0)
        assertEquals(2, SessionOps.copyTargets(s.blocks.single().exercises[0], 2, after = true, skipDone = true).size)
        assertEquals(4, SessionOps.copyTargets(s.blocks.single().exercises[0], 2, after = false, skipDone = true).size)
        assertEquals(listOf(null, null, 28.0, 28.0, 28.0), SessionOps.copyToRounds(s, sets()[2].id, after = true).blocks.single().exercises[0].sets.map { it.values.weight })
        // Round 1 done: copying to all leaves it alone.
        s = SessionOps.tick(s, sets()[0].id, 1_000)
        val all = SessionOps.copyToRounds(s, sets()[2].id, after = false).blocks.single().exercises[0].sets
        assertEquals(listOf(null, 28.0, 28.0, 28.0, 28.0), all.map { it.values.weight })
        assertTrue(all.drop(1).all { it.values.distanceM == 32.0 })
        // Nothing left to change: no targets, and the session stays the same.
        val again = SessionOps.copyToRounds(s, sets()[2].id, after = false)
        assertTrue(SessionOps.copyTargets(again.blocks.single().exercises[0], 2, after = false, skipDone = true).isEmpty())
        assertEquals(id, again.blocks.single().id)
    }
}

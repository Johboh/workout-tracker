package dev.johboh.workouttracker.domain.session

import dev.johboh.workouttracker.domain.format.DomainJson
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.ExerciseKind
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.RestTimer
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.SessionMode
import dev.johboh.workouttracker.domain.model.SetValues
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionOpsTest {
    private val row = ExerciseRef("Dumbbell Row", ExerciseKind.WeightReps.fields, volumeFactor = 2)
    private val a = ExerciseRef("A", ExerciseKind.WeightReps.fields)
    private val b = ExerciseRef("B", ExerciseKind.WeightReps.fields)
    private fun empty() = Session(clientId = "c", name = "W", startedAt = 0, bodyweight = 72.0)
    private val rest = SessionOps.TickOptions(restMs = 120_000)

    @Test fun `+ Set copies the previous set's values and flags, not its tick`() {
        var s = SessionOps.addExerciseBlock(empty(), row, listOf(SetValues(weight = 20.0, reps = 10)))
        val ex = s.blocks[0].exercises[0]
        s = SessionOps.setMax(s, ex.sets[0].id, true)
        s = SessionOps.tick(s, ex.sets[0].id, 100)
        s = SessionOps.addSet(s, ex.id)
        val (first, second) = s.blocks[0].exercises[0].sets
        assertEquals(first.values, second.values)
        assertTrue(second.max)
        assertNull(second.checkedAt)
        assertTrue(first.id != second.id)
    }

    @Test fun `+ Warm-up goes after existing warm-ups with the first working set's values`() {
        var s = SessionOps.addExerciseBlock(empty(), row, listOf(SetValues(weight = 30.0)))
        val exId = s.blocks[0].exercises[0].id
        s = SessionOps.addWarmup(s, exId)
        s = SessionOps.addWarmup(s, exId)
        val sets = s.blocks[0].exercises[0].sets
        assertEquals(listOf(true, true, false), sets.map { it.warmup })
        assertTrue(sets.all { it.values.weight == 30.0 })
    }

    @Test fun `ticking a normal set starts the rest timer, a circuit set does not`() {
        var s = SessionOps.addExerciseBlock(empty(), row)
        s = SessionOps.addRoundBlock(s, BlockType.Circuit, listOf(a, b), rounds = 2)
        val circuitSet = s.blocks[1].exercises[0].sets[0].id
        assertNull(SessionOps.tick(s, circuitSet, 1_000, rest).rest)
        val ticked = SessionOps.tick(s, s.blocks[0].exercises[0].sets[0].id, 1_000, rest)
        assertEquals(RestTimer.Running(121_000, 120_000), ticked.rest)
        assertEquals(1_000L, ticked.blocks[0].exercises[0].sets[0].checkedAt)
    }

    @Test fun `an EMOM going means no rest timer, and starting one clears an old one`() {
        var s = SessionOps.addExerciseBlock(empty(), row, listOf(SetValues(weight = 20.0, reps = 8), SetValues(weight = 20.0, reps = 8)))
        s = SessionOps.addRoundBlock(s, BlockType.Emom, listOf(a), rounds = 2, intervalSec = 60)
        val emom = s.blocks[1].id
        s = SessionOps.startRest(s, 0, 120_000)
        assertNotNull(s.rest)
        s = SessionOps.startEmom(s, emom, 200_000) // the rest is long over, but still shown
        assertNull(s.rest)
        assertTrue(SessionOps.emomOn(s, 200_000))
        val normal = s.blocks[0].exercises[0].sets[0].id
        assertNull(SessionOps.tick(s, normal, 210_000, rest).rest)
        assertSame(s, SessionOps.startRest(s, 210_000, 120_000))
        s = SessionOps.pauseEmom(s, emom, 230_000)
        assertTrue(SessionOps.emomOn(s, 500_000))
        assertNull(SessionOps.tick(s, normal, 500_000, rest).rest)
        // Over (both minutes ended), or stopped: rest timers are back.
        s = SessionOps.resumeEmom(s, emom, 230_000)
        assertTrue(!SessionOps.emomOn(s, 320_000))
        assertNotNull(SessionOps.tick(s, normal, 320_000, rest).rest)
        val stopped = SessionOps.stopEmom(SessionOps.resumeEmom(s, emom, 230_000), emom, 240_000)
        assertNotNull(SessionOps.startRest(stopped, 250_000, 120_000).rest)
    }

    @Test fun `ticking the workout's last set starts no rest timer and stops a running one`() {
        var s = SessionOps.addExerciseBlock(empty(), a, listOf(SetValues(weight = 20.0, reps = 8), SetValues(weight = 20.0, reps = 8)))
        val (first, last) = s.blocks[0].exercises[0].sets.map { it.id }
        s = SessionOps.tick(s, first, 1_000, rest)
        assertEquals(RestTimer.Running(121_000, 120_000), s.rest)
        s = SessionOps.tick(s, last, 2_000, rest)
        assertEquals(0, SessionOps.pendingCount(s))
        assertNull(s.rest)
        // Unticked and ticked again (a double tap): still none.
        s = SessionOps.tick(SessionOps.untick(s, last), last, 3_000, rest)
        assertNull(s.rest)
    }

    @Test fun `a completed circuit round moves to the next round when auto-advance is on`() {
        var s = SessionOps.addRoundBlock(empty(), BlockType.Circuit, listOf(a, b), rounds = 2)
        val block = s.blocks[0]
        s = SessionOps.tick(s, block.exercises[0].sets[0].id, 1)
        assertEquals(0, s.blocks[0].selectedRound)
        val noAdvance = SessionOps.tick(s, block.exercises[1].sets[0].id, 2, SessionOps.TickOptions(autoAdvance = false))
        assertEquals(0, noAdvance.blocks[0].selectedRound)
        s = SessionOps.tick(s, block.exercises[1].sets[0].id, 2)
        assertEquals(1, s.blocks[0].selectedRound)
        // The last round does not advance past the end.
        s = SessionOps.tick(s, block.exercises[0].sets[1].id, 3)
        s = SessionOps.tick(s, block.exercises[1].sets[1].id, 4)
        assertEquals(1, s.blocks[0].selectedRound)
    }

    @Test fun `adding a round adds one set to every exercise and shows it, removing one removes them`() {
        var s = SessionOps.addRoundBlock(empty(), BlockType.Circuit, listOf(a, b), rounds = 1) { SetValues(weight = 12.0) }
        val id = s.blocks[0].id
        s = SessionOps.addRound(s, id)
        s = SessionOps.addRound(s, id)
        assertEquals(3, s.blocks[0].rounds)
        assertEquals(2, s.blocks[0].selectedRound)
        assertTrue(s.blocks[0].exercises.all { e -> e.sets.size == 3 && e.sets.all { it.values.weight == 12.0 } })
        s = SessionOps.removeRound(s, id, 0)
        assertEquals(2, s.blocks[0].rounds)
        assertEquals(1, s.blocks[0].selectedRound)
        assertTrue(s.blocks[0].exercises.all { it.sets.size == 2 })
        s = SessionOps.removeRound(s, id, 1)
        s = SessionOps.removeRound(s, id, 0)
        assertTrue("removing the only round removes the block", s.blocks.isEmpty())
    }

    @Test fun `deleting a set can be undone, also when it took the block with it`() {
        var s = SessionOps.addExerciseBlock(empty(), row, listOf(SetValues(reps = 1), SetValues(reps = 2)))
        s = SessionOps.addExerciseBlock(s, a, listOf(SetValues(reps = 9)))
        val before = s
        val (afterOne, d1) = SessionOps.deleteSet(s, s.blocks[0].exercises[0].sets[0].id)!!
        assertEquals(listOf(2), afterOne.blocks[0].exercises[0].sets.map { it.values.reps })
        assertEquals(before, SessionOps.restoreSet(afterOne, d1))

        val (afterBlock, d2) = SessionOps.deleteSet(s, s.blocks[1].exercises[0].sets[0].id)!!
        assertEquals(1, afterBlock.blocks.size)
        assertEquals(before, SessionOps.restoreSet(afterBlock, d2))
    }

    @Test fun `circuit sets cannot be deleted one by one`() {
        val s = SessionOps.addRoundBlock(empty(), BlockType.Circuit, listOf(a), rounds = 2)
        assertNull(SessionOps.deleteSet(s, s.blocks[0].exercises[0].sets[0].id))
    }

    @Test fun `changing the exercise keeps the sets`() {
        var s = SessionOps.addExerciseBlock(empty(), a, listOf(SetValues(weight = 20.0, reps = 8)))
        val ex = s.blocks[0].exercises[0]
        s = SessionOps.changeExercise(s, ex.id, row)
        val changed = s.blocks[0].exercises[0]
        assertEquals("Dumbbell Row", changed.name)
        assertEquals(2, changed.volumeFactor)
        assertEquals(ex.sets, changed.sets)
    }

    @Test fun `untick clears the time, mark all done ticks the rest`() {
        var s = SessionOps.addExerciseBlock(empty(), a, listOf(SetValues(), SetValues(), SetValues()))
        val ids = s.blocks[0].exercises[0].sets.map { it.id }
        s = SessionOps.tick(s, ids[0], 10)
        s = SessionOps.tick(s, ids[1], 20)
        s = SessionOps.untick(s, ids[1])
        assertEquals(2, SessionOps.pendingCount(s))
        s = SessionOps.markAllDone(s, 99)
        assertEquals(listOf(10L, 99L, 99L), s.sets.map { it.checkedAt }.toList())
        assertSame(s, SessionOps.markAllDone(s, 100))
    }

    @Test fun `editing a past workout ticks at that workout's end and runs no rest timer`() {
        var s = SessionOps.addExerciseBlock(empty().copy(mode = SessionMode.Edit(0, 5_000)), a)
        s = SessionOps.tick(s, s.blocks[0].exercises[0].sets[0].id, now = 999_999_999, options = rest)
        assertEquals(5_000L, s.sets.single().checkedAt)
        assertNull(s.rest)
    }

    @Test fun `values, reordering and no-op detection`() {
        var s = SessionOps.addExerciseBlock(empty(), a)
        s = SessionOps.addExerciseBlock(s, b)
        val setId = s.blocks[0].exercises[0].sets[0].id
        s = SessionOps.setValue(s, setId, Field.Reps, 7.6)
        assertEquals(8, s.blocks[0].exercises[0].sets[0].values.reps)
        assertSame(s, SessionOps.setValue(s, setId, Field.Reps, 8.0))
        s = SessionOps.moveBlock(s, s.blocks[1].id, 0)
        assertEquals(listOf("B", "A"), s.blocks.map { it.exercises[0].name })
        assertSame(s, SessionOps.selectRound(s, 12345, 0))
    }

    @Test fun `rest timer pause, resume and reset are computed from timestamps`() {
        var s = SessionOps.startRest(empty(), now = 0, durationMs = 120_000)
        s = SessionOps.pauseRest(s, now = 30_000)
        assertEquals(RestTimer.Paused(90_000, 120_000), s.rest)
        s = SessionOps.resumeRest(s, now = 100_000)
        assertEquals(RestTimer.Running(190_000, 120_000), s.rest)
        s = SessionOps.resetRest(s, now = 150_000)
        assertEquals(RestTimer.Running(270_000, 120_000), s.rest)
        assertNull(SessionOps.dismissRest(s).rest)
    }

    @Test fun `the session survives a round trip through its stored JSON`() {
        var s = SessionOps.addRoundBlock(empty(), BlockType.Emom, listOf(a, b), rounds = 2, intervalSec = 90)
        s = SessionOps.addExerciseBlock(s, row, listOf(SetValues(weight = 31.0, reps = 8, timeSec = 45)))
        s = SessionOps.startEmom(s, s.blocks[0].id, 1_000)
        s = s.copy(rest = RestTimer.Running(62_000, 60_000), mode = SessionMode.Edit(1, 2))
        val json = DomainJson.local.encodeToString(Session.serializer(), s)
        assertEquals(s, DomainJson.local.decodeFromString(Session.serializer(), json))
        assertNotNull(s.blocks[0].emom)
    }
}

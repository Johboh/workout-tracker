package dev.johboh.workouttracker.domain.session

import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.ExerciseKind
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.SessionMode
import dev.johboh.workouttracker.domain.model.SetValues
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpNextTest {
    private fun ref(name: String) = ExerciseRef(name, ExerciseKind.WeightReps.fields)
    private fun empty() = Session(clientId = "c", name = "W", startedAt = 0, bodyweight = 72.0)
    private fun three() = List(3) { SetValues(weight = 60.0, reps = 8) }
    private fun next(s: Session, now: Long = 1_000) = UpNext.of(s, now)?.text

    private fun tick(s: Session, block: Int, exercise: Int, set: Int, at: Long): Session =
        SessionOps.tick(s, s.blocks[block].exercises[exercise].sets[set].id, at)

    @Test fun `the first set not done, numbered of the exercise's sets`() {
        var s = SessionOps.addExerciseBlock(empty(), ref("Romanian Deadlift"), three())
        assertEquals("Romanian Deadlift 1/3", next(s))
        s = tick(s, 0, 0, 0, 10)
        s = tick(s, 0, 0, 1, 20)
        assertEquals("Romanian Deadlift 3/3", next(s))
    }

    @Test fun `then the next exercise, and null when everything is done`() {
        var s = SessionOps.addExerciseBlock(empty(), ref("A"), three())
        s = SessionOps.addExerciseBlock(s, ref("B"), three())
        for (i in 0..2) s = tick(s, 0, 0, i, 10L + i)
        assertEquals("B 1/3", next(s))
        for (i in 0..2) s = tick(s, 1, 0, i, 20L + i)
        assertNull(next(s))
    }

    @Test fun `warm-ups are counted on their own`() {
        var s = SessionOps.addExerciseBlock(empty(), ref("Squat"), three())
        s = SessionOps.addWarmup(s, s.blocks[0].exercises[0].id)
        s = SessionOps.addWarmup(s, s.blocks[0].exercises[0].id)
        assertEquals("Squat warm-up 1/2", next(s))
        s = tick(s, 0, 0, 0, 10)
        s = tick(s, 0, 0, 1, 20)
        assertEquals("Squat 1/3", next(s))
    }

    @Test fun `a skipped exercise does not hold up the rest, and comes round again at the end`() {
        var s = SessionOps.addExerciseBlock(empty(), ref("A"), three())
        s = SessionOps.addExerciseBlock(s, ref("B"), three())
        s = SessionOps.addExerciseBlock(s, ref("C"), three())
        s = tick(s, 1, 0, 0, 10)
        assertEquals("B 2/3", next(s))
        s = tick(s, 1, 0, 1, 20)
        s = tick(s, 1, 0, 2, 30)
        assertEquals("C 1/3", next(s))
        for (i in 0..2) s = tick(s, 2, 0, i, 40L + i)
        assertEquals("A 1/3", next(s))
    }

    @Test fun `a circuit goes round by round`() {
        var s = SessionOps.addRoundBlock(empty(), BlockType.Circuit, listOf(ref("Push-up"), ref("Row")), rounds = 3)
        assertEquals("Push-up 1/3", next(s))
        s = tick(s, 0, 0, 0, 10)
        assertEquals("Row 1/3", next(s))
        s = tick(s, 0, 1, 0, 20)
        assertEquals("Push-up 2/3", next(s))
    }

    @Test fun `a running EMOM shows its current interval and counts down to its end`() {
        var s = SessionOps.addExerciseBlock(empty(), ref("A"), three())
        s = SessionOps.addRoundBlock(s, BlockType.Emom, listOf(ref("Swing"), ref("Burpee")), rounds = 5, intervalSec = 60)
        s = SessionOps.startEmom(s, s.blocks[1].id, 100_000)
        assertEquals("Swing 1/5", next(s, 110_000))
        assertEquals(160_000L, UpNext.timerEndsAt(s, 110_000))
        assertEquals("Burpee 1/5", next(s, 170_000))
        assertEquals("Swing 2/5", next(s, 230_000))
        assertEquals(280_000L, UpNext.timerEndsAt(s, 230_000))
    }

    @Test fun `a stopped EMOM's undone sets are not next`() {
        var s = SessionOps.addRoundBlock(empty(), BlockType.Emom, listOf(ref("Swing")), rounds = 3, intervalSec = 60)
        s = SessionOps.addExerciseBlock(s, ref("A"), three())
        s = SessionOps.startEmom(s, s.blocks[0].id, 0)
        s = SessionOps.stopEmom(s, s.blocks[0].id, 30_000)
        assertEquals("A 1/3", next(s, 40_000))
    }

    @Test fun `the countdown is the rest timer, until it runs out`() {
        var s = SessionOps.addExerciseBlock(empty(), ref("A"), three())
        assertNull(UpNext.timerEndsAt(s, 0))
        s = SessionOps.tick(s, s.blocks[0].exercises[0].sets[0].id, 10_000, SessionOps.TickOptions(restMs = 90_000))
        assertEquals(100_000L, UpNext.timerEndsAt(s, 20_000))
        assertNull(UpNext.timerEndsAt(s, 100_000))
        s = SessionOps.pauseRest(s, 50_000)
        assertNull(UpNext.timerEndsAt(s, 60_000))
    }

    @Test fun `no countdown when editing a saved workout`() {
        var s = SessionOps.addExerciseBlock(empty(), ref("A"), three())
        s = SessionOps.tick(s, s.blocks[0].exercises[0].sets[0].id, 10_000, SessionOps.TickOptions(restMs = 90_000))
        s = s.copy(mode = SessionMode.Edit(0, 1))
        assertNull(UpNext.timerEndsAt(s, 20_000))
    }

    /** The focus as "A" (an exercise) or "Push-up+Row r1" (a round), and the set next in it. */
    private fun focus(s: Session, now: Long = 1_000): String? = UpNext.focus(s, now)?.let { f ->
        val names = f.block.exercises.joinToString("+") { it.name }
        val (e, i) = f.block.exercises.firstNotNullOf { e -> e.sets.indexOfFirst { it.id == f.setId }.takeIf { it >= 0 }?.let { e to it } }
        "$names${f.round?.let { " r${it + 1}" }.orEmpty()}: ${e.name} ${i + 1}"
    }

    @Test fun `the exercise trained stays until all its sets are done, also out of order`() {
        var s = SessionOps.addExerciseBlock(empty(), ref("A"), three())
        s = SessionOps.addExerciseBlock(s, ref("B"), three())
        assertEquals("A: A 1", focus(s))
        s = tick(s, 0, 0, 2, 10)
        assertEquals("A: A 1", focus(s))
        s = tick(s, 0, 0, 0, 20)
        assertEquals("A: A 2", focus(s))
        s = tick(s, 0, 0, 1, 30)
        assertEquals("B: B 1", focus(s))
        for (i in 0..2) s = tick(s, 1, 0, i, 40L + i)
        assertNull(focus(s))
    }

    @Test fun `a circuit is trained a round at a time`() {
        var s = SessionOps.addRoundBlock(empty(), BlockType.Circuit, listOf(ref("Push-up"), ref("Row")), rounds = 2)
        s = tick(s, 0, 1, 0, 10)
        assertEquals("Push-up+Row r1: Push-up 1", focus(s))
        s = tick(s, 0, 0, 0, 20)
        assertEquals("Push-up+Row r2: Push-up 2", focus(s))
    }

    @Test fun `a running EMOM is what is trained, and a stopped one no longer`() {
        var s = SessionOps.addExerciseBlock(empty(), ref("A"), three())
        s = SessionOps.addRoundBlock(s, BlockType.Emom, listOf(ref("Swing"), ref("Burpee")), rounds = 5, intervalSec = 60)
        s = SessionOps.startEmom(s, s.blocks[1].id, 0)
        assertEquals("Swing+Burpee r2: Burpee 2", focus(s, 190_000))
        s = SessionOps.reconcile(s, 190_000)
        s = SessionOps.stopEmom(s, s.blocks[1].id, 190_000)
        assertEquals("A: A 1", focus(s, 200_000))
    }

    @Test fun `nothing is trained while a saved workout is edited`() {
        val s = SessionOps.addExerciseBlock(empty(), ref("A"), three()).copy(mode = SessionMode.Edit(0, 1))
        assertNull(UpNext.focus(s, 0))
    }
}

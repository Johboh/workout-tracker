package dev.johboh.workouttracker.domain.time

import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.ExerciseKind
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.SessionMode
import dev.johboh.workouttracker.domain.model.SetValues
import dev.johboh.workouttracker.domain.session.SessionOps
import dev.johboh.workouttracker.domain.time.FinishTimes.Problem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FinishTimesTest {
    private val min = 60_000L
    private val hour = 60 * min
    private val start = 1_000_000_000L

    private fun session(tickAt: Long?): Session {
        var s = Session(clientId = "c", name = "W", startedAt = start, bodyweight = 72.0)
        s = SessionOps.addExerciseBlock(s, ExerciseRef("A", ExerciseKind.WeightReps.fields), listOf(SetValues(), SetValues()))
        if (tickAt != null) s = SessionOps.tick(s, s.sets.first().id, tickAt)
        return s
    }

    @Test fun `defaults are the start and now`() {
        val d = FinishTimes.defaults(session(start + 20 * min), now = start + 40 * min)
        assertEquals(FinishTimes.Defaults(start, start + 40 * min, endFromLastTick = false), d)
    }

    @Test fun `left open for more than 3 h, the end proposed is the last tick + 5 min`() {
        val lastTick = start + 40 * min
        val d = FinishTimes.defaults(session(lastTick), now = lastTick + 3 * hour + 1)
        assertEquals(FinishTimes.Defaults(start, lastTick + 5 * min, endFromLastTick = true), d)
        // Exactly 3 h is not "more than 3 h".
        assertFalse(FinishTimes.defaults(session(lastTick), now = lastTick + 3 * hour).endFromLastTick)
        // With no ticks at all there is nothing to go by.
        assertFalse(FinishTimes.defaults(session(null), now = start + 10 * hour).endFromLastTick)
    }

    @Test fun `editing a past workout defaults to its own start and end`() {
        val s = session(null).copy(mode = SessionMode.Edit(start, start + hour))
        assertEquals(FinishTimes.Defaults(start, start + hour, false), FinishTimes.defaults(s, now = start + 99 * hour))
    }

    @Test fun `validation - the end after the start, nothing in the future`() {
        val now = start + hour
        assertTrue(FinishTimes.validate(start, now, now).isEmpty())
        assertEquals(listOf(Problem.EndNotAfterStart), FinishTimes.validate(start, start, now))
        assertEquals(listOf(Problem.EndInFuture), FinishTimes.validate(start, now + 1, now))
        assertEquals(listOf(Problem.EndNotAfterStart, Problem.StartInFuture, Problem.EndInFuture), FinishTimes.validate(now + 5, now + 2, now))
    }

    @Test fun `a duration in hours and minutes`() {
        assertEquals("0 min", FinishTimes.formatDuration(59_000))
        assertEquals("31 min", FinishTimes.formatDuration(31 * min + 59_000))
        assertEquals("1 h 00 min", FinishTimes.formatDuration(hour))
        assertEquals("2 h 05 min", FinishTimes.formatDuration(2 * hour + 5 * min))
    }

    private fun sixSets(): Session =
        SessionOps.addExerciseBlock(Session(clientId = "c", name = "W", startedAt = start, bodyweight = 72.0), ExerciseRef("A", ExerciseKind.WeightReps.fields), List(6) { SetValues() })

    @Test fun `the estimated end - the default pace until 3 sets are done`() {
        var s = sixSets()
        assertEquals(start + 6 * 150_000L, FinishTimes.estimatedEnd(s, start))
        s = SessionOps.tick(s, s.sets.first().id, start + 10 * min)
        assertEquals(start + 10 * min + 5 * 150_000L, FinishTimes.estimatedEnd(s, start + 10 * min))
    }

    @Test fun `the estimated end - the measured pace, kept between 45 s and 6 min`() {
        var s = sixSets()
        val ids = s.sets.map { it.id }.toList()
        // 3 sets in 9 min: 3 min a set, 3 left.
        for ((i, id) in ids.take(3).withIndex()) s = SessionOps.tick(s, id, start + (i + 1) * 3 * min)
        assertEquals(start + 10 * min + 9 * min, FinishTimes.estimatedEnd(s, start + 10 * min))
        // Ticked within seconds of each other (after the fact): 45 s a set.
        var fast = sixSets()
        for (id in ids.take(3)) fast = SessionOps.tick(fast, id, start + 30_000)
        assertEquals(start + min + 3 * 45_000L, FinishTimes.estimatedEnd(fast, start + min))
    }

    @Test fun `the estimated end - an EMOM's sets take their interval`() {
        var s = Session(clientId = "c", name = "W", startedAt = start, bodyweight = 72.0)
        s = SessionOps.addRoundBlock(s, BlockType.Emom, listOf(ExerciseRef("A", ExerciseKind.WeightReps.fields)), rounds = 4, intervalSec = 90)
        assertEquals(start + 4 * 90_000L, FinishTimes.estimatedEnd(s, start))
    }

    @Test fun `no estimated end when all is done, or when editing`() {
        var s = session(null)
        for (id in s.sets.map { it.id }.toList()) s = SessionOps.tick(s, id, start + min)
        assertNull(FinishTimes.estimatedEnd(s, start + 2 * min))
        val edit = session(null).copy(mode = SessionMode.Edit(originalStart = start, originalEnd = start + hour))
        assertNull(FinishTimes.estimatedEnd(edit, start))
    }
}

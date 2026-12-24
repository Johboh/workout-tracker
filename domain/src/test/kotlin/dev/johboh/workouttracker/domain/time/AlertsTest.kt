package dev.johboh.workouttracker.domain.time

import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.ExerciseKind
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.SessionMode
import dev.johboh.workouttracker.domain.session.SessionOps
import dev.johboh.workouttracker.domain.time.Alerts.Alert
import dev.johboh.workouttracker.domain.time.Alerts.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertsTest {
    private val burpee = ExerciseRef("Burpee", ExerciseKind.BodyweightReps.fields)
    private val swing = ExerciseRef("Kettlebell Swing", ExerciseKind.WeightReps.fields)
    private val t0 = 1_800_000_000_000L

    private fun emom(intervalSec: Int, rounds: Int, vararg refs: ExerciseRef): Session {
        val s = SessionOps.addRoundBlock(
            Session(clientId = "c", name = "W", startedAt = t0, bodyweight = 72.0),
            BlockType.Emom, refs.toList(), rounds = rounds, intervalSec = intervalSec,
        )
        return SessionOps.startEmom(s, s.blocks.first().id, t0)
    }

    @Test fun `a 60 s interval beeps at the start, at half time, twice 5 s before the end, and a long tone after the last`() {
        val s = emom(60, 1, burpee)
        assertEquals(
            listOf(
                Alert(t0, Kind.Beep),
                Alert(t0 + 30_000, Kind.Beep),
                Alert(t0 + 55_000, Kind.DoubleBeep),
                Alert(t0 + 60_000, Kind.LongTone),
            ),
            Alerts.upcoming(s, t0),
        )
    }

    @Test fun `a 90 s interval with two exercises has the cues of each interval`() {
        val s = emom(90, 1, burpee, swing)
        val alerts = Alerts.upcoming(s, t0)
        assertEquals(
            listOf(0L, 45_000, 85_000, 90_000, 135_000, 175_000, 180_000).map { t0 + it },
            alerts.map { it.at },
        )
        assertEquals(Kind.Beep, alerts[3].kind) // the second interval starts with one beep
        assertEquals(Kind.LongTone, alerts.last().kind)
    }

    @Test fun `next gives what is due first, from any moment, as after the process was killed`() {
        val s = emom(60, 3, burpee)
        assertEquals(listOf(Alert(t0 + 115_000, Kind.DoubleBeep)), Alerts.next(s, t0 + 100_000))
        assertEquals(listOf(Alert(t0 + 180_000, Kind.LongTone)), Alerts.next(s, t0 + 179_000))
        assertTrue(Alerts.next(s, t0 + 180_001).isEmpty())
    }

    @Test fun `a short interval has no warning that would come before the half-way beep`() {
        val s = emom(8, 1, burpee)
        assertEquals(listOf(Kind.Beep, Kind.Beep, Kind.LongTone), Alerts.upcoming(s, t0).map { it.kind })
    }

    @Test fun `a stopped EMOM is silent`() {
        val s = emom(60, 3, burpee)
        val stopped = SessionOps.stopEmom(s, s.blocks.first().id, t0 + 70_000)
        assertTrue(Alerts.upcoming(stopped, t0 + 70_000).isEmpty())
    }

    @Test fun `the rest timer ends with its own alert, merged in time order`() {
        // Set directly: a rest timer cannot be started while an EMOM is going (it is cleared then).
        val s = emom(60, 1, burpee).copy(rest = dev.johboh.workouttracker.domain.model.RestTimer.Running(t0 + 50_000, 40_000))
        assertEquals(Alert(t0 + 50_000, Kind.RestDone), Alerts.upcoming(s, t0 + 40_000)[0])
        val paused = SessionOps.pauseRest(s, t0 + 20_000)
        assertTrue(Alerts.upcoming(paused, t0).none { it.kind == Kind.RestDone })
    }

    @Test fun `two EMOMs cueing at the same moment make one sound`() {
        val one = emom(60, 1, burpee)
        val two = SessionOps.addRoundBlock(one, BlockType.Emom, listOf(swing), rounds = 1, intervalSec = 60)
        val both = SessionOps.startEmom(two, two.blocks.last().id, t0)
        assertEquals(4, Alerts.upcoming(both, t0).size)
    }

    @Test fun `editing a past workout has no sounds`() {
        val s = emom(60, 1, burpee).copy(mode = SessionMode.Edit(t0, t0 + 3_600_000))
        assertTrue(Alerts.upcoming(s, t0).isEmpty())
    }
}

package dev.johboh.workouttracker.domain.session

import dev.johboh.workouttracker.domain.format.DomainJson
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.ExerciseKind
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.HowLogged
import dev.johboh.workouttracker.domain.model.RestTimer
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.SessionMode
import dev.johboh.workouttracker.domain.model.SetValues
import dev.johboh.workouttracker.domain.time.Alerts
import dev.johboh.workouttracker.domain.time.HoldMath
import dev.johboh.workouttracker.domain.time.HoldMath.Phase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Holding a timed set (a plank): get-ready, countdown or stopwatch, two sides, logging. */
class HoldTest {
    private val plank = ExerciseRef("Plank", ExerciseKind.BodyweightTime.fields)
    private val pulldown = ExerciseRef("Lat Pulldown", ExerciseKind.WeightReps.fields)
    private val rower = ExerciseRef("Rowing (Machine)", ExerciseKind.CardioMachine.fields)
    private val options = SessionOps.TickOptions(restMs = 90_000)
    private fun empty() = Session(clientId = "c", name = "W", startedAt = 0, bodyweight = 72.0)

    /** A plank of [times] seconds per set (null: none planned), and a pulldown after it. */
    private fun workout(vararg times: Int?): Session {
        var s = SessionOps.addExerciseBlock(empty(), plank, times.map { SetValues(timeSec = it) })
        s = SessionOps.addExerciseBlock(s, pulldown, listOf(SetValues(weight = 50.0, reps = 10)))
        return s
    }

    private fun Session.plankSets() = blocks[0].exercises[0].sets

    @Test fun `a countdown logs its time and ticks the set when it runs out`() {
        var s = workout(60, 60)
        val set = s.plankSets()[0].id
        s = SessionOps.startRest(s, 0, 90_000)
        s = SessionOps.startHold(s, set, now = 1_000, sides = 1, options = options)
        val h = s.hold!!
        assertNull("the rest is over", s.rest)
        assertEquals(3_000L, h.startsAt)
        assertEquals(Phase.GetReady, HoldMath.position(h, 1_500)!!.phase)
        assertEquals(Phase.Hold, HoldMath.position(h, 3_000)!!.phase)
        assertEquals(30_000L, HoldMath.position(h, 33_000)!!.remainingMs)
        assertEquals(63_000L, HoldMath.endsAt(h))

        // Not yet: nothing changes.
        assertSame(s, SessionOps.reconcile(s, 62_999))
        // Seen late (the app was in the background): logged at the moment it ended.
        s = SessionOps.reconcile(s, 70_000)
        assertNull(s.hold)
        val done = s.plankSets()[0]
        assertEquals(63_000L, done.checkedAt)
        assertEquals(60, done.values.timeSec)
        assertEquals(RestTimer.Running(153_000, 90_000), s.rest)
    }

    @Test fun `stopped early, the time held is logged`() {
        var s = workout(60)
        val set = s.plankSets()[0].id
        s = SessionOps.startHold(s, set, now = 0, sides = 1, options = options)
        s = SessionOps.stopHold(s, now = 2_000 + 41_400)
        assertNull(s.hold)
        assertEquals(41, s.plankSets()[0].values.timeSec)
        assertEquals(43_400L, s.plankSets()[0].checkedAt)
    }

    @Test fun `stopped during the get-ready, nothing is logged`() {
        var s = workout(60)
        val set = s.plankSets()[0].id
        s = SessionOps.stopHold(SessionOps.startHold(s, set, now = 0, sides = 1), now = 1_000)
        assertNull(s.hold)
        assertFalse(s.plankSets()[0].done)
        assertEquals(60, s.plankSets()[0].values.timeSec)
    }

    @Test fun `cancel logs nothing, and plus or minus changes the time to hold`() {
        var s = workout(60)
        val set = s.plankSets()[0].id
        s = SessionOps.startHold(s, set, now = 0, sides = 1)
        s = SessionOps.adjustHold(s, HoldMath.ADJUST_MS)
        assertEquals(75_000L, s.hold!!.targetMs)
        s = SessionOps.adjustHold(SessionOps.adjustHold(SessionOps.adjustHold(SessionOps.adjustHold(SessionOps.adjustHold(s, -15_000), -15_000), -15_000), -15_000), -15_000)
        assertEquals(HoldMath.MIN_TARGET_MS, s.hold!!.targetMs)
        s = SessionOps.cancelHold(s)
        assertNull(s.hold)
        assertFalse(s.plankSets()[0].done)
    }

    @Test fun `without a planned time it is a stopwatch, stopped by hand`() {
        var s = workout(null)
        val set = s.plankSets()[0].id
        s = SessionOps.startHold(s, set, now = 0, sides = 1, options = options)
        assertNull(s.hold!!.targetMs)
        assertNull(HoldMath.endsAt(s.hold!!))
        val p = HoldMath.position(s.hold!!, 2_000 + 95_000)!!
        assertEquals(Phase.Hold, p.phase)
        assertNull(p.remainingMs)
        assertSame("never ends by itself", s, SessionOps.reconcile(s, 10_000_000))
        s = SessionOps.stopHold(s, now = 2_000 + 95_000)
        assertEquals(95, s.plankSets()[0].values.timeSec)
        assertTrue(s.plankSets()[0].done)
    }

    @Test fun `two sides are side 1, a switch pause and side 2, logged as the time per side`() {
        var s = workout(30)
        val set = s.plankSets()[0].id
        s = SessionOps.startHold(s, set, now = 0, sides = 2, options = options)
        val h = s.hold!!
        // 2 s get-ready, 30 s, 5 s switch, 30 s.
        assertEquals(32_000L, HoldMath.side1EndsAt(h))
        assertEquals(37_000L, HoldMath.side2StartsAt(h))
        assertEquals(67_000L, HoldMath.endsAt(h))
        assertEquals(Phase.Hold to 1, HoldMath.position(h, 31_999)!!.let { it.phase to it.side })
        assertEquals(Phase.Switch to 2, HoldMath.position(h, 32_000)!!.let { it.phase to it.side })
        assertEquals(Phase.Hold to 2, HoldMath.position(h, 37_000)!!.let { it.phase to it.side })
        assertNull(HoldMath.position(h, 67_000))
        s = SessionOps.reconcile(s, 67_000)
        assertEquals(30, s.plankSets()[0].values.timeSec)
        assertEquals(67_000L, s.plankSets()[0].checkedAt)

        // Stopped 20 s into side 2: the shorter side counts.
        var early = SessionOps.startHold(workout(30), set, now = 0, sides = 2)
        early = SessionOps.stopHold(early, now = 37_000 + 20_000)
        assertEquals(20, early.plankSets()[0].values.timeSec)
        // Stopped during the switch: side 1 was done.
        var switching = SessionOps.startHold(workout(30), set, now = 0, sides = 2)
        switching = SessionOps.stopHold(switching, now = 34_000)
        assertEquals(30, switching.plankSets()[0].values.timeSec)
    }

    @Test fun `a two-sided stopwatch switches sides on the first Stop and logs the shorter side`() {
        var s = workout(null)
        val set = s.plankSets()[0].id
        s = SessionOps.startHold(s, set, now = 0, sides = 2)
        s = SessionOps.stopHold(s, now = 2_000 + 50_000)
        assertFalse("first Stop: switch sides", s.plankSets()[0].done)
        assertEquals(52_000L, s.hold!!.side1EndedAt)
        assertEquals(Phase.Switch, HoldMath.position(s.hold!!, 53_000)!!.phase)
        assertEquals(57_000L, HoldMath.side2StartsAt(s.hold!!))
        s = SessionOps.stopHold(s, now = 57_000 + 45_000)
        assertEquals(45, s.plankSets()[0].values.timeSec)
        assertTrue(s.plankSets()[0].done)
    }

    @Test fun `only timed sets in a live workout, not a distance or an EMOM`() {
        assertTrue(HoldMath.canHold(BlockType.Exercise, plank.fields))
        assertTrue(HoldMath.canHold(BlockType.Circuit, plank.fields))
        assertFalse(HoldMath.canHold(BlockType.Emom, plank.fields))
        assertFalse(HoldMath.canHold(BlockType.Exercise, rower.fields))
        assertFalse(HoldMath.canHold(BlockType.Exercise, pulldown.fields))

        val s = workout(60)
        assertSame(s, SessionOps.startHold(s, s.blocks[1].exercises[0].sets[0].id, 0, 1))
        val editing = s.copy(mode = SessionMode.Edit(0, 1))
        assertSame(editing, SessionOps.startHold(editing, s.plankSets()[0].id, 0, 1))
        val ticked = SessionOps.tick(s, s.plankSets()[0].id, 0)
        assertSame(ticked, SessionOps.startHold(ticked, s.plankSets()[0].id, 0, 1))
    }

    @Test fun `a set ticked by hand or deleted ends its hold`() {
        var s = workout(60)
        val set = s.plankSets()[0].id
        s = SessionOps.startHold(s, set, now = 0, sides = 1)
        assertNull(SessionOps.reconcile(SessionOps.tick(s, set, 5_000), 6_000).hold)
        assertNull(SessionOps.reconcile(SessionOps.deleteSet(s, set)!!.first, 6_000).hold)
    }

    @Test fun `the last set held starts no rest timer`() {
        var s = SessionOps.addExerciseBlock(empty(), plank, listOf(SetValues(timeSec = 30)))
        val set = s.plankSets()[0].id
        s = SessionOps.reconcile(SessionOps.startHold(s, set, now = 0, sides = 1, options = options), 40_000)
        assertTrue(s.plankSets()[0].done)
        assertNull(s.rest)
    }

    @Test fun `the hold beeps at go and half way, twice to switch sides, and a long tone at the end`() {
        var s = workout(30)
        s = SessionOps.startHold(s, s.plankSets()[0].id, now = 0, sides = 2)
        val cues = Alerts.upcoming(s, 0).filter { it.hold }.map { it.at to it.kind }
        assertEquals(
            listOf(
                2_000L to Alerts.Kind.Beep, 17_000L to Alerts.Kind.Beep, 32_000L to Alerts.Kind.DoubleBeep,
                37_000L to Alerts.Kind.Beep, 52_000L to Alerts.Kind.Beep, 67_000L to Alerts.Kind.LongTone,
            ),
            cues,
        )
        assertEquals(32_000L, UpNext.timerEndsAt(s, 10_000))
        assertEquals("Plank 1/1", UpNext.of(s, 10_000)!!.text)
    }

    @Test fun `half way moves with the time, and a short hold or a stopwatch has none`() {
        fun beeps(s: Session) = Alerts.upcoming(s, 0).filter { it.kind == Alerts.Kind.Beep }.map { it.at }
        fun held(sec: Int?) = workout(sec).let { SessionOps.startHold(it, it.plankSets()[0].id, now = 0, sides = 1) }
        assertEquals(listOf(2_000L, 32_000L), beeps(held(60)))
        assertEquals(listOf(2_000L, 39_500L), beeps(SessionOps.adjustHold(held(60), 15_000)))
        assertEquals(listOf(2_000L, 7_000L), beeps(held(10)))
        assertEquals(listOf(2_000L), beeps(held(9)))
        assertEquals(listOf(2_000L), beeps(held(null)))
    }

    @Test fun `the hold survives a round trip through the stored JSON`() {
        val s = SessionOps.startHold(workout(30), workout(30).plankSets()[0].id, now = 0, sides = 2, options = options)
        assertNotNull(s.hold)
        assertEquals(s, DomainJson.local.decodeFromString(Session.serializer(), DomainJson.local.encodeToString(Session.serializer(), s)))
    }

    @Test fun `per side reads as time for an exercise logged by time`() {
        assertTrue(HowLogged.timed(listOf("bodyweight", "time", "extraWeight")))
        assertFalse(HowLogged.timed(listOf("bodyweight", "reps")))
        assertEquals("Time per side", HowLogged(perSide = true, timed = true).subtitle)
        assertEquals("Reps per side", HowLogged(perSide = true).subtitle)
    }
}

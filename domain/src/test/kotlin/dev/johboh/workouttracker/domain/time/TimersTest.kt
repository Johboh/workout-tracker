package dev.johboh.workouttracker.domain.time

import dev.johboh.workouttracker.domain.format.DomainJson
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.ExerciseKind
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.RestTimer
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.session.SessionOps
import dev.johboh.workouttracker.domain.time.EmomMath.CueKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TimersTest {
    private val carry = ExerciseRef("Suitcase Carry", ExerciseKind.WeightDistance.fields, 2)
    private val plank = ExerciseRef("Plank", ExerciseKind.BodyweightTime.fields)
    private val t0 = 1_796_878_244_804L

    /** Power & EMOM's EMOM: 2 exercises × 5 rounds × 60 s = 10 intervals. */
    private fun emomSession(intervalSec: Int = 60): Session {
        var s = Session(clientId = "c", name = "W", startedAt = t0 - 1_000_000, bodyweight = 72.0)
        s = SessionOps.addRoundBlock(s, BlockType.Emom, listOf(carry, plank), rounds = 5, intervalSec = intervalSec)
        return SessionOps.startEmom(s, s.blocks[0].id, t0)
    }

    @Test fun `position walks exercise by exercise, round by round`() {
        val block = emomSession().blocks[0]
        assertNull(EmomMath.position(block.copy(emom = null), t0))
        assertEquals(EmomMath.Position(0, 10, 0, 0, 60_000, false), EmomMath.position(block, t0))
        // 3 min 15 s in: interval 3 = round 2 (index 1), Plank, 45 s left.
        assertEquals(EmomMath.Position(3, 10, 1, 1, 45_000, false), EmomMath.position(block, t0 + 3 * 60_000 + 15_000))
        assertTrue(EmomMath.position(block, t0 + 10 * 60_000)!!.finished)
    }

    @Test fun `ticks missed while the app was dead are filled in exactly`() {
        var s = emomSession()
        // The process dies after 3 intervals and comes back 2 days later.
        val afterDeath = DomainJson.local.decodeFromString(Session.serializer(), DomainJson.local.encodeToString(Session.serializer(), s))
        s = SessionOps.reconcile(afterDeath, t0 + 2 * 24 * 3600 * 1000L)
        val times = s.blocks[0].let { b -> (0 until 10).map { k -> b.exercises[k % 2].sets[k / 2].checkedAt } }
        assertEquals((1..10).map { t0 + it * 60_000L }, times)
        assertSame("nothing more to do", s, SessionOps.reconcile(s, t0 + 3 * 24 * 3600 * 1000L))
    }

    @Test fun `reconcile ticks only elapsed intervals and follows the round`() {
        var s = SessionOps.reconcile(emomSession(), t0 + 2 * 60_000 + 1)
        val b = s.blocks[0]
        assertEquals(listOf(true, true), b.exercises.map { it.sets[0].done })
        assertFalse(b.exercises[0].sets[1].done)
        assertEquals(1, b.selectedRound)
    }

    @Test fun `an unticked EMOM set is not ticked again, a stopped EMOM ticks no more`() {
        var s = SessionOps.reconcile(emomSession(), t0 + 60_000)
        val first = s.blocks[0].exercises[0].sets[0].id
        s = SessionOps.untick(s, first)
        s = SessionOps.reconcile(s, t0 + 61_000)
        assertFalse(s.blocks[0].exercises[0].sets[0].done)
        s = SessionOps.stopEmom(s, s.blocks[0].id, t0 + 150_000)
        s = SessionOps.reconcile(s, t0 + 600_000)
        assertEquals(1, s.sets.count { it.done })
        assertTrue(EmomMath.cues(s.blocks[0], t0 + 150_000).isEmpty())
    }

    @Test fun `sounds per 60 s interval - start, half, two beeps at 5 s left, then the next start`() {
        val cues = EmomMath.cues(emomSession().blocks[0], from = t0)
        val first = cues.takeWhile { it.at < t0 + 60_000 }
        assertEquals(
            listOf(t0 to CueKind.Start, t0 + 30_000 to CueKind.Half, t0 + 55_000 to CueKind.Warning),
            first.map { it.at to it.kind },
        )
        assertEquals(t0 + 60_000 to CueKind.Start, cues[3].let { it.at to it.kind })
        assertEquals(t0 + 600_000 to CueKind.End, cues.last().let { it.at to it.kind })
        assertEquals(10 * 3 + 1, cues.size)
    }

    @Test fun `sounds per 90 s interval, and no warning when the interval is too short`() {
        val ninety = EmomMath.cues(emomSession(90).blocks[0], from = t0).take(3).map { it.at - t0 to it.kind }
        assertEquals(listOf(0L to CueKind.Start, 45_000L to CueKind.Half, 85_000L to CueKind.Warning), ninety)
        val ten = EmomMath.cues(emomSession(10).blocks[0], from = t0)
        assertTrue(ten.none { it.kind == CueKind.Warning })
    }

    @Test fun `only upcoming sounds are returned`() {
        val later = EmomMath.cues(emomSession().blocks[0], from = t0 + 30_001)
        assertEquals(t0 + 55_000, later.first().at)
    }

    @Test fun `rest timer remaining is computed from its end time`() {
        val r = RestTimer.Running(endsAt = 10_000, durationMs = 120_000)
        assertEquals(4_000L, RestTimers.remainingMs(r, 6_000))
        assertEquals(0L, RestTimers.remainingMs(r, 20_000))
        assertTrue(RestTimers.isFinished(r, 10_000))
        assertEquals(5L, RestTimers.remainingMs(RestTimer.Paused(5, 120_000), 99_999))
    }

    @Test fun `the view moves interval by interval, 1 2 1 2, and leaves a chosen one alone until the next starts`() {
        var s = SessionOps.reconcile(emomSession(), t0 + 60_000 + 1)
        assertEquals("minute 2 is Plank", 1, s.blocks[0].selectedInterval)
        assertEquals(0, s.blocks[0].selectedRound)
        // Looking back at minute 1 to correct it while minute 2 runs.
        s = SessionOps.selectInterval(s, s.blocks[0].id, 0)
        s = SessionOps.reconcile(s, t0 + 100_000)
        assertEquals(0, s.blocks[0].selectedInterval)
        // Minute 3 starts: the view moves on to Suitcase Carry, round 2.
        s = SessionOps.reconcile(s, t0 + 120_000)
        assertEquals(2, s.blocks[0].selectedInterval)
        assertEquals(1, s.blocks[0].selectedRound)
    }

    @Test fun `pause freezes the EMOM, resume carries on where it was`() {
        var s = emomSession()
        val id = s.blocks[0].id
        // Paused 90 s in: minute 1 is ticked at its real end, 30 s are left of minute 2.
        s = SessionOps.pauseEmom(s, id, t0 + 90_000)
        assertEquals(t0 + 60_000, s.blocks[0].exercises[0].sets[0].checkedAt)
        val paused = EmomMath.position(s.blocks[0], t0 + 400_000)!!
        assertEquals(EmomMath.Position(1, 10, 0, 1, 30_000, finished = false, paused = true), paused)
        assertTrue("no sounds while paused", EmomMath.cues(s.blocks[0], t0 + 90_000).isEmpty())
        assertSame("nothing ticks while paused", s, SessionOps.reconcile(s, t0 + 400_000))
        assertSame("pausing twice does nothing", s, SessionOps.pauseEmom(s, id, t0 + 100_000))

        // Resumed 210 s later: minute 2 ends 30 s after the resume.
        s = SessionOps.resumeEmom(s, id, t0 + 300_000)
        assertEquals(210_000L, s.blocks[0].emom!!.pausedMs)
        assertEquals(EmomMath.Position(1, 10, 0, 1, 30_000, finished = false), EmomMath.position(s.blocks[0], t0 + 300_000))
        assertEquals(CueKind.Start to t0 + 330_000, EmomMath.cues(s.blocks[0], t0 + 326_000).first().let { it.kind to it.at })
        s = SessionOps.reconcile(s, t0 + 330_000)
        assertEquals(t0 + 330_000, s.blocks[0].exercises[1].sets[0].checkedAt)
        assertEquals(2, s.blocks[0].selectedInterval)
        // It survives the process dying, like everything else.
        val back = DomainJson.local.decodeFromString(Session.serializer(), DomainJson.local.encodeToString(Session.serializer(), s))
        assertEquals(s, back)
        // The whole EMOM now ends 10 min of running time after the start, plus the pause.
        assertTrue(EmomMath.position(s.blocks[0], t0 + 810_000)!!.finished)
        assertFalse(EmomMath.position(s.blocks[0], t0 + 809_999)!!.finished)
    }

    @Test fun `stop while paused stays where it was`() {
        var s = emomSession()
        val id = s.blocks[0].id
        s = SessionOps.pauseEmom(s, id, t0 + 90_000)
        s = SessionOps.stopEmom(s, id, t0 + 200_000)
        val p = EmomMath.position(s.blocks[0], t0 + 500_000)!!
        assertEquals(1, p.index)
        assertTrue(p.finished)
        assertFalse(p.paused)
        assertSame("a stopped EMOM does not resume", s, SessionOps.resumeEmom(s, id, t0 + 300_000))
    }

    @Test fun `a paused countdown shows the pause time even if the clock lags it`() {
        var s = emomSession()
        s = SessionOps.pauseEmom(s, s.blocks[0].id, t0 + 1_400)
        val lagging = EmomMath.position(s.blocks[0], t0 + 900)!!
        assertEquals(58_600L, lagging.remainingMs)
        assertEquals(lagging, EmomMath.position(s.blocks[0], t0 + 5_000))
    }

    @Test fun `the screen ticks right on every EMOM sound, so the countdown reads 0_30 at the half-way beep`() {
        // The workout and the EMOM start at odd milliseconds, out of step with the wall clock.
        val s = emomSession()
        val block = s.blocks[0]
        val cues = EmomMath.cues(block, t0).take(8)
        var now = t0 - 1_000_000 + 377
        val ticks = mutableListOf<Long>()
        while (now < cues.last().at + 2_000) {
            now += ScreenTicks.delayMs(s, now)
            ticks += now
        }
        for (cue in cues) {
            val tick = ticks.first { it >= cue.at }
            assertTrue("tick at ${tick - cue.at} ms after the ${cue.kind} cue", tick - cue.at <= ScreenTicks.MARGIN_MS)
        }
        // What the countdown shows then (rounded up, as on the screen).
        val half = cues.first { it.kind == CueKind.Half }
        val at = ticks.first { it >= half.at }
        assertEquals(30L, (EmomMath.position(block, at)!!.remainingMs + 999) / 1000)
        val warning = cues.first { it.kind == CueKind.Warning }
        assertEquals(5L, (EmomMath.position(block, ticks.first { it >= warning.at })!!.remainingMs + 999) / 1000)
        // Still once a second or more often, never in a busy loop.
        assertTrue(ticks.zipWithNext().all { (a, b) -> b - a in 1..1_000 + ScreenTicks.MARGIN_MS })
    }

    @Test fun `the screen ticks on the rest timer's seconds too`() {
        val s = Session(clientId = "c", name = "W", startedAt = 10_123, bodyweight = 72.0, rest = RestTimer.Running(500_456, 120_000))
        var now = 400_000L
        val ticks = mutableListOf<Long>()
        while (now < 501_000) { now += ScreenTicks.delayMs(s, now); ticks += now }
        assertEquals(500_456 + ScreenTicks.MARGIN_MS, ticks.first { it >= 500_456 })
        assertEquals(10_123 + 490_000 + ScreenTicks.MARGIN_MS, ticks.first { it >= 500_123 })
    }

    @Test fun `a get-ready counts down first, then minute 1 starts with its beep, and Stop then undoes the start`() {
        var s = Session(clientId = "c", name = "W", startedAt = t0 - 1_000_000, bodyweight = 72.0)
        s = SessionOps.addRoundBlock(s, BlockType.Emom, listOf(carry, plank), rounds = 5, intervalSec = 60)
        val id = s.blocks[0].id
        s = SessionOps.startEmom(s, id, t0, getReadyMs = 10_000)
        val b = s.blocks[0]
        val ready = EmomMath.position(b, t0 + 3_000)!!
        assertEquals(7_000L, ready.getReadyMs)
        assertEquals(67_000L, ready.remainingMs)
        assertEquals(0, ready.index)
        assertTrue(EmomMath.isOn(b, t0 + 3_000))
        assertEquals(EmomMath.Cue(t0 + 10_000, CueKind.Start, id), EmomMath.cues(b, t0).first())
        assertEquals(0L, EmomMath.position(b, t0 + 10_000)!!.getReadyMs)
        assertEquals(60_000L, EmomMath.position(b, t0 + 10_000)!!.remainingMs)
        // Nothing is ticked while getting ready; the first tick is at the end of minute 1.
        assertSame(s, SessionOps.reconcile(s, t0 + 9_000))
        assertEquals(t0 + 70_000, SessionOps.reconcile(s, t0 + 71_000).blocks[0].exercises[0].sets[0].checkedAt)
        // Paused during the get-ready: it keeps what was left.
        val paused = SessionOps.pauseEmom(s, id, t0 + 4_000)
        assertEquals(6_000L, EmomMath.position(paused.blocks[0], t0 + 50_000)!!.getReadyMs)
        val resumed = SessionOps.resumeEmom(paused, id, t0 + 50_000)
        assertEquals(1_000L, EmomMath.position(resumed.blocks[0], t0 + 55_000)!!.getReadyMs)
        // Stop while getting ready: not started.
        assertNull(SessionOps.stopEmom(s, id, t0 + 5_000).blocks[0].emom)
        assertTrue(SessionOps.stopEmom(s, id, t0 + 15_000).blocks[0].emom!!.stoppedAt != null)
    }

    @Test fun `rest over counts up from its end, and is stale five minutes later`() {
        val rest = RestTimer.Running(endsAt = 100_000, durationMs = 90_000)
        assertEquals(0L, RestTimers.overMs(rest, 99_000))
        assertEquals(42_000L, RestTimers.overMs(rest, 142_000))
        assertEquals(0L, RestTimers.overMs(RestTimer.Paused(10_000, 90_000), 500_000))
        assertFalse(RestTimers.isStale(rest, 100_000 + RestTimers.STALE_MS))
        assertTrue(RestTimers.isStale(rest, 100_001 + RestTimers.STALE_MS))
        assertFalse(RestTimers.isStale(null, 1_000_000))
    }
}

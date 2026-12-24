package dev.johboh.workouttracker.domain.rower

import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.SetValues
import dev.johboh.workouttracker.domain.session.SessionOps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Pm5Test {
    private fun le(v: Int, n: Int) = ByteArray(n) { i -> ((v shr (8 * i)) and 0xff).toByte() }
    private fun bytes(vararg parts: ByteArray) = parts.fold(ByteArray(0)) { a, b -> a + b }
    private fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    /** 0x0031: 8:00.00 elapsed, 2000.0 m, just row, state, rowing, drag factor 120. */
    private fun general(elapsedCs: Int, distanceDm: Int, state: Int, rowing: Int = 1) =
        bytes(le(elapsedCs, 3), le(distanceDm, 3), b(0, 0, state, rowing, 1), le(0, 3), le(0, 3), b(0, 120))

    @Test fun `general status - elapsed time, distance, state, drag factor`() {
        val g = Pm5.general(general(48_000, 20_000, Pm5.State.ROW))!!
        assertEquals(480.0, g.elapsedSec, 1e-9)
        assertEquals(2000.0, g.distanceM, 1e-9)
        assertEquals(Pm5.State.ROW, g.workoutState)
        assertTrue(g.rowing)
        assertEquals(120, g.dragFactor)
        assertNull("too short", Pm5.general(ByteArray(10)))
    }

    @Test fun `additional status - stroke rate and paces in hundredths`() {
        val a = Pm5.additional(bytes(le(1_000, 3), le(4_000, 2), b(24, 0), le(11_950, 2), le(12_010, 2), le(0, 2), le(0, 3), b(0)))!!
        assertEquals(24, a.strokeRate)
        assertEquals(119.5, a.currentPaceSec, 1e-9)
        assertEquals(120.1, a.averagePaceSec, 1e-9)
    }

    @Test fun `summary - its average pace is in tenths, calories come from the second summary`() {
        val s = Pm5.summary(bytes(le(0, 2), le(0, 2), le(127_600, 3), le(50_000, 3), b(26, 0, 0, 0, 0, 121, 0, 0), le(1_276, 2)))!!
        assertEquals(1276.0, s.elapsedSec, 1e-9)
        assertEquals(5000.0, s.distanceM, 1e-9)
        assertEquals(26, s.averageStrokeRate)
        assertEquals(127.6, s.averagePaceSec, 1e-9)
        val s2 = Pm5.summary2(bytes(le(0, 2), le(0, 2), b(0), le(0, 2), b(0), le(312, 2), le(180, 2), le(0, 3), le(0, 2), le(0, 2)))!!
        assertEquals(312, s2.calories)
    }

    @Test fun `a piece becomes a rowing set - km, time, pace, average stroke rate, calories`() {
        var p = RowerPiece()
        assertFalse(p.started)
        p = p.with(Pm5.general(general(6_000, 2_500, Pm5.State.ROW))!!)
        for (spm in listOf(22, 24, 26)) p = p.with(Pm5.Additional(60.0, spm, 0, 120.0, 120.0))
        p = p.with(Pm5.Additional2(60.0, 180, 15))
        assertTrue(p.started)
        assertFalse(p.finished)
        val fields = listOf(Field.DistanceKM, Field.Rpm, Field.TimePer500, Field.Calories, Field.Time)
        val v = p.values(fields)
        assertEquals(0.25, v.distanceKM!!, 1e-9)
        assertEquals(60, v.timeSec)
        assertEquals(120.0, v.timePer500!!, 1e-9)
        assertEquals(24.0, v.rpm!!, 1e-9)
        assertEquals(15.0, v.calories!!, 1e-9)

        p = p.with(Pm5.general(general(6_000, 2_500, Pm5.State.WORKOUT_END, rowing = 0))!!)
        assertTrue(p.finished)
        assertTrue(RowerPiece.fits(fields))
        assertFalse(RowerPiece.fits(listOf(Field.Weight, Field.Reps)))
    }

    @Test fun `heart rate - the summary's average, else over the live messages, none without a belt`() {
        fun additional(bpm: Int) = Pm5.additional(bytes(le(1_000, 3), le(4_000, 2), b(24, bpm), le(11_950, 2), le(12_010, 2), le(0, 2), le(0, 3), b(0)))!!
        fun summary(average: Int) = Pm5.summary(bytes(le(0, 2), le(0, 2), le(127_600, 3), le(50_000, 3), b(26, 171, average, 98, 175, 121, 0, 0), le(1_276, 2)))!!
        val fields = listOf(Field.DistanceKM, Field.HeartRate, Field.Time)

        var p = RowerPiece().with(Pm5.general(general(6_000, 2_500, Pm5.State.ROW))!!)
        for (bpm in listOf(140, 150, 160)) p = p.with(additional(bpm))
        assertEquals(150.0, p.values(fields).heartRate!!, 1e-9)
        assertEquals("the monitor's own average", 158.0, p.with(summary(158)).values(fields).heartRate!!, 1e-9)
        assertNull("not a field of the exercise", p.values(listOf(Field.DistanceKM)).heartRate)

        val noBelt = RowerPiece().with(Pm5.general(general(6_000, 2_500, Pm5.State.ROW))!!).with(additional(255)).with(additional(0))
        assertNull(noBelt.values(fields).heartRate)
        assertNull(noBelt.with(summary(255)).values(fields).heartRate)
        assertNull(noBelt.with(summary(0)).values(fields).heartRate)
    }

    @Test fun `only PM5 names`() {
        assertTrue(Pm5.isPm5Name("PM5 430123456"))
        assertFalse(Pm5.isPm5Name("Pixel Buds"))
        assertFalse(Pm5.isPm5Name(null))
    }

    @Test fun `a finished piece fills the next rowing set and ticks it`() {
        val row = ExerciseRef("Rowing (Machine)", listOf(Field.DistanceKM, Field.Rpm, Field.TimePer500, Field.Calories, Field.Time))
        var s = SessionOps.addExerciseBlock(
            Session(clientId = "c", name = "W", startedAt = 0, bodyweight = 72.0),
            row,
            listOf(SetValues(distanceKM = 5.0, timeSec = 1276), SetValues(distanceKM = 1.0)),
        )
        val ex = s.blocks[0].exercises[0]
        val piece = RowerPiece().with(Pm5.Summary(1290.4, 5012.0, 25, 120, 0, 128.7)).with(Pm5.Summary2(330, 190))
        s = RowerFill.apply(s, ex.id, piece, now = 2_000)
        val first = s.blocks[0].exercises[0].sets[0]
        assertEquals(5.012, first.values.distanceKM!!, 1e-9)
        assertEquals(1290, first.values.timeSec)
        assertEquals(129.0, first.values.timePer500!!, 1e-9)
        assertEquals(25.0, first.values.rpm!!, 1e-9)
        assertEquals(330.0, first.values.calories!!, 1e-9)
        assertEquals(2_000L, first.checkedAt)
        assertEquals("the next piece goes into the second set", s.blocks[0].exercises[0].sets[1].id, RowerFill.target(s, ex.id))
        assertEquals("nothing rowed: nothing changes", s, RowerFill.apply(s, ex.id, RowerPiece(), now = 3_000))
    }

    @Test fun `with every set done the piece gets a set of its own`() {
        val row = ExerciseRef("Rowing (Machine)", listOf(Field.DistanceM, Field.TimePer500, Field.Time))
        var s = SessionOps.addExerciseBlock(Session(clientId = "c", name = "W", startedAt = 0, bodyweight = 72.0), row, listOf(SetValues(distanceM = 500.0)))
        val ex = s.blocks[0].exercises[0]
        s = SessionOps.tick(s, ex.sets[0].id, 1_000)
        val first = SetValues(distanceM = 500.0, timePer500 = 95.0, calories = 40.0, heartRate = 150.0)
        s = SessionOps.setFields(s, ex.sets[0].id, listOf(Field.TimePer500, Field.Calories, Field.HeartRate), first)
        val piece = RowerPiece().with(Pm5.Summary(100.0, 512.0, 30, 120, 0, 97.6))
        s = RowerFill.apply(s, ex.id, piece, now = 2_000)
        val sets = s.blocks[0].exercises[0].sets
        assertEquals(2, sets.size)
        assertEquals(500.0, sets[0].values.distanceM!!, 1e-9)
        assertEquals(512.0, sets[1].values.distanceM!!, 1e-9)
        assertEquals(98.0, sets[1].values.timePer500!!, 1e-9)
        assertNull("the first piece's heart rate is not this one's", sets[1].values.heartRate)
        assertNull(sets[1].values.calories)
        assertEquals(2_000L, sets[1].checkedAt)
    }
}

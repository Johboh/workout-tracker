package dev.johboh.workouttracker.domain.rower

import dev.johboh.workouttracker.domain.rower.Pm5.State
import org.junit.Assert.assertEquals
import org.junit.Test

class FirstLookTest {
    private fun at(sec: Double, m: Double, state: Int) = Pm5.General(sec, m, 0, state, state == State.ROW, 120)
    private fun piece(sec: Double, m: Double, state: Int) = RowerPiece(general = at(sec, m, state))
    private val nothing = RowerPiece()

    @Test fun `a monitor not followed before`() {
        assertEquals(FirstLook.New, FirstLook.of(nothing, false, at(0.0, 0.0, State.WAIT_TO_BEGIN)))
        assertEquals("joined midway", FirstLook.New, FirstLook.of(nothing, false, at(60.0, 250.0, State.ROW)))
        for (s in listOf(State.WORKOUT_END, State.TERMINATE, State.LOGGED)) {
            assertEquals(FirstLook.Found, FirstLook.of(nothing, false, at(1200.0, 5000.0, s)))
        }
        assertEquals("nothing rowed", FirstLook.New, FirstLook.of(nothing, false, at(0.0, 0.0, State.TERMINATE)))
    }

    @Test fun `lost while rowing`() {
        val before = piece(300.0, 1250.0, State.ROW)
        assertEquals(FirstLook.GoesOn, FirstLook.of(before, false, at(310.0, 1290.0, State.ROW)))
        assertEquals(FirstLook.Finished, FirstLook.of(before, false, at(1200.0, 5000.0, State.LOGGED)))
        assertEquals("ended, and a new one begun", FirstLook.New, FirstLook.of(before, false, at(20.0, 80.0, State.ROW)))
        assertEquals("ended, and cleared", FirstLook.New, FirstLook.of(before, false, at(0.0, 0.0, State.WAIT_TO_BEGIN)))
        assertEquals("ended, and a shorter one done", FirstLook.RowedMeanwhile, FirstLook.of(before, false, at(100.0, 500.0, State.LOGGED)))
    }

    @Test fun `lost before the first stroke, it was all rowed meanwhile`() {
        val before = piece(0.0, 0.0, State.WAIT_TO_BEGIN)
        assertEquals(FirstLook.Finished, FirstLook.of(before, false, at(1200.0, 5000.0, State.LOGGED)))
        assertEquals(FirstLook.GoesOn, FirstLook.of(before, false, at(60.0, 250.0, State.ROW)))
        assertEquals("after an earlier piece was filled in", FirstLook.Finished, FirstLook.of(before, false, at(480.0, 2000.0, State.LOGGED)))
    }

    @Test fun `a piece is never filled in twice`() {
        val done = piece(480.04, 2000.0, State.WORKOUT_END)
        assertEquals(FirstLook.AlreadyIn, FirstLook.of(done, true, at(480.04, 2000.0, State.LOGGED)))
        assertEquals("rounded by the monitor", FirstLook.AlreadyIn, FirstLook.of(done, true, at(480.0, 2000.4, State.LOGGED)))
        assertEquals("another one since", FirstLook.RowedMeanwhile, FirstLook.of(done, true, at(500.0, 2000.0, State.LOGGED)))
        assertEquals("another one going", FirstLook.New, FirstLook.of(done, true, at(500.0, 2100.0, State.ROW)))
        // "Fill set" at 1000 m, and rowed on.
        val taken = piece(240.0, 1000.0, State.ROW)
        assertEquals(FirstLook.AlreadyIn, FirstLook.of(taken, true, at(480.0, 2000.0, State.LOGGED)))
        assertEquals(FirstLook.RowedMeanwhile, FirstLook.of(taken, true, at(100.0, 500.0, State.LOGGED)))
    }
}

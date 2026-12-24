package dev.johboh.workouttracker.ui.blocks

import dev.johboh.workouttracker.ui.blocks.FinishTap.Action.Finish
import dev.johboh.workouttracker.ui.blocks.FinishTap.Action.Tick
import org.junit.Assert.assertEquals
import org.junit.Test

class FinishTapTest {
    @Test fun `a double tap on the last unticked set ticks it, then finishes`() {
        val taps = FinishTap(300)
        assertEquals(Tick, taps.tap(1_000, last = true))
        assertEquals(Finish, taps.tap(1_250, last = false))
        // Once only: a third tap is a plain untick.
        assertEquals(Tick, taps.tap(1_400, last = false))
    }

    @Test fun `a slow second tap unticks`() {
        val taps = FinishTap(300)
        assertEquals(Tick, taps.tap(1_000, last = true))
        assertEquals(Tick, taps.tap(1_400, last = false))
    }

    @Test fun `a double tap on any other set ticks and unticks`() {
        val taps = FinishTap(300)
        assertEquals(Tick, taps.tap(1_000, last = false))
        assertEquals(Tick, taps.tap(1_100, last = false))
    }
}

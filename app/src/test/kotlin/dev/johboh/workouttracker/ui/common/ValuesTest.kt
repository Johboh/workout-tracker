package dev.johboh.workouttracker.ui.common

import org.junit.Assert.assertEquals
import org.junit.Test

class ValuesTest {
    @Test fun `a total is whole, by thousands`() {
        assertEquals("5\u00A0631", Values.total(5631.4))
        assertEquals("940", Values.total(939.5))
        assertEquals("1\u00A0234\u00A0567", Values.total(1_234_567.0))
    }
}

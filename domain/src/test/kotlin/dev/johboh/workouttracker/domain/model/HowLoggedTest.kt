package dev.johboh.workouttracker.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HowLoggedTest {
    @Test fun `the line under the name says what is per hand or side`() {
        assertNull(HowLogged().subtitle)
        assertNull(HowLogged(barKg = 20.0).subtitle)
        assertEquals("Reps per side", HowLogged(perSide = true).subtitle)
        assertEquals("Weight per hand", HowLogged(perHand = true).subtitle)
        assertEquals("Weight per hand · reps per side", HowLogged(perSide = true, perHand = true).subtitle)
    }

    @Test fun `the pad says per hand for the weight and per side for the reps`() {
        val both = HowLogged(perSide = true, perHand = true)
        assertEquals("per hand", both.per(Field.Weight))
        assertEquals("per side", both.per(Field.Reps))
        assertNull(both.per(Field.Time))
        assertNull(HowLogged(perSide = true).per(Field.Weight))
        assertNull(HowLogged(perHand = true).per(Field.Reps))
    }

    @Test fun `the bar is the user's choice, else the usual one, else 20 kg`() {
        assertEquals(15.0, HowLogged.startingBar(chosen = 15.0, usual = 10.0), 0.0)
        assertEquals(10.0, HowLogged.startingBar(chosen = null, usual = 10.0), 0.0)
        assertEquals(20.0, HowLogged.startingBar(chosen = null, usual = null), 0.0)
    }
}

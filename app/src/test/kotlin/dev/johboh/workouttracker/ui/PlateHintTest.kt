package dev.johboh.workouttracker.ui

import dev.johboh.workouttracker.ui.common.PlateHint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlateHintTest {
    @Test fun `the first set says only what goes on`() {
        assertEquals("Each side: 5 + 2.5", PlateHint.text(35.0, listOf(null, null), 0))
    }

    @Test fun `a later set says what to change from the set before`() {
        assertEquals("Each side: 5 + 2.5 + 1.25\nPut on 1.25", PlateHint.text(37.5, listOf(35.0, null), 1))
        assertEquals("Each side: 5 + 5\nTake off 2.5, put on 5", PlateHint.text(40.0, listOf(35.0, null), 1))
        assertEquals("Each side: 5\nTake off 2.5", PlateHint.text(30.0, listOf(35.0, null), 1))
        assertEquals("Each side: 5 + 2.5\nSame as the set before", PlateHint.text(35.0, listOf(35.0, 35.0), 1))
    }

    @Test fun `sets without a weight are skipped back to the last loaded one`() {
        assertEquals("Each side: 5 + 2.5 + 1.25\nPut on 1.25", PlateHint.text(37.5, listOf(35.0, null, 99.0), 2))
    }

    @Test fun `the bar, lighter than the bar, a weight the plates cannot make, and nothing typed`() {
        assertEquals("Just the bar", PlateHint.text(20.0, emptyList(), 0))
        assertEquals("Lighter than the 20 kg bar", PlateHint.text(15.0, emptyList(), 0))
        assertEquals("Closest: 22.5 kg. Each side: 1.25", PlateHint.text(22.0, emptyList(), 0))
        assertNull(PlateHint.text(null, emptyList(), 0))
    }

    @Test fun `another bar`() {
        assertEquals("Each side: 10", PlateHint.text(35.0, emptyList(), 0, barKg = 15.0))
        assertEquals("Lighter than the 22 kg bar", PlateHint.text(20.0, emptyList(), 0, barKg = 22.0))
        assertEquals("Each side: 5 + 2.5\nPut on 2.5", PlateHint.text(30.0, listOf(25.0), 1, barKg = 15.0))
    }

    @Test fun `the set list says the whole load first, then only the changes`() {
        assertEquals(
            listOf("Each side: 10", "Put on 10", "Put on 1.25", "Same", "Take off 10 + 1.25"),
            PlateHint.changes(listOf(40.0, 60.0, 62.5, 62.5, 40.0), barKg = 20.0),
        )
    }

    @Test fun `in the set list, sets without a weight say nothing and do not count as loaded`() {
        assertEquals(listOf(null, "Just the bar", null, "Put on 5"), PlateHint.changes(listOf(null, 20.0, 0.0, 30.0), barKg = 20.0))
    }

    @Test fun `in the set list, a lighter set than the bar, and a weight the plates cannot make`() {
        assertEquals(listOf("Lighter than the 20 kg bar", "Each side: 5"), PlateHint.changes(listOf(10.0, 30.0), barKg = 20.0))
        assertEquals(listOf("Each side: 5", "Closest: 32.5 kg. Put on 1.25"), PlateHint.changes(listOf(30.0, 32.0), barKg = 20.0))
    }

    @Test fun `in the set list, another bar changes every set`() {
        assertEquals(listOf("Each side: 2.5", "Put on 10"), PlateHint.changes(listOf(20.0, 40.0), barKg = 15.0))
    }
}

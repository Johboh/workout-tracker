package dev.johboh.workouttracker.domain.plates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlatesTest {
    private fun side(kg: Double, previous: List<Double>? = null) = Plates.plan(kg, previous)!!.perSide

    @Test fun `35 kg is 5 and 2,5 on each side`() {
        val p = Plates.plan(35.0)!!
        assertEquals(listOf(5.0, 2.5), p.perSide)
        assertTrue(p.exact)
        assertEquals(35.0, p.weightKg, 1e-9)
    }

    @Test fun `the bar alone, and lighter than the bar`() {
        assertEquals(emptyList<Double>(), side(20.0))
        assertNull(Plates.plan(15.0))
    }

    @Test fun `the fewest plates when nothing is on the bar`() {
        assertEquals(listOf(25.0, 25.0, 25.0, 25.0), side(220.0))
        assertEquals(listOf(25.0, 5.0, 2.5, 1.25), side(87.5))
        assertEquals(listOf(25.0, 15.0), side(100.0))
    }

    @Test fun `a small step adds a plate instead of rebuilding the side`() {
        val p = Plates.plan(37.5, listOf(5.0, 2.5))!!
        assertEquals(listOf(5.0, 2.5, 1.25), p.perSide)
        assertEquals(listOf(1.25), p.add)
        assertEquals(emptyList<Double>(), p.remove)
    }

    @Test fun `a swap when adding would stack one plate too many`() {
        // 10 per side is one plate at best; 5 + 2.5 + 2.5 would be two more than that.
        val p = Plates.plan(40.0, listOf(5.0, 2.5))!!
        assertEquals(listOf(5.0, 5.0), p.perSide)
        assertEquals(listOf(5.0), p.add)
        assertEquals(listOf(2.5), p.remove)
    }

    @Test fun `going down takes plates off`() {
        val p = Plates.plan(60.0, listOf(20.0, 2.5))!!
        assertEquals(listOf(20.0), p.perSide)
        assertEquals(listOf(2.5), p.remove)
        assertTrue(p.add.isEmpty())
    }

    @Test fun `the same weight again changes nothing`() {
        assertTrue(Plates.plan(35.0, listOf(5.0, 2.5))!!.same)
    }

    @Test fun `the rare 0,5 only when it is needed, and one per side`() {
        assertEquals(listOf(2.5, 0.5), side(26.0))
        assertEquals(listOf(2.5), side(25.0))
        // 1 kg per side needs two 0.5s: the nearest weight is used instead.
        val p = Plates.plan(22.0)!!
        assertFalse(p.exact)
        assertEquals(22.5, p.weightKg, 1e-9)
        assertEquals(listOf(1.25), p.perSide)
    }

    @Test fun `a weight between plates goes to the nearest, the lighter on a tie`() {
        val p = Plates.plan(36.2)!!
        assertFalse(p.exact)
        assertEquals(36.0, p.weightKg, 1e-9)
        assertEquals(listOf(5.0, 2.5, 0.5), p.perSide)
    }

    @Test fun `a workout's sets in turn, each from the bar as it was left`() {
        val plans = Plates.sequence(listOf(20.0, 60.0, null, 70.0, 70.0, 65.0, 10.0, 60.0))
        assertEquals(
            listOf(emptyList(), listOf(20.0), null, listOf(20.0, 5.0), listOf(20.0, 5.0), listOf(20.0, 2.5), null, listOf(20.0)),
            plans.map { it?.perSide },
        )
        assertEquals(listOf(5.0), plans[3]!!.add)
        assertTrue(plans[4]!!.same)
        assertEquals(listOf(2.5), plans[5]!!.add)
        assertEquals(listOf(5.0), plans[5]!!.remove)
        assertEquals(listOf(2.5), plans[7]!!.remove)
    }

    @Test fun `another bar`() {
        assertEquals(listOf(10.0), Plates.plan(35.0, barKg = 15.0)!!.perSide)
        assertEquals(listOf(5.0, 1.25), Plates.plan(34.5, barKg = 22.0)!!.perSide)
        assertNull(Plates.plan(20.0, barKg = 22.0))
        assertEquals(listOf(listOf(5.0), listOf(5.0, 2.5)), Plates.sequence(listOf(25.0, 30.0), barKg = 15.0).map { it?.perSide })
    }
}

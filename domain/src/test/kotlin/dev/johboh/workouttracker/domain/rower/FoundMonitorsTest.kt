package dev.johboh.workouttracker.domain.rower

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FoundMonitorsTest {
    private val a = FoundMonitor("AA", "PM5 430000001", -60)
    private val b = FoundMonitor("BB", "PM5 430000002", -70)

    private fun scan(vararg heard: Triple<String, String?, Int>) =
        heard.fold(emptyList<FoundMonitor>()) { f, (address, name, rssi) -> FoundMonitors.heard(f, address, name, rssi) }

    @Test fun `one monitor heard many times is one`() {
        val f = scan(Triple("AA", null, -60), Triple("AA", a.name, -60), Triple("AA", null, -60))
        assertEquals(listOf(a), f)
        // Its address may change; the serial number in its name does not.
        assertEquals(listOf(a.copy(address = "A2")), FoundMonitors.heard(f, "A2", a.name, -60))
    }

    @Test fun `two without a name are two`() {
        assertEquals(2, scan(Triple("AA", null, -60), Triple("BB", null, -60)).size)
        assertEquals(2, scan(Triple("AA", "PM5", -60), Triple("BB", "PM5", -60)).size)
    }

    @Test fun `the signal is evened out and the order stays`() {
        val f = scan(Triple("AA", a.name, -60), Triple("BB", b.name, -70), Triple("AA", a.name, -100))
        assertEquals(listOf(a.copy(rssi = -70), b), f)
        assertEquals(FoundMonitor.Signal.Strong, a.signal)
        assertEquals(FoundMonitor.Signal.Good, b.signal)
        assertEquals(FoundMonitor.Signal.Weak, b.copy(rssi = -81).signal)
    }

    @Test fun `the only one is taken, more are asked about`() {
        assertEquals(a, FoundMonitors.pick(listOf(a), wanted = null))
        assertNull(FoundMonitors.pick(listOf(a, b), wanted = null))
        assertNull(FoundMonitors.pick(emptyList(), wanted = null))
    }

    @Test fun `the list has the one used last first, then the strongest`() {
        val c = FoundMonitor("CC", "PM5 430000003", -90)
        assertEquals(listOf(a, b, c), FoundMonitors.toPick(listOf(c, b, a), last = null))
        assertEquals(listOf(c, a, b), FoundMonitors.toPick(listOf(b, a, c), last = c.copy(address = "C2", rssi = 0)))
        assertEquals("not here today", listOf(a, b), FoundMonitors.toPick(listOf(b, a), last = c))
    }

    @Test fun `after a lost connection the same one is taken, and never another without asking`() {
        assertEquals(b, FoundMonitors.pick(listOf(a, b), wanted = b))
        assertEquals(b.copy(address = "B2"), FoundMonitors.pick(listOf(a, b.copy(address = "B2")), wanted = b))
        assertNull(FoundMonitors.pick(listOf(a), wanted = b))
        // Without names only the address counts.
        assertNull(FoundMonitors.pick(listOf(a.copy(name = "PM5")), wanted = b.copy(name = "PM5")))
    }
}

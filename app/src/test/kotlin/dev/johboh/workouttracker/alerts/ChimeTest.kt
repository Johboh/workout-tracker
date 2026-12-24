package dev.johboh.workouttracker.alerts

import dev.johboh.workouttracker.domain.time.Alerts
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChimeTest {
    @Test fun `every sound in every style starts and ends in silence, at the set loudness`() {
        for (style in Chime.Style.entries) for (kind in Alerts.Kind.entries) {
            val pcm = Chime.render(kind, style)
            val what = "$style $kind"
            assertEquals(what, Chime.lengthMs(kind, style) * Chime.SAMPLE_RATE / 1000, pcm.size)
            // No click: a soft start and a fade to nothing.
            assertTrue(what, abs(pcm.first().toInt()) < 200)
            assertTrue(what, abs(pcm.last().toInt()) < 200)
            val peak = pcm.maxOf { abs(it.toInt()) }
            val want = (style.peak * Short.MAX_VALUE).toInt()
            assertTrue("$what peak $peak", peak in want - 300..want + 1)
        }
    }

    @Test fun `a chime fades, a beep holds`() {
        fun level(pcm: ShortArray, from: Double, to: Double) =
            pcm.slice((pcm.size * from).toInt() until (pcm.size * to).toInt()).maxOf { abs(it.toInt()) }
        val soft = Chime.render(Alerts.Kind.Beep, Chime.Style.Soft)
        assertTrue(level(soft, 0.6, 0.8) < level(soft, 0.0, 0.2) / 5)
        val beep = Chime.render(Alerts.Kind.Beep, Chime.Style.Beep)
        assertTrue(level(beep, 0.6, 0.8) > level(beep, 0.0, 0.2) / 2)
    }

    @Test fun `the picker goes from the softest to the loudest, and one-note styles end with one note`() {
        val peaks = Chime.Style.entries.map { it.peak }
        assertEquals(peaks.sorted(), peaks)
        assertEquals(Chime.Style.Whisper, Chime.Style.entries.first())
        assertEquals(Chime.Style.Beep, Chime.Style.entries.last())
        for (style in Chime.Style.entries.filter { it.single }) {
            assertEquals(1, Chime.notes(Alerts.Kind.RestDone, style).size)
            assertEquals(1, Chime.notes(Alerts.Kind.LongTone, style).size)
            assertEquals("the 5 s warning keeps its two taps", 2, Chime.notes(Alerts.Kind.DoubleBeep, style).size)
        }
        assertEquals(2, Chime.notes(Alerts.Kind.RestDone, Chime.Style.Soft).size)
    }

    @Test fun `an unknown or missing style is the soft chime`() {
        assertEquals(Chime.Style.Soft, Chime.Style.of(null))
        assertEquals(Chime.Style.Soft, Chime.Style.of("gong"))
        assertEquals(Chime.Style.Bell, Chime.Style.of("bell"))
    }
}

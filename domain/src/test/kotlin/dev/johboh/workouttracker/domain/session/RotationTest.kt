package dev.johboh.workouttracker.domain.session

import dev.johboh.workouttracker.domain.session.Rotation.Done
import dev.johboh.workouttracker.domain.session.Rotation.Template
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RotationTest {
    private val day = 86_400_000L
    private val templates = listOf(
        Template("h", "Hybrid circuit"),
        Template("p", "Power & EMOM"),
        Template("c", "Four day split: Day C"),
        Template("a", "Four day split: Day A"),
        Template("d", "Four day split: Day D"),
        Template("b", "Four day split: Day B"),
        Template("p2", "Power v2 & EMOM"),
    )

    @Test fun `groups by the prefix before a colon, a dash or a last letter`() {
        assertEquals("four day split", Rotation.group("Four day split: Day A"))
        assertEquals("upper", Rotation.group("Upper - Heavy"))
        assertEquals("full body", Rotation.group("Full body B"))
        assertEquals("workout", Rotation.group("Workout 12"))
        assertNull(Rotation.group("Power & EMOM"))
        assertNull(Rotation.group("Hybrid circuit"))
        assertNull(Rotation.group("Legs"))
        assertEquals("Day A", Rotation.short("Four day split: Day A"))
        assertEquals("Hybrid circuit", Rotation.short("Hybrid circuit"))
    }

    @Test fun `the day after the last one done, other workouts in between not counting`() {
        val done = listOf(
            Done("a", "Four day split: Day A", 1 * day),
            Done(null, "Four day split: Day B", 2 * day), // by name (an imported workout)
            Done("p", "Power & EMOM", 3 * day),
        )
        val next = Rotation.next(templates, done, 4 * day)!!
        assertEquals("c", next.templateId)
        assertEquals("Day C", next.short)
        assertTrue(next.inRotation)
        assertNull(next.lastDoneAt)
    }

    @Test fun `after the last day the rotation starts over`() {
        val done = listOf(Done("c", "x", 5 * day), Done("d", "x", 6 * day), Done("a", "x", 1 * day))
        val next = Rotation.next(templates, done, 7 * day)!!
        assertEquals("a", next.templateId)
        assertEquals(1 * day, next.lastDoneAt)
    }

    @Test fun `a rotation never done starts at its first day`() {
        assertEquals("a", Rotation.next(templates, emptyList(), 0)!!.templateId)
    }

    @Test fun `days are in natural order`() {
        val ts = listOf(Template("10", "W 10"), Template("2", "W 2"), Template("1", "W 1"))
        assertEquals("2", Rotation.next(ts, listOf(Done("1", "W 1", day)), 2 * day)!!.templateId)
        assertEquals("10", Rotation.next(ts, listOf(Done("2", "W 2", day)), 2 * day)!!.templateId)
    }

    @Test fun `without a rotation, the regular done longest ago`() {
        val ts = listOf(Template("x", "Push"), Template("y", "Pull"), Template("z", "Once"))
        val now = 100 * day
        val done = listOf(
            Done("x", "Push", now - 10 * day), Done("x", "Push", now - 3 * day),
            Done("y", "Pull", now - 12 * day), Done("y", "Pull", now - 5 * day),
            Done("z", "Once", now - 20 * day),
        )
        val next = Rotation.next(ts, done, now)!!
        assertEquals("y", next.templateId)
        assertFalse(next.inRotation)
        assertNull("nothing regular: no suggestion", Rotation.next(ts, done.take(1), now))
    }
}

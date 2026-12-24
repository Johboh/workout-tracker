package dev.johboh.workouttracker.widget

import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.ExerciseKind
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.HowLogged
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.SetValues
import dev.johboh.workouttracker.domain.session.SessionOps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SetCardTest {
    private fun ref(name: String) = ExerciseRef(name, ExerciseKind.WeightReps.fields)
    private fun empty() = Session(clientId = "c", name = "W", startedAt = 0, bodyweight = 72.0)
    private fun rdl() = SessionOps.addExerciseBlock(empty(), ref("Romanian Deadlift"), List(3) { SetValues(weight = 80.0, reps = 8) })
    private val bar = mapOf("Romanian Deadlift" to HowLogged(barKg = 20.0))
    private fun card(s: Session, now: Long = 0, how: Map<String, HowLogged> = bar, bars: Map<String, Double> = emptyMap()) = SetCard.of(s, now, how, bars)

    @Test fun `an exercise with its bar, its sets and what to do to the bar`() {
        val s = rdl().let { SessionOps.tick(it, it.blocks[0].exercises[0].sets[0].id, 10) }
        val c = card(s)!!
        assertEquals("Romanian Deadlift", c.title)
        assertEquals("Bar 20 kg", c.details)
        assertEquals(listOf("1", "2", "3"), c.rows.map { it.label })
        assertEquals(listOf(SetCard.Cell("80", "kg"), SetCard.Cell("8", "reps")), c.rows[0].cells)
        assertEquals(listOf("Each side: 25 + 5", "Same", "Same"), c.rows.map { it.hint })
        assertEquals(listOf(true, false, false), c.rows.map { it.done })
        assertEquals(listOf(false, true, false), c.rows.map { it.next })
    }

    @Test fun `the bar chosen for the exercise counts, and an exercise without one has no plates`() {
        assertEquals("Bar 15 kg", card(rdl(), bars = mapOf("Romanian Deadlift" to 15.0))!!.details)
        val c = card(rdl(), how = emptyMap())!!
        assertNull(c.details)
        assertEquals(listOf(null, null, null), c.rows.map { it.hint })
    }

    @Test fun `warm-ups are W and an empty value is a dash`() {
        val s = SessionOps.addExerciseBlock(empty(), ref("Squat"), listOf(SetValues())).let { SessionOps.addWarmup(it, it.blocks[0].exercises[0].id) }
        val c = card(s)!!
        assertEquals(listOf("W", "1"), c.rows.map { it.label })
        assertEquals("–", c.rows[1].cells[0].value)
    }

    @Test fun `a circuit shows its round, and an EMOM its minute`() {
        val circuit = SessionOps.addRoundBlock(empty(), BlockType.Circuit, listOf(ref("Push-up"), ref("Row")), rounds = 3)
        val c = card(circuit)!!
        assertEquals("Circuit · round 1 of 3", c.title)
        assertEquals(listOf("Push-up", "Row"), c.rows.map { it.exercise })
        assertEquals(listOf("1", "1"), c.rows.map { it.label })

        var emom = SessionOps.addRoundBlock(empty(), BlockType.Emom, listOf(ref("Swing"), ref("Burpee")), rounds = 5, intervalSec = 60)
        emom = SessionOps.startEmom(emom, emom.blocks[0].id, 0)
        val e = card(emom, now = 190_000)!!
        assertEquals("EMOM · minute 4 of 10", e.title)
        assertEquals(listOf("3", "4"), e.rows.map { it.label })
        assertEquals(listOf(false, true), e.rows.map { it.next })
    }

    @Test fun `nothing to show with every set done or none added`() {
        assertNull(card(empty()))
        assertNull(card(SessionOps.markAllDone(rdl(), 10)))
    }
}

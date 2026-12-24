package dev.johboh.workouttracker.domain.format

import dev.johboh.workouttracker.domain.Fixtures
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.SessionMode
import dev.johboh.workouttracker.domain.model.TBlock
import dev.johboh.workouttracker.domain.session.SessionFactory
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BlockInferenceTest {

    @Test fun `blocks equal the server's own inference (from-history) for both golden workouts`() {
        for (name in listOf("power-emom", "hybrid-circuit")) {
            val w = Fixtures.workout(name)
            val ours = BlockInference.toTemplate(w.name, w.entries).blocks
            assertEquals(name, Fixtures.templateBlocksJson(name), DomainJson.template.encodeToJsonElement(ListSerializer(TBlock.serializer()), ours))
        }
    }

    @Test fun `EMOM interval is estimated from the ticks`() {
        val emom = BlockInference.infer(Fixtures.workout("power-emom").entries).single { it.type == BlockType.Emom }
        assertEquals(60, emom.intervalSec)
        assertEquals(5, emom.rounds)
        assertEquals(listOf("Suitcase Carry", "Plank"), emom.exercises.map { it.name })
    }

    @Test fun `editing a logged workout and finishing it unchanged gives the same entries`() {
        for (name in listOf("power-emom", "hybrid-circuit")) {
            val w = Fixtures.workout(name)
            val session = SessionFactory.fromEntries(w.entries, "cid", keepTicks = true, now = 0, fallbackBodyweight = 0.0, lookup = Fixtures.lookup)
            assertEquals(SessionMode.Edit(w.start, w.end), session.mode)
            if (name == "power-emom") assertEquals(75.0, session.bodyweight, 0.0)
            val again = EntryBuilder.build(session, FinishInfo(w.name, w.start, w.end, null))
            assertEquals(name, w.entries, again)
        }
    }

    @Test fun `train again copies values, clears ticks and starts now`() {
        val w = Fixtures.workout("hybrid-circuit")
        val s = SessionFactory.fromEntries(w.entries, "new", keepTicks = false, now = 42, fallbackBodyweight = 72.0, lookup = Fixtures.lookup)
        assertEquals(SessionMode.Live, s.mode)
        assertEquals(42L, s.startedAt)
        assertTrue(s.sets.none { it.done })
        val farmers = s.blocks[1].exercises.single { it.name == "Farmers Walk" }
        assertEquals(listOf(40.0, 30.0), farmers.sets.map { it.values.distanceM })
    }

    @Test fun `heart rate can be added to a logged cardio set, and train again takes no results along`() {
        val lookup = dev.johboh.workouttracker.domain.session.ExerciseLookup {
            dev.johboh.workouttracker.domain.model.ExerciseRef(it, dev.johboh.workouttracker.domain.model.ExerciseKind.CardioMachine.fields)
        }
        val row = e("Rowing (Machine)").copy(weight = null, reps = null, distanceKM = 5.0, time = "00:20:28", rpm = 26.0, timePer500 = 122.8, calories = 260.0)
        fun session(entry: Entry, ticks: Boolean) = SessionFactory.fromEntries(listOf(entry), "c", keepTicks = ticks, now = 0, fallbackBodyweight = 0.0, lookup = lookup)
        assertEquals(dev.johboh.workouttracker.domain.model.ExerciseKind.CardioMachine.fields, session(row, true).blocks[0].exercises[0].fields)

        val again = dev.johboh.workouttracker.domain.session.SessionOps.withoutResults(session(row.copy(heartRate = 158.0), false))
        assertEquals(dev.johboh.workouttracker.domain.model.SetValues(distanceKM = 5.0, timeSec = 1228), again.blocks[0].exercises[0].sets[0].values)
    }

    @Test fun `save as new workout keeps every set, ends now and gives the same entries at the new time`() {
        for (name in listOf("power-emom", "hybrid-circuit")) {
            val w = Fixtures.workout(name)
            val logged = SessionFactory.fromEntries(w.entries, "old", keepTicks = true, now = 0, fallbackBodyweight = 0.0, lookup = Fixtures.lookup)
            val now = w.end + 3 * 24 * 3_600_000L
            val s = SessionFactory.asNew(logged.copy(templateId = "t"), "new", w.start, w.end, now)
            val start = now - (w.end - w.start)
            assertEquals("new", s.clientId)
            assertEquals(SessionMode.Edit(start, now, asNew = true), s.mode)
            assertEquals(start, s.startedAt)
            assertNull(s.templateId)
            val shift = start - w.start
            val again = EntryBuilder.build(s, FinishInfo(w.name, start, now, null))
            val expected = w.entries.map { it.copy(start = start, end = now, checked = it.checked?.plus(shift)?.coerceIn(start, now)) }
            assertEquals(name, expected, again)
        }
    }

    @Test fun `a copy of a workout with no length still lasts a minute`() {
        val lookup = dev.johboh.workouttracker.domain.session.ExerciseLookup { dev.johboh.workouttracker.domain.model.ExerciseRef(it, emptyList()) }
        val logged = SessionFactory.fromEntries(listOf(e("A")), "old", keepTicks = true, now = 0, fallbackBodyweight = 0.0, lookup = lookup)
        val s = SessionFactory.asNew(logged, "new", 5_000, 5_000, 1_000_000)
        assertEquals(SessionMode.Edit(1_000_000 - SessionFactory.MIN_LENGTH_MS, 1_000_000, asNew = true), s.mode)
        assertTrue(s.sets.all { it.done })
    }

    @Test fun `normal entries group by consecutive exercise`() {
        val blocks = BlockInference.infer(listOf(e("A"), e("A"), e("B"), e("A")))
        assertEquals(listOf("A" to 2, "B" to 1, "A" to 1), blocks.map { it.exercises.single().name to it.exercises.single().sets.size })
        assertTrue(blocks.all { it.type == BlockType.Exercise && it.rounds == 0 })
    }

    @Test fun `a round missing a set is filled for templates and stays left out on re-finish`() {
        // Round 2 lacks B: B's set was deleted at finish.
        val logged = listOf(e("A", "round", 1), e("B", "round", 2), e("A", "round", 3), e("C", "round", 4))
        val block = BlockInference.infer(logged).single()
        assertEquals(2, block.rounds)
        assertEquals(listOf("A", "B", "C"), block.exercises.map { it.name })
        assertNull(block.exercises[1].sets[1])
        assertEquals(2, BlockInference.toTemplateBlock(block).exercises[1].sets.size)

        val lookup = dev.johboh.workouttracker.domain.session.ExerciseLookup { dev.johboh.workouttracker.domain.model.ExerciseRef(it, emptyList()) }
        val session = SessionFactory.fromEntries(logged, "c", keepTicks = true, now = 0, fallbackBodyweight = 0.0, lookup = lookup)
        assertEquals(logged, EntryBuilder.build(session, FinishInfo("W", 1, 100, null)))
    }

    @Test fun `interval falls back to 60 s without ticks`() {
        assertEquals(60, BlockInference.estimateIntervalSec(listOf(e("A", "emom"), e("B", "emom"))))
        assertEquals(90, BlockInference.estimateIntervalSec(listOf(e("A", "emom", 0), e("B", "emom", 90_000), e("A", "emom", 180_400))))
    }

    private fun e(exercise: String, special: String? = null, checked: Long = 1) = Entry(
        workout = "W", start = 1, end = 100, exercise = exercise, specialset = special,
        weight = 10.0, reps = 5, checked = checked,
    )
}

package dev.johboh.workouttracker.domain.format

import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.ExerciseKind
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.SetValues
import dev.johboh.workouttracker.domain.session.SessionOps
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EntryBuilderTest {
    private val finish = FinishInfo("TEST workout", start = 1_000, end = 9_000, comment = "  ")
    private val a = ExerciseRef("A", ExerciseKind.WeightReps.fields)
    private val b = ExerciseRef("B", ExerciseKind.WeightReps.fields)
    private fun empty() = Session(clientId = "c", name = "TEST workout", startedAt = 1_000, bodyweight = 72.0)
    private fun tickAll(s: Session) = s.sets.fold(s) { acc, set -> SessionOps.tick(acc, set.id, 5_000) }

    @Test fun `circuits and EMOMs interleave by round`() {
        for (type in listOf(BlockType.Circuit, BlockType.Emom)) {
            var s = SessionOps.addRoundBlock(empty(), type, listOf(a, b), rounds = 3)
            s = tickAll(s)
            val entries = EntryBuilder.build(s, finish)
            assertEquals(listOf("A", "B", "A", "B", "A", "B"), entries.map { it.exercise })
            assertTrue(entries.all { it.specialset == type.specialset })
        }
    }

    @Test fun `normal sets have no specialset and keep their order`() {
        var s = SessionOps.addExerciseBlock(empty(), a, listOf(SetValues(weight = 10.0), SetValues(weight = 20.0)))
        s = SessionOps.addExerciseBlock(s, b)
        s = tickAll(s)
        val entries = EntryBuilder.build(s, finish)
        assertEquals(listOf("A" to 10.0, "A" to 20.0, "B" to 0.0), entries.map { it.exercise to it.weight })
        assertTrue(entries.all { it.specialset == null })
    }

    @Test fun `sets not done are left out, and an exercise with none done is left out entirely`() {
        var s = SessionOps.addExerciseBlock(empty(), a, listOf(SetValues(reps = 1), SetValues(reps = 2)))
        s = SessionOps.addExerciseBlock(s, b, listOf(SetValues(reps = 3)))
        s = SessionOps.tick(s, s.blocks[0].exercises[0].sets[1].id, 5_000)
        val entries = EntryBuilder.build(s, finish)
        assertEquals(listOf("A" to 2), entries.map { it.exercise to it.reps })
    }

    @Test fun `every column is present, flags are never null, workout-level fields repeat`() {
        var s = SessionOps.addExerciseBlock(empty(), a, listOf(SetValues(weight = 24.0, reps = 8)))
        s = tickAll(s)
        val json = DomainJson.entries.encodeToJsonElement(Entry.serializer(), EntryBuilder.build(s, finish).single()).jsonObject
        assertEquals(
            listOf("workout", "start", "end", "exercise", "specialset", "weight", "bodyweight", "extraWeight",
                "distanceKM", "distanceM", "reps", "rpm", "time-per-500", "calories", "time", "warmup", "max",
                "fail", "checked", "setComment", "workoutComment", "form", "sleep", "calories_2", "stress"),
            json.keys.toList(),
        )
        assertEquals(JsonPrimitive(false), json["warmup"])
        assertEquals(JsonPrimitive(false), json["max"])
        assertEquals(JsonPrimitive(false), json["fail"])
        assertEquals("whole numbers are integers", "24", json["weight"].toString())
        assertEquals("a blank comment is null", JsonNull, json["workoutComment"])
        assertEquals(JsonPrimitive(5_000L), json["checked"])
    }

    @Test fun `Q1 - empty columns of the exercise's kind are 0, the rest null`() {
        val rowing = ExerciseRef("Rowing (Machine)", ExerciseKind.CardioMachine.fields)
        var s = SessionOps.addExerciseBlock(empty(), rowing, listOf(SetValues(distanceKM = 2.0, timePer500 = 120.0)))
        s = tickAll(s)
        val e = EntryBuilder.build(s, finish).single()
        assertEquals(2.0, e.distanceKM!!, 0.0)
        assertEquals(0.0, e.rpm!!, 0.0)
        assertEquals(0.0, e.calories!!, 0.0)
        assertEquals("00:00:00", e.time)
        assertNull(e.weight)
        assertNull(e.reps)
        assertNull(e.bodyweight)
    }

    @Test fun `heart rate is written when there is one, and left out otherwise`() {
        val running = ExerciseRef("Running", ExerciseKind.Cardio.fields)
        val s = tickAll(SessionOps.addExerciseBlock(empty(), running, listOf(SetValues(distanceKM = 5.0, heartRate = 152.0), SetValues(distanceKM = 5.0), SetValues(heartRate = 0.0))))
        val entries = EntryBuilder.build(s, finish)
        assertEquals(listOf(152.0, null, null), entries.map { it.heartRate })
        val json = entries.map { DomainJson.entries.encodeToJsonElement(Entry.serializer(), it).jsonObject }
        assertEquals("152", json[0]["heartRate"].toString())
        assertFalse("heartRate" in json[1])
        assertEquals(entries, json.map { DomainJson.entries.decodeFromJsonElement(Entry.serializer(), it) })
    }

    @Test fun `bodyweight is filled only where the exercise's fields have it`() {
        val pullUp = ExerciseRef("Pull-Up", ExerciseKind.BodyweightReps.fields)
        var s = SessionOps.addExerciseBlock(empty(), pullUp, listOf(SetValues(reps = 8)))
        s = SessionOps.addExerciseBlock(s, a, listOf(SetValues(weight = 80.0, reps = 8)))
        s = tickAll(s)
        val (pu, rdl) = EntryBuilder.build(s, finish)
        assertEquals(72.0, pu.bodyweight!!, 0.0)
        assertEquals(0.0, pu.extraWeight!!, 0.0)
        assertNull(rdl.bodyweight)
    }

    @Test fun `Q2 - Dead Bug logs bodyweight and reps without extraWeight`() {
        val deadBug = ExerciseRef("Dead Bug", listOf(Field.Bodyweight, Field.Reps))
        var s = SessionOps.addExerciseBlock(empty(), deadBug, listOf(SetValues(reps = 10, extraWeight = 5.0)))
        s = tickAll(s)
        val e = EntryBuilder.build(s, finish).single()
        assertEquals(72.0, e.bodyweight!!, 0.0)
        assertEquals(10, e.reps)
        assertNull(e.extraWeight)
    }

    @Test fun `set flags and comments are written`() {
        var s = SessionOps.addExerciseBlock(empty(), a, listOf(SetValues(reps = 5)))
        val id = s.blocks[0].exercises[0].sets[0].id
        s = SessionOps.setWarmup(s, id, true)
        s = SessionOps.setMax(s, id, true)
        s = SessionOps.setSetComment(s, id, "slow")
        s = tickAll(s)
        val e = EntryBuilder.build(s, finish.copy(comment = "good day")).single()
        assertTrue(e.warmup && e.max && !e.fail)
        assertEquals("slow", e.setComment)
        assertEquals("good day", e.workoutComment)
    }

    @Test fun `the validator accepts built entries and rejects what the server rejects`() {
        var s = SessionOps.addExerciseBlock(empty(), a, listOf(SetValues(reps = 5)))
        s = tickAll(s)
        val good = EntryBuilder.build(s, finish)
        assertEquals(emptyList<String>(), EntryValidator.validate(good))
        val e = good.single()
        assertTrue(EntryValidator.validate(emptyList()).isNotEmpty())
        assertTrue(EntryValidator.validate(listOf(e.copy(workout = " "))).isNotEmpty())
        assertTrue(EntryValidator.validate(listOf(e.copy(exercise = ""))).isNotEmpty())
        assertTrue(EntryValidator.validate(listOf(e.copy(end = 0))).isNotEmpty())
        assertTrue(EntryValidator.validate(listOf(e.copy(time = "1:00"))).isNotEmpty())
        assertTrue(EntryValidator.validate(listOf(e.copy(specialset = "superset"))).isNotEmpty())
        assertTrue(EntryValidator.validate(listOf(e.copy(weight = Double.NaN))).isNotEmpty())
        assertTrue(EntryValidator.validate(listOf(e, e.copy(end = 9_001))).isNotEmpty())
    }
}

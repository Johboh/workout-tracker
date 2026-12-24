package dev.johboh.workouttracker.domain.model

import dev.johboh.workouttracker.domain.format.DomainJson
import dev.johboh.workouttracker.domain.format.EntryBuilder
import dev.johboh.workouttracker.domain.format.FinishInfo
import dev.johboh.workouttracker.domain.session.ExerciseLookup
import dev.johboh.workouttracker.domain.session.SessionFactory
import dev.johboh.workouttracker.domain.session.SessionOps
import dev.johboh.workouttracker.domain.template.TemplateFactory
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

class SetupTest {
    private val lookup = ExerciseLookup { ExerciseRef(it, listOf(Field.Weight, Field.Reps), 1) }
    private fun notch(n: Int) = JsonObject(mapOf("incline" to JsonPrimitive(n)))

    private val templateJson = """{"name": "Day B", "blocks": [{"type": "exercise", "exercises": [
        {"exercise": "Incline Dumbbell Press", "setup": {"incline": 3, "seat": "low"}, "sets": [{"weight": 23.5, "reps": 8}, {"weight": 23.5, "reps": 8}]},
        {"exercise": "Lat Pulldown", "sets": [{"weight": 50, "reps": 10}]}]}]}"""

    private fun template() = DomainJson.template.decodeFromString(Template.serializer(), templateJson)

    @Test fun `the notch is read, set, cleared and said`() {
        assertEquals(3, Setup.incline(notch(3)))
        assertNull(Setup.incline(null))
        assertEquals(notch(4), Setup.with(notch(3), Setup.INCLINE, 4))
        assertEquals(notch(0), Setup.with(null, Setup.INCLINE, 0))
        assertNull(Setup.with(notch(3), Setup.INCLINE, null))
        assertEquals("Bench notch 3", Setup.text(notch(3)))
        assertNull(Setup.text(notch(0)))
        assertNull(Setup.text(null))
    }

    @Test fun `a template keeps its setup, keys this app does not know included, when sent back`() {
        val out = DomainJson.template.parseToJsonElement(DomainJson.template.encodeToString(Template.serializer(), template())).jsonObject
        val exercises = out["blocks"]!!.jsonArray[0].jsonObject["exercises"]!!.jsonArray
        assertEquals(DomainJson.template.parseToJsonElement("""{"incline": 3, "seat": "low"}"""), exercises[0].jsonObject["setup"])
        assertFalse("setup" in exercises[1].jsonObject)
    }

    @Test fun `a workout from the template has the notch, can change it, and puts it on every set it uploads`() {
        var s = SessionFactory.fromTemplate(template(), "t1", "c1", 1_000, 80.0, lookup)
        val press = s.blocks[0].exercises[0]
        assertEquals(3, Setup.incline(press.setup))

        s = SessionOps.setSetup(s, press.id, Setup.INCLINE, 4)
        s.sets.forEach { set -> s = SessionOps.tick(s, set.id, 2_000) }
        val entries = EntryBuilder.build(s, FinishInfo("Day B", 1_000, 3_000))
        assertEquals(listOf(4, 4, null), entries.map { Setup.incline(it.setup) })
        assertEquals("low", (entries[0].setup!!["seat"] as JsonPrimitive).content)

        // On the wire: on each set of the exercise, and left out of the others.
        val json = entries.map { DomainJson.entries.encodeToJsonElement(Entry.serializer(), it).jsonObject }
        assertEquals(DomainJson.entries.parseToJsonElement("""{"incline": 4, "seat": "low"}"""), json[1]["setup"])
        assertFalse("setup" in json[2])
        assertTrue("setComment" in json[2]) // the other columns are still all there

        // The layout and Update workout carry it too.
        assertEquals(4, Setup.incline(TemplateFactory.blocks(s.blocks, done = true)[0].exercises[0].setup))
        assertEquals(4, Setup.incline(TemplateFactory.fromSession(s).blocks[0].exercises[0].setup))

        // The notch cleared: gone from the sets, and the key this app does not know stays.
        s = SessionOps.setSetup(s, press.id, Setup.INCLINE, null)
        assertEquals(DomainJson.entries.parseToJsonElement("""{"seat": "low"}"""), EntryBuilder.build(s, FinishInfo("Day B", 1_000, 3_000))[0].setup)
        s = SessionOps.setSetup(s, s.blocks[0].exercises[1].id, Setup.INCLINE, null)
        assertNull(EntryBuilder.build(s, FinishInfo("Day B", 1_000, 3_000))[2].setup)
    }

    @Test fun `a logged workout opened again has its notch`() {
        val e = Entry(workout = "Day B", start = 1_000, end = 3_000, exercise = "Incline Dumbbell Press", weight = 23.5, reps = 8, checked = 2_000, setup = notch(3))
        val s = SessionFactory.fromEntries(listOf(e, e.copy(checked = 2_500)), "c1", keepTicks = true, now = 5_000, fallbackBodyweight = 80.0, lookup = lookup)
        assertEquals(3, Setup.incline(s.blocks[0].exercises[0].setup))
        val parsed = DomainJson.entries.decodeFromString(Entry.serializer(), """{"workout": "W", "start": 1, "exercise": "X", "setup": {"incline": 3}}""")
        assertEquals(3, Setup.incline(parsed.setup))
    }

    @Test fun `changing to another exercise drops the old one's notch`() {
        var s = SessionFactory.fromTemplate(template(), "t1", "c1", 1_000, 80.0, lookup)
        val id = s.blocks[0].exercises[0].id
        s = SessionOps.changeExercise(s, id, lookup.ref("Incline Dumbbell Press"))
        assertEquals(3, Setup.incline(s.blocks[0].exercises[0].setup))
        s = SessionOps.changeExercise(s, id, lookup.ref("Incline Bench Press"))
        assertNull(s.blocks[0].exercises[0].setup)
    }

    @Test fun `0 picked on an exercise without an incline is no notch`() {
        assertEquals(0, Setup.picked(0, inLibrary = true))
        assertNull(Setup.picked(0, inLibrary = false))
        assertEquals(4, Setup.picked(4, inLibrary = false))
    }

    @Test fun `the library says which exercises have a bench notch`() {
        assertTrue(HowLogged(setup = listOf("incline")).incline)
        assertFalse(HowLogged().incline)
    }

    @Test fun `a rower's damper is read, set and said, with the notch`() {
        val damper = Setup.with(null, Setup.DAMPER, 7)
        assertEquals(7, Setup.value(damper, Setup.DAMPER))
        assertNull(Setup.incline(damper))
        assertEquals("Damper 7", Setup.text(damper))
        // Both, in a fixed order; the notch's 0 is still not worth saying.
        assertEquals("Bench notch 3, damper 7", Setup.text(Setup.with(damper, Setup.INCLINE, 3)))
        assertEquals("Damper 7", Setup.text(Setup.with(damper, Setup.INCLINE, 0)))
        // A key this app does not know is kept, but not shown.
        val unknown = JsonObject(mapOf("seat" to JsonPrimitive(2), "damper" to JsonPrimitive(8)))
        assertEquals(listOf(Setup.DAMPER to 8), Setup.shown(unknown).map { it.first.key to it.second })
        assertEquals(1, Setup.picked(Setup.DAMPER, 1, inLibrary = false))
        assertEquals(listOf("damper"), HowLogged(setup = listOf("seat", "damper")).setupKinds.map { it.key })
        assertEquals(1..10, Setup.kind(Setup.DAMPER)!!.let { it.min..it.max })
    }
}

package dev.johboh.workouttracker.domain.template

import dev.johboh.workouttracker.domain.Fixtures
import dev.johboh.workouttracker.domain.format.DomainJson
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.TBlock
import dev.johboh.workouttracker.domain.model.TExercise
import dev.johboh.workouttracker.domain.model.TSet
import dev.johboh.workouttracker.domain.model.Template
import dev.johboh.workouttracker.domain.session.SessionFactory
import dev.johboh.workouttracker.domain.session.SessionOps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TemplateTest {

    @Test fun `template to editor session and back is lossless`() {
        for (name in listOf("power-emom", "hybrid-circuit")) {
            val template = Fixtures.template(name)
            val session = SessionFactory.fromTemplate(template, "t", "c", 0, 72.0, Fixtures.lookup)
            assertEquals(name, template, TemplateFactory.fromSession(session))
            assertEquals(name, emptyList<String>(), TemplateValidator.validate(template))
        }
    }

    @Test fun `S1 flags are read and written, defaults are left out`() {
        val pullUps = Fixtures.template("power-emom").blocks.single { b -> b.exercises.any { it.exercise == "Pull-Up" } }
        assertTrue(pullUps.exercises.single().sets.all { it.max && !it.fail })
        val json = DomainJson.template.encodeToString(TSet.serializer(), TSet(reps = 8, extraWeight = 0.0, max = true))
        assertEquals("""{"reps":8,"extraWeight":0,"max":true}""", json)
    }

    @Test fun `adding a round in the editor keeps the template valid`() {
        val template = Fixtures.template("hybrid-circuit")
        var s = SessionFactory.fromTemplate(template, "t", "c", 0, 72.0, Fixtures.lookup)
        val circuit = s.blocks.single { it.type == BlockType.Circuit }
        s = SessionOps.addRound(s, circuit.id)
        val edited = TemplateFactory.fromSession(s)
        assertEquals(emptyList<String>(), TemplateValidator.validate(edited))
        assertEquals(3, edited.blocks[1].rounds)
        assertTrue(edited.blocks[1].exercises.all { it.sets.size == 3 })
    }

    @Test fun `the validator mirrors the server's rules`() {
        val set = TSet(reps = 5)
        val ex = TExercise("A", sets = listOf(set))
        fun t(vararg blocks: TBlock, name: String = "T") = Template(name, blocks = blocks.toList())
        fun bad(t: Template) = assertTrue(t.toString(), TemplateValidator.validate(t).isNotEmpty())

        assertEquals(emptyList<String>(), TemplateValidator.validate(t(TBlock(BlockType.Exercise, exercises = listOf(ex)))))
        bad(t(name = " ", blocks = arrayOf(TBlock(BlockType.Exercise, exercises = listOf(ex)))))
        bad(t())
        bad(t(TBlock(BlockType.Exercise, exercises = listOf(ex, ex))))
        bad(t(TBlock(BlockType.Exercise, rounds = 1, exercises = listOf(ex))))
        bad(t(TBlock(BlockType.Exercise, exercises = listOf(ex.copy(sets = emptyList())))))
        bad(t(TBlock(BlockType.Circuit, rounds = 2, exercises = listOf(ex))))
        bad(t(TBlock(BlockType.Circuit, rounds = 1, intervalSeconds = 60, exercises = listOf(ex))))
        bad(t(TBlock(BlockType.Emom, rounds = 1, exercises = listOf(ex))))
        bad(t(TBlock(BlockType.Emom, rounds = 0, intervalSeconds = 60, exercises = listOf(ex.copy(sets = emptyList())))))
        bad(t(TBlock(BlockType.Exercise, exercises = listOf(ex.copy(sets = listOf(TSet(time = "45")))))))
        assertEquals(emptyList<String>(), TemplateValidator.validate(t(TBlock(BlockType.Emom, rounds = 1, intervalSeconds = 60, exercises = listOf(ex)))))
    }

    /** What the web page's editor and its chat assistant can write (2026-12-11): every field the schema allows. */
    @Test fun `a template using every field survives the app unchanged`() {
        val json = """
            {"name": "TEST Everything", "note": "Workout note",
             "blocks": [
               {"type": "exercise", "exercises": [{"exercise": "Romanian Deadlift", "note": "Pause at the chest",
                 "sets": [{"weight": 40, "reps": 10, "warmup": true, "comment": "easy"},
                          {"weight": 80, "reps": 5, "max": true}, {"weight": 80, "reps": 5, "fail": true, "comment": "last one"}]}]},
               {"type": "circuit", "rounds": 2, "exercises": [
                 {"exercise": "Kettlebell Swing", "note": "Hips", "sets": [{"weight": 24, "reps": 12, "warmup": true}, {"weight": 24, "reps": 12, "comment": "faster"}]},
                 {"exercise": "Plank", "sets": [{"time": "00:00:45"}, {"time": "00:01:00", "max": true}]}]},
               {"type": "emom", "rounds": 2, "interval_seconds": 90, "exercises": [
                 {"exercise": "Hanging Leg Raise", "note": "Steady", "sets": [{"reps": 10, "fail": true}, {"reps": 10, "comment": "all out"}]}]}
             ]}
        """.trimIndent()
        val template = DomainJson.template.decodeFromString(Template.serializer(), json)
        val session = SessionFactory.fromTemplate(template, "t", "c", 0, 72.0, Fixtures.lookup)
        assertEquals(template, TemplateFactory.fromSession(session, template.name, template.note))
    }
}

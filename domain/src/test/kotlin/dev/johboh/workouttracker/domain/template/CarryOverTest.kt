package dev.johboh.workouttracker.domain.template

import dev.johboh.workouttracker.domain.Fixtures
import dev.johboh.workouttracker.domain.format.DomainJson
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.ExerciseKind
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.TBlock
import dev.johboh.workouttracker.domain.model.TExercise
import dev.johboh.workouttracker.domain.model.TSet
import dev.johboh.workouttracker.domain.model.Template
import dev.johboh.workouttracker.domain.session.SessionFactory
import dev.johboh.workouttracker.domain.session.SessionOps
import dev.johboh.workouttracker.domain.session.Swaps
import dev.johboh.workouttracker.domain.session.Unchecked
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarryOverTest {
    private fun entry(weight: Double?, reps: Int?, warmup: Boolean = false) = Entry(
        workout = "Day B", start = 1, exercise = "Dumbbell Row", weight = weight, reps = reps, warmup = warmup,
        bodyweight = 72.0, rpm = 30.0, setComment = "felt heavy", max = true,
    )

    @Test fun `last time becomes planned sets with order, warm-ups and flags, without notes or bodyweight`() {
        val planned = LastTime.planned(listOf(entry(20.0, 10, warmup = true), entry(31.0, 8), entry(31.0, 7)))
        assertEquals(
            listOf(
                TSet(weight = 20.0, reps = 10, warmup = true, max = true),
                TSet(weight = 31.0, reps = 8, max = true),
                TSet(weight = 31.0, reps = 7, max = true),
            ),
            planned,
        )
    }

    @Test fun `per round takes the working sets only, repeats the last and cuts to the rounds`() {
        val planned = listOf(TSet(weight = 20.0, warmup = true), TSet(weight = 30.0), TSet(weight = 32.0))
        assertEquals(listOf(30.0, 32.0, 32.0, 32.0), LastTime.perRound(planned, 4).map { it.weight })
        assertEquals(listOf(30.0), LastTime.perRound(planned, 1).map { it.weight })
        assertEquals(emptyList<TSet>(), LastTime.perRound(listOf(TSet(weight = 20.0, warmup = true)), 3))
    }

    @Test fun `planned sets start an exercise block with their warm-ups and flags`() {
        val ref = ExerciseRef("Dumbbell Row", ExerciseKind.WeightReps.fields, 2)
        val s = SessionOps.addPlannedExercise(SessionFactory.empty("c", "W", 0, 72.0), ref, LastTime.planned(listOf(entry(20.0, 10, true), entry(31.0, 8))))
        val sets = s.blocks.single().exercises.single().sets
        assertEquals(listOf(true, false), sets.map { it.warmup })
        assertEquals(listOf(20.0, 31.0), sets.map { it.values.weight })
        assertTrue(sets.all { it.max && it.comment == null && !it.done })
    }

    private val ab = Template(
        name = "TEST A",
        blocks = listOf(
            TBlock(BlockType.Exercise, exercises = listOf(TExercise("Romanian Deadlift", sets = List(3) { TSet(weight = 60.0, reps = 8) }))),
            TBlock(BlockType.Exercise, exercises = listOf(TExercise("Pull-Up", sets = List(3) { TSet(reps = 8) }))),
            TBlock(
                BlockType.Circuit, rounds = 2,
                exercises = listOf(
                    TExercise("Kettlebell Swing", sets = List(2) { TSet(weight = 24.0, reps = 15) }),
                    TExercise("Plank", sets = List(2) { TSet(time = "00:00:45") }),
                ),
            ),
        ),
    )

    private fun start() = SessionFactory.fromTemplate(ab, "t", "c", 0, 72.0, Fixtures.lookup)
    private fun Session.ex(name: String) = blocks.flatMap { it.exercises }.first { it.name == name }
    private fun Session.tickAll(name: String? = null) =
        blocks.flatMap { it.exercises }.filter { name == null || it.name == name }.flatMap { it.sets }.fold(this) { acc, set -> SessionOps.tick(acc, set.id, 1) }
    private fun Session.untickAll(name: String) = ex(name).sets.fold(this) { acc, set -> SessionOps.untick(acc, set.id) }
    private fun changes(s: Session) = ShapeChange.of(ab, s).map { it.text }

    @Test fun `an exercise left undone is skipped, not removed, and the layout keeps it`() {
        val s = start().tickAll().untickAll("Pull-Up")
        assertEquals(emptyList<String>(), changes(s))
        val pull = FinishLayout.of(s)[1].exercises.single()
        assertEquals("Pull-Up", pull.exercise)
        assertEquals(listOf(false, false, false), pull.sets.map { it.done })
        assertEquals(listOf(true, true, true), FinishLayout.of(s)[0].exercises.single().sets.map { it.done })
        assertEquals("other values are no change", emptyList<String>(), changes(SessionOps.setValue(s, s.ex("Romanian Deadlift").sets[0].id, Field.Weight, 80.0)))
    }

    @Test fun `a set added and left undone is dropped, done it changes the set count`() {
        val s = start().tickAll()
        val added = SessionOps.addSet(s, s.ex("Romanian Deadlift").id)
        assertEquals(emptyList<String>(), changes(added))
        assertEquals(3, FinishLayout.of(added)[0].exercises.single().sets.size)
        val done = added.tickAll("Romanian Deadlift")
        assertEquals(listOf("Romanian Deadlift: 4 sets instead of 3"), changes(done))
        val deleted = SessionOps.deleteSet(s, s.ex("Pull-Up").sets.last().id)!!.first
        assertEquals(listOf("Pull-Up: 2 sets instead of 3"), changes(deleted))
    }

    @Test fun `exercises added, removed and moved`() {
        val s = start().tickAll()
        val plus = SessionOps.addExerciseBlock(s, Fixtures.lookup.ref("Farmers Walk"))
        assertEquals("added and left undone: dropped", emptyList<String>(), changes(plus))
        assertEquals(3, FinishLayout.of(plus).size)
        assertEquals(listOf("Added Farmers Walk"), changes(plus.tickAll("Farmers Walk")))
        assertEquals(listOf("Removed Pull-Up"), changes(SessionOps.removeExercise(s, s.ex("Pull-Up").id)))
        assertEquals(listOf("New exercise order"), changes(SessionOps.moveBlock(s, s.blocks[0].id, 1)))
        assertEquals(listOf("New exercise order"), changes(SessionOps.moveExercise(s, s.ex("Plank").id, 0)))
    }

    @Test fun `a swap is a line of its own, whatever its sets`() {
        val s = start()
        val swapped = Swaps.swap(s, s.ex("Romanian Deadlift").id, Fixtures.lookup.ref("Suitcase Carry"), List(4) { TSet(weight = 30.0) }).tickAll()
        assertEquals(listOf("Romanian Deadlift → Suitcase Carry (Smart shuffle)"), changes(swapped))
        assertEquals("Suitcase Carry", FinishLayout.of(swapped)[0].exercises.single().exercise)
    }

    @Test fun `a round added counts only when some set of it is done`() {
        val s = start().tickAll()
        val circuit = s.blocks[2]
        val plus = SessionOps.addRound(s, circuit.id)
        assertEquals(emptyList<String>(), changes(plus))
        assertEquals(2, FinishLayout.of(plus)[2].rounds)
        assertEquals(listOf(2, 2), FinishLayout.of(plus)[2].exercises.map { it.sets.size })
        val one = SessionOps.tick(plus, plus.ex("Plank").sets.last().id, 1)
        assertEquals(listOf("Kettlebell Swing + Plank: 3 rounds instead of 2"), changes(one))
        val layout = FinishLayout.of(one)[2]
        assertEquals(3, layout.rounds)
        assertEquals(listOf(true, true, false), layout.exercises[0].sets.map { it.done })
    }

    @Test fun `the layout says done on every set, a template never`() {
        val s = start().tickAll("Romanian Deadlift")
        val json = DomainJson.template.encodeToString(ListSerializer(TBlock.serializer()), FinishLayout.of(s))
        assertTrue(json, json.contains("\"done\":true") && json.contains("\"done\":false"))
        assertTrue(json.contains("\"rounds\":2"))
        val template = DomainJson.template.encodeToString(Template.serializer(), TemplateFactory.fromSession(s))
        assertFalse(template, template.contains("done"))
    }

    @Test fun `the sets not done, one line per exercise`() {
        val s = start().tickAll()
        val open = s.ex("Romanian Deadlift").sets.drop(1).fold(s) { acc, set -> SessionOps.untick(acc, set.id) }
            .untickAll("Pull-Up").let { SessionOps.untick(it, it.ex("Plank").sets[1].id) }
        assertEquals(
            listOf("Romanian Deadlift · sets 2 and 3", "Pull-Up · all 3 sets", "Plank · round 2"),
            Unchecked.lines(open),
        )
        assertTrue(Unchecked.anyPlanned(open))
        val added = SessionOps.addSet(s, s.ex("Pull-Up").id)
        assertEquals(listOf("Pull-Up · set 4"), Unchecked.lines(added))
        assertFalse("only an added set is open", Unchecked.anyPlanned(added))
    }

    @Test fun `the new template fields are read, and a template as GET returns it parses`() {
        val t = DomainJson.template.decodeFromString(
            Template.serializer(),
            """{"name":"TEST A","blocks":[{"type":"emom","rounds":1,"interval_seconds":60,"exercises":[{"exercise":"Plank","sets":[{"time":"00:00:45"}]}]}],
               "fixed":true,"last_done":"2026-12-11T10:00:00+01:00","can_undo":true,"id":"x","rev":3}""",
        )
        assertTrue(t.fixed)
        assertTrue(t.canUndo)
        assertEquals("2026-12-11T10:00:00+01:00", t.lastDone)
        assertEquals(BlockType.Emom, t.blocks.single().type)
        assertEquals(TemplateUpdate.Values, TemplateUpdate.of(null))
        assertEquals(TemplateUpdate.Structure, TemplateUpdate.of("structure"))
    }
}

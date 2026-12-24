package dev.johboh.workouttracker.domain.session

import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.SetValues
import dev.johboh.workouttracker.domain.model.TBlock
import dev.johboh.workouttracker.domain.model.TExercise
import dev.johboh.workouttracker.domain.model.TSet
import dev.johboh.workouttracker.domain.model.Template
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SwapsTest {
    private val lookup = ExerciseLookup { ExerciseRef(it, dev.johboh.workouttracker.domain.model.ExerciseKind.WeightReps.fields) }

    private val template = Template(
        name = "Day A",
        blocks = listOf(
            TBlock(BlockType.Exercise, exercises = listOf(TExercise("Squat", sets = listOf(TSet(weight = 80.0, reps = 8))))),
            TBlock(
                BlockType.Exercise,
                exercises = listOf(TExercise("Romanian Deadlift", note = "Hinge", sets = listOf(TSet(weight = 40.0, reps = 10, warmup = true), TSet(weight = 80.0, reps = 8), TSet(weight = 80.0, reps = 8)))),
            ),
            TBlock(
                BlockType.Circuit,
                rounds = 3,
                exercises = listOf(
                    TExercise("Plank", sets = List(3) { TSet(time = "00:00:45") }),
                    TExercise("Push-Up", sets = List(3) { TSet(reps = 12) }),
                ),
            ),
        ),
    )

    private fun session(): Session = SessionFactory.fromTemplate(template, "t1", "c", 0, 72.0, lookup)
    private fun Session.ex(name: String) = blocks.flatMap { it.exercises }.first { it.name == name }
    private fun ref(name: String) = lookup.ref(name)
    private val kb = listOf(TSet(weight = 26.0, reps = 10), TSet(weight = 26.0, reps = 10), TSet(weight = 26.0, reps = 10), TSet(weight = 26.0, reps = 10))

    @Test fun `a swap takes the same place with the option's sets as planned values`() {
        val s = session()
        val rdl = s.ex("Romanian Deadlift")
        val out = Swaps.swap(s, rdl.id, ref("Kettlebell Swing"), kb)

        assertEquals(listOf("Squat", "Kettlebell Swing", "Plank", "Push-Up"), out.blocks.flatMap { it.exercises }.map { it.name })
        val swing = out.ex("Kettlebell Swing")
        assertEquals(rdl.id, swing.id)
        assertEquals("Romanian Deadlift", swing.swappedFrom)
        assertFalse(swing.keepSwap)
        assertNull(swing.note)
        assertEquals(List(4) { SetValues(weight = 26.0, reps = 10) }, swing.sets.map { it.values })
        assertTrue(swing.sets.none { it.done })
        // New set ids, never used before.
        assertTrue(swing.sets.all { it.id >= s.nextId })
        assertEquals(s.nextId + 4, out.nextId)
        // The template is not touched: nothing else changed.
        assertEquals(s.blocks[0], out.blocks[0])
        assertEquals(s.blocks[2], out.blocks[2])
    }

    @Test fun `in the workout editor a swap is a plain replacement`() {
        val s = session()
        val rdl = s.ex("Romanian Deadlift")
        val out = Swaps.swap(s, rdl.id, ref("Kettlebell Swing"), kb, record = false)
        val swing = out.ex("Kettlebell Swing")
        assertEquals(rdl.id, swing.id)
        assertNull(swing.swappedFrom)
        assertFalse(swing.keepSwap)
        assertEquals(List(4) { SetValues(weight = 26.0, reps = 10) }, swing.sets.map { it.values })
        assertNull(Swaps.from(swing))
    }

    @Test fun `in a circuit each round gets the option's first working set`() {
        val s = session()
        val plank = s.ex("Plank")
        val out = Swaps.swap(s, plank.id, ref("Dead Bug"), listOf(TSet(reps = 5, warmup = true), TSet(reps = 10), TSet(reps = 12)))
        val bug = out.ex("Dead Bug")
        assertEquals(3, bug.sets.size)
        assertEquals(List(3) { SetValues(reps = 10) }, bug.sets.map { it.values })
        assertTrue(bug.sets.none { it.warmup })
        assertEquals(3, out.blocks[2].rounds)
    }

    @Test fun `no planned sets keeps the number of sets, empty`() {
        val s = session()
        val out = Swaps.swap(s, s.ex("Romanian Deadlift").id, ref("Good Morning"), emptyList())
        val gm = out.ex("Good Morning")
        assertEquals(listOf(true, false, false), gm.sets.map { it.warmup })
        assertTrue(gm.sets.all { it.values == SetValues() })
    }

    @Test fun `swapping twice is one swap from the template's exercise, and back is none`() {
        val s = session()
        val id = s.ex("Romanian Deadlift").id
        val b = Swaps.swap(s, id, ref("Kettlebell Swing"), kb)
        val c = Swaps.setKeep(b, id, true).let { Swaps.swap(it, id, ref("Stiff-Legged Deadlift"), kb) }
        assertEquals("Romanian Deadlift", c.ex("Stiff-Legged Deadlift").swappedFrom)
        assertTrue("the keep toggle stays with the slot", c.ex("Stiff-Legged Deadlift").keepSwap)

        val back = Swaps.swap(c, id, ref("Romanian Deadlift"), template.blocks[1].exercises[0].sets)
        assertNull(back.ex("Romanian Deadlift").swappedFrom)
        assertFalse(back.ex("Romanian Deadlift").keepSwap)
        assertEquals(emptyList<Swap>(), Swaps.of(tickAll(back)))
    }

    @Test fun `swapping to the same exercise changes nothing`() {
        val s = session()
        assertSame(s, Swaps.swap(s, s.ex("Squat").id, ref("Squat"), kb))
    }

    @Test fun `the upload lists swapped exercises with a set done, in workout order`() {
        var s = session()
        s = Swaps.swap(s, s.ex("Push-Up").id, ref("Dip"), listOf(TSet(reps = 8)))
        s = Swaps.swap(s, s.ex("Romanian Deadlift").id, ref("Kettlebell Swing"), kb)
        s = Swaps.setKeep(s, s.ex("Kettlebell Swing").id, true)
        assertEquals("nothing done yet: no swap", emptyList<Swap>(), Swaps.of(s))

        val withDone = tickAll(s)
        assertEquals(
            listOf(Swap("Romanian Deadlift", "Kettlebell Swing", keep = true), Swap("Push-Up", "Dip", keep = false)),
            Swaps.of(withDone),
        )
        // Only the dip done: only its swap.
        val dipSet = s.ex("Dip").sets.first().id
        assertEquals(listOf(Swap("Push-Up", "Dip")), Swaps.of(SessionOps.tick(s, dipSet, 1_000)))
    }

    @Test fun `keep is only set on a swapped exercise`() {
        val s = session()
        assertEquals(s, Swaps.setKeep(s, s.ex("Squat").id, true))
    }

    @Test fun `a logged workout gets its swaps back by order`() {
        val logged = SessionFactory.fromTemplate(
            Template(
                name = "W",
                blocks = listOf(
                    TBlock(BlockType.Exercise, exercises = listOf(TExercise("Kettlebell Swing", sets = listOf(TSet(reps = 10))))),
                    TBlock(BlockType.Exercise, exercises = listOf(TExercise("Squat", sets = listOf(TSet(reps = 10))))),
                    TBlock(BlockType.Exercise, exercises = listOf(TExercise("Kettlebell Swing", sets = listOf(TSet(reps = 10))))),
                ),
            ),
            null, "c", 0, 72.0, lookup,
        )
        val out = Swaps.restore(logged, listOf(Swap("Romanian Deadlift", "Kettlebell Swing", true), Swap("Good Morning", "Kettlebell Swing")))
        val swings = out.blocks.flatMap { it.exercises }.filter { it.name == "Kettlebell Swing" }
        assertEquals(listOf("Romanian Deadlift", "Good Morning"), swings.map { it.swappedFrom })
        assertEquals(listOf(true, false), swings.map { it.keepSwap })
        assertNull(out.ex("Squat").swappedFrom)
        assertSame(logged, Swaps.restore(logged, emptyList()))
    }

    @Test fun `a copy saved as new has no swaps`() {
        val s = tickAll(Swaps.swap(session(), session().ex("Romanian Deadlift").id, ref("Kettlebell Swing"), kb))
        val copy = SessionFactory.asNew(s, "new", 0, 3_600_000, 10_000_000)
        assertNull(copy.templateId)
        assertTrue(copy.blocks.flatMap { it.exercises }.all { it.swappedFrom == null && !it.keepSwap })
    }

    private fun tickAll(s: Session): Session = s.sets.fold(s) { acc, set -> SessionOps.tick(acc, set.id, 1_000) }
}

package dev.johboh.workouttracker.ui.workout

import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.SessionMode
import dev.johboh.workouttracker.domain.model.TBlock
import dev.johboh.workouttracker.domain.model.TExercise
import dev.johboh.workouttracker.domain.model.TSet
import dev.johboh.workouttracker.domain.model.Template
import dev.johboh.workouttracker.domain.session.ExerciseLookup
import dev.johboh.workouttracker.domain.session.SessionFactory
import dev.johboh.workouttracker.domain.session.SessionOps
import dev.johboh.workouttracker.domain.session.Swaps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdateQuestionTest {
    private val lookup = ExerciseLookup { ExerciseRef(it, emptyList()) }
    private val template = Template(
        name = "Day A",
        blocks = listOf("Romanian Deadlift", "Squat").map { TBlock(BlockType.Exercise, exercises = listOf(TExercise(it, sets = listOf(TSet(reps = 8))))) },
    )
    private val kb = listOf(TSet(weight = 26.0, reps = 10))

    private fun started(): Session = SessionFactory.fromTemplate(template, "t1", "c", 0, 72.0, lookup)
    private fun tickAll(s: Session) = s.sets.fold(s) { acc, set -> SessionOps.tick(acc, set.id, 1_000) }
    private fun swapped(s: Session = started()) = Swaps.swap(s, s.blocks[0].exercises[0].id, lookup.ref("Kettlebell Swing"), kb)

    @Test fun `done as planned asks nothing, and nor does an exercise left undone`() {
        assertNull(UpdateQuestion.of(tickAll(started()), template))
        val skipped = started().let { SessionOps.tick(it, it.blocks[0].exercises[0].sets[0].id, 1_000) }
        assertNull("Squat skipped: the template keeps it", UpdateQuestion.of(skipped, template))
    }

    @Test fun `a Smart shuffle is asked about, whether its sets were done or not`() {
        val q = UpdateQuestion.of(tickAll(swapped()), template)!!
        assertEquals("Day A", q.templateName)
        assertEquals(listOf("Romanian Deadlift → Kettlebell Swing (Smart shuffle)"), q.changes)
        assertEquals(q.changes, UpdateQuestion.of(swapped(), template)!!.changes)
    }

    @Test fun `every shape change is a line`() {
        val s = tickAll(SessionOps.addExerciseBlock(swapped(), lookup.ref("Plank")))
        val squat = s.blocks[1].exercises[0]
        val more = tickAll(SessionOps.addSet(s, squat.id))
        assertEquals(
            listOf("Romanian Deadlift → Kettlebell Swing (Smart shuffle)", "Squat: 2 sets instead of 1", "Added Plank"),
            UpdateQuestion.of(more, template)!!.changes,
        )
        val removed = SessionOps.removeExercise(tickAll(started()), started().blocks[1].exercises[0].id)
        assertEquals(listOf("Removed Squat"), UpdateQuestion.of(removed, template)!!.changes)
    }

    @Test fun `never for a fixed template, an edit, no template or I feel lucky`() {
        val s = tickAll(SessionOps.addExerciseBlock(swapped(), lookup.ref("Plank")))
        assertNull(UpdateQuestion.of(s, template.copy(fixed = true)))
        assertNull(UpdateQuestion.of(s.copy(mode = SessionMode.Edit(0, 1)), template))
        assertNull(UpdateQuestion.of(s, null))
        assertNull("lucky: started from no template", UpdateQuestion.of(s.copy(templateId = null), template))
    }
}

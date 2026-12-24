package dev.johboh.workouttracker.domain.template

import dev.johboh.workouttracker.domain.Fixtures
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.ExerciseKind
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.session.SessionFactory
import dev.johboh.workouttracker.domain.session.SessionOps
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The template editor is SessionOps on a session without ticks. Whatever the user does, saving
 * must give a template the server accepts: circuit and EMOM exercises keep exactly `rounds` sets.
 */
class EditorOpsTest {
    private val refs = listOf(
        ExerciseRef("Bench Press", ExerciseKind.WeightReps.fields),
        ExerciseRef("Plank", ExerciseKind.BodyweightTime.fields),
        ExerciseRef("Ski-Erg", ExerciseKind.Cardio.fields),
        ExerciseRef("Farmers Walk", ExerciseKind.WeightDistance.fields),
    )

    private fun randomOp(s: Session, r: Random): Session {
        val sets = s.sets.toList()
        val exercises = s.blocks.flatMap { it.exercises }
        val blocks = s.blocks
        fun <T> List<T>.pick() = this[r.nextInt(size)]
        return when (r.nextInt(16)) {
            0 -> SessionOps.addExerciseBlock(s, refs.pick())
            1 -> SessionOps.addRoundBlock(s, if (r.nextBoolean()) BlockType.Circuit else BlockType.Emom, refs.shuffled(r).take(1 + r.nextInt(3)), rounds = 1 + r.nextInt(4))
            2 -> if (blocks.isEmpty()) s else SessionOps.addRound(s, blocks.pick().id)
            3 -> if (blocks.isEmpty()) s else blocks.pick().let { b -> SessionOps.removeRound(s, b.id, r.nextInt(maxOf(1, b.rounds))) }
            4 -> if (exercises.isEmpty()) s else SessionOps.addSet(s, exercises.pick().id)
            5 -> if (exercises.isEmpty()) s else SessionOps.addWarmup(s, exercises.pick().id)
            6 -> if (sets.isEmpty()) s else SessionOps.deleteSet(s, sets.pick().id)?.first ?: s
            7 -> if (sets.isEmpty()) s else SessionOps.setValue(s, sets.pick().id, Field.entries.pick(), r.nextInt(100).toDouble())
            8 -> if (blocks.isEmpty()) s else blocks.pick().let { b -> SessionOps.addExerciseToBlock(s, b.id, refs.pick()) }
            9 -> if (exercises.isEmpty()) s else SessionOps.removeExercise(s, exercises.pick().id)
            10 -> if (exercises.isEmpty()) s else SessionOps.changeExercise(s, exercises.pick().id, refs.pick())
            11 -> if (blocks.isEmpty()) s else SessionOps.moveBlock(s, blocks.pick().id, r.nextInt(blocks.size))
            12 -> if (exercises.isEmpty()) s else SessionOps.moveExercise(s, exercises.pick().id, r.nextInt(3))
            13 -> if (sets.isEmpty()) s else SessionOps.moveSet(s, sets.pick().id, r.nextInt(4))
            14 -> if (blocks.isEmpty()) s else SessionOps.selectRound(s, blocks.pick().id, r.nextInt(4))
            else -> if (blocks.isEmpty()) s else SessionOps.setEmomInterval(s, blocks.pick().id, 30 + r.nextInt(90))
        }
    }

    @Test fun `random edits always save as a valid template`() {
        val starts = listOf(
            SessionFactory.empty("e", "TEST Editor", 0, 0.0),
            SessionFactory.fromTemplate(Fixtures.template("power-emom"), null, "e", 0, 0.0, Fixtures.lookup),
            SessionFactory.fromTemplate(Fixtures.template("hybrid-circuit"), null, "e", 0, 0.0, Fixtures.lookup),
        )
        for (seed in 0 until 300) {
            val r = Random(seed)
            var s = starts[seed % starts.size]
            repeat(40) { s = randomOp(s, r) }
            if (s.blocks.isEmpty()) s = SessionOps.addExerciseBlock(s, refs[0])
            val t = TemplateFactory.fromSession(s, "TEST Editor")
            assertEquals("seed $seed", emptyList<String>(), TemplateValidator.validate(t))
            s.blocks.filter { it.type != BlockType.Exercise }.forEach { b ->
                assertTrue("seed $seed", b.exercises.all { it.sets.size == b.rounds })
                assertTrue("seed $seed", b.selectedRound in 0 until b.rounds)
            }
        }
    }

    @Test fun `a template survives the editor unchanged`() {
        for (name in listOf("power-emom", "hybrid-circuit")) {
            val t = Fixtures.template(name)
            val s = SessionFactory.fromTemplate(t, null, "e", 0, 0.0, Fixtures.lookup)
            assertEquals(t.blocks, TemplateFactory.fromSession(s, t.name, t.note).blocks)
        }
    }
}

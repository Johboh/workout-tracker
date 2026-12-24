package dev.johboh.workouttracker.domain.template

import dev.johboh.workouttracker.domain.format.TimeCodec
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.SBlock
import dev.johboh.workouttracker.domain.model.SExercise
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.TBlock
import dev.johboh.workouttracker.domain.model.TExercise
import dev.johboh.workouttracker.domain.model.TSet
import dev.johboh.workouttracker.domain.model.Template

/**
 * Templates from sessions. The template editor works on a [Session] (same structure, no ticks),
 * so every edit operation is shared with the active workout; saving turns it back into a template.
 * "Save as template" from an app workout uses the same path.
 */
object TemplateFactory {

    fun fromSession(session: Session, name: String = session.name, note: String? = null): Template =
        Template(
            name = name.trim(),
            note = note?.takeIf { it.isNotBlank() },
            blocks = blocks(session.blocks, done = false),
        )

    /** Blocks in the template format; [done]: each set says whether it was done (a finished workout's layout). */
    fun blocks(blocks: List<SBlock>, done: Boolean): List<TBlock> =
        blocks.filter { b -> b.exercises.any { it.sets.isNotEmpty() } }.map { b ->
            TBlock(
                type = b.type,
                rounds = b.rounds.takeIf { b.type != BlockType.Exercise },
                intervalSeconds = b.intervalSec.takeIf { b.type == BlockType.Emom },
                exercises = b.exercises.map { exercise(it, done) },
            )
        }

    private fun exercise(ex: SExercise, done: Boolean): TExercise {
        val fields = ex.fields.toSet()
        return TExercise(
            exercise = ex.name,
            note = ex.note?.takeIf { it.isNotBlank() },
            setup = ex.setup,
            sets = ex.sets.map { s ->
                val v = s.values
                // Only the planned columns of the exercise's kind; bodyweight and cardio results are
                // filled when logging.
                TSet(
                    weight = v.weight.takeIf { Field.Weight in fields },
                    reps = v.reps.takeIf { Field.Reps in fields },
                    extraWeight = v.extraWeight.takeIf { Field.ExtraWeight in fields },
                    distanceKM = v.distanceKM.takeIf { Field.DistanceKM in fields },
                    distanceM = v.distanceM.takeIf { Field.DistanceM in fields },
                    time = v.timeSec?.takeIf { Field.Time in fields }?.let(TimeCodec::format),
                    warmup = s.warmup,
                    max = s.max,
                    fail = s.fail,
                    comment = s.comment?.takeIf { it.isNotBlank() },
                    done = s.done.takeIf { done },
                )
            },
        )
    }
}

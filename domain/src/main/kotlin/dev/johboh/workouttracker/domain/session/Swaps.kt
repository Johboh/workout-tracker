package dev.johboh.workouttracker.domain.session

import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.SExercise
import dev.johboh.workouttracker.domain.model.SSet
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.TSet
import kotlinx.serialization.Serializable

/** An exercise done instead of the template's (PUT /workouts "swaps", GET /workouts "swaps"). */
@Serializable
data class Swap(val from: String, val to: String, val keep: Boolean = false)

/**
 * Swap exercise: an exercise of the workout is replaced by a suggestion. The template is never
 * changed here; the upload says what was swapped and the server applies it.
 */
object Swaps {
    /** The template exercise [e] is done instead of, or null. */
    fun from(e: SExercise): String? = e.swappedFrom?.takeIf { it != e.name }

    /**
     * What the upload sends: each swapped exercise with a set done (the server wants every "to"
     * among the entries), in workout order, so the j-th "to" matches the j-th "from".
     */
    fun of(s: Session): List<Swap> = s.blocks.flatMap { it.exercises }.mapNotNull { e ->
        val from = from(e) ?: return@mapNotNull null
        if (e.sets.none { it.done }) null else Swap(from, e.name, e.keepSwap)
    }

    /**
     * Replaces exercise [exerciseId] by [ref] at the same place, with [planned] as its sets. In a
     * circuit or EMOM every round gets the first working set. Swapping back to the template's
     * exercise is no swap at all. [record] false (the workout editor): a plain replacement, with no
     * "instead of" to report.
     */
    fun swap(s: Session, exerciseId: Long, ref: ExerciseRef, planned: List<TSet>, record: Boolean = true): Session {
        val block = SessionOps.blockOfExercise(s, exerciseId) ?: return s
        val old = block.exercises.first { it.id == exerciseId }
        if (ref.name == old.name) return s
        val ids = IdGen(s.nextId)
        val sets = if (block.type == BlockType.Exercise) {
            if (planned.isEmpty()) old.sets.map { SSet(ids.take(), warmup = it.warmup, added = it.added) }
            else planned.map { SessionFactory.setFromTemplate(it, ids) }
        } else {
            val first = (planned.firstOrNull { !it.warmup } ?: planned.firstOrNull())?.copy(warmup = false)
            // A round added during the workout stays added.
            old.sets.map { (if (first != null) SessionFactory.setFromTemplate(first, ids) else SSet(ids.take())).copy(added = it.added) }
        }
        val from = if (!record) null else (old.swappedFrom ?: old.name).takeIf { it != ref.name }
        val swapped = SExercise(
            id = old.id,
            name = ref.name,
            fields = ref.fields,
            volumeFactor = ref.volumeFactor,
            note = null,
            sets = sets,
            swappedFrom = from,
            keepSwap = from != null && old.keepSwap,
        )
        return s.copy(
            blocks = s.blocks.map { b -> if (b.id != block.id) b else b.copy(exercises = b.exercises.map { if (it.id == exerciseId) swapped else it }) },
            nextId = ids.next,
        )
    }

    /** Every swap kept in the template from now on ("Update workout"), or just this time. */
    fun keepAll(s: Session, keep: Boolean): Session = s.copy(
        blocks = s.blocks.map { b -> b.copy(exercises = b.exercises.map { if (from(it) != null && it.keepSwap != keep) it.copy(keepSwap = keep) else it }) },
    )

    /** "Keep this swap in <workout>". */
    fun setKeep(s: Session, exerciseId: Long, keep: Boolean): Session = s.copy(
        blocks = s.blocks.map { b -> b.copy(exercises = b.exercises.map { if (it.id == exerciseId && from(it) != null) it.copy(keepSwap = keep) else it }) },
    )

    /**
     * A logged workout's swaps back on its exercises (blocks inferred from entries): the j-th
     * exercise named "to" that is not swapped yet gets the j-th swap.
     */
    fun restore(s: Session, swaps: List<Swap>): Session {
        if (swaps.isEmpty()) return s
        val left = swaps.toMutableList()
        return s.copy(
            blocks = s.blocks.map { b ->
                b.copy(
                    exercises = b.exercises.map { e ->
                        val i = left.indexOfFirst { it.to == e.name }
                        if (i < 0 || e.swappedFrom != null) e else left.removeAt(i).let { e.copy(swappedFrom = it.from, keepSwap = it.keep) }
                    },
                )
            },
        )
    }
}

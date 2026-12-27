package dev.johboh.workouttracker.domain.template

import dev.johboh.workouttracker.domain.format.DomainJson
import dev.johboh.workouttracker.domain.session.Swaps
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.SBlock
import dev.johboh.workouttracker.domain.model.SSet
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.TBlock
import dev.johboh.workouttracker.domain.model.TSet
import dev.johboh.workouttracker.domain.model.Template

/**
 * How a finished workout updates the template it was started from. The server applies it; the app
 * only says which template and how, as `template_update` on the PUT.
 */
enum class TemplateUpdate(val api: String) {
    /** The template keeps its shape; each set done takes its values as logged. The default. */
    Values("values"),

    /** The template becomes the workout as laid out at the end. Only after "Update workout". */
    Structure("structure"),

    /** Leave the template alone. */
    None("none");

    companion object {
        fun of(api: String?): TemplateUpdate = entries.firstOrNull { it.api == api } ?: Values
    }
}

/**
 * "Start from last time?" when adding an exercise: the most recent session of that exercise in any
 * workout, offered as planned sets. The one place values cross workouts, and only when the user picks
 * it.
 */
object LastTime {

    /**
     * A logged session's sets as planned sets: their number and order, warm-ups included, with
     * weight, reps, extra weight, distances, time and the flags. The set comment (a note about that
     * session), body weight and cardio results are left out.
     */
    fun planned(session: List<Entry>): List<TSet> = session.map { e ->
        TSet(
            weight = e.weight,
            reps = e.reps,
            extraWeight = e.extraWeight,
            distanceKM = e.distanceKM,
            distanceM = e.distanceM,
            time = e.time,
            warmup = e.warmup,
            max = e.max,
            fail = e.fail,
        )
    }

    /**
     * For a circuit or EMOM: one set per round from the working sets (no warm-ups), repeating the
     * last one when there are fewer sets than rounds. Empty if there are no working sets.
     */
    fun perRound(planned: List<TSet>, rounds: Int): List<TSet> {
        val working = planned.filter { !it.warmup }
        if (working.isEmpty() || rounds < 1) return emptyList()
        return List(rounds) { i -> working.getOrElse(i) { working.last() } }
    }
}

/**
 * A finished workout as it is sent with the upload ("layout", PUT /workouts): every exercise and set
 * in order, each set done or skipped. A set added during the workout and left undone was never part
 * of the plan, so it is dropped; in a circuit or EMOM a round goes only when none of its sets is
 * kept. Exercises and blocks left empty go too.
 */
object FinishLayout {

    fun trim(s: Session): List<SBlock> = s.blocks.mapNotNull { b ->
        fun SSet.kept() = done || !added
        if (b.type == BlockType.Exercise) {
            val exercises = b.exercises.map { e -> e.copy(sets = e.sets.filter { it.kept() }) }.filter { it.sets.isNotEmpty() }
            if (exercises.isEmpty()) null else b.copy(exercises = exercises)
        } else {
            val n = b.exercises.maxOfOrNull { it.sets.size } ?: 0
            val rounds = (0 until n).filter { i -> b.exercises.any { e -> e.sets.getOrNull(i)?.kept() == true } }
            val exercises = b.exercises.filter { e -> e.sets.any { it.kept() } }
                .map { e -> e.copy(sets = rounds.mapNotNull { e.sets.getOrNull(it) }) }
            if (exercises.isEmpty() || rounds.isEmpty()) null else b.copy(rounds = rounds.size, exercises = exercises)
        }
    }

    /** The layout: done sets with their logged values, skipped ones with the values shown. */
    fun of(s: Session): List<TBlock> = TemplateFactory.blocks(trim(s), done = true)

    /** The layout of a stored session (JSON); null if there is none. */
    fun ofStored(structure: String?): List<TBlock>? = structure?.let {
        runCatching { DomainJson.local.decodeFromString(Session.serializer(), it) }.getOrNull()
    }?.let(::of)?.takeIf { it.isNotEmpty() }
}

/**
 * How a finished workout's shape differs from its template's: the lines of "Keep these changes for
 * next time?". Values and what was done do not count: a skipped set or exercise is still there.
 */
sealed interface ShapeChange {
    val text: String

    data class Swapped(val from: String, val to: String) : ShapeChange {
        override val text get() = "$from → $to (Smart shuffle)"
    }

    data class SetCount(val exercise: String, val now: Int, val was: Int) : ShapeChange {
        override val text get() = "$exercise: $now ${if (now == 1) "set" else "sets"} instead of $was"
    }

    data class Rounds(val exercises: List<String>, val now: Int, val was: Int) : ShapeChange {
        override val text get() = "${exercises.joinToString(" + ")}: $now ${if (now == 1) "round" else "rounds"} instead of $was"
    }

    data class Added(val exercise: String) : ShapeChange {
        override val text get() = "Added $exercise"
    }

    data class Removed(val exercise: String) : ShapeChange {
        override val text get() = "Removed $exercise"
    }

    data object Order : ShapeChange {
        override val text get() = "New exercise order"
    }

    companion object {
        /**
         * The changes from [template] to [s] as finished ([FinishLayout.trim]). A swapped exercise
         * stands for the template's at its place; the swap is a line of its own. Exercises are
         * matched by name, the j-th of a name to the j-th.
         */
        fun of(template: Template, s: Session): List<ShapeChange> {
            val blocks = FinishLayout.trim(s)
            val swaps = blocks.flatMap { it.exercises }.mapNotNull { e -> Swaps.from(e)?.let { Swapped(it, e.name) } }

            class Slot(val name: String, val block: Int, val count: Int, val swapped: Boolean)
            val now = blocks.flatMapIndexed { bi, b -> b.exercises.map { Slot(Swaps.from(it) ?: it.name, bi, it.sets.size, Swaps.from(it) != null) } }
            val was = template.blocks.flatMapIndexed { bi, b -> b.exercises.map { Slot(it.exercise, bi, it.sets.size, false) } }
            val left = was.toMutableList()
            val pairs = mutableListOf<Pair<Slot, Slot>>()
            val added = mutableListOf<String>()
            for (n in now) {
                val i = left.indexOfFirst { it.name == n.name }
                if (i < 0) added += n.name else pairs += n to left.removeAt(i)
            }
            val removed = left.map { it.name }

            val counts = mutableListOf<ShapeChange>()
            pairs.groupBy { it.first.block }.forEach { (bi, ps) ->
                val b = blocks[bi]
                if (b.type == BlockType.Exercise) {
                    // A swapped exercise has the suggestion's sets: the swap says it.
                    ps.filter { (n, w) -> !n.swapped && n.count != w.count }.forEach { (n, w) -> counts += SetCount(n.name, n.count, w.count) }
                } else {
                    val w = template.blocks[ps.first().second.block]
                    val wasRounds = w.rounds ?: ps.first().second.count
                    if (b.rounds != wasRounds) counts += Rounds(b.exercises.map { it.name }, b.rounds, wasRounds)
                }
            }

            // The exercises in both, in another order or grouped into other blocks.
            val position = was.withIndex().associate { (i, slot) -> slot to i }
            val reordered = pairs.zipWithNext().any { (a, b) ->
                position.getValue(a.second) > position.getValue(b.second) ||
                    (a.first.block == b.first.block) != (a.second.block == b.second.block)
            }

            return (swaps + counts + added.map(::Added) + removed.map(::Removed) + listOfNotNull(Order.takeIf { reordered })).distinct()
        }
    }
}

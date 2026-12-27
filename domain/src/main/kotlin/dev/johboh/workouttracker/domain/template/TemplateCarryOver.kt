package dev.johboh.workouttracker.domain.template

import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.TBlock
import dev.johboh.workouttracker.domain.model.TExercise
import dev.johboh.workouttracker.domain.model.TSet
import dev.johboh.workouttracker.domain.model.Template
import dev.johboh.workouttracker.domain.session.Swap

/**
 * What a finished workout does to the saved workout it was started from, for the app without a server: the
 * port of the server's `_carry_over()` (appsync.py). With a server, that does it.
 */
object TemplateCarryOver {

    /**
     * The template's blocks after a workout with [layout] ([FinishLayout], or the logged sets as blocks); null
     * when they stay as they are.
     */
    fun apply(template: Template, layout: List<TBlock>, update: TemplateUpdate, swaps: List<Swap> = emptyList()): List<TBlock>? {
        if (update == TemplateUpdate.None) return null
        val s = swapped(template.blocks, layout, swaps)
        val blocks = when {
            update == TemplateUpdate.Structure -> structure(s.template, s.workout)
            template.fixed -> if (s.kept.isEmpty()) return null else keptOnly(s.template, s.workout, s.kept)
            else -> values(s.template, s.workout)
        }
        return blocks.takeIf { it != template.blocks && TemplateValidator.validate(template.copy(blocks = it)).isEmpty() }
    }

    /** A set of the workout: logged sets are done; a layout's sets say so. */
    private val TSet.wasDone get() = done != false
    private fun TSet.plain() = copy(done = null)

    /** The sets that were done; when none was, all of them. */
    private fun List<TSet>.doneOrAll() = filter { it.wasDone }.ifEmpty { this }.map { it.plain() }

    private fun List<TSet>.resized(n: Int): List<TSet> = take(n) + List((n - size).coerceAtLeast(0)) { lastOrNull() ?: TSet() }

    private fun TExercise.withSetupOf(e: TExercise) = if (e.setup != null && e.sets.any { it.wasDone }) copy(setup = e.setup) else this

    /** Set i takes the values of set i of the workout if that was done, lower as well as higher; the count stays. */
    private fun TExercise.withDone(e: TExercise) =
        copy(sets = sets.mapIndexed { i, t -> e.sets.getOrNull(i)?.takeIf { it.wasDone }?.plain() ?: t }).withSetupOf(e)

    /**
     * The template with the values that were done; its shape never changes. The k-th occurrence of an exercise (or
     * of a circuit or EMOM) in it matches the k-th in the workout.
     */
    private fun values(template: List<TBlock>, workout: List<TBlock>): List<TBlock> {
        val exercises = workout.filter { it.type == BlockType.Exercise }.groupBy { it.exercises.first().exercise }
        val specials = workout.filter { it.type != BlockType.Exercise }.groupBy { it.type }
        val seenExercises = HashMap<String, Int>()
        val seenSpecials = HashMap<BlockType, Int>()
        return template.map { b ->
            if (b.type == BlockType.Exercise) {
                val e = b.exercises.first()
                val k = seenExercises.merge(e.exercise, 1, Int::plus)!! - 1
                val done = exercises[e.exercise]?.getOrNull(k)?.exercises?.first() ?: return@map b
                b.copy(exercises = listOf(e.withDone(done)))
            } else {
                val k = seenSpecials.merge(b.type, 1, Int::plus)!! - 1
                val byName = specials[b.type]?.getOrNull(k)?.exercises?.associateBy { it.exercise } ?: return@map b
                b.copy(exercises = b.exercises.map { e -> byName[e.exercise]?.let { e.withDone(it) } ?: e })
            }
        }
    }

    /** The workout becomes the template; its notes and EMOM intervals stay where they still fit. */
    private fun structure(template: List<TBlock>, workout: List<TBlock>): List<TBlock> {
        val notes = template.flatMap { it.exercises }.filter { !it.note.isNullOrEmpty() }.associate { it.exercise to it.note }
        val intervals = ArrayDeque(template.filter { it.type == BlockType.Emom }.map { it.intervalSeconds })
        return workout.map { b ->
            b.copy(
                exercises = b.exercises.map { e -> e.copy(sets = e.sets.map { it.plain() }, note = notes[e.exercise] ?: e.note) },
                intervalSeconds = if (b.type == BlockType.Emom && intervals.isNotEmpty()) intervals.removeFirst() else b.intervalSeconds,
            )
        }
    }

    private class Swapped(val template: List<TBlock>, val workout: List<TBlock>, val kept: List<Swap>)

    /** Where [name] is in the blocks: block and exercise. */
    private fun List<TBlock>.places(name: String): List<Pair<Int, Int>> =
        flatMapIndexed { b, block -> block.exercises.indices.filter { block.exercises[it].exercise == name }.map { b to it } }

    private fun List<TBlock>.at(p: Pair<Int, Int>) = this[p.first].exercises[p.second]
    private fun List<TBlock>.with(p: Pair<Int, Int>, e: TExercise) = mapIndexed { b, block ->
        if (b != p.first) block else block.copy(exercises = block.exercises.mapIndexed { i, old -> if (i == p.second) e else old })
    }

    /**
     * The exercises swapped during the workout. One for this time only: the template's exercise is put back in the
     * workout with the template's sets, so nothing changes there. One to keep takes its place in the template.
     */
    private fun swapped(template: List<TBlock>, workout: List<TBlock>, swaps: List<Swap>): Swapped {
        var t = template
        var w = workout
        val kept = mutableListOf<Swap>()
        for (s in swaps) {
            val inTemplate = t.places(s.from)
            val inWorkout = w.places(s.to)
            if (inTemplate.isEmpty() || inWorkout.isEmpty() || t.places(s.to).isNotEmpty()) continue
            for ((tp, wp) in inTemplate.zip(inWorkout)) {
                val te = t.at(tp)
                val we = w.at(wp)
                if (s.keep) {
                    // The note and the setup were about the old exercise.
                    t = t.with(tp, TExercise(s.to, setup = we.setup, sets = we.sets.doneOrAll().resized(t[tp.first].rounds ?: te.sets.size)))
                } else {
                    w = w.with(wp, TExercise(s.from, note = te.note ?: we.note, setup = te.setup, sets = te.sets.resized(w[wp.first].rounds ?: te.sets.size)))
                }
            }
            if (s.keep) kept += s
        }
        return Swapped(t, w, kept)
    }

    /** A fixed template: only the exercises swapped in for good change. */
    private fun keptOnly(template: List<TBlock>, workout: List<TBlock>, kept: List<Swap>): List<TBlock> {
        var t = template
        for (s in kept) {
            for ((tp, wp) in t.places(s.to).zip(workout.places(s.to))) {
                val e = workout.at(wp)
                val done = e.sets.doneOrAll()
                t = t.with(tp, t.at(tp).copy(sets = done.resized(t[tp.first].rounds ?: done.size)).withSetupOf(e))
            }
        }
        return t
    }
}

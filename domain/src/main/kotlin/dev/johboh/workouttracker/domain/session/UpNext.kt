package dev.johboh.workouttracker.domain.session

import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.RestTimer
import dev.johboh.workouttracker.domain.model.SBlock
import dev.johboh.workouttracker.domain.model.SExercise
import dev.johboh.workouttracker.domain.model.SSet
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.SessionMode
import dev.johboh.workouttracker.domain.time.EmomMath
import dev.johboh.workouttracker.domain.time.HoldMath

/**
 * What the workout notification and the widget show: the set to do next, and the time left until
 * it (the rest timer, or the EMOM interval).
 */
object UpNext {

    /** "Romanian Deadlift 3/3"; a warm-up is "Romanian Deadlift warm-up 1/2". */
    data class Next(val exercise: String, val number: Int, val total: Int, val warmup: Boolean = false) {
        val text: String get() = "$exercise ${if (warmup) "warm-up " else ""}$number/$total"
    }

    /** A set where it is done; [round] is null in an exercise block, which is trained as a whole. */
    private data class Slot(val block: SBlock, val exercise: SExercise, val set: SSet, val round: Int?)

    /**
     * The set to do next at [now]. A running EMOM's current interval comes first. Otherwise the
     * first set not done, counted on from the set ticked last (wrapping round to the start), so a
     * skipped exercise does not hold up the rest. Sets are in the order they are done: exercise
     * blocks exercise by exercise, circuits and EMOMs round by round. Null when every set is done.
     */
    fun of(s: Session, now: Long): Next? {
        running(s, now)?.let { return it }
        // A set being held is the one being done.
        s.hold?.let { h -> slots(s).firstOrNull { it.set.id == h.setId }?.let { return describe(it) } }
        return firstPending(slots(s), now)?.let(::describe)
    }

    /**
     * What is being trained: an exercise with all its sets, or one [round] (0-based) of a circuit
     * or EMOM. [setId] is the set to do next in it.
     */
    data class Focus(val block: SBlock, val round: Int?, val setId: Long)

    /**
     * What is being trained at [now], for the widget: as [of], but the exercise (or round) of the
     * set ticked last stays until all its sets are done, also when they are ticked out of order.
     * Null when every set is done, and when a past workout is being edited.
     */
    fun focus(s: Session, now: Long): Focus? {
        if (s.mode != SessionMode.Live) return null
        for (b in s.blocks) {
            val p = runningPosition(b, now) ?: continue
            val set = b.exercises.getOrNull(p.exerciseIndex)?.sets?.getOrNull(p.round) ?: continue
            return Focus(b, p.round, set.id)
        }
        val slots = slots(s)
        val held = s.hold?.let { h -> slots.firstOrNull { it.set.id == h.setId } }
        val last = lastDone(slots)?.let(slots::get)
        val slot = held
            ?: last?.let { l -> firstPending(slots.filter { it.block.id == l.block.id && it.round == l.round }, now) }
            ?: firstPending(slots, now)
            ?: return null
        return Focus(slot.block, slot.round, slot.set.id)
    }

    /** The place in [slots] of the set ticked last. */
    private fun lastDone(slots: List<Slot>): Int? =
        slots.withIndex().filter { it.value.set.done }.maxByOrNull { it.value.set.checkedAt!! }?.index

    /** The first of [slots] not done, counted on from the one ticked last and wrapping round. */
    private fun firstPending(slots: List<Slot>, now: Long): Slot? {
        val from = (lastDone(slots) ?: -1) + 1
        return (slots.drop(from) + slots.take(from)).firstOrNull { !it.set.done && !over(it.block, now) }
    }

    /**
     * When the timer counts down to, if one is running at [now]: the earliest of the rest end, an
     * EMOM interval's end and the end of a held set's phase (get-ready, side, switch).
     */
    fun timerEndsAt(s: Session, now: Long): Long? {
        if (s.mode != SessionMode.Live) return null
        val rest = (s.rest as? RestTimer.Running)?.endsAt?.takeIf { it > now }
        val emom = s.blocks.mapNotNull { b -> runningPosition(b, now)?.let { now + if (it.getReadyMs > 0) it.getReadyMs else it.remainingMs } }.minOrNull()
        val hold = s.hold?.let { h -> HoldMath.position(h, now)?.remainingMs?.let { now + it } }
        return listOfNotNull(rest, emom, hold).minOrNull()
    }

    private fun running(s: Session, now: Long): Next? {
        if (s.mode != SessionMode.Live) return null
        for (b in s.blocks) {
            val p = runningPosition(b, now) ?: continue
            val e = b.exercises.getOrNull(p.exerciseIndex) ?: continue
            return Next(e.name, p.round + 1, b.rounds)
        }
        return null
    }

    private fun runningPosition(b: SBlock, now: Long): EmomMath.Position? {
        if (b.type != BlockType.Emom) return null
        val p = EmomMath.position(b, now) ?: return null
        return p.takeIf { !it.finished && !it.paused }
    }

    /** An EMOM that has run to its end or was stopped: its sets left undone are not next. */
    private fun over(b: SBlock, now: Long): Boolean =
        b.type == BlockType.Emom && EmomMath.position(b, now)?.finished == true

    private fun slots(s: Session): List<Slot> = s.blocks.flatMap { b ->
        when (b.type) {
            BlockType.Exercise -> b.exercises.flatMap { e -> e.sets.map { Slot(b, e, it, null) } }
            BlockType.Circuit, BlockType.Emom -> {
                val rounds = b.exercises.maxOfOrNull { it.sets.size } ?: 0
                (0 until rounds).flatMap { r -> b.exercises.mapNotNull { e -> e.sets.getOrNull(r)?.let { Slot(b, e, it, r) } } }
            }
        }
    }

    private fun describe(slot: Slot): Next {
        val e = slot.exercise
        return when (slot.block.type) {
            BlockType.Exercise -> {
                val group = e.sets.filter { it.warmup == slot.set.warmup }
                Next(e.name, group.indexOfFirst { it.id == slot.set.id } + 1, group.size, slot.set.warmup)
            }
            BlockType.Circuit, BlockType.Emom -> Next(e.name, e.sets.indexOfFirst { it.id == slot.set.id } + 1, e.sets.size)
        }
    }
}

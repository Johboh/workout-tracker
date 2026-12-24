package dev.johboh.workouttracker.domain.session

import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.EmomRun
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.HoldTimer
import dev.johboh.workouttracker.domain.model.RestTimer
import dev.johboh.workouttracker.domain.model.SBlock
import dev.johboh.workouttracker.domain.model.SExercise
import dev.johboh.workouttracker.domain.model.SSet
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.SessionMode
import dev.johboh.workouttracker.domain.model.SetValues
import dev.johboh.workouttracker.domain.model.TSet
import dev.johboh.workouttracker.domain.time.EmomMath
import dev.johboh.workouttracker.domain.time.HoldMath

/**
 * Every edit to a session, as pure functions: (session, …) → session. The repository applies them
 * under a lock and writes the result before the screen shows it. An operation that does not apply
 * returns the session unchanged (the same instance), so callers can skip the write.
 */
object SessionOps {

    data class TickOptions(
        /** Rest timer length after a set in a normal block; null = no rest timer. */
        val restMs: Long? = null,
        /** Move a circuit to the next round when the shown round is complete. */
        val autoAdvance: Boolean = true,
    )

    data class SetLocation(val block: SBlock, val exercise: SExercise, val index: Int)

    // ---------------------------------------------------------------- lookups

    fun locate(s: Session, setId: Long): SetLocation? {
        for (b in s.blocks) for (e in b.exercises) {
            val i = e.sets.indexOfFirst { it.id == setId }
            if (i >= 0) return SetLocation(b, e, i)
        }
        return null
    }

    fun blockOfExercise(s: Session, exerciseId: Long): SBlock? =
        s.blocks.firstOrNull { b -> b.exercises.any { it.id == exerciseId } }

    /** An EMOM is going (running or paused): there is no rest timer then, the EMOM is the clock. */
    fun emomOn(s: Session, now: Long): Boolean = s.blocks.any { EmomMath.isOn(it, now) }

    /** Sets not done yet: the Finish dialog asks about these. */
    fun pendingCount(s: Session): Int = s.sets.count { !it.done }

    // ---------------------------------------------------------------- the workout

    fun rename(s: Session, name: String) = if (name == s.name) s else s.copy(name = name)

    fun setComment(s: Session, comment: String?) =
        comment?.takeIf { it.isNotBlank() }.let { c -> if (c == s.comment) s else s.copy(comment = c) }

    fun setStartedAt(s: Session, startedAt: Long) = if (startedAt == s.startedAt) s else s.copy(startedAt = startedAt)

    // ---------------------------------------------------------------- set values and flags

    fun setValue(s: Session, setId: Long, field: Field, value: Double?): Session {
        val out = s.mapSet(setId) { it.copy(values = it.values.with(field, value)) }
        // Clearing the only rpm to type another must not take its cell away.
        val ex = locate(s, setId)?.exercise ?: return out
        return if (!ex.showAllFields && field in ex.rareFields && field !in ex.hiddenFields) showAllFields(out, ex.id) else out
    }

    /** Shows the exercise's empty rpm, /500m, kcal and bpm cells ([SExercise.hiddenFields]). */
    fun showAllFields(s: Session, exerciseId: Long): Session = s.mapExercise(exerciseId) { it.copy(showAllFields = true) }

    /** [s] with only the planned values of its sets ([SetValues.planned]). */
    fun withoutResults(s: Session): Session = s.copy(
        blocks = s.blocks.map { b ->
            b.copy(exercises = b.exercises.map { e -> e.copy(sets = e.sets.map { it.copy(values = it.values.planned()) }) })
        },
    )

    /** Sets [fields] of a set to their values in [values], leaving its other fields as they are. */
    fun setFields(s: Session, setId: Long, fields: List<Field>, values: SetValues): Session =
        s.mapSet(setId) { set -> set.copy(values = fields.fold(set.values) { v, f -> v.with(f, values[f]) }) }

    fun setWarmup(s: Session, setId: Long, warmup: Boolean) = s.mapSet(setId) { it.copy(warmup = warmup) }

    fun setMax(s: Session, setId: Long, max: Boolean) = s.mapSet(setId) { it.copy(max = max) }

    fun setFail(s: Session, setId: Long, fail: Boolean) = s.mapSet(setId) { it.copy(fail = fail) }

    fun setSetComment(s: Session, setId: Long, comment: String?) =
        s.mapSet(setId) { it.copy(comment = comment?.takeIf { c -> c.isNotBlank() }) }

    fun setExerciseNote(s: Session, exerciseId: Long, note: String?) =
        s.mapExercise(exerciseId) { it.copy(note = note?.takeIf { n -> n.isNotBlank() }) }

    /** Sets one [Setup] value of an exercise ([key], e.g. "incline"), or clears it with null. */
    fun setSetup(s: Session, exerciseId: Long, key: String, value: Int?) =
        s.mapExercise(exerciseId) { it.copy(setup = dev.johboh.workouttracker.domain.model.Setup.with(it.setup, key, value)) }

    // ---------------------------------------------------------------- ticking

    /**
     * Ticks a set: `checked` = now, or the workout's end when editing a past workout. Starts the rest
     * timer, except after the workout's last set and while an EMOM is going.
     */
    fun tick(s: Session, setId: Long, now: Long, options: TickOptions = TickOptions()): Session {
        val loc = locate(s, setId) ?: return s
        if (loc.exercise.sets[loc.index].done) return s
        val at = (s.mode as? SessionMode.Edit)?.originalEnd ?: now
        var out = s.mapSet(setId) { it.copy(checkedAt = at, autoTickSuppressed = false) }
        val live = s.mode == SessionMode.Live
        // The last set of the workout: nothing left to rest for, so no timer, and one still
        // running from an earlier set goes too.
        if (live && pendingCount(out) == 0) out = out.copy(rest = null)
        when (loc.block.type) {
            BlockType.Exercise -> if (live && options.restMs != null && pendingCount(out) > 0 && !emomOn(out, now)) {
                out = out.copy(rest = RestTimer.Running(now + options.restMs, options.restMs))
            }
            BlockType.Circuit -> if (options.autoAdvance) {
                val block = out.blocks.first { it.id == loc.block.id }
                val round = loc.index
                val complete = block.exercises.all { it.sets.getOrNull(round)?.done == true }
                if (complete && round == block.selectedRound && round < block.rounds - 1) {
                    out = out.mapBlock(block.id) { it.copy(selectedRound = round + 1) }
                }
            }
            BlockType.Emom -> Unit // the EMOM timer drives the view
        }
        return out
    }

    /** Unticks a set. An unticked EMOM set is not ticked again by the timer. */
    fun untick(s: Session, setId: Long): Session {
        val loc = locate(s, setId) ?: return s
        if (!loc.exercise.sets[loc.index].done) return s
        val emom = loc.block.type == BlockType.Emom
        return s.mapSet(setId) { it.copy(checkedAt = null, autoTickSuppressed = it.autoTickSuppressed || emom) }
    }

    /** "Mark all as done" at finish: ticks every set not done at [at] (the end when editing). */
    fun markAllDone(s: Session, at: Long): Session {
        if (pendingCount(s) == 0) return s
        val time = (s.mode as? SessionMode.Edit)?.originalEnd ?: at
        return s.copy(blocks = s.blocks.map { b ->
            b.copy(exercises = b.exercises.map { e ->
                e.copy(sets = e.sets.map { if (it.done) it else it.copy(checkedAt = time) })
            })
        })
    }

    // ---------------------------------------------------------------- sets (exercise blocks)

    /** "+ Set": a copy of the last set's planned values and max/fail flags, not done. */
    fun addSet(s: Session, exerciseId: Long): Session {
        val block = blockOfExercise(s, exerciseId) ?: return s
        if (block.type != BlockType.Exercise) return s
        val ex = block.exercises.first { it.id == exerciseId }
        val last = ex.sets.lastOrNull()
        val set = SSet(id = s.nextId, values = last?.values?.planned() ?: SetValues(), max = last?.max ?: false, fail = last?.fail ?: false, added = true)
        return s.mapExercise(exerciseId) { it.copy(sets = it.sets + set) }.copy(nextId = s.nextId + 1)
    }

    /** "+ Warm-up": a warm-up set after the existing warm-ups, with the first working set's values. */
    fun addWarmup(s: Session, exerciseId: Long): Session {
        val block = blockOfExercise(s, exerciseId) ?: return s
        if (block.type != BlockType.Exercise) return s
        val ex = block.exercises.first { it.id == exerciseId }
        val at = ex.sets.indexOfFirst { !it.warmup }.let { if (it < 0) ex.sets.size else it }
        val values = ex.sets.getOrNull(at)?.values?.planned() ?: SetValues()
        val set = SSet(id = s.nextId, values = values, warmup = true, added = true)
        return s.mapExercise(exerciseId) { it.copy(sets = it.sets.toMutableList().apply { add(at, set) }) }
            .copy(nextId = s.nextId + 1)
    }

    /**
     * "Add warm-up sets": [Warmups.plan] for the first working set's weight, before it (after any
     * warm-ups already there), not done. Unchanged when the plan is empty.
     */
    fun addWarmups(s: Session, exerciseId: Long, barKg: Double?): Session {
        val block = blockOfExercise(s, exerciseId) ?: return s
        if (block.type != BlockType.Exercise) return s
        val ex = block.exercises.first { it.id == exerciseId }
        val at = ex.sets.indexOfFirst { !it.warmup }.takeIf { it >= 0 } ?: return s
        val plan = Warmups.plan(ex.sets[at].values.weight ?: return s, barKg)
        if (plan.isEmpty()) return s
        val added = plan.mapIndexed { i, w -> SSet(id = s.nextId + i, values = SetValues(weight = w.weightKg, reps = w.reps), warmup = true, added = true) }
        return s.mapExercise(exerciseId) { it.copy(sets = it.sets.toMutableList().apply { addAll(at, added) }) }
            .copy(nextId = s.nextId + added.size)
    }

    /** What [deleteSet] removed, so it can be undone. */
    data class DeletedSet(
        val exerciseId: Long,
        val index: Int,
        val set: SSet,
        /** Set when the set was the block's last one, so the block went too. */
        val removedBlock: SBlock?,
        val blockIndex: Int,
    )

    /** Deletes a set of a normal block (no confirmation; undo with [restoreSet]). Circuit sets go by round. */
    fun deleteSet(s: Session, setId: Long): Pair<Session, DeletedSet>? {
        val loc = locate(s, setId) ?: return null
        if (loc.block.type != BlockType.Exercise) return null
        val set = loc.exercise.sets[loc.index]
        val blockIndex = s.blocks.indexOfFirst { it.id == loc.block.id }
        if (loc.exercise.sets.size == 1) {
            val out = s.copy(blocks = s.blocks.filterNot { it.id == loc.block.id })
            return out to DeletedSet(loc.exercise.id, 0, set, loc.block, blockIndex)
        }
        val out = s.mapExercise(loc.exercise.id) { e -> e.copy(sets = e.sets.filterNot { it.id == setId }) }
        return out to DeletedSet(loc.exercise.id, loc.index, set, null, blockIndex)
    }

    fun restoreSet(s: Session, d: DeletedSet): Session {
        if (locate(s, d.set.id) != null) return s
        if (d.removedBlock != null) {
            val blocks = s.blocks.toMutableList()
            blocks.add(d.blockIndex.coerceIn(0, blocks.size), d.removedBlock)
            return s.copy(blocks = blocks)
        }
        if (blockOfExercise(s, d.exerciseId) == null) return s
        return s.mapExercise(d.exerciseId) { e ->
            e.copy(sets = e.sets.toMutableList().apply { add(d.index.coerceIn(0, size), d.set) })
        }
    }

    fun moveSet(s: Session, setId: Long, toIndex: Int): Session {
        val loc = locate(s, setId) ?: return s
        if (loc.block.type != BlockType.Exercise) return s
        return s.mapExercise(loc.exercise.id) { e -> e.copy(sets = e.sets.moved(loc.index, toIndex)) }
    }

    // ---------------------------------------------------------------- rounds (circuit, emom)

    /**
     * Circuit or EMOM: the sets of [ex] that copying set [index] to its other rounds would change
     * (planned values only: weight, reps, distance, time). [after]: only the rounds after it.
     * [skipDone]: done sets keep their values (a workout being trained).
     */
    fun copyTargets(ex: SExercise, index: Int, after: Boolean, skipDone: Boolean): List<SSet> {
        val from = ex.sets.getOrNull(index) ?: return emptyList()
        val fields = EmomPlans.fields(ex.fields)
        return ex.sets.filterIndexed { i, set ->
            i != index && (!after || i > index) && !(skipDone && set.done) && fields.any { set.values[it] != from.values[it] }
        }
    }

    /** Copies a circuit or EMOM set's planned values to its exercise's other rounds ([copyTargets]). */
    fun copyToRounds(s: Session, setId: Long, after: Boolean): Session {
        val loc = locate(s, setId) ?: return s
        if (loc.block.type == BlockType.Exercise) return s
        val from = loc.exercise.sets[loc.index].values
        val fields = EmomPlans.fields(loc.exercise.fields)
        return copyTargets(loc.exercise, loc.index, after, skipDone = s.mode == SessionMode.Live)
            .fold(s) { acc, set -> setFields(acc, set.id, fields, from) }
    }

    /** "+" round: every exercise gets a copy of its last set; the new round is shown. */
    fun addRound(s: Session, blockId: Long): Session {
        val block = s.blocks.firstOrNull { it.id == blockId } ?: return s
        if (block.type == BlockType.Exercise) return s
        val ids = IdGen(s.nextId)
        val out = s.mapBlock(blockId) { b ->
            b.copy(
                rounds = b.rounds + 1,
                selectedRound = b.rounds,
                selectedInterval = b.rounds * b.exercises.size,
                exercises = b.exercises.map { e ->
                    val last = e.sets.lastOrNull()
                    e.copy(sets = e.sets + SSet(ids.take(), last?.values?.planned() ?: SetValues(), max = last?.max ?: false, fail = last?.fail ?: false, added = true))
                },
            )
        }
        return out.copy(nextId = ids.next)
    }

    /** Removes round [round] from every exercise; removing the only round removes the block. */
    fun removeRound(s: Session, blockId: Long, round: Int): Session {
        val block = s.blocks.firstOrNull { it.id == blockId } ?: return s
        if (block.type == BlockType.Exercise || round !in 0 until block.rounds) return s
        if (block.rounds == 1) return deleteBlock(s, blockId)
        return s.mapBlock(blockId) { b ->
            val selected = when {
                b.selectedRound > round -> b.selectedRound - 1
                else -> b.selectedRound.coerceAtMost(b.rounds - 2)
            }
            b.copy(
                rounds = b.rounds - 1,
                selectedRound = selected,
                selectedInterval = selected * b.exercises.size,
                exercises = b.exercises.map { e -> e.copy(sets = e.sets.filterIndexed { i, _ -> i != round }) },
            )
        }
    }

    fun selectRound(s: Session, blockId: Long, round: Int): Session {
        val block = s.blocks.firstOrNull { it.id == blockId } ?: return s
        if (round !in 0 until block.rounds || round == block.selectedRound) return s
        return s.mapBlock(blockId) { it.copy(selectedRound = round, selectedInterval = round * it.exercises.size) }
    }

    /** EMOM: shows interval [k] (exercise k mod n of round k / n). */
    fun selectInterval(s: Session, blockId: Long, k: Int): Session {
        val block = s.blocks.firstOrNull { it.id == blockId } ?: return s
        if (block.type != BlockType.Emom || k !in 0 until EmomMath.intervalCount(block) || k == block.selectedInterval) return s
        return s.mapBlock(blockId) { it.copy(selectedInterval = k, selectedRound = EmomMath.slot(it, k).second) }
    }

    // ---------------------------------------------------------------- exercises and blocks

    /** Adds an exercise block at the end, with [sets] (default: one empty set). */
    fun addExerciseBlock(s: Session, ref: ExerciseRef, sets: List<SetValues> = listOf(SetValues())): Session {
        val ids = IdGen(s.nextId)
        val block = SBlock(
            id = ids.take(),
            type = BlockType.Exercise,
            exercises = listOf(newExercise(ids, ref, sets.ifEmpty { listOf(SetValues()) })),
        )
        return s.copy(blocks = s.blocks + block, nextId = ids.next)
    }

    /**
     * Adds an exercise block whose sets are [planned] ("Start from last time"): their number and
     * order, warm-ups, values and flags.
     */
    fun addPlannedExercise(s: Session, ref: ExerciseRef, planned: List<TSet>): Session {
        if (planned.isEmpty()) return addExerciseBlock(s, ref)
        val ids = IdGen(s.nextId)
        val ex = newExercise(ids, ref, emptyList()).copy(sets = planned.map { SessionFactory.setFromTemplate(it, ids).copy(added = true) })
        val block = SBlock(id = ids.take(), type = BlockType.Exercise, exercises = listOf(ex))
        return s.copy(blocks = s.blocks + block, nextId = ids.next)
    }

    /** Adds a circuit or EMOM of [refs] (picked together) at the end. */
    fun addRoundBlock(
        s: Session,
        type: BlockType,
        refs: List<ExerciseRef>,
        rounds: Int = 1,
        intervalSec: Int = 60,
        /** Per exercise, one planned set per round (LastTime.perRound); wins over [prefill]. */
        planned: Map<String, List<TSet>> = emptyMap(),
        prefill: (ExerciseRef) -> SetValues = { SetValues() },
    ): Session {
        require(type != BlockType.Exercise) { "use addExerciseBlock" }
        if (refs.isEmpty()) return s
        val n = rounds.coerceAtLeast(1)
        val ids = IdGen(s.nextId)
        val block = SBlock(
            id = ids.take(),
            type = type,
            rounds = n,
            intervalSec = if (type == BlockType.Emom) intervalSec.coerceAtLeast(1) else null,
            exercises = refs.map { ref ->
                val p = planned[ref.name]?.takeIf { it.size == n }
                if (p == null) newExercise(ids, ref, List(n) { prefill(ref) })
                else newExercise(ids, ref, emptyList()).copy(sets = p.map { SessionFactory.setFromTemplate(it, ids).copy(added = true) })
            },
        )
        return s.copy(blocks = s.blocks + block, nextId = ids.next)
    }

    /** Adds an exercise to a circuit or EMOM, with one set per round. */
    fun addExerciseToBlock(
        s: Session,
        blockId: Long,
        ref: ExerciseRef,
        values: SetValues = SetValues(),
        /** One planned set per round (LastTime.perRound); wins over [values]. */
        planned: List<TSet>? = null,
    ): Session {
        val block = s.blocks.firstOrNull { it.id == blockId } ?: return s
        if (block.type == BlockType.Exercise) return s
        val ids = IdGen(s.nextId)
        val p = planned?.takeIf { it.size == block.rounds }
        val ex = if (p == null) newExercise(ids, ref, List(block.rounds) { values })
        else newExercise(ids, ref, emptyList()).copy(sets = p.map { SessionFactory.setFromTemplate(it, ids).copy(added = true) })
        return s.mapBlock(blockId) { it.copy(exercises = it.exercises + ex) }.copy(nextId = ids.next)
    }

    /** Removes an exercise; a block left empty goes too. */
    fun removeExercise(s: Session, exerciseId: Long): Session {
        val block = blockOfExercise(s, exerciseId) ?: return s
        if (block.exercises.size == 1) return deleteBlock(s, block.id)
        return s.mapBlock(block.id) { b -> b.copy(exercises = b.exercises.filterNot { it.id == exerciseId }) }
    }

    fun deleteBlock(s: Session, blockId: Long): Session =
        if (s.blocks.none { it.id == blockId }) s else s.copy(blocks = s.blocks.filterNot { it.id == blockId })

    /**
     * Changes the exercise and keeps its sets; values in columns the new one lacks are just not
     * written. The setup (bench notch) was the old exercise's, so it goes.
     */
    fun changeExercise(s: Session, exerciseId: Long, ref: ExerciseRef): Session =
        s.mapExercise(exerciseId) {
            it.copy(name = ref.name, fields = ref.fields, volumeFactor = ref.volumeFactor, setup = it.setup.takeIf { _ -> it.name == ref.name })
        }

    fun moveBlock(s: Session, blockId: Long, toIndex: Int): Session {
        val from = s.blocks.indexOfFirst { it.id == blockId }
        if (from < 0) return s
        return s.copy(blocks = s.blocks.moved(from, toIndex))
    }

    fun moveExercise(s: Session, exerciseId: Long, toIndex: Int): Session {
        val block = blockOfExercise(s, exerciseId) ?: return s
        val from = block.exercises.indexOfFirst { it.id == exerciseId }
        return s.mapBlock(block.id) { it.copy(exercises = it.exercises.moved(from, toIndex)) }
    }

    // ---------------------------------------------------------------- EMOM

    fun setEmomInterval(s: Session, blockId: Long, seconds: Int): Session {
        val block = s.blocks.firstOrNull { it.id == blockId } ?: return s
        if (block.type != BlockType.Emom || block.emom != null || seconds < 1 || seconds == block.intervalSec) return s
        return s.mapBlock(blockId) { it.copy(intervalSec = seconds) }
    }

    /** Starts an EMOM; its first interval begins after [getReadyMs] (a countdown to get ready). */
    fun startEmom(s: Session, blockId: Long, now: Long, getReadyMs: Long = 0): Session {
        val block = s.blocks.firstOrNull { it.id == blockId } ?: return s
        if (block.type != BlockType.Emom || block.emom != null || s.mode != SessionMode.Live) return s
        // The EMOM is the clock now: a rest timer, running or long over, would only be noise.
        return s.copy(rest = null).mapBlock(blockId) { it.copy(emom = EmomRun(startedAt = now + getReadyMs.coerceAtLeast(0)), selectedRound = 0, selectedInterval = 0) }
    }

    fun stopEmom(s: Session, blockId: Long, now: Long): Session {
        val block = s.blocks.firstOrNull { it.id == blockId } ?: return s
        val run = block.emom ?: return s
        if (run.stoppedAt != null) return s
        // Stopped while getting ready: as if it never started.
        if (EmomMath.position(block, now)?.getReadyMs?.let { it > 0 } == true) return s.mapBlock(blockId) { it.copy(emom = null) }
        return reconcile(s, now).mapBlock(blockId) { it.copy(emom = it.emom!!.copy(stoppedAt = now)) }
    }

    /**
     * Pauses a running EMOM. The intervals that ended are ticked first, at their real ends, so the
     * pause only shifts the intervals still to come.
     */
    fun pauseEmom(s: Session, blockId: Long, now: Long): Session {
        val block = s.blocks.firstOrNull { it.id == blockId } ?: return s
        val run = block.emom ?: return s
        if (run.stoppedAt != null || run.pausedAt != null || EmomMath.elapsedIntervals(block, now) >= EmomMath.intervalCount(block)) return s
        return reconcile(s, now).mapBlock(blockId) { it.copy(emom = it.emom!!.copy(pausedAt = now)) }
    }

    fun resumeEmom(s: Session, blockId: Long, now: Long): Session {
        val block = s.blocks.firstOrNull { it.id == blockId } ?: return s
        val run = block.emom ?: return s
        val pausedAt = run.pausedAt ?: return s
        if (run.stoppedAt != null) return s
        return s.mapBlock(blockId) {
            it.copy(emom = run.copy(pausedAt = null, pausedMs = run.pausedMs + (now - pausedAt).coerceAtLeast(0)))
        }
    }

    /**
     * Ticks every EMOM set whose interval has ended, at the exact end of that interval. Run when the
     * session is loaded and on every timer tick, so intervals that passed while the app was in the
     * background or dead are filled in exactly.
     */
    fun reconcile(s: Session, now: Long): Session {
        var out = s
        for (block in s.blocks) {
            if (block.type != BlockType.Emom || block.emom == null) continue
            val elapsed = EmomMath.elapsedIntervals(block, now)
            val n = block.exercises.size
            for (k in 0 until elapsed) {
                val set = block.exercises[k % n].sets.getOrNull(k / n) ?: continue
                if (set.done || set.autoTickSuppressed) continue
                out = out.mapSet(set.id) { it.copy(checkedAt = EmomMath.tickTime(block, k)) }
            }
            // The view follows the timer: it moves when a new interval starts, and is left alone in
            // between, so a set can be looked at or corrected while the EMOM runs.
            val position = EmomMath.position(block, now)
            if (position != null && !position.finished && position.index != block.emom.followed) {
                out = out.mapBlock(block.id) {
                    it.copy(selectedInterval = position.index, selectedRound = position.round, emom = it.emom!!.copy(followed = position.index))
                }
            }
        }
        return reconcileHold(out, now)
    }

    /**
     * A hold whose countdown has run out is logged at the moment it ended (the target time, the
     * set ticked, the rest timer from then). One whose set has gone, or was ticked by hand, goes.
     */
    private fun reconcileHold(s: Session, now: Long): Session {
        val h = s.hold ?: return s
        val loc = locate(s, h.setId)
        if (loc == null || loc.exercise.sets[loc.index].done || s.mode != SessionMode.Live) return s.copy(hold = null)
        val end = HoldMath.endsAt(h) ?: return s
        return if (now >= end) finishHold(s, h, h.targetMs!!, end) else s
    }

    // ---------------------------------------------------------------- holding a timed set

    /**
     * Starts holding [setId] ([HoldTimer]): the get-ready now, then a countdown from the set's time
     * (a stopwatch when it has none); [sides] 2 for an exercise done one side at a time. Any rest
     * timer goes (the rest is over) and so does another hold. Only in a live workout, on a set not
     * done that [HoldMath.canHold].
     */
    fun startHold(s: Session, setId: Long, now: Long, sides: Int, options: TickOptions = TickOptions()): Session {
        if (s.mode != SessionMode.Live) return s
        val loc = locate(s, setId) ?: return s
        val set = loc.exercise.sets[loc.index]
        if (set.done || !HoldMath.canHold(loc.block.type, loc.exercise.fields)) return s
        val target = set.values.timeSec?.takeIf { it > 0 }?.let { it * 1000L }
        val hold = HoldTimer(
            setId = setId,
            startsAt = now + HoldMath.GET_READY_MS,
            targetMs = target,
            sides = sides.coerceIn(1, 2),
            restMs = options.restMs,
            autoAdvance = options.autoAdvance,
        )
        return s.copy(hold = hold, rest = null)
    }

    /**
     * The hold's Stop at [now]: during the get-ready it is cancelled; a stopwatch's first of two
     * sides goes on to the switch pause; otherwise the time held ([HoldMath.heldMs]) is logged and
     * the set ticked, as at the end of a countdown.
     */
    fun stopHold(s: Session, now: Long): Session {
        val h = s.hold ?: return s
        val p = HoldMath.position(h, now) ?: return reconcileHold(s, now)
        return when {
            p.phase == HoldMath.Phase.GetReady -> s.copy(hold = null)
            h.targetMs == null && h.sides == 2 && h.side1EndedAt == null -> s.copy(hold = h.copy(side1EndedAt = now))
            else -> finishHold(s, h, HoldMath.heldMs(h, now), now)
        }
    }

    /** Ends the hold without logging anything. */
    fun cancelHold(s: Session): Session = if (s.hold == null) s else s.copy(hold = null)

    /** +/- on a countdown: the time to hold, per side, never under [HoldMath.MIN_TARGET_MS]. */
    fun adjustHold(s: Session, deltaMs: Long): Session {
        val h = s.hold ?: return s
        val target = h.targetMs ?: return s
        return s.copy(hold = h.copy(targetMs = (target + deltaMs).coerceAtLeast(HoldMath.MIN_TARGET_MS)))
    }

    /** Logs [heldMs] (whole seconds, at least 1) as the set's time and ticks it at [at]. */
    private fun finishHold(s: Session, h: HoldTimer, heldMs: Long, at: Long): Session {
        val seconds = ((heldMs + 500) / 1000).coerceAtLeast(1)
        val logged = setValue(s.copy(hold = null), h.setId, Field.Time, seconds.toDouble())
        return tick(logged, h.setId, at, TickOptions(restMs = h.restMs, autoAdvance = h.autoAdvance))
    }

    // ---------------------------------------------------------------- rest timer

    /** Starts the rest timer; not while an EMOM is going. */
    fun startRest(s: Session, now: Long, durationMs: Long) =
        if (emomOn(s, now)) s else s.copy(rest = RestTimer.Running(now + durationMs, durationMs))

    fun pauseRest(s: Session, now: Long): Session {
        val r = s.rest as? RestTimer.Running ?: return s
        return s.copy(rest = RestTimer.Paused((r.endsAt - now).coerceAtLeast(0), r.durationMs))
    }

    fun resumeRest(s: Session, now: Long): Session {
        val r = s.rest as? RestTimer.Paused ?: return s
        return s.copy(rest = RestTimer.Running(now + r.remainingMs, r.durationMs))
    }

    /** Back to the full length, running. */
    fun resetRest(s: Session, now: Long): Session {
        val r = s.rest ?: return s
        return s.copy(rest = RestTimer.Running(now + r.durationMs, r.durationMs))
    }

    fun dismissRest(s: Session) = if (s.rest == null) s else s.copy(rest = null)

    // ---------------------------------------------------------------- helpers

    private fun newExercise(ids: IdGen, ref: ExerciseRef, sets: List<SetValues>) = SExercise(
        id = ids.take(),
        name = ref.name,
        fields = ref.fields,
        volumeFactor = ref.volumeFactor,
        sets = sets.map { SSet(id = ids.take(), values = it, added = true) },
    )

    private fun Session.mapBlock(id: Long, f: (SBlock) -> SBlock): Session {
        if (blocks.none { it.id == id }) return this
        return copy(blocks = blocks.map { if (it.id == id) f(it) else it })
    }

    private fun Session.mapExercise(id: Long, f: (SExercise) -> SExercise): Session {
        val block = blocks.firstOrNull { b -> b.exercises.any { it.id == id } } ?: return this
        return mapBlock(block.id) { b -> b.copy(exercises = b.exercises.map { if (it.id == id) f(it) else it }) }
    }

    private fun Session.mapSet(id: Long, f: (SSet) -> SSet): Session {
        val loc = locate(this, id) ?: return this
        val updated = f(loc.exercise.sets[loc.index])
        if (updated == loc.exercise.sets[loc.index]) return this
        return mapExercise(loc.exercise.id) { e -> e.copy(sets = e.sets.map { if (it.id == id) updated else it }) }
    }

    private fun <T> List<T>.moved(from: Int, to: Int): List<T> {
        if (from !in indices) return this
        val target = to.coerceIn(0, size - 1)
        if (from == target) return this
        return toMutableList().apply { add(target, removeAt(from)) }
    }
}

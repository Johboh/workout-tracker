package dev.johboh.workouttracker.domain.session

import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.SBlock
import dev.johboh.workouttracker.domain.model.SExercise
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.SessionMode
import dev.johboh.workouttracker.domain.model.SetValues
import dev.johboh.workouttracker.domain.time.EmomMath
import kotlinx.serialization.json.JsonObject

/**
 * What the EMOM sheet shows and changes: the interval, the length in rounds, and one line of values
 * per exercise that goes into every minute of it. Opened for a new EMOM once its exercises are
 * picked, and later from the EMOM's menu ("Edit EMOM").
 */
data class EmomPlan(
    /** The EMOM being edited; null for a new one. */
    val blockId: Long?,
    val intervalSec: Int,
    val rounds: Int,
    val lines: List<Line>,
) {
    data class Line(
        /** The exercise in the EMOM; null for one being added. */
        val exerciseId: Long?,
        val ref: ExerciseRef,
        /** The values shown, one per field of [fields]. */
        val values: SetValues,
        /** The values as the sheet opened: only fields changed from these are written. */
        val initial: SetValues,
        /** Fields whose minutes differ: shown empty ("varies") and left alone unless typed in. */
        val varies: Set<Field> = emptySet(),
        /** Where the values came from, or why one was left out, for a line under the exercise. */
        val note: String? = null,
        /** How the equipment was set up last time (bench notch, damper), for an exercise being added. */
        val setup: JsonObject? = null,
    ) {
        /** The fields a plan holds: the planned ones (weight, reps, distance, time). */
        val fields: List<Field> get() = EmomPlans.fields(ref.fields)
    }

    /** Intervals in all: one per exercise per round. */
    val intervals: Int get() = rounds * lines.size
}

object EmomPlans {
    const val DEFAULT_INTERVAL_SEC = 60
    const val DEFAULT_MINUTES = 10

    fun fields(all: List<Field>): List<Field> = all.filter { it.planned && it != Field.Bodyweight }

    /**
     * What a new exercise in an EMOM starts with ([prefill]), and where from: the same value in
     * every minute.
     */
    data class Prefill(val values: SetValues, val note: String?)

    /**
     * The values a new EMOM line starts from: the most used values of the exercise's sets the last
     * time it was in an EMOM ([emom]), else the most used of its working sets the last time it was
     * done at all ([last]); on a tie the earlier set. A time as long as the interval or longer
     * (a 3:00 plank in a 1:00 EMOM) cannot be done in it, so it is left empty and the note says why.
     */
    fun prefill(
        fields: List<Field>,
        emom: List<SetValues>?,
        last: List<SetValues>?,
        intervalSec: Int,
        emomWhen: String? = null,
        lastWhen: String? = null,
        describeTime: (Int) -> String = { "${it}s" },
    ): Prefill {
        val planned = fields(fields)
        val (source, note) = when {
            !emom.isNullOrEmpty() -> emom to (emomWhen?.let { "From an EMOM $it" } ?: "From your last EMOM")
            !last.isNullOrEmpty() -> last to (lastWhen?.let { "From last time, $it" } ?: "From last time")
            else -> return Prefill(SetValues(), null)
        }
        var values = mostUsed(source, planned)
        val time = values.timeSec
        if (Field.Time in planned && time != null && time >= intervalSec) {
            values = values.copy(timeSec = null)
            return Prefill(values, "Last time ${describeTime(time)}: longer than the interval, so left empty")
        }
        return Prefill(values, note)
    }

    /** The most used values among [sets] (only [fields]); on a tie the first of them. */
    fun mostUsed(sets: List<SetValues>, fields: List<Field>): SetValues {
        val only = sets.map { only(it, fields) }
        val counts = only.groupingBy { it }.eachCount()
        val top = counts.values.max()
        return only.first { counts[it] == top }
    }

    fun only(v: SetValues, fields: List<Field>): SetValues = fields.fold(SetValues()) { acc, f -> acc.with(f, v[f]) }

    /** A new EMOM of [refs]: about [minutes] long, every [intervalSec]. */
    fun forNew(
        refs: List<ExerciseRef>,
        prefill: Map<String, Prefill> = emptyMap(),
        setups: Map<String, JsonObject> = emptyMap(),
        intervalSec: Int = DEFAULT_INTERVAL_SEC,
        minutes: Int = DEFAULT_MINUTES,
    ): EmomPlan {
        val n = refs.size.coerceAtLeast(1)
        val rounds = ((minutes * 60 + intervalSec * n - 1) / (intervalSec * n)).coerceAtLeast(1)
        return EmomPlan(null, intervalSec, rounds, refs.map { line(it, prefill[it.name], setups[it.name]) })
    }

    private fun line(ref: ExerciseRef, p: Prefill?, setup: JsonObject?): EmomPlan.Line {
        val v = p?.values ?: SetValues()
        return EmomPlan.Line(exerciseId = null, ref = ref, values = v, initial = SetValues(), note = p?.note, setup = setup)
    }

    /**
     * The sheet for EMOM [blockId] as it is: each exercise's line holds the value its minutes share,
     * field by field, and a field whose minutes differ "varies". In a workout being trained only the
     * minutes not done count, as only those change.
     */
    fun forBlock(s: Session, blockId: Long): EmomPlan? {
        val b = s.blocks.firstOrNull { it.id == blockId && it.type == BlockType.Emom } ?: return null
        val lines = b.exercises.map { ex ->
            val fields = fields(ex.fields)
            val sets = editable(s, ex).ifEmpty { ex.sets }
            var values = SetValues()
            val varies = mutableSetOf<Field>()
            for (f in fields) {
                val distinct = sets.map { it.values[f] }.distinct()
                if (distinct.size == 1) values = values.with(f, distinct.single()) else varies += f
            }
            EmomPlan.Line(ex.id, ExerciseRef(ex.name, ex.fields, ex.volumeFactor), values, values, varies)
        }
        return EmomPlan(b.id, b.intervalSec ?: DEFAULT_INTERVAL_SEC, b.rounds, lines)
    }

    /** [plan] with [refs] added at the end, as "Add exercise to this EMOM" picked them. */
    fun withAdded(plan: EmomPlan, refs: List<ExerciseRef>, prefill: Map<String, Prefill> = emptyMap(), setups: Map<String, JsonObject> = emptyMap()): EmomPlan =
        plan.copy(lines = plan.lines + refs.filter { r -> plan.lines.none { it.ref.name == r.name } }.map { line(it, prefill[it.name], setups[it.name]) })

    /** The sets a plan writes to: in a workout being trained, those not done yet. */
    private fun editable(s: Session, ex: SExercise) =
        if (s.mode == SessionMode.Live) ex.sets.filter { !it.done } else ex.sets

    /** Whether the interval can still change: not once the EMOM has started. */
    fun intervalLocked(s: Session, plan: EmomPlan): Boolean =
        plan.blockId != null && s.blocks.firstOrNull { it.id == plan.blockId }?.emom != null

    /**
     * The fewest rounds the EMOM can be cut to: rounds with a set done stay, and so do the rounds
     * up to the one running now.
     */
    fun minRounds(s: Session, plan: EmomPlan, now: Long): Int {
        val b = plan.blockId?.let { id -> s.blocks.firstOrNull { it.id == id } } ?: return 1
        val lastDone = b.exercises.maxOfOrNull { ex -> ex.sets.indexOfLast { it.done } } ?: -1
        val running = EmomMath.position(b, now)?.takeIf { !it.finished }?.round ?: -1
        return maxOf(1, lastDone + 1, running + 1).coerceAtMost(b.rounds)
    }

    /** Writes [plan] into [s]: a new EMOM at the end, or the changes to the one it was opened for. */
    fun apply(s: Session, plan: EmomPlan, now: Long): Session {
        if (plan.lines.isEmpty()) return s
        val id = plan.blockId ?: return addNew(s, plan)
        val before = s.blocks.firstOrNull { it.id == id && it.type == BlockType.Emom } ?: return s
        var out = s
        if (!intervalLocked(s, plan)) out = SessionOps.setEmomInterval(out, id, plan.intervalSec)
        // Exercises added: as many sets as there are rounds, with their line's values. Not while
        // the EMOM is on: interval k runs exercise k mod n, so a new one would shift the minutes.
        val running = EmomMath.isOn(before, now)
        for (line in plan.lines.filter { it.exerciseId == null && !running }) {
            out = SessionOps.addExerciseToBlock(out, id, line.ref, line.values)
            out = withSetup(out, out.blocks.first { it.id == id }.exercises.last(), line.setup)
        }
        // Rounds: added at the end as copies of the last; taken from the end down to [minRounds].
        val rounds = plan.rounds.coerceAtLeast(minRounds(out, plan, now))
        while (block(out, id).rounds < rounds) out = SessionOps.addRound(out, id)
        while (block(out, id).rounds > rounds) out = SessionOps.removeRound(out, id, block(out, id).rounds - 1)
        // The lines: each changed field into every minute of its exercise (not done ones in a workout).
        for (line in plan.lines.filter { it.exerciseId != null }) {
            val changed = line.fields.filter { f -> !(f in line.varies && line.values[f] == null) && line.values[f] != line.initial[f] }
            if (changed.isEmpty()) continue
            val ex = block(out, id).exercises.firstOrNull { it.id == line.exerciseId } ?: continue
            for (set in editable(out, ex)) out = SessionOps.setFields(out, set.id, changed, line.values)
        }
        // The minute shown stays where it was (adding rounds moves it to the new one).
        val shown = before.selectedInterval.coerceAtMost(EmomMath.intervalCount(block(out, id)) - 1)
        out = SessionOps.selectInterval(out, id, shown)
        return out
    }

    private fun block(s: Session, id: Long): SBlock = s.blocks.first { it.id == id }

    private fun addNew(s: Session, plan: EmomPlan): Session {
        val byName = plan.lines.associateBy { it.ref.name }
        var out = SessionOps.addRoundBlock(
            s, BlockType.Emom, plan.lines.map { it.ref }, rounds = plan.rounds, intervalSec = plan.intervalSec,
            prefill = { ref -> byName[ref.name]?.values ?: SetValues() },
        )
        out.blocks.last().exercises.forEach { ex -> out = withSetup(out, ex, byName[ex.name]?.setup) }
        return out
    }

    private fun withSetup(s: Session, ex: SExercise, setup: JsonObject?): Session {
        if (setup == null || ex.setup != null) return s
        return dev.johboh.workouttracker.domain.model.Setup.KINDS.fold(s) { acc, k ->
            dev.johboh.workouttracker.domain.model.Setup.value(setup, k.key)?.let { v -> SessionOps.setSetup(acc, ex.id, k.key, v) } ?: acc
        }
    }
}

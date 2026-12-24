package dev.johboh.workouttracker.domain.session

import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.SExercise
import dev.johboh.workouttracker.domain.model.Session

/**
 * The weight increase reminder: "Same weight 4 times: try 33.5 kg". An exercise that has stood
 * still for a number of sessions (Settings → Workout) gets the next step offered, and again after
 * as many more. Worked out from the history alone:
 *
 * - The sessions are those of the same saved workout: the same exercise is often planned heavier
 *   in another one, which says nothing about this one.
 * - Standing still: the same heaviest load, with no more in all than the session before, neither
 *   load nor reps (time for a plank, distance for a carry). More of either starts the count over.
 * - Last time was done in full: as many sets as planned now, each at the planned load and with at
 *   least the planned amount, none to failure, and the same amount on every set of a load. With
 *   8, 8, 7 the last rep comes first. A set marked max (as many as possible) needs only the load.
 * - Nothing of the exercise is done yet in this workout.
 *
 * The step: for dumbbells and kettlebells the next weight the user has (from the history), else
 * 2.5 kg; an extra-weight exercise done with no extra weight gets one more rep, and a timed one
 * (no load) 5 s more. Warm-ups are left alone.
 */
object Progression {
    const val WEIGHT_STEP_KG = 2.5
    const val TIME_STEP_SEC = 5.0

    /** A next weight further up than this is not the next step: a gap in what was logged. */
    const val MAX_STEP_KG = 5.0

    /** What the reminder can be set to: sessions at the same weight, 0 = off. */
    val TIMES = listOf(0) + (2..10)
    const val DEFAULT_TIMES = 4

    data class Suggestion(
        val exerciseId: Long,
        /** The field that goes up. */
        val field: Field,
        /** The working sets it changes, in order, each with its new value of [field]. */
        val values: Map<Long, Double>,
        /** How many sessions in a row it has stood still. */
        val times: Int,
        /** Every set goes up by this much; null when they differ. */
        val step: Double?,
    ) {
        /** The new value, when it is the same for every set. */
        val to: Double? get() = values.values.distinct().singleOrNull()
    }

    /**
     * @param past the exercise's sets in each earlier session of the same saved workout, newest first.
     * @param every remind after this many sessions, and each time as many more have passed; 0 = never.
     * @param weights the weights there are to pick from (dumbbells), lightest first; empty: any.
     */
    fun suggest(ex: SExercise, past: List<List<Entry>>, every: Int, weights: List<Double> = emptyList()): Suggestion? {
        if (every <= 0 || past.size < every) return null
        if (ex.sets.any { it.checkedAt != null }) return null
        val planned = ex.sets.filter { !it.warmup }
        val done = past.first().filter { !it.warmup }
        if (planned.isEmpty() || done.size < planned.size) return null
        val fields = ex.fields
        val load = listOf(Field.Weight, Field.ExtraWeight).firstOrNull { it in fields }
        // Reps, else time (a plank), else distance (a carry).
        val amount = listOf(Field.Reps, Field.Time, Field.DistanceM).firstOrNull { it in fields } ?: return null
        // Cardio (distance and time, no load) gets no suggestion: longer is not the point there.
        if (load == null && (Field.DistanceKM in fields || Field.DistanceM in fields)) return null

        val amountAtLoad = HashMap<Double, Double>()
        for ((i, p) in planned.withIndex()) {
            val d = done[i]
            if (d.fail) return null
            val dLoad = d.at(load)
            // Planned heavier or lighter than it was done: the plan has moved already.
            if (!same(load?.let { p.values[it] } ?: 0.0, dLoad)) return null
            if (p.max) continue
            val pAmount = p.values[amount] ?: return null
            val dAmount = d.number(amount) ?: return null
            if (pAmount <= 0 || dAmount < pAmount) return null
            if (amountAtLoad.getOrPut(dLoad) { dAmount } != dAmount) return null
        }

        val times = standstill(past, load, amount)
        if (times == 0 || times % every != 0) return null

        val loaded = load != null && planned.any { (it.values[load] ?: 0.0) > 0 }
        val field = when {
            loaded -> load!!
            load == Field.Weight -> return null // no weight filled in: nothing to go up from
            amount == Field.DistanceM -> return null
            else -> amount
        }
        val sets = planned.filter { loaded || !it.max }.ifEmpty { return null }
        val values = sets.associate { s ->
            val now = s.values[field] ?: 0.0
            s.id to when (field) {
                Field.Weight -> nextWeight(now, weights)
                Field.ExtraWeight -> now + WEIGHT_STEP_KG
                Field.Time -> now + TIME_STEP_SEC
                else -> now + 1
            }
        }
        val steps = sets.map { values.getValue(it.id) - (it.values[field] ?: 0.0) }
        return Suggestion(ex.id, field, values, times, steps.first().takeIf { f -> steps.all { same(it, f) } })
    }

    /** How many of the latest sessions had the same heaviest load and no more in all than the one before. */
    fun standstill(past: List<List<Entry>>, load: Field?, amount: Field): Int {
        val sessions = past.map { s -> s.filter { !it.warmup } }.filter { it.isNotEmpty() }
        if (sessions.isEmpty()) return 0
        var n = 1
        while (n < sessions.size) {
            val newer = sessions[n - 1]
            val older = sessions[n]
            if (!same(newer.maxOf { it.at(load) }, older.maxOf { it.at(load) })) break
            if (newer.sumOf { it.at(load) } > older.sumOf { it.at(load) } + EPS) break
            if (newer.sumOf { it.number(amount) ?: 0.0 } > older.sumOf { it.number(amount) ?: 0.0 } + EPS) break
            n++
        }
        return n
    }

    /** The lightest of [weights] over [kg], when it is a step away; else 2.5 kg more. */
    fun nextWeight(kg: Double, weights: List<Double>): Double =
        weights.filter { it > kg + EPS }.minOrNull()?.takeIf { it - kg <= MAX_STEP_KG + EPS } ?: (kg + WEIGHT_STEP_KG)

    /** Puts the suggestion's values on its sets; one done meanwhile stays as it is. */
    fun apply(s: Session, suggestion: Suggestion): Session = suggestion.values.entries.fold(s) { acc, (id, value) ->
        val set = SessionOps.locate(acc, id)?.let { it.exercise.sets[it.index] } ?: return@fold acc
        if (set.checkedAt != null) acc else SessionOps.setValue(acc, id, suggestion.field, value)
    }

    private const val EPS = 1e-9

    private fun same(a: Double, b: Double) = kotlin.math.abs(a - b) <= EPS

    private fun Entry.at(load: Field?): Double = load?.let { number(it) } ?: 0.0
}

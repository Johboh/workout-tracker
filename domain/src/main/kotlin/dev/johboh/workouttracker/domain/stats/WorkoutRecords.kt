package dev.johboh.workouttracker.domain.stats

import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.Field

/** In how many exercises each logged workout set a personal record, by [PrIndex]'s rules. */
object WorkoutRecords {
    /**
     * [entries]: every logged set, oldest workout first, each with its workout's key. [fields]: an
     * exercise's columns. Workouts without records are left out. An exercise's first time counts,
     * as on the "Workout saved" screen and in the workout itself.
     */
    fun of(entries: List<Pair<String, Entry>>, fields: (String) -> List<Field>): Map<String, Int> {
        val out = HashMap<String, Int>()
        for ((name, sets) in entries.groupBy { it.second.exercise }) {
            val columns = fields(name)
            // Per load, the best amount so far: enough to tell a record, and short.
            val best = HashMap<Double, Double>()
            for ((workout, inWorkout) in sets.groupBy({ it.first }, { it.second })) {
                val efforts = inWorkout.filter { !it.warmup }.mapNotNull { e -> PrIndex.effort(columns) { e.number(it) } }.filter { it.amount > 0 }
                val record = efforts.any { e -> best.none { (load, amount) -> load >= e.load && amount >= e.amount } }
                if (record) out.merge(workout, 1, Int::plus)
                for (e in efforts) best.merge(e.load, e.amount, ::maxOf)
            }
        }
        return out
    }
}

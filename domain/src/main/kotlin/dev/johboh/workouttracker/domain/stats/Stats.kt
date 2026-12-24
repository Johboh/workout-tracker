package dev.johboh.workouttracker.domain.stats

import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.Field

/**
 * Display-only figures. Weights are per hand and reps per side as logged; volume multiplies by the
 * exercise's factor, so Dumbbell Row 31 kg × 8 × 3 sets is 1,488 kg. Records and "heaviest" use the
 * value as logged.
 */
object Stats {

    /** The load of a set: the weight, or the extra weight of a bodyweight set. */
    fun load(e: Entry): Double? = e.weight ?: e.extraWeight

    fun volume(e: Entry, factor: Int): Double {
        val load = load(e) ?: return 0.0
        val reps = e.reps ?: return 0.0
        return load * reps * factor
    }

    data class Summary(
        val durationMs: Long?,
        val exercises: Int,
        val sets: Int,
        val reps: Int,
        val volume: Double,
        val heaviest: Double?,
    )

    /**
     * Totals for one workout. Exercises and sets count everything logged, warm-ups and cardio
     * included, as the history list's card does; reps, volume and heaviest follow "Muscles worked"
     * and the server ([Muscles]): strength exercises' working sets only. [info]: the library's
     * facts about an exercise (null when unknown).
     */
    fun summary(entries: List<Entry>, info: (String) -> Muscles.Info?): Summary {
        val first = entries.firstOrNull()
        val t = Muscles.of(Muscles.facts(entries), info).totals
        return Summary(
            durationMs = first?.end?.let { it - first.start },
            exercises = t.exercises,
            sets = entries.size,
            reps = t.reps,
            volume = t.volumeKg,
            heaviest = t.heaviestKg,
        )
    }
}

/** What a set is measured by for records: its load, and an amount that is better when larger. */
data class Effort(val load: Double, val amount: Double)

/**
 * Personal records of one exercise, from its earlier sets (warm-ups excluded). A set is a PR when
 * its load is the highest ever, or when its amount beats every earlier set at that load or heavier.
 * The amount is the reps, or for an exercise without reps the time (a plank) or the distance (a
 * carry). The load is the weight, or the extra weight of a bodyweight exercise (none counts as 0).
 * Exercises with no load at all (rowing, running) have no records: longer is not better there.
 * An exercise never done before: its first set is a record (a first is a personal best too), and
 * later sets of that workout must beat it as usual.
 */
class PrIndex private constructor(private val best: List<Effort>, private val historyKnown: Boolean) {

    /** Weight × reps; kept for callers and tests that think in those terms. */
    fun isPr(load: Double?, reps: Int?, warmup: Boolean = false): Boolean =
        isPr(load?.let { l -> reps?.let { Effort(l, it.toDouble()) } }, warmup)

    /**
     * Whether [effort] is a record. [earlier] are sets done before it in the same workout: a set is
     * not a record again for equalling one from a few minutes ago.
     */
    fun isPr(effort: Effort?, warmup: Boolean = false, earlier: List<Effort> = emptyList()): Boolean {
        if (warmup || effort == null || effort.amount <= 0) return false
        // No earlier sets because the history was never loaded, not because it is a first time.
        if (best.isEmpty() && !historyKnown) return false
        val all = best + earlier
        if (all.isEmpty()) return true
        if (effort.load > all.maxOf { it.load }) return true
        val atOrAbove = all.filter { it.load >= effort.load }.maxOfOrNull { it.amount } ?: return true
        return effort.amount > atOrAbove
    }

    companion object {
        /**
         * The ids of the sets of [session] that are records, by [indexes] (each exercise's history
         * before the workout). [ticked]: only sets ticked off count (a workout in progress); else
         * every set (a logged workout). A set is measured against the sets of the same exercise
         * done before it in the workout too, in the order ticked (or listed, if not ticked), so
         * equalling one from a few minutes ago is not a record again.
         */
        fun recordSets(session: dev.johboh.workouttracker.domain.model.Session, indexes: Map<String, PrIndex>, ticked: Boolean): Set<Long> {
            val out = HashSet<Long>()
            val exercises = session.blocks.flatMap { it.exercises }
            for ((name, group) in exercises.groupBy { it.name }) {
                val index = indexes[name] ?: continue
                val done = group.flatMap { ex -> ex.sets.map { ex to it } }
                    .withIndex()
                    .filter { (_, p) -> !p.second.warmup && (p.second.checkedAt != null || !ticked) }
                    .sortedWith(compareBy({ it.value.second.checkedAt ?: Long.MAX_VALUE }, { it.index }))
                    .map { it.value }
                val earlier = ArrayList<Effort>()
                for ((ex, set) in done) {
                    val effort = effort(ex.fields) { set.values[it] } ?: continue
                    if (index.isPr(effort, earlier = earlier)) out += set.id
                    earlier += effort
                }
            }
            return out
        }

        /** [fields]: the exercise's columns, which say what its amount is. */
        /**
         * [historyKnown]: the history has been pulled from the server at least once, so an empty
         * [history] means a first time (a record). Before that, an exercise without history has
         * no records at all.
         */
        fun of(history: List<Entry>, fields: List<Field> = listOf(Field.Weight, Field.Reps), historyKnown: Boolean = true): PrIndex = PrIndex(
            history.filter { !it.warmup }.mapNotNull { e -> effort(fields) { e.number(it) } },
            historyKnown,
        )

        /** The amount a record is measured in, or null when the exercise has no records. */
        fun amountField(fields: List<Field>): Field? {
            if (Field.Weight !in fields && Field.ExtraWeight !in fields && Field.Bodyweight !in fields) return null
            return listOf(Field.Reps, Field.Time, Field.DistanceM, Field.DistanceKM).firstOrNull { it in fields }
        }

        /** A set's effort, reading its values through [value]; null if it has none to compare. */
        fun effort(fields: List<Field>, value: (Field) -> Double?): Effort? {
            val amount = amountField(fields)?.let(value) ?: return null
            val load = if (Field.Weight in fields) value(Field.Weight) else value(Field.ExtraWeight) ?: 0.0
            return load?.let { Effort(it, amount) }
        }
    }
}

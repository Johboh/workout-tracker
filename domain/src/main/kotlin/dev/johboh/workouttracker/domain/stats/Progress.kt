package dev.johboh.workouttracker.domain.stats

import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.Field

/**
 * An exercise's progress, one point per workout it was done in: the estimated one-rep max when
 * it is lifted for reps (Epley, from sets of up to 12 reps), else the heaviest set; without a
 * weight the most reps, the longest time or distance, or for the rower the best pace. Warm-ups
 * do not count. Weights are as logged (per hand when logged per hand).
 */
object Progress {
    enum class Metric(val label: String, val field: Field) {
        E1rm("Estimated 1RM", Field.Weight),
        Heaviest("Heaviest set", Field.Weight),
        Pace("Best pace /500m", Field.TimePer500),
        Reps("Most reps", Field.Reps),
        Time("Longest", Field.Time),
        Distance("Longest", Field.DistanceM),
    }

    data class Point(val at: Long, val value: Double, val key: String)

    data class Series(val metric: Metric, val points: List<Point>) {
        val lowerIsBetter: Boolean get() = metric == Metric.Pace
        val best: Point? get() = if (lowerIsBetter) points.minByOrNull { it.value } else points.maxByOrNull { it.value }
    }

    /** The heaviest set done for an exact number of reps. */
    data class Record(val reps: Int, val load: Double, val at: Long, val key: String)

    const val E1RM_MAX_REPS = 12
    const val RECORD_MAX_REPS = 20

    /** Epley: weight × (1 + reps / 30); a single is itself. */
    fun epley(load: Double, reps: Int): Double = if (reps <= 1) load else load * (1 + reps / 30.0)

    private fun load(e: Entry): Double? = Stats.load(e)?.takeIf { it > 0 }
    private fun meters(e: Entry): Double? = ((e.distanceKM ?: 0.0) * 1000 + (e.distanceM ?: 0.0)).takeIf { it > 0 }

    /** Seconds per 500 m, from the distance and time, which are always filled in; else as logged. */
    private fun pace(e: Entry): Double? {
        val m = meters(e)
        val sec = e.number(Field.Time)?.takeIf { it > 0 }
        return if (m != null && sec != null) sec / (m / 500) else e.timePer500?.takeIf { it > 0 }
    }

    fun metric(entries: List<Entry>): Metric? {
        val w = entries.filter { !it.warmup }
        return when {
            w.any { load(it) != null && (it.reps ?: 0) in 1..E1RM_MAX_REPS } -> Metric.E1rm
            w.any { load(it) != null } -> Metric.Heaviest
            // The rower's and the like: only they have the column (0 when not filled in).
            w.any { it.timePer500 != null && pace(it) != null } -> Metric.Pace
            w.any { (it.reps ?: 0) > 0 } -> Metric.Reps
            w.any { (it.number(Field.Time) ?: 0.0) > 0 } -> Metric.Time
            w.any { meters(it) != null } -> Metric.Distance
            else -> null
        }
    }

    /** [sessions]: (workout key, the exercise's sets in it), in any order; the points oldest first. */
    fun series(sessions: List<Pair<String, List<Entry>>>): Series? {
        val metric = metric(sessions.flatMap { it.second }) ?: return null
        val points = sessions.mapNotNull { (key, entries) ->
            val w = entries.filter { !it.warmup }
            val values = when (metric) {
                Metric.E1rm -> w.mapNotNull { e -> load(e)?.let { l -> e.reps?.takeIf { it in 1..E1RM_MAX_REPS }?.let { epley(l, it) } } }
                Metric.Heaviest -> w.mapNotNull(::load)
                Metric.Pace -> w.mapNotNull(::pace)
                Metric.Reps -> w.mapNotNull { it.reps?.takeIf { r -> r > 0 }?.toDouble() }
                Metric.Time -> w.mapNotNull { it.number(Field.Time)?.takeIf { t -> t > 0 } }
                Metric.Distance -> w.mapNotNull(::meters)
            }
            val v = (if (metric == Metric.Pace) values.minOrNull() else values.maxOrNull()) ?: return@mapNotNull null
            Point(entries.first().start, v, key)
        }.sortedBy { it.at }
        return Series(metric, points)
    }

    /** The heaviest working set for each number of reps up to [RECORD_MAX_REPS]; the first time it was done. */
    fun records(sessions: List<Pair<String, List<Entry>>>): List<Record> {
        val best = sortedMapOf<Int, Record>()
        for ((key, entries) in sessions.sortedBy { it.second.first().start }) for (e in entries) {
            if (e.warmup) continue
            val l = load(e) ?: continue
            val r = e.reps?.takeIf { it in 1..RECORD_MAX_REPS } ?: continue
            val old = best[r]
            if (old == null || l > old.load) best[r] = Record(r, l, e.start, key)
        }
        return best.values.toList()
    }
}

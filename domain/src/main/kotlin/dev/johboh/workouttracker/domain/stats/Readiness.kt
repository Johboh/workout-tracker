package dev.johboh.workouttracker.domain.stats

import dev.johboh.workouttracker.domain.model.Entry

/**
 * How rested each muscle is, from the strength exercises' working sets of recent workouts (warm-ups,
 * cardio and mobility left out), by the library's primary and secondary muscles:
 *
 * - Recovering: worked as primary in the last [RECOVERING_MS] (48 h).
 * - Almost ready: worked as primary 48 to 96 h ago ([ALMOST_MS]), or only as secondary in the last 48 h.
 * - Rested a week or more: worked as primary in the last [LOOK_BACK_MS] (6 weeks) but not in the
 *   last [LONG_MS] (7 days): what could be next. Muscles never worked in that time are not listed.
 *
 * A set counts when it was ticked, else when its workout started.
 */
object Readiness {
    const val RECOVERING_MS = 48 * 3_600_000L
    const val ALMOST_MS = 96 * 3_600_000L
    const val LONG_MS = 7 * 24 * 3_600_000L
    const val LOOK_BACK_MS = 42 * 24 * 3_600_000L

    data class Set(val exercise: String, val at: Long, val warmup: Boolean)

    data class View(
        /** Alphabetical. */
        val recovering: List<String>,
        val almostReady: List<String>,
        /** Muscle and whole days since, the longest rested first. */
        val restedLong: List<Pair<String, Int>>,
    ) {
        val isEmpty: Boolean get() = recovering.isEmpty() && almostReady.isEmpty() && restedLong.isEmpty()
    }

    fun sets(entries: List<Entry>): List<Set> = entries.map { Set(it.exercise, it.checked ?: it.start, it.warmup) }

    /** A muscle an exercise works that is still recovering, and when it was last worked. */
    data class Recovering(val muscle: String, val at: Long)

    /** The muscles that are [View.recovering], and when each was last worked. */
    fun recovering(sets: List<Set>, info: (String) -> Muscles.Info?, now: Long): Map<String, Long> =
        lastWorked(sets, info, now).primary.filterValues { now - it < RECOVERING_MS }

    /** Of [exercise]'s primary muscles, those in [recovering], the latest worked first. Only for strength. */
    fun recovering(exercise: Muscles.Info?, recovering: Map<String, Long>): List<Recovering> =
        if (exercise?.type != Muscles.STRENGTH) emptyList()
        else exercise.primary.mapNotNull { m -> recovering[m]?.let { Recovering(m, it) } }.sortedByDescending { it.at }

    private class LastWorked(val primary: Map<String, Long>, val secondary: Map<String, Long>)

    private fun lastWorked(sets: List<Set>, info: (String) -> Muscles.Info?, now: Long): LastWorked {
        val primaryAt = HashMap<String, Long>()
        val secondaryAt = HashMap<String, Long>()
        val known = HashMap<String, Muscles.Info?>()
        for (s in sets) {
            if (s.warmup) continue
            val at = minOf(s.at, now)
            if (now - at > LOOK_BACK_MS) continue
            val i = known.getOrPut(s.exercise) { info(s.exercise) } ?: continue
            if (i.type != Muscles.STRENGTH) continue
            for (m in i.primary) primaryAt.merge(m, at, ::maxOf)
            for (m in i.secondary) secondaryAt.merge(m, at, ::maxOf)
        }
        return LastWorked(primaryAt, secondaryAt)
    }

    fun of(sets: List<Set>, info: (String) -> Muscles.Info?, now: Long): View {
        val last = lastWorked(sets, info, now)
        val primaryAt = last.primary
        val secondaryAt = last.secondary
        val recovering = primaryAt.filterValues { now - it < RECOVERING_MS }.keys
        val almost = primaryAt.filterValues { now - it in RECOVERING_MS until ALMOST_MS }.keys +
            secondaryAt.filter { (m, at) -> m !in recovering && now - at < RECOVERING_MS }.keys
        val long = primaryAt.filter { (m, at) -> now - at >= LONG_MS && m !in almost }
            .map { (m, at) -> m to ((now - at) / (24 * 3_600_000L)).toInt() }
            .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
        return View(recovering.sorted(), almost.sorted(), long)
    }
}

package dev.johboh.workouttracker.domain.stats

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/**
 * Training weeks (Monday to Sunday, local time), as the server's /stats counts them: the weekly
 * target is the most common number of workouts in a week with any, and the streak is the run of
 * weeks up to now that met it; the running week counts once it has.
 */
object Weeks {
    data class Week(
        /** Workouts this week so far. */
        val count: Int,
        val target: Int,
        /** Weeks in a row meeting the target, this one included once it has. */
        val streak: Int,
    ) {
        val met: Boolean get() = count >= target
    }

    fun monday(ms: Long, zone: ZoneId): LocalDate =
        Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    fun of(starts: List<Long>, now: Long, zone: ZoneId): Week {
        val perWeek = LinkedHashMap<LocalDate, Int>()
        for (ms in starts.sorted()) perWeek.merge(monday(ms, zone), 1, Int::plus)
        val target = target(perWeek.values)
        val thisWeek = monday(now, zone)
        val count = perWeek[thisWeek] ?: 0
        var wk = if (count >= target) thisWeek else thisWeek.minusWeeks(1)
        var streak = 0
        while ((perWeek[wk] ?: 0) >= target) {
            streak++
            wk = wk.minusWeeks(1)
        }
        return Week(count, target, streak)
    }

    /** The most common count; on a tie the one seen first (the oldest week), as the server's Counter does. */
    private fun target(counts: Collection<Int>): Int {
        if (counts.isEmpty()) return 1
        val freq = LinkedHashMap<Int, Int>()
        for (c in counts) freq.merge(c, 1, Int::plus)
        return freq.entries.maxBy { it.value }.key
    }
}

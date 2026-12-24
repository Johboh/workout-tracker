package dev.johboh.workouttracker.domain.health

import dev.johboh.workouttracker.domain.format.TimeCodec
import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.stats.Muscles

/**
 * A logged workout as Health Connect holds it, worked out from its sets: the kind of session,
 * one segment per set ticked off (with the rests between), the cardio distance and a calorie
 * estimate. Health Connect's own types are chosen by the app; this only decides the shape.
 */
object HealthPlan {
    enum class Kind { Strength, Hiit, BootCamp, Rowing, Other }

    /** A set ([exercise], its [reps], [setIndex] its place in the entries), or a rest when [exercise] is null. */
    data class Segment(val start: Long, val end: Long, val exercise: String?, val reps: Int = 0, val setIndex: Int = -1) {
        val rest: Boolean get() = exercise == null
    }

    /** A cardio set's distance and when it was done (null: unknown, the whole workout). */
    data class Piece(val meters: Double, val start: Long?, val end: Long?)

    /** How long a set takes when nothing says (a set of reps): it ends at its tick. */
    const val SET_MS = 40_000L

    /** Shorter gaps between sets are not written as rests. */
    const val MIN_REST_MS = 5_000L

    private val BOOT_CAMP_NAME = Regex("hyrox|boot ?camp", RegexOption.IGNORE_CASE)

    /**
     * The kind of session. No strength exercise: rowing only is a rowing session, anything else
     * "other". With strength: a Hyrox or boot camp by name, or mostly circuits with cardio in them,
     * is a boot camp; mostly EMOM is interval training; the rest strength training. [type] gives an
     * exercise's library type; unknown ones count as strength.
     */
    fun kind(name: String, entries: List<Entry>, type: (String) -> String?): Kind {
        if (entries.isEmpty()) return Kind.Other
        fun strength(e: Entry) = type(e.exercise).let { it == null || it == Muscles.STRENGTH }
        if (entries.none(::strength)) return if (entries.all { rowing(it.exercise) }) Kind.Rowing else Kind.Other
        if (BOOT_CAMP_NAME.containsMatchIn(name)) return Kind.BootCamp
        val half = entries.size / 2.0
        if (entries.count { it.specialsetOrNull == "emom" } > half) return Kind.Hiit
        val circuits = entries.filter { it.specialsetOrNull != null && it.specialsetOrNull != "emom" }.groupBy { it.specialsetOrNull }
        val mixed = circuits.values.filter { run -> run.any { type(it.exercise) == Muscles.CARDIO } }.sumOf { it.size }
        if (mixed > half) return Kind.BootCamp
        return Kind.Strength
    }

    fun rowing(exercise: String): Boolean = exercise.contains("rowing", ignoreCase = true) && exercise.contains("machine", ignoreCase = true) ||
        exercise.equals("Rowing", ignoreCase = true) || exercise.contains("ergometer", ignoreCase = true)

    /**
     * One segment per set ticked off live, inside [start]..[end], none overlapping: a set ends at
     * its tick and starts its own time before (a timed set) or [SET_MS], but not before the set
     * before it ended. The gaps between become rests. Sets ticked at the same moment (marked all
     * done, or ticked while editing) have no time of their own and are left out; so is a workout
     * whose sets were mostly not ticked (entered afterwards).
     */
    fun segments(entries: List<Entry>, start: Long, end: Long): List<Segment> {
        if (end <= start) return emptyList()
        val ticked = entries.withIndex().filter { (_, e) -> e.checked != null && e.checked in (start + 1)..end }
        if (ticked.size * 2 <= entries.size) return emptyList()
        val counts = ticked.groupingBy { it.value.checked }.eachCount()
        val out = mutableListOf<Segment>()
        var last = start
        for ((i, e) in ticked.sortedBy { it.value.checked }) {
            val at = e.checked!!
            if (counts.getValue(at) > 1 || at <= last) continue
            val own = e.time?.let { TimeCodec.parse(it) }?.takeIf { it > 0 }?.let { it * 1000L } ?: SET_MS
            val from = maxOf(last, at - own)
            if (from - last >= MIN_REST_MS && out.isNotEmpty()) out += Segment(last, from, null)
            out += Segment(from, at, e.exercise, e.reps ?: 0, i)
            last = at
        }
        return out
    }

    /**
     * The cardio sets' distances (an exercise of library type cardio, or rowing), each with its
     * segment's time when it has one.
     */
    fun distances(entries: List<Entry>, segments: List<Segment>, type: (String) -> String?): List<Piece> =
        entries.withIndex().mapNotNull { (i, e) ->
            if (type(e.exercise) != Muscles.CARDIO && !rowing(e.exercise)) return@mapNotNull null
            val m = (e.distanceKM ?: 0.0) * 1000 + (e.distanceM ?: 0.0)
            if (m <= 0) return@mapNotNull null
            val seg = segments.firstOrNull { it.setIndex == i }
            Piece(m, seg?.start, seg?.end)
        }

    /** MET: the energy of each kind against sitting still (Compendium of Physical Activities). */
    fun met(kind: Kind): Double = when (kind) {
        Kind.Strength -> 3.5
        Kind.Hiit -> 8.0
        Kind.BootCamp -> 6.0
        Kind.Rowing -> 7.0
        Kind.Other -> 4.0
    }

    /** Active calories, kcal: (MET − 1) × kg × hours, the resting part left out. Null without a weight. */
    fun calories(kind: Kind, bodyweightKg: Double?, durationMs: Long): Double? {
        if (bodyweightKg == null || bodyweightKg <= 0 || durationMs <= 0) return null
        return (met(kind) - 1) * bodyweightKg * durationMs / 3_600_000.0
    }
}

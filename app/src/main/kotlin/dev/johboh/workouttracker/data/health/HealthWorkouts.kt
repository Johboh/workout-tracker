package dev.johboh.workouttracker.data.health

import dev.johboh.workouttracker.data.db.WorkoutEntity
import dev.johboh.workouttracker.data.db.WorkoutSource
import dev.johboh.workouttracker.domain.format.DomainJson
import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.SessionMode
import dev.johboh.workouttracker.domain.session.ExerciseLookup
import dev.johboh.workouttracker.domain.session.SessionFactory
import dev.johboh.workouttracker.domain.health.HealthPlan
import dev.johboh.workouttracker.ui.common.Values

/**
 * A logged workout as a Health Connect exercise session: its kind (strength, intervals, boot camp,
 * rowing, other), one segment per set ticked live with the rests between, and the sets as text.
 */
object HealthWorkouts {
    /** Health Connect's limit for a session's notes is generous; this keeps them readable. */
    private const val MAX_NOTES = 1000

    /** Distance records per workout (the gateway takes away up to this many). */
    const val MAX_DISTANCES = 10

    /**
     * The session for [w], or null when it is not one to write: imported (the app it came
     * from speaks for it), without an end, or without sets. [type] gives an
     * exercise's library type ("strength", "cardio", "mobility"; null when unknown).
     */
    /** What is written besides the session, each turned on in the settings. */
    data class Options(
        val distance: Boolean = false,
        val calories: Boolean = false,
        /** For the calories, when the workout's sets do not say. */
        val bodyweight: Double? = null,
    )

    fun of(w: WorkoutEntity, entries: List<Entry>, lookup: ExerciseLookup, options: Options = Options(), type: (String) -> String?): HealthWorkout? {
        if (w.source != WorkoutSource.App) return null
        val end = w.end ?: return null
        if (end <= w.start || entries.isEmpty()) return null
        val session = SessionFactory.fromEntries(entries, w.key, keepTicks = false, now = 0, fallbackBodyweight = 0.0, lookup = lookup)
        // One line per exercise, its sets in order: "Squat: 60 kg × 8, 60 kg × 8".
        val lines = linkedMapOf<String, MutableList<String>>()
        for (b in session.blocks) for (e in b.exercises) {
            val sets = lines.getOrPut(e.name) { mutableListOf() }
            e.sets.forEach { s -> sets += (if (s.warmup) "warm-up " else "") + Values.describe(s.values, e.fields) }
        }
        val summary = lines.entries.joinToString("\n") { (name, sets) -> "$name: ${sets.joinToString(", ")}" }
        val notes = listOfNotNull(w.comment?.takeIf { it.isNotBlank() }, summary.takeIf { it.isNotBlank() })
            .joinToString("\n\n")
            .let { if (it.length > MAX_NOTES) it.take(MAX_NOTES - 1) + "…" else it }
            .ifBlank { null }
        val kind = HealthPlan.kind(w.name, entries, type)
        val sessionType = HealthTypes.session(kind)
        // A workout timed live has a time for each set; one entered by hand does not.
        val live = live(w, entries)
        val plan = if (!live) emptyList() else HealthPlan.segments(entries, w.start, end)
        val segments = plan.map { s ->
            val segmentType = s.exercise?.let { HealthTypes.fitted(sessionType, HealthTypes.segment(it, type(it))) }
                ?: androidx.health.connect.client.records.ExerciseSegment.EXERCISE_SEGMENT_TYPE_REST
            HealthWorkout.Segment(s.start, s.end, segmentType, s.reps)
        }
        // Distances with no time of their own share one record over the whole workout.
        val distances = if (!options.distance) emptyList() else HealthPlan.distances(entries, plan, type).let { pieces ->
            val timed = pieces.filter { it.start != null && it.end != null }.map { HealthWorkout.Distance(it.start!!, it.end!!, it.meters) }
            val rest = pieces.filter { it.start == null || it.end == null }.sumOf { it.meters }
            (timed + listOfNotNull(rest.takeIf { it > 0 }?.let { HealthWorkout.Distance(w.start, end, it) })).let { all ->
                // At most MAX_DISTANCES records: the rest go into the last one.
                if (all.size <= MAX_DISTANCES) all else all.take(MAX_DISTANCES - 1) + all.drop(MAX_DISTANCES - 1).let { more ->
                    HealthWorkout.Distance(more.minOf { it.start }, more.maxOf { it.end }, more.sumOf { it.meters })
                }
            }
        }
        val bodyweight = entries.firstNotNullOfOrNull { it.bodyweight?.takeIf { b -> b > 0 } } ?: options.bodyweight
        val calories = if (!options.calories) null else HealthPlan.calories(kind, bodyweight, end - w.start)
        return HealthWorkout(
            id = w.key, start = w.start, end = end, title = w.name.ifBlank { "Workout" }, notes = notes,
            exerciseType = sessionType, live = live, segments = segments, distances = distances, calories = calories,
        )
    }

    /**
     * Whether [w] was timed live in the app. The stored session says so: trained live, or an edit
     * of such a workout; a copy ("Save as new workout") was not. Without one (a workout pulled
     * from the server, perhaps made by the chat), sets ticked off in the app give it away.
     */
    fun live(w: WorkoutEntity, entries: List<Entry>): Boolean {
        val mode = w.structure?.let {
            runCatching { DomainJson.local.decodeFromString(Session.serializer(), it).mode }.getOrNull()
        }
        return when (mode) {
            is SessionMode.Live -> true
            is SessionMode.Edit -> !mode.asNew
            null -> entries.count { it.checked != null } * 2 > entries.size
        }
    }
}

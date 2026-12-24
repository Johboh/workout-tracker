package dev.johboh.workouttracker.domain.format

import dev.johboh.workouttracker.domain.model.Entry

/**
 * The server's checks on PUT /workouts, so a workout that can never be accepted is caught before it
 * is queued. Returns the problems; empty means valid.
 */
object EntryValidator {
    private val SPECIALSETS = setOf(null, "", "round", "emom")

    fun validate(entries: List<Entry>): List<String> {
        if (entries.isEmpty()) return listOf("the workout has no sets done")
        val problems = mutableListOf<String>()
        val first = entries.first()
        entries.forEachIndexed { i, e ->
            fun bad(msg: String) { problems += "entry $i: $msg" }
            if (e.workout.isBlank()) bad("workout name is empty")
            if (e.exercise.isBlank()) bad("exercise name is empty")
            if (e.end != null && e.end < e.start) bad("end is before start")
            if (e.specialset !in SPECIALSETS) bad("specialset '${e.specialset}' is not round or emom")
            if (e.time != null && !TimeCodec.isValid(e.time)) bad("time '${e.time}' is not HH:MM:SS")
            val numbers = listOf(
                e.weight, e.bodyweight, e.extraWeight, e.distanceKM, e.distanceM,
                e.rpm, e.timePer500, e.calories, e.heartRate,
            )
            if (numbers.any { it != null && !it.isFinite() }) bad("a value is not a finite number")
            if (e.workout != first.workout || e.start != first.start || e.end != first.end ||
                e.workoutComment != first.workoutComment || e.form != first.form ||
                e.sleep != first.sleep || e.stress != first.stress
            ) {
                bad("workout-level fields differ from entry 0")
            }
        }
        return problems
    }
}

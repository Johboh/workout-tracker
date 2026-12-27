package dev.johboh.workouttracker.domain.transfer

import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.Setup
import java.math.BigDecimal
import kotlin.math.abs
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/** The columns of a workout file, one line per set: those some other training apps have too, then our own. */
internal object Columns {
    const val HEART_RATE = "heartRate"

    /** In the file it is a second "calories": eaten, where the first is from a cardio machine. */
    const val EATEN = "calories_2"
    const val SETUP = "setup"
    val SHARED = listOf(
        "workout", "start", "end", "exercise", "specialset", "weight", "bodyweight", "extraWeight", "distanceKM", "distanceM", "reps", "rpm",
        "time-per-500", "calories", "time", "warmup", "max", "fail", "checked", "setComment", "workoutComment", "form", "sleep", EATEN, "stress",
    )
    val SETUPS = Setup.KINDS.map { it.key }
    val OWN = listOf(HEART_RATE) + SETUPS
    val REQUIRED = listOf("workout", "start", "exercise")
    val TIMES = setOf("start", "end", "checked")
    val FLAGS = setOf("warmup", "max", "fail")
    val NUMBERS = setOf("weight", "bodyweight", "extraWeight", "distanceKM", "distanceM", "reps", "rpm", "time-per-500", "calories") + OWN
    val SLIDERS = setOf("form", "sleep", EATEN, "stress")

    /** What an exercise can be logged with, in the server's order. */
    val VALUES = listOf("weight", "reps", "extraWeight", "bodyweight", "time", "distanceKM", "distanceM", "calories", "time-per-500", "rpm", HEART_RATE)

    /** The value of a column: a Long, Double, Boolean, String or null. */
    fun of(e: Entry, column: String): Any? = when (column) {
        "workout" -> e.workout
        "start" -> e.start
        "end" -> e.end
        "exercise" -> e.exercise
        "specialset" -> e.specialsetOrNull
        "weight" -> e.weight
        "bodyweight" -> e.bodyweight
        "extraWeight" -> e.extraWeight
        "distanceKM" -> e.distanceKM
        "distanceM" -> e.distanceM
        "reps" -> e.reps?.toDouble()
        "rpm" -> e.rpm
        "time-per-500" -> e.timePer500
        "calories" -> e.calories
        "time" -> e.time
        "warmup" -> e.warmup
        "max" -> e.max
        "fail" -> e.fail
        "checked" -> e.checked
        "setComment" -> e.setComment?.ifEmpty { null }
        "workoutComment" -> e.workoutComment?.ifEmpty { null }
        "form" -> e.form.plain()
        "sleep" -> e.sleep.plain()
        EATEN -> e.calories2.plain()
        "stress" -> e.stress.plain()
        HEART_RATE -> e.heartRate?.takeIf { it != 0.0 }
        SETUP -> SETUPS.mapNotNull { k -> Setup.value(e.setup, k)?.let { k to it } }.toMap().ifEmpty { null }
        in SETUPS -> Setup.value(e.setup, column)?.toLong()
        else -> null
    }

    private fun JsonElement?.plain(): Any? = when (this) {
        null, JsonNull -> null
        is JsonPrimitive -> if (isString) content else content.toDoubleOrNull() ?: content
        else -> toString()
    }

    /** As it is written in a file. */
    fun text(v: Any?): String = when (v) {
        null -> ""
        is Double -> if (v % 1.0 == 0.0 && abs(v) < 1e15) v.toLong().toString() else BigDecimal(v.toString()).toPlainString()
        else -> v.toString()
    }
}

/** Workouts as a CSV file, as the server writes it: one line per set, newest workout first. */
object WorkoutsCsv {
    /** [workouts]: the sets of each. [own]: with heart rate, bench notch and damper, which other apps do not have. */
    fun write(workouts: List<List<Entry>>, own: Boolean): String {
        val columns = Columns.SHARED + if (own) Columns.OWN else emptyList()
        val head = columns.map { if (it == Columns.EATEN) "calories" else it }
        return Csv.write(
            sequenceOf(head) + workouts.filter { it.isNotEmpty() }.sortedByDescending { it.first().start }.asSequence().flatten()
                .map { e -> columns.map { Columns.text(Columns.of(e, it)) } },
        )
    }
}

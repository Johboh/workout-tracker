package dev.johboh.workouttracker.domain.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A value column of the logged format, in the format's column order. An exercise's input fields are a
 * list of these: the server's `fields`, a local override, or a guessed [ExerciseKind].
 */
@Serializable
enum class Field(val column: String, val planned: Boolean) {
    @SerialName("weight") Weight("weight", planned = true),
    @SerialName("bodyweight") Bodyweight("bodyweight", planned = false),
    @SerialName("extraWeight") ExtraWeight("extraWeight", planned = true),
    @SerialName("distanceKM") DistanceKM("distanceKM", planned = true),
    @SerialName("distanceM") DistanceM("distanceM", planned = true),
    @SerialName("reps") Reps("reps", planned = true),
    @SerialName("rpm") Rpm("rpm", planned = false),
    @SerialName("time-per-500") TimePer500("time-per-500", planned = false),
    @SerialName("calories") Calories("calories", planned = false),
    /** The average over the set, beats per minute. Workouts imported from other apps rarely have it. */
    @SerialName("heartRate") HeartRate("heartRate", planned = false),
    @SerialName("time") Time("time", planned = true);

    companion object {
        fun ofColumn(column: String): Field? = entries.firstOrNull { it.column == column }

        /** Parses the server's `fields` list. Unknown names are dropped; the result is in column order. */
        fun parseColumns(columns: List<String>?): List<Field>? =
            columns?.mapNotNull(::ofColumn)?.distinct()?.sorted()?.takeIf { it.isNotEmpty() }
    }
}

/**
 * The input patterns the user's exercises follow. Used to guess the fields of a never-logged exercise
 * and to let the user pick them. Known exercises use their exact `fields`, which need not match a
 * kind: Dead Bug logs only bodyweight and reps.
 */
enum class ExerciseKind(val label: String, val fields: List<Field>) {
    WeightReps("Weight × reps", listOf(Field.Weight, Field.Reps)),
    BodyweightReps("Bodyweight × reps", listOf(Field.Bodyweight, Field.ExtraWeight, Field.Reps)),
    BodyweightTime("Bodyweight, time", listOf(Field.Bodyweight, Field.ExtraWeight, Field.Time)),
    WeightDistance("Weight × distance", listOf(Field.Weight, Field.DistanceM)),
    CardioMachine(
        "Cardio machine",
        listOf(Field.DistanceKM, Field.Rpm, Field.TimePer500, Field.Calories, Field.HeartRate, Field.Time),
    ),
    Cardio("Cardio", listOf(Field.DistanceKM, Field.Calories, Field.HeartRate, Field.Time)),
}

/** What the session needs to know about an exercise from the library. */
data class ExerciseRef(
    val name: String,
    val fields: List<Field>,
    val volumeFactor: Int = 1,
)

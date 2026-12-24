package dev.johboh.workouttracker.domain.model

import dev.johboh.workouttracker.domain.format.Num
import dev.johboh.workouttracker.domain.format.TimeCodec
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * One logged set: a row of the CSV export, with the JSON names the server uses. The property order is
 * the column order. Missing columns read as null.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class Entry(
    val workout: String,
    val start: Long,
    val end: Long? = null,
    val exercise: String,
    val specialset: String? = null,
    val weight: Num? = null,
    val bodyweight: Num? = null,
    val extraWeight: Num? = null,
    val distanceKM: Num? = null,
    val distanceM: Num? = null,
    val reps: Int? = null,
    val rpm: Num? = null,
    @SerialName("time-per-500") val timePer500: Num? = null,
    val calories: Num? = null,
    /** "HH:MM:SS" */
    val time: String? = null,
    val warmup: Boolean = false,
    val max: Boolean = false,
    val fail: Boolean = false,
    /** When the set was ticked as done, epoch ms. */
    val checked: Long? = null,
    val setComment: String? = null,
    val workoutComment: String? = null,
    // The four "how did it feel" sliders: scale unknown, always null (README open points).
    val form: JsonElement? = null,
    val sleep: JsonElement? = null,
    @SerialName("calories_2") val calories2: JsonElement? = null,
    val stress: JsonElement? = null,
    /**
     * The exercise's [Setup], the same on each of its sets, e.g. {"incline": 3}. Not a CSV column:
     * left out when there is none, as the server does.
     */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val setup: JsonObject? = null,
    /** The average heart rate over the set, beats per minute; left out like [setup] when not measured. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val heartRate: Num? = null,
) {
    /** The value of [field] as a number; time as seconds. */
    fun number(field: Field): Double? = when (field) {
        Field.Weight -> weight
        Field.Bodyweight -> bodyweight
        Field.ExtraWeight -> extraWeight
        Field.DistanceKM -> distanceKM
        Field.DistanceM -> distanceM
        Field.Reps -> reps?.toDouble()
        Field.Rpm -> rpm
        Field.TimePer500 -> timePer500
        Field.Calories -> calories
        Field.HeartRate -> heartRate
        Field.Time -> time?.let { TimeCodec.parse(it)?.toDouble() }
    }

    fun has(field: Field): Boolean = when (field) {
        Field.Time -> time != null
        else -> number(field) != null
    }

    /** `specialset` with "" read as null, as the server accepts both. */
    val specialsetOrNull: String? get() = specialset?.takeIf { it.isNotEmpty() }
}

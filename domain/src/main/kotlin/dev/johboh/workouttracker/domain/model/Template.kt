package dev.johboh.workouttracker.domain.model

import dev.johboh.workouttracker.domain.format.Num
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** A saved workout, in the server's JSON shape. */
@Serializable
data class Template(
    val name: String,
    val note: String? = null,
    val blocks: List<TBlock>,
    /** Doing this workout never changes it (no carry-over). Always sent on PUT. */
    val fixed: Boolean = false,
    /** Read-only: when a workout last carried its values over into it (ISO time). */
    @SerialName("last_done") val lastDone: String? = null,
    /** Read-only: that last carry-over can be undone (POST /templates/{id}/undo). */
    @SerialName("can_undo") val canUndo: Boolean = false,
)

@Serializable
enum class BlockType(val specialset: String?) {
    @SerialName("exercise") Exercise(null),
    @SerialName("circuit") Circuit("round"),
    @SerialName("emom") Emom("emom"),
}

@Serializable
data class TBlock(
    val type: BlockType,
    /** circuit and emom only: every exercise has exactly this many sets, set i = round i. */
    val rounds: Int? = null,
    @SerialName("interval_seconds") val intervalSeconds: Int? = null,
    val exercises: List<TExercise>,
)

@Serializable
data class TExercise(
    val exercise: String,
    val note: String? = null,
    /** How the equipment is set up for it, e.g. {"incline": 3} ([Setup]). Kept as the server sends it. */
    val setup: JsonObject? = null,
    val sets: List<TSet>,
)

/** A planned set. Bodyweight and cardio results (rpm, pace, kcal) are filled when logging. */
@Serializable
data class TSet(
    val weight: Num? = null,
    val reps: Int? = null,
    val extraWeight: Num? = null,
    val distanceKM: Num? = null,
    val distanceM: Num? = null,
    /** "HH:MM:SS" */
    val time: String? = null,
    val warmup: Boolean = false,
    val max: Boolean = false,
    val fail: Boolean = false,
    val comment: String? = null,
    /** Only in a finished workout's layout (PUT /workouts): the set was done, or skipped. */
    val done: Boolean? = null,
)

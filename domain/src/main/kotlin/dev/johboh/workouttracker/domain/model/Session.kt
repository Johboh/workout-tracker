package dev.johboh.workouttracker.domain.model

import kotlin.math.roundToInt
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * A workout being trained, or a past app workout being edited: the whole state, stored as one JSON
 * document in the single `active_session` row. The template editor uses the same structure, without
 * ticks.
 */
@Serializable
data class Session(
    /** UUID made at start; the key of PUT /workouts/{client_id}. */
    val clientId: String,
    val mode: SessionMode = SessionMode.Live,
    val templateId: String? = null,
    val name: String,
    val comment: String? = null,
    /** Epoch ms. Editable in the workout settings. */
    val startedAt: Long,
    /** Filled into the bodyweight column. Snapshot at start; when editing, from the original entries. */
    val bodyweight: Double,
    val blocks: List<SBlock> = emptyList(),
    val rest: RestTimer? = null,
    /** A timed set being held (the ▶ on a set logged by time); one at a time. */
    val hold: HoldTimer? = null,
    /** The next id for a block, exercise or set: stable keys for lists and undo. */
    val nextId: Long = 1,
) {
    val sets: Sequence<SSet> get() = blocks.asSequence().flatMap { b -> b.exercises.asSequence().flatMap { it.sets } }
}

@Serializable
sealed interface SessionMode {
    @Serializable @SerialName("live")
    data object Live : SessionMode

    /**
     * Editing a finished app workout: the elapsed time is fixed, there are no timers. With
     * [asNew] it is a copy of a logged workout, with its own client_id, saved as a new workout.
     */
    @Serializable @SerialName("edit")
    data class Edit(val originalStart: Long, val originalEnd: Long, val asNew: Boolean = false) : SessionMode
}

@Serializable
data class SBlock(
    val id: Long,
    val type: BlockType,
    /** circuit and emom: every exercise has exactly this many sets. Unused (0) for exercise blocks. */
    val rounds: Int = 0,
    val intervalSec: Int? = null,
    val exercises: List<SExercise>,
    /** circuit and emom: the round shown. */
    val selectedRound: Int = 0,
    /**
     * emom: the interval shown, 0-based. An EMOM is shown interval by interval (exercise k mod n of
     * round k / n), so with 2 exercises it reads 1 2 1 2 …; [selectedRound] is kept equal to k / n.
     */
    val selectedInterval: Int = 0,
    val emom: EmomRun? = null,
)

@Serializable
data class SExercise(
    val id: Long,
    val name: String,
    /** The columns this exercise fills, in column order; copied in when it is added. */
    val fields: List<Field>,
    val volumeFactor: Int = 1,
    val note: String? = null,
    /** How the equipment is set up for it, e.g. {"incline": 3} ([Setup]); one value for all its sets. */
    val setup: JsonObject? = null,
    val sets: List<SSet>,
    /**
     * Swap exercise: the template's exercise this one is done instead of, kept through further
     * swaps (A → B → C is still from A). Null when not swapped.
     */
    val swappedFrom: String? = null,
    /** The swap replaces [swappedFrom] in the template from now on ("Keep this swap"). */
    val keepSwap: Boolean = false,
    /** The rarely filled fields ([rareFields]) are shown though they are empty. */
    val showAllFields: Boolean = false,
) {
    /** Fields only filled in while training, and seldom (rpm, /500m, kcal, bpm), when it has others. */
    val rareFields: List<Field>
        get() = fields.filter { !it.planned && it != Field.Bodyweight }.takeIf { fields.any(Field::planned) }.orEmpty()

    /** The rare fields not shown: none has a value in any set, and they were not asked for. */
    val hiddenFields: List<Field>
        get() = if (showAllFields) emptyList() else rareFields.filter { f -> sets.all { (it.values[f] ?: 0.0) == 0.0 } }
}

@Serializable
data class SSet(
    val id: Long,
    val values: SetValues = SetValues(),
    val warmup: Boolean = false,
    val max: Boolean = false,
    val fail: Boolean = false,
    val comment: String? = null,
    /** When the set was ticked, epoch ms; null = not done. */
    val checkedAt: Long? = null,
    /** An EMOM set the user unticked: the EMOM timer does not tick it again. */
    val autoTickSuppressed: Boolean = false,
    /**
     * Added during the workout (+ Set, + Warm-up, a round, an exercise), not planned. Left undone
     * it is dropped at finish; a planned set left undone is skipped and the template keeps it.
     */
    val added: Boolean = false,
) {
    val done: Boolean get() = checkedAt != null
}

/**
 * An EMOM that was started. Its position is always computed from these timestamps: the time it
 * has run is the time since [startedAt], less the pauses ([pausedMs] for finished ones, and the
 * current one if [pausedAt] is set), up to [stoppedAt].
 */
@Serializable
data class EmomRun(
    val startedAt: Long,
    val stoppedAt: Long? = null,
    /** Set while paused. */
    val pausedAt: Long? = null,
    /** The total length of the pauses that have ended. */
    val pausedMs: Long = 0,
    /** The last interval the view moved to by itself; it moves again only when a new one starts. */
    val followed: Int = 0,
) {
    val paused: Boolean get() = pausedAt != null && stoppedAt == null
}

/**
 * A timed set being held, from the ▶ on a set of an exercise logged by time (a plank): a short
 * get-ready, then a countdown from the set's time (or a stopwatch when it has none), and for an
 * exercise done per side the same again after a pause to switch sides. At the end the time is
 * logged and the set ticked ([dev.johboh.workouttracker.domain.session.SessionOps.reconcile]).
 * Timestamps only, like the rest timer, so it survives the app being killed.
 * See [dev.johboh.workouttracker.domain.time.HoldMath].
 */
@Serializable
data class HoldTimer(
    val setId: Long,
    /** When the hold itself starts, after the get-ready (epoch ms). */
    val startsAt: Long,
    /** The time to hold, per side; null: a stopwatch, stopped by hand. */
    val targetMs: Long?,
    /** 2 for an exercise done one side at a time: the second side follows a switch pause. */
    val sides: Int = 1,
    /** A stopwatch's first side, ended by hand (the switch pause and the second side follow). */
    val side1EndedAt: Long? = null,
    /** The rest timer after the set, as the settings were when the hold started. */
    val restMs: Long? = null,
    val autoAdvance: Boolean = true,
)

@Serializable
sealed interface RestTimer {
    val durationMs: Long

    @Serializable @SerialName("running")
    data class Running(val endsAt: Long, override val durationMs: Long) : RestTimer

    @Serializable @SerialName("paused")
    data class Paused(val remainingMs: Long, override val durationMs: Long) : RestTimer
}

/** A set's values. Time is held as seconds and written as "HH:MM:SS". */
@Serializable
data class SetValues(
    val weight: Double? = null,
    val reps: Int? = null,
    val extraWeight: Double? = null,
    val distanceKM: Double? = null,
    val distanceM: Double? = null,
    val timeSec: Int? = null,
    val rpm: Double? = null,
    val timePer500: Double? = null,
    val calories: Double? = null,
    val heartRate: Double? = null,
) {
    /** The value of [field]; time in seconds. Bodyweight is not per set and is always null here. */
    operator fun get(field: Field): Double? = when (field) {
        Field.Weight -> weight
        Field.Bodyweight -> null
        Field.ExtraWeight -> extraWeight
        Field.DistanceKM -> distanceKM
        Field.DistanceM -> distanceM
        Field.Reps -> reps?.toDouble()
        Field.Rpm -> rpm
        Field.TimePer500 -> timePer500
        Field.Calories -> calories
        Field.HeartRate -> heartRate
        Field.Time -> timeSec?.toDouble()
    }

    /** A copy with [field] set to [value]; reps and time are rounded to whole numbers. */
    fun with(field: Field, value: Double?): SetValues = when (field) {
        Field.Weight -> copy(weight = value)
        Field.Bodyweight -> this
        Field.ExtraWeight -> copy(extraWeight = value)
        Field.DistanceKM -> copy(distanceKM = value)
        Field.DistanceM -> copy(distanceM = value)
        Field.Reps -> copy(reps = value?.roundToInt())
        Field.Rpm -> copy(rpm = value)
        Field.TimePer500 -> copy(timePer500 = value)
        Field.Calories -> copy(calories = value)
        Field.HeartRate -> copy(heartRate = value)
        Field.Time -> copy(timeSec = value?.roundToInt())
    }

    /** Without what only a done set has (rpm, /500m, kcal, bpm): for a set still to do. */
    fun planned(): SetValues = copy(rpm = null, timePer500 = null, calories = null, heartRate = null)
}

package dev.johboh.workouttracker.domain.model

/**
 * How an exercise's numbers are logged, from the library (GET /exercises).
 *
 * @property perSide done one side at a time: the reps are for one side (one-legged calf raise,
 *   dumbbell row).
 * @property perHand a dumbbell or kettlebell in each hand: the weight is for one of them.
 * @property barKg loaded with plates on both sides of a bar, and this is the usual bar for it (a
 *   suggestion; the user picks the bar actually used). Null: not loaded that way.
 * @property setup the [Setup] keys the exercise has, e.g. ["incline"] for an incline bench, ["damper"] for a rower.
 * @property timed logged by time and not reps (a side plank): "per side" is its time, not reps.
 */
data class HowLogged(
    val perSide: Boolean = false,
    val perHand: Boolean = false,
    val barKg: Double? = null,
    val setup: List<String> = emptyList(),
    val timed: Boolean = false,
) {
    /** Done on a bench whose incline is set by notch. */
    val incline: Boolean get() = Setup.INCLINE in setup

    /** The [Setup] kinds the library gives it, in [Setup.KINDS] order (unknown keys left out). */
    val setupKinds: List<Setup.Kind> get() = Setup.KINDS.filter { it.key in setup }

    /** The line under the exercise's name, or null when the numbers are plain totals. */
    val subtitle: String?
        get() = when {
            perHand && perSide -> "Weight per hand · ${if (timed) "time" else "reps"} per side"
            perHand -> "Weight per hand"
            perSide -> if (timed) "Time per side" else "Reps per side"
            else -> null
        }

    /** What [field]'s number counts, when it is per hand or side ("kg per hand"); else null. */
    fun per(field: Field): String? = when {
        field == Field.Weight && perHand -> "per hand"
        field == Field.Reps && perSide -> "per side"
        else -> null
    }

    companion object {
        /** Logged by time and not reps, from the library's columns ("time", no "reps"). */
        fun timed(columns: List<String>?): Boolean = columns != null && "time" in columns && "reps" !in columns

        /** The barbell's usual bar when the user has chosen none and the library suggests none. */
        const val DEFAULT_BAR_KG = 20.0

        /** The bar to start from: the user's last choice for the exercise, else [usual], else 20 kg. */
        fun startingBar(chosen: Double?, usual: Double?): Double = chosen ?: usual ?: DEFAULT_BAR_KG
    }
}

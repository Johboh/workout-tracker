package dev.johboh.workouttracker.domain.rower

import dev.johboh.workouttracker.domain.model.Field

/** The machines Concept2 makes. All have the same monitor ([Pm5]), but not the same words, nor the same pace. */
enum class Erg(
    /** In a sentence: "Use the rower here". */
    val short: String,
    val title: String,
    /** "Did you row it now?" */
    val verb: String,
    /** "ready, start rowing" */
    val doing: String,
    /** The distance its monitor shows the pace for. */
    val paceM: Int,
    /** What the monitor's stroke rate is called. */
    val rate: String,
) {
    Row("rower", "Rowing machine", "row", "rowing", 500, "spm"),
    Ski("Ski Erg", "Ski Erg", "ski", "skiing", 500, "spm"),
    Bike("Bike Erg", "Bike Erg", "ride", "cycling", 1000, "rpm"),
    ;

    companion object {
        private val ski = Regex("""\bski[\s-]?erg""", RegexOption.IGNORE_CASE)
        private val bike = Regex("""\bbike[\s-]?erg""", RegexOption.IGNORE_CASE)

        /**
         * The machine an exercise is done on, null when it is none of them. A Ski Erg and a Bike Erg are known by
         * their names: other bikes have the same fields. Whatever else has a pace per 500 m is a rower.
         */
        fun of(name: String, fields: List<Field>): Erg? = when {
            Field.DistanceKM !in fields && Field.DistanceM !in fields && Field.Time !in fields -> null
            bike.containsMatchIn(name) -> Bike
            ski.containsMatchIn(name) -> Ski
            Field.TimePer500 in fields -> Row
            else -> null
        }
    }
}

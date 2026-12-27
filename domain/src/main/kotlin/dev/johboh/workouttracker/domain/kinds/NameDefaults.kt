package dev.johboh.workouttracker.domain.kinds

import dev.johboh.workouttracker.domain.model.Setup

/** How an exercise known only by its name is done, by the server's rules (analytics.py). */
data class NameDefaults(val perSide: Boolean, val perHand: Boolean, val setup: List<String>) {
    companion object {
        private val ONE_SIDE = Regex("one-arm|one-handed|one-legged|single leg|single-leg|single arm|single-arm", RegexOption.IGNORE_CASE)
        private val IN_HAND = Regex("dumbbell|kettlebell", RegexOption.IGNORE_CASE)
        private val INCLINE = Regex("""\b(incline|decline)\b""", RegexOption.IGNORE_CASE)
        private val NO_BENCH = Regex("push-up|machine chest press", RegexOption.IGNORE_CASE)
        private val ROWER = Regex("""\browing \(machine\)|\browing machine\b|\brower\b|\bergometer\b""", RegexOption.IGNORE_CASE)

        fun of(name: String): NameDefaults {
            val oneSide = ONE_SIDE.containsMatchIn(name)
            return NameDefaults(
                perSide = oneSide,
                perHand = !oneSide && IN_HAND.containsMatchIn(name),
                setup = when {
                    INCLINE.containsMatchIn(name) && !NO_BENCH.containsMatchIn(name) -> listOf(Setup.INCLINE)
                    ROWER.containsMatchIn(name) -> listOf(Setup.DAMPER)
                    else -> emptyList()
                },
            )
        }
    }
}

package dev.johboh.workouttracker.domain.session

/**
 * Warm-up sets before the first working set: on a barbell the empty bar for [BAR_REPS], then about
 * 40, 60 and 80 % of the working weight for falling reps ([STEPS]). The weights go in steps of
 * [STEP_KG] above the bar (1.25 kg a side, which the plates always make), or from zero without one.
 * A step that comes out no heavier than the one before, or not lighter than the working weight,
 * is left out, so a light working weight gets fewer warm-ups.
 */
object Warmups {
    const val BAR_REPS = 10
    const val STEP_KG = 2.5

    /** After the bar: the share of the working weight, and the reps. */
    val STEPS = listOf(0.4 to 5, 0.6 to 3, 0.8 to 2)

    data class Set(val weightKg: Double, val reps: Int)

    /** The warm-ups for a working weight of [workKg], on a [barKg] bar (null: not a barbell). */
    fun plan(workKg: Double, barKg: Double?): List<Set> {
        if (workKg <= 0) return emptyList()
        val base = barKg ?: 0.0
        if (workKg <= base + EPS) return emptyList()
        val out = mutableListOf<Set>()
        if (barKg != null) out += Set(barKg, BAR_REPS)
        for ((share, reps) in STEPS) {
            val w = base + Math.round((workKg * share - base) / STEP_KG) * STEP_KG
            val last = out.lastOrNull()?.weightKg ?: 0.0
            if (w <= last + EPS || w >= workKg - EPS) continue
            out += Set(w, reps)
        }
        return out
    }

    private const val EPS = 1e-9
}

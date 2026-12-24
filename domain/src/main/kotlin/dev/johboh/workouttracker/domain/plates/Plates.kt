package dev.johboh.workouttracker.domain.plates

/**
 * What to put on each side of a barbell. The bar weighs [BAR_KG] unless told otherwise; the plates are [PLATES_KG],
 * plenty of each except the rare 0.5 kg (one per side).
 *
 * With no earlier set the fewest plates are used. After an earlier set the loading that changes
 * the fewest plates from the one on the bar is chosen (plates taken off plus put on), so going
 * from 35 kg (5 + 2.5) to 37.5 kg adds 1.25 rather than rebuilding the side. To keep the stack
 * from growing silly, a side never holds more than one plate more than the fewest possible.
 * Ties go to fewer rare plates, then fewer plates, then heavier plates nearer the bar.
 */
object Plates {
    const val BAR_KG = 20.0

    /** Bars to choose from on the pad; [BAR_KG] is the default. */
    val BARS_KG = listOf(7.5, 10.0, 12.5, 15.0, 17.5, 20.0, 22.0, 25.0)
    val PLATES_KG = listOf(25.0, 20.0, 15.0, 10.0, 5.0, 2.5, 1.25, 0.5)

    // Quarter kilos, so the arithmetic is exact.
    private val UNITS = intArrayOf(100, 80, 60, 40, 20, 10, 5, 2)
    private val MAX_PER_SIDE = intArrayOf(8, 8, 8, 8, 8, 8, 8, 1)
    private const val RARE = 7 // index of 0.5 kg

    /**
     * The plan for one weight.
     * @property weightKg what the bar then weighs: the target, or the nearest weight these plates
     *   make when the target cannot be made exactly ([exact] false).
     * @property perSide the plates on one side, heaviest (nearest the bar) first; empty = just the bar.
     * @property add plates to put on each side, compared with the earlier set; [remove] to take off.
     */
    data class Plan(
        val weightKg: Double,
        val exact: Boolean,
        val perSide: List<Double>,
        val add: List<Double>,
        val remove: List<Double>,
    ) {
        val same: Boolean get() = add.isEmpty() && remove.isEmpty()
    }

    /**
     * The plates for [targetKg] on a [barKg] bar after an earlier set loaded with [previous] (per
     * side), or null when the target is lighter than the bar.
     */
    fun plan(targetKg: Double, previous: List<Double>? = null, barKg: Double = BAR_KG): Plan? {
        if (targetKg < barKg - 1e-9) return null
        val wanted = Math.round((targetKg - barKg) / 2 * 4).toInt()
        val prev = previous?.let(::counts)
        // The nearest side weight that can be made; on a tie the lighter one.
        var side = -1
        var best: IntArray? = null
        for (d in 0..wanted + 100) {
            for (s in listOf(wanted - d, wanted + d).distinct()) {
                if (s < 0) continue
                val found = choose(s, prev)
                if (found != null) { side = s; best = found; break }
            }
            if (best != null) break
        }
        val chosen = best ?: return null
        val perSide = expand(chosen)
        val add = mutableListOf<Double>()
        val remove = mutableListOf<Double>()
        if (prev != null) {
            for (i in UNITS.indices) {
                val diff = chosen[i] - prev[i]
                repeat(maxOf(diff, 0)) { add += PLATES_KG[i] }
                repeat(maxOf(-diff, 0)) { remove += PLATES_KG[i] }
            }
        } else {
            add += perSide
        }
        val weight = barKg + side * 2 / 4.0
        return Plan(weight, exact = side == wanted && Math.abs(weight - targetKg) < 1e-9, perSide = perSide, add = add, remove = remove)
    }

    /**
     * The loading of each set in turn, each chosen against the one before it (the bar as it was
     * left); null where a set has no weight or is lighter than the bar, which leaves the bar as it was.
     */
    fun sequence(weightsKg: List<Double?>, barKg: Double = BAR_KG): List<Plan?> {
        var onBar: List<Double>? = null
        return weightsKg.map { w ->
            val p = w?.let { plan(it, onBar, barKg) }
            if (p != null) onBar = p.perSide
            p
        }
    }

    /** The best way to make [side] quarter kilos per side, as counts per plate, or null if none. */
    private fun choose(side: Int, prev: IntArray?): IntArray? {
        val all = mutableListOf<IntArray>()
        collect(side, 0, IntArray(UNITS.size), all)
        if (all.isEmpty()) return null
        val fewest = all.minOf { it.sum() }
        return all.filter { it.sum() <= fewest + 1 }.minWithOrNull(
            compareBy<IntArray>(
                { if (prev == null) 0 else changes(prev, it) },
                { it[RARE] },
                { it.sum() },
            ).thenComparator { a, b ->
                // Heavier plates first: compare the counts from the heaviest plate down.
                for (i in UNITS.indices) if (a[i] != b[i]) return@thenComparator b[i] - a[i]
                0
            },
        )
    }

    private fun collect(left: Int, i: Int, counts: IntArray, out: MutableList<IntArray>) {
        if (left == 0) { out += counts.copyOf(); return }
        if (i == UNITS.size) return
        val most = minOf(MAX_PER_SIDE[i], left / UNITS[i])
        for (n in most downTo 0) {
            counts[i] = n
            collect(left - n * UNITS[i], i + 1, counts, out)
        }
        counts[i] = 0
    }

    private fun changes(a: IntArray, b: IntArray): Int = UNITS.indices.sumOf { Math.abs(a[it] - b[it]) }

    private fun counts(perSide: List<Double>): IntArray {
        val c = IntArray(UNITS.size)
        for (p in perSide) {
            val i = PLATES_KG.indexOfFirst { Math.abs(it - p) < 1e-9 }
            if (i >= 0) c[i]++
        }
        return c
    }

    private fun expand(c: IntArray): List<Double> = UNITS.indices.flatMap { i -> List(c[i]) { PLATES_KG[i] } }
}

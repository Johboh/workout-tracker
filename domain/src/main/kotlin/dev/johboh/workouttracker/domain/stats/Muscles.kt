package dev.johboh.workouttracker.domain.stats

import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.Template

/**
 * "Muscles worked" for a workout that is not on the server yet (in progress, or saved but not
 * uploaded). The same rules as the server's `GET /workouts/{key}/muscles`:
 *
 * - Exercises counts every exercise, cardio and mobility included.
 * - Sets, reps, volume, heaviest and average count only strength exercises' working sets.
 * - A set's load is its weight, else its extra weight (a weighted dead bug or pull-up).
 * - Volume is load × reps × the exercise's volume factor (2 for per-hand weights).
 * - Heaviest is the largest load; average is volume ÷ reps.
 * - Muscles: strength and cardio exercises each give a figure; mobility is not drawn. A muscle is
 *   only "secondary" when no exercise of that kind works it as primary.
 */
object Muscles {
    /** What the library says about an exercise; null when it is not in the library. */
    data class Info(
        /** strength, cardio or mobility */
        val type: String?,
        val primary: List<String>,
        val secondary: List<String>,
        val volumeFactor: Int = 1,
    )

    /** One set, as far as these numbers are concerned. */
    data class SetFacts(
        val exercise: String,
        val warmup: Boolean,
        val weight: Double?,
        val reps: Int?,
        val extraWeight: Double? = null,
    ) {
        val load: Double? get() = weight ?: extraWeight
    }

    data class Group(val primary: List<String>, val secondary: List<String>) {
        val isEmpty: Boolean get() = primary.isEmpty() && secondary.isEmpty()
    }

    data class Totals(
        val exercises: Int,
        val sets: Int,
        val reps: Int,
        val volumeKg: Double,
        val heaviestKg: Double?,
        val averageKg: Double?,
    )

    data class Worked(
        val strength: Group,
        /** Null when there is no cardio exercise. */
        val cardio: Group?,
        val totals: Totals,
        /** Exercises the library does not know: not drawn. */
        val notInLibrary: List<String>,
    )

    fun of(sets: List<SetFacts>, info: (String) -> Info?): Worked {
        val names = sets.map { it.exercise }.distinct()
        val known = names.associateWith(info)

        fun group(type: String): Group? {
            val exercises = names.filter { known[it]?.type == type }
            if (exercises.isEmpty()) return null
            val primary = exercises.flatMap { known.getValue(it)!!.primary }.distinct()
            val secondary = exercises.flatMap { known.getValue(it)!!.secondary }.distinct().filterNot { it in primary }
            return Group(primary, secondary)
        }

        val working = sets.filter { !it.warmup && known[it.exercise]?.type == STRENGTH }
        val reps = working.sumOf { it.reps ?: 0 }
        val volume = working.sumOf { (it.load ?: 0.0) * (it.reps ?: 0) * (known[it.exercise]?.volumeFactor ?: 1) }
        val heaviest = working.mapNotNull { it.load }.maxOrNull()
        return Worked(
            strength = group(STRENGTH) ?: Group(emptyList(), emptyList()),
            cardio = group(CARDIO),
            totals = Totals(
                exercises = names.size,
                sets = working.size,
                reps = reps,
                volumeKg = volume,
                heaviestKg = heaviest,
                averageKg = if (heaviest != null && reps > 0) volume / reps else null,
            ),
            notInLibrary = names.filter { known[it] == null },
        )
    }

    fun facts(entries: List<Entry>): List<SetFacts> =
        entries.map { SetFacts(it.exercise, it.warmup, it.weight, it.reps, it.extraWeight) }

    /** A template's planned sets, every one of them. */
    fun facts(template: Template): List<SetFacts> =
        template.blocks.flatMap { b -> b.exercises.flatMap { e -> e.sets.map { SetFacts(e.exercise, it.warmup, it.weight, it.reps, it.extraWeight) } } }

    /** A workout in progress: the sets done so far, as they would be logged; [all]: every set, done or not. */
    fun facts(session: Session, all: Boolean = false): List<SetFacts> =
        session.blocks.flatMap { b ->
            b.exercises.flatMap { e ->
                e.sets.filter { all || it.done }.map { SetFacts(e.name, it.warmup, it.values.weight, it.values.reps, it.values.extraWeight) }
            }
        }

    const val STRENGTH = "strength"
    const val CARDIO = "cardio"
    const val MOBILITY = "mobility"
}

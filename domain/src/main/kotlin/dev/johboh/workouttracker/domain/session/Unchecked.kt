package dev.johboh.workouttracker.domain.session

import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.Session

/**
 * "Forgot to check these off?" at finish: the sets not done, one line per exercise ("Squat · set
 * 3", "Plank · all 3 sets", "Bench Press · sets 2 and 3"; rounds in a circuit or EMOM).
 */
object Unchecked {

    fun lines(s: Session): List<String> = s.blocks.flatMap { b ->
        val unit = if (b.type == BlockType.Exercise) "set" else "round"
        b.exercises.mapNotNull { e ->
            val open = e.sets.withIndex().filter { !it.value.done }.map { it.index + 1 }
            when {
                open.isEmpty() -> null
                open.size == e.sets.size && open.size > 1 -> "${e.name} · all ${open.size} ${unit}s"
                open.size == 1 -> "${e.name} · $unit ${open.single()}"
                else -> "${e.name} · ${unit}s ${open.dropLast(1).joinToString(", ")} and ${open.last()}"
            }
        }
    }

    /** Some set not done was planned (not added during the workout): the template keeps it. */
    fun anyPlanned(s: Session): Boolean = s.sets.any { !it.done && !it.added }
}

package dev.johboh.workouttracker.domain.template

import dev.johboh.workouttracker.domain.format.TimeCodec
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.Template

/**
 * The server's template rules. Unknown keys cannot occur: the model has none. Returns the problems;
 * empty means valid.
 */
object TemplateValidator {

    fun validate(t: Template): List<String> {
        val problems = mutableListOf<String>()
        if (t.name.isBlank()) problems += "The workout needs a name"
        if (t.blocks.isEmpty()) problems += "Add at least one exercise"
        t.blocks.forEachIndexed { bi, b ->
            val where = "Block ${bi + 1}"
            when (b.type) {
                BlockType.Exercise -> {
                    if (b.exercises.size != 1) problems += "$where: an exercise block has exactly one exercise"
                    if (b.rounds != null) problems += "$where: an exercise block has no rounds"
                    if (b.intervalSeconds != null) problems += "$where: an exercise block has no interval"
                }
                BlockType.Circuit, BlockType.Emom -> {
                    val rounds = b.rounds
                    if (rounds == null || rounds < 1) problems += "$where: needs at least one round"
                    if (b.exercises.isEmpty()) problems += "$where: needs at least one exercise"
                    b.exercises.forEach { e ->
                        if (rounds != null && e.sets.size != rounds) {
                            problems += "$where: ${e.exercise} has ${e.sets.size} sets for $rounds rounds"
                        }
                    }
                    if (b.type == BlockType.Emom && (b.intervalSeconds ?: 0) < 1) {
                        problems += "$where: an EMOM needs an interval of at least 1 s"
                    }
                    if (b.type == BlockType.Circuit && b.intervalSeconds != null) {
                        problems += "$where: a circuit has no interval"
                    }
                }
            }
            b.exercises.forEach { e ->
                if (e.exercise.isBlank()) problems += "$where: an exercise has no name"
                if (e.sets.isEmpty()) problems += "$where: ${e.exercise} needs at least one set"
                e.sets.forEach { s ->
                    if (s.time != null && !TimeCodec.isValid(s.time)) problems += "$where: ${e.exercise}: time must be HH:MM:SS"
                    val numbers = listOf(s.weight, s.extraWeight, s.distanceKM, s.distanceM)
                    if (numbers.any { it != null && !it.isFinite() }) problems += "$where: ${e.exercise}: a value is not a number"
                }
            }
        }
        return problems
    }
}

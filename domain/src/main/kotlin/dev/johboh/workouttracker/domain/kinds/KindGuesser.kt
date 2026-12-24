package dev.johboh.workouttracker.domain.kinds

import dev.johboh.workouttracker.domain.model.ExerciseKind
import dev.johboh.workouttracker.domain.model.Field

/**
 * The input fields of an exercise: the server's `fields` when it knows them, else the user's local
 * choice, else a guess from the type and the name.
 */
object KindGuesser {
    private val DISTANCE = Regex("""\bCarry\b|\bWalk\b|\(distance""", RegexOption.IGNORE_CASE)
    private val HOLD = Regex("""\bPlank\b|\bHold\b|\bHang\b""", RegexOption.IGNORE_CASE)
    private val BODYWEIGHT = Regex(
        """Push-Up|Pull-Up|Chin-Up|\bDips?\b|\bRaises?\b|\bCrunch(es)?\b|\(Bodyweight\)""",
        RegexOption.IGNORE_CASE,
    )

    fun guess(name: String, type: String?): ExerciseKind = when {
        type == "cardio" -> ExerciseKind.Cardio
        DISTANCE.containsMatchIn(name) -> ExerciseKind.WeightDistance
        HOLD.containsMatchIn(name) -> ExerciseKind.BodyweightTime
        BODYWEIGHT.containsMatchIn(name) -> ExerciseKind.BodyweightReps
        else -> ExerciseKind.WeightReps
    }

    fun fields(name: String, type: String?, serverFields: List<String>?, override: List<Field>?): List<Field> =
        Field.parseColumns(serverFields) ?: override?.sorted()?.takeIf { it.isNotEmpty() } ?: guess(name, type).fields.sorted()
}

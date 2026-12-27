package dev.johboh.workouttracker.data.repo

import dev.johboh.workouttracker.domain.model.Field

/** What the user fills in for an exercise of their own. */
data class OwnExercise(
    val name: String,
    /** strength, cardio or mobility */
    val type: String,
    val fields: List<Field>,
    val equipment: String? = null,
    val primaryMuscles: List<String> = emptyList(),
    val secondaryMuscles: List<String> = emptyList(),
    val perSide: Boolean = false,
    val perHand: Boolean = false,
) {
    companion object {
        val TYPES = listOf("strength", "cardio", "mobility")
        val EQUIPMENT = listOf("barbell", "dumbbell", "kettlebell", "cable", "machine", "bodyweight", "band", "other")
    }
}

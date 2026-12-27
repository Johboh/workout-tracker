package dev.johboh.workouttracker.data.library

import dev.johboh.workouttracker.data.net.ApiClient
import dev.johboh.workouttracker.data.net.ExerciseDto
import dev.johboh.workouttracker.data.net.LocalizedDto
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The exercises as one file (library/publish.py in the server's repository): inside the app, and on
 * GitHub for newer ones.
 */
@Serializable
data class LibraryFile(
    val format: Int,
    /** When the exercises were last changed, in seconds: a later file has a higher one. */
    val version: Long,
    /** The muscle groups, each with its muscles. */
    val groups: Map<String, List<String>>,
    val exercises: List<LibraryExercise>,
) {
    /** The exercises in the form the server sends them. */
    fun toDtos(): List<ExerciseDto> {
        val names = exercises.associate { it.id to it.name }
        return exercises.map { it.toDto(names, groups) }
    }

    /** Why it cannot be used, or null: a file that is not whole must never replace one that is. */
    fun problem(): String? = when {
        format != FORMAT -> "it is made for another version of the app"
        exercises.size < FEWEST -> "it has only ${exercises.size} exercises"
        exercises.any { it.id.isBlank() || it.name.isBlank() || it.fields.isEmpty() || it.primaryMuscles.isEmpty() } -> "an exercise in it is not complete"
        exercises.distinctBy { it.id }.size != exercises.size || exercises.distinctBy { it.name.lowercase() }.size != exercises.size -> "an exercise is in it twice"
        else -> null
    }

    companion object {
        const val FORMAT = 1
        private const val FEWEST = 300

        fun parse(text: String): LibraryFile = ApiClient.responseJson.decodeFromString(serializer(), text)
    }
}

@Serializable
data class LibraryExercise(
    val id: String,
    val name: String,
    val aliases: List<String> = emptyList(),
    /** What it was called in earlier versions of the file. */
    @SerialName("former_names") val formerNames: List<String> = emptyList(),
    val type: String,
    val equipment: String? = null,
    @SerialName("primary_muscles") val primaryMuscles: List<String>,
    @SerialName("secondary_muscles") val secondaryMuscles: List<String> = emptyList(),
    val fields: List<String>,
    @SerialName("per_side") val perSide: Boolean = false,
    @SerialName("per_hand") val perHand: Boolean = false,
    @SerialName("bar_kg") val barKg: Double? = null,
    val setup: List<String> = emptyList(),
    /** Ids. */
    val similar: List<String> = emptyList(),
    val steps: List<String> = emptyList(),
    val comment: String? = null,
) {
    /** As the server's exercise_library.py makes it: [names] by id, and the [groups] of its muscles. */
    fun toDto(names: Map<String, String>, groups: Map<String, List<String>>): ExerciseDto {
        val muscles = groupsOf(primaryMuscles, groups)
        return ExerciseDto(
            name = name,
            id = id,
            type = type,
            categories = categoriesOf(type, muscles),
            muscles = muscles,
            primaryMuscles = primaryMuscles,
            secondaryMuscles = secondaryMuscles,
            equipment = equipment,
            perSide = perSide,
            perHand = perHand,
            barKg = barKg,
            setup = setup,
            fields = fields,
            volumeFactor = volumeFactor(perSide, perHand),
            similar = similar.mapNotNull(names::get),
            steps = steps,
            comment = comment?.let { LocalizedDto(it) },
            aliases = aliases,
            formerNames = formerNames,
        )
    }

    companion object {
        /** The groups of the [muscles], in the muscles' order. */
        fun groupsOf(muscles: List<String>, groups: Map<String, List<String>>): List<String> =
            muscles.mapNotNull { m -> groups.entries.firstOrNull { m in it.value }?.key }.distinct()

        fun categoriesOf(type: String?, groups: List<String>): List<String> = when (type) {
            "cardio" -> listOf("Cardio")
            "mobility" -> listOf("Mobility & Activation")
            else -> groups
        }

        /** How many times the logged kg x reps was moved: weights are per hand, reps per side. */
        fun volumeFactor(perSide: Boolean, perHand: Boolean): Int = (if (perHand) 2 else 1) * (if (perSide) 2 else 1)
    }
}

/** What is said on GitHub about the newest file (latest-1.json). */
@Serializable
data class LatestLibrary(val format: Int, val version: Long, val file: String, val count: Int, val bytes: Long, val sha256: String)

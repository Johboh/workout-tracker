package dev.johboh.workouttracker.data.transfer

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/** `POST /import/preview`: what an import of the file would do. Its lists hold at most 100 each. */
@Serializable
data class ImportPlanDto(
    val filename: String? = null,
    val workouts: Int = 0,
    val sets: Int = 0,
    val from: String? = null,
    val to: String? = null,
    val counts: Counts = Counts(),
    val new: List<FileWorkout> = emptyList(),
    val different: List<FileWorkout> = emptyList(),
    val overlap: List<FileWorkout> = emptyList(),
    val unreadable: List<BadLine> = emptyList(),
    val notes: List<String> = emptyList(),
    val matched: List<Match> = emptyList(),
    val unknown: List<UnknownExercise> = emptyList(),
) {
    /**
     * [same]: here already with the same sets; [different]: with others, never changed; [overlap]:
     * at the same time as one that is here.
     */
    @Serializable
    data class Counts(
        val new: Int = 0,
        @SerialName("new_sets") val newSets: Int = 0,
        val same: Int = 0,
        val different: Int = 0,
        val overlap: Int = 0,
        val unreadable: Int = 0,
        @SerialName("unreadable_lines") val unreadableLines: Int = 0,
    )

    /** [other]: the workout that is here at the same time (overlap only). */
    @Serializable
    data class FileWorkout(val start: Long, val name: String, val sets: Int = 0, val other: Other? = null) {
        @Serializable
        data class Other(val start: Long, val name: String)
    }

    @Serializable
    data class BadLine(val line: Int, val message: String)

    @Serializable
    data class Match(val name: String, val to: String)

    /** An exercise the library does not have. [default] is one of the decisions of [ExerciseChoice]. */
    @Serializable
    data class UnknownExercise(
        val name: String,
        val sets: Int = 0,
        val workouts: Int = 0,
        val suggestions: List<String> = emptyList(),
        @SerialName("can_create") val canCreate: Boolean = false,
        @SerialName("only_in_overlapping") val onlyInOverlapping: Boolean = false,
        val default: Decision = Decision(),
    )

    @Serializable
    data class Decision(val to: String? = null, val create: Boolean = false, val skip: Boolean = false) {
        fun choice(): ExerciseChoice = if (to != null) ExerciseChoice.As(to) else if (create) ExerciseChoice.Create else ExerciseChoice.LeaveOut
    }
}

/** What an exercise the library does not have becomes. */
sealed interface ExerciseChoice {
    /** One the library has. */
    data class As(val name: String) : ExerciseChoice

    /** A new one of the user's own, with the file's name. */
    data object Create : ExerciseChoice

    /** Its sets are not imported. */
    data object LeaveOut : ExerciseChoice

    fun json(): JsonObject = buildJsonObject {
        when (val c = this@ExerciseChoice) {
            is As -> put("to", JsonPrimitive(c.name))
            Create -> put("create", JsonPrimitive(true))
            LeaveOut -> put("skip", JsonPrimitive(true))
        }
    }
}

/** `POST /import`: what was imported. */
@Serializable
data class ImportDoneDto(
    val id: Long,
    val workouts: Int = 0,
    val sets: Int = 0,
    @SerialName("skipped_sets") val skippedSets: Int = 0,
    @SerialName("created_exercises") val createdExercises: List<String> = emptyList(),
)

@Serializable
data class ImportsDto(val imports: List<PastImportDto> = emptyList())

/** An import done before. [left]: how many of its [workouts] an undo would delete. */
@Serializable
data class PastImportDto(
    val id: Long,
    val filename: String? = null,
    @SerialName("created_at") val createdAt: String,
    @SerialName("undone_at") val undoneAt: String? = null,
    val left: Int = 0,
    val workouts: Int = 0,
)

@Serializable
data class ImportUndoneDto(val workouts: Int = 0, val kept: Int = 0)

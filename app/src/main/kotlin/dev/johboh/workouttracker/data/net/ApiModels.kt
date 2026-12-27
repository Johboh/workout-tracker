package dev.johboh.workouttracker.data.net

import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.TBlock
import dev.johboh.workouttracker.domain.model.Template
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// The server's responses. Unknown keys are ignored, so server additions never break
// the app.

@Serializable
data class HealthDto(
    val ok: Boolean = false,
    val time: String? = null,
    /** Which data it has, whatever its address; null before 0.3.0. */
    val id: String? = null,
)

@Serializable
data class ExercisesDto(val count: Int = 0, val exercises: List<ExerciseDto> = emptyList())

@Serializable
data class ExerciseDto(
    val name: String,
    val id: String? = null,
    /** strength, cardio or mobility */
    val type: String? = null,
    /** Old variants: hidden from the picker, but still known by name. */
    val deprecated: Boolean = false,
    val categories: List<String> = emptyList(),
    val muscles: List<String> = emptyList(),
    @SerialName("primary_muscles") val primaryMuscles: List<String> = emptyList(),
    @SerialName("secondary_muscles") val secondaryMuscles: List<String> = emptyList(),
    /** barbell, dumbbell, machine, kettlebell, bodyweight, band, cable, other, or null. */
    val equipment: String? = null,
    /** Done one side at a time: reps are for one side. Volume already follows volume_factor. */
    @SerialName("per_side") val perSide: Boolean = false,
    /** A dumbbell or kettlebell in each hand: the weight is for one of them. */
    @SerialName("per_hand") val perHand: Boolean = false,
    /** Loaded with plates on both sides of a bar, and the usual bar for it; null: not loaded that way. */
    @SerialName("bar_kg") val barKg: Double? = null,
    /** The user's own note about the exercise, written on the web page. */
    val note: String? = null,
    /** How its equipment is set up, by key: [] or ["incline"] (a bench set by notch). */
    val setup: List<String> = emptyList(),
    @SerialName("logged_workouts") val loggedWorkouts: Int? = null,
    val present: Boolean = true,
    /** The library's input columns. */
    val fields: List<String>? = null,
    /** The columns of the user's logged sets, or null if never logged. Wins over [fields]. */
    @SerialName("logged_fields") val loggedFields: List<String>? = null,
    /** Inputs with no export column (height, assistingWeight, …): shown, never saved. */
    @SerialName("unsupported_fields") val unsupportedFields: List<String> = emptyList(),
    @SerialName("volume_factor") val volumeFactor: Int = 1,
    val similar: List<String> = emptyList(),
    /** How to do it, step by step: shown as a numbered list. */
    val steps: List<String> = emptyList(),
    /** What it is for and what to watch out for: shown under the steps. */
    val comment: LocalizedDto? = null,
    val media: List<MediaDto> = emptyList(),
    /** YouTube videos the user linked on the web page: shown as links, never embedded. */
    val youtube: List<YoutubeDto> = emptyList(),
    /**
     * The fields the user changed on the web page, each with its imported or default value; null
     * when nothing was edited. An edited `fields` wins over [loggedFields].
     */
    val edited: Map<String, kotlinx.serialization.json.JsonElement>? = null,
    /** An exercise the user created (POST /exercises/{key}/variant); its id is "custom-…". */
    val custom: Boolean = false,
    @SerialName("variant_of") val variantOf: String? = null,
    /** Other common names for it. */
    val aliases: List<String> = emptyList(),
    /** The names it had before; the server has renamed it in the history and the templates. */
    @SerialName("former_names") val formerNames: List<String> = emptyList(),
)

/**
 * A YouTube video linked to an exercise. [thumb] is the server's copy of the thumbnail (a path on
 * the server, or null), so showing the link sends nothing to Google; only opening it does.
 */
@Serializable
data class YoutubeDto(
    val id: String,
    val title: String? = null,
    val author: String? = null,
    val thumb: String? = null,
) {
    /** The video on YouTube, built from the id (opens in the YouTube app when installed). */
    val watchUrl: String get() = "https://www.youtube.com/watch?v=$id"
}

@Serializable
data class LocalizedDto(val en: String? = null)

/**
 * A video provided by whoever runs the server. [kind]: video, video_woman, gif or gif_woman; [url]:
 * a path on the server, another one when the file is replaced.
 */
@Serializable
data class MediaDto(
    val kind: String,
    val url: String? = null,
    val bytes: Long? = null,
    /** The file's name, e.g. "Side view": what to choose by when there are several. */
    val name: String? = null,
)

@Serializable
data class WorkoutsDto(
    val workouts: List<WorkoutSummaryDto> = emptyList(),
    /** How many the server has; null from an older server, which sends at most [OLD_LIMIT]. */
    val total: Int? = null,
) {
    /** Whether this is every workout there is, so that one missing here was deleted. */
    val complete: Boolean get() = if (total != null) workouts.size >= total else workouts.size < OLD_LIMIT

    companion object {
        const val OLD_LIMIT = 1000
    }
}

@Serializable
data class WorkoutSummaryDto(
    val start: Long,
    val end: Long? = null,
    val name: String,
    /** "app", or where it was imported from, such as "concept2" or "import" (a file). */
    val source: String,
    @SerialName("client_id") val clientId: String? = null,
    val exercises: List<String> = emptyList(),
    val sets: Int = 0,
    /** The template an app workout was started from. */
    @SerialName("template_id") val templateId: String? = null,
    /** Exercises done instead of the template's. */
    val swaps: List<dev.johboh.workouttracker.domain.session.Swap> = emptyList(),
)

@Serializable
data class WorkoutDto(
    val start: Long,
    val end: Long? = null,
    val name: String,
    val source: String,
    @SerialName("client_id") val clientId: String? = null,
    val entries: List<Entry> = emptyList(),
    @SerialName("template_id") val templateId: String? = null,
    val swaps: List<dev.johboh.workouttracker.domain.session.Swap> = emptyList(),
)

@Serializable
data class DataDto(
    val entries: List<Entry> = emptyList(),
    @SerialName("volume_factors") val volumeFactors: Map<String, Int> = emptyMap(),
)

@Serializable
data class BodyweightDto(val bodyweight: Double? = null, val date: String? = null)

@Serializable
data class PutWorkoutDto(
    val saved: Boolean = false,
    val created: Boolean = false,
    val changed: Boolean = false,
    @SerialName("client_id") val clientId: String? = null,
    val start: Long? = null,
    /** What the upload did to the template it came from (carry-over). */
    val template: TemplateCarryOverDto? = null,
)

@Serializable
data class TemplateCarryOverDto(
    val id: String? = null,
    val updated: Boolean = false,
    val rev: Long? = null,
    val mode: String? = null,
    val reason: String? = null,
)

@Serializable
data class DeletedDto(
    val deleted: Boolean = false,
    val rev: Long? = null,
    /** Deleting an uploaded workout took back the carry-over it made to this template. */
    @SerialName("template_reverted") val templateReverted: String? = null,
)

@Serializable
data class ExerciseHistoryDto(val exercise: String? = null, val sessions: List<ExerciseSessionDto> = emptyList())

@Serializable
data class ExerciseSessionDto(val start: Long, val workout: String? = null, val sets: List<Entry> = emptyList())

@Serializable
data class TemplatesDto(val rev: Long = 0, val templates: List<ServerTemplateDto> = emptyList())

/** A stored template: the template JSON plus id, rev and the tombstone flag. */
@Serializable
data class ServerTemplateDto(
    val id: String,
    val rev: Long,
    val deleted: Boolean = false,
    val name: String? = null,
    val note: String? = null,
    val blocks: List<TBlock>? = null,
    val fixed: Boolean = false,
    @SerialName("last_done") val lastDone: String? = null,
    @SerialName("can_undo") val canUndo: Boolean = false,
) {
    /** The template, or null for a tombstone. */
    fun template(): Template? =
        if (deleted || name == null || blocks == null) null
        else Template(name = name, note = note, blocks = blocks, fixed = fixed, lastDone = lastDone, canUndo = canUndo)
}

@Serializable
data class SuggestionsDto(val templates: List<SuggestionDto> = emptyList())

@Serializable
data class SuggestionDto(
    val name: String,
    @SerialName("from_workout_start") val fromWorkoutStart: Long? = null,
    @SerialName("from_date") val fromDate: String? = null,
    val blocks: List<TBlock> = emptyList(),
) {
    fun template() = Template(name = name, blocks = blocks)
}

// The chat ("Ask about your training"): the server runs the model and its data tools; the app
// only sends messages and shows the streamed answer.

@Serializable
data class ChatConfigDto(
    val enabled: Boolean = false,
    val model: String? = null,
    @SerialName("thinking_levels") val thinkingLevels: List<String> = emptyList(),
    @SerialName("default_thinking_level") val defaultThinkingLevel: String? = null,
)

@Serializable
data class ChatSummaryDto(
    val id: String,
    val title: String = "",
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
)

@Serializable
data class ChatsDto(val chats: List<ChatSummaryDto> = emptyList())

@Serializable
data class ChatMessageDto(
    val role: String,
    val text: String = "",
    val tools: List<String> = emptyList(),
    val level: String? = null,
    val error: String? = null,
)

@Serializable
data class ChatDto(
    val id: String,
    val title: String = "",
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
    val messages: List<ChatMessageDto> = emptyList(),
)

@Serializable
data class ChatDeletedDto(val deleted: Boolean = false)

// Body figures: muscles worked, drawn by the server.

@Serializable
data class MuscleGroupDto(
    val primary: List<String> = emptyList(),
    /** Only muscles not also worked as primary. */
    val secondary: List<String> = emptyList(),
)

@Serializable
data class MuscleTotalsDto(
    val exercises: Int = 0,
    val sets: Int = 0,
    val reps: Int = 0,
    @SerialName("volume_kg") val volumeKg: Double = 0.0,
    @SerialName("heaviest_kg") val heaviestKg: Double? = null,
    @SerialName("average_kg") val averageKg: Double? = null,
)

/** Paths of the figures; they carry a version (`v=`), so they can be cached for long. */
@Serializable
data class BodyUrlsDto(val strength: String? = null, val cardio: String? = null)

@Serializable
data class WorkoutMusclesDto(
    val strength: MuscleGroupDto? = null,
    val cardio: MuscleGroupDto? = null,
    val summary: MuscleTotalsDto = MuscleTotalsDto(),
    val body: BodyUrlsDto = BodyUrlsDto(),
    @SerialName("not_in_library") val notInLibrary: List<String> = emptyList(),
)

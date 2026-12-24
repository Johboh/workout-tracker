package dev.johboh.workouttracker.data.swap

import dev.johboh.workouttracker.data.net.ApiClient
import dev.johboh.workouttracker.data.net.ApiResult
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.TSet
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody

/** POST /swap's answer: exercises to do instead, best first. */
@Serializable
data class SwapDto(
    val exercise: String = "",
    val options: List<SwapOptionDto> = emptyList(),
    /** Present when fewer options than asked for fit. */
    val short: JsonElement? = null,
)

@Serializable
data class SwapOptionDto(
    val exercise: String,
    val reason: String = "",
    val plan: String = "",
    /** Planned, in the template set format. */
    val sets: List<TSet> = emptyList(),
    /** "regular", "done_before" or "new". */
    val familiar: String = "regular",
    @SerialName("last_done") val lastDone: String? = null,
    /** One of the user's other workouts has it: offered only when nothing else fits. */
    @SerialName("also_in") val alsoIn: String? = null,
    @SerialName("primary_muscles") val primaryMuscles: List<String> = emptyList(),
    @SerialName("secondary_muscles") val secondaryMuscles: List<String> = emptyList(),
)

/** What POST /swap is asked. The endpoint takes exercise names, not ids. */
data class SwapRequest(
    val exercise: String,
    val templateId: String?,
    /** Every other exercise in the workout. */
    val workout: List<String>,
    /** Show others: every option shown so far. */
    val exclude: List<String> = emptyList(),
    val count: Int = SwapSuggestions.COUNT,
    /** Leave out what was done today or yesterday: a workout being done, not a template being edited. */
    val skipRecent: Boolean = true,
) {
    fun json(): JsonObject = buildJsonObject {
        put("exercise", JsonPrimitive(exercise))
        templateId?.let { put("template_id", JsonPrimitive(it)) }
        put("workout", JsonArray(workout.map(::JsonPrimitive)))
        put("exclude", JsonArray(exclude.map(::JsonPrimitive)))
        put("count", JsonPrimitive(count))
        if (!skipRecent) put("skip_recent", JsonPrimitive(false))
    }

    fun body(): RequestBody = json().toString().toRequestBody("application/json".toMediaType())
}

/** What POST /suggest is asked: exercises to add to a workout or template. The answer is a [SwapDto]. */
data class SuggestRequest(
    /** What the workout has so far. */
    val workout: List<String>,
    val templateId: String?,
    /** Show others: every option shown so far. */
    val exclude: List<String> = emptyList(),
    val count: Int = SwapSuggestions.COUNT,
    /** A workout being done: nothing done today or yesterday. False for a template being edited. */
    val skipRecent: Boolean = true,
) {
    fun json(): JsonObject = buildJsonObject {
        put("workout", JsonArray(workout.map(::JsonPrimitive)))
        templateId?.let { put("template_id", JsonPrimitive(it)) }
        put("exclude", JsonArray(exclude.map(::JsonPrimitive)))
        put("count", JsonPrimitive(count))
        if (!skipRecent) put("skip_recent", JsonPrimitive(false))
    }

    fun body(): RequestBody = json().toString().toRequestBody("application/json".toMediaType())
}

object SwapSuggestions {
    const val COUNT = 3

    /** The request for exercise [exerciseId] of [s], leaving out [shown]. Null if it is not there. */
    fun request(s: Session, exerciseId: Long, shown: List<String> = emptyList(), skipRecent: Boolean = true): SwapRequest? {
        val all = s.blocks.flatMap { it.exercises }
        val ex = all.firstOrNull { it.id == exerciseId } ?: return null
        return SwapRequest(
            exercise = ex.name,
            templateId = s.templateId,
            workout = all.filter { it.id != exerciseId }.map { it.name }.distinct(),
            exclude = shown,
            skipRecent = skipRecent,
        )
    }

    /** An option's planned sets in a line: "1 warm-up, 4 sets of 26 kg × 10". */
    fun setsSummary(sets: List<TSet>): String {
        if (sets.isEmpty()) return "No sets planned"
        val warmups = sets.count { it.warmup }
        val groups = mutableListOf<Pair<String, Int>>()
        for (t in sets.filter { !it.warmup }) {
            val d = describe(t)
            if (groups.lastOrNull()?.first == d) groups[groups.size - 1] = d to groups.last().second + 1 else groups += d to 1
        }
        val parts = groups.map { (d, n) -> if (d.isEmpty()) "$n ${if (n == 1) "set" else "sets"}" else "$n ${if (n == 1) "set" else "sets"} of $d" }
        return (listOfNotNull(if (warmups > 0) "$warmups ${if (warmups == 1) "warm-up" else "warm-ups"}" else null) + parts).joinToString(", ")
    }

    /** One set: "26 kg × 10", "10 reps", "+10 kg × 8", "2 km · 8:00". */
    fun describe(t: TSet): String {
        val load = listOfNotNull(t.weight?.let { "${number(it)} kg" }, t.extraWeight?.let { "+${number(it)} kg" }).joinToString(" ")
        val amount = listOfNotNull(
            t.reps?.let { if (load.isEmpty() && t.distanceKM == null && t.distanceM == null && t.time == null) "$it reps" else "$it" },
            t.distanceKM?.let { "${number(it)} km" },
            t.distanceM?.let { "${number(it)} m" },
            t.time?.let(::shortTime),
        ).joinToString(" · ")
        return listOf(load, amount).filter { it.isNotEmpty() }.joinToString(" × ")
    }

    private fun number(v: Double): String = if (v % 1.0 == 0.0) v.toLong().toString() else v.toString()

    /** "00:08:00" → "8:00", "01:02:03" → "1:02:03". */
    private fun shortTime(t: String): String {
        val p = t.split(':').mapNotNull { it.toIntOrNull() }
        if (p.size != 3) return t
        return if (p[0] > 0) "%d:%02d:%02d".format(p[0], p[1], p[2]) else "%d:%02d".format(p[1], p[2])
    }

    /** "short" as a sentence: the server's text, or one of ours. */
    fun shortText(short: JsonElement?, found: Int): String? = when {
        short == null -> null
        short is JsonPrimitive && short.isString -> short.content
        short is JsonPrimitive && short.content == "null" -> null
        found == 0 -> "Nothing else fits."
        else -> "Only $found ${if (found == 1) "option fits" else "options fit"}."
    }
}

/** POST /swap. Suggesting stores nothing on the server. */
class SwapRepo(private val api: ApiClient) {
    suspend fun suggest(request: SwapRequest): ApiResult<SwapDto> = api.call { swap(request.body()) }

    /** POST /suggest: exercises to add. */
    suspend fun suggestAdd(request: SuggestRequest): ApiResult<SwapDto> = api.call { suggest(request.body()) }
}

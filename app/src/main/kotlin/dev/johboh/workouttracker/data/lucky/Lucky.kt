package dev.johboh.workouttracker.data.lucky

import dev.johboh.workouttracker.data.net.ApiClient
import dev.johboh.workouttracker.data.net.ApiResult
import dev.johboh.workouttracker.domain.model.TBlock
import dev.johboh.workouttracker.domain.model.Template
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

/** POST /lucky's answer: a workout in the template shape, plus why each part was picked. */
@Serializable
data class LuckyDto(
    val name: String = Lucky.NAME,
    val note: String? = null,
    val blocks: List<TBlock> = emptyList(),
    val fixed: Boolean = true,
    val rowing: LuckyRowingDto? = null,
    val picks: List<LuckyPickDto> = emptyList(),
    val muscles: LuckyMusclesDto? = null,
    /** Present when fewer exercises than asked for fit. */
    val short: JsonElement? = null,
)

@Serializable
data class LuckyRowingDto(
    val exercise: String,
    @SerialName("distance_km") val distanceKm: Double,
    val reason: String = "",
)

@Serializable
data class LuckyPickDto(
    val exercise: String,
    val kept: Boolean = false,
    val reason: String = "",
    val plan: String = "",
    /** "regular", "done_before" or "new". */
    val familiar: String = Lucky.REGULAR,
    @SerialName("last_done") val lastDone: String? = null,
)

@Serializable
data class LuckyMusclesDto(
    val primary: List<String> = emptyList(),
    val secondary: List<String> = emptyList(),
    /** A /body.svg path for all the picks, without the theme. */
    val body: String? = null,
)

/** What POST /lucky is asked; empty lists and nulls are left out. */
data class LuckyRequest(
    val familiarity: Int,
    val count: Int,
    val keep: List<String> = emptyList(),
    val exclude: List<String> = emptyList(),
    val avoid: List<String> = emptyList(),
    val rowingKm: Double? = null,
    val avoidRowingKm: List<Double> = emptyList(),
    val seed: Int? = null,
) {
    fun json(): JsonObject = buildJsonObject {
        put("familiarity", JsonPrimitive(familiarity))
        put("count", JsonPrimitive(count))
        if (keep.isNotEmpty()) put("keep", JsonArray(keep.map(::JsonPrimitive)))
        if (exclude.isNotEmpty()) put("exclude", JsonArray(exclude.map(::JsonPrimitive)))
        if (avoid.isNotEmpty()) put("avoid", JsonArray(avoid.map(::JsonPrimitive)))
        rowingKm?.let { put("rowing_km", JsonPrimitive(it)) }
        if (avoidRowingKm.isNotEmpty()) put("avoid_rowing_km", JsonArray(avoidRowingKm.map(::JsonPrimitive)))
        seed?.let { put("seed", JsonPrimitive(it)) }
    }

    fun body(): RequestBody = json().toString().toRequestBody("application/json".toMediaType())
}

/** The row that opens the workout. */
data class LuckyRow(val block: TBlock, val distanceKm: Double, val reason: String)

/** One exercise after the row, with why it was picked and how its sets were set. */
data class LuckyPick(val block: TBlock, val exercise: String, val reason: String, val plan: String, val familiar: String)

/** A generated workout as the screen shows it. Nothing of it is stored. */
data class LuckyWorkout(
    val note: String?,
    val row: LuckyRow?,
    val picks: List<LuckyPick>,
    /** A /body.svg path for all the picks. */
    val body: String?,
    val short: String?,
) {
    val names: List<String> get() = picks.map { it.exercise }

    /** The workout in template shape: the row first, then the picks in their order. */
    fun template(name: String = Lucky.NAME, fixed: Boolean = true) =
        Template(name = name, note = note, blocks = listOfNotNull(row?.block) + picks.map { it.block }, fixed = fixed)
}

object Lucky {
    const val NAME = "I feel lucky"
    const val REGULAR = "regular"
    const val DONE_BEFORE = "done_before"
    const val NEW = "new"
    const val DEFAULT_FAMILIARITY = 70
    const val DEFAULT_COUNT = 4
    val COUNTS = 3..6

    /** How many picks are new or not done lately; the server's own rounding (half to even). */
    fun newCount(count: Int, familiarity: Int): Int = Math.rint(count * (1 - familiarity / 100.0)).toInt()

    fun familiarityText(count: Int, familiarity: Int): String {
        val n = newCount(count, familiarity)
        return when {
            n <= 0 -> "Only exercises you do regularly"
            n >= count -> "All new or not done for a while"
            else -> "$n of $count new or not done for a while"
        }
    }

    /** The answer as shown: the row's block is the one with its exercise, each pick gets its own block. */
    fun of(dto: LuckyDto, count: Int): LuckyWorkout {
        val blocks = dto.blocks.toMutableList()
        val row = dto.rowing?.let { r ->
            val i = blocks.indexOfFirst { b -> b.exercises.any { it.exercise == r.exercise } }
            if (i < 0) null else LuckyRow(blocks.removeAt(i), r.distanceKm, r.reason)
        }
        val picks = dto.picks.mapNotNull { p ->
            val i = blocks.indexOfFirst { b -> b.exercises.any { it.exercise == p.exercise } }
            if (i < 0) null else LuckyPick(blocks.removeAt(i), p.exercise, p.reason, p.plan, p.familiar)
        }
        val short = dto.short?.let { s ->
            when {
                s is JsonPrimitive && s.isString -> s.content
                s is JsonPrimitive && s.content == "null" -> null
                else -> "Only ${picks.size} of $count exercises fit what you asked for."
            }
        }
        return LuckyWorkout(dto.note, row, picks, dto.muscles?.body, short)
    }

    /**
     * Replace one: [fresh] kept every other exercise and added one. The new one takes the replaced
     * one's place, so nothing else moves; every pick gets the fresh reason and plan. Null when the
     * server found nothing new.
     */
    fun replaced(old: LuckyWorkout, index: Int, fresh: LuckyWorkout): LuckyWorkout? {
        val keep = old.names.filterIndexed { i, _ -> i != index }
        val added = fresh.picks.firstOrNull { it.exercise !in keep } ?: return null
        val byName = fresh.picks.associateBy { it.exercise }
        val picks = old.picks.mapIndexed { i, p -> if (i == index) added else byName[p.exercise] ?: p }
        return fresh.copy(row = keptRow(old.row, fresh.row), picks = picks)
    }

    /** Another distance: only the row changes. Null when the server had no other distance. */
    fun withNewRow(old: LuckyWorkout, fresh: LuckyWorkout): LuckyWorkout? {
        val row = fresh.row ?: return null
        if (old.row != null && row.distanceKm == old.row.distanceKm) return null
        val byName = fresh.picks.associateBy { it.exercise }
        return fresh.copy(picks = old.picks.map { byName[it.exercise] ?: it })
    }

    /** A row kept at its distance is answered with the reason "Kept": the first reason says more. */
    private fun keptRow(old: LuckyRow?, fresh: LuckyRow?): LuckyRow? = when {
        old == null || fresh == null -> fresh ?: old
        fresh.distanceKm == old.distanceKm -> fresh.copy(reason = old.reason)
        else -> fresh
    }
}

/** POST /lucky. Generating stores nothing on the server. */
class LuckyRepo(private val api: ApiClient) {
    suspend fun generate(request: LuckyRequest): ApiResult<LuckyDto> = api.call { lucky(request.body()) }
}

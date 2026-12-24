package dev.johboh.workouttracker.domain.model

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/**
 * How the equipment was set up for an exercise: the bench's incline, as the notch counted from the
 * bottom (0 to 30), and a rowing machine's damper setting (1 to 10). It belongs to the exercise in a
 * workout, not to a set: a template exercise has it once, and an upload puts it on every set of the
 * exercise. Kept as the server's JSON object, so keys this app does not know yet survive a round
 * trip.
 */
object Setup {
    const val INCLINE = "incline"
    const val INCLINE_MIN = 0
    const val INCLINE_MAX = 30
    const val DAMPER = "damper"

    /** One setup key: what it is called, its range, and a line on how to read it. */
    data class Kind(val key: String, val title: String, val min: Int, val max: Int, val help: String)

    val KINDS = listOf(
        Kind(INCLINE, "Bench notch", INCLINE_MIN, INCLINE_MAX, "Counted from the bottom."),
        Kind(DAMPER, "Damper", 1, 10, "The rowing machine's damper setting."),
    )

    fun kind(key: String): Kind? = KINDS.firstOrNull { it.key == key }

    /** [key]'s value in [setup], or null. */
    fun value(setup: JsonObject?, key: String): Int? = (setup?.get(key) as? JsonPrimitive)?.intOrNull

    /** The bench notch in [setup], or null. */
    fun incline(setup: JsonObject?): Int? = value(setup, INCLINE)

    /** [setup] with [key] set to [value], or without it when [value] is null; null when empty. */
    fun with(setup: JsonObject?, key: String, value: Int?): JsonObject? {
        val m = setup.orEmpty().toMutableMap()
        if (value == null) m.remove(key) else m[key] = JsonPrimitive(value)
        return JsonObject(m).takeIf { it.isNotEmpty() }
    }

    /**
     * The value to keep when [n] is picked: bench notch 0 on an exercise the library gives no
     * incline ([inLibrary] false) is no notch at all; any other pick is kept as it is.
     */
    fun picked(n: Int, inLibrary: Boolean): Int? = picked(INCLINE, n, inLibrary)

    fun picked(key: String, n: Int, inLibrary: Boolean): Int? = if (key == INCLINE && n == 0 && !inLibrary) null else n

    /** The known values worth showing, in [KINDS] order: a bench notch above 0, any damper. */
    fun shown(setup: JsonObject?): List<Pair<Kind, Int>> =
        KINDS.mapNotNull { k -> value(setup, k.key)?.takeIf { it > 0 }?.let { k to it } }

    /** "Bench notch 3", "Damper 7", "Bench notch 3, damper 7"; null when nothing is worth saying. */
    fun text(setup: JsonObject?): String? = shown(setup)
        .mapIndexed { i, (k, v) -> "${if (i == 0) k.title else k.title.lowercase()} $v" }
        .joinToString(", ")
        .ifEmpty { null }

    private fun JsonObject?.orEmpty(): Map<String, kotlinx.serialization.json.JsonElement> = this ?: emptyMap()
}

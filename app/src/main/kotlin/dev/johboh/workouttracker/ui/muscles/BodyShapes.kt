package dev.johboh.workouttracker.ui.muscles

import android.content.Context
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.PathParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The body figure's shapes (assets/body_shapes.json): react-muscle-highlighter, MIT License, Copyright (c) 2024
 * My Muscle Contributors. The server draws the web page's figures from the same file (body.py).
 */
class BodyShapes private constructor(file: File) {
    /** One view: the body's outline, and the regions on it. */
    class View(val outline: Path, val regions: Map<String, List<Path>>)

    @Serializable
    private class File(
        /** Of one view: width and height. The back view's paths already lie beside the front's. */
        @SerialName("viewbox_side") val side: List<Float>,
        val outline: Map<String, String>,
        val front: Map<String, List<String>>,
        val back: Map<String, List<String>>,
    )

    val width = file.side[0] * 2
    val height = file.side[1]
    val views: Map<String, View> = mapOf(FRONT to file.front, BACK to file.back)
        .mapValues { (view, regions) -> View(path(file.outline.getValue(view)), regions.mapValues { (_, paths) -> paths.map(::path) }) }

    companion object {
        const val FRONT = "front"
        const val BACK = "back"

        /** Regions that are no muscle. */
        val NOT_MUSCLE = setOf("head", "hair", "hands", "feet", "ankles", "knees")

        /**
         * A muscle of the library to where it is drawn, as in the server's body.py. One without a region of its
         * own is drawn on the nearest: the rotator cuff on the back of the shoulder, the hip flexor on the front of
         * the hip, the abductors on the glutes.
         */
        val REGIONS: Map<String, List<Pair<String, String>>> = mapOf(
            "Chest" to listOf(FRONT to "chest"),
            "Front Deltoids" to listOf(FRONT to "deltoids"),
            "Middle Deltoids" to listOf(FRONT to "deltoids", BACK to "deltoids"),
            "Rear Deltoids" to listOf(BACK to "deltoids"),
            "Rotator Cuff" to listOf(BACK to "deltoids"),
            "Trapezius" to listOf(FRONT to "trapezius", BACK to "trapezius"),
            "Lats" to listOf(BACK to "upper-back"),
            "Lower Back" to listOf(BACK to "lower-back"),
            "Neck" to listOf(FRONT to "neck", BACK to "neck"),
            "Biceps" to listOf(FRONT to "biceps"),
            "Triceps" to listOf(FRONT to "triceps", BACK to "triceps"),
            "Forearm Flexors" to listOf(FRONT to "forearm"),
            "Forearm Extensors" to listOf(BACK to "forearm"),
            "Abs" to listOf(FRONT to "abs"),
            "Obliques" to listOf(FRONT to "obliques"),
            "Glutes" to listOf(BACK to "gluteal"),
            "Abductors" to listOf(BACK to "gluteal"),
            "Hip flexor" to listOf(FRONT to "adductors"),
            "Adductors" to listOf(FRONT to "adductors", BACK to "adductors"),
            "Quads" to listOf(FRONT to "quadriceps"),
            "Hamstrings" to listOf(BACK to "hamstring"),
            "Calves" to listOf(FRONT to "calves", BACK to "calves"),
            "Tibialis anterior" to listOf(FRONT to "tibialis"),
        )

        /** Each region to colour, and whether strongly: as a primary muscle, which wins. */
        fun levels(primary: List<String>, secondary: List<String>): Map<Pair<String, String>, Boolean> = buildMap {
            secondary.flatMap { REGIONS[it].orEmpty() }.forEach { put(it, false) }
            primary.flatMap { REGIONS[it].orEmpty() }.forEach { put(it, true) }
        }

        @Volatile private var loaded: BodyShapes? = null

        /** Read once, and kept while the app runs. */
        val ready: BodyShapes? get() = loaded

        suspend fun load(context: Context): BodyShapes = loaded ?: withContext(Dispatchers.Default) {
            parse(context.assets.open("body_shapes.json").use { it.readBytes().decodeToString() }).also { loaded = it }
        }

        fun parse(json: String) = BodyShapes(Json { ignoreUnknownKeys = true }.decodeFromString(File.serializer(), json))

        private fun path(d: String): Path = PathParser().parsePathString(spaced(d)).toPath()

        private val COMMAND = Regex("([a-zA-Z])([^a-zA-Z]*)")
        private val NUMBER = Regex("""[-+]?(?:\d+\.?\d*|\.\d+)""")

        /**
         * The same path with a space between all its numbers. An arc's two flags may be written with nothing after
         * them ("0 01-.19" is 0, 0, 1, -.19), which not every parser reads.
         */
        internal fun spaced(d: String): String = COMMAND.replace(d) { m ->
            val (command, text) = m.destructured
            val numbers = mutableListOf<String>()
            var at = 0
            while (true) {
                while (at < text.length && (text[at] == ' ' || text[at] == ',')) at++
                if (at >= text.length) break
                val flag = command.equals("a", ignoreCase = true) && numbers.size % 7 in 3..4
                val number = if (flag) text[at].toString() else NUMBER.matchAt(text, at)?.value ?: error("not a path: $text")
                numbers += number
                at += number.length
            }
            command + numbers.joinToString(" ")
        }
    }
}

package dev.johboh.workouttracker.domain

import dev.johboh.workouttracker.domain.format.DomainJson
import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.Template
import dev.johboh.workouttracker.domain.session.ExerciseLookup
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/**
 * Golden data: two made-up workouts in the exact shape the server stores and returns them, the
 * server's template suggestions for them, and the library facts of their exercises.
 */
object Fixtures {
    class Workout(
        val name: String,
        val start: Long,
        val end: Long,
        /** The stored entries exactly as the server returns them: all 25 columns. */
        val entriesJson: List<JsonObject>,
    ) {
        val entries: List<Entry> = entriesJson.map { DomainJson.entries.decodeFromJsonElement(Entry.serializer(), it) }
    }

    fun text(path: String): String =
        requireNotNull(Fixtures::class.java.getResource("/golden/$path")) { "missing fixture $path" }.readText()

    fun workout(name: String): Workout {
        val root = DomainJson.entries.parseToJsonElement(text("$name.workout.json")).jsonObject
        return Workout(
            name = root["name"]!!.jsonPrimitive.content,
            start = root["start"]!!.jsonPrimitive.long,
            end = root["end"]!!.jsonPrimitive.long,
            entriesJson = root["entries"]!!.jsonArray.map { it.jsonObject },
        )
    }

    /** The `/templates/from-history` suggestion, as a template. */
    fun template(name: String): Template = DomainJson.template.decodeFromString(Template.serializer(), text("$name.template.json"))

    /** The suggestion's `blocks`, exactly as the server returned them. */
    fun templateBlocksJson(name: String) =
        DomainJson.template.parseToJsonElement(text("$name.template.json")).jsonObject["blocks"]!!.jsonArray

    val library: Map<String, ExerciseRef> by lazy {
        DomainJson.template.parseToJsonElement(text("exercises.json")).jsonArray.associate { el ->
            val o = el.jsonObject
            val name = o["name"]!!.jsonPrimitive.content
            val fields = Field.parseColumns(o["fields"]!!.jsonArray.map { it.jsonPrimitive.content })!!
            name to ExerciseRef(name, fields, o["volume_factor"]!!.jsonPrimitive.int)
        }
    }

    val lookup = ExerciseLookup { name -> library[name] ?: error("exercise not in fixture: $name") }
}

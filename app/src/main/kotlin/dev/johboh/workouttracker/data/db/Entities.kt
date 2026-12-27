package dev.johboh.workouttracker.data.db

import dev.johboh.workouttracker.domain.session.Swap
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.TypeConverter
import dev.johboh.workouttracker.domain.format.DomainJson
import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.HowLogged
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonElement

/** The exercise library, as `GET /exercises` serves it. Replaced on each refresh. */
@Entity(tableName = "exercise")
data class ExerciseEntity(
    @PrimaryKey val name: String,
    val type: String?,
    val categories: List<String>,
    val muscles: List<String>,
    /** The library's value columns. */
    val fields: List<String>?,
    @ColumnInfo(name = "volume_factor") val volumeFactor: Int,
    @ColumnInfo(name = "logged_workouts") val loggedWorkouts: Int?,
    val present: Boolean,
    @ColumnInfo(name = "exercise_id") val exerciseId: String? = null,
    @ColumnInfo(defaultValue = "0") val deprecated: Boolean = false,
    val equipment: String? = null,
    /** The columns of the user's logged sets: these win over [fields]. */
    @ColumnInfo(name = "logged_fields") val loggedFields: List<String>? = null,
    /** [ExerciseDetails] as JSON: instructions, media, muscles, similar exercises. */
    val details: String? = null,
    /** Done one side at a time: reps are for one side. */
    @ColumnInfo(name = "per_side", defaultValue = "0") val perSide: Boolean = false,
    /** A dumbbell or kettlebell in each hand: the weight is for one of them. */
    @ColumnInfo(name = "per_hand", defaultValue = "0") val perHand: Boolean = false,
    /** Loaded with plates on both sides of a bar, and the usual bar for it; null: not loaded that way. */
    @ColumnInfo(name = "bar_kg") val barKg: Double? = null,
    /** The user's own note about the exercise, from the web page. */
    val note: String? = null,
    /** From v8: the setup keys it has, e.g. ["incline"] (a bench set by notch). */
    @ColumnInfo(defaultValue = "[]") val setup: List<String> = emptyList(),
    /** From v11: what else it is called, or was called before; for search. */
    @ColumnInfo(defaultValue = "[]") val aliases: List<String> = emptyList(),
    /** From v13: one of the user's own; its id is "custom-…". */
    @ColumnInfo(defaultValue = "0") val custom: Boolean = false,
    /** From v13: what the user changed on it on the web page (the server's names of the fields). */
    @ColumnInfo(defaultValue = "[]") val edited: List<String> = emptyList(),
    /** From v13: made on this phone, and not on a server yet. */
    @ColumnInfo(name = "only_here", defaultValue = "0") val onlyHere: Boolean = false,
) {
    /** The columns this exercise logs. */
    val columns: List<String>? get() = loggedFields ?: fields

    val howLogged: HowLogged get() = HowLogged(perSide, perHand, barKg, setup, HowLogged.timed(columns))
}

/** [HowLogged] of one exercise, read without the rest of its row. */
data class HowLoggedRow(
    val name: String,
    @ColumnInfo(name = "per_side") val perSide: Boolean,
    @ColumnInfo(name = "per_hand") val perHand: Boolean,
    @ColumnInfo(name = "bar_kg") val barKg: Double?,
    val setup: List<String>,
    val fields: List<String>?,
    @ColumnInfo(name = "logged_fields") val loggedFields: List<String>?,
) {
    val howLogged: HowLogged get() = HowLogged(perSide, perHand, barKg, setup, HowLogged.timed(loggedFields ?: fields))
}

/** The parts of an exercise only its info screen needs. */
@kotlinx.serialization.Serializable
data class ExerciseDetails(
    val primaryMuscles: List<String> = emptyList(),
    val secondaryMuscles: List<String> = emptyList(),
    val unsupportedFields: List<String> = emptyList(),
    val similar: List<String> = emptyList(),
    val steps: List<String> = emptyList(),
    val comment: dev.johboh.workouttracker.data.net.LocalizedDto? = null,
    val media: List<dev.johboh.workouttracker.data.net.MediaDto> = emptyList(),
    val youtube: List<dev.johboh.workouttracker.data.net.YoutubeDto> = emptyList(),
)

/** The fields the user picked for an exercise the server has no `fields` for. Survives refreshes. */
@Entity(tableName = "exercise_override")
data class ExerciseOverrideEntity(
    @PrimaryKey val name: String,
    val fields: List<Field>,
    @ColumnInfo(name = "chosen_at") val chosenAt: Long,
)

enum class WorkoutSource(val api: String?) {
    App("app"),

    /** Logged somewhere else and imported, whatever the server calls the source. The screens name no app. */
    External(null);

    val imported: Boolean get() = this != App

    companion object {
        fun of(api: String) = entries.firstOrNull { it.api == api } ?: External
    }
}

/** Where an app workout is on its way to the server. Imported workouts are always Uploaded. */
enum class SyncState { Local, Queued, Uploaded, Failed }

/** A logged workout from any source. */
@Entity(tableName = "workout", indices = [Index("start")])
data class WorkoutEntity(
    /** The client_id. Imported workouts the server has none for: "imported:<start>". */
    @PrimaryKey val key: String,
    val source: WorkoutSource,
    @ColumnInfo(name = "client_id") val clientId: String?,
    val start: Long,
    val end: Long?,
    val name: String,
    val comment: String?,
    @ColumnInfo(name = "sync_state") val syncState: SyncState,
    @ColumnInfo(name = "set_count") val setCount: Int,
    val exercises: List<String>,
    /** App workouts: the session as JSON, so Edit and Train again keep the real blocks. */
    val structure: String?,
    /** From v5: the template the workout was started from (sent as template_id), if any. */
    @ColumnInfo(name = "template_id") val templateId: String? = null,
    /** From v5, app workouts: the carry-over asked for (template_update); null = values. */
    @ColumnInfo(name = "template_update") val templateUpdate: String? = null,
    /** From v6: exercises done instead of the template's (Swap exercise), as uploaded or pulled. */
    @ColumnInfo(defaultValue = "[]") val swaps: List<Swap> = emptyList(),
    /** From v13: the phone has updated the template from it, so the server must not do it as well. */
    @ColumnInfo(defaultValue = "0") val carried: Boolean = false,
    /** From v13: the [ImportEntity] it came with, until it is edited: undoing the import deletes it. */
    @ColumnInfo(name = "import_id") val importId: Long? = null,
) {
    companion object {
        fun importedKey(start: Long) = "imported:$start"
    }
}

/** One set of a workout: the columns of the logged format, in order of performance. */
@Entity(
    tableName = "entry",
    primaryKeys = ["workout_key", "idx"],
    foreignKeys = [
        ForeignKey(
            entity = WorkoutEntity::class,
            parentColumns = ["key"],
            childColumns = ["workout_key"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["exercise", "start"])],
)
data class EntryEntity(
    @ColumnInfo(name = "workout_key") val workoutKey: String,
    val idx: Int,
    val workout: String,
    val start: Long,
    val end: Long?,
    val exercise: String,
    val specialset: String?,
    val weight: Double?,
    val bodyweight: Double?,
    @ColumnInfo(name = "extra_weight") val extraWeight: Double?,
    @ColumnInfo(name = "distance_km") val distanceKM: Double?,
    @ColumnInfo(name = "distance_m") val distanceM: Double?,
    val reps: Int?,
    val rpm: Double?,
    @ColumnInfo(name = "time_per_500") val timePer500: Double?,
    val calories: Double?,
    val time: String?,
    val warmup: Boolean,
    val max: Boolean,
    val fail: Boolean,
    val checked: Long?,
    @ColumnInfo(name = "set_comment") val setComment: String?,
    @ColumnInfo(name = "workout_comment") val workoutComment: String?,
    // The sliders' scale is unknown, so their JSON is kept as text.
    val form: String?,
    val sleep: String?,
    @ColumnInfo(name = "calories_2") val calories2: String?,
    val stress: String?,
    /** From v8: the exercise's setup on this set, as JSON, e.g. {"incline":3}. */
    val setup: String? = null,
    /** From v9: the average heart rate, beats per minute. */
    @ColumnInfo(name = "heart_rate") val heartRate: Double? = null,
) {
    fun toEntry() = Entry(
        workout = workout, start = start, end = end, exercise = exercise, specialset = specialset,
        weight = weight, bodyweight = bodyweight, extraWeight = extraWeight, distanceKM = distanceKM,
        distanceM = distanceM, reps = reps, rpm = rpm, timePer500 = timePer500, calories = calories,
        time = time, warmup = warmup, max = max, fail = fail, checked = checked,
        setComment = setComment, workoutComment = workoutComment,
        form = form.json(), sleep = sleep.json(), calories2 = calories2.json(), stress = stress.json(),
        setup = setup.json() as? kotlinx.serialization.json.JsonObject, heartRate = heartRate,
    )

    companion object {
        fun of(key: String, idx: Int, e: Entry) = EntryEntity(
            workoutKey = key, idx = idx, workout = e.workout, start = e.start, end = e.end,
            exercise = e.exercise, specialset = e.specialset, weight = e.weight, bodyweight = e.bodyweight,
            extraWeight = e.extraWeight, distanceKM = e.distanceKM, distanceM = e.distanceM, reps = e.reps,
            rpm = e.rpm, timePer500 = e.timePer500, calories = e.calories, time = e.time, warmup = e.warmup,
            max = e.max, fail = e.fail, checked = e.checked, setComment = e.setComment,
            workoutComment = e.workoutComment, form = e.form.text(), sleep = e.sleep.text(),
            calories2 = e.calories2.text(), stress = e.stress.text(), setup = e.setup.text(),
            heartRate = e.heartRate,
        )

        private fun JsonElement?.text(): String? = this?.takeUnless { it is kotlinx.serialization.json.JsonNull }?.toString()
        private fun String?.json(): JsonElement? = this?.let { DomainJson.entries.parseToJsonElement(it) }
    }
}

class Converters {
    private val strings = ListSerializer(String.serializer())
    private val fieldList = ListSerializer(Field.serializer())
    private val swapList = ListSerializer(Swap.serializer())

    @TypeConverter fun stringsToJson(v: List<String>?): String? = v?.let { DomainJson.local.encodeToString(strings, it) }
    @TypeConverter fun jsonToStrings(v: String?): List<String>? = v?.let { DomainJson.local.decodeFromString(strings, it) }
    @TypeConverter fun fieldsToJson(v: List<Field>): String = DomainJson.local.encodeToString(fieldList, v)
    @TypeConverter fun jsonToFields(v: String): List<Field> = DomainJson.local.decodeFromString(fieldList, v)
    @TypeConverter fun swapsToJson(v: List<Swap>): String = DomainJson.local.encodeToString(swapList, v)
    @TypeConverter fun jsonToSwaps(v: String): List<Swap> = DomainJson.local.decodeFromString(swapList, v)
}

/** A saved workout (template). The body is the server's Template JSON. */
@Entity(tableName = "template")
data class TemplateEntity(
    @PrimaryKey val id: String,
    val name: String,
    val body: String,
    /** The server's revision of the last version pushed or pulled; null until first pushed. */
    @ColumnInfo(name = "server_rev") val serverRev: Long?,
    /** Local changes not yet acknowledged by the server. */
    val dirty: Boolean,
    /** Deleted here; hidden, and kept until the server acknowledges the DELETE. */
    val deleted: Boolean,
    @ColumnInfo(name = "last_used_at") val lastUsedAt: Long?,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    /** Counts local saves, so a push only clears `dirty` if nothing changed meanwhile. */
    val version: Int,
    /** From v13: the body before a workout updated it on the phone, for "Undo", and the key of that workout. */
    val undo: String? = null,
    @ColumnInfo(name = "carried_from") val carriedFrom: String? = null,
)

/** From v13: an import of a file done on this phone. With a server the imports are the server's. */
@Entity(tableName = "workout_import")
data class ImportEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val filename: String?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    val workouts: Int,
    val sets: Int,
    /** The ids of the exercises it created. */
    val created: List<String>,
    @ColumnInfo(name = "undone_at") val undoneAt: Long? = null,
)

/** What an outbox item asks the server to do. Items of one family and key replace each other. */
enum class OutboxKind(val family: String) {
    PutWorkout("workout"),
    DeleteWorkout("workout"),
    PutTemplate("template"),
    DeleteTemplate("template");

    val siblings: List<OutboxKind> get() = entries.filter { it.family == family }
}

/** A change waiting for the server. No payload: the current local state is sent. */
@Entity(tableName = "outbox", indices = [Index("key")])
data class OutboxEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: OutboxKind,
    val key: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    val attempts: Int = 0,
    @ColumnInfo(name = "last_error") val lastError: String? = null,
    @ColumnInfo(name = "last_attempt_at") val lastAttemptAt: Long? = null,
    /** The server refused it (4xx); it waits for the user instead of being retried. */
    val blocked: Boolean = false,
)

/**
 * The workout in progress (or a past one being edited): at most one row, enforced by the fixed
 * primary key. The body is the whole Session as JSON.
 */
@Entity(tableName = "active_session")
data class ActiveSessionEntity(
    @PrimaryKey val slot: Int = 0,
    @ColumnInfo(name = "client_id") val clientId: String,
    /** "live" or "edit". */
    val mode: String,
    val body: String,
    /** Bumped on every write. */
    val revision: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

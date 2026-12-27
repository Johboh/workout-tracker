package dev.johboh.workouttracker.data.repo

import dev.johboh.workouttracker.domain.stats.Muscles
import androidx.room.withTransaction
import dev.johboh.workouttracker.data.db.AppDatabase
import dev.johboh.workouttracker.data.db.ExerciseDetails
import dev.johboh.workouttracker.data.db.ExerciseEntity
import dev.johboh.workouttracker.data.db.ExerciseOverrideEntity
import dev.johboh.workouttracker.data.db.MetaKeys
import dev.johboh.workouttracker.data.db.SyncMetaEntity
import dev.johboh.workouttracker.data.library.LibraryExercise
import dev.johboh.workouttracker.data.library.LocalLibrary
import dev.johboh.workouttracker.data.net.ExerciseDto
import dev.johboh.workouttracker.domain.format.DomainJson
import dev.johboh.workouttracker.domain.kinds.KindGuesser
import dev.johboh.workouttracker.domain.kinds.NameDefaults
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.session.ExerciseLookup
import dev.johboh.workouttracker.domain.time.Clock
import dev.johboh.workouttracker.domain.model.HowLogged
import dev.johboh.workouttracker.domain.transfer.KnownExercises
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The exercise library, from the server or, without one, from the app itself ([LocalLibrary]). Browsing and
 * search are local.
 * The fields the user picks for never-logged exercises are kept apart, so a refresh never loses them.
 */
class ExerciseRepo(private val db: AppDatabase, private val clock: Clock) {
    private val dao = db.exercises()
    private val changes = java.util.concurrent.atomic.AtomicInteger()

    /** Another number whenever the exercises have changed: for what is worked out from them and kept. */
    fun version(): Int = changes.get()

    fun observeLibrary(): Flow<List<ExerciseEntity>> = dao.observeAll()

    fun observeCount(): Flow<Int> = dao.observeCount()

    suspend fun count(): Int = dao.count()

    suspend fun get(name: String): ExerciseEntity? = dao.get(name)

    /** How each exercise's numbers are logged; exercises not in the map are plain totals. */
    fun observeHowLogged(): Flow<Map<String, HowLogged>> =
        dao.observeHowLogged().map { rows -> rows.associate { it.name to it.howLogged } }

    /**
     * One exercise as the server has it now (its info page fetched it): the copy here follows, so
     * an edit made on the web page shows without waiting for the next library refresh.
     */
    suspend fun refreshOne(dto: ExerciseDto) {
        if (dao.get(dto.name) == null) return
        dao.update(entity(dto))
        changes.incrementAndGet()
    }

    /** The exercise as one path segment: its id from the library, else its name. */
    suspend fun pathSegment(name: String): String = dev.johboh.workouttracker.data.net.ApiClient.exerciseSegment(dao.get(name)?.exerciseId, name)

    fun details(e: ExerciseEntity): ExerciseDetails =
        e.details?.let { DomainJson.local.decodeFromString(ExerciseDetails.serializer(), it) } ?: ExerciseDetails()

    /** Type, muscles and volume factor of each library exercise, for "Muscles worked". */
    suspend fun muscleInfo(): (String) -> Muscles.Info? {
        val library = dao.all().associateBy { it.name }
        return { name ->
            library[name]?.let { e ->
                val d = details(e)
                Muscles.Info(e.type, d.primaryMuscles.ifEmpty { e.muscles }, d.secondaryMuscles, e.volumeFactor)
            }
        }
    }

    /** True when the server knows the exercise's columns, so no kind needs to be picked. */
    suspend fun knowsFields(name: String): Boolean =
        Field.parseColumns(dao.get(name)?.columns) != null || dao.overrides().any { it.name == name }

    /**
     * Replaces the library with the server's in one transaction, and drops overrides the server now knows. An
     * exercise made here that the server does not have yet stays.
     */
    suspend fun replaceLibrary(list: List<ExerciseDto>) = db.withTransaction {
        val names = list.mapTo(HashSet()) { it.name.lowercase() }
        val onlyHere = dao.all().filter { it.onlyHere && it.name.lowercase() !in names }
        dao.replaceAll(list.distinctBy { it.name }.map(::entity) + onlyHere)
        dropKnown(list)
        db.syncMeta().put(SyncMetaEntity(MetaKeys.LIBRARY_FROM, LocalLibrary.SERVER))
    }

    /**
     * Those of [list] whose new name can be followed here: not when it is the name of one of the user's own,
     * whose history it would get mixed up with.
     */
    suspend fun renamable(list: List<ExerciseDto>): List<ExerciseDto> {
        val own = dao.all().filter { it.custom }.mapTo(HashSet()) { it.name.lowercase() }
        return list.filter { it.name.lowercase() !in own }
    }

    /**
     * Replaces the built-in exercises, for the app without a server. The user's own stay, and win when one has the
     * same name; so does what was changed on a server's web page. One that is no longer built in stays, as one of
     * the user's own, if it was ever used.
     */
    suspend fun replaceBuiltIn(list: List<ExerciseDto>) = db.withTransaction {
        val before = dao.all()
        val own = before.filter { it.custom }
        val taken = own.mapTo(HashSet()) { it.name.lowercase() }
        val byId = before.filter { it.exerciseId != null }.associateBy { it.exerciseId }
        val uses = db.workouts().exerciseUses().associate { it.exercise to it.uses }
        val used = used()

        val new = list.filter { it.name.lowercase() !in taken }.map { d ->
            entity(d).copy(loggedWorkouts = uses[d.name]).withEditsOf(byId[d.id])
        }
        val names = taken + new.map { it.name.lowercase() }
        val gone = before.filter { !it.custom && it.name.lowercase() !in names && (it.name in used || it.edited.isNotEmpty()) }
        dao.replaceAll(new + own + gone.map { it.copy(custom = true) })
        dropKnown(list)
    }

    /** What the user changed on [old] on the web page, and the note, on this newer version of the exercise. */
    private fun ExerciseEntity.withEditsOf(old: ExerciseEntity?): ExerciseEntity {
        if (old == null || (old.edited.isEmpty() && old.note == null)) return this
        val was = details(old)
        val now = details(this)
        fun <T> pick(field: String, mine: T, new: T): T = if (field in old.edited) mine else new
        val type = pick("type", old.type, type)
        return copy(
            type = type,
            equipment = pick("equipment", old.equipment, equipment),
            muscles = pick("primary_muscles", old.muscles, muscles),
            categories = LibraryExercise.categoriesOf(type, pick("primary_muscles", old.muscles, muscles)),
            fields = pick("fields", old.fields, fields),
            perSide = pick("per_side", old.perSide, perSide),
            perHand = pick("per_hand", old.perHand, perHand),
            volumeFactor = LibraryExercise.volumeFactor(pick("per_side", old.perSide, perSide), pick("per_hand", old.perHand, perHand)),
            // The usual bar follows the equipment, also an edited one.
            barKg = if ("bar_kg" in old.edited || "equipment" in old.edited) old.barKg else barKg,
            setup = pick("setup", old.setup, setup),
            note = old.note,
            edited = old.edited,
            details = encode(
                now.copy(
                    primaryMuscles = pick("primary_muscles", was.primaryMuscles, now.primaryMuscles),
                    secondaryMuscles = pick("secondary_muscles", was.secondaryMuscles, now.secondaryMuscles),
                    steps = pick("steps", was.steps, now.steps),
                    comment = pick("comment", was.comment, now.comment),
                    youtube = pick("youtube", was.youtube, now.youtube),
                ),
            ),
        )
    }

    private suspend fun dropKnown(list: List<ExerciseDto>) {
        changes.incrementAndGet()
        val known = list.filter { Field.parseColumns(it.columns) != null }.map { it.name }
        if (known.isNotEmpty()) dao.deleteOverrides(known)
    }

    /** The exercises as an import looks for them. */
    suspend fun known(): KnownExercises {
        val all = dao.all()
        return KnownExercises(all.associate { it.name to it.columns.orEmpty().toSet() }, all.flatMap { e -> e.aliases.map { it to e.name } }.toMap())
    }

    /** One of the user's own from nothing but its name and what its sets have: the rest is for the user to fill in. Returns its id. */
    suspend fun create(name: String, fields: List<String>): String {
        val id = newId()
        val type = if (fields.any { it in CARDIO }) "cardio" else "strength"
        val how = NameDefaults.of(name)
        dao.insert(
            ExerciseEntity(
                name = name, type = type, categories = LibraryExercise.categoriesOf(type, emptyList()), muscles = emptyList(),
                fields = fields.ifEmpty { listOf("weight", "reps") }, volumeFactor = LibraryExercise.volumeFactor(how.perSide, how.perHand), loggedWorkouts = null,
                present = true, exerciseId = id, perSide = how.perSide, perHand = how.perHand, setup = how.setup, details = encode(ExerciseDetails()),
                custom = true, onlyHere = true,
            ),
        )
        changes.incrementAndGet()
        return id
    }

    /**
     * Makes [new], or changes the one called [was] into it; its history then has to follow the name
     * ([ExerciseRenames.rename]). Only for exercises made here. Returns why it can't be, or null. [groups]: the muscle
     * groups with their muscles.
     */
    suspend fun saveOwn(new: OwnExercise, was: String?, groups: Map<String, List<String>>): String? = db.withTransaction {
        val name = new.name.trim().replace(Regex("""\s+"""), " ")
        val old = was?.let { dao.get(it) }
        if (name.isEmpty()) return@withTransaction "Give the exercise a name."
        if (was != null && old?.onlyHere != true) return@withTransaction "This exercise can't be changed on the phone."
        val others = KnownExercises(known().fieldsBut(was), dao.all().filter { it.name != was }.flatMap { e -> e.aliases.map { it to e.name } }.toMap())
        others.find(name)?.let { return@withTransaction "There is already an exercise called $it." }
        if (!others.creatable(name)) return@withTransaction "The name is too long."
        val muscles = LibraryExercise.groupsOf(new.primaryMuscles, groups)
        val before = old ?: ExerciseEntity(
            name = name, type = null, categories = emptyList(), muscles = emptyList(), fields = null, volumeFactor = 1, loggedWorkouts = null, present = true,
            exerciseId = newId(), custom = true, onlyHere = true,
        )
        val e = before.copy(
            name = name, type = new.type, categories = LibraryExercise.categoriesOf(new.type, muscles), muscles = muscles, fields = new.fields.map { it.column }, loggedFields = null,
            equipment = new.equipment, perSide = new.perSide, perHand = new.perHand, volumeFactor = LibraryExercise.volumeFactor(new.perSide, new.perHand),
            barKg = NameDefaults.usualBar(name, new.equipment), setup = NameDefaults.of(name).setup,
            details = encode((old?.let(::details) ?: ExerciseDetails()).copy(primaryMuscles = new.primaryMuscles, secondaryMuscles = new.secondaryMuscles - new.primaryMuscles.toSet())),
        )
        if (was != null) dao.delete(was)
        dao.insert(e)
        dao.deleteOverrides(listOfNotNull(was, name))
        changes.incrementAndGet()
        null
    }

    private fun newId() = "custom-" + java.util.UUID.randomUUID().toString().replace("-", "").take(12)

    /** Those made here that no server has yet, by id, as sent to one. */
    suspend fun onlyHere(): Map<String, JsonObject> = dao.all().filter { it.onlyHere && it.exerciseId != null }.associate { e ->
        val d = details(e)
        fun List<String>.json() = JsonArray(map(::JsonPrimitive))
        e.exerciseId!! to JsonObject(
            mapOf(
                "name" to JsonPrimitive(e.name),
                "type" to JsonPrimitive(e.type ?: "strength"),
                "equipment" to JsonPrimitive(e.equipment),
                "primary_muscles" to d.primaryMuscles.json(),
                "secondary_muscles" to d.secondaryMuscles.json(),
                "fields" to e.fields.orEmpty().json(),
                "per_side" to JsonPrimitive(e.perSide),
                "per_hand" to JsonPrimitive(e.perHand),
                "setup" to e.setup.json(),
            ),
        )
    }

    /** Deletes one made here, if no workout and no saved workout has it. False: it stays. */
    suspend fun deleteUnused(id: String): Boolean = db.withTransaction {
        val e = dao.all().firstOrNull { it.exerciseId == id && it.onlyHere } ?: return@withTransaction false
        if (e.name in used()) return@withTransaction false
        dao.delete(e.name)
        dao.deleteOverrides(listOf(e.name))
        changes.incrementAndGet()
        true
    }

    /** The exercises in logged workouts, saved workouts and the workout in progress. */
    private suspend fun used(): Set<String> = db.workouts().exerciseUses().mapTo(HashSet()) { it.exercise } +
        db.templates().all().flatMap { t -> TemplateRepo.decode(t.body).blocks.flatMap { b -> b.exercises.map { it.exercise } } } +
        db.activeSession().get()?.let { s -> DomainJson.local.decodeFromString(Session.serializer(), s.body).blocks.flatMap { b -> b.exercises.map { it.name } } }.orEmpty()

    private fun entity(it: ExerciseDto) = ExerciseEntity(
        name = it.name,
        type = it.type,
        categories = it.categories,
        muscles = it.muscles,
        fields = it.fields,
        volumeFactor = it.volumeFactor,
        loggedWorkouts = it.loggedWorkouts,
        present = it.present,
        exerciseId = it.id,
        deprecated = it.deprecated,
        equipment = it.equipment,
        // The values the user chose on the web page win over what the latest set happened to log.
        loggedFields = it.loggedFields.takeUnless { _ -> it.edited?.containsKey("fields") == true },
        details = encode(
            ExerciseDetails(
                primaryMuscles = it.primaryMuscles,
                secondaryMuscles = it.secondaryMuscles,
                unsupportedFields = it.unsupportedFields,
                similar = it.similar,
                steps = it.steps,
                comment = it.comment,
                media = it.media,
                youtube = it.youtube,
            ),
        ),
        perSide = it.perSide,
        perHand = it.perHand,
        barKg = it.barKg,
        note = it.note?.takeIf { n -> n.isNotBlank() },
        setup = it.setup,
        aliases = it.aliases + it.formerNames,
        custom = it.custom,
        edited = it.edited?.keys?.sorted().orEmpty(),
    )

    private fun encode(d: ExerciseDetails) = DomainJson.local.encodeToString(ExerciseDetails.serializer(), d)

    /** The user's choice of fields for an exercise the server does not know the fields of. */
    suspend fun setFields(name: String, fields: List<Field>) =
        dao.putOverride(ExerciseOverrideEntity(name, fields.sorted(), clock.now()))

    /** A snapshot lookup for building sessions: server fields, else the override, else a guess. */
    suspend fun lookup(): ExerciseLookup {
        val library = dao.all().associateBy { it.name }
        val overrides = dao.overrides().associate { it.name to it.fields }
        return ExerciseLookup { name ->
            val e = library[name]
            ExerciseRef(
                name = name,
                fields = KindGuesser.fields(name, e?.type, e?.columns, overrides[name]),
                volumeFactor = e?.volumeFactor ?: 1,
            )
        }
    }
}

/** With one of these an exercise is cardio. */
private val CARDIO = setOf("distanceKM", "calories", "time-per-500", "rpm", "heartRate")

/** The columns the exercise logs: an edited `fields` first, else the latest logged set's, else the library's. */
val ExerciseDto.columns: List<String>?
    get() = if (edited?.containsKey("fields") == true) fields else loggedFields ?: fields

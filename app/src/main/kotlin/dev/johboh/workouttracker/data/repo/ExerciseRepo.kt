package dev.johboh.workouttracker.data.repo

import dev.johboh.workouttracker.domain.stats.Muscles
import androidx.room.withTransaction
import dev.johboh.workouttracker.data.db.AppDatabase
import dev.johboh.workouttracker.data.db.ExerciseDetails
import dev.johboh.workouttracker.data.db.ExerciseEntity
import dev.johboh.workouttracker.data.db.ExerciseOverrideEntity
import dev.johboh.workouttracker.data.net.ExerciseDto
import dev.johboh.workouttracker.domain.format.DomainJson
import dev.johboh.workouttracker.domain.kinds.KindGuesser
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.session.ExerciseLookup
import dev.johboh.workouttracker.domain.time.Clock
import dev.johboh.workouttracker.domain.model.HowLogged
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * The cached exercise library. Browsing and search are local; the server is only asked for a refresh.
 * The fields the user picks for never-logged exercises are kept apart, so a refresh never loses them.
 */
class ExerciseRepo(private val db: AppDatabase, private val clock: Clock) {
    private val dao = db.exercises()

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

    /** Replaces the library in one transaction, and drops overrides the server now knows. */
    suspend fun replaceLibrary(list: List<ExerciseDto>) = db.withTransaction {
        dao.replaceAll(list.distinctBy { it.name }.map(::entity))
        val known = list.filter { Field.parseColumns(it.columns) != null }.map { it.name }
        if (known.isNotEmpty()) dao.deleteOverrides(known)
    }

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
        details = DomainJson.local.encodeToString(
            ExerciseDetails.serializer(),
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
    )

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

/** The columns the exercise logs: an edited `fields` first, else the latest logged set's, else the library's. */
val ExerciseDto.columns: List<String>?
    get() = if (edited?.containsKey("fields") == true) fields else loggedFields ?: fields

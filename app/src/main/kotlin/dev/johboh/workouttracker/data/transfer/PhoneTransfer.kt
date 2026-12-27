package dev.johboh.workouttracker.data.transfer

import androidx.room.withTransaction
import dev.johboh.workouttracker.data.db.AppDatabase
import dev.johboh.workouttracker.data.db.EntryEntity
import dev.johboh.workouttracker.data.db.ImportEntity
import dev.johboh.workouttracker.data.db.OutboxKind
import dev.johboh.workouttracker.data.db.SyncState
import dev.johboh.workouttracker.data.db.WorkoutEntity
import dev.johboh.workouttracker.data.db.WorkoutSource
import dev.johboh.workouttracker.data.repo.ExerciseRepo
import dev.johboh.workouttracker.domain.time.Clock
import dev.johboh.workouttracker.domain.transfer.ImportPlan
import dev.johboh.workouttracker.domain.transfer.KnownExercises
import dev.johboh.workouttracker.domain.transfer.UnreadableWorkouts
import dev.johboh.workouttracker.domain.transfer.WorkoutFile
import dev.johboh.workouttracker.domain.transfer.WorkoutHere
import dev.johboh.workouttracker.domain.transfer.WorkoutsCsv
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Import and export of the workouts on this phone, by the phone itself: as the server does it (transfer.py). */
class PhoneTransfer(
    private val db: AppDatabase,
    private val exercises: ExerciseRepo,
    private val clock: Clock,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
) {
    /** The workouts from [from] to [to] as a file, both days included; null when there are none. */
    suspend fun export(from: LocalDate?, to: LocalDate?, plain: Boolean): ByteArray? {
        val since = from?.let { start(it) } ?: Long.MIN_VALUE
        val before = to?.let { start(it.plusDays(1)) } ?: Long.MAX_VALUE
        val sets = db.workouts().entriesSince(since).filter { it.start < before }
        if (sets.isEmpty()) return null
        return withContext(Dispatchers.Default) {
            WorkoutsCsv.write(sets.groupBy { it.workoutKey }.values.map { rows -> rows.sortedBy { it.idx }.map { it.toEntry() } }, own = !plain).toByteArray()
        }
    }

    private fun start(day: LocalDate) = day.atStartOfDay(zone()).toInstant().toEpochMilli()

    /** What importing [file] would do. Changes nothing. */
    suspend fun preview(file: ImportFile): Transferred<ImportPlanDto> = orWhy {
        val plan = plan(read(file))
        withContext(Dispatchers.Default) { shown(plan, file.name) }
    }

    /** Imports the new workouts of [file], all or none. */
    suspend fun import(file: ImportFile, choices: Map<String, ExerciseChoice>, overlapping: Boolean): Transferred<ImportDoneDto> = orWhy {
        val read = read(file)
        db.withTransaction { // nothing changes between looking and writing
            val result = plan(read).result(choices.mapValues { it.value.choice() }, overlapping)
            val created = result.created.map { (name, fields) -> exercises.create(name, fields) }
            val sets = result.workouts.sumOf { it.size }
            val id = db.imports().add(
                ImportEntity(filename = file.name?.take(200)?.ifEmpty { null }, createdAt = clock.now(), workouts = result.workouts.size, sets = sets, created = created),
            )
            for (entries in result.workouts) {
                val e = entries.first()
                val key = UUID.randomUUID().toString()
                db.workouts().put(
                    WorkoutEntity(
                        key = key, source = WorkoutSource.External, clientId = key, start = e.start, end = e.end, name = e.workout, comment = e.workoutComment,
                        syncState = SyncState.Queued, setCount = entries.size, exercises = entries.map { it.exercise }.distinct(), structure = null, importId = id,
                    ),
                    entries.mapIndexed { i, x -> EntryEntity.of(key, i, x) },
                )
                db.outbox().enqueue(OutboxKind.PutWorkout, key, clock.now())
            }
            ImportDoneDto(id, result.workouts.size, sets, result.skippedSets, result.created.keys.toList())
        }
    }

    /** The imports done, newest first. */
    suspend fun imports(): List<PastImportDto> {
        val left = db.imports().left().associate { it.importId to it.workouts }
        return db.imports().all().map { i ->
            PastImportDto(i.id, i.filename, iso(i.createdAt), i.undoneAt?.let(::iso), left = if (i.undoneAt != null) 0 else left[i.id] ?: 0, workouts = i.workouts)
        }
    }

    /** Deletes an import's workouts, except those edited since, and the exercises it created that nothing uses. */
    suspend fun undo(id: Long): Transferred<ImportUndoneDto> = db.withTransaction {
        val i = db.imports().get(id) ?: return@withTransaction Transferred.Failed("There is no such import.")
        if (i.undoneAt != null) return@withTransaction Transferred.Failed("That import is already undone.")
        val keys = db.imports().keysOf(id)
        db.workouts().delete(keys)
        // A server connected in between may have them.
        keys.forEach { db.outbox().enqueue(OutboxKind.DeleteWorkout, it, clock.now()) }
        i.created.forEach { exercises.deleteUnused(it) }
        db.imports().setUndone(id, clock.now())
        Transferred.Ok(ImportUndoneDto(workouts = keys.size, kept = i.workouts - keys.size))
    }

    private suspend fun read(file: ImportFile) = withContext(Dispatchers.Default) { WorkoutFile.read(file.bytes, clock.now()) }

    private suspend fun plan(file: WorkoutFile): ImportPlan {
        val workouts = db.workouts().all()
        val sets = workouts.filter { it.start in file.workouts }.associate { w -> w.start to db.workouts().entries(w.key).map { it.toEntry() } }
        val known = exercises.known()
        return withContext(Dispatchers.Default) { ImportPlan.of(file, known, workouts.map { WorkoutHere(it.start, it.end, it.name) }, sets) }
    }

    private fun shown(plan: ImportPlan, filename: String?): ImportPlanDto {
        fun List<ImportPlan.Planned>.newest() = asReversed().take(LISTED).map { w ->
            ImportPlanDto.FileWorkout(w.start, w.name, w.entries.size, w.other?.let { ImportPlanDto.FileWorkout.Other(it.start, it.name) })
        }
        val file = plan.file
        return ImportPlanDto(
            filename = filename,
            workouts = file.workouts.size + file.leftOut,
            sets = file.sets,
            from = file.workouts.keys.minOrNull()?.let(::iso),
            to = file.workouts.keys.maxOrNull()?.let(::iso),
            counts = ImportPlanDto.Counts(
                new = plan.new.size, newSets = plan.new.sumOf { it.entries.size }, same = plan.same.size, different = plan.different.size,
                overlap = plan.overlap.size, unreadable = file.leftOut, unreadableLines = file.unreadable.size,
            ),
            new = plan.new.newest(),
            different = plan.different.newest(),
            overlap = plan.overlap.newest(),
            unreadable = file.unreadable.sortedBy { it.line }.take(LISTED).map { ImportPlanDto.BadLine(it.line, it.message) },
            notes = file.notes,
            matched = plan.matched.map { ImportPlanDto.Match(it.key, it.value) },
            unknown = plan.unknown.map { u ->
                ImportPlanDto.UnknownExercise(
                    u.name, u.sets, u.workouts, u.suggestions, u.canCreate, u.onlyInOverlapping,
                    default = when (val d = u.default) {
                        is ImportPlan.Choice.As -> ImportPlanDto.Decision(to = d.name)
                        ImportPlan.Choice.Create -> ImportPlanDto.Decision(create = true)
                        ImportPlan.Choice.LeaveOut -> ImportPlanDto.Decision(skip = true)
                    },
                )
            },
        )
    }

    private fun iso(ms: Long) = Instant.ofEpochMilli(ms).truncatedTo(ChronoUnit.SECONDS).atZone(zone()).toOffsetDateTime().toString()

    private fun ExerciseChoice.choice(): ImportPlan.Choice = when (this) {
        is ExerciseChoice.As -> ImportPlan.Choice.As(name)
        ExerciseChoice.Create -> ImportPlan.Choice.Create
        ExerciseChoice.LeaveOut -> ImportPlan.Choice.LeaveOut
    }

    private suspend fun <T> orWhy(block: suspend () -> T): Transferred<T> = try {
        Transferred.Ok(block())
    } catch (e: UnreadableWorkouts) {
        Transferred.Failed(e.message!!)
    }

    private companion object {
        const val LISTED = 100
    }
}

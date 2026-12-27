package dev.johboh.workouttracker.data.repo

import dev.johboh.workouttracker.data.db.AppDatabase
import dev.johboh.workouttracker.data.db.EntryEntity
import dev.johboh.workouttracker.data.db.OutboxKind
import dev.johboh.workouttracker.data.db.SyncState
import dev.johboh.workouttracker.data.db.WorkoutEntity
import dev.johboh.workouttracker.data.db.WorkoutSource
import dev.johboh.workouttracker.domain.format.DomainJson
import dev.johboh.workouttracker.domain.format.EntryBuilder
import dev.johboh.workouttracker.domain.format.EntryValidator
import dev.johboh.workouttracker.domain.format.FinishInfo
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.session.Swaps
import dev.johboh.workouttracker.domain.template.TemplateUpdate
import dev.johboh.workouttracker.domain.time.Clock

/**
 * Finishing: the entries are built and checked, then the workout, its entries, the upload and the end
 * of the session are written in one transaction. Either all of it happens or none of it: a failure
 * leaves the session exactly as it was.
 */
class WorkoutSaver(
    private val db: AppDatabase,
    private val sessions: SessionRepo,
    private val clock: Clock,
    /** Without a server the phone updates the template. */
    private val hasServer: suspend () -> Boolean = { true },
    /** The phone updated a template: the keys of the workout and the template. */
    private val onTemplateUpdated: (String, String) -> Unit = { _, _ -> },
    /** For tests: runs inside the transaction after the writes, to inject a failure. */
    private val beforeCommit: suspend () -> Unit = {},
) {
    sealed interface Result {
        data class Saved(val key: String) : Result
        /** The server would refuse these entries: nothing was saved. */
        data class Invalid(val problems: List<String>) : Result
        data object NoSession : Result
    }

    private class Refused(val problems: List<String>) : Exception()

    /**
     * [templateUpdate]: the carry-over to ask the server for; null keeps what an edited workout
     * had (values when new).
     */
    suspend fun finish(info: FinishInfo, templateUpdate: TemplateUpdate? = null): Result = try {
        sessions.finish { s -> write(s, info, templateUpdate) } ?: Result.NoSession
    } catch (e: Refused) {
        Result.Invalid(e.problems)
    }

    private suspend fun write(s: Session, info: FinishInfo, templateUpdate: TemplateUpdate?): Result {
        val entries = EntryBuilder.build(s, info)
        val problems = EntryValidator.validate(entries)
        if (problems.isNotEmpty()) throw Refused(problems)
        val key = s.clientId
        val before = db.workouts().get(key)
        val update = templateUpdate ?: TemplateUpdate.of(before?.templateUpdate)
        val structure = s.copy(name = info.name, comment = info.comment, startedAt = info.start, rest = null)
        val logged = entries.map { it.exercise }.toSet()
        val server = hasServer()
        val templateId = s.templateId ?: before?.templateId
        val w = WorkoutEntity(
                key = key,
                // An edited imported workout stays imported (Health Connect leaves those out).
                source = before?.source ?: WorkoutSource.App,
                clientId = key,
                start = info.start,
                end = info.end,
                name = info.name,
                comment = info.comment?.takeIf { it.isNotBlank() },
                syncState = SyncState.Queued,
                setCount = entries.size,
                exercises = entries.map { it.exercise }.distinct(),
                structure = DomainJson.local.encodeToString(Session.serializer(), structure),
                templateId = templateId,
                templateUpdate = update.api.takeIf { templateId != null },
                swaps = Swaps.of(s).filter { it.to in logged },
                // The server never heard of the updates made here: it would let an older workout win.
                carried = templateId != null && (!server || before?.carried == true && db.workouts().laterFrom(templateId, info.start) > 0),
            )
        db.workouts().put(w, entries.mapIndexed { i, e -> EntryEntity.of(key, i, e) })
        if (!server && templateId != null && TemplateRepo(db, clock).carryOver(w, entries)) onTemplateUpdated(key, templateId)
        db.outbox().enqueue(OutboxKind.PutWorkout, key, clock.now())
        beforeCommit()
        return Result.Saved(key)
    }
}

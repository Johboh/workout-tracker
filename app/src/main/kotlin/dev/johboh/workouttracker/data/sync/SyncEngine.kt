package dev.johboh.workouttracker.data.sync

import dev.johboh.workouttracker.data.db.SyncState

import dev.johboh.workouttracker.data.db.EntryEntity

import androidx.room.withTransaction

import dev.johboh.workouttracker.data.db.AppDatabase
import dev.johboh.workouttracker.data.db.MetaKeys
import dev.johboh.workouttracker.data.db.OutboxEntity
import dev.johboh.workouttracker.data.db.OutboxKind
import dev.johboh.workouttracker.data.db.SyncMetaEntity
import dev.johboh.workouttracker.data.db.WorkoutEntity
import dev.johboh.workouttracker.data.db.WorkoutSource
import dev.johboh.workouttracker.data.net.ApiClient
import dev.johboh.workouttracker.data.net.ApiResult
import dev.johboh.workouttracker.data.repo.ExerciseRenames
import dev.johboh.workouttracker.data.repo.ExerciseRepo
import dev.johboh.workouttracker.data.repo.HistoryRepo
import dev.johboh.workouttracker.data.repo.TemplateRepo
import dev.johboh.workouttracker.data.settings.SettingsStore
import dev.johboh.workouttracker.data.net.TemplateCarryOverDto
import dev.johboh.workouttracker.data.net.WorkoutDto
import dev.johboh.workouttracker.domain.format.DomainJson
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.TBlock
import dev.johboh.workouttracker.domain.template.FinishLayout
import dev.johboh.workouttracker.domain.template.TemplateUpdate
import dev.johboh.workouttracker.domain.time.Clock
import dev.johboh.workouttracker.domain.transfer.SameSets
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** How a sync run ended. */
sealed interface SyncResult {
    data object Ok : SyncResult

    /** The server could not be reached. Normal away from its network; not shown as an error. */
    data object Offline : SyncResult

    data class Failed(val message: String, val retryable: Boolean) : SyncResult

    /** As stored in sync_meta. */
    fun encode(): String = when (this) {
        Ok -> "ok"
        Offline -> "offline"
        is Failed -> "error:$message"
    }

    companion object {
        fun decode(s: String?): SyncResult? = when {
            s == null -> null
            s == "ok" -> Ok
            s == "offline" -> Offline
            s.startsWith("error:") -> Failed(s.removePrefix("error:"), retryable = false)
            else -> null
        }
    }
}

/** What became of one outbox item. */
sealed interface PushOutcome {
    data object Done : PushOutcome

    /** The server refused it; kept and shown, not retried until the user asks. */
    data class Blocked(val message: String) : PushOutcome

    /** Offline or a server failure: end the run. */
    data class Stop(val result: SyncResult) : PushOutcome
}

/** What the sync badge shows. */
data class SyncStatus(val running: Boolean, val lastSyncAt: Long?, val lastResult: SyncResult?)

/**
 * One sync run, strictly one at a time: push the outbox, pull templates, the library, the history and
 * the body weight.
 */
class SyncEngine(
    private val api: ApiClient,
    private val db: AppDatabase,
    private val exercises: ExerciseRepo,
    private val history: HistoryRepo,
    private val templates: TemplateRepo,
    private val settings: SettingsStore,
    private val renames: ExerciseRenames,
    private val clock: Clock,
    /** Without one there is nothing to sync, and that is no error. */
    private val hasServer: suspend () -> Boolean = { true },
    private val switch: ServerSwitch = ServerSwitch(db, clock) { settings.serverUrl.first() },
) {
    private val outbox = db.outbox()
    private val workouts = db.workouts()

    private val mutex = Mutex()
    private val meta = db.syncMeta()
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    /**
     * What each upload did to its template, by workout key, while the app runs: the summary after
     * saving offers "Undo update" when the template was updated.
     */
    private val _carryOvers = MutableStateFlow<Map<String, TemplateCarryOverDto>>(emptyMap())

    /** The phone itself updated template [id] from workout [key]. */
    fun templateUpdated(key: String, id: String) = _carryOvers.update { it + (key to TemplateCarryOverDto(id = id, updated = true)) }

    fun carryOver(key: String): Flow<TemplateCarryOverDto?> = _carryOvers.map { it[key] }

    val status: Flow<SyncStatus> = combine(
        running,
        meta.observe(MetaKeys.LAST_SYNC_AT),
        meta.observe(MetaKeys.LAST_SYNC_RESULT),
    ) { r, at, result -> SyncStatus(r, at?.toLongOrNull(), SyncResult.decode(result)) }

    /** The library has been fetched since the app started: the user edits it on the web page. */
    @Volatile private var libraryFetched = false

    /**
     * The history has been pulled since the app started. The server's history is the truth: it
     * can move logged sets to another exercise (move-history), so it is pulled once per start.
     */
    @Volatile private var historyFetched = false

    /**
     * [forceHistory]: pull the history and the exercise library even if the last pull is recent
     * ("Sync now").
     */
    suspend fun run(forceHistory: Boolean = false): SyncResult = mutex.withLock {
        if (!hasServer()) return@withLock SyncResult.Ok
        _running.value = true
        try {
            val result = steps(forceHistory)
            meta.put(SyncMetaEntity(MetaKeys.LAST_SYNC_RESULT, result.encode()))
            if (result == SyncResult.Ok) meta.put(SyncMetaEntity(MetaKeys.LAST_SYNC_AT, clock.now().toString()))
            result
        } finally {
            _running.value = false
        }
    }

    /** No sync runs during [change]: one must not begin with a server and end with another. */
    suspend fun changeServer(change: suspend () -> Unit) = mutex.withLock {
        switch.remember()
        change()
    }

    private suspend fun steps(forceHistory: Boolean): SyncResult {
        // 1. Is the server there at all? If not, this fails fast.
        when (val h = api.call { health() }) {
            is ApiResult.Offline -> return SyncResult.Offline
            is ApiResult.HttpError -> return h.failed()
            is ApiResult.Ok -> {
                if (!h.value.ok) return SyncResult.Failed("The server is not healthy", true)
                switch.reached(api, h.value)?.let { return it }
            }
        }

        // A failing step does not stop the others; the first failure is reported.
        var failure: SyncResult? = null

        // Exercises made here, before the workouts that have them. One it refuses, or an older server, does no harm:
        // it stays an exercise of this phone, and its name is in the workouts all the same.
        var exercisesSent = false
        for ((id, body) in exercises.onlyHere()) {
            when (api.call { putExercise(id, ApiClient.jsonBody(body)) }) {
                is ApiResult.Offline -> return SyncResult.Offline
                is ApiResult.HttpError -> {}
                is ApiResult.Ok -> exercisesSent = true
            }
        }

        // 2. The outbox, in order. A refused item is blocked and the rest go on; a network or
        // server failure ends the run, to be retried later.
        for (item in outbox.all()) {
            if (item.blocked) continue
            when (val o = push(item)) {
                PushOutcome.Done -> outbox.delete(item.id)
                is PushOutcome.Blocked -> outbox.failed(item.id, o.message, clock.now(), blocked = true)
                is PushOutcome.Stop -> {
                    outbox.failed(item.id, o.result.encode(), clock.now(), blocked = false)
                    return o.result
                }
            }
        }

        // 3. Templates changed elsewhere since the last pull.
        val sinceRev = meta.get(MetaKeys.TEMPLATES_REV)?.toLongOrNull() ?: 0
        when (val r = api.call { templates(sinceRev) }) {
            is ApiResult.Offline -> return SyncResult.Offline
            is ApiResult.HttpError -> failure = r.failed()
            is ApiResult.Ok -> templates.applyServer(r.value.templates, r.value.rev)
        }

        // 4. The exercise library: once after the app starts, on "Sync now", daily, or when empty.
        // The user edits exercises on the web page (per side, the bar, notes), so it is not kept long.
        if (forceHistory || exercisesSent || !libraryFetched || exercises.count() == 0 || isOlderThan(MetaKeys.LAST_LIBRARY_SYNC, LIBRARY_MAX_AGE_MS)) {
            when (val r = api.call { exercises() }) {
                is ApiResult.Offline -> return SyncResult.Offline
                is ApiResult.HttpError -> failure = failure ?: r.failed()
                is ApiResult.Ok -> {
                    renames.follow(r.value.exercises)
                    exercises.replaceLibrary(r.value.exercises)
                    stamp(MetaKeys.LAST_LIBRARY_SYNC)
                    libraryFetched = true
                }
            }
        }

        // 5. The history: once after the app starts, hourly, or when asked.
        if (forceHistory || !historyFetched || isOlderThan(MetaKeys.LAST_HISTORY_SYNC, HISTORY_MAX_AGE_MS)) {
            val list = when (val r = api.call { workouts(WORKOUTS_LIMIT) }) {
                is ApiResult.Offline -> return SyncResult.Offline
                is ApiResult.HttpError -> { failure = failure ?: r.failed(); null }
                is ApiResult.Ok -> r.value
            }
            if (list != null) {
                when (val r = api.call { allEntries() }) {
                    is ApiResult.Offline -> return SyncResult.Offline
                    is ApiResult.HttpError -> failure = failure ?: r.failed()
                    is ApiResult.Ok -> {
                        history.applyServerHistory(list.workouts, r.value.entries, list.complete)
                        stamp(MetaKeys.LAST_HISTORY_SYNC)
                        historyFetched = true
                    }
                }
            }
        }

        // 6. Body weight, when the server's is newer.
        when (val r = api.call { bodyweight() }) {
            is ApiResult.Offline -> return SyncResult.Offline
            is ApiResult.HttpError -> failure = failure ?: r.failed()
            is ApiResult.Ok -> r.value.bodyweight?.let { settings.adoptBodyweight(it, r.value.date) }
        }

        return failure ?: SyncResult.Ok
    }

    private suspend fun push(item: OutboxEntity): PushOutcome = when (item.kind) {
        OutboxKind.PutTemplate -> pushTemplate(item.key)
        OutboxKind.DeleteTemplate -> deleteTemplate(item.key)
        OutboxKind.PutWorkout -> pushWorkout(item)
        OutboxKind.DeleteWorkout -> deleteWorkout(item.key)
    }

    /**
     * Uploads a finished workout with the entries as stored. A retry of a workout the server
     * already has is harmless (`changed: false`). A clash on the exact start ms moves the start
     * 1 ms later, here and on the server, and tries again.
     */
    private suspend fun pushWorkout(item: OutboxEntity): PushOutcome {
        val key = item.key
        repeat(MAX_START_SHIFTS + 1) {
            val w = workouts.get(key) ?: return PushOutcome.Done
            val entries = workouts.entries(key).map { it.toEntry() }
            if (entries.isEmpty()) return PushOutcome.Blocked("The workout has no sets")
            // The server carries the values over into the template; the template pull
            // below picks the change up in this same run.
            val layout = if (w.templateId == null) null else FinishLayout.ofStored(w.structure)
            val update = if (w.carried) TemplateUpdate.None.api else w.templateUpdate
            var r = api.call { putWorkout(key, ApiClient.workoutBody(entries, w.templateId, update, w.swaps, layout, imported = w.source.imported)) }
            if (r is ApiResult.HttpError && r.code == 422 && layout != null) {
                // The layout only helps the carry-over: never let it keep the workout from the server.
                r = api.call { putWorkout(key, ApiClient.workoutBody(entries, w.templateId, update, w.swaps, imported = w.source.imported)) }
            }
            when (r) {
                is ApiResult.Ok -> {
                    r.value.template?.let { t -> _carryOvers.update { it + (key to t) } }
                    // Changed again while uploading: the newer item uploads it next.
                    if (outbox.forKey(key).all { it.id == item.id }) workouts.setSyncState(key, SyncState.Uploaded)
                    return PushOutcome.Done
                }
                is ApiResult.Offline -> return PushOutcome.Stop(SyncResult.Offline)
                is ApiResult.HttpError -> {
                    if (r.code != 409) {
                        if (!r.retryable) workouts.setSyncState(key, SyncState.Failed)
                        return r.outcome()
                    }
                    when (val there = api.call { workout(w.start.toString()) }) {
                        is ApiResult.Offline -> return PushOutcome.Stop(SyncResult.Offline)
                        is ApiResult.HttpError -> {}
                        is ApiResult.Ok -> if (SameSets.same(entries, there.value.entries)) {
                            takeOver(w, there.value)
                            return PushOutcome.Done
                        }
                    }
                    db.withTransaction {
                        workouts.put(w.copy(start = w.start + 1), entries.mapIndexed { i, e -> EntryEntity.of(key, i, e.copy(start = e.start + 1)) })
                    }
                }
            }
        }
        workouts.setSyncState(key, SyncState.Failed)
        return PushOutcome.Blocked("Another workout starts at the same time")
    }

    /**
     * The server has this workout already, under another id: both imported the same file, or it was exported there and
     * imported here. It is the server's from now on, and not sent.
     */
    private suspend fun takeOver(w: WorkoutEntity, there: WorkoutDto) = db.withTransaction {
        val key = there.clientId ?: WorkoutEntity.importedKey(there.start)
        val entries = workouts.entries(w.key).map { it.copy(workoutKey = key) }
        workouts.delete(listOf(w.key))
        workouts.put(w.copy(key = key, clientId = there.clientId, source = WorkoutSource.of(there.source), syncState = SyncState.Uploaded), entries)
    }

    sealed interface UndoResult {
        data object Undone : UndoResult
        /** 409: nothing to undo, or the template changed since. */
        data object Nothing : UndoResult
        data object Offline : UndoResult
        data class Failed(val message: String) : UndoResult
    }

    /**
     * Takes back the last carry-over into template [id] (POST /templates/{id}/undo), then syncs so
     * the restored template arrives through since_rev like any other change. One the phone made it takes back itself.
     */
    suspend fun undoTemplate(id: String): UndoResult {
        if (templates.undoCarryOver(id)) {
            run()
            return UndoResult.Undone
        }
        if (!hasServer()) return UndoResult.Nothing
        val result = when (val r = api.call { undoTemplate(id) }) {
            is ApiResult.Ok -> UndoResult.Undone
            is ApiResult.Offline -> return UndoResult.Offline
            is ApiResult.HttpError -> if (r.code == 409) UndoResult.Nothing else UndoResult.Failed(r.message)
        }
        run()
        return result
    }

    private suspend fun deleteWorkout(key: String): PushOutcome =
        when (val r = api.call { deleteWorkout(key) }) {
            is ApiResult.Ok -> PushOutcome.Done
            is ApiResult.HttpError -> if (r.code == 404) PushOutcome.Done else r.outcome()
            is ApiResult.Offline -> PushOutcome.Stop(SyncResult.Offline)
        }

    private suspend fun pushTemplate(id: String, withBaseRev: Boolean = true): PushOutcome {
        val local = templates.entity(id) ?: return PushOutcome.Done
        if (local.deleted) return PushOutcome.Done
        val template = TemplateRepo.decode(local.body)
        val baseRev = local.serverRev.takeIf { withBaseRev }
        return when (val r = api.call { putTemplate(id, ApiClient.templateBody(template, baseRev)) }) {
            is ApiResult.Ok -> {
                templates.pushed(id, r.value.rev, local.version)
                PushOutcome.Done
            }
            // Changed elsewhere since our copy: this device's edit is the newer one, so it wins.
            is ApiResult.HttpError -> if (r.code == 409 && withBaseRev) pushTemplate(id, withBaseRev = false) else r.outcome()
            is ApiResult.Offline -> PushOutcome.Stop(SyncResult.Offline)
        }
    }

    private suspend fun deleteTemplate(id: String): PushOutcome =
        when (val r = api.call { deleteTemplate(id) }) {
            is ApiResult.Ok -> { templates.deleteConfirmed(id); PushOutcome.Done }
            is ApiResult.HttpError -> if (r.code == 404) { templates.deleteConfirmed(id); PushOutcome.Done } else r.outcome()
            is ApiResult.Offline -> PushOutcome.Stop(SyncResult.Offline)
        }

    private suspend fun isOlderThan(key: String, maxAgeMs: Long): Boolean {
        val at = meta.get(key)?.toLongOrNull() ?: return true
        return clock.now() - at > maxAgeMs || at > clock.now()
    }

    private suspend fun stamp(key: String) = meta.put(SyncMetaEntity(key, clock.now().toString()))

    private fun ApiResult.HttpError.failed() = SyncResult.Failed(message, retryable)

    private fun ApiResult.HttpError.outcome(): PushOutcome =
        if (retryable) PushOutcome.Stop(failed()) else PushOutcome.Blocked(message)

    companion object {
        const val LIBRARY_MAX_AGE_MS = 24 * 60 * 60 * 1000L
        const val HISTORY_MAX_AGE_MS = 60 * 60 * 1000L
        /** More than there will ever be. */
        const val WORKOUTS_LIMIT = 100_000
        const val MAX_START_SHIFTS = 5
    }
}

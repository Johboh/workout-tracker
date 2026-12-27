package dev.johboh.workouttracker.data.repo

import androidx.room.withTransaction
import dev.johboh.workouttracker.data.db.AppDatabase
import dev.johboh.workouttracker.data.db.EntryEntity
import dev.johboh.workouttracker.data.db.SyncState
import dev.johboh.workouttracker.data.db.WorkoutEntity
import dev.johboh.workouttracker.data.db.WorkoutSource
import dev.johboh.workouttracker.data.net.WorkoutSummaryDto
import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.stats.WorkoutRecords
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withContext

/** Logged workouts from all sources, kept locally so history works offline. */
class HistoryRepo(
    private val db: AppDatabase,
    private val templates: TemplateRepo? = null,
    private val hasServer: Flow<Boolean> = flowOf(true),
) {
    private val dao = db.workouts()

    fun observeWorkouts(): Flow<List<WorkoutEntity>> = dao.observeAll()

    fun observeCount(): Flow<Int> = dao.observeCount()

    /**
     * All workouts are here: there is no server, or the history has been pulled at least once. Before that an exercise with no
     * sets here may well have some on the server, so "a first time is a record" must not apply.
     */
    suspend fun pulled(): Boolean = observePulled().first()

    /** [pulled], as it changes: on the first sync it turns true after the workouts are stored. */
    fun observePulled(): Flow<Boolean> =
        combine(db.syncMeta().observe(dev.johboh.workouttracker.data.db.MetaKeys.LAST_HISTORY_SYNC), hasServer) { at, server -> at != null || !server }.distinctUntilChanged()

    suspend fun workout(key: String): WorkoutEntity? = dao.get(key)

    suspend fun entries(key: String): List<Entry> = dao.entries(key).map { it.toEntry() }

    /** Every logged set of the workouts started at [since] or later, oldest first. */
    suspend fun entriesSince(since: Long): List<Entry> = dao.entriesSince(since).map { it.toEntry() }

    /** In how many exercises each workout set a record, by its key; none before the history was pulled. */
    suspend fun records(fields: (String) -> List<Field>): Map<String, Int> {
        if (!pulled()) return emptyMap()
        val sets = dao.entriesSince(0).map { it.workoutKey to it.toEntry() }
        return withContext(Dispatchers.Default) { WorkoutRecords.of(sets, fields) }
    }

    /** The latest workout of each name, with its sets: to make saved workouts of. */
    suspend fun latestByName(): Map<String, List<Entry>> =
        dao.all().filter { it.name.isNotBlank() }.sortedByDescending { it.start }.distinctBy { it.name.trim().lowercase() }
            .associate { it.name to entries(it.key) }.filterValues { it.isNotEmpty() }

    /** "Last time": the sets of [exercise] in the latest workout before [before]. */
    suspend fun lastSession(exercise: String, before: Long): List<Entry> =
        dao.lastSession(exercise, before).map { it.toEntry() }

    /**
     * The sets of [exercise] in each workout before [before] done from the saved workout
     * [templateId], or by its [name] (done before the app, or elsewhere); with both null, in any
     * workout. Newest workout first.
     */
    suspend fun sessionsOf(exercise: String, templateId: String?, name: String?, before: Long): List<List<Entry>> =
        dao.sessionsOf(exercise, templateId, name, before).groupBy { it.workoutKey }.values.map { rows -> rows.map { it.toEntry() } }

    /**
     * The dumbbells (or kettlebells) there are for [exercise], from what was lifted with them:
     * each at least twice, so a slip of the finger is not taken for one. Empty for other exercises.
     */
    suspend fun handWeights(exercise: String): List<Double> = dao.handWeights(exercise, workouts = 2)

    /** Every logged set of [exercise], oldest first. */
    suspend fun exerciseHistory(exercise: String): List<Entry> = dao.history(exercise).map { it.toEntry() }

    fun observeWorkout(key: String): Flow<WorkoutEntity?> = dao.observe(key)

    /** How long the latest workouts named [name] took, newest first: for the estimate. */
    suspend fun recentDurations(name: String, limit: Int = 5): List<Long> =
        dao.recentByName(name, limit).mapNotNull { w -> w.end?.let { it - w.start } }

    /** Every logged set of [exercise], by workout (key → sets), newest workout first. */
    suspend fun exerciseHistoryByWorkout(exercise: String): List<Pair<String, List<Entry>>> =
        dao.history(exercise).groupBy { it.workoutKey }
            .map { (key, rows) -> key to rows.map { it.toEntry() } }
            .sortedByDescending { it.second.first().start }

    /**
     * Deletes a workout here and queues its removal on the server, in one transaction: the app's
     * own and imported ones alike (any workout with a client_id). A pending upload of it is
     * replaced: if it never reached the server, the DELETE finds nothing, which counts as done.
     */
    suspend fun deleteWorkout(key: String, now: Long): Boolean = db.withTransaction {
        val w = dao.get(key) ?: return@withTransaction false
        if (w.clientId == null) return@withTransaction false
        dao.delete(listOf(key))
        templates?.deletedWorkout(w)
        db.outbox().enqueue(dev.johboh.workouttracker.data.db.OutboxKind.DeleteWorkout, key, now)
        true
    }

    /** Exercises by the number of local workouts they appear in, most first. */
    suspend fun exerciseUses(): Map<String, Int> = dao.exerciseUses().associate { it.exercise to it.uses }

    data class MergeResult(
        val imported: Int,
        val app: Int,
        val removed: Int,
        /** App workouts left alone because a local change is still waiting to be uploaded. */
        val keptLocal: Int,
    )

    /**
     * Applies the server's history, in one transaction. Every workout, imported or the app's own, is
     * stored under its client_id (imported ones that have none under "imported:<start>"):
     * - it is taken from the server unless the local copy has changes not yet uploaded;
     * - uploaded workouts the server no longer has were deleted elsewhere and go here too.
     *
     * Deleting needs the whole list: when [complete] is false (the list hit the server's limit) or
     * the server returned no workouts at all, nothing is deleted. A summary without entries is
     * skipped rather than stored empty.
     */
    suspend fun applyServerHistory(
        summaries: List<WorkoutSummaryDto>,
        entries: List<Entry>,
        complete: Boolean,
    ): MergeResult = db.withTransaction {
        val byStart = entries.groupBy { it.start }
        val mayDelete = complete && summaries.isNotEmpty()

        val serverKeys = HashSet<String>()
        var importedCount = 0
        var appCount = 0
        var keptLocal = 0
        for (s in summaries) {
            val said = WorkoutSource.of(s.source)
            val key = s.clientId ?: if (said.imported) WorkoutEntity.importedKey(s.start) else continue
            serverKeys += key
            val local = dao.get(key)
            // A server before 0.3.0 takes what was imported here for the app's own.
            val source = if (local?.source == WorkoutSource.External) WorkoutSource.External else said
            if (local != null && local.syncState != SyncState.Uploaded) {
                keptLocal++
                continue
            }
            val es = byStart[s.start] ?: continue
            // Keep the stored blocks only while they still describe these entries.
            val same = local != null && dao.entries(key).map(EntryEntity::toEntry) == es
            val w = entity(key, source, s.clientId, s, es, local?.structure?.takeIf { same })
            dao.put(w.copy(templateUpdate = local?.templateUpdate, carried = local?.carried == true, importId = local?.importId?.takeIf { same }), rows(key, es))
            if (source == WorkoutSource.App) appCount++ else importedCount++
        }

        var removed = 0
        if (mayDelete) {
            val gone = WorkoutSource.entries.flatMap { dao.bySource(it) }
                .filter { it.syncState == SyncState.Uploaded && it.key !in serverKeys }
                .map { it.key }
            gone.chunked(DELETE_AT_ONCE).forEach { dao.delete(it) }
            removed = gone.size
        }

        MergeResult(importedCount, appCount, removed, keptLocal)
    }

    private fun entity(
        key: String,
        source: WorkoutSource,
        clientId: String?,
        s: WorkoutSummaryDto,
        es: List<Entry>,
        structure: String?,
    ) = WorkoutEntity(
        key = key,
        source = source,
        clientId = clientId,
        start = s.start,
        end = s.end ?: es.first().end,
        name = s.name,
        comment = es.first().workoutComment,
        syncState = SyncState.Uploaded,
        setCount = es.size,
        exercises = es.map { it.exercise }.distinct(),
        structure = structure,
        templateId = s.templateId,
        swaps = s.swaps,
    )

    private fun rows(key: String, es: List<Entry>) = es.mapIndexed { i, e -> EntryEntity.of(key, i, e) }

    private companion object {
        /** SQLite before Android 11 takes at most 999 values in a query. */
        const val DELETE_AT_ONCE = 500
    }
}

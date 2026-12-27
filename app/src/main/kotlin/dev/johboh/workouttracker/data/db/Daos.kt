package dev.johboh.workouttracker.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
abstract class ExerciseDao {
    @Query("SELECT * FROM exercise ORDER BY name")
    abstract fun observeAll(): Flow<List<ExerciseEntity>>

    @Query("SELECT * FROM exercise")
    abstract suspend fun all(): List<ExerciseEntity>

    @Query("SELECT * FROM exercise WHERE name = :name")
    abstract suspend fun get(name: String): ExerciseEntity?

    /** The exercises whose numbers are per hand or side, that are loaded on a bar, or that have a setup. */
    @Query("SELECT name, per_side, per_hand, bar_kg, setup, fields, logged_fields FROM exercise WHERE per_side OR per_hand OR bar_kg IS NOT NULL OR setup != '[]'")
    abstract fun observeHowLogged(): Flow<List<HowLoggedRow>>

    @Query("SELECT COUNT(*) FROM exercise")
    abstract fun observeCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM exercise")
    abstract suspend fun count(): Int

    @Query("DELETE FROM exercise")
    protected abstract suspend fun clear()

    @Insert
    protected abstract suspend fun insertAll(list: List<ExerciseEntity>)

    @Transaction
    open suspend fun replaceAll(list: List<ExerciseEntity>) {
        clear()
        insertAll(list)
    }

    @Insert
    abstract suspend fun insert(e: ExerciseEntity)

    @Query("DELETE FROM exercise WHERE name = :name")
    abstract suspend fun delete(name: String)

    @androidx.room.Update
    abstract suspend fun update(e: ExerciseEntity)

    @Query("SELECT * FROM exercise_override")
    abstract suspend fun overrides(): List<ExerciseOverrideEntity>

    @Upsert
    abstract suspend fun putOverride(o: ExerciseOverrideEntity)

    @Query("DELETE FROM exercise_override WHERE name IN (:names)")
    abstract suspend fun deleteOverrides(names: List<String>)
}

/** How often an exercise appears in the local history: the "Most used" order. */
data class ExerciseUse(val exercise: String, val uses: Int)

@Dao
abstract class WorkoutDao {
    @Query("SELECT * FROM workout ORDER BY start DESC")
    abstract fun observeAll(): Flow<List<WorkoutEntity>>

    @Query("SELECT COUNT(*) FROM workout")
    abstract suspend fun count(): Int

    @Query("SELECT * FROM workout")
    abstract suspend fun all(): List<WorkoutEntity>

    @androidx.room.Update
    abstract suspend fun update(w: WorkoutEntity)

    @Query("UPDATE entry SET exercise = :new WHERE exercise = :old")
    abstract suspend fun renameEntries(old: String, new: String)

    @Query("SELECT COUNT(*) FROM workout")
    abstract fun observeCount(): Flow<Int>

    @Query("SELECT * FROM workout WHERE `key` = :key")
    abstract suspend fun get(key: String): WorkoutEntity?

    @Query("SELECT * FROM workout WHERE `key` = :key")
    abstract fun observe(key: String): Flow<WorkoutEntity?>

    @Query("UPDATE workout SET sync_state = :state WHERE `key` = :key")
    abstract suspend fun setSyncState(key: String, state: SyncState)

    @Query("SELECT * FROM workout WHERE name = :name AND `end` IS NOT NULL ORDER BY start DESC LIMIT :limit")
    abstract suspend fun recentByName(name: String, limit: Int): List<WorkoutEntity>

    @Query("SELECT * FROM workout WHERE source = :source")
    abstract suspend fun bySource(source: WorkoutSource): List<WorkoutEntity>

    @Query("SELECT * FROM entry WHERE workout_key = :key ORDER BY idx")
    abstract suspend fun entries(key: String): List<EntryEntity>

    @Query("DELETE FROM workout WHERE `key` IN (:keys)")
    protected abstract suspend fun deleteChunk(keys: List<String>)

    /** Deletes workouts and, by cascade, their entries. */
    @Transaction
    open suspend fun delete(keys: Collection<String>) {
        keys.chunked(500).forEach { deleteChunk(it) }
    }

    @Upsert
    protected abstract suspend fun upsert(w: WorkoutEntity)

    @Query("DELETE FROM entry WHERE workout_key = :key")
    protected abstract suspend fun deleteEntries(key: String)

    @Insert
    protected abstract suspend fun insertEntries(list: List<EntryEntity>)

    @Query("UPDATE workout SET carried = 1 WHERE `key` = :key")
    abstract suspend fun setCarried(key: String)

    @Query("SELECT COUNT(*) FROM workout WHERE template_id = :templateId AND start > :start")
    abstract suspend fun laterFrom(templateId: String, start: Long): Int

    /** Writes a workout and replaces its entries. */
    @Transaction
    open suspend fun put(w: WorkoutEntity, entries: List<EntryEntity>) {
        upsert(w)
        deleteEntries(w.key)
        insertEntries(entries)
    }

    /** The sets of [exercise] in the latest workout before [before] that has it: "last time". */
    @Query(
        """SELECT * FROM entry WHERE exercise = :exercise AND workout_key = (
             SELECT workout_key FROM entry WHERE exercise = :exercise AND start < :before
             ORDER BY start DESC LIMIT 1)
           ORDER BY idx""",
    )
    abstract suspend fun lastSession(exercise: String, before: Long): List<EntryEntity>

    /**
     * The sets of [exercise] in the workouts before [before] done from the template [templateId] or
     * named [name]; with both null, in any workout. Newest workout first.
     */
    @Query(
        """SELECT en.* FROM entry en JOIN workout w ON w.`key` = en.workout_key
           WHERE en.exercise = :exercise AND en.start < :before
             AND ((:templateId IS NULL AND :name IS NULL) OR w.template_id = :templateId OR w.name = :name COLLATE NOCASE)
           ORDER BY en.start DESC, en.workout_key, en.idx""",
    )
    abstract suspend fun sessionsOf(exercise: String, templateId: String?, name: String?, before: Long): List<EntryEntity>

    /**
     * When [exercise] is done with dumbbells or kettlebells: the weights lifted in at least
     * [workouts] workouts with any exercise done with the same ones, lightest first. Else empty.
     */
    @Query(
        """SELECT en.weight FROM entry en JOIN exercise e ON e.name = en.exercise
           WHERE en.weight > 0 AND e.equipment = (
             SELECT equipment FROM exercise WHERE name = :exercise AND equipment IN ('dumbbell', 'kettlebell'))
           GROUP BY en.weight HAVING COUNT(DISTINCT en.workout_key) >= :workouts
           ORDER BY en.weight""",
    )
    abstract suspend fun handWeights(exercise: String, workouts: Int): List<Double>

    /** Every logged set of [exercise], oldest first: for records. */
    @Query("SELECT * FROM entry WHERE exercise = :exercise ORDER BY start, idx")
    abstract suspend fun history(exercise: String): List<EntryEntity>

    /** Every logged set of the workouts started at [since] or later, oldest first. */
    @Query("SELECT * FROM entry WHERE start >= :since ORDER BY start, idx")
    abstract suspend fun entriesSince(since: Long): List<EntryEntity>

    @Query("SELECT exercise, COUNT(DISTINCT workout_key) AS uses FROM entry GROUP BY exercise ORDER BY uses DESC, exercise")
    abstract suspend fun exerciseUses(): List<ExerciseUse>
}

/** How many workouts are left of an import. */
data class ImportLeft(@androidx.room.ColumnInfo(name = "import_id") val importId: Long, val workouts: Int)

@Dao
interface ImportDao {
    @Insert
    suspend fun add(i: ImportEntity): Long

    @Query("SELECT * FROM workout_import ORDER BY id DESC")
    suspend fun all(): List<ImportEntity>

    @Query("SELECT * FROM workout_import WHERE id = :id")
    suspend fun get(id: Long): ImportEntity?

    @Query("UPDATE workout_import SET undone_at = :at WHERE id = :id")
    suspend fun setUndone(id: Long, at: Long)

    @Query("SELECT import_id, COUNT(*) AS workouts FROM workout WHERE import_id IS NOT NULL GROUP BY import_id")
    suspend fun left(): List<ImportLeft>

    @Query("SELECT `key` FROM workout WHERE import_id = :id")
    suspend fun keysOf(id: Long): List<String>
}

@Dao
abstract class TemplateDao {
    @Query("SELECT * FROM template WHERE deleted = 0")
    abstract fun observeLive(): Flow<List<TemplateEntity>>

    @Query("SELECT * FROM template")
    abstract suspend fun all(): List<TemplateEntity>

    @Query("SELECT COUNT(*) FROM template WHERE deleted = 0")
    abstract fun observeCount(): Flow<Int>

    @Query("SELECT * FROM template WHERE id = :id")
    abstract suspend fun get(id: String): TemplateEntity?

    @Query("SELECT * FROM template WHERE id = :id AND deleted = 0")
    abstract fun observe(id: String): Flow<TemplateEntity?>

    @Upsert
    abstract suspend fun upsert(t: TemplateEntity)

    @Query("DELETE FROM template WHERE id = :id")
    abstract suspend fun deleteById(id: String)

    /** After a successful PUT of [version]: store the rev; clear dirty only if not edited since. */
    @Query(
        """UPDATE template SET server_rev = :rev,
             dirty = CASE WHEN version = :version THEN 0 ELSE dirty END
           WHERE id = :id""",
    )
    abstract suspend fun markPushed(id: String, rev: Long, version: Int)

    @Query("UPDATE template SET last_used_at = :at WHERE id = :id")
    abstract suspend fun setLastUsed(id: String, at: Long)
}

@Dao
abstract class OutboxDao {
    @Query("SELECT * FROM outbox ORDER BY id")
    abstract suspend fun all(): List<OutboxEntity>

    @Query("SELECT * FROM outbox ORDER BY id")
    abstract fun observeAll(): Flow<List<OutboxEntity>>

    @Query("SELECT * FROM outbox WHERE id = :id")
    abstract suspend fun get(id: Long): OutboxEntity?

    @Query("DELETE FROM outbox WHERE `key` = :key AND kind IN (:kinds)")
    protected abstract suspend fun deleteFamily(key: String, kinds: List<OutboxKind>)

    @Insert
    protected abstract suspend fun insert(item: OutboxEntity): Long

    /** Queues [kind] for [key], replacing anything pending for the same family and key. */
    @Transaction
    open suspend fun enqueue(kind: OutboxKind, key: String, now: Long): Long {
        deleteFamily(key, kind.siblings)
        return insert(OutboxEntity(kind = kind, key = key, createdAt = now))
    }

    @Query("DELETE FROM outbox WHERE id = :id")
    abstract suspend fun delete(id: Long)

    @Query("SELECT * FROM outbox WHERE `key` = :key ORDER BY id")
    abstract suspend fun forKey(key: String): List<OutboxEntity>

    @Query(
        """UPDATE outbox SET attempts = attempts + 1, last_error = :error, last_attempt_at = :at,
             blocked = :blocked WHERE id = :id""",
    )
    abstract suspend fun failed(id: Long, error: String, at: Long, blocked: Boolean)

    /** "Try again" on a blocked item. */
    @Query("UPDATE outbox SET blocked = 0 WHERE id = :id")
    abstract suspend fun unblock(id: Long)
}

@Dao
abstract class ActiveSessionDao {
    @Query("SELECT * FROM active_session WHERE slot = 0")
    abstract fun observe(): Flow<ActiveSessionEntity?>

    @Query("SELECT * FROM active_session WHERE slot = 0")
    abstract suspend fun get(): ActiveSessionEntity?

    /** Fails if a session exists: there is never a second one. */
    @Insert(onConflict = androidx.room.OnConflictStrategy.ABORT)
    abstract suspend fun insert(e: ActiveSessionEntity)

    @androidx.room.Update
    abstract suspend fun update(e: ActiveSessionEntity)

    @Query("DELETE FROM active_session")
    abstract suspend fun delete()
}

package dev.johboh.workouttracker.data.db

import androidx.room.AutoMigration
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * The local store. Each version comes with a migration that is tested. Destructive migration is never
 * enabled: losing the active workout or unsynced workouts is the one thing that must not happen.
 *
 * - v1: sync_meta.
 * - v2: exercise, exercise_override, workout, entry.
 * - v3: template, outbox.
 * - v4: active_session.
 * - v5: workout.template_id, workout.template_update.
 * - v6: workout.swaps (Swap exercise).
 * - v7: exercise.per_side, per_hand, bar_kg, note.
 * - v8: exercise.setup, entry.setup (the bench notch). The templates are pulled again in full, since
 *   the copies here were read before the app knew of "setup" and lack it.
 * - v9: entry.heart_rate.
 * - v10: exercise.name_sv is gone (the Swedish names).
 * - v11: exercise.aliases.
 * - v12: the same tables; every imported workout has the one source External.
 * - v13: what the app needs without a server: exercise.custom, edited, only_here; workout.carried, import_id;
 *   template.undo, carried_from; workout_import.
 */
@Database(
    entities = [
        SyncMetaEntity::class,
        ExerciseEntity::class,
        ExerciseOverrideEntity::class,
        WorkoutEntity::class,
        EntryEntity::class,
        TemplateEntity::class,
        OutboxEntity::class,
        ActiveSessionEntity::class,
        ImportEntity::class,
    ],
    version = 13,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4), AutoMigration(from = 4, to = 5), AutoMigration(from = 5, to = 6), AutoMigration(from = 6, to = 7), AutoMigration(from = 7, to = 8, spec = AppDatabase.PullTemplatesAgain::class), AutoMigration(from = 8, to = 9), AutoMigration(from = 9, to = 10, spec = AppDatabase.DropSwedishNames::class), AutoMigration(from = 10, to = 11), AutoMigration(from = 11, to = 12, spec = AppDatabase.OneImportedSource::class), AutoMigration(from = 12, to = 13)],
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun syncMeta(): SyncMetaDao
    abstract fun exercises(): ExerciseDao
    abstract fun workouts(): WorkoutDao
    abstract fun templates(): TemplateDao
    abstract fun outbox(): OutboxDao
    abstract fun activeSession(): ActiveSessionDao
    abstract fun imports(): ImportDao

    /** v8: forgets the templates' sync cursor, so the next sync pulls every template again. */
    class PullTemplatesAgain : androidx.room.migration.AutoMigrationSpec {
        override fun onPostMigrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
            db.execSQL("DELETE FROM sync_meta WHERE `key` = '${MetaKeys.TEMPLATES_REV}'")
        }
    }

    @androidx.room.DeleteColumn(tableName = "exercise", columnName = "name_sv")
    class DropSwedishNames : androidx.room.migration.AutoMigrationSpec

    /** v12: a workout is the app's own or an imported one; the app it came from is not told apart. */
    class OneImportedSource : androidx.room.migration.AutoMigrationSpec {
        override fun onPostMigrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
            db.execSQL("UPDATE workout SET source = 'External' WHERE source <> 'App'")
        }
    }

    companion object {
        const val NAME = "workout-tracker.db"
    }
}

/** Sync cursors and results that must change in the same transaction as the data they describe. */
@Entity(tableName = "sync_meta")
data class SyncMetaEntity(
    @PrimaryKey val key: String,
    val value: String,
)

@Dao
interface SyncMetaDao {
    @Query("SELECT value FROM sync_meta WHERE `key` = :key")
    suspend fun get(key: String): String?

    @Query("SELECT value FROM sync_meta WHERE `key` = :key")
    fun observe(key: String): Flow<String?>

    @Upsert
    suspend fun put(entity: SyncMetaEntity)

    @Query("DELETE FROM sync_meta WHERE `key` = :key")
    suspend fun delete(key: String)
}

/** The keys of sync_meta. */
object MetaKeys {
    const val LAST_SYNC_AT = "last_sync_at"
    const val LAST_SYNC_RESULT = "last_sync_result"
    const val LAST_LIBRARY_SYNC = "last_library_sync"
    const val LAST_HISTORY_SYNC = "last_history_sync"
    const val TEMPLATES_REV = "templates_rev"
    /** Which renamed exercises have been followed here ([dev.johboh.workouttracker.data.repo.ExerciseRenames]). */
    const val EXERCISE_NAMES = "exercise_names"
    /** Where the exercises here come from: a file and its version, or the server ([dev.johboh.workouttracker.data.library.LocalLibrary]). */
    const val LIBRARY_FROM = "library_from"
    /** When GitHub was last asked for newer exercises, and answered. */
    const val LIBRARY_LOOKED_AT = "library_looked_at"
    /** The server this phone synced with last ([dev.johboh.workouttracker.data.sync.ServerSwitch]). */
    const val SERVER = "server"
}

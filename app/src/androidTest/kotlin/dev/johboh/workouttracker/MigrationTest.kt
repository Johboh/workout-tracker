package dev.johboh.workouttracker

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.johboh.workouttracker.data.db.AppDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Every schema version migrates without losing data. */
@RunWith(AndroidJUnit4::class)
class MigrationTest {
    private val db = "migration-test"

    @get:Rule val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
    )

    @Test fun migrate1To2KeepsSyncMeta() {
        helper.createDatabase(db, 1).use {
            it.execSQL("INSERT INTO sync_meta (`key`, value) VALUES ('last_sync_at', '123')")
        }
        helper.runMigrationsAndValidate(db, 2, true).use {
            it.query("SELECT value FROM sync_meta WHERE `key` = 'last_sync_at'").use { c ->
                c.moveToFirst()
                assertEquals("123", c.getString(0))
            }
            // The new tables exist and are empty.
            for (table in listOf("exercise", "exercise_override", "workout", "entry")) {
                it.query("SELECT COUNT(*) FROM $table").use { c ->
                    c.moveToFirst()
                    assertEquals(table, 0, c.getInt(0))
                }
            }
        }
    }

    @Test fun migrate2To3KeepsHistoryAndAddsTemplates() {
        helper.createDatabase(db, 2).use {
            it.execSQL(
                "INSERT INTO workout (`key`, source, client_id, start, `end`, name, comment, sync_state, set_count, exercises, structure) " +
                    "VALUES ('old:1', 'Elsewhere', NULL, 1, 2, 'W', NULL, 'Uploaded', 1, '[\"Bench Press\"]', NULL)",
            )
            it.execSQL(
                "INSERT INTO exercise (name, type, categories, muscles, fields, volume_factor, logged_workouts, present) " +
                    "VALUES ('Bench Press', 'strength', '[]', '[]', '[\"weight\",\"reps\"]', 1, 3, 1)",
            )
        }
        helper.runMigrationsAndValidate(db, 3, true).use {
            it.query("SELECT name FROM workout WHERE `key` = 'old:1'").use { c ->
                c.moveToFirst()
                assertEquals("W", c.getString(0))
            }
            it.query("SELECT deprecated, name_sv FROM exercise WHERE name = 'Bench Press'").use { c ->
                c.moveToFirst()
                assertEquals(0, c.getInt(0))
                assertEquals(true, c.isNull(1))
            }
            for (table in listOf("template", "outbox")) {
                it.query("SELECT COUNT(*) FROM $table").use { c ->
                    c.moveToFirst()
                    assertEquals(table, 0, c.getInt(0))
                }
            }
        }
    }

    @Test fun migrate3To4AddsTheActiveSession() {
        helper.createDatabase(db, 3).use {
            it.execSQL(
                "INSERT INTO workout (`key`, source, client_id, start, `end`, name, comment, sync_state, set_count, exercises, structure) " +
                    "VALUES ('old:1', 'Elsewhere', NULL, 1, 2, 'W', NULL, 'Uploaded', 1, '[\"Bench Press\"]', NULL)",
            )
        }
        helper.runMigrationsAndValidate(db, 4, true).use {
            it.query("SELECT COUNT(*) FROM workout").use { c ->
                c.moveToFirst()
                assertEquals(1, c.getInt(0))
            }
            it.query("SELECT COUNT(*) FROM active_session").use { c ->
                c.moveToFirst()
                assertEquals(0, c.getInt(0))
            }
        }
    }

    @Test fun migrate4To5KeepsWorkoutsWithNoTemplate() {
        helper.createDatabase(db, 4).use {
            it.execSQL(
                "INSERT INTO workout (`key`, source, client_id, start, `end`, name, comment, sync_state, set_count, exercises, structure) " +
                    "VALUES ('c1', 'App', 'c1', 1, 2, 'W', NULL, 'Queued', 1, '[\"Bench Press\"]', NULL)",
            )
        }
        helper.runMigrationsAndValidate(db, 5, true).use {
            it.query("SELECT template_id, template_update FROM workout WHERE `key` = 'c1'").use { c ->
                c.moveToFirst()
                assertTrue(c.isNull(0))
                assertTrue(c.isNull(1))
            }
        }
    }

    @Test fun migrate5To6GivesWorkoutsNoSwaps() {
        helper.createDatabase(db, 5).use {
            it.execSQL(
                "INSERT INTO workout (`key`, source, client_id, start, `end`, name, comment, sync_state, set_count, exercises, structure, template_id, template_update) " +
                    "VALUES ('c1', 'App', 'c1', 1, 2, 'W', NULL, 'Uploaded', 1, '[\"Bench Press\"]', NULL, 't1', NULL)",
            )
        }
        helper.runMigrationsAndValidate(db, 6, true).use {
            it.query("SELECT swaps, template_id FROM workout WHERE `key` = 'c1'").use { c ->
                c.moveToFirst()
                assertEquals("[]", c.getString(0))
                assertEquals("t1", c.getString(1))
            }
        }
    }

    @Test fun migrate6To7GivesExercisesPlainTotalsAndNoBar() {
        helper.createDatabase(db, 6).use {
            it.execSQL(
                "INSERT INTO exercise (name, type, categories, muscles, fields, volume_factor, logged_workouts, present, deprecated) " +
                    "VALUES ('Bench Press', 'strength', '[]', '[]', '[\"weight\",\"reps\"]', 1, 3, 1, 0)",
            )
        }
        helper.runMigrationsAndValidate(db, 7, true).use {
            it.query("SELECT per_side, per_hand, bar_kg, note, logged_workouts FROM exercise WHERE name = 'Bench Press'").use { c ->
                c.moveToFirst()
                assertEquals(0, c.getInt(0))
                assertEquals(0, c.getInt(1))
                assertTrue(c.isNull(2))
                assertTrue(c.isNull(3))
                assertEquals(3, c.getInt(4))
            }
        }
    }

    @Test fun migrate7To8GivesNoSetupAndPullsTheTemplatesAgain() {
        helper.createDatabase(db, 7).use {
            it.execSQL(
                "INSERT INTO exercise (name, type, categories, muscles, fields, volume_factor, logged_workouts, present, deprecated, per_side, per_hand) " +
                    "VALUES ('Incline Bench Press', 'strength', '[]', '[]', '[\"weight\",\"reps\"]', 1, 3, 1, 0, 0, 0)",
            )
            it.execSQL(
                "INSERT INTO workout (`key`, source, client_id, start, `end`, name, comment, sync_state, set_count, exercises, structure, swaps) " +
                    "VALUES ('c1', 'App', 'c1', 1, 2, 'W', NULL, 'Uploaded', 1, '[\"Incline Bench Press\"]', NULL, '[]')",
            )
            it.execSQL(
                "INSERT INTO entry (workout_key, idx, workout, start, `end`, exercise, reps, warmup, max, fail) " +
                    "VALUES ('c1', 0, 'W', 1, 2, 'Incline Bench Press', 8, 0, 0, 0)",
            )
            it.execSQL("INSERT INTO sync_meta (`key`, value) VALUES ('templates_rev', '61')")
            it.execSQL("INSERT INTO sync_meta (`key`, value) VALUES ('last_sync_at', '123')")
        }
        helper.runMigrationsAndValidate(db, 8, true).use {
            it.query("SELECT setup FROM exercise WHERE name = 'Incline Bench Press'").use { c ->
                c.moveToFirst()
                assertEquals("[]", c.getString(0))
            }
            it.query("SELECT setup, reps FROM entry WHERE workout_key = 'c1'").use { c ->
                c.moveToFirst()
                assertTrue(c.isNull(0))
                assertEquals(8, c.getInt(1))
            }
            // Every template is pulled again on the next sync; the rest of sync_meta stays.
            it.query("SELECT `key` FROM sync_meta ORDER BY `key`").use { c ->
                c.moveToFirst()
                assertEquals(1, c.count)
                assertEquals("last_sync_at", c.getString(0))
            }
        }
    }

    @Test fun migrate8To9KeepsTheSetsWithoutAHeartRate() {
        helper.createDatabase(db, 8).use {
            it.execSQL(
                "INSERT INTO workout (`key`, source, client_id, start, `end`, name, comment, sync_state, set_count, exercises, structure, swaps) " +
                    "VALUES ('c1', 'Elsewhere', 'c1', 1, 2, 'W', NULL, 'Uploaded', 1, '[\"Rowing (Machine)\"]', NULL, '[]')",
            )
            it.execSQL(
                "INSERT INTO entry (workout_key, idx, workout, start, `end`, exercise, distance_km, warmup, max, fail) " +
                    "VALUES ('c1', 0, 'W', 1, 2, 'Rowing (Machine)', 5.0, 0, 0, 0)",
            )
        }
        helper.runMigrationsAndValidate(db, 9, true).use {
            it.query("SELECT heart_rate, distance_km FROM entry WHERE workout_key = 'c1'").use { c ->
                c.moveToFirst()
                assertTrue(c.isNull(0))
                assertEquals(5.0, c.getDouble(1), 0.0)
            }
            it.query("SELECT source FROM workout").use { c ->
                c.moveToFirst()
                assertEquals("Elsewhere", c.getString(0))
            }
        }
    }

    @Test fun migrate9To10DropsTheSwedishNameAndKeepsTheExercise() {
        helper.createDatabase(db, 9).use {
            it.execSQL(
                "INSERT INTO exercise (name, type, categories, muscles, fields, volume_factor, logged_workouts, present, name_sv, note) " +
                    "VALUES ('Squat', 'strength', '[]', '[]', '[\"weight\",\"reps\"]', 1, 3, 1, 'Knäböj', 'My note')",
            )
            it.execSQL(
                "INSERT INTO workout (`key`, source, client_id, start, `end`, name, comment, sync_state, set_count, exercises, structure, swaps) " +
                    "VALUES ('c1', 'App', 'c1', 1, 2, 'W', NULL, 'Queued', 1, '[\"Squat\"]', NULL, '[]')",
            )
        }
        helper.runMigrationsAndValidate(db, 10, true).use {
            it.query("SELECT * FROM exercise").use { c ->
                c.moveToFirst()
                assertEquals(1, c.count)
                assertEquals(-1, c.getColumnIndex("name_sv"))
                assertEquals("My note", c.getString(c.getColumnIndexOrThrow("note")))
                assertEquals(3, c.getInt(c.getColumnIndexOrThrow("logged_workouts")))
            }
            // A workout not sent yet is still there.
            it.query("SELECT `key`, sync_state FROM workout").use { c ->
                c.moveToFirst()
                assertEquals("c1", c.getString(0))
                assertEquals("Queued", c.getString(1))
            }
        }
    }

    @Test fun migrate10To11AddsOtherNamesAndKeepsWhatIsThere() {
        helper.createDatabase(db, 10).use {
            it.execSQL(
                "INSERT INTO exercise (name, type, categories, muscles, fields, volume_factor, logged_workouts, present, note) " +
                    "VALUES ('Squat', 'strength', '[]', '[]', '[\"weight\",\"reps\"]', 1, 3, 1, 'My note')",
            )
            it.execSQL(
                "INSERT INTO workout (`key`, source, client_id, start, `end`, name, comment, sync_state, set_count, exercises, structure, swaps) " +
                    "VALUES ('c1', 'App', 'c1', 1, 2, 'W', NULL, 'Queued', 1, '[\"Squat\"]', NULL, '[]')",
            )
        }
        helper.runMigrationsAndValidate(db, 11, true).use {
            it.query("SELECT aliases, note FROM exercise").use { c ->
                c.moveToFirst()
                assertEquals("[]", c.getString(0))
                assertEquals("My note", c.getString(1))
            }
            it.query("SELECT `key`, sync_state FROM workout").use { c ->
                c.moveToFirst()
                assertEquals("c1", c.getString(0))
                assertEquals("Queued", c.getString(1))
            }
        }
    }

    @Test fun migrate11To12MakesEveryImportedWorkoutExternal() {
        helper.createDatabase(db, 11).use {
            for ((key, source) in listOf("a" to "App", "b" to "Elsewhere", "c" to "External")) {
                it.execSQL(
                    "INSERT INTO workout (`key`, source, client_id, start, `end`, name, comment, sync_state, set_count, exercises, structure, swaps) " +
                        "VALUES ('$key', '$source', '$key', 1, 2, 'W', NULL, 'Uploaded', 1, '[\"Squat\"]', NULL, '[]')",
                )
            }
            it.execSQL(
                "INSERT INTO entry (workout_key, idx, workout, start, `end`, exercise, weight, reps, warmup, max, fail) " +
                    "VALUES ('b', 0, 'W', 1, 2, 'Squat', 50.0, 5, 0, 0, 0)",
            )
        }
        helper.runMigrationsAndValidate(db, 12, true).use {
            it.query("SELECT source FROM workout ORDER BY `key`").use { c ->
                val found = buildList { while (c.moveToNext()) add(c.getString(0)) }
                assertEquals(listOf("App", "External", "External"), found)
            }
            it.query("SELECT weight, reps FROM entry WHERE workout_key = 'b'").use { c ->
                c.moveToFirst()
                assertEquals(50.0, c.getDouble(0), 0.0)
                assertEquals(5, c.getInt(1))
            }
        }
    }

    @Test fun migrate12To13KeepsWhatIsThere() {
        helper.createDatabase(db, 12).use {
            it.execSQL(
                "INSERT INTO exercise (name, type, categories, muscles, fields, volume_factor, logged_workouts, present, exercise_id, note) " +
                    "VALUES ('Squat', 'strength', '[]', '[]', '[\"weight\",\"reps\"]', 1, 3, 1, 'squat', 'Mine')",
            )
            it.execSQL(
                "INSERT INTO workout (`key`, source, client_id, start, `end`, name, comment, sync_state, set_count, exercises, structure, template_id) " +
                    "VALUES ('c1', 'App', 'c1', 1, 2, 'W', NULL, 'Queued', 1, '[\"Squat\"]', NULL, 't1')",
            )
            it.execSQL(
                "INSERT INTO entry (workout_key, idx, workout, start, `end`, exercise, reps, warmup, max, fail) " +
                    "VALUES ('c1', 0, 'W', 1, 2, 'Squat', 8, 0, 0, 0)",
            )
            it.execSQL("INSERT INTO template (id, name, body, server_rev, dirty, deleted, updated_at, version) VALUES ('t1', 'W', '{}', 4, 0, 0, 1, 2)")
        }
        helper.runMigrationsAndValidate(db, 13, true).use {
            it.query("SELECT note, custom, only_here, edited FROM exercise").use { c ->
                c.moveToFirst()
                assertEquals(listOf("Mine", "0", "0", "[]"), (0..3).map(c::getString))
            }
            it.query("SELECT w.sync_state, w.carried, w.import_id, e.reps FROM workout w JOIN entry e ON e.workout_key = w.`key`").use { c ->
                c.moveToFirst()
                assertEquals(listOf("Queued", "0", null, "8"), (0..3).map(c::getString))
            }
            it.query("SELECT server_rev, undo, carried_from FROM template").use { c ->
                c.moveToFirst()
                assertEquals(listOf("4", null, null), (0..2).map(c::getString))
            }
        }
    }
}

package dev.johboh.workouttracker.data.repo

import android.app.Application
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import dev.johboh.workouttracker.TestData
import dev.johboh.workouttracker.data.db.OutboxKind
import dev.johboh.workouttracker.data.db.SyncState
import dev.johboh.workouttracker.data.settings.SettingsStore
import dev.johboh.workouttracker.domain.format.FinishInfo
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.SessionMode
import dev.johboh.workouttracker.domain.session.SessionFactory
import dev.johboh.workouttracker.domain.session.SessionOps
import dev.johboh.workouttracker.domain.session.ExerciseLookup
import dev.johboh.workouttracker.domain.model.ExerciseRef
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Train again, Edit and Delete on logged workouts. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class HistoryActionsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val db = TestData.memDb()
    private val clock = TestData.FakeClock()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val sessions = SessionRepo(db, clock)
    private val history = HistoryRepo(db)
    private val settings = SettingsStore(PreferenceDataStoreFactory.create(scope = scope) { File(tmp.root, "s.preferences_pb") })
    private val starter = SessionStarter(sessions, TemplateRepo(db, clock), ExerciseRepo(db, clock), history, settings, clock)
    private val saver = WorkoutSaver(db, sessions, clock)

    @After fun close() {
        db.close()
        scope.cancel()
    }

    /** Saves the golden Power & EMOM as an app workout; returns its key. */
    private suspend fun saved(): String {
        val golden = TestData.golden("power-emom")
        val s = SessionFactory.fromEntries(golden, "app-1", keepTicks = true, now = 0, fallbackBodyweight = 72.0, lookup = ExerciseLookup { ExerciseRef(it, emptyList()) })
        sessions.start(s)
        val first = golden.first()
        saver.finish(FinishInfo(first.workout, first.start, first.end!!, first.workoutComment))
        db.outbox().all().forEach { db.outbox().delete(it.id) }
        return "app-1"
    }

    @Test fun `edit then finish replaces the workout under the same client_id`() = runTest {
        val key = saved()
        val before = history.workout(key)!!
        assertEquals(SessionStarter.Result.Started, starter.edit(key))
        val s = sessions.current()!!
        assertEquals(key, s.clientId)
        assertEquals(SessionMode.Edit(before.start, before.end!!), s.mode)
        // Change a set's reps and move the start an hour earlier.
        val ex = s.blocks.flatMap { it.exercises }.first { Field.Reps in it.fields }
        val set = ex.sets.first()
        sessions.update { SessionOps.setValue(it, set.id, Field.Reps, 99.0) }
        val newStart = before.start - 3_600_000
        saver.finish(FinishInfo(before.name, newStart, before.end!!, null))

        val after = history.workout(key)!!
        assertEquals(newStart, after.start)
        assertEquals(SyncState.Queued, after.syncState)
        assertEquals(before.setCount, after.setCount)
        assertEquals(99, history.entries(key).first { it.exercise == ex.name }.reps)
        assertTrue(history.entries(key).all { it.start == newStart })
        assertEquals(listOf(OutboxKind.PutWorkout to key), db.outbox().all().map { it.kind to it.key })
        assertNull(sessions.current())
    }

    @Test fun `train again starts a new workout with the same values, none done`() = runTest {
        val key = saved()
        assertEquals(SessionStarter.Result.Started, starter.trainAgain(key))
        val s = sessions.current()!!
        assertFalse(s.clientId == key)
        assertEquals(SessionMode.Live, s.mode)
        assertEquals(clock.now, s.startedAt)
        assertTrue(s.sets.none { it.done })
        val logged = history.entries(key)
        assertEquals(logged.map { it.exercise }.distinct(), s.blocks.flatMap { b -> b.exercises.map { it.name } }.distinct())
        assertEquals(logged.first().weight, s.blocks.first().exercises.first().sets.first().values.weight)
        // Only one workout at a time.
        assertEquals(SessionStarter.Result.AlreadyRunning, starter.trainAgain(key))
    }

    @Test fun `delete removes the workout and queues the DELETE in place of a pending upload`() = runTest {
        val key = saved()
        db.outbox().enqueue(OutboxKind.PutWorkout, key, clock.now)
        assertTrue(history.deleteWorkout(key, clock.now))
        assertNull(history.workout(key))
        assertTrue(history.entries(key).isEmpty())
        assertEquals(listOf(OutboxKind.DeleteWorkout to key), db.outbox().all().map { it.kind to it.key })
    }

    @Test fun `imported workouts with a client_id are edited and deleted like the app's own`() = runTest {
        val es = TestData.workout("TEST Import", 1_700_000_000_000)
        val id = "0b6c5f0e-1d1a-4c55-9a43-7b0f6d1e2a33"
        history.applyServerHistory(listOf(TestData.summary(es, "other-app").copy(clientId = id)), es, complete = true)
        assertEquals(dev.johboh.workouttracker.data.db.WorkoutSource.External, history.workout(id)!!.source)
        assertEquals(SessionStarter.Result.Started, starter.edit(id))
        assertEquals(id, sessions.current()!!.clientId)
        sessions.discard()
        assertTrue(history.deleteWorkout(id, clock.now))
        assertNull(history.workout(id))
        assertEquals(listOf(OutboxKind.DeleteWorkout to id), db.outbox().all().map { it.kind to it.key })
    }

    @Test fun `imported workouts without a client_id (an older server) are not edited or deleted`() = runTest {
        val es = TestData.workout("TEST Import", 1_700_000_000_000)
        history.applyServerHistory(listOf(TestData.summary(es, "other-app")), es, complete = true)
        val key = dev.johboh.workouttracker.data.db.WorkoutEntity.importedKey(es.first().start)
        assertEquals(SessionStarter.Result.NotFound, starter.edit(key))
        assertFalse(history.deleteWorkout(key, clock.now))
        assertEquals(SessionStarter.Result.Started, starter.trainAgain(key))
    }
}

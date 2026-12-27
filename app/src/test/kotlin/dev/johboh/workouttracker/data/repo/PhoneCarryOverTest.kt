package dev.johboh.workouttracker.data.repo

import android.app.Application
import dev.johboh.workouttracker.TestData
import dev.johboh.workouttracker.data.db.OutboxKind
import dev.johboh.workouttracker.data.db.SyncState
import dev.johboh.workouttracker.domain.format.FinishInfo
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.ExerciseKind
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.TBlock
import dev.johboh.workouttracker.domain.model.TExercise
import dev.johboh.workouttracker.domain.model.TSet
import dev.johboh.workouttracker.domain.model.Template
import dev.johboh.workouttracker.domain.session.ExerciseLookup
import dev.johboh.workouttracker.domain.session.SessionFactory
import dev.johboh.workouttracker.domain.session.SessionOps
import dev.johboh.workouttracker.domain.template.TemplateUpdate
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Without a server a finished workout updates its template here, and that can be taken back. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class PhoneCarryOverTest {
    private val db = TestData.memDb()
    private val clock = TestData.FakeClock()
    private val sessions = SessionRepo(db, clock)
    private val templates = TemplateRepo(db, clock)
    private val history = HistoryRepo(db, templates)
    private var server = false
    private val updated = mutableListOf<Pair<String, String>>()
    private val saver = WorkoutSaver(db, sessions, clock, { server }, { k, t -> updated += k to t })
    private val lookup = ExerciseLookup { ExerciseRef(it, ExerciseKind.WeightReps.fields) }

    @After fun close() = db.close()

    private suspend fun squat() = templates.save(null, Template("Legs", blocks = listOf(TBlock(BlockType.Exercise, exercises = listOf(TExercise("Squat", sets = listOf(TSet(weight = 60.0, reps = 5), TSet(weight = 60.0, reps = 5))))))))

    /** A workout of template [id] an hour after the last, with [kg] on its first set; the second is not done. */
    private suspend fun train(key: String, id: String, kg: Double, update: TemplateUpdate? = null, start: Long = clock.now) {
        val s = SessionFactory.fromTemplate(templates.get(id)!!.template, id, key, start, 72.0, lookup)
        sessions.start(s)
        val set = s.blocks[0].exercises[0].sets[0].id
        sessions.update { SessionOps.tick(SessionOps.setValue(it, set, Field.Weight, kg), set, start + 60_000) }
        clock.now = maxOf(clock.now, start + 3_600_000)
        assertEquals(WorkoutSaver.Result.Saved(key), saver.finish(FinishInfo("Legs", start, start + 1_800_000), update))
    }

    private suspend fun weights(id: String) = templates.get(id)!!.template.blocks[0].exercises[0].sets.map { it.weight }

    @Test fun `the done set carries over, and is taken back`() = runTest {
        val id = squat()
        train("a", id, 65.0)
        assertEquals(listOf(65.0, 60.0), weights(id))
        assertEquals(listOf("a" to id), updated)
        assertTrue(templates.get(id)!!.template.canUndo && templates.get(id)!!.undoHere)
        assertTrue(templates.undoCarryOver(id))
        assertEquals(listOf(60.0, 60.0), weights(id))
        assertFalse(templates.undoCarryOver(id))
        assertEquals(1, db.outbox().all().count { it.kind == OutboxKind.PutTemplate })
    }

    @Test fun `an edited workout is applied again, and undone to before it`() = runTest {
        val id = squat()
        train("a", id, 65.0)
        train("a", id, 67.5, start = history.workout("a")!!.start)
        assertEquals(listOf(67.5, 60.0), weights(id))
        templates.undoCarryOver(id)
        assertEquals(listOf(60.0, 60.0), weights(id))
    }

    @Test fun `an older workout and "none" change nothing, and deleting the last one takes it back`() = runTest {
        val id = squat()
        train("a", id, 65.0)
        train("old", id, 40.0, start = history.workout("a")!!.start - 86_400_000)
        train("none", id, 50.0, TemplateUpdate.None)
        assertEquals(listOf(65.0, 60.0), weights(id))
        history.deleteWorkout("old", clock.now)
        assertEquals(listOf(65.0, 60.0), weights(id))
        history.deleteWorkout("a", clock.now)
        assertEquals(listOf(60.0, 60.0), weights(id))
    }

    @Test fun `a template edited since is not undone`() = runTest {
        val id = squat()
        train("a", id, 65.0)
        templates.save(id, templates.get(id)!!.template.copy(note = "mine"))
        assertFalse(templates.undoCarryOver(id))
        history.deleteWorkout("a", clock.now)
        assertEquals(listOf(65.0, 60.0), weights(id))
    }

    @Test fun `with a server that does it, also when it is left before the upload`() = runTest {
        server = true
        val id = squat()
        train("a", id, 65.0)
        assertEquals(listOf(60.0, 60.0), weights(id))
        assertFalse(history.workout("a")!!.carried)
        templates.carryOverWaiting()
        assertEquals(listOf(65.0, 60.0), weights(id))
        assertTrue(history.workout("a")!!.carried)
    }

    @Test fun `the server is not asked to redo it, but it is for the latest one edited later`() = runTest {
        val id = squat()
        train("a", id, 65.0)
        train("b", id, 70.0)
        assertTrue(history.workout("a")!!.carried && history.workout("b")!!.carried)
        server = true
        train("a", id, 62.0, start = history.workout("a")!!.start)
        train("b", id, 72.0, start = history.workout("b")!!.start)
        assertTrue(history.workout("a")!!.carried)
        assertFalse(history.workout("b")!!.carried)
        assertEquals(SyncState.Queued, history.workout("b")!!.syncState)
    }
}

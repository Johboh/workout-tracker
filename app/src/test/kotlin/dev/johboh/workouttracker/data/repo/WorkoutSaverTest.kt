package dev.johboh.workouttracker.data.repo

import android.app.Application
import dev.johboh.workouttracker.TestData
import dev.johboh.workouttracker.data.db.OutboxKind
import dev.johboh.workouttracker.data.db.SyncState
import dev.johboh.workouttracker.data.db.WorkoutSource
import dev.johboh.workouttracker.domain.format.FinishInfo
import dev.johboh.workouttracker.domain.model.ExerciseKind
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.SetValues
import dev.johboh.workouttracker.domain.session.ExerciseLookup
import dev.johboh.workouttracker.domain.session.SessionFactory
import dev.johboh.workouttracker.domain.session.SessionOps
import dev.johboh.workouttracker.domain.session.Swap
import dev.johboh.workouttracker.domain.session.Swaps
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class WorkoutSaverTest {
    private val db = TestData.memDb()
    private val clock = TestData.FakeClock()
    private val sessions = SessionRepo(db, clock)
    private val bench = ExerciseRef("Bench Press", ExerciseKind.WeightReps.fields)

    @After fun close() = db.close()

    private val t0 = clock.now - 3_600_000
    private val info = FinishInfo("TEST Finish", t0, clock.now, "TEST comment")

    /** A session of 3 Bench Press sets, the first two done. */
    private suspend fun started(): String {
        val s = SessionOps.addExerciseBlock(
            SessionFactory.empty("client-1", "TEST Finish", t0, 72.0),
            bench,
            List(3) { SetValues(weight = 60.0 + it, reps = 5) },
        )
        sessions.start(s)
        val ids = s.blocks.first().exercises.first().sets.map { it.id }
        sessions.update { SessionOps.tick(SessionOps.tick(it, ids[0], t0 + 60_000), ids[1], t0 + 120_000) }
        return s.clientId
    }

    @Test fun `finishing writes the workout, its entries and the upload, and ends the session`() = runTest {
        val id = started()
        val r = WorkoutSaver(db, sessions, clock).finish(info)

        assertEquals(WorkoutSaver.Result.Saved(id), r)
        assertNull(sessions.current())
        val w = db.workouts().get(id)!!
        assertEquals(WorkoutSource.App, w.source)
        assertEquals(SyncState.Queued, w.syncState)
        assertEquals(info.start, w.start)
        assertEquals(2, w.setCount)
        assertNotNull(w.structure)
        // Finish anyway: the set not done is left out.
        val entries = db.workouts().entries(id).map { it.toEntry() }
        assertEquals(listOf(60.0, 61.0), entries.map { it.weight })
        assertEquals(listOf(t0 + 60_000, t0 + 120_000), entries.map { it.checked })
        assertTrue(entries.all { it.workout == "TEST Finish" && it.workoutComment == "TEST comment" && it.end == info.end })
        assertEquals(listOf(OutboxKind.PutWorkout to id), db.outbox().all().map { it.kind to it.key })
    }

    @Test fun `a swap is kept with the workout when its exercise has a set done`() = runTest {
        val t = dev.johboh.workouttracker.domain.model.Template(
            name = "TEST Day A",
            blocks = listOf("Romanian Deadlift", "Squat").map {
                dev.johboh.workouttracker.domain.model.TBlock(
                    dev.johboh.workouttracker.domain.model.BlockType.Exercise,
                    exercises = listOf(dev.johboh.workouttracker.domain.model.TExercise(it, sets = listOf(dev.johboh.workouttracker.domain.model.TSet(weight = 60.0, reps = 8)))),
                )
            },
        )
        val lookup = ExerciseLookup { ExerciseRef(it, ExerciseKind.WeightReps.fields) }
        var s = SessionFactory.fromTemplate(t, "t1", "client-2", t0, 72.0, lookup)
        val kb = listOf(dev.johboh.workouttracker.domain.model.TSet(weight = 26.0, reps = 10))
        s = Swaps.swap(s, s.blocks[0].exercises[0].id, lookup.ref("Kettlebell Swing"), kb)
        s = Swaps.setKeep(s, s.blocks[0].exercises[0].id, true)
        s = Swaps.swap(s, s.blocks[1].exercises[0].id, lookup.ref("Leg Press"), kb)
        sessions.start(s)
        sessions.update { SessionOps.tick(it, it.blocks[0].exercises[0].sets[0].id, t0 + 60_000) }

        WorkoutSaver(db, sessions, clock).finish(info)
        val w = db.workouts().get("client-2")!!
        // The leg press has nothing done: it is not logged, so its swap is not sent.
        assertEquals(listOf(Swap("Romanian Deadlift", "Kettlebell Swing", keep = true)), w.swaps)
        assertEquals("t1", w.templateId)
    }

    @Test fun `mark all as done ticks the rest at the moment of choosing`() = runTest {
        val id = started()
        sessions.update { SessionOps.markAllDone(it, clock.now - 1000) }
        WorkoutSaver(db, sessions, clock).finish(info)
        assertEquals(listOf(t0 + 60_000, t0 + 120_000, clock.now - 1000), db.workouts().entries(id).map { it.checked })
    }

    @Test fun `a workout with no sets done is not saved and the session stays`() = runTest {
        sessions.start(SessionOps.addExerciseBlock(SessionFactory.empty("client-2", "TEST", t0, 72.0), bench))
        val r = WorkoutSaver(db, sessions, clock).finish(info)
        assertTrue(r is WorkoutSaver.Result.Invalid)
        assertNotNull(sessions.current())
        assertNull(db.workouts().get("client-2"))
        assertTrue(db.outbox().all().isEmpty())
    }

    @Test fun `a failure in the middle of the save leaves everything as it was`() = runTest {
        val id = started()
        val before = sessions.current()
        val saver = WorkoutSaver(db, sessions, clock, beforeCommit = { error("TEST failure") })
        try {
            saver.finish(info)
            fail("the failure should propagate")
        } catch (e: IllegalStateException) {
            assertEquals("TEST failure", e.message)
        }
        assertEquals(before, sessions.current())
        assertNull(db.workouts().get(id))
        assertTrue(db.workouts().entries(id).isEmpty())
        assertTrue(db.outbox().all().isEmpty())
    }

    @Test fun `the golden workouts survive the save unchanged`() = runTest {
        for (name in listOf("hybrid-circuit", "power-emom")) {
            val golden = TestData.golden(name)
            val s = SessionFactory.fromEntries(golden, "golden-$name", keepTicks = true, now = 0, fallbackBodyweight = 72.0, lookup = ExerciseLookup { ExerciseRef(it, emptyList()) })
            sessions.start(s)
            val first = golden.first()
            WorkoutSaver(db, sessions, clock).finish(FinishInfo(first.workout, first.start, first.end!!, first.workoutComment))
            assertEquals(golden, db.workouts().entries("golden-$name").map { it.toEntry() })
        }
    }
}

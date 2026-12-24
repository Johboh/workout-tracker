package dev.johboh.workouttracker.data.repo

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.johboh.workouttracker.TestData
import dev.johboh.workouttracker.data.db.AppDatabase
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.ExerciseKind
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.SetValues
import dev.johboh.workouttracker.domain.session.SessionFactory
import dev.johboh.workouttracker.domain.session.SessionOps
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SessionRepoTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val clock = TestData.FakeClock()
    private val name = "session-test.db"
    private var db = open()

    private fun open(): AppDatabase = Room.databaseBuilder(context, AppDatabase::class.java, name).allowMainThreadQueries().build()

    @After fun close() {
        db.close()
        context.deleteDatabase(name)
    }

    private val bench = ExerciseRef("Bench Press", ExerciseKind.WeightReps.fields)
    private val burpee = ExerciseRef("Burpee", ExerciseKind.BodyweightReps.fields)

    private fun fresh() = SessionFactory.empty("client-1", "TEST Session", clock.now, 72.0)

    @Test fun `there is only ever one session`() = runTest {
        val repo = SessionRepo(db, clock)
        assertTrue(repo.start(fresh()))
        assertFalse(repo.start(fresh().copy(clientId = "client-2")))
        assertEquals("client-1", repo.current()?.clientId)
        repo.discard()
        assertNull(repo.current())
        assertTrue(repo.start(fresh().copy(clientId = "client-3")))
    }

    @Test fun `every change is on disk and survives the process`() = runTest {
        val repo = SessionRepo(db, clock)
        repo.start(fresh())
        repo.update { SessionOps.addExerciseBlock(it, bench, listOf(SetValues(weight = 60.0, reps = 5), SetValues())) }
        val set = repo.current()!!.blocks.first().exercises.first().sets[1]
        repo.update { SessionOps.setValue(it, set.id, Field.Weight, 62.5) }
        repo.update { SessionOps.tick(it, set.id, clock.now + 1000, SessionOps.TickOptions(restMs = 90_000)) }
        val before = repo.current()

        // A new process: a new database connection and repository on the same file.
        db.close()
        db = open()
        val after = SessionRepo(db, clock).current()
        assertEquals(before, after)
        assertEquals(62.5, after!!.blocks.first().exercises.first().sets[1].values.weight)
        assertNotNull(after.rest)
    }

    @Test fun `an EMOM that ran while the app was dead is filled in on reconcile`() = runTest {
        val repo = SessionRepo(db, clock)
        repo.start(fresh())
        repo.update { SessionOps.addRoundBlock(it, BlockType.Emom, listOf(burpee), rounds = 5, intervalSec = 60) }
        val blockId = repo.current()!!.blocks.first().id
        repo.update { SessionOps.startEmom(it, blockId, clock.now) }

        db.close()
        db = open()
        val s = SessionRepo(db, clock).update { SessionOps.reconcile(it, clock.now + 150_000) }!!
        val sets = s.blocks.first().exercises.first().sets
        assertEquals(listOf(clock.now + 60_000, clock.now + 120_000, null, null, null), sets.map { it.checkedAt })
        assertEquals(2, s.blocks.first().selectedRound)
    }

    @Test fun `concurrent changes are applied one at a time and none is lost`() = runTest {
        val repo = SessionRepo(db, clock)
        repo.start(fresh())
        (1..20).map { i -> async { repo.update { SessionOps.addExerciseBlock(it, bench.copy(name = "TEST $i")) } } }.awaitAll()
        assertEquals(20, repo.current()!!.blocks.size)
        assertEquals(20, db.activeSession().get()!!.revision)
    }

    @Test fun `an unchanged session is not written`() = runTest {
        val repo = SessionRepo(db, clock)
        repo.start(fresh())
        repo.update { it }
        repo.update { SessionOps.rename(it, "TEST Session") }
        assertEquals(0, db.activeSession().get()!!.revision)
    }

    @Test fun `the flow shows the stored session`() = runTest {
        val repo = SessionRepo(db, clock)
        assertNull(repo.session.first())
        repo.start(fresh())
        assertEquals("TEST Session", repo.session.first()?.name)
    }
}

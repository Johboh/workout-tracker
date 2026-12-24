package dev.johboh.workouttracker.data.repo

import android.app.Application
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import dev.johboh.workouttracker.TestData
import dev.johboh.workouttracker.data.db.SyncState
import dev.johboh.workouttracker.data.net.ExerciseDto
import dev.johboh.workouttracker.data.settings.SettingsStore
import dev.johboh.workouttracker.domain.format.FinishInfo
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.SetValues
import dev.johboh.workouttracker.domain.model.TBlock
import dev.johboh.workouttracker.domain.model.TExercise
import dev.johboh.workouttracker.domain.model.TSet
import dev.johboh.workouttracker.domain.model.Template
import dev.johboh.workouttracker.domain.session.SessionFactory
import dev.johboh.workouttracker.domain.session.SessionOps
import dev.johboh.workouttracker.domain.session.Swap
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** An exercise with a new name on the server: everything stored here by its name follows. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ExerciseRenamesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val db = TestData.memDb()
    private val clock = TestData.FakeClock()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val sessions = SessionRepo(db, clock)
    private val templates = TemplateRepo(db, clock)
    private val settings by lazy { SettingsStore(PreferenceDataStoreFactory.create(scope = scope) { File(tmp.root, "s.preferences_pb") }) }
    private val renames by lazy { ExerciseRenames(db, sessions, settings) }

    @After fun close() {
        scope.cancel()
        db.close()
    }

    private val fields = listOf(Field.Weight, Field.Reps)
    private val library = listOf(
        ExerciseDto("Farmer's Walk", formerNames = listOf("Farmers Walk")),
        ExerciseDto("Step-Up", formerNames = listOf("Box Step-Up", "Squat")),      // Squat is another exercise now
        ExerciseDto("Squat"),
    )

    private fun session(vararg names: String) = names.fold(SessionFactory.empty("client-1", "TEST", clock.now - 3_600_000, 72.0)) { s, n ->
        SessionOps.addExerciseBlock(s, ExerciseRef(n, fields), listOf(SetValues(weight = 20.0, reps = 5)))
    }

    private fun template(vararg names: String) = Template("TEST", blocks = names.map { TBlock(BlockType.Exercise, exercises = listOf(TExercise(it, sets = listOf(TSet(reps = 5))))) })

    private suspend fun finished(vararg names: String): String {
        var s = session(*names)
        for (set in s.sets.toList()) s = SessionOps.tick(s, set.id, clock.now - 1_000)
        sessions.start(s)
        return (WorkoutSaver(db, sessions, clock).finish(FinishInfo("TEST", s.startedAt, clock.now, null)) as WorkoutSaver.Result.Saved).key
    }

    @Test fun `a logged workout, sent or not, keeps its sets and its layout`() = runTest {
        val key = finished("Farmers Walk", "Squat")
        val before = db.workouts().entries(key)
        db.workouts().update(db.workouts().get(key)!!.copy(swaps = listOf(Swap("Box Step-Up", "Farmers Walk"), Swap("Box Step-Up", "Step-Up"))))
        renames.follow(library)

        val w = db.workouts().get(key)!!
        assertEquals(listOf("Farmer's Walk", "Squat"), w.exercises)
        assertEquals(listOf(Swap("Step-Up", "Farmer's Walk")), w.swaps)
        assertTrue("Farmer's Walk" in w.structure!! && !w.structure.contains("Farmers Walk"))
        assertEquals(SyncState.Queued, w.syncState)
        assertEquals(before.map { if (it.exercise == "Farmers Walk") it.copy(exercise = "Farmer's Walk") else it }, db.workouts().entries(key))
        assertEquals(1, db.outbox().all().size)
    }

    @Test fun `the workout in progress goes on with the new name`() = runTest {
        sessions.start(session("Farmers Walk", "Squat"))
        renames.follow(library)
        val s = sessions.current()!!
        assertEquals(listOf("Farmer's Walk", "Squat"), s.blocks.map { it.exercises.single().name })
        assertEquals(20.0, s.sets.first().values.weight)
    }

    @Test fun `templates follow, and one changed here is still sent`() = runTest {
        val id = templates.save(null, template("Box Step-Up", "Squat"))
        renames.follow(library)
        assertEquals(listOf("Step-Up", "Squat"), templates.get(id)!!.template.blocks.map { it.exercises.single().exercise })
        assertTrue(templates.get(id)!!.pending)
        templates.pushed(id, 7, templates.entity(id)!!.version)
        assertFalse(templates.get(id)!!.pending)
    }

    @Test fun `the bar, the rest and the fields chosen for it stay`() = runTest {
        settings.setBar("Farmers Walk", 15.0)
        settings.setBar("Squat", 20.0)
        settings.setRestFor("Box Step-Up", 60)
        settings.setRestFor("Step-Up", 90)                       // the one already there goes first
        ExerciseRepo(db, clock).setFields("Farmers Walk", listOf(Field.Weight, Field.DistanceM))
        renames.follow(library)
        assertEquals(mapOf("Farmer's Walk" to 15.0, "Squat" to 20.0), settings.bars.first())
        assertEquals(mapOf("Step-Up" to 90), settings.restByExercise.first())
        assertEquals(listOf("Farmer's Walk"), db.exercises().overrides().map { it.name })
    }

    @Test fun `done once for each change of names`() = runTest {
        renames.follow(library)
        val key = finished("Farmers Walk")                       // cannot happen, but shows that it is not looked at again
        renames.follow(library)
        assertEquals("Farmers Walk", db.workouts().entries(key).single().exercise)
        renames.follow(library + ExerciseDto("Ski Erg", formerNames = listOf("Ski-Erg")))
        assertEquals("Farmer's Walk", db.workouts().entries(key).single().exercise)
    }
}

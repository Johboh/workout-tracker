package dev.johboh.workouttracker.data.repo

import android.app.Application
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import dev.johboh.workouttracker.TestData
import dev.johboh.workouttracker.data.db.EntryEntity
import dev.johboh.workouttracker.data.db.OutboxKind
import dev.johboh.workouttracker.data.db.SyncState
import dev.johboh.workouttracker.data.db.WorkoutEntity
import dev.johboh.workouttracker.data.db.WorkoutSource
import dev.johboh.workouttracker.data.net.ExerciseDto
import dev.johboh.workouttracker.data.settings.SettingsStore
import dev.johboh.workouttracker.domain.model.Field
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

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class OwnExerciseTest {
    @get:Rule val tmp = TemporaryFolder()
    private val db = TestData.memDb()
    private val clock = TestData.FakeClock()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val exercises = ExerciseRepo(db, clock)
    private val renames by lazy {
        ExerciseRenames(db, SessionRepo(db, clock), SettingsStore(PreferenceDataStoreFactory.create(scope = scope) { File(tmp.root, "s.preferences_pb") }))
    }
    private val groups = mapOf("Quads" to listOf("Quads"), "Back" to listOf("Lats", "Lower Back"))
    private val sled = OwnExercise("  Sled   Push ", "strength", listOf(Field.Weight, Field.DistanceM), "barbell", listOf("Quads"), listOf("Lower Back", "Quads"), perSide = true, perHand = true)

    @After fun close() {
        db.close()
        scope.cancel()
    }

    private suspend fun library() = exercises.replaceLibrary(listOf(ExerciseDto("Squat", id = "squat", type = "strength", fields = listOf("weight", "reps"), aliases = listOf("Back Squat"))))

    @Test fun `one is made, and only once`() = runTest {
        library()
        assertNull(exercises.saveOwn(sled, null, groups))
        val e = exercises.get("Sled Push")!!
        assertTrue(e.custom && e.onlyHere && Regex("custom-[0-9a-f]{12}").matches(e.exerciseId!!))
        assertEquals(listOf("Quads"), e.categories)
        assertEquals(listOf("weight", "distanceM") to 4, e.columns to e.volumeFactor)
        assertEquals(20.0, e.barKg!!, 0.0)
        assertEquals("not twice on the figure", listOf("Lower Back"), exercises.details(e).secondaryMuscles)
        for (taken in listOf("sled push", "SQUAT", "back squat")) assertTrue(taken, exercises.saveOwn(sled.copy(name = taken), null, groups)!!.startsWith("There is already"))
        assertEquals("Give the exercise a name.", exercises.saveOwn(sled.copy(name = " "), null, groups))
        assertEquals("the library's are not the user's to change here", "This exercise can't be changed on the phone.", exercises.saveOwn(sled, "Squat", groups))
        library()
        assertTrue("a server's library leaves it", exercises.get("Sled Push") != null)
    }

    @Test fun `its history follows a new name, also to a server that has it`() = runTest {
        library()
        exercises.saveOwn(sled, null, groups)
        val id = exercises.get("Sled Push")!!.exerciseId
        val es = TestData.workout("W", 1_790_000_000_000, exercise = "Sled Push")
        db.workouts().put(WorkoutEntity("w", WorkoutSource.App, "w", es[0].start, es[0].end, "W", null, SyncState.Uploaded, 2, listOf("Sled Push"), null), es.mapIndexed { i, x -> EntryEntity.of("w", i, x) })
        assertFalse("it is in use", exercises.deleteUnused(id!!))

        assertNull(exercises.saveOwn(sled.copy(name = "Prowler Push", fields = listOf(Field.Weight, Field.Time)), "Sled Push", groups))
        renames.rename("Sled Push", "Prowler Push", clock.now())
        assertNull(exercises.get("Sled Push"))
        assertEquals(id to listOf("weight", "time"), exercises.get("Prowler Push")!!.let { it.exerciseId to it.columns })
        assertEquals(setOf("Prowler Push"), db.workouts().entries("w").map { it.exercise }.toSet())
        assertEquals(SyncState.Queued, db.workouts().get("w")!!.syncState)
        assertEquals(listOf(OutboxKind.PutWorkout to "w"), db.outbox().all().map { it.kind to it.key })

        db.workouts().delete(listOf("w"))
        assertTrue(exercises.deleteUnused(id))
        assertNull(exercises.get("Prowler Push"))
    }
}

package dev.johboh.workouttracker.data.muscles

import android.app.Application
import dev.johboh.workouttracker.TestData
import dev.johboh.workouttracker.data.net.ExerciseDto
import dev.johboh.workouttracker.data.repo.ExerciseRepo
import dev.johboh.workouttracker.domain.model.Entry
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Muscles worked are kept while the app runs, and worked out again when something changed. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MusclesCacheTest {
    private val db = TestData.memDb()
    private val exercises = ExerciseRepo(db, TestData.FakeClock())
    private val repo = MusclesRepo(exercises)

    @After fun stop() = db.close()

    private fun pulldown(vararg secondary: String) =
        listOf(ExerciseDto(name = "Lat Pulldown", type = "strength", primaryMuscles = listOf("Lats"), secondaryMuscles = secondary.toList(), fields = listOf("weight", "reps")))

    @Test fun `a workout opened again comes from memory, until it or the exercises change`() = runTest {
        exercises.replaceLibrary(pulldown("Biceps"))
        val entries = listOf(Entry(workout = "W", start = 1, exercise = "Lat Pulldown", weight = 57.0, reps = 10))
        val first = repo.forWorkout("a", entries)
        assertEquals(BodyFigure("strength", listOf("Lats"), listOf("Biceps")), first.strength)
        assertSame(first, repo.forWorkout("a", entries))
        assertEquals(2, repo.forWorkout("a", entries + entries).totals.sets)

        exercises.replaceLibrary(pulldown("Biceps", "Abs"))
        assertEquals(listOf("Abs", "Biceps"), repo.forWorkout("a", entries).strength!!.secondary)
    }
}

package dev.johboh.workouttracker.data.muscles

import android.app.Application
import dev.johboh.workouttracker.TestData
import dev.johboh.workouttracker.data.net.ApiClient
import dev.johboh.workouttracker.data.repo.ExerciseRepo
import dev.johboh.workouttracker.domain.model.Entry
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Opening the same workout again needs no second request, and figures are asked for by their
 * muscles, so two workouts that worked the same muscles share one cached image.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MusclesCacheTest {
    private val server = MockWebServer()
    private lateinit var url: String
    private val db = TestData.memDb()

    @Before fun start() {
        server.start()
        url = server.url("/").toString().trimEnd('/')
    }

    @After fun stop() {
        server.close()
        db.close()
    }

    private fun answer(primary: String) = MockResponse.Builder().code(200).body(
        """{"strength": {"primary": ["$primary", "Abs"], "secondary": ["Biceps"]},
            "summary": {"exercises": 1, "sets": 3, "reps": 30},
            "body": {"strength": "/workouts/1/body.svg?kind=strength&v=abc"}}""",
    ).build()

    @Test fun `a workout opened again comes from memory, and its figure is by muscles`() = runTest {
        val repo = MusclesRepo(ApiClient({ url }), ExerciseRepo(db, TestData.FakeClock())) { url }
        val entries = listOf(Entry(workout = "W", start = 1, exercise = "Lat Pulldown", weight = 57.0, reps = 10))
        server.enqueue(answer("Lats"))
        server.enqueue(answer("Lats"))

        val first = repo.forWorkout("a", onServer = true, entries = entries)
        val again = repo.forWorkout("a", onServer = true, entries = entries)
        assertEquals(1, server.requestCount)
        assertEquals(first, again)
        val fig = first.strength!!
        assertEquals(MusclesRepo.figureUrl(url, listOf("Abs", "Lats"), listOf("Biceps"), "strength"), fig.url)

        // Another workout with the same muscles: asked once, the same figure.
        val other = repo.forWorkout("b", onServer = true, entries = entries)
        assertEquals(2, server.requestCount)
        assertEquals(fig.url, other.strength!!.url)

        // Changed here since (other entries): asked again.
        server.enqueue(answer("Lats"))
        repo.forWorkout("a", onServer = true, entries = entries + entries)
        assertEquals(3, server.requestCount)
    }
}

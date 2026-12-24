package dev.johboh.workouttracker.data.muscles

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The exercise figure's URL carries a version, so the server lets it be cached until the muscles change. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ExerciseFigureUrlTest {
    private val base = "https://example.test"

    @Test fun `the URL has a version that follows the muscles`() {
        val url = MusclesRepo.exerciseUrl(base, "1556279125121", listOf("Lats"), listOf("Biceps"))
        assertTrue(url, url.startsWith("$base/exercises/1556279125121/body.svg?v="))
        assertEquals(url, MusclesRepo.exerciseUrl(base, "1556279125121", listOf("Lats"), listOf("Biceps")))
        assertNotEquals(url, MusclesRepo.exerciseUrl(base, "1556279125121", listOf("Lats"), listOf("Biceps", "Forearm Flexors")))
    }

    @Test fun `moving a muscle from primary to secondary changes the version`() {
        assertNotEquals(
            MusclesRepo.version(listOf("Lats", "Biceps"), emptyList()),
            MusclesRepo.version(listOf("Lats"), listOf("Biceps")),
        )
    }

    @Test fun `the theme is added after the version`() {
        val url = MusclesRepo.themed(MusclesRepo.exerciseUrl(base, "Bench Press", listOf("Chest"), emptyList()), dark = true)
        assertTrue(url, url.contains("/exercises/Bench%20Press/body.svg?v=") && url.endsWith("&theme=dark"))
    }
}

package dev.johboh.workouttracker

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.johboh.workouttracker.data.net.ExerciseDto
import dev.johboh.workouttracker.data.net.YoutubeDto
import dev.johboh.workouttracker.ui.exercise.ExerciseInfoScreen
import dev.johboh.workouttracker.ui.exercise.YouTubeLinks
import dev.johboh.workouttracker.ui.theme.WorkoutTrackerTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A YouTube link set on the web page shows on the exercise's info screen as a card (title and
 * channel), and a tap opens that video. Offline: the library is made here. Nothing is opened for
 * real (the test's opener only records the tap).
 */
@RunWith(AndroidJUnit4::class)
class YouTubeLinksTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val c get() = InstrumentationRegistry.getInstrumentation().targetContext.container
    private val video = YoutubeDto("7_NIi67Q7Ok", "Weighted Hollow Tuck", "Royale Fitness", null)

    @After fun restore() = runBlocking {
        withContext(Dispatchers.IO) { c.database.clearAllTables() }
        c.settings.setServerUrl(TestServer.url)
        Unit
    }

    @Test fun theInfoScreenShowsTheLink() {
        runBlocking {
            c.settings.setServerUrl(TemplateEditorTest.OFFLINE_URL)
            withContext(Dispatchers.IO) { c.database.clearAllTables() }
            c.exercises.replaceLibrary(listOf(ExerciseDto("Weighted Hollow Tuck", "strength", youtube = listOf(video))))
        }
        rule.setContent { WorkoutTrackerTheme { ExerciseInfoScreen("Weighted Hollow Tuck", onBack = {}, onOpenExercise = {}) } }
        rule.waitUntil(10_000) { rule.onAllNodes(androidx.compose.ui.test.hasTestTag("youtube_7_NIi67Q7Ok")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("youtube_7_NIi67Q7Ok").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Royale Fitness · Watch on YouTube ↗").assertIsDisplayed()
    }

    @Test fun aTapOpensThatVideo() {
        val opened = mutableListOf<String>()
        val failures = mutableListOf<String>()
        val other = YoutubeDto("aaaaaaaaaaa")
        rule.setContent {
            WorkoutTrackerTheme {
                YouTubeLinks(listOf(video, other), "http://127.0.0.1:9", onFailed = { failures += it }) { _, v ->
                    opened += v.watchUrl
                    v.id == video.id
                }
            }
        }
        rule.onNodeWithText("YouTube video").assertIsDisplayed()       // no title from YouTube
        rule.onNodeWithTag("youtube_7_NIi67Q7Ok").performClick()
        rule.onNodeWithTag("youtube_aaaaaaaaaaa").performClick()       // nothing can open it
        rule.waitForIdle()
        assertEquals(listOf("https://www.youtube.com/watch?v=7_NIi67Q7Ok", "https://www.youtube.com/watch?v=aaaaaaaaaaa"), opened)
        assertEquals(listOf("No app on this phone can open YouTube links"), failures)
    }
}

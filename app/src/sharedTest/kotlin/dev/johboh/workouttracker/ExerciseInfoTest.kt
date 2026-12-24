package dev.johboh.workouttracker

import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.johboh.workouttracker.UiTestSetup.c
import dev.johboh.workouttracker.UiTestSetup.io
import dev.johboh.workouttracker.UiTestSetup.shot
import dev.johboh.workouttracker.UiTestSetup.waitFor
import dev.johboh.workouttracker.data.net.ExerciseDto
import dev.johboh.workouttracker.data.net.LocalizedDto
import dev.johboh.workouttracker.data.net.MediaDto
import dev.johboh.workouttracker.ui.exercise.ExerciseInfoScreen
import dev.johboh.workouttracker.ui.theme.WorkoutTrackerTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The exercise's info screen: how to do it as a numbered list, and the comment under it. */
@RunWith(AndroidJUnit4::class)
class ExerciseInfoTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val steps = listOf(
        "Stand tall with the bar on your upper back.",
        "Bend hips and knees together and go down until your thighs are at least level with the floor, with your heels down all the time.",
        "Push the floor away and stand up.",
    )

    @Before fun isolate() = UiTestSetup.isolate(rule)

    @After fun restore() = UiTestSetup.restore(rule)

    private fun open(exercise: ExerciseDto) {
        rule.io { c.exercises.replaceLibrary(listOf(exercise)) }
        rule.runOnUiThread {
            rule.activity.setContent { WorkoutTrackerTheme { ExerciseInfoScreen(exercise.name, onBack = {}, onOpenExercise = {}) } }
        }
    }

    @Test fun theStepsAreANumberedListWithTheCommentBelow() {
        open(ExerciseDto("Squat", "strength", equipment = "barbell", steps = steps, comment = LocalizedDto("The basic leg exercise. Go only as deep as your back stays flat.")))
        rule.waitFor(hasTestTag("exercise_steps"))
        steps.forEachIndexed { n, step ->
            rule.onNode(hasText("${n + 1}.") and hasText(step)).performScrollTo().assertIsDisplayed()
        }
        rule.onNodeWithTag("exercise_comment").performScrollTo().assertIsDisplayed()
        val list = rule.onNodeWithTag("exercise_steps").fetchSemanticsNode().boundsInRoot
        val comment = rule.onNodeWithTag("exercise_comment").fetchSemanticsNode().boundsInRoot
        assertEquals("the comment is under the steps", true, comment.top >= list.bottom)
        shot(rule, rule.activity, "exercise_info")
    }

    @Test fun withoutTextsThereAreNoEmptyHeadings() {
        open(ExerciseDto("My Own", "strength", primaryMuscles = listOf("Quads"), comment = LocalizedDto("")))
        rule.waitFor(hasText("Primary"))
        assertEquals(0, rule.onAllNodesWithTag("exercise_steps").fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodesWithTag("exercise_comment").fetchSemanticsNodes().size)
    }

    /** GIFs, as they need no video player here; the files are not on the server, which does not matter. */
    @Test fun severalVideosAreChosenByTheirNames() {
        val media = listOf("Male", "Female", "Side view").map { MediaDto("gif", "/media/provided/TEST/$it.gif?v=1", name = it) }
        open(ExerciseDto("Squat", "strength", steps = steps, media = media))
        rule.waitFor(hasTestTag("exercise_media"))
        rule.onNodeWithTag("video_0").assertIsSelected()
        rule.onNode(hasTestTag("video_2") and hasText("Side view")).performClick()
        rule.onNodeWithTag("video_2").assertIsSelected()
        rule.onNodeWithTag("video_0").assertIsNotSelected()
        shot(rule, rule.activity, "exercise_videos")
        // On the JVM a dialog with a text field never comes to rest.
        if (UiTestSetup.onJvm) return
        rule.onNodeWithTag("report_video").performClick()
        rule.waitFor(hasText("The video for Squat."))
        rule.onNodeWithText("Cancel").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("report_video_send").fetchSemanticsNodes().isEmpty() }
    }

    @Test fun oneVideoHasNoButtons() {
        open(ExerciseDto("Squat", "strength", steps = steps, media = listOf(MediaDto("gif", "/media/provided/TEST/video.gif?v=1", name = "video"))))
        rule.waitFor(hasTestTag("exercise_media"))
        assertEquals(0, rule.onAllNodesWithTag("video_0").fetchSemanticsNodes().size)
        rule.onNodeWithTag("report_video").assertIsDisplayed()
    }

    @Test fun aLinkToAnotherSiteFromACopyFromBeforeIsNotShown() {
        open(ExerciseDto("Plank", "strength", steps = steps, media = listOf(MediaDto("video", "https://example.com/v.mp4"))))
        rule.waitFor(hasTestTag("exercise_steps"))
        assertEquals(0, rule.onAllNodesWithTag("exercise_media").fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodesWithTag("report_video").fetchSemanticsNodes().size)
    }
}

package dev.johboh.workouttracker.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.johboh.workouttracker.MainActivity
import dev.johboh.workouttracker.UiTestSetup
import dev.johboh.workouttracker.UiTestSetup.c
import dev.johboh.workouttracker.UiTestSetup.io
import dev.johboh.workouttracker.UiTestSetup.waitFor
import dev.johboh.workouttracker.ui.picker.ExerciseSearch
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The list of exercises shows its best matches while you type, not where it happened to be. */
@RunWith(AndroidJUnit4::class)
class PickerSearchTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Before fun start() {
        UiTestSetup.isolate(rule)
        rule.io { c.settings.clearServerUrl() }
        rule.waitFor(hasTestTag("create_template"))
        rule.onNodeWithTag("create_template").performClick()
        rule.waitFor(hasTestTag("add_exercise"))
        rule.onNodeWithTag("add_exercise").performClick()
        rule.waitFor(hasTestTag("picker_list"))
    }

    @After fun stop() {
        rule.io { c.settings.setServerUrl("https://test.invalid") }
        UiTestSetup.restore(rule)
    }

    private fun best(query: String): String = rule.io {
        ExerciseSearch.apply(c.exercises.observeLibrary().first(), c.history.exerciseUses(), ExerciseSearch.Filter(query = query)).first().name
    }

    private fun showsBest(query: String) {
        rule.waitForIdle()
        val tag = "pick_${best(query)}"
        rule.waitFor(hasTestTag(tag))
        rule.onNodeWithTag(tag).assertIsDisplayed()
    }

    @Test fun theBestMatchIsOnTopAfterEachLetter() {
        var typed = ""
        for (letter in "plank") {
            typed += letter
            rule.onNodeWithTag("picker_search").performTextInput(letter.toString())
            showsBest(typed)
        }
        rule.onNodeWithTag("picker_search").performTextClearance()
        showsBest("")
    }

    @Test fun theListIsWhereItWasAfterALookAtAnExercise() {
        rule.onNodeWithTag("picker_search").performTextInput("press")
        showsBest("press")
        val last = rule.io { ExerciseSearch.apply(c.exercises.observeLibrary().first(), c.history.exerciseUses(), ExerciseSearch.Filter(query = "press")).last().name }
        rule.onNodeWithTag("picker_list").performScrollToNode(hasTestTag("pick_$last"))
        rule.onNodeWithContentDescription("About $last").performClick()
        rule.waitUntil(20_000) { rule.onAllNodesWithTag("picker_list").fetchSemanticsNodes().isEmpty() }
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitFor(hasTestTag("pick_$last"))
        rule.onNodeWithTag("pick_$last").assertIsDisplayed()
    }
}

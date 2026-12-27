package dev.johboh.workouttracker.ui

import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.johboh.workouttracker.MainActivity
import dev.johboh.workouttracker.UiTestSetup
import dev.johboh.workouttracker.UiTestSetup.c
import dev.johboh.workouttracker.UiTestSetup.io
import dev.johboh.workouttracker.UiTestSetup.shot
import dev.johboh.workouttracker.UiTestSetup.waitFor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** An exercise that is not in the list is made while adding exercises, changed, and deleted. */
@RunWith(AndroidJUnit4::class)
class OwnExerciseFlowTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Before fun start() {
        UiTestSetup.isolate(rule)
        rule.io { c.settings.clearServerUrl() }
        rule.waitFor(hasTestTag("create_template"))
        rule.onNodeWithTag("create_template").performClick()
        rule.waitFor(hasTestTag("add_exercise"))
        rule.onNodeWithTag("add_exercise").performClick()
        rule.waitFor(hasTestTag("picker_search"))
    }

    @After fun stop() {
        rule.io { c.settings.setServerUrl("https://test.invalid") }
        UiTestSetup.restore(rule)
    }

    @Test fun madeChangedAndDeleted() {
        rule.onNodeWithTag("picker_search").performTextInput("one-arm sled row")
        rule.waitFor(hasText("Add “one-arm sled row” as your own exercise"))
        shot(rule, rule.activity, "own-none")
        rule.onNodeWithTag("picker_new").performClick()
        rule.waitFor(hasTestTag("own_name"))
        rule.onNodeWithTag("own_name").assertTextContains("One-arm sled row")
        rule.onNodeWithTag("own_per_side").performScrollTo().assertIsOn()
        rule.onNodeWithTag("own_primary").performScrollTo().performClick()
        rule.waitFor(hasTestTag("muscle_Lats"))
        rule.onNodeWithTag("muscle_Lats").performScrollTo().performClick()
        rule.onNodeWithTag("muscles_ok").performClick()
        rule.waitFor(hasTestTag("exercise_figure"))
        shot(rule, rule.activity, "own-form")
        rule.onNodeWithTag("own_save").performClick()

        rule.waitFor(hasText("Add 1"))
        rule.onNodeWithTag("pick_One-arm sled row").assertIsSelected()
        shot(rule, rule.activity, "own-picked")
        rule.onNodeWithContentDescription("About One-arm sled row").performClick()
        rule.waitFor(hasTestTag("edit_exercise"))
        shot(rule, rule.activity, "own-info")
        rule.onNodeWithTag("edit_exercise").performClick()
        rule.waitFor(hasTestTag("own_name"))
        rule.onNodeWithTag("own_name").performTextReplacement("Squat")
        rule.onNodeWithTag("own_save").performClick()
        rule.waitFor(hasText("There is already an exercise called Squat."))
        rule.onNodeWithTag("own_name").performTextReplacement("Sled Row")
        rule.onNodeWithTag("own_save").performClick()
        rule.waitFor(hasTestTag("delete_exercise"))
        assertEquals(listOf("Lats"), rule.io { c.exercises.details(c.exercises.get("Sled Row")!!).primaryMuscles })
        rule.onNodeWithTag("delete_exercise").performClick()
        rule.waitFor(hasTestTag("confirm_delete_exercise"))
        rule.onNodeWithTag("confirm_delete_exercise").performClick()
        rule.waitFor(hasTestTag("picker_search"))
        assertEquals(null, rule.io { c.exercises.get("Sled Row") })
    }
}

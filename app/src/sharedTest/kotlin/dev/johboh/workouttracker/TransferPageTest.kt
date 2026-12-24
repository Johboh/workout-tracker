package dev.johboh.workouttracker

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsDisplayed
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
import dev.johboh.workouttracker.data.net.WorkoutSummaryDto
import dev.johboh.workouttracker.domain.model.Entry
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Settings → Import and export, with the server out of reach: what it counts, and what it says. */
@RunWith(AndroidJUnit4::class)
class TransferPageTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val day = 86_400_000L

    @Before fun isolate() {
        UiTestSetup.isolate(rule)
        rule.io {
            val now = System.currentTimeMillis()
            val all = listOf(now - day, now - 3 * day, now - 200 * day).map { start ->
                WorkoutSummaryDto(start = start, end = start + 3_600_000, name = "TEST", source = "app", clientId = "c$start", sets = 1) to
                    Entry(workout = "TEST", start = start, end = start + 3_600_000, exercise = "Squat", weight = 100.0, reps = 5)
            }
            c.history.applyServerHistory(all.map { it.first }, all.map { it.second }, complete = true)
        }
        rule.waitFor(hasTestTag("open_settings"))
        rule.onNodeWithTag("open_settings").performClick()
        rule.waitFor(hasTestTag("settings_transfer"))
        rule.onNodeWithTag("settings_transfer").performScrollTo().performClick()
        rule.waitFor(hasTestTag("settings_transfer_page"))
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("settings").fetchSemanticsNodes().isEmpty() }
    }

    @After fun restore() = UiTestSetup.restore(rule)

    @Test fun itCountsWhatTheExportWillHave() {
        rule.waitFor(hasTestTag("transfer_count") and hasText("3 workouts."))
        rule.onNodeWithTag("transfer_some_days").performClick()
        // The last month.
        rule.waitFor(hasTestTag("transfer_count") and hasText("2 workouts."))
        rule.onNodeWithTag("transfer_from").performScrollTo().performClick()
        rule.waitFor(hasTestTag("date_title"))
        rule.onNodeWithTag("date_ok").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("date_title").fetchSemanticsNodes().isEmpty() }
        rule.onNodeWithTag("transfer_count").performScrollTo().assertIsDisplayed()
        shot(rule, rule.activity, "transfer_some_days")
        rule.onNodeWithTag("transfer_some_days").performScrollTo().performClick()
        rule.waitFor(hasTestTag("transfer_count") and hasText("3 workouts."))
    }

    @Test fun offlineItSaysSoAndSavesNothing() {
        // Earlier imports are the server's too.
        rule.waitFor(hasTestTag("transfer_imports_error"))
        rule.onNodeWithTag("transfer_save").performScrollTo().performClick()
        rule.waitFor(hasTestTag("transfer_export_error") and hasText("Can't reach the server", substring = true))
        rule.onNodeWithText("Choose a file").performScrollTo().assertIsDisplayed()
        shot(rule, rule.activity, "transfer_offline")
    }

    @Test fun withoutWorkoutsThereIsNothingToExport() {
        rule.io { c.database.clearAllTables() }
        rule.waitFor(hasTestTag("transfer_count") and hasText("0 workouts."))
        rule.onNodeWithTag("transfer_save").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithTag("transfer_share").assertIsNotEnabled()
    }
}

package dev.johboh.workouttracker

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.johboh.workouttracker.UiTestSetup.c
import dev.johboh.workouttracker.UiTestSetup.io
import dev.johboh.workouttracker.UiTestSetup.shot
import dev.johboh.workouttracker.UiTestSetup.waitFor
import dev.johboh.workouttracker.data.settings.SettingsStore
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The settings: the rows say what is set, each opens its page, and a change shows on the way back. */
@RunWith(AndroidJUnit4::class)
class SettingsTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Before fun isolate() {
        UiTestSetup.isolate(rule)
        reset()
        rule.waitFor(hasTestTag("open_settings"))
        rule.onNodeWithTag("open_settings").performClick()
        rule.waitFor(hasTestTag("settings_workout"))
    }

    @After fun restore() {
        reset()
        UiTestSetup.restore(rule)
    }

    private fun reset() = rule.io {
        c.settings.setWeightReminder(4)
        c.settings.setRestSeconds(SettingsStore.DEFAULT_REST_SECONDS)
        c.settings.setLargeRestTimer(false)
        c.settings.setHoldSound(true)
        c.settings.setCelebrateFinish(true)
        c.settings.setBodyweight(SettingsStore.DEFAULT_BODYWEIGHT, LocalDate.now())
    }

    private fun open(page: String) {
        rule.onNodeWithTag("settings_$page").performScrollTo().performClick()
        rule.waitFor(hasTestTag("settings_${page}_page"))
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("settings").fetchSemanticsNodes().isEmpty() }
    }

    private fun back() {
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitFor(hasTestTag("settings"))
        rule.waitForIdle()
    }

    private fun says(row: String, text: String) = rule.waitFor(hasTestTag("settings_$row") and hasText(text, substring = true))

    @Test fun theReminderIsPickedOnTheWorkoutPage() {
        says("workout", "Weight reminder after 4 times")
        shot(rule, rule.activity, "settings")
        open("workout")
        shot(rule, rule.activity, "settings_workout")
        rule.onNodeWithTag("weight_reminder").performClick()
        rule.waitFor(hasTestTag("weight_reminder_6"))
        rule.onNodeWithTag("weight_reminder_6").performScrollTo().performClick()
        rule.waitFor(hasTestTag("weight_reminder") and hasText("After 6 times", substring = true))
        assertEquals(6, rule.io { c.settings.weightReminder.first() })
        rule.onNodeWithTag("weight_reminder").performClick()
        rule.waitFor(hasTestTag("weight_reminder_0"))
        rule.onNodeWithTag("weight_reminder_0").performScrollTo().performClick()
        rule.waitFor(hasTestTag("weight_reminder") and hasText("Off", substring = true))
        back()
        says("workout", "Weight reminder off")
    }

    @Test fun timersAndCelebrations() {
        says("timers", "Rest 2:00")
        open("timers")
        rule.onNodeWithTag("rest_up").performClick()
        rule.waitFor(hasTestTag("rest_seconds") and hasText("2:15", substring = true))
        rule.onNodeWithTag("large_rest_timer").assertIsOff().performClick()
        rule.io { c.settings.largeRestTimer.first { it } }
        rule.waitForIdle()
        rule.onNodeWithTag("large_rest_timer").assertIsOn()
        shot(rule, rule.activity, "settings_timers")
        rule.onNodeWithTag("hold_sound_setting").performScrollTo().assertIsOn().performClick()
        rule.io { c.settings.holdSound.first { !it } }
        rule.onNodeWithTag("rest_sound_setting").performScrollTo().assertIsOn()
        rule.onNodeWithTag("timer_sound").performScrollTo().assertIsDisplayed()
        back()
        says("timers", "Rest 2:15")

        says("celebrations", "Personal records and finished workouts")
        open("celebrations")
        rule.onNodeWithTag("celebrate_finish").assertIsOn().performClick()
        rule.io { c.settings.celebrateFinish.first { !it } }
        back()
        says("celebrations", "Personal records")
    }

    @Test fun bodyWeightInADialog() {
        // Under Robolectric, Compose never gets idle with a focused field in a dialog.
        assumeFalse(UiTestSetup.onJvm)
        says("bodyweight", "72 kg")
        rule.onNodeWithTag("settings_bodyweight").performScrollTo().performClick()
        rule.waitFor(hasTestTag("bodyweight"))
        // The old weight is selected: typing replaces it.
        rule.onNodeWithTag("bodyweight").performTextInput("0")
        rule.onNodeWithTag("save_bodyweight").performClick()
        rule.waitFor(hasText("Enter a weight in kg", substring = true))
        rule.onNodeWithTag("bodyweight").performTextReplacement("73,5")
        rule.onNodeWithTag("save_bodyweight").performClick()
        says("bodyweight", "73.5 kg · set today")
    }

    @Test fun theDiagnosticsLogIsOffUntilItIsTurnedOn() {
        rule.io { c.diagnosticsLog.setOn(false); c.diagnosticsLog.delete() }
        says("diagnostics", "Off")
        open("diagnostics")
        rule.onNodeWithTag("diagnostics").assertIsOff()
        rule.waitFor(hasTestTag("diagnostics_info") and hasText("Nothing is written down yet."))
        rule.onNodeWithTag("diagnostics_save").assertIsNotEnabled()
        rule.onNodeWithTag("diagnostics").performClick()
        rule.io { c.diagnosticsLog.on.first { it } }
        rule.waitFor(hasTestTag("diagnostics_info") and hasText("When it gets longer than 10 MB", substring = true))
        rule.onNodeWithTag("diagnostics").assertIsOn()
        shot(rule, rule.activity, "settings_diagnostics")
        back()
        says("diagnostics", "On")
        rule.io { c.settings.setBodyweight(81.5, LocalDate.now()) }
        val text = rule.io {
            val file = c.logExport.file()!!
            java.util.zip.ZipInputStream(file.inputStream()).use { it.nextEntry; it.readBytes().decodeToString() }
        }
        assertTrue(text, "Workout Tracker ${BuildConfig.VERSION_NAME}" in text)
        assertTrue(text, "Allowed: Bluetooth" in text)
        assertTrue("the screens opened:\n$text", Regex("screen +Settings\\n").containsMatchIn(text))
        assertTrue("rest_seconds 120" in text)
        assertFalse("81.5" in text)
        rule.io { c.diagnosticsLog.setOn(false); c.diagnosticsLog.delete() }
    }

    @Test fun healthServerAndApp() {
        says("health", "Off")
        open("health")
        rule.onNodeWithTag("health_switch").assertIsOff()
        shot(rule, rule.activity, "settings_health")
        back()

        open("server")
        rule.onNodeWithTag("exercise_count").performScrollTo().assertTextContains("${UiTestSetup.LIBRARY.size} exercises", substring = true)
        shot(rule, rule.activity, "settings_server")
        // Typed and left: not kept for the next time.
        rule.onNodeWithTag("server_url").performScrollTo().performTextReplacement("https://typed.invalid")
        back()
        open("server")
        rule.onNodeWithTag("server_url").performScrollTo().assertTextContains("https://test.invalid")
        rule.onNodeWithTag("open_sync_status").performScrollTo().performClick()
        rule.waitFor(hasTestTag("sync_status"))
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitFor(hasTestTag("settings_server_page"))
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("sync_status").fetchSemanticsNodes().isEmpty() }
        back()

        open("app")
        rule.onNodeWithTag("app_version").assertIsDisplayed()
        rule.onNodeWithText("github.com/Johboh/workout-tracker").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("github.com/Johboh/workout-tracker-backend").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Licences").performScrollTo().assertIsDisplayed()
        shot(rule, rule.activity, "settings_app")
    }
}
